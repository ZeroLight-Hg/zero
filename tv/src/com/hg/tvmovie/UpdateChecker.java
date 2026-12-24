package com.hg.tvmovie;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 检查更新 (v1.5, user consented to INTERNET permission for this only).
 *
 * Flow: GET UPDATE_JSON_URL -> compare versionCode -> download APK to
 * cache -> verify SHA-256 -> hand to system installer (MainActivity).
 * Network is used ONLY when the user taps 检查更新; nothing is uploaded.
 *
 * update.json format:
 * {
 *   "versionCode": 7,
 *   "versionName": "1.6",
 *   "apkUrl": "https://.../TvMovie.apk.b64",
 *   "notes": "更新说明…",
 *   "sha256": "abcdef…(64 hex chars, of the decoded APK)"
 * }
 *
 * Hosting (v8.15): primary is the Cloudflare KV manifest
 * (binary parts, no apkUrl, "encoding":"binary"); the old GitHub
 * repo Zzzsfrefg/tv-movie-shell (base64 parts / .b64 apkUrl) is
 * only a fallback. v8.13/v8.14 shipped this checker still pointing
 * at GitHub while only Updater.java knew Cloudflare, and the UI
 * (HgHomeActivity) uses this class, so no update was ever seen.
 */
public final class UpdateChecker {

    // v8.19: workers.dev is unreachable from boss's TV network
    // (SocketTimeout, v8.17 photo) while GitHub raw answered.
    // All mirrors are synced every release and raced in parallel,
    // highest versionCode wins: jsDelivr + raw + ghfast (GitHub
    // manifest, parts on pages.dev), pages.dev mirror (KV), then
    // workers.dev last.
    public static final String PAGES_BASE =
            "https://hg-movie.pages.dev";
    public static final String WORKERS_BASE =
            "https://tmdb-proxy.h1353244167.workers.dev";
    public static final String UPDATE_JSON_URL =
            "https://cdn.jsdelivr.net/gh/Zzzsfrefg/tv-movie-shell@main/update.json";
    public static final String UPDATE_JSON_URL_FALLBACK =
            "https://raw.githubusercontent.com/Zzzsfrefg/tv-movie-shell/main/update.json";
    public static final String UPDATE_JSON_URL_FALLBACK2 =
            "https://ghfast.top/https://raw.githubusercontent.com/Zzzsfrefg/tv-movie-shell/main/update.json";
    public static final String UPDATE_JSON_URL_PAGES =
            PAGES_BASE + "/update/movie.json";
    public static final String UPDATE_JSON_URL_WORKERS =
            WORKERS_BASE + "/update/movie.json";
    public static final String[] UPDATE_JSON_URLS = {
            UPDATE_JSON_URL, UPDATE_JSON_URL_FALLBACK,
            UPDATE_JSON_URL_FALLBACK2, UPDATE_JSON_URL_PAGES,
            UPDATE_JSON_URL_WORKERS};

    /**
     * Download mirrors for an apkUrl. Legacy behaviour kept for
     * non-part URLs (raw first, jsDelivr fallback; pages/workers
     * pair). v8.20: a binary part URL
     *   https://hg-movie.pages.dev/apk/movie/8.20/partNN
     * (or the workers.dev twin) expands to six mirrors of the
     * SAME binary part: pages + workers binary, then the GitHub
     * base64 twin TvMovie-v<vc>-partNN.b64 via raw / jsDelivr /
     * ghfast / gh-proxy. NN is preserved verbatim from the part
     * URL. Boss's TV got only KB/s from pages.dev sequentially,
     * so the downloader probes these and ranks by speed; the
     * order here is only the pre-probe default. Pure, tested.
     */
    public static String[] mirrorUrls(String apkUrl) {
        return mirrorUrls(apkUrl, 0);
    }

    /** As above, with the manifest versionCode for the .b64 twin
     *  filename (preferred: exact, no guessing from versionName). */
    public static String[] mirrorUrls(String apkUrl, int versionCode) {
        if (apkUrl == null) return new String[0];
        String[] part = parsePartUrl(apkUrl);
        if (part != null) {
            String ver = part[0], nn = part[1];
            String pages = PAGES_BASE + "/apk/movie/" + ver
                    + "/part" + nn;
            String workers = WORKERS_BASE + "/apk/movie/" + ver
                    + "/part" + nn;
            int vc = versionCode > 0 ? versionCode
                    : deriveVcFromVersion(ver);
            if (vc <= 0) return new String[]{pages, workers};
            String file = "TvMovie-v" + vc + "-part" + nn + ".b64";
            String raw = "https://raw.githubusercontent.com/"
                    + "Zzzsfrefg/tv-movie-shell/main/" + file;
            String cdn = "https://cdn.jsdelivr.net/gh/"
                    + "Zzzsfrefg/tv-movie-shell@main/" + file;
            return new String[]{pages, workers, raw, cdn,
                    "https://ghfast.top/" + raw,
                    "https://gh-proxy.com/" + raw};
        }
        // v8.19: KV parts exist on both pages.dev (primary, TV
        // reachable candidate) and workers.dev (fallback).
        if (apkUrl.startsWith(WORKERS_BASE + "/")) {
            return new String[]{
                    PAGES_BASE + apkUrl.substring(WORKERS_BASE.length()),
                    apkUrl};
        }
        if (apkUrl.startsWith(PAGES_BASE + "/")) {
            return new String[]{apkUrl,
                    WORKERS_BASE + apkUrl.substring(PAGES_BASE.length())};
        }
        String rawPrefix = "https://raw.githubusercontent.com/";
        if (apkUrl.startsWith(rawPrefix)) {
            String rest = apkUrl.substring(rawPrefix.length());
            // owner/repo/branch/path...
            String[] parts = rest.split("/", 4);
            if (parts.length == 4) {
                String cdn = "https://cdn.jsdelivr.net/gh/" + parts[0]
                        + "/" + parts[1] + "@" + parts[2] + "/" + parts[3];
                return new String[]{apkUrl, cdn};
            }
        }
        String cdnPrefix = "https://cdn.jsdelivr.net/gh/";
        if (apkUrl.startsWith(cdnPrefix)) {
            String rest = apkUrl.substring(cdnPrefix.length());
            int at = rest.indexOf('@');
            int slash = at < 0 ? -1 : rest.indexOf('/', at);
            String[] head = at < 0 ? new String[0]
                    : rest.substring(0, at).split("/");
            if (slash > 0 && head.length == 2) {
                String raw = rawPrefix + head[0] + "/" + head[1] + "/"
                        + rest.substring(at + 1, slash)
                        + rest.substring(slash);
                return new String[]{raw, apkUrl};
            }
        }
        return new String[]{apkUrl};
    }

    /** ".../apk/movie/<ver>/part<NN>" on pages/workers ->
     *  {ver, NN}; null otherwise. Query/fragment ignored.
     *  Pure, tested (v8.20). */
    public static String[] parsePartUrl(String url) {
        if (url == null) return null;
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int f = path.indexOf('#');
        if (f >= 0) path = path.substring(0, f);
        String rest = null;
        if (path.startsWith(PAGES_BASE + "/apk/movie/")) {
            rest = path.substring(
                    (PAGES_BASE + "/apk/movie/").length());
        } else if (path.startsWith(WORKERS_BASE + "/apk/movie/")) {
            rest = path.substring(
                    (WORKERS_BASE + "/apk/movie/").length());
        }
        if (rest == null) return null;
        int slash = rest.indexOf('/');
        if (slash <= 0) return null;
        String ver = rest.substring(0, slash);
        String tail = rest.substring(slash + 1);
        if (!tail.startsWith("part") || tail.length() <= 4) {
            return null;
        }
        String nn = tail.substring(4);
        for (int i = 0; i < nn.length(); i++) {
            if (!Character.isDigit(nn.charAt(i))) return null;
        }
        return new String[]{ver, nn};
    }

    /** Fallback only, when no manifest versionCode is at hand:
     *  the 8.x line maps 8.13->vc69 ... 8.20->vc76 (vc=56+minor).
     *  The download path passes info.versionCode instead, so a
     *  future version jump cannot break the .b64 twin name.
     *  Pure, tested (v8.20). */
    public static int deriveVcFromVersion(String ver) {
        if (ver == null) return 0;
        String[] a = ver.split("\\.");
        if (a.length != 2 || !"8".equals(a[0])) return 0;
        try {
            int minor = Integer.parseInt(a[1]);
            return minor > 0 ? 56 + minor : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private UpdateChecker() {}

    public static final class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String notes = "";
        public String sha256 = "";
        /** v6.1 split OTA: ordered .b64 part URLs (each <8MB, the
         *  publishing channel rejects the ~19MB single b64 of the
         *  14MB v6.0 APK). Empty = legacy single apkUrl download. */
        public String[] parts = new String[0];
        /** "binary" = parts concat directly to the APK (CF KV);
         *  "base64" / legacy .b64 parts = decode after concat. */
        public String encoding = "";
        public String source = "";
        public long size;     // decoded APK bytes (progress estimate)
        // v8.20.02 delta: patch from exactly deltaFromVc installed APK
        public int deltaFromVc;
        public String deltaUrl = "";
        public long deltaSize;
        public String deltaSha256 = "";
        public String deltaBaseSha256 = "";
        // v8.22.17 triple delta (boss): universal/32/64 each
        // own patch; updater picks by installed-APK hash.
        // Legacy delta* fields duplicate the 32-bit patch so
        // v8.22.16-32 (boss TV) can still delta-upgrade.
        public String deltaAllUrl = "", delta32Url = "",
                delta64Url = "";
        public long deltaAllSize, delta32Size, delta64Size;
        public String deltaAllSha256 = "", delta32Sha256 = "",
                delta64Sha256 = "";
        public String deltaAllBaseSha256 = "",
                delta32BaseSha256 = "", delta64BaseSha256 = "";
        public String deltaAllTargetSha256 = "",
                delta32TargetSha256 = "",
                delta64TargetSha256 = "";
        public long b64Size;  // total base64 text bytes
    }

    public interface ProgressListener {
        /**
         * percent 0..100 (-1 unknown total), downloaded/total wire
         * bytes, and smoothed speed in bytes/sec (v2.3 progress bar).
         */
        void onProgress(int percent, long downloadedBytes,
                        long totalBytes, long speedBps);
        /** v4.4: a download attempt (source) is starting; UI resets
         *  the single progress bar instead of stacking downloads. */
        default void onAttempt(int attempt, int totalSources) {}
        /** v8.20.08 stage text (下载补丁/校验拼包/准备安装)
         *  so UI never sits silent between download and install. */
        default void onStage(String stage) {}
    }

    /** v4.4: reads versionCode of a downloaded APK archive
     *  (PackageManager.getPackageArchiveInfo in MainActivity);
     *  -1 when unreadable / wrong package. */
    public interface ArchiveVerifier {
        int archiveVersionCode(File apk);
    }

    /** Accept only the exact expected, newer-than-current archive.
     *  Pure, tested (v4.4): never install an old/stale APK. */
    public static boolean acceptArchive(int archiveVc, int expectedVc,
                                        int currentVc) {
        return archiveVc > 0 && archiveVc == expectedVc
                && archiveVc > currentVc;
    }

    private static final java.util.concurrent.atomic.AtomicLong BUST_SEQ =
            new java.util.concurrent.atomic.AtomicLong();

    /** Unique cache-buster per attempt (millis+nano+sequence), so a
     *  CDN/proxy cache can never replay the previous file. Pure-ish,
     *  tested for distinctness (v4.4). */
    public static String uniqueAttemptUrl(String url, int attempt) {
        long stamp = System.currentTimeMillis() * 1000000L
                + (System.nanoTime() & 0xFFFFF)
                + BUST_SEQ.incrementAndGet();
        return cacheBust(url, stamp) + "&a=" + attempt;
    }

    /** "3.2 MB" / "512 KB" for the download dialog. Pure, tested. */
    public static String formatBytes(long bytes) {
        if (bytes < 0) return "?";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB",
                bytes / (1024.0 * 1024.0));
    }

    /** "1.2 MB/s" / "340 KB/s" for the download dialog. Pure, tested. */
    public static String formatSpeed(long bps) {
        if (bps <= 0) return "测速中…";
        return formatBytes(bps) + "/s";
    }

    public static boolean isNewer(Info info, int currentVersionCode) {
        return info != null && info.versionCode > currentVersionCode;
    }

    // ---------- minimal JSON parsing (flat object, no dependencies) ----------

    public static Info parse(String json) {
        if (json == null) throw new IllegalArgumentException("empty update info");
        Info info = new Info();
        info.versionCode = extractInt(json, "versionCode");
        info.versionName = extractString(json, "versionName");
        info.apkUrl = extractString(json, "apkUrl");
        info.notes = extractString(json, "notes");
        info.sha256 = extractString(json, "sha256");
        info.parts = extractStringArray(json, "parts");
        info.encoding = extractString(json, "encoding");
        info.size = extractLong(json, "size");
        info.b64Size = extractLong(json, "b64Size");
        info.deltaFromVc = extractInt(json, "deltaFromVc");
        info.deltaUrl = extractString(json, "deltaUrl");
        info.deltaSize = extractLong(json, "deltaSize");
        info.deltaSha256 = extractString(json, "deltaSha256");
        info.deltaBaseSha256 = extractString(json, "deltaBaseSha256");
        if (!info.deltaUrl.isEmpty()
                && !info.deltaUrl.startsWith("https://")) {
            info.deltaUrl = ""; // ignore bad delta, full fallback
        }
        info.deltaAllUrl = extractString(json, "deltaAllUrl");
        info.delta32Url = extractString(json, "delta32Url");
        info.delta64Url = extractString(json, "delta64Url");
        info.deltaAllSize = extractLong(json, "deltaAllSize");
        info.delta32Size = extractLong(json, "delta32Size");
        info.delta64Size = extractLong(json, "delta64Size");
        info.deltaAllSha256 = extractString(json, "deltaAllSha256");
        info.delta32Sha256 = extractString(json, "delta32Sha256");
        info.delta64Sha256 = extractString(json, "delta64Sha256");
        info.deltaAllBaseSha256 =
                extractString(json, "deltaAllBaseSha256");
        info.delta32BaseSha256 =
                extractString(json, "delta32BaseSha256");
        info.delta64BaseSha256 =
                extractString(json, "delta64BaseSha256");
        info.deltaAllTargetSha256 =
                extractString(json, "deltaAllTargetSha256");
        info.delta32TargetSha256 =
                extractString(json, "delta32TargetSha256");
        info.delta64TargetSha256 =
                extractString(json, "delta64TargetSha256");
        for (String part : info.parts) {
            if (!part.startsWith("https://")) {
                throw new IllegalArgumentException("part must be https");
            }
        }
        if (info.versionCode <= 0) {
            throw new IllegalArgumentException("missing versionCode");
        }
        // CF manifest has no apkUrl, only binary parts: allow an
        // empty apkUrl when parts are present (v8.15 fix).
        if (info.apkUrl.isEmpty()) {
            if (info.parts.length == 0) {
                throw new IllegalArgumentException("missing apkUrl/parts");
            }
        } else if (!info.apkUrl.startsWith("https://")) {
            throw new IllegalArgumentException("apkUrl must be https");
        }
        if (!isSha256Hex(info.sha256)) {
            throw new IllegalArgumentException("missing/invalid sha256");
        }
        return info;
    }

    public static boolean isSha256Hex(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    private static int keyValueStart(String json, String key) {
        String needle = "\"" + key + "\"";
        int k = json.indexOf(needle);
        if (k < 0) return -1;
        int colon = json.indexOf(':', k + needle.length());
        if (colon < 0) return -1;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        return i;
    }

    private static int extractInt(String json, String key) {
        int i = keyValueStart(json, key);
        if (i < 0) return -1;
        int j = i;
        if (j < json.length() && json.charAt(j) == '-') j++;
        while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
        if (j == i) return -1;
        try {
            return Integer.parseInt(json.substring(i, j));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long extractLong(String json, String key) {
        int i = keyValueStart(json, key);
        if (i < 0) return 0;
        int j = i;
        while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
        if (j == i) return 0;
        try {
            return Long.parseLong(json.substring(i, j));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** "parts": ["https://…part1", "https://…part2"] -> URLs.
     *  Pure, tested (v6.1). Missing/non-array -> empty. */
    public static String[] extractStringArray(String json, String key) {
        int i = keyValueStart(json, key);
        if (i < 0 || i >= json.length() || json.charAt(i) != '[') {
            return new String[0];
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        int j = i + 1;
        while (j < json.length()) {
            char c = json.charAt(j);
            if (c == ']') break;
            if (c == '"') {
                StringBuilder sb = new StringBuilder();
                j++;
                while (j < json.length() && json.charAt(j) != '"') {
                    if (json.charAt(j) == '\\' && j + 1 < json.length()) j++;
                    sb.append(json.charAt(j));
                    j++;
                }
                out.add(sb.toString());
            }
            j++;
        }
        return out.toArray(new String[0]);
    }

    private static String extractString(String json, String key) {
        int i = keyValueStart(json, key);
        if (i < 0 || i >= json.length() || json.charAt(i) != '"') return "";
        StringBuilder sb = new StringBuilder();
        for (int j = i + 1; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '"') return sb.toString();
            if (c == '\\' && j + 1 < json.length()) {
                char e = json.charAt(++j);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'u':
                        if (j + 4 < json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        json.substring(j + 1, j + 5), 16));
                                j += 4;
                            } catch (NumberFormatException ex) {
                                sb.append('u');
                            }
                        } else {
                            sb.append('u');
                        }
                        break;
                    default: sb.append(e); break; // \" \\ \/ etc.
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ---------- SHA-256 ----------

    public static String sha256Hex(InputStream in) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : md.digest()) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    public static boolean verifySha256(File file, String expectedHex) {
        if (file == null || !file.isFile() || !isSha256Hex(expectedHex)) {
            return false;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            return sha256Hex(in).equalsIgnoreCase(expectedHex.trim());
        } catch (IOException e) {
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
    }

    // ---------- network (background thread only) ----------

    private static HttpURLConnection openGet(String url) throws IOException {
        HttpURLConnection conn =
                (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("User-Agent", "TvMovie-update-check");
        conn.setUseCaches(false);
        conn.setRequestProperty("Cache-Control", "no-cache");
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    /** Highest versionCode wins; nulls ignored. Pure, tested (v3.1). */
    public static Info pickHighest(Info... infos) {
        Info best = null;
        if (infos != null) for (Info i : infos) {
            if (i != null && (best == null
                    || i.versionCode > best.versionCode)) best = i;
        }
        return best;
    }

    public static Info fetchInfo() throws IOException {
        return fetchInfo(0);
    }

    /**
     * v8.17: query ALL sources, highest versionCode wins, and a
     * stale fallback must never mask a failed primary. Root cause
     * of "v8.15 sees no v8.16": workers.dev is unreachable from
     * boss's TV network, so the CF manifest failed, the jsDelivr
     * fallback succeeded with the old v8.11 manifest, and
     * first-success-wins reported "already latest". Now: if CF
     * fails and the best fallback is not newer than current, this
     * throws with the per-source reason so the UI shows it instead
     * of claiming latest. The GitHub/jsDelivr manifest is also
     * kept mirrored to the latest release (parts still on CF).
     */
    private static volatile boolean fetchRetried = false;
    public static Info fetchInfo(int currentVc) throws IOException {
        final java.util.List<Info> infos =
                java.util.Collections.synchronizedList(
                        new java.util.ArrayList<Info>());
        final String[] errs = new String[UPDATE_JSON_URLS.length];
        final boolean[] ok = new boolean[UPDATE_JSON_URLS.length];
        final String[] labels = {"线路1", "线路2", "线路3",
                "云端", "备用云端"};
        Thread[] threads = new Thread[UPDATE_JSON_URLS.length];
        for (int i = 0; i < UPDATE_JSON_URLS.length; i++) {
            final int idx = i;
            threads[i] = new Thread(() -> {
                try {
                    Info info = fetchInfoFrom(UPDATE_JSON_URLS[idx]);
                    info.source = labels[idx];
                    infos.add(info);
                    ok[idx] = true;
                } catch (IOException | RuntimeException e) {
                    errs[idx] = labels[idx] + ": " + describe(e);
                }
            });
            threads[i].setDaemon(true);
            threads[i].start();
        }
        // v8.21.09 boss: manual check needed several taps.
        // Root: stale mirror answered in 1.2s grace while the
        // authoritative cloud manifest (pages, idx3) crawled,
        // so check reported "latest" with a new version live.
        // Now: newer found = return at once; "latest" only
        // after the cloud manifest itself answered (+800ms
        // grace for a higher mirror) or every line finished.
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < 9000) {
            boolean anyAlive = false;
            for (Thread t : threads) if (t.isAlive()) anyAlive = true;
            Info cur = pickHighest(infos.toArray(new Info[0]));
            if (cur != null && currentVc > 0
                    && cur.versionCode > currentVc) break;
            if (ok[3] && System.currentTimeMillis() - t0 > 800)
                break;
            if (!anyAlive) break;
            try { Thread.sleep(80); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt(); break;
            }
        }
        StringBuilder errors = new StringBuilder();
        for (String e : errs) if (e != null) {
            if (errors.length() > 0) errors.append("；");
            errors.append(e);
        }
        boolean primaryOk = ok[3];
        Info bestPre = pickHighest(infos.toArray(new Info[0]));
        if (!primaryOk && currentVc > 0
                && (bestPre == null
                        || bestPre.versionCode <= currentVc)
                && !fetchRetried) {
            // one automatic retry round, fresh cache-bust,
            // instead of making boss tap check again
            fetchRetried = true;
            try { return fetchInfo(currentVc); }
            finally { fetchRetried = false; }
        }
        Info best = pickHighest(infos.toArray(new Info[0]));
        if (best == null) {
            throw new IOException("更新通道都连不上（"
                    + errors + "）");
        }
        if (!primaryOk && currentVc > 0
                && best.versionCode <= currentVc) {
            throw new IOException("更新通道连不上（" + errors
                    + "）；备用通道只有旧版 v" + best.versionName
                    + "，不能确认已是最新，请稍后重试或手动下载新版");
        }
        return best;
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        String name = e.getClass().getSimpleName();
        if (m == null || m.isEmpty()) return name;
        if (m.length() > 80) m = m.substring(0, 80);
        return name + " " + m;
    }

    /** True when parts are raw APK bytes to concat directly.
     *  Explicit encoding wins; absent encoding infers from the
     *  legacy .b64 part suffix. Pure, tested (v8.15). */
    public static boolean isBinaryParts(Info info) {
        if (info == null) return false;
        if ("binary".equalsIgnoreCase(info.encoding)) return true;
        if ("base64".equalsIgnoreCase(info.encoding)
                || "b64".equalsIgnoreCase(info.encoding)) return false;
        return info.parts != null && info.parts.length > 0
                && !isBase64Url(info.parts[0]);
    }

    private static Info fetchInfoFrom(String base) throws IOException {
        Resp resp = openResp(uniqueAttemptUrl(base, 0), 8000);
        try {
            InputStream in = resp.in;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 256 * 1024) {
                    throw new IOException("update info too large");
                }
            }
            return parse(new String(out.toByteArray(), "UTF-8"));
        } finally {
            resp.close();
        }
    }

    // ---------- transport with DoH+IP fallback (v8.17) ----------
    // workers.dev DNS/SNI is filtered on some CN networks. When the
    // normal connection to a workers.dev host fails, resolve the
    // host via public DoH (AliDNS/doh.pub, reachable in CN), then
    // TLS directly to the IP with proper SNI + hostname verify.
    static final class Resp {
        InputStream in; long length = -1; String encoding;
        int code = 200;
        long rangeStart = -1;      // Content-Range start, if any
        long rangeTotal = -1;      // Content-Range total, if any
        private java.io.Closeable closer;
        void close() { try { if (closer != null) closer.close(); }
                catch (Exception ignored) {} }
    }

    /** HTTP status failure (404/416/...): no DoH retry, the
     *  server answered fine, the file/range is the problem. */
    static final class HttpStatusException extends IOException {
        final int code; final long rangeTotal;
        HttpStatusException(int code, long rangeTotal) {
            super("HTTP " + code);
            this.code = code; this.rangeTotal = rangeTotal;
        }
    }

    /** Content-Range value (206 or 416 form) ->
     *  {start,total}, -1s when absent/unparsable. Pure, tested. */
    public static long[] parseContentRange(String v) {
        long[] out = {-1, -1};
        if (v == null) return out;
        try {
            String t = v.trim();
            if (t.startsWith("bytes ")) t = t.substring(6).trim();
            int slash = t.lastIndexOf('/');
            if (slash < 0) return out;
            String total = t.substring(slash + 1).trim();
            if (!"*".equals(total)) out[1] = Long.parseLong(total);
            String range = t.substring(0, slash).trim();
            int dash = range.indexOf('-');
            if (dash > 0) {
                out[0] = Long.parseLong(
                        range.substring(0, dash).trim());
            }
        } catch (RuntimeException ignored) {
            return new long[]{-1, -1};
        }
        return out;
    }

    static Resp openResp(String url, int readTimeoutMs)
            throws IOException {
        return openResp(url, readTimeoutMs, -1, -1, 8000);
    }

    /**
     * v8.20: optional Range (rangeStart>=0; rangeEnd<0 = to EOF)
     * for resume + mirror probing. 200 (range ignored) and 206
     * both return a Resp; the caller decides what each means.
     * 416 throws HttpStatusException carrying the real total.
     * Accept-Encoding: identity whenever a Range is sent, so
     * byte offsets/lengths are never gzip-shifted.
     */
    static Resp openResp(String url, int readTimeoutMs,
            long rangeStart, long rangeEnd, int connectTimeoutMs)
            throws IOException {
        try {
            HttpURLConnection conn = openGet(url);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            if (rangeStart >= 0) {
                conn.setRequestProperty("Range", "bytes="
                        + rangeStart + "-"
                        + (rangeEnd >= 0 ? String.valueOf(rangeEnd)
                                : ""));
                conn.setRequestProperty("Accept-Encoding", "identity");
            }
            int code = conn.getResponseCode();
            long[] cr = parseContentRange(
                    conn.getHeaderField("Content-Range"));
            if (code != HttpURLConnection.HTTP_OK
                    && code != HttpURLConnection.HTTP_PARTIAL) {
                conn.disconnect();
                throw new HttpStatusException(code, cr[1]);
            }
            Resp r = new Resp();
            r.code = code;
            r.in = conn.getInputStream();
            r.length = conn.getContentLength();
            r.encoding = conn.getHeaderField("Content-Encoding");
            r.rangeStart = cr[0];
            r.rangeTotal = cr[1];
            r.closer = conn::disconnect;
            return r;
        } catch (HttpStatusException e) {
            throw e;
        } catch (IOException e) {
            String host = new URL(url).getHost();
            if (host != null && (host.endsWith(".workers.dev")
                    || host.endsWith(".pages.dev"))) {
                try {
                    return dohIpGet(url, readTimeoutMs,
                            rangeStart, rangeEnd);
                } catch (HttpStatusException e2) {
                    throw e2;
                } catch (IOException e2) {
                    throw new IOException(describe(e)
                            + " / DoH直连: " + describe(e2));
                }
            }
            throw e;
        }
    }

    private static java.util.List<String> dohResolve(String host)
            throws IOException {
        String[] dohHosts = {"dns.alidns.com", "doh.pub"};
        String[] types = {"AAAA", "A"};
        IOException last = null;
        for (String doh : dohHosts) {
            for (String type : types) {
                try {
                    HttpURLConnection c = openGet("https://" + doh
                            + "/resolve?name=" + host + "&type=" + type);
                    c.setConnectTimeout(4000); c.setReadTimeout(4000);
                    c.setRequestProperty("Accept",
                            "application/dns-json");
                    if (c.getResponseCode() != 200) continue;
                    InputStream in = c.getInputStream();
                    ByteArrayOutputStream out =
                            new ByteArrayOutputStream();
                    byte[] buf = new byte[4096]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    in.close(); c.disconnect();
                    String json = new String(out.toByteArray(), "UTF-8");
                    java.util.List<String> ips =
                            new java.util.ArrayList<>();
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("\"data\"\\s*:\\s*\"([0-9a-fA-F:.]+)\"")
                            .matcher(json);
                    while (m.find() && ips.size() < 4) ips.add(m.group(1));
                    if (!ips.isEmpty()) return ips;
                } catch (IOException e) { last = e; }
            }
        }
        throw last != null ? last
                : new IOException("DoH解析不到 " + host);
    }

    private static Resp dohIpGet(String url, int readTimeoutMs,
            long rangeStart, long rangeEnd) throws IOException {
        URL u = new URL(url);
        String host = u.getHost();
        String path = u.getFile().isEmpty() ? "/" : u.getFile();
        IOException last = null;
        for (String ip : dohResolve(host)) {
            javax.net.ssl.SSLSocket sock = null;
            try {
                sock = (javax.net.ssl.SSLSocket) javax.net.ssl
                        .SSLSocketFactory.getDefault().createSocket();
                sock.connect(new java.net.InetSocketAddress(ip, 443),
                        8000);
                sock.setSoTimeout(readTimeoutMs);
                javax.net.ssl.SSLParameters params =
                        sock.getSSLParameters();
                params.setServerNames(java.util.Collections
                        .singletonList(new javax.net.ssl.SNIHostName(host)));
                sock.setSSLParameters(params);
                sock.startHandshake();
                if (!javax.net.ssl.HttpsURLConnection
                        .getDefaultHostnameVerifier()
                        .verify(host, sock.getSession())) {
                    throw new IOException("证书域名不符 " + host);
                }
                OutputStream os = sock.getOutputStream();
                String req = "GET " + path + " HTTP/1.1\r\n"
                        + "Host: " + host + "\r\n"
                        + "User-Agent: TvMovie-update-check\r\n"
                        + "Accept-Encoding: identity\r\n"
                        + (rangeStart >= 0 ? "Range: bytes="
                                + rangeStart + "-"
                                + (rangeEnd >= 0
                                        ? String.valueOf(rangeEnd)
                                        : "") + "\r\n" : "")
                        + "Cache-Control: no-cache\r\n"
                        + "Connection: close\r\n\r\n";
                os.write(req.getBytes("UTF-8")); os.flush();
                InputStream in = new BufferedInputStream(
                        sock.getInputStream(), 65536);
                String status = readLine(in);
                int code = -1;
                if (status != null) {
                    String[] sp = status.split(" ");
                    if (sp.length >= 2) {
                        try { code = Integer.parseInt(sp[1]); }
                        catch (NumberFormatException ignored) {}
                    }
                }
                Resp r = new Resp();
                r.code = code;
                boolean chunked = false;
                String line;
                while ((line = readLine(in)) != null
                        && !line.isEmpty()) {
                    String low = line.toLowerCase(java.util.Locale.US);
                    if (low.startsWith("content-length:"))
                        r.length = Long.parseLong(
                                line.substring(15).trim());
                    else if (low.startsWith("transfer-encoding:")
                            && low.contains("chunked")) chunked = true;
                    else if (low.startsWith("content-encoding:"))
                        r.encoding = line.substring(17).trim();
                    else if (low.startsWith("content-range:")) {
                        long[] cr = parseContentRange(
                                line.substring(14).trim());
                        r.rangeStart = cr[0];
                        r.rangeTotal = cr[1];
                    }
                }
                if (code != 200 && code != 206) {
                    throw new HttpStatusException(code, r.rangeTotal);
                }
                r.in = chunked ? new ChunkedInputStream(in) : in;
                final javax.net.ssl.SSLSocket fs = sock;
                r.closer = fs::close;
                return r;
            } catch (HttpStatusException e) {
                if (sock != null) try { sock.close(); }
                        catch (Exception ignored) {}
                throw e;
            } catch (IOException e) {
                last = e;
                if (sock != null) try { sock.close(); }
                        catch (Exception ignored) {}
            }
        }
        throw last != null ? last : new IOException("DoH直连失败");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int c; boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') out.write(c);
            if (out.size() > 8192) throw new IOException("响应头太长");
        }
        return any ? new String(out.toByteArray(), "UTF-8") : null;
    }

    static final class ChunkedInputStream extends InputStream {
        private final InputStream in;
        private long remaining = 0; private boolean done = false;
        ChunkedInputStream(InputStream in) { this.in = in; }
        private boolean nextChunk() throws IOException {
            String line = readLine(in);
            if (line == null) { done = true; return false; }
            int semi = line.indexOf(';');
            if (semi >= 0) line = line.substring(0, semi);
            remaining = Long.parseLong(line.trim(), 16);
            if (remaining == 0) {
                String t; while ((t = readLine(in)) != null
                        && !t.isEmpty()) {}
                done = true; return false;
            }
            return true;
        }
        public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n < 0 ? -1 : b[0] & 0xFF;
        }
        public int read(byte[] b, int off, int len) throws IOException {
            if (done) return -1;
            if (remaining == 0 && !nextChunk()) return -1;
            int n = in.read(b, off,
                    (int) Math.min(len, remaining));
            if (n < 0) { done = true; return -1; }
            remaining -= n;
            if (remaining == 0) { readLine(in); } // trailing CRLF
            return n;
        }
    }

    // ---------- base64 (.b64 hosted APK) ----------

    /** True when apkUrl points at a base64-text APK (path ends .b64). */
    public static boolean isBase64Url(String apkUrl) {
        if (apkUrl == null) return false;
        String path = apkUrl;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int f = path.indexOf('#');
        if (f >= 0) path = path.substring(0, f);
        return path.toLowerCase(java.util.Locale.US).endsWith(".b64");
    }

    private static int base64Value(int c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    }

    /**
     * Stream-decode base64 text to binary. Whitespace/newlines anywhere
     * are ignored. Invalid characters, bad padding or a truncated final
     * group throw IOException (caller shows a friendly failure; the
     * SHA-256 check afterwards is the final integrity gate anyway).
     * Returns the number of decoded bytes written.
     */
    public static long decodeBase64Stream(InputStream in, OutputStream out)
            throws IOException {
        return decodeBase64StreamSkip(in, out, 0);
    }

    /**
     * v8.20 resume-from-.b64-mirror: skip the first
     * skipSymbols non-whitespace base64 symbols (they encode
     * bytes already on disk; caller truncates the part file to
     * a multiple of 3 first, so skipSymbols is a multiple of 4
     * and group alignment is preserved), then decode-append
     * the rest. Skipped symbols are validated as base64/padding
     * characters but not decoded. A stream ending before the
     * skip completes, bad padding, or a truncated final group
     * throws; written==0 is allowed only when skipSymbols>0
     * (resuming an already-complete part whose size was not
     * known exactly -- the exact-size check / final SHA-256
     * still gate the result). Returns decoded bytes written.
     */
    public static long decodeBase64StreamSkip(InputStream in,
            OutputStream out, long skipSymbols) throws IOException {
        InputStream src = in instanceof BufferedInputStream
                ? in : new BufferedInputStream(in, 65536);
        long toSkip = skipSymbols;
        int[] quad = new int[4];
        int count = 0;   // symbols (incl. padding) in current group
        int padding = 0; // '=' seen in current group
        long written = 0;
        boolean finished = false; // a padded (final) group was decoded
        int c;
        while ((c = src.read()) != -1) {
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') continue;
            if (toSkip > 0) {
                if (c != '=' && base64Value(c) < 0) {
                    throw new IOException("invalid base64 data");
                }
                toSkip--;
                continue;
            }
            if (finished) {
                throw new IOException("invalid base64 data: trailing content");
            }
            if (c == '=') {
                padding++;
                quad[count++] = 0;
            } else {
                int v = base64Value(c);
                if (v < 0 || padding > 0) {
                    throw new IOException("invalid base64 data");
                }
                quad[count++] = v;
            }
            if (count == 4) {
                if (padding > 2) {
                    throw new IOException("invalid base64 padding");
                }
                int triple = (quad[0] << 18) | (quad[1] << 12)
                        | (quad[2] << 6) | quad[3];
                out.write((triple >> 16) & 0xFF);
                written++;
                if (padding < 2) {
                    out.write((triple >> 8) & 0xFF);
                    written++;
                }
                if (padding < 1) {
                    out.write(triple & 0xFF);
                    written++;
                }
                if (padding > 0) finished = true;
                count = 0;
                padding = 0;
            }
        }
        if (toSkip > 0) {
            throw new IOException("truncated base64 data (resume skip)");
        }
        if (count != 0) {
            throw new IOException("truncated base64 data");
        }
        if (written == 0 && skipSymbols == 0) {
            throw new IOException("empty base64 data");
        }
        out.flush();
        return written;
    }

    /** Counts wire bytes, smoothed speed, throttled progress reports. */
    private static final class CountingInputStream extends FilterInputStream {
        private final long total;
        private final ProgressListener listener;
        long done = 0;
        private long lastReportAt = 0;
        private long lastReportBytes = 0;
        private long speedBps = 0;

        CountingInputStream(InputStream in, long total,
                            ProgressListener listener) {
            super(in);
            this.total = total;
            this.listener = listener;
        }

        private void report() {
            if (listener == null) return;
            long now = System.currentTimeMillis();
            boolean finished = total > 0 && done >= total;
            if (!finished && now - lastReportAt < 200) return;
            if (lastReportAt > 0 && now > lastReportAt) {
                long inst = (done - lastReportBytes) * 1000L
                        / (now - lastReportAt);
                speedBps = speedBps == 0 ? inst
                        : (speedBps * 3 + inst) / 4;
            }
            lastReportAt = now;
            lastReportBytes = done;
            int pct = total > 0
                    ? (int) Math.min(100, done * 100 / total) : -1;
            listener.onProgress(pct, done, total, speedBps);
        }

        @Override
        public int read() throws IOException {
            int r = super.read();
            if (r != -1) {
                done++;
                report();
            }
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                done += n;
                report();
            }
            return n;
        }
    }

    public static void downloadApk(String apkUrl, File dest,
                                   ProgressListener listener) throws IOException {
        IOException last = null;
        for (String url : mirrorUrls(apkUrl)) {
            try {
                downloadApkFrom(url, dest, listener);
                return;
            } catch (IOException e) {
                last = e;
                if (dest.exists()) dest.delete();
            }
        }
        throw last != null ? last : new IOException("no download source");
    }

    /** Append a per-attempt cache-buster. Pure, tested (v3.4). */
    public static String cacheBust(String url, long stamp) {
        if (url == null) return null;
        return url + (url.contains("?") ? "&" : "?") + "t=" + stamp;
    }

    /**
     * Download + SHA-256 verify across ALL mirrors (v3.4).
     * jsDelivr @main can serve a stale cached .b64 whose bytes do
     * not match the new update.json sha256; previously that was a
     * hard 校验失败 with no retry. Now a checksum mismatch (or a
     * download error) deletes the file and tries the next source
     * (raw), each attempt cache-busted; only when every source
     * fails/mismatches does this throw.
     */
    public static void downloadApkVerified(String apkUrl, File dest,
            String expectedSha256, ProgressListener listener)
            throws IOException {
        downloadApkVerified(apkUrl, dest, expectedSha256, -1, -1,
                null, listener);
    }

    /**
     * v4.4: SHA-256 AND archive versionCode gate inside the mirror
     * loop. Each attempt uses a unique cache-buster and starts from
     * a deleted dest (no cached .b64/APK reuse); a SHA or version
     * mismatch deletes the file and retries the other mirror once
     * with a fresh URL. An old-version APK is never handed to the
     * installer. expectedVc/currentVc <=0 disables the version gate
     * only for legacy callers.
     */
    public static void downloadApkVerified(String apkUrl, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener)
            throws IOException {
        IOException last = null;
        boolean mismatch = false;
        String[] sources = mirrorUrls(apkUrl);
        for (int i = 0; i < sources.length; i++) {
            try {
                if (dest.exists()) dest.delete();
                if (listener != null) listener.onAttempt(i, sources.length);
                downloadApkFrom(uniqueAttemptUrl(sources[i], i),
                        dest, listener);
                if (!verifySha256(dest, expectedSha256)) {
                    mismatch = true;
                    if (dest.exists()) dest.delete();
                    continue;
                }
                if (verifier != null && expectedVc > 0) {
                    int archiveVc = verifier.archiveVersionCode(dest);
                    if (!acceptArchive(archiveVc, expectedVc, currentVc)) {
                        mismatch = true;
                        if (dest.exists()) dest.delete();
                        continue;
                    }
                }
                return;
            } catch (IOException e) {
                last = e;
                if (dest.exists()) dest.delete();
            }
        }
        if (mismatch) {
            throw new IOException("下载文件校验失败（所有来源均不符）");
        }
        throw last != null ? last : new IOException("no download source");
    }


    // ---------- v8.20.02 delta update (HGPD1) ----------
    // Patch = "HGPD1\n" + varint(oldSize) + varint(newSize) +
    // zlib(ops). Op 'C': varint(oldOffset) varint(len) copy from
    // installed APK. Op 'L': varint(len) + literal bytes.
    // Reconstructed file must match manifest SHA-256 exactly or
    // caller falls back to the full package. Pure apply, tested
    // on host against v8.20.01 -> v8.20.02.
    public static boolean canDelta(Info info, int currentVc,
            File installedApk) {
        return info != null && info.deltaFromVc == currentVc
                && currentVc > 0 && info.deltaUrl != null
                && info.deltaUrl.startsWith("https://")
                && isSha256Hex(info.deltaSha256)
                && isSha256Hex(info.deltaBaseSha256)
                && installedApk != null && installedApk.isFile();
    }

    /** {url,size,sha,baseSha,targetSha} of the variant whose
     *  base hash matches the installed APK, else null. */
    static String[] pickDeltaVariant(Info info, int currentVc,
            File installedApk) {
        if (info == null || info.deltaFromVc != currentVc
                || currentVc <= 0 || installedApk == null
                || !installedApk.isFile()) return null;
        String[][] vs = {
            {info.deltaAllUrl, "" + info.deltaAllSize,
             info.deltaAllSha256, info.deltaAllBaseSha256,
             info.deltaAllTargetSha256},
            {info.delta32Url, "" + info.delta32Size,
             info.delta32Sha256, info.delta32BaseSha256,
             info.delta32TargetSha256},
            {info.delta64Url, "" + info.delta64Size,
             info.delta64Sha256, info.delta64BaseSha256,
             info.delta64TargetSha256},
            {info.deltaUrl, "" + info.deltaSize,
             info.deltaSha256, info.deltaBaseSha256, info.sha256}};
        for (String[] v : vs) {
            if (v[0] != null && v[0].startsWith("https://")
                    && isSha256Hex(v[2]) && isSha256Hex(v[3])
                    && isSha256Hex(v[4])
                    && verifySha256(installedApk, v[3]))
                return v;
        }
        return null;
    }

    private static long readVarint(InputStream in) throws IOException {
        long v = 0; int shift = 0;
        while (true) {
            int b = in.read();
            if (b < 0) throw new IOException("delta truncated");
            v |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return v;
            shift += 7;
            if (shift > 63) throw new IOException("delta varint");
        }
    }

    public static void applyDelta(File base, File patch, File dest)
            throws IOException {
        java.io.RandomAccessFile old =
                new java.io.RandomAccessFile(base, "r");
        InputStream pin = new BufferedInputStream(
                new FileInputStream(patch), 65536);
        OutputStream out = new java.io.BufferedOutputStream(
                new FileOutputStream(dest), 65536);
        try {
            byte[] magic = new byte[6];
            int got = 0;
            while (got < 6) {
                int n = pin.read(magic, got, 6 - got);
                if (n < 0) throw new IOException("delta truncated");
                got += n;
            }
            if (!"HGPD1\n".equals(new String(magic, "UTF-8"))) {
                throw new IOException("delta bad magic");
            }
            long oldSize = readVarint(pin);
            long newSize = readVarint(pin);
            if (oldSize != old.length() || newSize <= 0
                    || newSize > 512L * 1024 * 1024) {
                throw new IOException("delta size mismatch");
            }
            InputStream ops = new BufferedInputStream(
                    new java.util.zip.InflaterInputStream(pin), 65536);
            byte[] buf = new byte[65536];
            long written = 0;
            int tag;
            while ((tag = ops.read()) != -1) {
                if (tag == 'C') {
                    long off = readVarint(ops);
                    long len = readVarint(ops);
                    if (off < 0 || len < 0 || off + len > oldSize
                            || written + len > newSize) {
                        throw new IOException("delta copy range");
                    }
                    old.seek(off);
                    long left = len;
                    while (left > 0) {
                        int n = old.read(buf, 0,
                                (int) Math.min(buf.length, left));
                        if (n < 0) throw new IOException("delta base eof");
                        out.write(buf, 0, n);
                        left -= n; written += n;
                    }
                } else if (tag == 'L') {
                    long len = readVarint(ops);
                    if (len < 0 || written + len > newSize) {
                        throw new IOException("delta literal range");
                    }
                    long left = len;
                    while (left > 0) {
                        int n = ops.read(buf, 0,
                                (int) Math.min(buf.length, left));
                        if (n < 0) throw new IOException("delta eof");
                        out.write(buf, 0, n);
                        left -= n; written += n;
                    }
                } else {
                    throw new IOException("delta bad op");
                }
            }
            out.flush();
            if (written != newSize) {
                throw new IOException("delta output size");
            }
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { pin.close(); } catch (Exception ignored) {}
            try { old.close(); } catch (Exception ignored) {}
        }
    }

    /** v8.20.12 delta mirrors: alternate jsDelivr hosts
     *  FIRST (boss TV route to cdn.jsdelivr.net is tens of
     *  KB/s; v8.20.10 hardcoded cdn first so server-side
     *  host swaps never took effect, and slow drip never
     *  triggered a switch). Manifest host stays first in
     *  deltaMirrorUrls; parallel halves are speed-ranked. */
    static final String[] DELTA_HOSTS = {
            "jsd.onmicrosoft.cn", "jsdelivr.b-cdn.net",
            "gcore.jsdelivr.net", "fastly.jsdelivr.net",
            "testingcf.jsdelivr.net", "cdn.jsdelivr.net"};

    /** jsDelivr combine delta -> same path on every mirror
     *  host, manifest host first. Pure. */
    public static String[] deltaMirrorUrls(String deltaUrl) {
        if (deltaUrl == null) return new String[0];
        for (String h : DELTA_HOSTS) {
            String prefix = "https://" + h + "/";
            if (deltaUrl.startsWith(prefix)) {
                String rest = deltaUrl.substring(prefix.length());
                String[] out = new String[DELTA_HOSTS.length];
                out[0] = deltaUrl;
                int i = 1;
                for (String o : DELTA_HOSTS)
                    if (!o.equals(h))
                        out[i++] = "https://" + o + "/" + rest;
                return out;
            }
        }
        return mirrorUrls(deltaUrl);
    }

    /** Slow-drip abort: after 5s, average wire speed under
     *  80KB/s throws so the caller switches mirror instead
     *  of waiting minutes at tens of KB/s (boss). */
    static final class SlowAbortInputStream
            extends FilterInputStream {
        private final long start = System.currentTimeMillis();
        private long done = 0;
        SlowAbortInputStream(InputStream in) { super(in); }
        private void check() throws IOException {
            long el = System.currentTimeMillis() - start;
            if (el > 5000 && done * 1000L / el < 80 * 1024L)
                throw new IOException("slow mirror "
                        + (done * 1000L / el / 1024) + "KB/s");
        }
        @Override public int read() throws IOException {
            int r = super.read();
            if (r != -1) { done++; check(); }
            return r;
        }
        @Override public int read(byte[] b, int off, int len)
                throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) { done += n; check(); }
            return n;
        }
    }

    /** Download a .b64 file with slow-mirror abort. */
    static void downloadB64SlowAbort(String url, File dest)
            throws IOException {
        downloadB64SlowAbort(url, dest, null, -1);
    }

    // v8.20.13: report decoded bytes so parallel delta
    // shows real progress/speed instead of 正在连接 forever
    static void downloadB64SlowAbort(String url, File dest,
            ProgressTracker tracker, int partIdx)
            throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        Resp resp = openResp(url, 15000);
        try {
            InputStream in = new SlowAbortInputStream(
                    new BufferedInputStream(resp.in, 65536));
            String enc = resp.encoding;
            if (enc != null && enc.toLowerCase(
                    java.util.Locale.US).contains("gzip"))
                in = new java.util.zip.GZIPInputStream(in, 65536);
            java.io.BufferedOutputStream out =
                    new java.io.BufferedOutputStream(
                            new FileOutputStream(dest), 65536);
            try {
                final long[] written = {0};
                java.io.OutputStream counting =
                        new java.io.FilterOutputStream(out) {
                    @Override public void write(byte[] b,
                            int off, int len)
                            throws IOException {
                        super.write(b, off, len);
                        written[0] += len;
                        if (tracker != null)
                            tracker.setPart(partIdx,
                                    written[0]);
                    }
                };
                decodeBase64Stream(
                        new BufferedInputStream(in, 65536),
                        counting);
                out.flush();
            } finally { out.close(); in.close(); }
        } finally { resp.close(); }
    }

    /** Probe one host: Range first 256KB of a half file,
     *  return wire bytes/sec (0 on failure). */
    private static long probeHost(String host, String half) {
        long t0 = System.currentTimeMillis();
        try {
            Resp r = openResp("https://" + host + "/" + half,
                    4000, 0, 262143, 4000);
            try {
                byte[] buf = new byte[65536];
                long got = 0; int n;
                InputStream in = new BufferedInputStream(r.in);
                while (got < 262144
                        && (n = in.read(buf, 0, (int) Math.min(
                                buf.length, 262144 - got))) > 0)
                    got += n;
                long el = Math.max(1,
                        System.currentTimeMillis() - t0);
                return got * 1000L / el;
            } finally { r.close(); }
        } catch (Throwable t) { return 0; }
    }

    /** Speed-rank all delta hosts in parallel (~<=5s). */
    static String[] rankDeltaHosts(final String half) {
        final long[] speeds = new long[DELTA_HOSTS.length];
        Thread[] ts = new Thread[DELTA_HOSTS.length];
        for (int i = 0; i < DELTA_HOSTS.length; i++) {
            final int idx = i;
            ts[i] = new Thread(() -> speeds[idx] =
                    probeHost(DELTA_HOSTS[idx], half));
            ts[i].start();
        }
        for (Thread t : ts) {
            try { t.join(6000); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Integer[] order = new Integer[DELTA_HOSTS.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order,
                (a, b) -> Long.compare(speeds[b], speeds[a]));
        String[] out = new String[DELTA_HOSTS.length];
        for (int i = 0; i < order.length; i++)
            out[i] = DELTA_HOSTS[order[i]];
        return out;
    }

    /** Parallel download of the two combine halves from
     *  the two fastest probed hosts; a half that drips
     *  under 80KB/s aborts and switches to the next host. */
    static void downloadDeltaParallel(String deltaUrl,
            File patch, ProgressListener listener,
            long deltaSize) throws IOException {
        int ci = deltaUrl.indexOf("/combine/");
        if (ci < 0) throw new IOException("not combine");
        String rest = deltaUrl.substring(ci + 9);
        String[] halves = rest.split(",");
        if (halves.length != 2)
            throw new IOException("combine halves");
        if (listener != null)
            listener.onStage("正在测速选择最快通道…");
        final String[] hosts = rankDeltaHosts(halves[0]);
        final ProgressTracker tracker = listener == null
                ? null : new ProgressTracker(listener,
                        deltaSize, new long[]{0, 0});
        if (listener != null) {
            listener.onStage("正在下载增量补丁…");
            listener.onProgress(0, 0, deltaSize, 0);
        }
        final File[] parts = new File[2];
        final IOException[] errs = new IOException[2];
        Thread[] ts = new Thread[2];
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            parts[i] = new File(patch.getParentFile(),
                    patch.getName() + ".half" + i);
            ts[i] = new Thread(() -> {
                IOException last = null;
                for (int h = 0; h < hosts.length; h++) {
                    String url = "https://"
                            + hosts[(idx + h) % hosts.length]
                            + "/" + halves[idx];
                    try {
                        if (parts[idx].exists())
                            parts[idx].delete();
                        if (tracker != null)
                            tracker.setPart(idx, 0);
                        downloadB64SlowAbort(url, parts[idx],
                                tracker, idx);
                        if (parts[idx].length() > 0) return;
                    } catch (IOException e) { last = e; }
                }
                errs[idx] = last != null ? last
                        : new IOException("half failed");
            });
            ts[i].start();
        }
        for (Thread t : ts) {
            try { t.join(180000); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        for (int i = 0; i < 2; i++)
            if (errs[i] != null) throw errs[i];
        java.io.FileOutputStream out =
                new java.io.FileOutputStream(patch);
        try {
            for (File part : parts) {
                java.io.FileInputStream in =
                        new java.io.FileInputStream(part);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0)
                    out.write(buf, 0, n);
                in.close();
                part.delete();
            }
        } finally { out.close(); }
    }

    /** Delta first (small download), full package fallback on
     *  any mismatch/failure. installedApk = sourceDir of the
     *  running app. */
    public static void downloadVerified(Info info, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener,
            File installedApk) throws IOException {
        // v8.22.17: pick the delta whose base hash equals the
        // installed APK (universal/32/64). No match while a
        // delta is offered for this vc -> tell user to install
        // manually; NEVER fall through to unpublished parts
        // (that was the v8.22.16 404).
        String[] variant = pickDeltaVariant(info, currentVc,
                installedApk);
        if (variant != null) {
            info.deltaUrl = variant[0];
            info.deltaSize = Long.parseLong(variant[1]);
            info.deltaSha256 = variant[2];
            info.deltaBaseSha256 = variant[3];
            expectedSha256 = variant[4];
        } else if (info != null
                && info.deltaFromVc == currentVc
                && currentVc > 0
                && (!info.deltaAllUrl.isEmpty()
                    || !info.delta32Url.isEmpty()
                    || !info.delta64Url.isEmpty()
                    || !info.deltaUrl.isEmpty())) {
            throw new IOException("当前安装包没有对应的增量包，"
                    + "请到 zero-tv-aco.pages.dev 手动下载安装");
        }
        if (canDelta(info, currentVc, installedApk)
                && verifySha256(installedApk, info.deltaBaseSha256)) {
            File patch = new File(dest.getParentFile(),
                    dest.getName() + ".delta.tmp");
            // v8.20.08 boss: download ONCE. Old code silently
            // fell through to a full-package second download
            // on any delta hiccup ("下载两遍"). Now delta
            // failure is reported; user retries explicitly.
            try {
                if (listener != null) {
                    listener.onAttempt(0, 1);
                    listener.onStage("正在下载增量补丁…");
                }
                long wireTotal = info.deltaSize > 0
                        ? (info.deltaSize + 2) / 3 * 4 : -1;
                IOException last = null;
                boolean ok = false;
                // v8.20.10 multi-mirror, NO cache-buster:
                // buster made CDN miss cache every time
                // (combine re-assembled, tens of KB/s). SHA
                // check below is the safety net. Stall/fail
                // on one mirror -> next mirror.
                // v8.20.11 multi-connection delta: the two
                // .b64 halves download in PARALLEL from
                // different mirror hosts (single connection
                // was tens of KB/s on boss TV; parallel
                // full-package parts hit 1MB/s). Falls back
                // to single combine download on any failure.
                try {
                    if (patch.exists()) patch.delete();
                    downloadDeltaParallel(info.deltaUrl, patch,
                            listener, info.deltaSize);
                    if (verifySha256(patch, info.deltaSha256))
                        ok = true;
                    else last = new IOException("补丁校验对不上");
                } catch (IOException e) { last = e; }
                if (!ok) {
                    for (String url : deltaMirrorUrls(info.deltaUrl)) {
                        try {
                            if (patch.exists()) patch.delete();
                            downloadB64SlowAbort(url, patch);
                            if (verifySha256(patch, info.deltaSha256)) {
                                ok = true; break;
                            }
                            last = new IOException(
                                    "补丁校验对不上");
                        } catch (IOException e) { last = e; }
                    }
                }
                if (!ok) throw last != null ? last
                        : new IOException("补丁下载失败");
                if (listener != null)
                    listener.onStage("下载完成，正在校验拼包…");
                if (dest.exists()) dest.delete();
                applyDelta(installedApk, patch, dest);
                if (!verifySha256(dest, expectedSha256)) {
                    throw new IOException("拼包校验对不上");
                }
                if (verifier != null && expectedVc > 0
                        && !acceptArchive(
                                verifier.archiveVersionCode(dest),
                                expectedVc, currentVc)) {
                    throw new IOException("拼包版本号不对");
                }
                if (patch.exists()) patch.delete();
                if (listener != null) {
                    listener.onProgress(100, info.deltaSize,
                            info.deltaSize, 0);
                    listener.onStage("准备安装…");
                }
                return;
            } catch (IOException | RuntimeException e) {
                if (patch.exists()) patch.delete();
                if (dest.exists()) dest.delete();
                throw e instanceof IOException ? (IOException) e
                        : new IOException("增量更新失败："
                                + describe(e));
            }
        }
        downloadVerified(info, dest, expectedSha256, expectedVc,
                currentVc, verifier, listener);
    }

    /** v6.1: split-parts when present, else legacy single file. */
    public static void downloadVerified(Info info, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener)
            throws IOException {
        if (info != null && info.parts != null && info.parts.length > 0) {
            downloadPartsVerified(info, dest, expectedSha256,
                    expectedVc, currentVc, verifier, listener);
        } else {
            downloadApkVerified(info == null ? "" : info.apkUrl, dest,
                    expectedSha256, expectedVc, currentVc, verifier,
                    listener);
        }
    }

    /**
     * Split OTA entry (v8.20): binary parts go through the new
     * parallel multi-mirror downloader; legacy base64 parts keep
     * the exact old sequential path below.
     */
    public static void downloadPartsVerified(Info info, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener)
            throws IOException {
        if (isBinaryParts(info)) {
            downloadBinaryPartsParallel(info, dest, expectedSha256,
                    expectedVc, currentVc, verifier, listener);
        } else {
            downloadPartsLegacy(info, dest, expectedSha256,
                    expectedVc, currentVc, verifier, listener);
        }
    }

    // ---------- v8.20 parallel binary parts ----------
    // Boss's TV pulled the 4x20MiB sequential parts from
    // pages.dev at KB/s. Now: ~2MiB parts, six mirrors per part
    // (pages/workers binary + GitHub .b64 twins), mirrors probed
    // and ranked by real speed, 8 parts in parallel, per-part
    // resume files kept across attempts, stall = 15s read
    // timeout then next mirror resuming the same part file.

    static final int PART_THREADS = 8;
    static final int PROBE_BYTES = 131072;
    static final long PROBE_CAP_MS = 6000;
    static final int PART_READ_TIMEOUT_MS = 15000;

    /** dest.partNN.tmp (NN = zero-based, at least 2 digits).
     *  Pure, tested (v8.20). */
    public static String partTmpName(String destName, int index) {
        return destName + ".part"
                + (index < 10 ? "0" + index : String.valueOf(index))
                + ".tmp";
    }

    /** Mirror indices fastest-first; failures (speed<0) last,
     *  original order kept within equal/failed. Pure, tested. */
    public static int[] rankMirrors(long[] speedsBps) {
        Integer[] idx = new Integer[speedsBps.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (a, b) -> {
            long sa = speedsBps[a], sb = speedsBps[b];
            if (sa < 0 && sb < 0) return a - b;
            if (sa < 0) return 1;
            if (sb < 0) return -1;
            if (sa != sb) return sa > sb ? -1 : 1;
            return a - b;
        });
        int[] out = new int[idx.length];
        for (int i = 0; i < idx.length; i++) out[i] = idx[i];
        return out;
    }

    /**
     * Exact per-part sizes, or -1 where unknown. learnedPartSize
     * is the real size of part 0 from a probe Content-Range /
     * Content-Length; with the manifest total that pins every
     * part (all equal except the last). Without it we do NOT
     * guess size/partCount as exact (2MiB parts do not divide
     * that way): resume/416 handling still works, only the
     * skip-complete shortcut needs exact sizes. Pure, tested.
     */
    public static long[] expectedPartSizes(long totalSize, int n,
            long learnedPartSize) {
        long[] out = new long[n];
        java.util.Arrays.fill(out, -1);
        if (n <= 0 || learnedPartSize <= 0) return out;
        if (totalSize > 0) {
            long last = totalSize - learnedPartSize * (n - 1L);
            if (last <= 0 || last > learnedPartSize) {
                // Learned size inconsistent with manifest total
                // (e.g. part 0 was the short one): trust neither.
                java.util.Arrays.fill(out, -1);
                return out;
            }
            for (int i = 0; i < n - 1; i++) out[i] = learnedPartSize;
            out[n - 1] = last;
        } else {
            for (int i = 0; i < n - 1; i++) out[i] = learnedPartSize;
        }
        return out;
    }

    /** Aggregate progress across parallel parts: per-part byte
     *  counts are authoritative (truncates/restarts move the
     *  total backwards honestly), reports throttled, speed is
     *  the same 3:1 EMA the sequential path used. */
    static final class ProgressTracker {
        private final ProgressListener listener;
        private final long total;
        private final long[] partBytes;
        private long done = 0;
        private long lastReportAt = 0;
        private long lastReportBytes = 0;
        private long speedBps = 0;

        ProgressTracker(ProgressListener listener, long total,
                long[] initialPartBytes) {
            this.listener = listener;
            this.total = total;
            this.partBytes = initialPartBytes.clone();
            for (long b : partBytes) done += b;
            lastReportBytes = done;
            lastReportAt = System.currentTimeMillis();
        }

        synchronized void setPart(int index, long actualBytes) {
            done += actualBytes - partBytes[index];
            partBytes[index] = actualBytes;
            reportLocked(false);
        }

        synchronized void reportNow() { reportLocked(true); }

        private void reportLocked(boolean force) {
            if (listener == null) return;
            long now = System.currentTimeMillis();
            if (!force && now - lastReportAt < 200) return;
            if (now > lastReportAt) {
                long inst = (done - lastReportBytes) * 1000L
                        / (now - lastReportAt);
                if (inst < 0) inst = 0;
                speedBps = speedBps == 0 ? inst
                        : (speedBps * 3 + inst) / 4;
            }
            lastReportAt = now;
            lastReportBytes = done;
            int pct = total > 0 ? (int) Math.min(99,
                    Math.max(0, done) * 100 / total) : -1;
            listener.onProgress(pct, Math.max(0, done), total,
                    speedBps);
        }
    }

    static final class ProbeOutcome {
        int[] order;
        long learnedPartSize = -1;
    }

    /**
     * Probe every mirror of part 0 in parallel: Range
     * bytes=0-131071, 6s cap, ranked by effective binary
     * bytes/sec (.b64 wire bytes count 3/4). A failed/slow probe
     * ranks last but the mirror is still tried during download.
     * Probe bytes are discarded (not spliced into part 0).
     */
    static ProbeOutcome probeMirrors(final String[] mirrors) {
        final long[] speeds = new long[mirrors.length];
        final long[] totals = new long[mirrors.length];
        java.util.Arrays.fill(speeds, -1);
        java.util.Arrays.fill(totals, -1);
        Thread[] threads = new Thread[mirrors.length];
        for (int i = 0; i < mirrors.length; i++) {
            final int idx = i;
            threads[i] = new Thread(() -> {
                long startNs = System.nanoTime();
                long bytes = 0;
                Resp resp = null;
                try {
                    resp = openResp(mirrors[idx], 6000, 0,
                            PROBE_BYTES - 1, 4000);
                    totals[idx] = resp.rangeTotal > 0
                            ? resp.rangeTotal
                            : (resp.code == 200 ? resp.length : -1);
                    InputStream in = new BufferedInputStream(
                            resp.in, 16384);
                    byte[] buf = new byte[16384];
                    while (bytes < PROBE_BYTES) {
                        if ((System.nanoTime() - startNs) / 1000000L
                                > PROBE_CAP_MS) break;
                        int want = (int) Math.min(buf.length,
                                PROBE_BYTES - bytes);
                        int n = in.read(buf, 0, want);
                        if (n < 0) break;
                        bytes += n;
                    }
                } catch (IOException | RuntimeException e) {
                    // Partial bytes still give a speed estimate;
                    // zero bytes = failed probe, ranked last.
                } finally {
                    if (resp != null) resp.close();
                }
                if (bytes > 0) {
                    long elapsedNs = Math.max(1,
                            System.nanoTime() - startNs);
                    long effective = isBase64Url(mirrors[idx])
                            ? bytes * 3 / 4 : bytes;
                    speeds[idx] = Math.max(1,
                            effective * 1000000000L / elapsedNs);
                }
            });
            threads[i].setDaemon(true);
            threads[i].start();
        }
        long deadline = System.currentTimeMillis() + PROBE_CAP_MS
                + 1000;
        for (Thread t : threads) {
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) break;
            try { t.join(remain); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        ProbeOutcome out = new ProbeOutcome();
        out.order = rankMirrors(speeds);
        for (int i = 0; i < mirrors.length; i++) {
            if (!isBase64Url(mirrors[i]) && totals[i] > 0) {
                out.learnedPartSize = totals[i];
                break;
            }
        }
        return out;
    }

    private static void downloadBinaryPartsParallel(Info info,
            File dest, String expectedSha256, int expectedVc,
            int currentVc, ArchiveVerifier verifier,
            ProgressListener listener) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        final int n = info.parts.length;
        if (listener != null) listener.onAttempt(0, 1);

        final File[] tmps = new File[n];
        for (int i = 0; i < n; i++) {
            tmps[i] = new File(parent,
                    partTmpName(dest.getName(), i));
        }
        // Resume files are only valid for this exact release:
        // meta pins vc+sha256+size+partCount. Mismatch (or tmps
        // with no meta = stale/foreign) discards them, so an old
        // version's parts can never splice into a new APK.
        File meta = new File(parent, dest.getName() + ".parts.meta");
        String metaWant = info.versionCode + "|" + expectedSha256
                + "|" + info.size + "|" + n;
        String metaHave = null;
        if (meta.isFile() && meta.length() < 4096) {
            try {
                byte[] buf = new byte[(int) meta.length()];
                FileInputStream min = new FileInputStream(meta);
                try {
                    int off = 0, r;
                    while (off < buf.length
                            && (r = min.read(buf, off,
                                    buf.length - off)) > 0) {
                        off += r;
                    }
                    metaHave = new String(buf, 0, off, "UTF-8").trim();
                } finally {
                    min.close();
                }
            } catch (IOException ignored) {}
        }
        if (!metaWant.equals(metaHave)) {
            for (File t : tmps) if (t.exists()) t.delete();
            FileOutputStream mout = new FileOutputStream(meta);
            try {
                mout.write(metaWant.getBytes("UTF-8"));
            } finally {
                mout.close();
            }
        }

        // Mirrors per part (versioned immutable URLs: no cache
        // buster, so CDN Range/resume behaves; the manifest
        // fetch itself is already cache-busted).
        String[][] mirrors = new String[n][];
        for (int i = 0; i < n; i++) {
            mirrors[i] = mirrorUrls(info.parts[i], info.versionCode);
        }
        ProbeOutcome probe = probeMirrors(mirrors[0]);
        final String[][] ranked = new String[n][];
        for (int i = 0; i < n; i++) {
            if (mirrors[i].length == mirrors[0].length) {
                ranked[i] = new String[mirrors[i].length];
                for (int j = 0; j < probe.order.length; j++) {
                    ranked[i][j] = mirrors[i][probe.order[j]];
                }
            } else {
                ranked[i] = mirrors[i];
            }
        }
        final long[] expected = expectedPartSizes(info.size, n,
                probe.learnedPartSize);
        long total = info.size > 0 ? info.size : -1;
        if (total < 0) {
            long sum = 0;
            boolean allKnown = true;
            for (long e : expected) {
                if (e < 0) { allKnown = false; break; }
                sum += e;
            }
            if (allKnown) total = sum;
        }
        long[] initial = new long[n];
        for (int i = 0; i < n; i++) {
            initial[i] = tmps[i].isFile() ? tmps[i].length() : 0;
        }
        final ProgressTracker tracker =
                new ProgressTracker(listener, total, initial);
        tracker.reportNow();

        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(
                        Math.min(PART_THREADS, n));
        java.util.List<java.util.concurrent.Future<?>> futures =
                new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                downloadOnePart(idx, ranked[idx], tmps[idx],
                        expected[idx], tracker);
                return null;
            }));
        }
        pool.shutdown();
        IOException failure = null;
        for (java.util.concurrent.Future<?> f : futures) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                pool.shutdownNow();
                throw new IOException("下载被中断（进度已保存，可续传）");
            } catch (java.util.concurrent.ExecutionException e) {
                if (failure == null) {
                    Throwable c = e.getCause();
                    failure = c instanceof IOException
                            ? (IOException) c
                            : new IOException(String.valueOf(c));
                }
            }
        }
        if (failure != null) {
            // Keep tmps+meta: re-tapping 检查更新 resumes.
            throw new IOException("分片下载失败（进度已保存，"
                    + "重新检查更新可续传）：" + describe(failure),
                    failure);
        }

        // Concat in order, then the same SHA-256 + archive
        // versionCode gates as every earlier path.
        if (dest.exists()) dest.delete();
        java.io.BufferedOutputStream out =
                new java.io.BufferedOutputStream(
                        new FileOutputStream(dest), 65536);
        try {
            byte[] buf = new byte[65536];
            for (File t : tmps) {
                InputStream in = new BufferedInputStream(
                        new FileInputStream(t), 65536);
                try {
                    int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                } finally {
                    in.close();
                }
            }
            out.flush();
        } finally {
            out.close();
        }
        if (info.size > 0 && dest.length() != info.size) {
            // Incomplete part slipped through (chunked EOF with
            // unknown sizes): keep tmps so a retry resumes the
            // short part instead of starting over.
            if (dest.exists()) dest.delete();
            throw new IOException("下载文件不完整（进度已保存，"
                    + "重新检查更新可续传）");
        }
        if (!verifySha256(dest, expectedSha256)) {
            // Corrupt bytes: keeping complete-looking tmps would
            // poison every retry with the same mismatch, so this
            // failure (unlike a network failure) discards them.
            if (dest.exists()) dest.delete();
            for (File t : tmps) if (t.exists()) t.delete();
            if (meta.exists()) meta.delete();
            throw new IOException("下载文件校验失败（分片合并后不符）");
        }
        if (verifier != null && expectedVc > 0) {
            int archiveVc = verifier.archiveVersionCode(dest);
            if (!acceptArchive(archiveVc, expectedVc, currentVc)) {
                if (dest.exists()) dest.delete();
                for (File t : tmps) if (t.exists()) t.delete();
                if (meta.exists()) meta.delete();
                throw new IOException("下载文件校验失败（版本号不符）");
            }
        }
        for (File t : tmps) if (t.exists()) t.delete();
        if (meta.exists()) meta.delete();
        if (listener != null) {
            listener.onProgress(100, dest.length(),
                    total > 0 ? total : dest.length(), 0);
        }
    }

    /** One part across its ranked mirrors; each failure resumes
     *  the same tmp file on the next mirror. */
    private static void downloadOnePart(int index, String[] mirrors,
            File tmp, long expected, ProgressTracker tracker)
            throws IOException {
        if (expected > 0 && tmp.isFile() && tmp.length() == expected) {
            tracker.setPart(index, expected);
            return; // already complete from an earlier attempt
        }
        IOException last = null;
        for (String url : mirrors) {
            try {
                downloadPartFromMirror(index, url, tmp, expected,
                        tracker);
                long after = tmp.isFile() ? tmp.length() : 0;
                tracker.setPart(index, after);
                if (after == 0) throw new IOException("empty part");
                if (expected > 0 && after != expected) {
                    throw new IOException("分片不完整 "
                            + after + "/" + expected);
                }
                return;
            } catch (IOException e) {
                last = e;
                tracker.setPart(index,
                        tmp.isFile() ? tmp.length() : 0);
            }
        }
        throw last != null ? last : new IOException("no part source");
    }

    private static void downloadPartFromMirror(int index, String url,
            File tmp, long expected, ProgressTracker tracker)
            throws IOException {
        if (url == null || !url.startsWith("https://")) {
            throw new IOException("part must be https");
        }
        if (isBase64Url(url)) {
            downloadPartB64(index, url, tmp, expected, tracker);
        } else {
            downloadPartBinary(index, url, tmp, expected, tracker);
        }
    }

    private static void downloadPartBinary(int index, String url,
            File tmp, long expected, ProgressTracker tracker)
            throws IOException {
        long have = tmp.isFile() ? tmp.length() : 0;
        if (expected > 0 && have > expected) {
            truncateTo(tmp, 0);
            tracker.setPart(index, 0);
            have = 0;
        }
        if (expected > 0 && have == expected) return;
        Resp resp;
        try {
            // Range even from 0: learns the real part total and
            // exercises the same path resume uses.
            resp = openResp(url, PART_READ_TIMEOUT_MS, have, -1, 8000);
        } catch (HttpStatusException e) {
            if (e.code == 416 && e.rangeTotal > 0
                    && have == e.rangeTotal) {
                return; // server says: already have it all
            }
            if (e.code == 416 && e.rangeTotal > 0
                    && have > e.rangeTotal) {
                truncateTo(tmp, 0);
                tracker.setPart(index, 0);
            }
            throw e;
        }
        try {
            if (resp.code == 200 && have > 0) {
                // Range ignored: restart this part from scratch
                // with the full body already streaming.
                truncateTo(tmp, 0);
                tracker.setPart(index, 0);
                have = 0;
            }
            if (resp.code == 206 && resp.rangeStart >= 0
                    && resp.rangeStart != have) {
                throw new IOException("Range起点不符 "
                        + resp.rangeStart + "!=" + have);
            }
            boolean gzip = resp.encoding != null && resp.encoding
                    .toLowerCase(java.util.Locale.US).contains("gzip");
            if (gzip && have > 0) {
                // Offsets would be gzip-shifted; next mirror.
                throw new IOException("gzip与续传冲突");
            }
            InputStream in = new BufferedInputStream(resp.in, 65536);
            if (gzip) {
                in = new java.util.zip.GZIPInputStream(in, 65536);
            }
            java.io.BufferedOutputStream out =
                    new java.io.BufferedOutputStream(
                            new FileOutputStream(tmp, true), 65536);
            long written = 0;
            try {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) {
                    if (expected > 0
                            && have + written + r > expected) {
                        out.close();
                        truncateTo(tmp, 0);
                        tracker.setPart(index, 0);
                        throw new IOException("分片超长，已丢弃重下");
                    }
                    out.write(buf, 0, r);
                    written += r;
                    tracker.setPart(index, have + written);
                }
                out.flush();
            } finally {
                out.close();
                in.close();
            }
            if (!gzip && resp.length >= 0 && written != resp.length) {
                throw new IOException("分片中断 "
                        + written + "/" + resp.length);
            }
            if (written == 0 && have == 0) {
                throw new IOException("empty part");
            }
        } finally {
            resp.close();
        }
    }

    private static void downloadPartB64(int index, String url,
            File tmp, long expected, ProgressTracker tracker)
            throws IOException {
        long have = tmp.isFile() ? tmp.length() : 0;
        if (expected > 0 && have > expected) {
            truncateTo(tmp, 0);
            tracker.setPart(index, 0);
            have = 0;
        }
        if (expected > 0 && have == expected) return;
        // Align to a 3-byte group so the .b64 stream can be
        // skipped by whole 4-char groups, then decode-append.
        long aligned = have - (have % 3);
        if (aligned < have) {
            truncateTo(tmp, aligned);
            tracker.setPart(index, aligned);
            have = aligned;
        }
        Resp resp = openResp(url, PART_READ_TIMEOUT_MS, -1, -1, 8000);
        try {
            InputStream in = new BufferedInputStream(resp.in, 65536);
            String enc = resp.encoding;
            if (enc != null && enc.toLowerCase(java.util.Locale.US)
                    .contains("gzip")) {
                in = new java.util.zip.GZIPInputStream(in, 65536);
            }
            final long base = have;
            java.io.BufferedOutputStream fileOut =
                    new java.io.BufferedOutputStream(
                            new FileOutputStream(tmp, true), 65536);
            // Counting wrapper: progress every 64KiB decoded,
            // hard cap at the exact part size when known.
            OutputStream counting = new OutputStream() {
                long written = 0;
                long notified = 0;
                public void write(int b) throws IOException {
                    if (expected > 0 && base + written + 1 > expected) {
                        throw new IOException("分片超长，已丢弃重下");
                    }
                    fileOut.write(b);
                    written++;
                    if (written - notified >= 65536) {
                        notified = written;
                        tracker.setPart(index, base + written);
                    }
                }
                public void write(byte[] b, int off, int len)
                        throws IOException {
                    for (int i = 0; i < len; i++) write(b[off + i]);
                }
                public void flush() throws IOException {
                    fileOut.flush();
                }
                public void close() throws IOException {
                    fileOut.close();
                }
            };
            try {
                decodeBase64StreamSkip(in, counting, base / 3 * 4);
                counting.flush();
            } catch (IOException e) {
                try { counting.close(); } catch (IOException ignored) {}
                if (expected > 0 && tmp.isFile()
                        && tmp.length() > expected) {
                    truncateTo(tmp, 0);
                    tracker.setPart(index, 0);
                }
                throw e;
            }
            counting.close();
            in.close();
            tracker.setPart(index, tmp.isFile() ? tmp.length() : 0);
        } finally {
            resp.close();
        }
    }

    /**
     * Legacy split OTA (base64 parts): download each part sequentially (mirror fallback
     * per part, unique cache-buster), then SHA-256 + archive
     * versionCode gate. Binary parts (CF KV, v8.15) concat
     * directly to the APK; legacy base64 parts concatenate as
     * text and stream-decode. Progress is aggregate.
     */
    private static void downloadPartsLegacy(Info info, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener)
            throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        boolean binary = isBinaryParts(info);
        File b64tmp = new File(parent, dest.getName()
                + (binary ? ".part.tmp" : ".b64.tmp"));
        long totalEst = binary
                ? (info.size > 0 ? info.size : -1)
                : (info.b64Size > 0 ? info.b64Size
                        : (info.size > 0 ? info.size * 4 / 3 : -1));
        try {
            if (b64tmp.exists()) b64tmp.delete();
            long offset = 0;
            for (int p = 0; p < info.parts.length; p++) {
                // Only signal the first part: UI onAttempt resets
                // its progress bar, later parts must not rewind it.
                if (listener != null && p == 0)
                    listener.onAttempt(0, 1);
                offset += downloadPart(info.parts[p], b64tmp, offset,
                        totalEst, listener);
            }
            if (dest.exists()) dest.delete();
            if (binary) {
                // Parts already are the APK bytes in order.
                if (!b64tmp.renameTo(dest)) {
                    InputStream in = new BufferedInputStream(
                            new FileInputStream(b64tmp), 65536);
                    java.io.BufferedOutputStream out =
                            new java.io.BufferedOutputStream(
                                    new FileOutputStream(dest), 65536);
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        out.flush();
                    } finally {
                        out.close();
                        in.close();
                    }
                }
            } else {
                InputStream in = new BufferedInputStream(
                        new FileInputStream(b64tmp), 65536);
                java.io.BufferedOutputStream out =
                        new java.io.BufferedOutputStream(
                                new FileOutputStream(dest), 65536);
                try {
                    decodeBase64Stream(in, out);
                    out.flush();
                } finally {
                    out.close();
                    in.close();
                }
            }
            if (!verifySha256(dest, expectedSha256)) {
                if (dest.exists()) dest.delete();
                throw new IOException("下载文件校验失败（分片合并后不符）");
            }
            if (verifier != null && expectedVc > 0) {
                int archiveVc = verifier.archiveVersionCode(dest);
                if (!acceptArchive(archiveVc, expectedVc, currentVc)) {
                    if (dest.exists()) dest.delete();
                    throw new IOException("下载文件校验失败（版本号不符）");
                }
            }
            if (listener != null)
                listener.onProgress(100, offset, totalEst, 0);
        } finally {
            if (b64tmp.exists()) b64tmp.delete();
        }
    }

    /** Append one part's base64 text to b64tmp; returns bytes added.
     *  On mirror failure the file is truncated back to offset. */
    private static long downloadPart(String partUrl, File b64tmp,
            long offset, long totalEst, ProgressListener listener)
            throws IOException {
        IOException last = null;
        String[] sources = mirrorUrls(partUrl);
        for (int i = 0; i < sources.length; i++) {
            try {
                truncateTo(b64tmp, offset);
                return downloadPartFrom(
                        uniqueAttemptUrl(sources[i], i), b64tmp,
                        offset, totalEst, listener);
            } catch (IOException e) {
                last = e;
            }
        }
        truncateTo(b64tmp, offset);
        throw last != null ? last : new IOException("no part source");
    }

    private static void truncateTo(File f, long len) throws IOException {
        java.io.RandomAccessFile raf =
                new java.io.RandomAccessFile(f, "rw");
        try {
            raf.setLength(len);
        } finally {
            raf.close();
        }
    }

    private static long downloadPartFrom(String url, File b64tmp,
            final long offset, final long totalEst,
            final ProgressListener listener) throws IOException {
        if (url == null || !url.startsWith("https://")) {
            throw new IOException("part must be https");
        }
        Resp resp = openResp(url, 30000);
        try {
            // Aggregate progress: offset + this part's wire bytes
            // against the estimated total size. Wire bytes
            // undercount under gzip, so cap below 100 until done.
            ProgressListener agg = listener == null ? null
                    : new ProgressListener() {
                        public void onProgress(int pct, long done,
                                long total, long speed) {
                            long all = offset + done;
                            int p = totalEst > 0 ? (int) Math.min(99,
                                    all * 100 / totalEst) : -1;
                            listener.onProgress(p, all, totalEst, speed);
                        }
                    };
            CountingInputStream wire = new CountingInputStream(
                    new BufferedInputStream(resp.in, 65536),
                    -1, agg);
            InputStream in = wire;
            String enc = resp.encoding;
            if (enc != null && enc.toLowerCase(java.util.Locale.US)
                    .contains("gzip")) {
                in = new java.util.zip.GZIPInputStream(wire, 65536);
            }
            java.io.BufferedOutputStream out =
                    new java.io.BufferedOutputStream(
                            new FileOutputStream(b64tmp, true), 65536);
            long written = 0;
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    written += n;
                }
                out.flush();
            } finally {
                out.close();
                in.close();
            }
            if (written == 0) throw new IOException("empty part");
            return written;
        } finally {
            resp.close();
        }
    }

    /**
     * Delete cached update artifacts (.apk/.b64) in a dir. v4.4.
     * v8.20: per-part resume files (dest.partNN.tmp) and their
     * .parts.meta survive, otherwise the UI's pre-download cache
     * clear would wipe the very progress resume exists for; the
     * meta check in the downloader discards stale-version parts.
     */
    public static void clearUpdateCache(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.US);
            if (!f.isFile()) continue;
            if (n.matches(".*\\.part\\d+\\.tmp")
                    || n.endsWith(".parts.meta")) continue;
            if (n.endsWith(".apk") || n.endsWith(".b64")
                    || n.endsWith(".tmp")) f.delete();
        }
    }

    private static void downloadApkFrom(String apkUrl, File dest,
                                   ProgressListener listener) throws IOException {
        downloadApkFrom(apkUrl, dest, listener, -1);
    }

    /** v8.20.08 expectedWireTotal: jsDelivr combine sends no
     *  Content-Length (chunked), so percent was always -1 and
     *  the progress bar never moved (boss). Caller passes the
     *  known wire size (delta b64 = ceil(deltaSize/3)*4). */
    private static void downloadApkFrom(String apkUrl, File dest,
                                   ProgressListener listener,
                                   long expectedWireTotal)
            throws IOException {
        if (apkUrl == null || !apkUrl.startsWith("https://")) {
            throw new IOException("apkUrl must be https");
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        Resp resp = openResp(apkUrl, 30000);
        try {
            long total = resp.length > 0 ? resp.length
                    : expectedWireTotal;
            CountingInputStream wire = new CountingInputStream(
                    new BufferedInputStream(resp.in, 65536),
                    total, listener);
            InputStream in = wire;
            String enc = resp.encoding;
            if (enc != null && enc.toLowerCase(java.util.Locale.US)
                    .contains("gzip")) {
                in = new java.util.zip.GZIPInputStream(wire, 65536);
            }
            java.io.BufferedOutputStream out = new java.io.BufferedOutputStream(
                    new FileOutputStream(dest), 65536);
            try {
                if (isBase64Url(apkUrl)) {
                    // Progress tracks downloaded .b64 wire bytes;
                    // decoded APK lands in dest for SHA-256 + install.
                    decodeBase64Stream(
                            new BufferedInputStream(in, 65536), out);
                } else {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
                out.flush();
            } finally {
                out.close();
                in.close();
            }
            if (listener != null)
                listener.onProgress(100, wire.done, total, 0);
        } finally {
            resp.close();
        }
    }
}

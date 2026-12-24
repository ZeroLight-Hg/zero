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
 * Hosting: the public GitHub repo Zzzsfrefg/tv-movie-shell (main)
 * holds update.json + TvMovie.apk.b64. The APK is stored as
 * base64 text (the publishing channel only carries text files), so
 * an apkUrl ending in .b64 is stream-decoded back to the APK before
 * SHA-256 verification. Plain .apk URLs are downloaded as-is.
 */
public final class UpdateChecker {

    // v4.6: raw primary. jsDelivr @main served an ancient cached
    // .b64, so every OTA downloaded twice (CDN mismatch, then raw)
    // or failed verification. jsDelivr stays only as fallback.
    public static final String UPDATE_JSON_URL =
            "https://raw.githubusercontent.com/Zzzsfrefg/tv-movie-shell/main/update.json";
    public static final String UPDATE_JSON_URL_FALLBACK =
            "https://cdn.jsdelivr.net/gh/Zzzsfrefg/tv-movie-shell@main/update.json";
    public static final String[] UPDATE_JSON_URLS = {
            UPDATE_JSON_URL, UPDATE_JSON_URL_FALLBACK};

    /**
     * Download mirrors for an apkUrl: raw first, jsDelivr only as
     * fallback (v4.6, CDN cache served ancient .b64 -> double
     * download). Pure, tested. Non-GitHub URLs pass through alone.
     */
    public static String[] mirrorUrls(String apkUrl) {
        if (apkUrl == null) return new String[0];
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
        public long size;     // decoded APK bytes (progress estimate)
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
        info.size = extractLong(json, "size");
        info.b64Size = extractLong(json, "b64Size");
        for (String part : info.parts) {
            if (!part.startsWith("https://")) {
                throw new IllegalArgumentException("part must be https");
            }
        }
        if (info.versionCode <= 0) {
            throw new IllegalArgumentException("missing versionCode");
        }
        if (!info.apkUrl.startsWith("https://")) {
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
        // v3.1: query BOTH raw + jsDelivr and take the highest
        // versionCode. jsDelivr @main cache can serve a stale old
        // update.json with HTTP 200, so fallback-on-failure missed
        // new versions (user stuck on v2.9, mirror served vc18).
        Info best = null;
        IOException last = null;
        for (String base : UPDATE_JSON_URLS) {
            try {
                best = pickHighest(best, fetchInfoFrom(base));
            } catch (IOException e) {
                last = e;
            }
        }
        if (best != null) return best;
        throw last != null ? last : new IOException("no update source");
    }

    private static Info fetchInfoFrom(String base) throws IOException {
        HttpURLConnection conn = openGet(
                uniqueAttemptUrl(base, 0)); // unique cache-bust
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 256 * 1024) {
                    throw new IOException("update info too large");
                }
            }
            in.close();
            return parse(new String(out.toByteArray(), "UTF-8"));
        } finally {
            conn.disconnect();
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
        InputStream src = in instanceof BufferedInputStream
                ? in : new BufferedInputStream(in);
        int[] quad = new int[4];
        int count = 0;   // symbols (incl. padding) in current group
        int padding = 0; // '=' seen in current group
        long written = 0;
        boolean finished = false; // a padded (final) group was decoded
        int c;
        while ((c = src.read()) != -1) {
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') continue;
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
        if (count != 0) {
            throw new IOException("truncated base64 data");
        }
        if (written == 0) {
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
     * v6.1 split OTA: download each .b64 part sequentially (raw
     * first, jsDelivr fallback per part, unique cache-buster),
     * concatenate the base64 text, stream-decode to dest, then the
     * same SHA-256 + archive versionCode gate as single-file OTA.
     * Progress is aggregate across all parts.
     */
    public static void downloadPartsVerified(Info info, File dest,
            String expectedSha256, int expectedVc, int currentVc,
            ArchiveVerifier verifier, ProgressListener listener)
            throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File b64tmp = new File(parent, dest.getName() + ".b64.tmp");
        long totalEst = info.b64Size > 0 ? info.b64Size
                : (info.size > 0 ? info.size * 4 / 3 : -1);
        try {
            if (b64tmp.exists()) b64tmp.delete();
            long offset = 0;
            for (int p = 0; p < info.parts.length; p++) {
                if (listener != null)
                    listener.onAttempt(p, info.parts.length);
                offset += downloadPart(info.parts[p], b64tmp, offset,
                        totalEst, listener);
            }
            if (dest.exists()) dest.delete();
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
        HttpURLConnection conn = openGet(url);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Accept-Encoding", "gzip");
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            // Aggregate progress: offset + this part's wire bytes
            // against the estimated total base64 size. Wire bytes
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
                    new BufferedInputStream(conn.getInputStream(), 65536),
                    -1, agg);
            InputStream in = wire;
            String enc = conn.getHeaderField("Content-Encoding");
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
            conn.disconnect();
        }
    }

    /** Delete cached update artifacts (.apk/.b64) in a dir. v4.4. */
    public static void clearUpdateCache(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.US);
            if (f.isFile() && (n.endsWith(".apk") || n.endsWith(".b64")
                    || n.endsWith(".tmp"))) f.delete();
        }
    }

    private static void downloadApkFrom(String apkUrl, File dest,
                                   ProgressListener listener) throws IOException {
        if (apkUrl == null || !apkUrl.startsWith("https://")) {
            throw new IOException("apkUrl must be https");
        }
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        HttpURLConnection conn = openGet(apkUrl);
        conn.setReadTimeout(30000);
        // .b64 text compresses well; ask GitHub raw for gzip so the
        // wire transfer is ~25% smaller (progress counts wire bytes).
        conn.setRequestProperty("Accept-Encoding", "gzip");
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            long total = conn.getContentLength();
            CountingInputStream wire = new CountingInputStream(
                    new BufferedInputStream(conn.getInputStream(), 65536),
                    total, listener);
            InputStream in = wire;
            String enc = conn.getHeaderField("Content-Encoding");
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
            conn.disconnect();
        }
    }
}

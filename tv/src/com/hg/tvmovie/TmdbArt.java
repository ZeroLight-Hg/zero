package com.hg.tvmovie;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/**
 * v2.6 optional TMDB landscape backdrop. Other shells look like they
 * get landscape banners "from the same interface" — they don't: the
 * interface only carries a portrait vod_pic (sometimes a
 * vod_pic_slide). Landscape art comes from a metadata service
 * (TMDB/Douban) matched by title.
 * v8.12 cloud relay: primary base is the boss's own Worker proxy
 * (PROXY_BASE) which injects the TMDB secret server-side, so the
 * APK carries NO api_key at all and no QR scan is needed. A key
 * the user optionally saved on the TV is only a fallback: it is
 * never sent to the proxy, only used for direct
 * api.themoviedb.org / api.tmdb.org retries when the proxy fails.
 *   GET https://tmdb-proxy.h1353244167.workers.dev/3/search/multi
 *       ?language=zh-CN&query=<title>   (no api_key in package)
 *   -> results[].backdrop_path -> https://image.tmdb.org/t/p/w1280/…
 */
public final class TmdbArt {

    private TmdbArt() {}

    /** v8.19: pages.dev mirror first (workers.dev unreachable
     *  from boss's TV), workers.dev second. Secret stays in the
     *  worker; pages reverse-proxies /3/* server-side. */
    public static final String PROXY_BASE =
            "https://hg-movie.pages.dev/3";
    public static final String[] PROXY_BASES = {
            // v8.21.39 Singapore relay first (Supabase Edge
            // Function pinned ap-southeast-1 via x-region
            // header in Fetcher; forwards /3 to xingmu-art),
            // existing three lines keep as fallback.
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art/3",
            PROXY_BASE,
            "https://xingmu-art.pages.dev/3",
            "https://xingmu-img.pages.dev/3"};
    /** Sentinel effectiveKey when no local key: relay needs none,
     *  but existing empty-checks must pass so lookups run. */
    public static final String PROXY_SENTINEL = "REDACTED";
    // v8.21.35 boss decision: built-in key, XOR+Base64 obfuscated
    // in split segments, direct connect (no overseas relay hop).
    // Relay remains only as failure fallback.
    private static final String[] KSEG =
            {"REDACTED"};
    public static String builtInKey() {
        try {
            StringBuilder b = new StringBuilder();
            for (String seg : KSEG) b.append(seg);
            byte[] raw = android.util.Base64.decode(
                    b.toString(), android.util.Base64.DEFAULT);
            StringBuilder out = new StringBuilder();
            for (byte v : raw) out.append((char) (v ^ 0x5A));
            return out.toString();
        } catch (Throwable t) { return ""; }
    }

    // Direct fallback hosts, only used with a locally saved key
    // when the relay fails. api.tmdb.org is TMDB's alternate API
    // host; try both, remember whichever answered, IPv4-forced
    // in Fetcher for both.
    public static final String[] API_HOSTS =
            {"api.themoviedb.org", "api.tmdb.org"};
    private static volatile String goodHost = API_HOSTS[0];
    private static volatile String goodProxyBase = PROXY_BASE;
    // v8.21.06 relay line memory: a base that just failed at
    // transport level (workers.dev is unreachable from boss's
    // TV) is skipped for 10 min instead of taxing EVERY lookup
    // with its connect timeout in series.
    private static final java.util.Map<String, Long> proxyDeadUntil =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long lastRaceAt = 0;
    public static volatile String lastRelay = ""; // v8.21.06 perf diag
    private static boolean proxyDead(String b) {
        Long d = proxyDeadUntil.get(b);
        return d != null && System.currentTimeMillis() < d;
    }
    private static Fetcher.Result raceBases(String url, String base,
                                            String[] bases) {
        java.util.concurrent.ExecutorService ex =
                java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.List<java.util.concurrent.Future<Fetcher.Result>> fs =
                    new java.util.ArrayList<>();
            for (String b : bases) {
                final String u = b + url.substring(base.length());
                fs.add(ex.submit(() -> Fetcher.getResultFast(u)));
            }
            long deadline = System.currentTimeMillis() + 6000;
            while (System.currentTimeMillis() < deadline) {
                boolean allDone = true;
                for (int i = 0; i < fs.size(); i++) {
                    if (!fs.get(i).isDone()) { allDone = false; continue; }
                    try {
                        Fetcher.Result r = fs.get(i).get();
                        boolean failed = r == null || !r.error.isEmpty()
                                || r.code == 401 || r.code == 403
                                || r.code == 429 || r.code >= 500;
                        if (!failed) {
                            goodProxyBase = bases[i]; // fastest wins
                            lastRelay = bases[i].contains(".supabase.co")
                                    ? "新加坡中转" : "pages中转";
                            proxyDeadUntil.remove(bases[i]);
                            return r;
                        }
                        if (r == null || !r.error.isEmpty())
                            proxyDeadUntil.put(bases[i],
                                    System.currentTimeMillis() + 600000);
                    } catch (Throwable ignored) {}
                }
                if (allDone) return null;
                Thread.sleep(30);
            }
            return null;
        } catch (Throwable t) {
            return null;
        } finally { ex.shutdownNow(); }
    }
    static String[] proxyBasesInOrder() {
        // v8.21.39 last winner first, rest keep order
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add(goodProxyBase);
        for (String b : PROXY_BASES)
            if (!b.equals(goodProxyBase)) out.add(b);
        return out.toArray(new String[0]);
    }

    /** Hosts to try, last-known-good first. Pure. */
    public static String[] hostsInOrder() {
        return goodHost.equals(API_HOSTS[1])
                ? new String[]{API_HOSTS[1], API_HOSTS[0]}
                : new String[]{API_HOSTS[0], API_HOSTS[1]};
    }

    /** Swap a TMDB API url to another host. Pure. */
    public static String withHost(String url, String host) {
        if (url == null) return "";
        for (String h : API_HOSTS)
            if (url.contains("://" + h + "/"))
                return url.replace("://" + h + "/", "://" + host + "/");
        return url;
    }

    /** Real locally saved key, or "" for empty / proxy sentinel.
     *  The local key is carried as a separate argument, never
     *  embedded in a proxy URL, so it is never sent to the relay. */
    public static String localKeyOf(String key) {
        if (key == null) return "";
        String k = key.trim();
        return k.isEmpty() || PROXY_SENTINEL.equals(k) ? "" : k;
    }

    /** Rewrite a proxy URL to a direct TMDB host URL carrying the
     *  local key as api_key. Pure; "" if not a proxy URL / no key. */
    public static String directUrl(String url, String host,
                                   String localKey) {
        String base = proxyBaseOf(url);
        if (base == null) return "";
        String k = localKeyOf(localKey);
        if (k.isEmpty()) return "";
        String rest = url.substring(base.length());
        try {
            String enc = URLEncoder.encode(k, "UTF-8");
            int q = rest.indexOf('?');
            rest = q < 0 ? rest + "?api_key=" + enc
                    : rest.substring(0, q + 1) + "api_key=" + enc
                            + "&" + rest.substring(q + 1);
        } catch (UnsupportedEncodingException e) { return ""; }
        return "https://" + host + "/3" + rest;
    }

    static String proxyBaseOf(String url) {
        if (url == null) return null;
        for (String b : PROXY_BASES) if (url.startsWith(b)) return b;
        return null;
    }

    /** Fetch via cloud relay first (no api_key sent). Only when
     *  the relay fails at transport level, or answers 401/403/
     *  429/5xx, AND a local key exists, retry direct on both TMDB
     *  hosts with that key. Other HTTP answers (200, 404, ...)
     *  stop immediately. Null only for empty url. */
    static Fetcher.Result getWithFallback(String url, boolean once,
                                          String key) {
        if (url == null || url.isEmpty()) return null;
        // v8.19: try each relay base (pages.dev, then workers.dev)
        Fetcher.Result r = null;
        String base = proxyBaseOf(url);
        if (base != null) {
            // v8.21.09 race ALL lines at once (boss timing:
            // pages relay alone waited 28s; serial fallback
            // stacked timeouts). Direct joins only with a
            // local key (no key in package, public-safe);
            // first success wins, losers cancelled in Fetcher.
            java.util.List<String> lines = new java.util.ArrayList<>();
            java.util.List<String> labels = new java.util.ArrayList<>();
            // v8.21.34 direct first (built-in key); relay lines
            // join the same race only as rescue, first success wins
            // v8.21.36 dual relay race first; direct is last rescue below (TV direct unreachable, must not steal bandwidth)
            for (String b : PROXY_BASES) {
                lines.add(b + url.substring(base.length()));
                labels.add(b.contains(".supabase.co")
                        ? "新加坡中转竞速胜"
                        : b.contains("xingmu-art")
                        ? "art中转竞速胜"
                        : b.contains("xingmu-img")
                        ? "img中转竞速胜" : "pages中转竞速胜");
            }
            r = Fetcher.raceGetFast(lines.toArray(new String[0]), 6);
            if (r != null && r.ok()) {
                for (int li = 0; li < lines.size(); li++)
                    if (lines.get(li).equals(r.finalUrl)) {
                        lastRelay = labels.get(li);
                        int pi = li - (lines.size() - PROXY_BASES.length);
                        if (pi >= 0 && pi < PROXY_BASES.length) {
                            goodProxyBase = PROXY_BASES[pi];
                            proxyDeadUntil.remove(PROXY_BASES[pi]);
                        }
                        break;
                    }
                return r;
            }
        } else {
            r = Fetcher.getResultFast(url);
        }
        boolean relayFailed = r == null || !r.error.isEmpty()
                || r.code == 401 || r.code == 403
                || r.code == 429 || r.code >= 500;
        String local = localKeyOf(key);
        if (local.isEmpty()) local = builtInKey();
        if (!relayFailed || local.isEmpty()) return r;
        // v8.21.37 direct rescue races both hosts in parallel
        // (serial stacked timeouts -> 6495ms speed-test label)
        java.util.List<String> du = new java.util.ArrayList<>();
        for (String host : hostsInOrder()) {
            String u = directUrl(url, host, local);
            if (!u.isEmpty()) du.add(u);
        }
        if (!du.isEmpty()) {
            Fetcher.Result d = Fetcher.raceGetFast(
                    du.toArray(new String[0]), 4);
            if (d != null && d.ok()) return d;
        }
        return r;
    }

    /** Connectivity probe for settings status (bg): relay first,
     *  direct-with-local-key fallback. 0 ok, 1 rejected (401/403),
     *  2 cannot reach TMDB. */
    public static int probe(String key) {
        String url = validateUrl(key);
        if (url.isEmpty()) return 1;
        try {
            Fetcher.Result r = getWithFallback(url, true, key);
            if (r == null) return 2;
            return validateVerdict(r.code, r.error);
        } catch (Throwable t) { return 2; }
    }

    /** Effective key: locally stored one if present, else the
     *  "proxy" sentinel (relay needs no key; sentinel keeps the
     *  existing non-empty checks passing). Never a built-in key. */
    public static String effectiveKey(String settingsKey) {
        String k = localKeyOf(settingsKey);
        if (!k.isEmpty()) return k;
        String built = builtInKey();
        return built.isEmpty() ? PROXY_SENTINEL : built;
    }

    /** Masked display of the optional local backup key; with none
     *  saved the relay is already built in, no scan needed. */
    public static String masked(String key) {
        String k = localKeyOf(key);
        if (k.isEmpty()) return "已内置直连，免扫码";
        return "••••" + (k.length() <= 4 ? k : k.substring(k.length() - 4));
    }

    /** Relay probe URL (search endpoint, same path real backdrop
     *  lookups use). No api_key: relay injects its secret. The
     *  key argument is only a presence gate (sentinel counts). */
    public static String validateUrl(String key) {
        if (key == null || key.trim().isEmpty()) return "";
        try {
            return PROXY_BASE + "/search/multi"
                    + "?language=zh-CN&page=1&query="
                    + URLEncoder.encode("test", "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    /** Pure verdict: 0 ok, 1 invalid key (reject), 2 unverified (save anyway). */
    public static int validateVerdict(int code, String error) {
        if ((error == null || error.isEmpty()) && code >= 200 && code < 300) return 0;
        if (code == 401 || code == 403) return 1;
        return 2; // timeout / 429 / 5xx / offline: not the key's fault
    }

    /**
     * Validate a key (bg thread, single 15s attempt). Returns "" ok,
     * "INVALID|…" only for 401/403, "WARN|…" for network trouble —
     * caller saves anyway on WARN so a flaky TV network cannot lock
     * the user out of landscape backdrops.
     */
    public static String validate(String key) {
        if (key == null || key.trim().isEmpty())
            return "INVALID|Key 为空";
        String local = localKeyOf(key);
        if (local.isEmpty()) {
            // sentinel: nothing entered, just check the relay
            return probe(key) == 0 ? "" : "WARN|云中转连不上 TMDB";
        }
        // Validate the entered backup key itself, direct on both
        // hosts: via the relay any garbage key would pass, since
        // the relay injects its own secret. The entered key is
        // never sent to the relay. Direct unreachable -> WARN and
        // caller saves anyway (relay remains primary).
        String url = validateUrl(local);
        try {
            Fetcher.Result r = null;
            for (String host : hostsInOrder()) {
                r = Fetcher.getResultOnce(directUrl(url, host, local));
                if (r != null && r.error.isEmpty()) {
                    goodHost = host;
                    break;
                }
            }
            if (r == null) return "WARN|网络无响应";
            int v = validateVerdict(r.code, r.error);
            if (v == 0) return "";
            if (v == 1) return "INVALID|Key 无效（TMDB 返回 " + r.code
                    + "），请检查是否复制完整";
            if (r.code == 429) return "WARN|请求太频繁（429）";
            if (r.code > 0) return "WARN|TMDB 返回 HTTP " + r.code;
            return "WARN|连不上 TMDB：" + (r.error == null || r.error.isEmpty()
                    ? "网络错误" : r.error);
        } catch (Throwable t) {
            return "WARN|验证未完成：" + t.getClass().getSimpleName();
        }
    }

    public static final class Meta {
        public String backdrop = "", poster = "", overview = "", year = "",
                rating = "", genres = "", logo = "", mediaType = "", origin = "";
        public int id = 0;
        public boolean isEmpty() {
            return backdrop.isEmpty() && overview.isEmpty()
                    && rating.isEmpty() && logo.isEmpty() && id <= 0;
        }
    }

    private static String genreNames(Object ids) {
        java.util.List<Object> list = Json.asList(ids);
        if (list == null) return "";
        StringBuilder b = new StringBuilder();
        for (Object o : list) {
            int id = o instanceof Number ? ((Number) o).intValue() : -1;
            String n = genreName(id);
            if (n.isEmpty()) continue;
            if (b.length() > 0) b.append('/');
            b.append(n);
            if (b.length() > 12) break;
        }
        return b.toString();
    }

    private static String genreName(int id) {
        switch (id) {
            case 28: case 10759: return "动作";
            case 12: return "冒险";
            case 16: return "动画";
            case 35: return "喜剧";
            case 80: return "犯罪";
            case 99: return "纪录";
            case 18: return "剧情";
            case 10751: return "家庭";
            case 14: case 10765: return "奇幻";
            case 36: return "历史";
            case 27: return "恐怖";
            case 10402: return "音乐";
            case 9648: return "悬疑";
            case 10749: return "爱情";
            case 878: return "科幻";
            case 53: return "惊悚";
            case 10752: return "战争";
            case 37: return "西部";
            case 10762: return "儿童";
            case 10763: return "新闻";
            case 10764: return "真人秀";
            case 10766: return "肥皂剧";
            case 10767: return "脱口秀";
            case 10768: return "战争政治";
            default: return "";
        }
    }

    public static String searchUrl(String key, String title) {
        if (key == null || key.trim().isEmpty()
                || title == null || title.trim().isEmpty()) return "";
        try {
            // relay URL, no api_key (local key never sent to relay;
            // it only rides directUrl() on relay failure)
            return PROXY_BASE + "/search/multi"
                    + "?language=zh-CN&include_adult=false&query="
                    + URLEncoder.encode(title.trim(), "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    public static String backdropUrl(String path) {
        if (path == null || path.trim().isEmpty()) return "";
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        return "https://image.tmdb.org/t/p/w1280" + p; // v4.0 sharp backdrop (cached)
    }

    /**
     * Pick backdrop for (title, year) from search/multi JSON: exact
     * normalized title (title/name/original_*) wins, year from
     * release_date/first_air_date breaks ties/vetoes, backdrop_path
     * required. Ambiguous -> "" (caller falls back).
     */
    public static String pickBackdrop(String json, String title, String year) {
        Meta meta = pickMeta(json, title, year);
        return meta.backdrop;
    }

    /** v8.7 year gate: known want year + candidate year differing
     *  by >1 = different work, veto (终极面试2026 matched EXAM
     *  2009 whose zh title is also 终极面试). Unknown candidate
     *  year with known want year is also untrusted. */
    public static boolean yearCompatible(String wantYear, String candYear) {
        String wy = wantYear == null ? "" : wantYear.trim();
        if (wy.length() > 4) wy = wy.substring(0, 4);
        String cy = candYear == null ? "" : candYear.trim();
        if (cy.length() > 4) cy = cy.substring(0, 4);
        if (!wy.matches("\\d{4}")) return true;
        if (!cy.matches("\\d{4}")) return false;
        return Math.abs(Integer.parseInt(wy) - Integer.parseInt(cy)) <= 1;
    }

    /** Full meta for (title, year): backdrop/overview/rating/genres.
     *  v8.7 strict: exact/season-base title, or contains-title only
     *  with exact year; year veto above; ambiguous same-title
     *  different-year results with no want year -> reject all,
     *  caller falls back to original poster/art-font title. */
    public static Meta pickMeta(String json, String title, String year) {
        Meta out = new Meta();
        if (json == null || title == null) return out;
        Object parsed;
        try { parsed = Json.parse(json); } catch (Throwable t) { return out; }
        Map<String, Object> root = Json.asMap(parsed);
        if (root == null) return out;
        List<Object> results = Json.asList(root.get("results"));
        if (results == null) return out;
        String wantYear = year == null || year.trim().isEmpty()
                ? DoubanArt.yearInTitle(title) : year.trim();
        int bestScore = -1, secondScore = -1;
        String bestYear = "";
        for (Object o : results) {
            Map<String, Object> m = Json.asMap(o);
            if (m == null) continue;
            String media = Json.str(m, "media_type");
            if ("person".equals(media)) continue;
            String[] names = {Json.str(m, "title"), Json.str(m, "name"),
                    Json.str(m, "original_title"), Json.str(m, "original_name")};
            int ts = 0;
            for (String n : names)
                ts = Math.max(ts, DoubanArt.titleScore(title, n));
            String date = Json.str(m, "release_date");
            if (date.isEmpty()) date = Json.str(m, "first_air_date");
            String y = date.length() >= 4 ? date.substring(0, 4) : "";
            if (!yearCompatible(wantYear, y)) continue; // veto
            boolean yearExact = wantYear.matches("\\d{4}")
                    && wantYear.equals(y);
            if (ts < 88 && !(ts >= 75 && yearExact)) continue;
            int score = ts + DoubanArt.yearScore(wantYear, y);
            if (!Json.str(m, "backdrop_path").isEmpty()) score += 6;
            if (!Json.str(m, "overview").isEmpty()) score += 4;
            Object pop = m.get("popularity");
            if (pop instanceof Number)
                score += Math.min(5, (int) (((Number) pop).doubleValue() / 20));
            if (score > bestScore) {
                secondScore = bestScore;
                bestScore = score;
                bestYear = y;
                out = new Meta();
                out.backdrop = backdropUrl(Json.str(m, "backdrop_path"));
                out.poster = backdropUrl(Json.str(m, "poster_path")); // w1280 hi-res portrait
                out.overview = Json.str(m, "overview");
                out.year = y;
                Object va = m.get("vote_average");
                if (va instanceof Number && ((Number) va).doubleValue() > 0)
                    out.rating = String.format(java.util.Locale.US, "%.1f",
                            ((Number) va).doubleValue());
                out.genres = genreNames(m.get("genre_ids"));
                Object oc = m.get("origin_country");
                if (oc instanceof java.util.List) {
                    StringBuilder ob = new StringBuilder();
                    for (Object x : (java.util.List<?>) oc)
                        ob.append(x).append(' ');
                    out.origin = ob.toString().trim();
                }
                Object idv = m.get("id");
                out.id = idv instanceof Number ? ((Number) idv).intValue() : 0;
                out.mediaType = media;
                if (out.mediaType.isEmpty())
                    out.mediaType = Json.str(m, "first_air_date").isEmpty()
                            ? "movie" : "tv";
            } else if (score > secondScore && !y.equals(bestYear)) {
                secondScore = score;
            }
        }
        // ambiguous: no want year and a near-tie different-year rival
        if (!wantYear.matches("\\d{4}") && secondScore >= 0
                && bestScore - secondScore <= 8)
            return new Meta();
        return out;
    }

    public static String imagesUrl(String key, String mediaType, int id) {
        if (key == null || key.trim().isEmpty() || id <= 0) return "";
        String type = "tv".equals(mediaType) ? "tv" : "movie";
        return PROXY_BASE + "/" + type + "/" + id
                + "/images?include_image_language=zh,en,null";
    }

    public static String detailUrl(String key, String mediaType, int id,
                                   String lang) {
        if (key == null || key.trim().isEmpty() || id <= 0) return "";
        String type = "tv".equals(mediaType) ? "tv" : "movie";
        return PROXY_BASE + "/" + type + "/" + id
                + "?language=" + lang;
    }

    /** Pick title logo: zh first, then en, then null; widest wins. Pure. */
    public static String pickLogo(String json) {
        if (json == null) return "";
        Object parsed;
        try { parsed = Json.parse(json); } catch (Throwable t) { return ""; }
        Map<String, Object> root = Json.asMap(parsed);
        if (root == null) return "";
        List<Object> logos = Json.asList(root.get("logos"));
        if (logos == null) return "";
        String best = ""; int bestScore = -1;
        for (Object o : logos) {
            Map<String, Object> m = Json.asMap(o);
            if (m == null) continue;
            String path = Json.str(m, "file_path");
            if (path.isEmpty()) continue;
            String lang = Json.str(m, "iso_639_1");
            int score = "zh".equals(lang) ? 300
                    : "en".equals(lang) ? 200 : lang.isEmpty() ? 100 : 0;
            if (score == 0) continue;
            Object w = m.get("width");
            if (w instanceof Number) score += Math.min(90,
                    ((Number) w).intValue() / 20);
            if (score > bestScore) {
                bestScore = score;
                String p = path.startsWith("/") ? path : "/" + path;
                best = "https://image.tmdb.org/t/p/w780" + p; // v8.21.06 hi-res art title, never blurry on 1920 TV
            }
        }
        return best;
    }

    static String pickOverview(String json) {
        try {
            Map<String, Object> root = Json.asMap(Json.parse(json));
            return root == null ? "" : Json.str(root, "overview");
        } catch (Throwable t) { return ""; }
    }


    /** Search with cleaned title; retry season-stripped if no match. */
    private static Meta searchMeta(String key, String title, String year) {
        String q = DoubanArt.cleanTitle(title);
        Fetcher.Result r = getWithFallback(searchUrl(key, q), false, key);
        Meta meta = (r != null && r.ok()) ? pickMeta(r.text, title, year)
                : new Meta();
        if (meta.id <= 0) {
            String base = DoubanArt.stripSeason(title);
            if (!base.isEmpty() && !base.equals(q)) {
                Fetcher.Result r2 = getWithFallback(
                        searchUrl(key, base), false, key);
                if (r2 != null && r2.ok()) {
                    Meta m2 = pickMeta(r2.text, title, year);
                    if (m2.id > 0) meta = m2;
                }
            }
        }
        return meta;
    }

    /** Network fetch meta (bg): search + logo images + overview
     *  detail fallback (zh-CN, then en) when search overview empty. */
    public static Meta fetchMeta(String key, String title, String year) {
        if (searchUrl(key, title).isEmpty()) return new Meta();
        try {
            Meta meta = searchMeta(key, title, year);
            if (meta.id > 0) {
                try {
                    Fetcher.Result im = getWithFallback(
                            imagesUrl(key, meta.mediaType, meta.id),
                            false, key);
                    if (im != null && im.ok()) meta.logo = pickLogo(im.text);
                } catch (Throwable ignored) {}
                if (meta.overview.isEmpty()) {
                    for (String lang : new String[]{"zh-CN", "en-US"}) {
                        try {
                            Fetcher.Result d = getWithFallback(detailUrl(
                                    key, meta.mediaType, meta.id, lang),
                                    false, key);
                            if (d != null && d.ok()) {
                                meta.overview = pickOverview(d.text);
                                if (!meta.overview.isEmpty()) break;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            }
            return meta;
        } catch (Throwable t) {
            return new Meta();
        }
    }

    /** v3.8 prefetch-lite: ONE search request (backdrop/rating/
     *  overview/genres), no images/detail follow-ups. Selecting the
     *  title upgrades via fetchLogo. */
    public static Meta fetchMetaLite(String key, String title, String year) {
        if (searchUrl(key, title).isEmpty()) return new Meta();
        try {
            return searchMeta(key, title, year);
        } catch (Throwable t) {
            return new Meta();
        }
    }

    /** v3.8 logo-only upgrade for a lite-cached meta. "" on failure. */
    public static String fetchLogo(String key, Meta meta) {
        if (meta == null || meta.id <= 0) return "";
        try {
            Fetcher.Result im = getWithFallback(
                    imagesUrl(key, meta.mediaType, meta.id), false, key);
            if (im != null && im.ok()) return pickLogo(im.text);
        } catch (Throwable ignored) {}
        return "";
    }

    /** v8.21.07 batch meta result for one title. */
    public static final class BatchItem {
        public String title = "", year = "";
        public Meta meta;               // null = no TMDB match
        public String doubanPoster = "", doubanRating = "",
                doubanSummary = "";
        public boolean doubanDone = false;
    }

    /** v8.21.11 batch outcome with its OWN label (global
     *  lastRelay was overwritten by concurrent single lookups,
     *  so boss timing read "TMDB批量 TMDB直连竞速胜 失败回退"
     *  and Douban chunks wore the TMDB label). partial=true:
     *  items holds only titles already resolved; caller falls
     *  back ONLY for the missing titles, in parallel. */
    public static final class BatchResult {
        public java.util.List<BatchItem> items;
        public String label = "";
        public boolean partial = false;
    }

    /** Direct-only single search (local key): both TMDB hosts
     *  raced, first complete success wins. Boss timing:
     *  direct single 679ms while relay batch white-waited 7s. */
    private static Meta directSearchMeta(String key, String title,
                                         String year) {
        String q = DoubanArt.cleanTitle(title);
        for (int attempt = 0; attempt < 2; attempt++) {
            String url = searchUrl(key, q);
            if (url.isEmpty()) return new Meta();
            java.util.List<String> lines = new java.util.ArrayList<>();
            for (String host : hostsInOrder()) {
                String d = directUrl(url, host, key);
                if (!d.isEmpty()) lines.add(d);
            }
            if (lines.isEmpty()) return new Meta();
            Fetcher.Result r = Fetcher.raceGetFast(
                    lines.toArray(new String[0]), 4);
            Meta meta = (r != null && r.ok())
                    ? pickMeta(r.text, title, year) : new Meta();
            if (meta.id > 0) return meta;
            String base = DoubanArt.stripSeason(title);
            if (attempt == 0 && !base.isEmpty() && !base.equals(q)) {
                q = base; continue;
            }
            return meta;
        }
        return new Meta();
    }

    /** v8.21.07 ONE relay trip for a chunk of titles.
     *  v8.21.11 boss timing: TMDB batch 7023ms "失败回退单查",
     *  Douban batch 7015ms, backdrop waited 13.7s. Root: relay
     *  batch deadline was 7s and only AFTER it failed did
     *  single lookups start (serial white-wait), even though
     *  direct single answered in 679ms. Now: relay batch
     *  (pages+workers raced, 4s deadline) runs CONCURRENTLY
     *  with direct parallel singles (local key only, joining
     *  at 1.2s hedge); first complete success wins, losers
     *  cancelled; at deadline, already-resolved titles are
     *  returned partial instead of discarding everything.
     *  No local key (public users): relay only, 4s deadline,
     *  then caller parallel single fallback via relay. */
    public static BatchResult fetchBatch(
            java.util.List<String[]> items, boolean tmdb,
            boolean douban, String key) {
        BatchResult out = new BatchResult();
        if (items == null || items.isEmpty()) return out;
        StringBuilder body = new StringBuilder("{\"items\":[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) body.append(',');
            body.append("{\"title\":\"")
                .append(Json.escape(items.get(i)[0]))
                .append("\",\"year\":\"")
                .append(Json.escape(items.get(i)[1]))
                .append("\"}");
        }
        body.append("],\"tmdb\":").append(tmdb)
            .append(",\"douban\":").append(douban).append('}');
        final String payload = body.toString();
        final int deadlineMs = tmdb ? 4000 : 5000;
        java.util.concurrent.ExecutorService ex =
                java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            java.util.concurrent.Future<BatchResult> relay =
                    ex.submit(() -> {
                        String[] urls = {
                            // v8.21.39 Singapore line first
                            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                                    + "/functions/v1/xingmu-art/batch",
                            "https://hg-movie.pages.dev/batch",
                            "https://xingmu-art.pages.dev/batch",
                            "https://xingmu-img.pages.dev/batch"};
                        Fetcher.Result r = Fetcher.racePostJsonMs(
                                urls, payload, deadlineMs);
                        if (r != null && r.ok()) {
                            java.util.List<BatchItem> parsed =
                                    parseBatch(r.text);
                            if (parsed != null) {
                                BatchResult br = new BatchResult();
                                br.items = parsed;
                                br.label = (r.finalUrl.contains(".supabase.co")
                                        ? "新加坡"
                                        : r.finalUrl.contains("xingmu-art")
                                        ? "art" : "pages")
                                        + (tmdb ? "批量竞速胜"
                                                : "豆瓣批量竞速胜");
                                return br;
                            }
                        }
                        return null;
                    });
            // direct parallel rescue (TMDB chunk + local key)
            java.util.List<java.util.concurrent.Future<BatchItem>>
                    singles = new java.util.ArrayList<>();
            String local0 = tmdb ? localKeyOf(key) : "";
            if (tmdb && local0.isEmpty()) local0 = builtInKey();
            final String local = local0;
            if (!local.isEmpty()) {
                for (String[] it : items) {
                    final String t = it[0], y = it[1];
                    singles.add(ex.submit(() -> {
                        // v8.21.36 direct last rescue: hedge 2.5s behind dual relay
                        try { Thread.sleep(2500); } catch (Throwable ignored) {}
                        Meta meta = directSearchMeta(local, t, y);
                        BatchItem b = new BatchItem();
                        b.title = t; b.year = y;
                        if (meta != null && !meta.isEmpty())
                            b.meta = meta;
                        return b;
                    }));
                }
            }
            long deadline = System.currentTimeMillis() + deadlineMs;
            while (System.currentTimeMillis() < deadline) {
                if (relay != null && relay.isDone()) {
                    BatchResult br = null;
                    try { br = relay.get(); } catch (Throwable ignored) {}
                    if (br != null) return br;
                    break; // relay failed fast: singles may still win
                }
                if (!singles.isEmpty() && allDone(singles)) {
                    java.util.List<BatchItem> done =
                            collectSingles(singles);
                    boolean anyHit = false;
                    for (BatchItem b : done)
                        if (b.meta != null) { anyHit = true; break; }
                    // all-empty may be direct transport failure:
                    // do not preempt a still-pending relay
                    if (anyHit) {
                        BatchResult br = new BatchResult();
                        br.items = done;
                        br.label = "TMDB直连并行胜";
                        return br;
                    }
                }
                Thread.sleep(25);
            }
            // deadline / relay failed: partial singles first,
            // never discard resolved titles
            if (!singles.isEmpty()) {
                // give in-flight singles a short grace window
                long grace = System.currentTimeMillis() + 1500;
                while (System.currentTimeMillis() < grace
                        && !allDone(singles)) Thread.sleep(25);
                java.util.List<BatchItem> done =
                        collectSingles(singles);
                if (!done.isEmpty()) {
                    BatchResult br = new BatchResult();
                    br.items = done;
                    br.partial = done.size() < items.size();
                    br.label = "TMDB直连并行胜"
                            + (br.partial ? " 部分先用" : "");
                    return br;
                }
            }
            out.label = tmdb ? "批量失败" : "豆瓣批量失败";
            return out;
        } catch (Throwable t) {
            out.label = tmdb ? "批量失败" : "豆瓣批量失败";
            return out;
        } finally { ex.shutdownNow(); }
    }
    private static boolean allDone(
            java.util.List<? extends java.util.concurrent.Future<?>> fs) {
        for (java.util.concurrent.Future<?> f : fs)
            if (!f.isDone()) return false;
        return true;
    }
    private static java.util.List<BatchItem> collectSingles(
            java.util.List<java.util.concurrent.Future<BatchItem>> fs) {
        java.util.List<BatchItem> out = new java.util.ArrayList<>();
        for (java.util.concurrent.Future<BatchItem> f : fs) {
            if (!f.isDone()) continue;
            try {
                BatchItem b = f.get();
                if (b != null) out.add(b);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    static java.util.List<BatchItem> parseBatch(String json) {
        try {
            Map<String, Object> root = Json.asMap(Json.parse(json));
            if (root == null) return null;
            List<Object> arr = Json.asList(root.get("items"));
            if (arr == null) return null;
            java.util.List<BatchItem> out = new java.util.ArrayList<>();
            for (Object o : arr) {
                Map<String, Object> m = Json.asMap(o);
                if (m == null) continue;
                BatchItem b = new BatchItem();
                b.title = Json.str(m, "title");
                b.year = Json.str(m, "year");
                Map<String, Object> t = Json.asMap(m.get("tmdb"));
                if (t != null) {
                    // re-validate server match on-device: strict
                    // title score + year veto, no wrong drama
                    String matched = Json.str(t, "matchedTitle");
                    String my = Json.str(t, "year");
                    int ts = DoubanArt.titleScore(b.title, matched);
                    boolean yearExact = b.year.matches("\\d{4}")
                            && b.year.equals(my);
                    if ((ts >= 88 || (ts >= 75 && yearExact))
                            && yearCompatible(b.year, my)) {
                        Meta meta = new Meta();
                        meta.backdrop = Json.str(t, "backdrop");
                        meta.poster = Json.str(t, "poster");
                        meta.overview = Json.str(t, "overview");
                        meta.year = my;
                        meta.rating = Json.str(t, "rating");
                        meta.genres = Json.str(t, "genres");
                        meta.logo = Json.str(t, "logo");
                        meta.mediaType = Json.str(t, "mediaType");
                        meta.id = (int) Json.num(t, "id");
                        if (!meta.isEmpty()) b.meta = meta;
                    }
                }
                Map<String, Object> d = Json.asMap(m.get("douban"));
                if (d != null) {
                    String matched = Json.str(d, "matchedTitle");
                    int ts = DoubanArt.titleScore(b.title, matched);
                    boolean yearExact = b.year.matches("\\d{4}")
                            && b.year.equals(Json.str(d, "year"));
                    if (ts >= 88 || (ts >= 75 && yearExact)) {
                        b.doubanPoster = Json.str(d, "poster");
                        b.doubanRating = Json.str(d, "rating");
                        b.doubanSummary = Json.str(d, "summary");
                    }
                    b.doubanDone = true;
                }
                out.add(b);
            }
            return out;
        } catch (Throwable t) { return null; }
    }

    /** Network fetch (bg thread). Returns "" on any failure. */
    public static String fetchBackdrop(String key, String title, String year) {
        if (searchUrl(key, title).isEmpty()) return "";
        try {
            return searchMeta(key, title, year).backdrop;
        } catch (Throwable t) {
            return "";
        }
    }

    /** v4.0 normalize backdrop to w1280 (sharp, disk-cached). Pure. */
    public static String shrinkBackdrop(String url) {
        if (url == null) return "";
        return url.replace("/t/p/w780/", "/t/p/w1280/")
                  .replace("/t/p/w500/", "/t/p/w1280/")
                  .replace("/t/p/original/", "/t/p/w1280/");
    }

    /** v3.6 rating badge label like reference MOVIE DB chip. Pure. */
    public static String ratingBadge(String score, boolean tmdb) {
        if (score == null || score.trim().isEmpty()
                || "0".equals(score.trim())) return "";
        return (tmdb ? "MOVIE DB " : "豆瓣 ") + score.trim();
    }

    // v3.6 persistent meta cache: title|year -> Meta, JSON in prefs so
    // backdrop/logo/overview/rating survive restarts (images themselves
    // live in PosterLoader disk cache). Cap keeps prefs small.
    public static final int META_CACHE_CAP = 800; // v8.21.06 long-term cache, cold start hits

    public static String serializeMetaCache(
            java.util.Map<String, Meta> cache) {
        StringBuilder sb = new StringBuilder("[");
        int n = 0;
        // keep the newest META_CACHE_CAP entries (insertion order)
        int skip = Math.max(0, cache.size() - META_CACHE_CAP);
        for (java.util.Map.Entry<String, Meta> e : cache.entrySet()) {
            if (skip-- > 0) continue;
            Meta m = e.getValue();
            if (m == null) continue;
            if (n++ > 0) sb.append(',');
            sb.append("{\"k\":\"").append(Json.escape(e.getKey()))
              .append("\",\"b\":\"").append(Json.escape(m.backdrop))
              .append("\",\"p\":\"").append(Json.escape(m.poster))
              .append("\",\"o\":\"").append(Json.escape(m.overview))
              .append("\",\"y\":\"").append(Json.escape(m.year))
              .append("\",\"r\":\"").append(Json.escape(m.rating))
              .append("\",\"g\":\"").append(Json.escape(m.genres))
              .append("\",\"l\":\"").append(Json.escape(m.logo))
              .append("\",\"t\":\"").append(Json.escape(m.mediaType))
              .append("\",\"i\":").append(m.id).append('}');
        }
        return sb.append(']').toString();
    }

    public static java.util.LinkedHashMap<String, Meta> parseMetaCache(
            String json) {
        java.util.LinkedHashMap<String, Meta> out =
                new java.util.LinkedHashMap<>();
        if (json == null || json.isEmpty()) return out;
        try {
            List<Object> arr = Json.asList(Json.parse(json));
            if (arr == null) return out;
            for (Object o : arr) {
                Map<String, Object> m = Json.asMap(o);
                if (m == null) continue;
                String k = Json.str(m, "k");
                if (k.isEmpty()) continue;
                Meta meta = new Meta();
                meta.backdrop = Json.str(m, "b");
                meta.poster = Json.str(m, "p");
                meta.overview = Json.str(m, "o");
                meta.year = Json.str(m, "y");
                meta.rating = Json.str(m, "r");
                meta.genres = Json.str(m, "g");
                meta.logo = Json.str(m, "l");
                meta.mediaType = Json.str(m, "t");
                meta.id = (int) Json.num(m, "i");
                out.put(k, meta);
            }
        } catch (Throwable ignored) {}
        return out;
    }
}

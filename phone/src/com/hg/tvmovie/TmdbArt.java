package com.hg.tvmovie;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/**
 * TMDB landscape backdrop / meta (phone v1.1, same design as TV).
 * Landscape art comes from TMDB matched by title; the interface
 * only carries a portrait vod_pic (sometimes a vod_pic_slide).
 *
 * v1.1 PROXY PRIMARY: every TMDB API url is built on
 *   https://tmdb-proxy.h1353244167.workers.dev/3/...
 * with NO api_key in the package at all -- the key lives only on
 * the proxy server, so no QR scan / manual key entry is needed
 * for backdrops, logos, ratings or overviews to work.
 * effectiveKey() returns the locally stored key when the user
 * has one, otherwise the "proxy" sentinel (non-empty, so every
 * existing "no key -> no fetch" gate now fetches via proxy).
 * If the proxy fails (transport error or non-2xx) AND a local
 * key exists, the same /3/... path is retried direct against
 * api.themoviedb.org / api.tmdb.org with that local key -- the
 * only place an api_key parameter is ever constructed, from
 * local storage at runtime, never hardcoded.
 * Image urls (image.tmdb.org) need no key and stay direct.
 *   GET https://tmdb-proxy.h1353244167.workers.dev/3/search/multi
 *       ?language=zh-CN&query=<title>
 *   -> results[].backdrop_path -> https://image.tmdb.org/t/p/w1280/...
 */
public final class TmdbArt {

    private TmdbArt() {}

    /** Proxy base: server holds the TMDB key, package holds none. */
    public static final String PROXY_BASE =
            "https://tmdb-proxy.h1353244167.workers.dev";

    /** Sentinel effectiveKey when no local key: fetch via proxy. */
    public static final String PROXY_SENTINEL = "proxy";

    // Direct-fallback API hosts (only used with a local key when
    // the proxy fails): some networks cannot reach
    // api.themoviedb.org; api.tmdb.org is TMDB's alternate host.
    // Try both, remember whichever answered, IPv4-forced in
    // Fetcher for both.
    public static final String[] API_HOSTS =
            {"api.themoviedb.org", "api.tmdb.org"};
    private static volatile String goodHost = API_HOSTS[0];

    /** Hosts to try, last-known-good first. Pure. */
    public static String[] hostsInOrder() {
        return goodHost.equals(API_HOSTS[1])
                ? new String[]{API_HOSTS[1], API_HOSTS[0]}
                : new String[]{API_HOSTS[0], API_HOSTS[1]};
    }

    /** Swap a direct TMDB API url to another host. Pure. */
    public static String withHost(String url, String host) {
        if (url == null) return "";
        for (String h : API_HOSTS)
            if (url.contains("://" + h + "/"))
                return url.replace("://" + h + "/", "://" + host + "/");
        return url;
    }

    /** Real local key, or "" for null/empty/proxy sentinel. Pure. */
    static String localKey(String key) {
        if (key == null) return "";
        String k = key.trim();
        return k.isEmpty() || PROXY_SENTINEL.equals(k) ? "" : k;
    }

    /**
     * Direct-fallback url for a proxy url: same /3/... path on a
     * TMDB host plus the LOCAL key. "" when url is not a proxy
     * url or there is no local key. Pure. This is the single
     * place an api_key parameter is constructed.
     */
    static String directFallbackUrl(String proxyUrl, String host,
                                    String key) {
        String local = localKey(key);
        if (local.isEmpty() || proxyUrl == null
                || !proxyUrl.startsWith(PROXY_BASE + "/"))
            return "";
        String path = proxyUrl.substring(PROXY_BASE.length());
        try {
            return "https://" + host + path
                    + (path.contains("?") ? "&" : "?")
                    + "api_key=" + URLEncoder.encode(local, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    private static Fetcher.Result fetch(String url, boolean once) {
        return once ? Fetcher.getResultOnce(url)
                : Fetcher.getResult(url);
    }

    // v2.79 boss photo: TMDB art/rating never arrived --
    // the only API leg was workers.dev, unreliable on boss
    // network, while our pages.dev/supabase relays (same
    // /3/... paths, key held server-side) are proven on his
    // devices for posters/rankings. Relay legs first with
    // the fast bounded client, workers.dev last, remember
    // whichever answered. Assistant-side verified 2026-12-21:
    // search 致命权力 -> 致命权力圈 2026 vote 7.905 on all.
    private static final String[] RELAY_BASES = {
            "https://hg-movie.pages.dev",
            "https://xingmu-art.pages.dev",
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art",
            PROXY_BASE};
    private static volatile int goodRelay = 0;

    /**
     * Fetch a proxy url through the relay bases (fast legs,
     * last-known-good first); on total relay failure fall
     * back to direct TMDB with the local key when one
     * exists (dual host, any direct HTTP answer stops, as
     * before). Without a local key the relay result stands.
     */
    static Fetcher.Result getWithFallback(String proxyUrl,
                                          String key, boolean once) {
        Fetcher.Result r = null;
        if (proxyUrl != null
                && proxyUrl.startsWith(PROXY_BASE + "/")) {
            String path = proxyUrl.substring(PROXY_BASE.length());
            for (int i = 0; i < RELAY_BASES.length; i++) {
                int idx = (goodRelay + i) % RELAY_BASES.length;
                Fetcher.Result leg = Fetcher.getResultFast(
                        RELAY_BASES[idx] + path);
                if (leg != null && leg.ok()) {
                    goodRelay = idx;
                    return leg;
                }
                if (r == null || (r.code <= 0 && leg != null))
                    r = leg;
            }
        } else {
            r = fetch(proxyUrl, once);
            if (r != null && r.ok()) return r;
        }
        if (localKey(key).isEmpty()) return r;
        Fetcher.Result last = r;
        for (String host : hostsInOrder()) {
            String direct = directFallbackUrl(proxyUrl, host, key);
            if (direct.isEmpty()) return r;
            Fetcher.Result d = fetch(direct, once);
            if (d != null && d.ok()) {
                goodHost = host;
                return d;
            }
            if (d != null && d.error.isEmpty()) return d; // HTTP answer
            // transport failure: keep a proxy HTTP answer if the
            // direct hosts never answer at all
            if (last == null || last.code <= 0) last = d;
        }
        return last;
    }

    /** Direct-only dual-host fetch (entered-key validation). */
    static Fetcher.Result getDirectWithFallback(String directUrl,
                                                boolean once) {
        Fetcher.Result last = null;
        for (String host : hostsInOrder()) {
            Fetcher.Result r = fetch(withHost(directUrl, host), once);
            last = r;
            if (r != null && r.error.isEmpty()) {
                goodHost = host;
                return r;
            }
        }
        return last;
    }

    /** Connectivity probe for settings status (bg). Probes the
     *  proxy primary (direct fallback with local key if the
     *  proxy fails). 0 ok, 1 invalid local key, 2 unreachable. */
    public static int probe(String key) {
        try {
            Fetcher.Result r = getWithFallback(
                    validateUrl(key), key, true);
            if (r == null) return 2;
            return validateVerdict(r.code, r.error);
        } catch (Throwable t) { return 2; }
    }

    /** Effective key: local key when stored, else the "proxy"
     *  sentinel -- never a built-in key, never empty, so TMDB
     *  art works with no scan/entry at all. */
    public static String effectiveKey(String settingsKey) {
        String local = localKey(settingsKey);
        return local.isEmpty() ? PROXY_SENTINEL : local;
    }

    /** Masked display: last 4 of a local key, else proxy mode. */
    public static String masked(String key) {
        String k = localKey(key);
        if (k.isEmpty()) return "代理免密钥";
        return "••••" + (k.length() <= 4 ? k : k.substring(k.length() - 4));
    }

    /** Probe/validate url: always the proxy search endpoint
     *  (same path real backdrop lookups use), no api_key. */
    public static String validateUrl(String key) {
        try {
            return PROXY_BASE + "/3/search/multi"
                    + "?language=zh-CN&page=1&query="
                    + URLEncoder.encode("test", "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return PROXY_BASE + "/3/search/multi"
                    + "?language=zh-CN&page=1&query=test";
        }
    }

    /** Pure verdict: 0 ok, 1 invalid key (reject), 2 unverified (save anyway). */
    public static int validateVerdict(int code, String error) {
        if ((error == null || error.isEmpty()) && code >= 200 && code < 300) return 0;
        if (code == 401 || code == 403) return 1;
        return 2; // timeout / 429 / 5xx / offline: not the key's fault
    }

    /**
     * Validate a user-entered key (bg thread). The proxy needs
     * no key, so this only checks the entered key is fit to be
     * the direct fallback: proven-invalid (direct 401/403) is
     * rejected; a working proxy or a working direct key passes;
     * mere unreachability saves anyway (WARN) so a flaky network
     * cannot lock the user out. Returns "" / "INVALID|…" /
     * "WARN|…" as before.
     */
    public static String validate(String key) {
        String local = localKey(key);
        if (local.isEmpty()) return "INVALID|Key 为空";
        try {
            String proxyUrl = validateUrl(local);
            Fetcher.Result proxy = fetch(proxyUrl, true);
            boolean proxyOk = proxy != null && proxy.ok();
            String direct = directFallbackUrl(
                    proxyUrl, API_HOSTS[0], local);
            Fetcher.Result r = direct.isEmpty() ? null
                    : getDirectWithFallback(direct, true);
            if (r != null && (r.code == 401 || r.code == 403)
                    && r.error.isEmpty())
                return "INVALID|Key 无效（TMDB 返回 " + r.code
                        + "），请检查是否复制完整";
            if (proxyOk) return "";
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
                rating = "", genres = "", logo = "", mediaType = "";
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

    /** Proxy search url (no api_key; key arg is the effective
     *  key, used only by the direct fallback in getWithFallback). */
    public static String searchUrl(String key, String title) {
        if (title == null || title.trim().isEmpty()) return "";
        try {
            return PROXY_BASE + "/3/search/multi"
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
                String pp = Json.str(m, "poster_path");
                out.poster = pp.isEmpty() ? ""
                        : "https://image.tmdb.org/t/p/original"
                        + (pp.startsWith("/") ? pp : "/" + pp);
                out.overview = Json.str(m, "overview");
                out.year = y;
                Object va = m.get("vote_average");
                if (va instanceof Number && ((Number) va).doubleValue() > 0)
                    out.rating = String.format(java.util.Locale.US, "%.1f",
                            ((Number) va).doubleValue());
                out.genres = genreNames(m.get("genre_ids"));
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

    /** Proxy images url (no api_key). */
    public static String imagesUrl(String key, String mediaType, int id) {
        if (id <= 0) return "";
        String type = "tv".equals(mediaType) ? "tv" : "movie";
        return PROXY_BASE + "/3/" + type + "/" + id
                + "/images?include_image_language=zh,en,null";
    }

    /** Proxy detail url (no api_key). */
    public static String detailUrl(String key, String mediaType, int id,
                                   String lang) {
        if (id <= 0) return "";
        String type = "tv".equals(mediaType) ? "tv" : "movie";
        return PROXY_BASE + "/3/" + type + "/" + id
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
                best = "https://image.tmdb.org/t/p/w500" + p;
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


    // v3.48 boss: 主演导演加载太慢. Home/poster/rating
    // already searched this title; extras searched again
    // serially before the credits request could even start.
    // Remember search results in memory (bounded, id>0
    // only) so fetchExtras goes straight to credits.
    private static final java.util.Map<String, Meta> META_MEM =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, Meta>(
                            64, 0.75f, true) {
                        @Override protected boolean
                                removeEldestEntry(
                                        java.util.Map.Entry<String,
                                                Meta> e) {
                            return size() > 128;
                        }
                    });

    public static void rememberMeta(String title, String year,
                                    Meta meta) {
        if (meta == null || meta.id <= 0 || title == null)
            return;
        META_MEM.put(title.trim() + "|"
                + (year == null ? "" : year.trim()), meta);
    }

    /** Search with cleaned title; retry season-stripped if no match. */
    private static Meta searchMeta(String key, String title, String year) {
        String memKey = (title == null ? "" : title.trim()) + "|"
                + (year == null ? "" : year.trim());
        Meta mem = META_MEM.get(memKey);
        if (mem != null && mem.id > 0) return mem;
        String q = DoubanArt.cleanTitle(title);
        Fetcher.Result r = getWithFallback(searchUrl(key, q), key, false);
        Meta meta = (r != null && r.ok()) ? pickMeta(r.text, title, year)
                : new Meta();
        if (meta.id <= 0) {
            String base = DoubanArt.stripSeason(title);
            if (!base.isEmpty() && !base.equals(q)) {
                Fetcher.Result r2 = getWithFallback(
                        searchUrl(key, base), key, false);
                if (r2 != null && r2.ok()) {
                    Meta m2 = pickMeta(r2.text, title, year);
                    if (m2.id > 0) meta = m2;
                }
            }
        }
        if (meta.id > 0) META_MEM.put(memKey, meta);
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
                            key, false);
                    if (im != null && im.ok()) meta.logo = pickLogo(im.text);
                } catch (Throwable ignored) {}
                if (meta.overview.isEmpty()) {
                    for (String lang : new String[]{"zh-CN", "en-US"}) {
                        try {
                            Fetcher.Result d = getWithFallback(detailUrl(
                                    key, meta.mediaType, meta.id, lang),
                                    key, false);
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

    public static final class Cast {
        public String name = "", character = "", avatar = "";
        public int id = 0;
        public String role = ""; // 演员 / 导演
    }

    /** v2.6 actor avatars: search -> /credits, top cast with
     *  TMDB profile photos (w185). Empty on any failure; caller
     *  falls back to initial-letter circles. */
    public static java.util.List<Cast> fetchCast(
            String key, String title, String year) {
        java.util.List<Cast> out = new java.util.ArrayList<>();
        try {
            Meta meta = searchMeta(key, title, year);
            if (meta.id <= 0) return out;
            String type = "tv".equals(meta.mediaType) ? "tv" : "movie";
            String url = PROXY_BASE + "/3/" + type + "/" + meta.id
                    + "/credits?language=zh-CN";
            Fetcher.Result r = getWithFallback(url, key, false);
            if (r == null || !r.ok()) return out;
            Map<String, Object> root =
                    Json.asMap(Json.parse(r.text));
            if (root == null) return out;
            List<Object> cast = Json.asList(root.get("cast"));
            if (cast == null) return out;
            for (Object o : cast) {
                Map<String, Object> m = Json.asMap(o);
                if (m == null) continue;
                Cast c = new Cast();
                c.name = Json.str(m, "name");
                Object cid = m.get("id");
                c.id = cid instanceof Number
                        ? ((Number) cid).intValue() : 0;
                c.role = "演员";
                c.character = Json.str(m, "character");
                String pp = Json.str(m, "profile_path");
                if (!pp.isEmpty())
                    c.avatar = "https://image.tmdb.org/t/p/w185"
                            + (pp.startsWith("/") ? pp : "/" + pp);
                if (!c.name.isEmpty()) out.add(c);
                if (out.size() >= 12) break;
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** v3.8 logo-only upgrade for a lite-cached meta. "" on failure. */
    public static String fetchLogo(String key, Meta meta) {
        if (meta == null || meta.id <= 0) return "";
        try {
            Fetcher.Result im = getWithFallback(
                    imagesUrl(key, meta.mediaType, meta.id), key, false);
            if (im != null && im.ok()) return pickLogo(im.text);
        } catch (Throwable ignored) {}
        return "";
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


    // ---------- v2.81 detail extras: 相似推荐 / 系列作品 /
    // 剧照图集 / 演员导演作品页 (boss mockup detail-mockups-v2).
    // One detail request with append_to_response carries
    // recommendations + similar + images + credits; movie
    // collection is one extra request. Assistant-side verified
    // 2026-12-21 via hg-movie relay: 庆余年 rec 20 / backdrops
    // 31 / cast with person ids / seasons; 流浪地球 collection
    // parts; person combined_credits. No trailer (boss cut it).

    public static final class TitleItem {
        public String name = "", year = "", poster = "",
                rating = "", mediaType = "", label = "",
                origName = "";
        public int id = 0;
        public boolean current = false;
    }

    public static final class Extras {
        public Meta meta = new Meta();
        public java.util.List<TitleItem> similar =
                new java.util.ArrayList<>();
        public java.util.List<TitleItem> series =
                new java.util.ArrayList<>();
        public java.util.List<String[]> stills =
                new java.util.ArrayList<>(); // [thumb, full]
        public java.util.List<Cast> cast =
                new java.util.ArrayList<>();
        public java.util.List<Cast> directors =
                new java.util.ArrayList<>();
    }

    public static final class PersonPage {
        public String name = "", avatar = "", bio = "",
                knownFor = "", birthday = "", place = "";
        public int id = 0;
        public boolean fetched = false;
        public java.util.List<TitleItem> works =
                new java.util.ArrayList<>();
    }

    private static String imgUrl(String path, String size) {
        if (path == null || path.trim().isEmpty()) return "";
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        return "https://image.tmdb.org/t/p/" + size + p;
    }

    private static TitleItem titleItem(Map<String, Object> m,
                                       String fallbackType) {
        if (m == null) return null;
        TitleItem t = new TitleItem();
        t.name = Json.str(m, "name");
        if (t.name.isEmpty()) t.name = Json.str(m, "title");
        if (t.name.isEmpty()) return null;
        t.origName = Json.str(m, "original_name");
        if (t.origName.isEmpty())
            t.origName = Json.str(m, "original_title");
        String date = Json.str(m, "release_date");
        if (date.isEmpty()) date = Json.str(m, "first_air_date");
        t.year = date.length() >= 4 ? date.substring(0, 4) : "";
        t.poster = imgUrl(Json.str(m, "poster_path"), "w342");
        Object va = m.get("vote_average");
        if (va instanceof Number
                && ((Number) va).doubleValue() > 0)
            t.rating = String.format(java.util.Locale.US, "%.1f",
                    ((Number) va).doubleValue());
        t.mediaType = Json.str(m, "media_type");
        if (t.mediaType.isEmpty()) t.mediaType = fallbackType;
        Object idv = m.get("id");
        t.id = idv instanceof Number ? ((Number) idv).intValue() : 0;
        return t;
    }

    private static java.util.List<TitleItem> titleItems(
            Object node, String fallbackType) {
        java.util.List<TitleItem> out = new java.util.ArrayList<>();
        Map<String, Object> root = Json.asMap(node);
        if (root == null) return out;
        List<Object> results = Json.asList(root.get("results"));
        if (results == null) return out;
        for (Object o : results) {
            TitleItem t = titleItem(Json.asMap(o), fallbackType);
            if (t != null) out.add(t);
        }
        return out;
    }

    private static Cast personOf(Map<String, Object> m, String role) {
        if (m == null) return null;
        Cast c = new Cast();
        c.name = Json.str(m, "name");
        if (c.name.isEmpty()) return null;
        c.character = Json.str(m, "character");
        c.avatar = imgUrl(Json.str(m, "profile_path"), "w185");
        Object idv = m.get("id");
        c.id = idv instanceof Number ? ((Number) idv).intValue() : 0;
        c.role = role;
        return c;
    }

    /** Season number named in a title (第二季/第2季/S2), 0 none. Pure. */
    public static int seasonInTitle(String title) {
        if (title == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("第\\s*([0-9]+)\\s*季").matcher(title);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); }
            catch (Throwable ignored) { return 0; }
        }
        String[] cn = {"一", "二", "三", "四", "五", "六", "七",
                "八", "九", "十"};
        for (int i = 0; i < cn.length; i++)
            if (title.contains("第" + cn[i] + "季")) return i + 1;
        m = java.util.regex.Pattern
                .compile("(?i)\\bseason\\s*(\\d+)\\b|\\bs(\\d{1,2})\\b")
                .matcher(title);
        if (m.find()) {
            String g = m.group(1) != null ? m.group(1) : m.group(2);
            try { return Integer.parseInt(g); }
            catch (Throwable ignored) { return 0; }
        }
        return 0;
    }

    private static String seasonLabel(int n) {
        String[] cn = {"一", "二", "三", "四", "五", "六", "七",
                "八", "九", "十", "十一", "十二"};
        return "第" + (n >= 1 && n <= cn.length
                ? cn[n - 1] : String.valueOf(n)) + "季";
    }

    /** Detail extras (bg). Empty lists on any failure; caller
     *  hides each section with no real data. */
    public static Extras fetchExtras(String key, String title,
                                     String year) {
        Extras out = new Extras();
        try {
            Meta meta = searchMeta(key, title, year);
            out.meta = meta;
            if (meta.id <= 0) return out;
            String type = "tv".equals(meta.mediaType) ? "tv" : "movie";
            String url = PROXY_BASE + "/3/" + type + "/" + meta.id
                    + "?language=zh-CN&append_to_response="
                    + "recommendations,similar,images,credits"
                    + "&include_image_language=zh,en,null";
            Fetcher.Result r = getWithFallback(url, key, false);
            if (r == null || !r.ok()) return out;
            Map<String, Object> root =
                    Json.asMap(Json.parse(r.text));
            if (root == null) return out;
            // 相似推荐: recommendations first, similar fills,
            // dedupe, exclude self, cap candidates for matching.
            java.util.Set<String> seen = new java.util.HashSet<>();
            seen.add(type + "|" + meta.id);
            for (TitleItem t : titleItems(
                    root.get("recommendations"), type)) {
                if (seen.add(t.mediaType + "|" + t.id))
                    out.similar.add(t);
                if (out.similar.size() >= 18) break;
            }
            if (out.similar.size() < 12) {
                for (TitleItem t : titleItems(
                        root.get("similar"), type)) {
                    if (seen.add(t.mediaType + "|" + t.id))
                        out.similar.add(t);
                    if (out.similar.size() >= 18) break;
                }
            }
            // 剧照: backdrops, best voted first, cap 20.
            Map<String, Object> images = Json.asMap(root.get("images"));
            if (images != null) {
                List<Object> backs = Json.asList(images.get("backdrops"));
                if (backs != null) {
                    java.util.List<Map<String, Object>> sorted =
                            new java.util.ArrayList<>();
                    for (Object o : backs) {
                        Map<String, Object> m = Json.asMap(o);
                        if (m != null
                                && !Json.str(m, "file_path").isEmpty())
                            sorted.add(m);
                    }
                    sorted.sort((a, b) -> {
                        double va = a.get("vote_average") instanceof Number
                                ? ((Number) a.get("vote_average"))
                                        .doubleValue() : 0;
                        double vb = b.get("vote_average") instanceof Number
                                ? ((Number) b.get("vote_average"))
                                        .doubleValue() : 0;
                        return Double.compare(vb, va);
                    });
                    for (Map<String, Object> m : sorted) {
                        String path = Json.str(m, "file_path");
                        out.stills.add(new String[]{
                                imgUrl(path, "w500"),
                                imgUrl(path, "w1280")});
                        if (out.stills.size() >= 20) break;
                    }
                }
            }
            // 演员 / 导演 (with person ids for works pages).
            Map<String, Object> credits =
                    Json.asMap(root.get("credits"));
            if (credits != null) {
                List<Object> cast = Json.asList(credits.get("cast"));
                if (cast != null) {
                    for (Object o : cast) {
                        Cast c = personOf(Json.asMap(o), "演员");
                        if (c != null) out.cast.add(c);
                        if (out.cast.size() >= 12) break;
                    }
                }
                List<Object> crew = Json.asList(credits.get("crew"));
                if (crew != null) {
                    for (Object o : crew) {
                        Map<String, Object> m = Json.asMap(o);
                        if (m == null || !"Director".equals(
                                Json.str(m, "job"))) continue;
                        Cast c = personOf(m, "导演");
                        if (c != null) out.directors.add(c);
                        if (out.directors.size() >= 4) break;
                    }
                }
            }
            if (out.directors.isEmpty()) {
                List<Object> creators =
                        Json.asList(root.get("created_by"));
                if (creators != null) {
                    for (Object o : creators) {
                        Cast c = personOf(Json.asMap(o), "导演");
                        if (c != null) out.directors.add(c);
                        if (out.directors.size() >= 4) break;
                    }
                }
            }
            // 系列作品: TV seasons (aired only) / movie collection.
            if ("tv".equals(type)) {
                List<Object> seasons = Json.asList(root.get("seasons"));
                String base = DoubanArt.stripSeason(
                        DoubanArt.cleanTitle(title));
                int curSeason = seasonInTitle(title);
                if (seasons != null && !base.isEmpty()) {
                    for (Object o : seasons) {
                        Map<String, Object> m = Json.asMap(o);
                        if (m == null) continue;
                        Object sn = m.get("season_number");
                        int n = sn instanceof Number
                                ? ((Number) sn).intValue() : 0;
                        String air = Json.str(m, "air_date");
                        if (n <= 0 || air.length() < 4) continue;
                        TitleItem t = new TitleItem();
                        t.label = seasonLabel(n);
                        t.name = n == 1 ? base
                                : base + " " + seasonLabel(n);
                        t.year = air.substring(0, 4);
                        t.poster = imgUrl(
                                Json.str(m, "poster_path"), "w342");
                        if (t.poster.isEmpty()) t.poster = meta.poster;
                        t.mediaType = "tv";
                        t.id = meta.id;
                        t.current = curSeason > 0
                                ? n == curSeason : n == 1;
                        out.series.add(t);
                    }
                    if (out.series.size() < 2) out.series.clear();
                }
            } else {
                Map<String, Object> col = Json.asMap(
                        root.get("belongs_to_collection"));
                Object cid = col == null ? null : col.get("id");
                if (cid instanceof Number) {
                    Fetcher.Result cr = getWithFallback(
                            PROXY_BASE + "/3/collection/"
                                    + ((Number) cid).intValue()
                                    + "?language=zh-CN", key, false);
                    if (cr != null && cr.ok()) {
                        Map<String, Object> croot =
                                Json.asMap(Json.parse(cr.text));
                        List<Object> parts = croot == null ? null
                                : Json.asList(croot.get("parts"));
                        if (parts != null) {
                            for (Object o : parts) {
                                TitleItem t = titleItem(
                                        Json.asMap(o), "movie");
                                if (t == null) continue;
                                t.current = t.id == meta.id;
                                t.label = t.current ? "正在看"
                                        : t.year;
                                out.series.add(t);
                            }
                            out.series.sort((a, b) ->
                                    a.year.compareTo(b.year));
                            if (out.series.size() < 2)
                                out.series.clear();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    /** Actor/director page (bg): bio + works (combined credits,
     *  popularity order, deduped, future works excluded). */
    public static PersonPage fetchPerson(String key, int personId,
                                         String name, String role) {
        PersonPage out = new PersonPage();
        try {
            int id = personId;
            if (id <= 0 && name != null && !name.trim().isEmpty()) {
                Fetcher.Result sr = getWithFallback(
                        PROXY_BASE + "/3/search/person"
                                + "?language=zh-CN&query="
                                + URLEncoder.encode(name.trim(),
                                        "UTF-8"), key, false);
                if (sr != null && sr.ok()) {
                    Map<String, Object> sroot =
                            Json.asMap(Json.parse(sr.text));
                    List<Object> results = sroot == null ? null
                            : Json.asList(sroot.get("results"));
                    if (results != null) {
                        for (Object o : results) {
                            Map<String, Object> m = Json.asMap(o);
                            if (m == null) continue;
                            if (!name.trim().equals(
                                    Json.str(m, "name").trim()))
                                continue;
                            Object idv = m.get("id");
                            if (idv instanceof Number) {
                                id = ((Number) idv).intValue();
                                break;
                            }
                        }
                    }
                }
            }
            if (id <= 0) return out;
            out.id = id;
            Fetcher.Result r = getWithFallback(
                    PROXY_BASE + "/3/person/" + id
                            + "?language=zh-CN&append_to_response="
                            + "combined_credits", key, false);
            if (r == null || !r.ok()) return out;
            Map<String, Object> root =
                    Json.asMap(Json.parse(r.text));
            if (root == null) return out;
            out.fetched = true;
            out.name = Json.str(root, "name");
            out.avatar = imgUrl(Json.str(root, "profile_path"),
                    "w342");
            out.bio = Json.str(root, "biography");
            out.knownFor = Json.str(root,
                    "known_for_department");
            out.birthday = Json.str(root, "birthday");
            out.place = Json.str(root, "place_of_birth");
            Map<String, Object> credits =
                    Json.asMap(root.get("combined_credits"));
            if (credits != null) {
                boolean director = "导演".equals(role);
                List<Object> list = Json.asList(credits.get(
                        director ? "crew" : "cast"));
                java.util.List<Object[]> scored =
                        new java.util.ArrayList<>();
                java.util.Set<String> seen =
                        new java.util.HashSet<>();
                int thisYear = java.util.Calendar.getInstance()
                        .get(java.util.Calendar.YEAR);
                if (list != null) {
                    for (Object o : list) {
                        Map<String, Object> m = Json.asMap(o);
                        if (m == null) continue;
                        if (director && !"Director".equals(
                                Json.str(m, "job"))) continue;
                        TitleItem t = titleItem(m, "");
                        if (t == null || t.id <= 0) continue;
                        if (!seen.add(t.mediaType + "|" + t.id))
                            continue;
                        if (t.year.matches("\\d{4}")
                                && Integer.parseInt(t.year)
                                        > thisYear) continue;
                        double pop = m.get("popularity")
                                instanceof Number
                                ? ((Number) m.get("popularity"))
                                        .doubleValue() : 0;
                        scored.add(new Object[]{t, pop});
                    }
                }
                // v2.82: Chinese-titled works first -- they are
                // what the interface can actually match/play;
                // obscure foreign titles sorted by raw TMDB
                // popularity burned the first match slots and
                // the grid stayed empty. Popularity within
                // each group, order otherwise unchanged.
                scored.sort((a, b) -> {
                    boolean ac = hasCjk(((TitleItem) a[0]).name);
                    boolean bc = hasCjk(((TitleItem) b[0]).name);
                    if (ac != bc) return ac ? -1 : 1;
                    return Double.compare(
                            (Double) b[1], (Double) a[1]);
                });
                for (Object[] e : scored) {
                    out.works.add((TitleItem) e[0]);
                    if (out.works.size() >= 30) break;
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    // v3.6 persistent meta cache: title|year -> Meta, JSON in prefs so
    // backdrop/logo/overview/rating survive restarts (images themselves
    // live in PosterLoader disk cache). Cap keeps prefs small.
    public static final int META_CACHE_CAP = 240;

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

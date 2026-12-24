package com.hg.tvmovie;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/**
 * v2.3 sharp wide hero banner art.
 *
 * Interface posters are small portraits; stretching one full-bleed is
 * blurry (user photo v2.2). The reference app's banner looks sharp
 * because it uses high-resolution backdrop art. We fetch that from
 * Douban's public suggest endpoint (verified 2026-12-13):
 *   GET https://movie.douban.com/j/subject_suggest?q=<title>
 *   -> [{"title":"后会友期","img":"https://img3.doubanio.com/view/photo/
 *        s_ratio_poster/public/p2936933522.jpg","year":"2026",...}]
 * The s_ratio_poster thumbnail upgrades to l_ratio_poster (large,
 * ~1080px wide) by path swap; cropped as a wide center band it stays
 * sharp full-bleed. Matching is by normalized title + year when the
 * interface provides one; anything ambiguous returns "" and the
 * caller falls back to the interface poster. Pure logic here is
 * unit-tested; network goes through Fetcher (browser UA + Referer).
 */
public final class DoubanArt {

    private DoubanArt() {}

    public static String suggestUrl(String title) {
        try {
            return "https://movie.douban.com/j/subject_suggest?q="
                    + URLEncoder.encode(title == null ? "" : title.trim(),
                            "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    /** s_ratio_poster / m_ratio_poster -> l_ratio_poster (large). */
    public static String upgradePoster(String img) {
        if (img == null) return "";
        return img.replace("/s_ratio_poster/", "/l_ratio_poster/")
                .replace("/m_ratio_poster/", "/l_ratio_poster/");
    }

    /** Strip spaces/punctuation/case so titles compare fairly. */
    public static String normalizeTitle(String t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c))
                sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** v8.6 clean interface title for matching: strip bracket
     *  notes, quality/language/episode suffixes and trailing year
     *  (e.g. "一生不如死2 2025 HD国语" -> "一生不如死2"). Season
     *  markers are kept (they distinguish works). Pure. */
    public static String cleanTitle(String t) {
        if (t == null) return "";
        String s = t.trim();
        s = s.replaceAll("[\\[\\u3010(\\uFF08][^\\]\\u3011)\\uFF09]*[\\]\\u3011)\\uFF09]", " ");
        s = s.replaceAll("(?i)\\b(4k|8k|1080p|720p|480p|hd|hdr|uhd|bluray|web[- ]?dl|dvd|ts|tc)\\b", " ");
        s = s.replaceAll("(臻彩|臻享|蓝光|高清|超清|标清|国语|粤语|中字|字幕|配音|未删减|完整版|修复版|导演剪辑版|剧场版|更新至\\s*\\d+\\s*[集话期]|全\\s*\\d+\\s*[集话期]|第\\s*\\d+\\s*[集话期])", " ");
        s = s.replaceAll("(?i)\\b(ep|e)\\s*\\d{1,4}\\b\\s*$", " ");
        s = s.replaceAll("[\\s\\-_/|·:：]+(19|20)\\d{2}\\s*$", "");
        // v8.7 glued trailing year: 终极面试2026 -> 终极面试
        if (s.length() > 6)
            s = s.replaceAll("(?<=[^0-9\\s])(19|20)\\d{2}\\s*$", "");
        s = s.replaceAll("^(19|20)\\d{2}[\\s\\-_/|·:：]+", "");
        s = s.replaceAll("\\s+", " ").trim();
        s = s.replaceAll("^[\\s\\-_/|·:：,，.。]+|[\\s\\-_/|·:：,，.。]+$", "");
        return s.isEmpty() ? t.trim() : s;
    }

    /** Season-stripped variant ("xxx 第二季" -> "xxx"). Pure. */
    public static String stripSeason(String t) {
        if (t == null) return "";
        String s = cleanTitle(t).replaceAll(
                "\\s*第\\s*[0-9一二三四五六七八九十]+\\s*季\\s*$", "")
                .replaceAll("(?i)\\s*season\\s*\\d+\\s*$", "")
                .replaceAll("(?i)\\s*s\\d{1,2}\\s*$", "").trim();
        return s;
    }

    /** Trailing/leading year in a raw title, "" if none. Pure. */
    public static String yearInTitle(String t) {
        if (t == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:^|[\\s\\-_/|·:：\\[(（]|[^0-9\\s])((?:19|20)\\d{2})(?:$|[\\s\\-_/|·:：\\])）])")
                .matcher(t.trim());
        return m.find() ? m.group(1) : "";
    }

    /** Fuzzy title score 0..100 on cleaned normalized titles. Pure. */
    public static int titleScore(String wantRaw, String candRaw) {
        String want = normalizeTitle(cleanTitle(wantRaw));
        String cand = normalizeTitle(cleanTitle(candRaw));
        if (want.isEmpty() || cand.isEmpty()) return 0;
        if (want.equals(cand)) return 100;
        String wantBase = normalizeTitle(stripSeason(wantRaw));
        String candBase = normalizeTitle(stripSeason(candRaw));
        if (!wantBase.isEmpty() && wantBase.equals(candBase)) return 88;
        if (cand.contains(want) || want.contains(cand)) {
            int lo = Math.min(want.length(), cand.length());
            int hi = Math.max(want.length(), cand.length());
            // v2.34: short classic titles (亮剑/潜伏/繁花)
            // vs suffixed interface names scored <75 and
            // were dropped. Prefix match = same work.
            if (lo >= 2 && (cand.startsWith(want)
                    || want.startsWith(cand)))
                return Math.max(82,
                        62 + (int) Math.round(28.0 * lo / hi));
            if (lo >= 2) return 62 + (int) Math.round(28.0 * lo / hi);
        }
        if (!wantBase.isEmpty() && !candBase.isEmpty()
                && (candBase.contains(wantBase)
                    || wantBase.contains(candBase))) {
            int lo = Math.min(wantBase.length(), candBase.length());
            int hi = Math.max(wantBase.length(), candBase.length());
            if (lo >= 2) return 58 + (int) Math.round(24.0 * lo / hi);
        }
        return 0;
    }

    /** Year bonus: exact +20, off-by-one +10, far mismatch -25. Pure. */
    public static int yearScore(String wantYear, String candYear) {
        String wy = wantYear == null ? "" : wantYear.trim();
        if (wy.length() > 4) wy = wy.substring(0, 4);
        String cy = candYear == null ? "" : candYear.trim();
        if (cy.length() > 4) cy = cy.substring(0, 4);
        if (!wy.matches("\\d{4}") || !cy.matches("\\d{4}")) return 0;
        int d = Math.abs(Integer.parseInt(wy) - Integer.parseInt(cy));
        return d == 0 ? 20 : d == 1 ? 10 : -25;
    }

    /**
     * Pick the best suggest entry for (title, year): exact normalized
     * title wins; year breaks ties / vetoes a same-name different-year
     * match when both years are known. Returns upgraded poster URL
     * or "" when nothing trustworthy matches.
     */
    public static String pickPoster(String suggestJson, String title,
                                    String year) {
        Info info = pickInfo(suggestJson, title, year);
        return info.poster;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** Network fetch (background thread). "" on any failure. */
    public static String fetchPoster(String title, String year) {
        return fetchInfo(title, year).poster;
    }

    // v3.7 Douban fallback when TMDB has no poster/logo/rating:
    // hi-res poster from suggest + 豆瓣 rating from the subject page
    // (best effort; any failure leaves fields empty).
    public static final class Info {
        public String poster = "";
        public String rating = "";
        public String subjectId = "";
        public String summary = "";
    }

    /** Pick poster + subject id from suggest JSON (same match rules). */
    public static Info pickInfo(String suggestJson, String title,
                                String year) {
        Info out = new Info();
        if (suggestJson == null || title == null) return out;
        Object parsed;
        try { parsed = Json.parse(suggestJson.trim()); }
        catch (Exception e) { return out; }
        if (!(parsed instanceof List)) return out;
        String wantYear = year == null || year.trim().isEmpty()
                ? yearInTitle(title) : year.trim();
        int bestScore = -1;
        for (Object o : (List<?>) parsed) {
            if (!(o instanceof Map)) continue;
            Map<?, ?> m = (Map<?, ?>) o;
            int ts = titleScore(title, str(m.get("title")));
            String cy = str(m.get("year"));
            // v8.7 same veto as TMDB: far year = different work
            if (!TmdbArt.yearCompatible(wantYear, cy)) continue;
            boolean yearExact = wantYear.matches("\\d{4}")
                    && wantYear.equals(cy.trim());
            if (ts < 88 && !(ts >= 75 && yearExact)) continue;
            int score = ts + yearScore(wantYear, cy);
            Info cand = new Info();
            cand.poster = upgradePoster(str(m.get("img")));
            cand.subjectId = str(m.get("id")).trim();
            if (cand.poster.isEmpty() && cand.subjectId.isEmpty())
                continue;
            if (score > bestScore) { bestScore = score; out = cand; }
        }
        return out;
    }

    /** Parse 豆瓣 rating from subject-page HTML. Pure. "" if absent. */
    public static String parseRating(String html) {
        if (html == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "rating_num[^>]*>\\s*([0-9]+\\.[0-9])").matcher(html);
        if (m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile(
                "property=\"v:average\"[^>]*>\\s*([0-9]+\\.[0-9])")
                .matcher(html);
        if (m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile(
                "\"average\"\\s*:\\s*([0-9]+\\.[0-9])").matcher(html);
        if (m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile(
                "\"ratingValue\"\\s*:\\s*\"?([0-9]+\\.[0-9])").matcher(html);
        return m.find() ? m.group(1) : "";
    }

    /** Parse 豆瓣简介 from subject-page HTML. Pure. "" if absent. */
    public static String parseSummary(String html) {
        if (html == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "property=\"v:summary\"[^>]*>(.*?)</span>",
                java.util.regex.Pattern.DOTALL).matcher(html);
        if (!m.find()) {
            m = java.util.regex.Pattern.compile(
                    "\"description\"\\s*:\\s*\"(.*?)\"",
                    java.util.regex.Pattern.DOTALL).matcher(html);
            if (!m.find()) return "";
        }
        String text = m.group(1)
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replaceAll("[ \\t]+", " ").trim();
        if (text.length() > 600) text = text.substring(0, 600);
        return text;
    }

    /** Parse rate from subject_abstract JSON. Pure. */
    public static String parseAbstractRate(String json) {
        if (json == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\"rate\"\\s*:\\s*\"([0-9]+\\.[0-9])\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static boolean hasScore(Info i) {
        return i != null && i.rating != null
                && i.rating.matches("[0-9]+\\.[0-9]");
    }

    /** v2.5 boss: 豆瓣评分依旧不显示. Phone was on the old
     *  serial subject-page fetch (anti-bot prone, two slow
     *  trips); TV fixed this in v8.22.10 by racing direct
     *  (suggest + subject_abstract, fast bounded) against the
     *  own cloud batch relay (shared cache), first real score
     *  wins. Same race here; verified assistant-side
     *  2026-12-20: cloud batch 起义 -> rating 6.3. */
    public static Info fetchInfo(String title, String year) {
        return fetchInfo(title, year, null);
    }

    /** v2.15 boss海报慢: poster URL often lands long before
     *  the rating, but the race loop only returned on a score
     *  (or 9s), so the HD poster waited on the rating. early
     *  fires once, as soon as either leg has a poster. */
    public static Info fetchInfo(String title, String year,
            java.util.function.Consumer<Info> early) {
        Info out = new Info();
        if (title == null || title.trim().isEmpty()) return out;
        final Info[] direct = new Info[1];
        final Info[] cloud = new Info[1];
        Thread t1 = new Thread(() -> direct[0] = fetchDirect(title, year));
        Thread t2 = new Thread(() -> cloud[0] = fetchCloud(title, year));
        t1.setDaemon(true); t2.setDaemon(true);
        t1.start(); t2.start();
        long deadline = System.currentTimeMillis() + 9000;
        boolean earlySent = false;
        while (System.currentTimeMillis() < deadline) {
            if (early != null && !earlySent) {
                Info e = direct[0] != null
                        && !direct[0].poster.isEmpty() ? direct[0]
                        : cloud[0] != null
                        && !cloud[0].poster.isEmpty() ? cloud[0]
                        : null;
                if (e != null) {
                    earlySent = true;
                    Info copy = new Info();
                    copy.poster = e.poster;
                    copy.rating = e.rating;
                    copy.summary = e.summary;
                    copy.subjectId = e.subjectId;
                    try { early.accept(copy); }
                    catch (Throwable ignored) {}
                }
            }
            if (hasScore(direct[0]) || hasScore(cloud[0])) break;
            if (!t1.isAlive() && !t2.isAlive()) break;
            try { Thread.sleep(50); } catch (Throwable e) { break; }
        }
        Info win = hasScore(direct[0]) ? direct[0]
                : hasScore(cloud[0]) ? cloud[0]
                : direct[0] != null && !direct[0].poster.isEmpty()
                        ? direct[0] : cloud[0];
        if (win == null) win = direct[0] != null ? direct[0] : out;
        for (Info i : new Info[]{direct[0], cloud[0]}) {
            if (i == null) continue;
            if (win.poster.isEmpty()) win.poster = i.poster;
            if (win.summary.isEmpty()) win.summary = i.summary;
            if (win.subjectId.isEmpty()) win.subjectId = i.subjectId;
            if (!hasScore(win) && hasScore(i)) win.rating = i.rating;
        }
        if (!win.subjectId.isEmpty() && win.rating.isEmpty())
            win.rating = "暂无评分";
        return win;
    }

    /** Cloud batch relay leg (own relay, shared cache). */
    private static Info fetchCloud(String title, String year) {
        Info out = new Info();
        try {
            String payload = "{\"items\":[{\"title\":\""
                    + Json.escape(title) + "\",\"year\":\""
                    + Json.escape(year == null ? "" : year)
                    + "\"}],\"tmdb\":false,\"douban\":true}";
            String[] urls = {
                "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                        + "/functions/v1/xingmu-art/batch",
                "https://hg-movie.pages.dev/batch",
                "https://xingmu-art.pages.dev/batch",
                "https://xingmu-img.pages.dev/batch"};
            Fetcher.Result r = Fetcher.racePostJson(urls, payload, 5000);
            if (r == null || !r.ok()) return out;
            Object parsed = Json.parse(r.text.trim());
            if (!(parsed instanceof Map)) return out;
            Object items = ((Map<?, ?>) parsed).get("items");
            if (!(items instanceof List) || ((List<?>) items).isEmpty())
                return out;
            Object first = ((List<?>) items).get(0);
            if (!(first instanceof Map)) return out;
            Object d = ((Map<?, ?>) first).get("douban");
            if (!(d instanceof Map)) return out;
            Map<?, ?> dm = (Map<?, ?>) d;
            out.poster = str(dm.get("poster"));
            out.rating = str(dm.get("rating"));
            out.summary = str(dm.get("summary"));
            out.subjectId = str(dm.get("subjectId")).trim();
        } catch (Throwable ignored) {}
        return out;
    }

    /** v2.15 rank: true multi-item cloud batch (own relay,
     *  shared cache). items = [title, year] pairs; returns an
     *  aligned Info list (empty Info where nothing matched).
     *  Verified assistant-side 2026-12-20: 10 titles in one
     *  request, 10 real ratings back in ~2.9s. */
    public static java.util.List<Info> fetchBatch(
            java.util.List<String[]> items) {
        java.util.List<Info> out = new java.util.ArrayList<>();
        for (int i = 0; i < items.size(); i++) out.add(new Info());
        if (items.isEmpty()) return out;
        try {
            StringBuilder sb = new StringBuilder("{\"items\":[");
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append("{\"title\":\"")
                        .append(Json.escape(items.get(i)[0]))
                        .append("\",\"year\":\"")
                        .append(Json.escape(items.get(i)[1] == null
                                ? "" : items.get(i)[1]))
                        .append("\"}");
            }
            sb.append("],\"tmdb\":false,\"douban\":true}");
            String[] urls = {
                "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                        + "/functions/v1/xingmu-art/batch",
                "https://hg-movie.pages.dev/batch",
                "https://xingmu-art.pages.dev/batch",
                "https://xingmu-img.pages.dev/batch"};
            Fetcher.Result r = Fetcher.racePostJson(
                    urls, sb.toString(), 15000);
            if (r == null || !r.ok()) return out;
            Object parsed = Json.parse(r.text.trim());
            if (!(parsed instanceof Map)) return out;
            Object arr = ((Map<?, ?>) parsed).get("items");
            if (!(arr instanceof List)) return out;
            List<?> list = (List<?>) arr;
            for (int i = 0; i < Math.min(list.size(), out.size()); i++) {
                Object it = list.get(i);
                if (!(it instanceof Map)) continue;
                Object d = ((Map<?, ?>) it).get("douban");
                if (!(d instanceof Map)) continue;
                Map<?, ?> dm = (Map<?, ?>) d;
                Info info = out.get(i);
                info.poster = str(dm.get("poster"));
                info.rating = str(dm.get("rating"));
                info.summary = str(dm.get("summary"));
                info.subjectId = str(dm.get("subjectId")).trim();
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** Direct douban suggest+abstract (background thread). */
    private static Info fetchDirect(String title, String year) {
        Info out = new Info();
        try {
            String q = cleanTitle(title);
            Fetcher.Result r = Fetcher.getResultFast(suggestUrl(q));
            if (r.ok()) out = pickInfo(r.text, title, year);
            if (out.subjectId.isEmpty() && out.poster.isEmpty()
                    && r.ok())
                out = pickInfo(r.text, title, "");
            if (out.subjectId.isEmpty() && out.poster.isEmpty()) {
                String base = stripSeason(title);
                if (!base.isEmpty() && !base.equals(q)) {
                    Fetcher.Result r2 =
                            Fetcher.getResultFast(suggestUrl(base));
                    if (r2.ok()) out = pickInfo(r2.text, title, year);
                    if (out.subjectId.isEmpty() && out.poster.isEmpty()
                            && r2.ok())
                        out = pickInfo(r2.text, title, "");
                }
            }
            if (!out.subjectId.isEmpty()) {
                for (int attempt = 0; attempt < 2
                        && out.rating.isEmpty(); attempt++) {
                    try {
                        Fetcher.Result abs = Fetcher.getResultFast(
                                "https://movie.douban.com/j/"
                                        + "subject_abstract?subject_id="
                                        + out.subjectId);
                        if (abs.ok())
                            out.rating = parseAbstractRate(abs.text);
                    } catch (Throwable ignored) {}
                }
                if (out.rating.isEmpty()) {
                    // subject page as last resort for summary
                    try {
                        Fetcher.Result page = Fetcher.getResultFast(
                                "https://movie.douban.com/subject/"
                                        + out.subjectId + "/");
                        if (page.ok()) {
                            out.rating = parseRating(page.text);
                            out.summary = parseSummary(page.text);
                        }
                    } catch (Throwable ignored) {}
                }
            }
            return out;
        } catch (Throwable t) {
            return out;
        }
    }

    /** v2.16 real external hot chart (boss rejected invented
     *  heat scores). Primary: Douban 近期热门 movie+tv
     *  (search_subjects tag=热门, verified assistant-side
     *  2026-12-20: HTTP 200, ordered subjects with rate).
     *  Fallback: TMDB trending/all/week through our own
     *  relay (supabase/xingmu-art /3, verified 200).
     *  Order is the external chart's order; caller matches
     *  each title to a playable interface source. */
    public static final class HotItem {
        public String title = "", year = "", rating = "",
                poster = "", source = "", aliases = "";
        public int rank = 0;
    }

    /** v2.17 classic collection seed: Douban Top250 taken
     *  live from the cloud (movie.douban.com/top250 pages,
     *  assistant-side verified 2026-12-20 HTTP 200, rank 1
     *  肖申克的救赎). Not hardcoded. Order = Top250 rank;
     *  caller matches each title (+aliases/year) to a
     *  playable interface source and shows only matches.
     *  Rating may be empty for some entries; membership is
     *  by Top250 rank, never by our fetched score. */
    public static java.util.List<HotItem> fetchTop250(
            int maxItems) {
        // v2.39 boss: 经典电影种子直接缓存, 手动刷新才拉
        java.io.File cacheFile = seedCacheDir == null ? null
                : new java.io.File(seedCacheDir,
                        "seed_top250.tsv");
        if (!seedForceRefresh) {
            java.util.List<HotItem> cached =
                    readSeedCache(cacheFile, false);
            // v2.88: 逛逛扩种子要全量Top250;旧缓存只有
            // 前100时不能冒充全量,继续往后抓补齐.
            if (cached.size() >= Math.min(maxItems, 250)
                    && cached.size() >= 20)
                return cached.size() > maxItems
                        ? new java.util.ArrayList<>(
                                cached.subList(0, maxItems))
                        : cached;
        }
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        java.util.regex.Pattern item = java.util.regex
                .Pattern.compile(
                "<em>(\\d+)</em>\\s*<a href=\"https://"
                + "movie\\.douban\\.com/subject/\\d+/\">"
                + "\\s*<img[^>]*alt=\"([^\"]+)\"[^>]*"
                + "src=\"([^\"]+)\"",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Pattern other = java.util.regex
                .Pattern.compile(
                "<span class=\"other\">([^<]+)</span>");
        java.util.regex.Pattern yearPat = java.util.regex
                .Pattern.compile("(?<!\\d)(19\\d{2}|20\\d{2})\\s*/");
        java.util.regex.Pattern ratePat = java.util.regex
                .Pattern.compile(
                "rating_num\"[^>]*>([\\d.]+)<");
        for (int start = 0; start < 250
                && out.size() < maxItems; start += 25) {
            try {
                String url = "https://movie.douban.com"
                        + "/top250?start=" + start;
                Fetcher.Result r = Fetcher.getResultFast(url);
                if (r == null || !r.ok()) break;
                String html = r.text;
                java.util.regex.Matcher m = item.matcher(html);
                java.util.List<int[]> spans =
                        new java.util.ArrayList<>();
                java.util.List<HotItem> page =
                        new java.util.ArrayList<>();
                while (m.find()) {
                    HotItem h = new HotItem();
                    h.rank = Integer.parseInt(m.group(1));
                    h.title = m.group(2).trim();
                    h.poster = upgradePoster(m.group(3));
                    h.source = "豆瓣Top250";
                    spans.add(new int[]{m.start(), m.end()});
                    page.add(h);
                }
                for (int i = 0; i < page.size(); i++) {
                    int from = spans.get(i)[1];
                    int to = i + 1 < spans.size()
                            ? spans.get(i + 1)[0]
                            : Math.min(html.length(),
                                    from + 4000);
                    String seg = html.substring(from, to);
                    java.util.regex.Matcher om =
                            other.matcher(seg);
                    if (om.find())
                        page.get(i).aliases = om.group(1)
                                .replace("&nbsp;", " ")
                                .replace("/", " ")
                                .trim();
                    java.util.regex.Matcher ym =
                            yearPat.matcher(seg);
                    if (ym.find())
                        page.get(i).year = ym.group(1);
                    java.util.regex.Matcher rm =
                            ratePat.matcher(seg);
                    if (rm.find())
                        page.get(i).rating = rm.group(1);
                    if (!page.get(i).title.isEmpty())
                        out.add(page.get(i));
                    if (out.size() >= maxItems) break;
                }
                if (page.isEmpty()) break;
            } catch (Throwable t) {
                break;
            }
        }
        if (out.size() >= 20) writeSeedCache(cacheFile, out);
        else {
            java.util.List<HotItem> stale =
                    readSeedCache(cacheFile, false);
            if (stale.size() > out.size()) return stale;
        }
        return out;
    }

    public static java.util.List<HotItem> fetchHot() {
        java.util.List<HotItem> movie = fetchDoubanHot("movie");
        java.util.List<HotItem> tv = fetchDoubanHot("tv");
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        int n = Math.max(movie.size(), tv.size());
        for (int i = 0; i < n; i++) {
            if (i < movie.size()) out.add(movie.get(i));
            if (i < tv.size()) out.add(tv.get(i));
        }
        if (out.size() >= 10) return out;
        java.util.List<HotItem> tmdb = fetchTmdbTrending();
        return tmdb.size() > out.size() ? tmdb : out;
    }

    /** v2.87 boss: 逛逛改豆瓣种子接口匹配. Pure-Douban
     *  seeds by tag (热门/喜剧/爱情/悬疑/动作/家庭...):
     *  search_subjects sort=recommend, movie+tv
     *  interleaved, deduped by title. Caller matches
     *  each seed to a playable interface source and
     *  shows only matches; unmatched seeds are skipped,
     *  never invented. */
    public static java.util.List<HotItem> fetchDoubanTag(
            String tag, int limit) {
        return fetchDoubanTag(tag, limit, 0);
    }

    /** v2.88 boss: 心情选剧太少重复. Tag seeds now
     *  paginate (page_start) so 逛逛 can pull beyond
     *  the same first recommend page every time. */
    public static java.util.List<HotItem> fetchDoubanTag(
            String tag, int limit, int pageStart) {
        java.util.List<HotItem> movie =
                fetchDoubanTagType("movie", tag, limit,
                        pageStart);
        java.util.List<HotItem> tv =
                fetchDoubanTagType("tv", tag, limit,
                        pageStart);
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int n = Math.max(movie.size(), tv.size());
        for (int i = 0; i < n && out.size() < limit; i++) {
            if (i < movie.size()
                    && seen.add(movie.get(i).title))
                out.add(movie.get(i));
            if (i < tv.size() && out.size() < limit
                    && seen.add(tv.get(i).title))
                out.add(tv.get(i));
        }
        return out;
    }

    private static java.util.List<HotItem> fetchDoubanTagType(
            String type, String tag, int limit,
            int pageStart) {
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        try {
            String url = "https://movie.douban.com/j/"
                    + "search_subjects?type=" + type
                    + "&tag=" + URLEncoder.encode(tag, "UTF-8")
                    + "&sort=recommend&page_limit=" + limit
                    + "&page_start=" + Math.max(0, pageStart);
            Fetcher.Result r = Fetcher.getResultFast(url);
            if (r == null || !r.ok()) return out;
            Object parsed = Json.parse(r.text.trim());
            if (!(parsed instanceof Map)) return out;
            Object subjects = ((Map<?, ?>) parsed).get("subjects");
            if (!(subjects instanceof List)) return out;
            for (Object o : (List<?>) subjects) {
                if (!(o instanceof Map)) continue;
                Map<?, ?> m = (Map<?, ?>) o;
                HotItem h = new HotItem();
                h.title = str(m.get("title")).trim();
                h.rating = str(m.get("rate")).trim();
                h.poster = upgradePoster(str(m.get("cover")));
                h.source = "豆瓣" + tag;
                if (!h.title.isEmpty()) out.add(h);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static java.util.List<HotItem> fetchDoubanHot(
            String type) {
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        try {
            String tag = URLEncoder.encode("热门", "UTF-8");
            String url = "https://movie.douban.com/j/"
                    + "search_subjects?type=" + type
                    + "&tag=" + tag
                    + "&sort=recommend&page_limit=30&page_start=0";
            Fetcher.Result r = Fetcher.getResultFast(url);
            if (r == null || !r.ok()) return out;
            Object parsed = Json.parse(r.text.trim());
            if (!(parsed instanceof Map)) return out;
            Object subjects = ((Map<?, ?>) parsed).get("subjects");
            if (!(subjects instanceof List)) return out;
            for (Object o : (List<?>) subjects) {
                if (!(o instanceof Map)) continue;
                Map<?, ?> m = (Map<?, ?>) o;
                HotItem h = new HotItem();
                h.title = str(m.get("title")).trim();
                h.rating = str(m.get("rate")).trim();
                h.poster = upgradePoster(str(m.get("cover")));
                h.source = "豆瓣近期热门";
                if (!h.title.isEmpty()) out.add(h);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** v2.88 boss: 上升最快换TMDB本周趋势.
     *  trending/all/week order is TMDB's own weekly
     *  trend ranking; caller matches to interface. */
    public static java.util.List<HotItem>
            fetchTmdbTrendingWeek(int maxItems) {
        java.util.List<HotItem> all = fetchTmdbTrending();
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (HotItem h : all) {
            if (out.size() >= maxItems) break;
            if (seen.add(h.title.toLowerCase(
                    java.util.Locale.ROOT))) {
                h.rank = out.size() + 1;
                out.add(h);
            }
        }
        return out;
    }

    private static java.util.List<HotItem> fetchTmdbTrending() {
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        String[] bases = {
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art",
            "https://xingmu-art.pages.dev",
            "https://hg-movie.pages.dev"};
        for (int page = 1; page <= 3; page++) {
            boolean got = false;
            for (String base : bases) {
                try {
                    String url = base
                            + "/3/trending/all/week?language=zh-CN"
                            + "&page=" + page;
                    Fetcher.Result r = Fetcher.getResultFast(url);
                    if (r == null || !r.ok()) continue;
                    Object parsed = Json.parse(r.text.trim());
                    if (!(parsed instanceof Map)) continue;
                    Object results =
                            ((Map<?, ?>) parsed).get("results");
                    if (!(results instanceof List)) continue;
                    for (Object o : (List<?>) results) {
                        if (!(o instanceof Map)) continue;
                        Map<?, ?> m = (Map<?, ?>) o;
                        String media = str(m.get("media_type"));
                        if ("person".equals(media)) continue;
                        HotItem h = new HotItem();
                        h.title = str(m.get("title")).trim();
                        if (h.title.isEmpty())
                            h.title = str(m.get("name")).trim();
                        String date = str(m.get("release_date"));
                        if (date.isEmpty())
                            date = str(m.get("first_air_date"));
                        h.year = date.length() >= 4
                                ? date.substring(0, 4) : "";
                        String orig = str(m.get(
                                "original_title")).trim();
                        if (orig.isEmpty())
                            orig = str(m.get("original_name"))
                                    .trim();
                        if (!orig.isEmpty()
                                && !orig.equals(h.title))
                            h.aliases = orig;
                        Object va = m.get("vote_average");
                        if (va instanceof Number
                                && ((Number) va).doubleValue() > 0)
                            h.rating = String.format(
                                    java.util.Locale.US, "%.1f",
                                    ((Number) va).doubleValue());
                        String pp = str(m.get("poster_path"));
                        if (!pp.isEmpty())
                            h.poster = "https://image.tmdb.org"
                                    + "/t/p/w780"
                                    + (pp.startsWith("/") ? pp
                                            : "/" + pp);
                        h.source = "TMDB本周热门";
                        if (!h.title.isEmpty()) out.add(h);
                    }
                    got = true;
                    break;
                } catch (Throwable ignored) {}
            }
            if (!got) break;
        }
        return out;
    }

    /** v2.25 美剧合集 seed: TMDB discover TV, US origin,
     *  vote_average desc via our own relay. Assistant-side
     *  re-tested 2026-12-20: all 3 relay bases HTTP 200,
     *  but vote_count>=200 top was obscure 2026 shows
     *  （达顿牧场/在我们当中/校外…) the interface cannot
     *  match -> boss 美剧始终没加载出来. vote_count>=1000
     *  gives well-known titles （绝命毒师/风骚律师/
     *  切尔诺贝利/黑道家族…) interfaces actually carry.
     *  If the relay yields <20 seeds, a built-in famous-US
     *  -show seed list (names only; still matched against
     *  the interface, only playable matches shown) fills in. */
    public static java.util.List<HotItem> fetchUsTv(
            int maxItems) {
        // v2.38: 15 pages in parallel via fetchTmdbDiscover
        java.util.List<HotItem> out = fetchTmdbDiscover(
                "tv", "US", 1000, 15, "TMDB美剧高分");
        // v2.39 boss: 兜底种子先匹配 -- famous built-in
        // seeds go first (interfaces carry them, matches
        // land early), TMDB seeds follow deduped.
        {
            // built-in fallback seed names (zh|en|year)
            String[][] seed = {
                {"绝命毒师","Breaking Bad","2008"},
                {"风骚律师","Better Call Saul","2015"},
                {"权力的游戏","Game of Thrones","2011"},
                {"切尔诺贝利","Chernobyl","2019"},
                {"黑道家族","The Sopranos","1999"},
                {"火线","The Wire","2002"},
                {"老友记","Friends","1994"},
                {"生活大爆炸","The Big Bang Theory","2007"},
                {"行尸走肉","The Walking Dead","2010"},
                {"怪奇物语","Stranger Things","2016"},
                {"西部世界","Westworld","2016"},
                {"真探","True Detective","2014"},
                {"纸牌屋","House of Cards","2013"},
                {"毒枭","Narcos","2015"},
                {"黑镜","Black Mirror","2011"},
                {"继承之战","Succession","2018"},
                {"英雄联盟：双城之战","Arcane","2021"},
                {"最后生还者","The Last of Us","2023"},
                {"星期三","Wednesday","2022"},
                {"黄石","Yellowstone","2018"},
                {"了不起的麦瑟尔夫人","The Marvelous Mrs. Maisel","2017"},
                {"王冠","The Crown","2016"},
                {"亿万","Billions","2016"},
                {"国土安全","Homeland","2011"},
                {"疑犯追踪","Person of Interest","2011"},
                {"越狱","Prison Break","2005"},
                {"迷失","Lost","2004"},
                {"绝望的主妇","Desperate Housewives","2004"},
                {"实习医生格蕾","Grey's Anatomy","2005"},
                {"犯罪心理","Criminal Minds","2005"},
                {"破产姐妹","2 Broke Girls","2011"},
                {"摩登家庭","Modern Family","2009"},
                {"硅谷","Silicon Valley","2014"},
                {"副总统","Veep","2012"},
                {"大西洋帝国","Boardwalk Empire","2010"},
                {"广告狂人","Mad Men","2007"},
                {"24小时","24","2001"},
                {"豪斯医生","House","2004"},
                {"嗜血法医","Dexter","2006"},
                {"无耻之徒","Shameless","2011"},
                {"邪恶力量","Supernatural","2005"},
                {"闪电侠","The Flash","2014"},
                {"绿箭侠","Arrow","2012"},
                {"美国恐怖故事","American Horror Story","2011"},
                {"吸血鬼日记","The Vampire Diaries","2009"},
                {"初代吸血鬼","The Originals","2013"},
                {"少狼","Teen Wolf","2011"},
                {"河谷镇","Riverdale","2017"},
                {"金装律师","Suits","2011"},
                {"妙警贼探","White Collar","2009"},
                {"识骨寻踪","Bones","2005"},
                {"超感猎杀","Sense8","2015"},
                {"暗黑","Dark","2017"},
                {"猎魔人","The Witcher","2019"},
                {"伞学院","The Umbrella Academy","2019"},
                {"洛基","Loki","2021"},
                {"旺达幻视","WandaVision","2021"},
                {"曼达洛人","The Mandalorian","2019"},
                {"黑袍纠察队","The Boys","2019"},
                {"辐射","Fallout","2024"},
                {"幕府将军","Shōgun","2024"},
                {"真探","True Detective","2014"},
                {"冰血暴","Fargo","2014"},
                {"风骚律师","Better Call Saul","2015"},
                {"绝命毒师","Breaking Bad","2008"},
                {"老友记","Friends","1994"},
                {"生活大爆炸","The Big Bang Theory","2007"},
                {"行尸走肉","The Walking Dead","2010"},
                {"怪奇物语","Stranger Things","2016"},
                {"越狱","Prison Break","2005"}};
            java.util.List<HotItem> front =
                    new java.util.ArrayList<>();
            java.util.Set<String> have =
                    new java.util.HashSet<>();
            for (String[] row : seed) {
                if (!have.add(row[0])) continue;
                HotItem h = new HotItem();
                h.title = row[0];
                h.aliases = row[1];
                h.year = row[2];
                h.source = "美剧经典种子";
                front.add(h);
            }
            for (HotItem h : out)
                if (have.add(h.title)) front.add(h);
            out = front;
            if (out.size() > maxItems)
                out = new java.util.ArrayList<>(
                        out.subList(0, maxItems));
            for (int i = 0; i < out.size(); i++)
                out.get(i).rank = i + 1;
        }
        return out;
    }

    /** v2.37 boss: 最新榜换高分韩剧榜, 电影电视剧都要.
     *  TMDB discover origin KR via relay, assistant-side
     *  tested 2026-12-20: TV vote>=1000 only 16 seeds,
     *  vote>=200 gives 139; movie vote>=300 gives 127
     *  （寄生虫/老男孩/小姐…). Merged by TMDB rating desc;
     *  caller matches interface playable sources only. */
    // v2.38 boss: seed matching slow. Pages were fetched
    // sequentially (15+12+10+10 relay round trips before
    // matching even started). Fetch pages in parallel
    // (6 lanes), merge in page order so rank order holds.

    // v2.39 boss: 三榜慢是不是TMDB. Assistant-side timed
    // 2026-12-20: relay page ~0.8-1.4s (xingmu-art/hg-movie
    // fastest, supabase slowest), 15 pages/6 lanes ~3s --
    // seed fetch is NOT the main cost (interface matching
    // is), but cache seeds locally anyway: repeat builds
    // skip the relay entirely. Set by PhoneActivity.
    public static volatile java.io.File seedCacheDir;
    // v2.39 boss: 四榜基本没变化, 直接缓存; 只有手动
    // 刷新才拉种子. No TTL: cached seeds are used until
    // a manual refresh (seedForceRefresh) re-pulls them.
    public static volatile boolean seedForceRefresh;

    private static java.io.File seedCacheFile(String kind,
            String country, int voteMin, int pages) {
        java.io.File dir = seedCacheDir;
        if (dir == null) return null;
        return new java.io.File(dir, "seed_" + kind + "_"
                + (country == null || country.isEmpty()
                        ? "all" : country)
                + "_" + voteMin + "_" + pages + ".tsv");
    }

    private static java.util.List<HotItem> readSeedCache(
            java.io.File f, boolean freshOnly) {
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        if (f == null || !f.isFile()) return out;
        if (freshOnly && System.currentTimeMillis()
                - f.lastModified() > 3L * 24 * 3600 * 1000)
            return out;
        try {
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(
                            new java.io.FileInputStream(f), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String[] a = line.split("\t", -1);
                if (a.length < 6 || a[0].isEmpty()) continue;
                HotItem h = new HotItem();
                h.title = a[0]; h.aliases = a[1]; h.year = a[2];
                h.rating = a[3]; h.poster = a[4]; h.source = a[5];
                h.rank = out.size() + 1;
                out.add(h);
            }
            br.close();
        } catch (Throwable ignored) { out.clear(); }
        return out;
    }

    private static void writeSeedCache(java.io.File f,
            java.util.List<HotItem> items) {
        if (f == null || items.size() < 20) return;
        try {
            java.io.BufferedWriter bw = new java.io.BufferedWriter(
                    new java.io.OutputStreamWriter(
                            new java.io.FileOutputStream(f), "UTF-8"));
            for (HotItem h : items) {
                bw.write(clean(h.title) + "\t" + clean(h.aliases)
                        + "\t" + clean(h.year) + "\t"
                        + clean(h.rating) + "\t" + clean(h.poster)
                        + "\t" + clean(h.source) + "\n");
            }
            bw.close();
        } catch (Throwable ignored) {}
    }

    private static String clean(String v) {
        return v == null ? "" : v.replace('\t', ' ')
                .replace('\n', ' ').replace('\r', ' ');
    }

    private static java.util.List<HotItem> fetchTmdbDiscover(
            String kind, String country, int voteMin,
            int pages, String source) {
        return fetchTmdbDiscover(kind, country, voteMin,
                0, pages, source);
    }

    private static java.util.List<HotItem> fetchTmdbDiscover(
            String kind, String country, int voteMin,
            int voteMax, int pages, String source) {
        // v2.39: fastest relays first (timed ~0.8s vs
        // supabase ~1.3s/page); supabase stays as backup.
        String[] bases = {
            "https://xingmu-art.pages.dev",
            "https://hg-movie.pages.dev",
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art"};
        boolean tv = "tv".equals(kind);
        java.io.File cacheFile = seedCacheFile(kind, country,
                voteMin, pages + (voteMax > 0
                        ? voteMax * 100 : 0));
        if (!seedForceRefresh) {
            java.util.List<HotItem> cached =
                    readSeedCache(cacheFile, false);
            if (cached.size() >= 20) return cached;
        }
        @SuppressWarnings("unchecked")
        java.util.List<HotItem>[] byPage =
                new java.util.List[pages + 1];
        java.util.concurrent.ExecutorService es =
                java.util.concurrent.Executors
                        .newFixedThreadPool(1); // v2.91 紧急降载 single lane
        java.util.List<java.util.concurrent.Future<?>> futs =
                new java.util.ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            final int pg = page;
            futs.add(es.submit(() -> {
                java.util.List<HotItem> pageItems =
                        new java.util.ArrayList<>();
                for (String base : bases) {
                    try {
                        String url = base + "/3/discover/"
                                + kind
                                + "?language=zh-CN"
                                + "&sort_by=vote_average.desc"
                                + "&vote_count.gte=" + voteMin
                                + (voteMax > 0
                                        ? "&vote_count.lte="
                                                + voteMax
                                        : "")
                                + (country == null
                                        || country.isEmpty()
                                        ? ""
                                        : "&with_origin_country="
                                                + country)
                                + "&page=" + pg;
                        Fetcher.Result r =
                                Fetcher.getResultFast(url);
                        if (r == null || !r.ok()) continue;
                        Object parsed =
                                Json.parse(r.text.trim());
                        if (!(parsed instanceof Map)) continue;
                        Object results = ((Map<?, ?>) parsed)
                                .get("results");
                        if (!(results instanceof List))
                            continue;
                        for (Object o : (List<?>) results) {
                            if (!(o instanceof Map)) continue;
                            Map<?, ?> m = (Map<?, ?>) o;
                            HotItem h = new HotItem();
                            h.title = str(m.get(tv ? "name"
                                    : "title")).trim();
                            String orig = str(m.get(tv
                                    ? "original_name"
                                    : "original_title")).trim();
                            if (!orig.isEmpty()
                                    && !orig.equals(h.title))
                                h.aliases = orig;
                            String date = str(m.get(tv
                                    ? "first_air_date"
                                    : "release_date"));
                            h.year = date.length() >= 4
                                    ? date.substring(0, 4) : "";
                            Object va = m.get("vote_average");
                            if (va instanceof Number
                                    && ((Number) va)
                                            .doubleValue() > 0)
                                h.rating = String.format(
                                        java.util.Locale.US,
                                        "%.1f",
                                        ((Number) va)
                                                .doubleValue());
                            String pp = str(m.get(
                                    "poster_path"));
                            if (!pp.isEmpty())
                                h.poster =
                                        "https://image.tmdb.org"
                                        + "/t/p/w780"
                                        + (pp.startsWith("/")
                                                ? pp : "/" + pp);
                            h.source = source;
                            if (!h.title.isEmpty())
                                pageItems.add(h);
                        }
                        break;
                    } catch (Throwable ignored) {}
                }
                byPage[pg] = pageItems;
                return null;
            }));
        }
        for (java.util.concurrent.Future<?> f : futs)
            try {
                f.get(60, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Throwable ignored) {}
        es.shutdownNow();
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            if (byPage[page] == null) continue;
            for (HotItem h : byPage[page]) {
                h.rank = out.size() + 1;
                out.add(h);
            }
        }
        if (out.size() >= 20) writeSeedCache(cacheFile, out);
        else {
            java.util.List<HotItem> stale =
                    readSeedCache(cacheFile, false);
            if (stale.size() > out.size()) return stale;
        }
        return out;
    }

    /** v2.88 boss: 冷门佳作种子改真冷门. Was Top250
     *  famous titles not in hot chart -- not cold at
     *  all. True gems: TMDB rating >= 7.8 with only
     *  150-1500 votes (high score, few people watched),
     *  movie+tv interleaved. Rating is TMDB's, caller
     *  must not label it Douban. */
    public static java.util.List<HotItem> fetchHiddenGems(
            int maxItems) {
        java.util.List<HotItem> movie = fetchTmdbDiscover(
                "movie", "", 150, 1500, 4, "TMDB冷门佳作");
        java.util.List<HotItem> tv = fetchTmdbDiscover(
                "tv", "", 150, 1500, 4, "TMDB冷门佳作");
        java.util.List<HotItem> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        int n = Math.max(movie.size(), tv.size());
        for (int i = 0; i < n && out.size() < maxItems; i++) {
            for (java.util.List<HotItem> l
                    : new java.util.List[]{movie, tv}) {
                if (out.size() >= maxItems || i >= l.size())
                    continue;
                HotItem h = l.get(i);
                float r = 0;
                try { r = Float.parseFloat(h.rating); }
                catch (Throwable ignored) {}
                if (r < 7.8f) continue;
                if (seen.add(h.title.toLowerCase(
                        java.util.Locale.ROOT)))
                    out.add(h);
            }
        }
        return out;
    }

    /** v2.89 boss: 高分榜双榜. TMDB高分子榜 seeds:
     *  discover movie+tv vote_average desc with high
     *  vote floors (movie>=3000, tv>=2000; assistant-side
     *  verified 2026-12-22 top = 肖申克/教父/绝命毒师,
     *  low floors surfaced obscure future titles).
     *  Merged by TMDB rating desc; caller matches to
     *  playable interface sources, unmatched skipped. */
    public static java.util.List<HotItem>
            fetchTmdbTopRated(int maxItems) {
        java.util.List<HotItem> all =
                new java.util.ArrayList<>();
        all.addAll(fetchTmdbDiscover(
                "movie", "", 3000, 2, "TMDB高分"));
        all.addAll(fetchTmdbDiscover(
                "tv", "", 2000, 2, "TMDB高分"));
        java.util.Collections.sort(all, (a, b) -> {
            float ra = 0, rb = 0;
            try { ra = Float.parseFloat(a.rating); }
            catch (Throwable ignored) {}
            try { rb = Float.parseFloat(b.rating); }
            catch (Throwable ignored) {}
            return Float.compare(rb, ra);
        });
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        java.util.Set<String> seen =
                new java.util.HashSet<>();
        for (HotItem h : all) {
            if (out.size() >= maxItems) break;
            if (seen.add(h.title.toLowerCase(
                    java.util.Locale.ROOT))) {
                h.rank = out.size() + 1;
                out.add(h);
            }
        }
        return out;
    }

    /** v2.92 节日专题兜底种子: TMDB keyword discover
     *  via the same relays (christmas=207317 verified
     *  assistant-side 2026-12-22: 生活多美好/克劳斯/
     *  圣诞夜惊魂...). Seeds only; caller matches to
     *  playable interface sources, unmatched skipped. */
    public static java.util.List<HotItem>
            fetchTmdbKeywordSeeds(int keywordId,
                                  String source) {
        return fetchTmdbDiscoverExtra(
                "&with_keywords=" + keywordId, 300, source);
    }

    /** v2.92 节日专题兜底种子: TMDB genre discover
     *  (10751家庭,16动画 verified assistant-side). */
    public static java.util.List<HotItem>
            fetchTmdbGenreSeeds(String genres,
                                String source) {
        return fetchTmdbDiscoverExtra(
                "&with_genres=" + genres, 500, source);
    }

    private static java.util.List<HotItem>
            fetchTmdbDiscoverExtra(String extra,
                                   int voteMin,
                                   String source) {
        String[] bases = {
            "https://xingmu-art.pages.dev",
            "https://hg-movie.pages.dev",
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art"};
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        java.util.Set<String> seen =
                new java.util.HashSet<>();
        for (String kind : new String[]{"movie", "tv"}) {
            boolean tv = "tv".equals(kind);
            for (String base : bases) {
                try {
                    String url = base + "/3/discover/"
                            + kind
                            + "?language=zh-CN"
                            + "&sort_by=vote_average.desc"
                            + "&vote_count.gte=" + voteMin
                            + extra + "&page=1";
                    Fetcher.Result r =
                            Fetcher.getResultFast(url);
                    if (r == null || !r.ok()) continue;
                    Object parsed =
                            Json.parse(r.text.trim());
                    if (!(parsed instanceof Map)) continue;
                    Object results = ((Map<?, ?>) parsed)
                            .get("results");
                    if (!(results instanceof List))
                        continue;
                    for (Object o : (List<?>) results) {
                        if (!(o instanceof Map)) continue;
                        Map<?, ?> m = (Map<?, ?>) o;
                        HotItem h = new HotItem();
                        h.title = str(m.get(tv ? "name"
                                : "title")).trim();
                        String orig = str(m.get(tv
                                ? "original_name"
                                : "original_title")).trim();
                        if (!orig.isEmpty()
                                && !orig.equals(h.title))
                            h.aliases = orig;
                        String date = str(m.get(tv
                                ? "first_air_date"
                                : "release_date"));
                        h.year = date.length() >= 4
                                ? date.substring(0, 4) : "";
                        Object va = m.get("vote_average");
                        if (va instanceof Number
                                && ((Number) va)
                                        .doubleValue() > 0)
                            h.rating = String.format(
                                    java.util.Locale.US,
                                    "%.1f",
                                    ((Number) va)
                                            .doubleValue());
                        String pp = str(m.get(
                                "poster_path"));
                        if (!pp.isEmpty())
                            h.poster =
                                    "https://image.tmdb.org"
                                    + "/t/p/w780"
                                    + (pp.startsWith("/")
                                            ? pp : "/" + pp);
                        h.source = source;
                        if (!h.title.isEmpty()
                                && seen.add(h.title
                                        .toLowerCase(
                                        java.util.Locale
                                                .ROOT)))
                            out.add(h);
                    }
                    break;
                } catch (Throwable ignored) {}
            }
        }
        return out;
    }

    public static java.util.List<HotItem> fetchKorean(
            int maxItems) {
        // v2.43 boss: 高分韩剧只统计剧集,不要电影.
        // TV seeds only (15 pages to fill the chart
        // without movie seeds).
        java.util.List<HotItem> all = fetchTmdbDiscover(
                "tv", "KR", 200, 15, "TMDB韩剧高分");
        java.util.Collections.sort(all, (a, b) -> {
            float ra = 0, rb = 0;
            try { ra = Float.parseFloat(a.rating); }
            catch (Throwable ignored) {}
            try { rb = Float.parseFloat(b.rating); }
            catch (Throwable ignored) {}
            return Float.compare(rb, ra);
        });
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        java.util.Set<String> have =
                new java.util.HashSet<>();
        for (HotItem h : all) {
            if (!have.add(h.title + "|" + h.year)) continue;
            h.rank = out.size() + 1;
            out.add(h);
            if (out.size() >= maxItems) break;
        }
        // v2.39: 兜底种子先匹配 (famous KR first)
        {
            // famous Korean TV seed only
            // names only, still interface-matched.
            String[][] seed = {
                {"请回答1988","","2015"},
                {"孤单又灿烂的神：鬼怪","","2016"},
                {"太阳的后裔","","2016"},
                {"来自星星的你","","2013"},
                {"继承者们","","2013"},
                {"信号","","2016"},
                {"秘密森林","","2017"},
                {"我的大叔","","2018"},
                {"机智的医生生活","","2020"},
                {"爱的迫降","","2019"},
                {"梨泰院Class","","2020"},
                {"鱿鱼游戏","","2021"},
                {"黑暗荣耀","","2022"},
                {"非常律师禹英禑","","2022"},
                {"那年我们","","2021"},
                {"二十五，二十一","","2022"},
                {"社内相亲","","2022"},
                                                                                                                                                                                                                };
            java.util.List<HotItem> front =
                    new java.util.ArrayList<>();
            java.util.Set<String> frontHave =
                    new java.util.HashSet<>();
            for (String[] row : seed) {
                if (!frontHave.add(row[0] + "|" + row[2]))
                    continue;
                HotItem h = new HotItem();
                h.title = row[0];
                h.year = row[2];
                h.source = "韩剧经典种子";
                front.add(h);
            }
            for (HotItem h : out)
                if (frontHave.add(h.title + "|" + h.year))
                    front.add(h);
            out = front;
            if (out.size() > maxItems)
                out = new java.util.ArrayList<>(
                        out.subList(0, maxItems));
            for (int i = 0; i < out.size(); i++)
                out.get(i).rank = i + 1;
        }
        return out;
    }

    /** v2.25 经典剧集 seed: Douban TV search_subjects is a
     *  login wall assistant-side (302, re-tested 2026-12-20),
     *  so seed = built-in classic Chinese TV names first
     *  (interfaces carry these) + TMDB discover TV
     *  vote_count>=1000 all-origin via relay (HTTP 200
     *  assistant-side). Names only; caller matches to
     *  interface playable sources, only matches shown. */
    public static java.util.List<HotItem> fetchClassicTv(
            int maxItems) {
        java.util.List<HotItem> out =
                new java.util.ArrayList<>();
        String[][] seed = {
            {"大明王朝1566","","2007"},{"走向共和","","2003"},
            {"亮剑","","2005"},{"武林外传","","2006"},
            {"甄嬛传","","2011"},{"琅琊榜","","2015"},
            {"潜伏","","2009"},{"士兵突击","","2006"},
            {"我的团长我的团","","2009"},{"父母爱情","","2014"},
            {"山海情","","2021"},{"觉醒年代","","2021"},
            {"人世间","","2022"},{"狂飙","","2023"},
            {"西游记","","1986"},{"红楼梦","","1987"},
            {"三国演义","","1994"},{"水浒传","","1998"},
            {"还珠格格","","1998"},{"射雕英雄传","","1983"},
            {"天龙八部","","2003"},{"神雕侠侣","","1995"},
            {"笑傲江湖","","2001"},{"鹿鼎记","","1998"},
            {"大宅门","","2001"},{"康熙王朝","","2001"},
            {"雍正王朝","","1999"},{"汉武大帝","","2005"},
            {"贞观之治","","2006"},{"白鹿原","","2017"},
            {"平凡的世界","","2015"},{"鸡毛飞上天","","2017"},
            {"大江大河","","2018"},{"都挺好","","2019"},
            {"小欢喜","","2019"},{"隐秘的角落","","2020"},
            {"漫长的季节","","2023"},{"繁花","","2023"},
            {"庆余年","","2019"},{"长安十二时辰","","2019"},
            {"我的前半生","","2017"},{"知否知否应是绿肥红瘦","","2018"},
            {"楚乔传","","2017"},{"三生三世十里桃花","","2017"},
            {"花千骨","","2015"},{"伪装者","","2015"},
            {"北平无战事","","2014"},{"红高粱","","2014"},
            {"金婚","","2007"},{"奋斗","","2007"},
            {"暗算","","2005"},
            {"大宋提刑官","","2005"},{"京华烟云","","2005"},
            {"铁齿铜牙纪晓岚","","2000"},{"宰相刘罗锅","","1996"},
            {"我爱我家","","1994"},{"北京人在纽约","","1993"},
            {"渴望","","1990"},{"封神榜","","1990"},
            {"新白娘子传奇","","1992"},{"包青天","","1993"},
            {"倚天屠龙记","","2003"},{"神探狄仁杰","","2004"},
            {"仙剑奇侠传","","2005"},{"家有儿女","","2005"},
            {"炊事班的故事","","2002"},{"东北一家人","","2001"},
            {"编辑部的故事","","1991"},{"上海滩","","1980"},
            {"霍元甲","","1981"},{"陈真","","1982"},
            {"义不容情","","1989"},{"大时代","","1992"},
            {"刑事侦缉档案","","1995"},{"鉴证实录","","1997"},
            {"陀枪师姐","","1998"},{"寻秦记","","2001"},
            {"金枝欲孽","","2004"},{"宫心计","","2009"},
            {"使徒行者","","2014"},{"城寨英雄","","2016"},
            {"延禧攻略","","2018"},{"陈情令","","2019"},
            {"镇魂","","2018"},{"香蜜沉沉烬如霜","","2018"},
            {"开端","","2022"},{"梦华录","","2022"},
            {"苍兰诀","","2022"},{"长相思","","2023"},
            {"莲花楼","","2023"},{"唐朝诡事录","","2022"}};
        java.util.Set<String> have = new java.util.HashSet<>();
        for (String[] row : seed) {
            HotItem h = new HotItem();
            h.title = row[0]; h.year = row[2];
            h.source = "经典剧集种子";
            h.rank = out.size() + 1;
            out.add(h); have.add(h.title);
        }
        // v2.38: 12 pages in parallel, no origin filter
        for (HotItem h : fetchTmdbDiscover("tv", "", 1000,
                12, "TMDB电视剧高分")) {
            if (out.size() >= maxItems) break;
            if (have.contains(h.title)) continue;
            h.rank = out.size() + 1;
            out.add(h);
            have.add(h.title);
        }
        return out;
    }

    // ---------- v2.81 豆瓣短评 (boss: 短评聚合, 气泡往上飘 +
    // 全部抽屉). Real comments only, never invented; on any
    // failure return empty and the caller hides the whole
    // section.
    // v2.82 root cause (boss real device: 短评没有): the
    // desktop comments page is anti-bot walled -- HTTP 403
    // "error code: 008, please Login" from both the assistant
    // network and the boss's phone. Verified working instead
    // (assistant-side 2026-12-22, app UA): Douban mobile
    // rexxar interests API, no key/login needed, but the
    // Referer header is mandatory (without it: HTTP 400
    // invalid_request_1284; Fetcher already sends the origin
    // as Referer). TV subjects 301 movie->tv, OkHttp follows.
    //   GET https://m.douban.com/rexxar/api/v2/movie/<id>/
    //       interests?count=20&order_by=hot
    //   -> {total, interests:[{comment, rating:{value},
    //       vote_count, create_time, user:{name, avatar}}]}
    // Subject-id fallback when suggest/relay gave none:
    //   GET https://m.douban.com/rexxar/api/v2/search/
    //       subjects?q=<title>&type=movie&count=5
    //   -> {subjects:{items:[{target:{id,title,year}}]}}
    // Desktop HTML page kept as last fallback only.

    public static final class Comment {
        public String author = "", avatar = "", text = "",
                rating = "", time = "", votes = "";
    }

    private static String stripTags(String html) {
        if (html == null) return "";
        String t = html.replaceAll("(?is)<br\\s*/?>", " ")
                .replaceAll("(?is)<[^>]+>", " ");
        t = t.replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&nbsp;", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    /** Parse short comments from a subject comments page. Pure. */
    public static java.util.List<Comment> parseComments(
            String html) {
        java.util.List<Comment> out = new java.util.ArrayList<>();
        if (html == null || !html.contains("comment-item"))
            return out;
        String[] blocks = html.split("comment-item");
        for (int i = 1; i < blocks.length; i++) {
            String b = blocks[i];
            if (b.length() > 6000) b = b.substring(0, 6000);
            Comment c = new Comment();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?is)comment-info[^>]*>.*?"
                            + "<a[^>]*>([^<]{1,40})</a>")
                    .matcher(b);
            if (m.find()) c.author = stripTags(m.group(1));
            m = java.util.regex.Pattern.compile(
                    "(?is)<img[^>]+src=\"([^\"]+)\"").matcher(b);
            if (m.find()) c.avatar = m.group(1).trim();
            m = java.util.regex.Pattern.compile(
                    "allstar(\\d)0").matcher(b);
            if (m.find()) c.rating = m.group(1);
            m = java.util.regex.Pattern.compile(
                    "(?is)class=\"short\"[^>]*>(.*?)</span>")
                    .matcher(b);
            if (!m.find()) {
                m = java.util.regex.Pattern.compile(
                        "(?is)comment-content[^>]*>.*?"
                                + "<p[^>]*>(.*?)</p>").matcher(b);
                if (!m.find()) continue;
            }
            c.text = stripTags(m.group(1));
            if (c.text.isEmpty()) continue;
            m = java.util.regex.Pattern.compile(
                    "(\\d{4}-\\d{2}-\\d{2})").matcher(b);
            if (m.find()) c.time = m.group(1);
            m = java.util.regex.Pattern.compile(
                    "(?is)class=\"votes\"[^>]*>(\\d+)").matcher(b);
            if (m.find()) c.votes = m.group(1);
            if (c.author.isEmpty()) c.author = "豆瓣用户";
            out.add(c);
            if (out.size() >= 20) break;
        }
        return out;
    }

    /** Parse rexxar interests JSON into comments. Pure.
     *  Rating-only interests (empty comment) are skipped. */
    public static java.util.List<Comment> parseRexxarComments(
            String json) {
        java.util.List<Comment> out = new java.util.ArrayList<>();
        if (json == null) return out;
        Object parsed;
        try { parsed = Json.parse(json.trim()); }
        catch (Exception e) { return out; }
        Map<String, Object> root = Json.asMap(parsed);
        if (root == null) return out;
        List<Object> items = Json.asList(root.get("interests"));
        if (items == null) return out;
        for (Object o : items) {
            Map<String, Object> m = Json.asMap(o);
            if (m == null) continue;
            Comment c = new Comment();
            c.text = str(m.get("comment")).trim();
            if (c.text.isEmpty()) continue;
            Map<String, Object> user = Json.asMap(m.get("user"));
            if (user != null) {
                c.author = str(user.get("name")).trim();
                c.avatar = str(user.get("avatar")).trim();
            }
            Map<String, Object> rating =
                    Json.asMap(m.get("rating"));
            if (rating != null) {
                long v = Json.num(rating, "value");
                if (v >= 1 && v <= 5) c.rating = "" + v;
            }
            String t = str(m.get("create_time")).trim();
            c.time = t.length() >= 10 ? t.substring(0, 10) : t;
            long votes = Json.num(m, "vote_count");
            if (votes > 0) c.votes = "" + votes;
            if (c.author.isEmpty()) c.author = "豆瓣用户";
            out.add(c);
            if (out.size() >= 20) break;
        }
        return out;
    }

    /** Pick subject id from rexxar search JSON (same match
     *  rules as pickInfo). Pure. "" when nothing trustworthy. */
    public static String pickRexxarSubjectId(String json,
            String title, String year) {
        if (json == null || title == null) return "";
        Object parsed;
        try { parsed = Json.parse(json.trim()); }
        catch (Exception e) { return ""; }
        Map<String, Object> root = Json.asMap(parsed);
        if (root == null) return "";
        Map<String, Object> subjects =
                Json.asMap(root.get("subjects"));
        if (subjects == null) return "";
        List<Object> items = Json.asList(subjects.get("items"));
        if (items == null) return "";
        String wantYear = year == null || year.trim().isEmpty()
                ? yearInTitle(title) : year.trim();
        String bestId = "";
        int bestScore = -1;
        for (Object o : items) {
            Map<String, Object> item = Json.asMap(o);
            if (item == null) continue;
            Map<String, Object> t = Json.asMap(item.get("target"));
            if (t == null) continue;
            String id = str(t.get("id")).trim();
            if (!id.matches("\\d+")) continue;
            int ts = titleScore(title, str(t.get("title")));
            String cy = str(t.get("year"));
            if (!TmdbArt.yearCompatible(wantYear, cy)) continue;
            boolean yearExact = wantYear.matches("\\d{4}")
                    && wantYear.equals(cy.trim());
            if (ts < 88 && !(ts >= 75 && yearExact)) continue;
            int score = ts + yearScore(wantYear, cy);
            if (score > bestScore) { bestScore = score; bestId = id; }
        }
        return bestId;
    }

    private static java.util.List<Comment> fetchRexxarComments(
            String id) {
        String url = "https://m.douban.com/rexxar/api/v2/movie/"
                + id + "/interests?count=20&order_by=hot";
        Fetcher.Result r = Fetcher.getResultFast(url);
        if (r == null || !r.ok()) r = Fetcher.getResult(url);
        if (r != null && r.ok())
            return parseRexxarComments(r.text);
        return new java.util.ArrayList<>();
    }

    private static String resolveRexxarSubjectId(String title,
            String year) {
        try {
            String q = cleanTitle(title == null ? "" : title);
            if (q.isEmpty()) return "";
            String url = "https://m.douban.com/rexxar/api/v2/"
                    + "search/subjects?q="
                    + URLEncoder.encode(q, "UTF-8")
                    + "&type=movie&count=5";
            Fetcher.Result r = Fetcher.getResultFast(url);
            if (r != null && r.ok())
                return pickRexxarSubjectId(r.text, title, year);
        } catch (Throwable ignored) {}
        return "";
    }

    /** Fetch short comments (bg). subjectId may be "" (resolved
     *  via the same matched info fetch as rating/poster, then
     *  rexxar search). Rexxar interests first (v2.82, verified
     *  real comments), desktop HTML page last fallback. */
    public static java.util.List<Comment> fetchComments(
            String subjectId, String title, String year) {
        java.util.List<Comment> out = new java.util.ArrayList<>();
        try {
            String id = subjectId == null ? "" : subjectId.trim();
            if (!id.matches("\\d+")) id = "";
            if (id.isEmpty()) {
                Info info = fetchInfo(title, year);
                id = info.subjectId == null
                        ? "" : info.subjectId.trim();
                if (!id.matches("\\d+")) id = "";
            }
            if (!id.isEmpty()) {
                out = fetchRexxarComments(id);
                if (!out.isEmpty()) return out;
            }
            // No id yet, or that id yielded nothing (wrong/empty
            // subject): resolve by title+year via rexxar search
            // and retry once with a different id.
            String alt = resolveRexxarSubjectId(title, year);
            if (!alt.isEmpty() && !alt.equals(id)) {
                out = fetchRexxarComments(alt);
                if (!out.isEmpty()) return out;
                if (id.isEmpty()) id = alt;
            }
            if (id.isEmpty()) return out;
            String[] urls = {
                "https://movie.douban.com/subject/" + id
                        + "/comments?status=P&sort=new_score",
                "https://movie.douban.com/subject/" + id
                        + "/comments?status=P"};
            for (String url : urls) {
                Fetcher.Result r = Fetcher.getResultFast(url);
                if (r != null && r.ok()) {
                    out = parseComments(r.text);
                    if (!out.isEmpty()) return out;
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }


}

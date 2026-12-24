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
        s = s.replaceAll("(蓝光|高清|超清|标清|国语|粤语|中字|字幕|配音|未删减|完整版|修复版|导演剪辑版|剧场版|更新至\\s*\\d+\\s*[集话期]|全\\s*\\d+\\s*[集话期]|第\\s*\\d+\\s*[集话期])", " ");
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
                "\"ratingValue\"\\s*:\\s*\"?([0-9]+\\.[0-9])").matcher(html);
        return m.find() ? m.group(1) : "";
    }

    /** Parse rate from subject_abstract JSON. Pure. */
    public static String parseAbstractRate(String json) {
        if (json == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\"rate\"\\s*:\\s*\"([0-9]+\\.[0-9])\"").matcher(json);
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

    private static boolean hasScore(Info i) {
        return i != null && i.rating != null
                && i.rating.matches("[0-9]+\\.[0-9]");
    }

    /** v8.22.10 boss: 豆瓣评分依旧没有 on TV while endpoints
     *  answer fine from assistant side (suggest+abstract
     *  1.2-2.7s each, rate present). TV direct leg can be
     *  anti-bot/rate-limited or time out (5s cap, two serial
     *  trips); cloud batch leg (own relay, shared cache)
     *  measured returning rating 8.7/7.9/7.4 and cached on
     *  repeat. Race both, first real score wins, merge poster. */
    public static Info fetchInfo(String title, String year) {
        Info out = new Info();
        if (title == null || title.trim().isEmpty()) return out;
        final Info[] direct = new Info[1];
        final Info[] cloud = new Info[1];
        Thread t1 = new Thread(() -> direct[0] = fetchDirect(title, year));
        Thread t2 = new Thread(() -> {
            try {
                java.util.List<String[]> items =
                        new java.util.ArrayList<>();
                items.add(new String[]{title,
                        year == null ? "" : year});
                TmdbArt.BatchResult br = TmdbArt.fetchBatch(
                        items, false, true, "");
                if (br != null && br.items != null)
                    for (TmdbArt.BatchItem b : br.items) {
                        Info ci = new Info();
                        ci.poster = b.doubanPoster == null
                                ? "" : b.doubanPoster;
                        ci.rating = b.doubanRating == null
                                ? "" : b.doubanRating;
                        ci.summary = b.doubanSummary == null
                                ? "" : b.doubanSummary;
                        cloud[0] = ci;
                    }
            } catch (Throwable ignored) {}
        });
        t1.start(); t2.start();
        long deadline = System.currentTimeMillis() + 9000;
        while (System.currentTimeMillis() < deadline) {
            if (hasScore(direct[0]) || hasScore(cloud[0])) break;
            if (!t1.isAlive() && !t2.isAlive()) break;
            try { Thread.sleep(50); } catch (Throwable e) { break; }
        }
        Info win = hasScore(direct[0]) ? direct[0]
                : hasScore(cloud[0]) ? cloud[0]
                : direct[0] != null && !direct[0].poster.isEmpty()
                        ? direct[0] : cloud[0];
        if (win == null) win = direct[0] != null ? direct[0] : out;
        // merge: poster/summary from either leg, score wins
        for (Info i : new Info[]{direct[0], cloud[0]}) {
            if (i == null) continue;
            if (win.poster.isEmpty()) win.poster = i.poster;
            if (win.summary.isEmpty()) win.summary = i.summary;
            if (!hasScore(win) && hasScore(i)) win.rating = i.rating;
        }
        if (!win.subjectId.isEmpty() && win.rating.isEmpty())
            win.rating = "暂无评分";
        return win;
    }

    /** Direct douban suggest+abstract (background thread). */
    private static Info fetchDirect(String title, String year) {
        Info out = new Info();
        try {
            String q = cleanTitle(title);
            Fetcher.Result r = Fetcher.getResultFast(suggestUrl(q));
            if (r.ok()) out = pickInfo(r.text, title, year);
            // v8.22.10 interface year often wrong/current year:
            // exact-title candidate vetoed by year -> retry
            // year-blind (pickInfo still needs ts>=88).
            if (out.subjectId.isEmpty() && out.poster.isEmpty()
                    && r.ok())
                out = pickInfo(r.text, title, "");
            if (out.subjectId.isEmpty() && out.poster.isEmpty()) {
                String base = stripSeason(title);
                if (!base.isEmpty() && !base.equals(q)) {
                    Fetcher.Result r2 = Fetcher.getResultFast(suggestUrl(base));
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
                if (out.rating.isEmpty()) out.rating = "暂无评分";
            }
            return out;
        } catch (Throwable t) {
            return out;
        }
    }
}

package com.hg.tvmovie;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 苹果CMS / 采集站 JSON API (the de-facto standard used by TVBox shells):
 *   {api}?ac=list                         -> {class:[{type_id,type_name}], list:[...]}
 *   {api}?ac=videolist&t={id}&pg={page}   -> {list:[vod...], page, pagecount, total}
 *   {api}?ac=detail&ids={vod_id}          -> {list:[vod with vod_play_url]}
 *   {api}?ac=videolist&wd={keyword}       -> search (some use ac=detail&wd=)
 * vod_play_from: "源1$$$源2", vod_play_url: "第1集$url#第2集$url$$$第1集$url"
 * Pure logic, unit-tested with fixtures. No built-in interfaces.
 */
public final class Cms {
    private Cms() {}

    public static final class Category {
        public String id = "";
        public String name = "";
        public String parentId = "";
        public String flag = ""; // v8.0 type_flag (1 = folder)
        // v2.11: interface-defined filter groups (key/name/
        // value n+v), copied from base Class.getFilters().
        public List<FilterGroup> filters = new ArrayList<>();
    }

    public static final class FilterGroup {
        public String key = "";
        public String name = "";
        public List<String> valueNames = new ArrayList<>();
        public List<String> valueVals = new ArrayList<>();
    }

    public static final class Vod {
        public String id = "";
        public String name = "";
        public String pic = "";
        public String backdrop = ""; // v2.6 vod_pic_slide etc, landscape if present
        public String remarks = "";
        public String year = "";
        public String area = "";
        public String actor = "";
        public String director = "";
        public String content = "";
        public String typeName = "";
        public String catName = ""; // v2.14 source category (音乐/电影…) for badge
        public String playFrom = "";
        public String playUrl = "";
        // v2.17: original flag codes (vod_flags[].flag),
        // parallel to playFrom show names. playerContent
        // must receive the code, not the display name.
        public String playFlag = "";
        public String score = "";
        public String updateTime = ""; // vod_time / last
        public String lang = "";
        public String siteKey = ""; // v8.0 FongMi site key
        public String siteName = ""; // v2.40 source label (search)
        public String action = "";  // v8.0 spider action （配置中心）
        public String tag = "";     // v8.0 vod_tag (folder etc.)
        public long histPosition = 0; // phone v2.1 continue-watching
        public long histDuration = 0;
        public long histTime = 0; // v2.55 last-watch time (History.createTime)
    }

    public static final class Episode {
        public String name = "";
        public String url = "";
    }

    public static final class PlaySource {
        public String name = "";
        public List<Episode> episodes = new ArrayList<>();
    }

    public static final class Page {
        public List<Category> classes = new ArrayList<>();
        public List<Vod> list = new ArrayList<>();
        public int page = 1;
        public int pageCount = 1;
        public int total = 0;
    }

    // ---------- URL building ----------
    /**
     * Normalize a user-entered interface address: add scheme when missing,
     * drop fragment, and strip query params we manage ourselves
     * (ac/t/pg/wd/ids) so pasting a full request URL still works.
     * Other params (e.g. ?type=...) are preserved.
     */
    public static String normalizeApi(String api) {
        if (api == null) return "";
        String a = api.trim().replace(" ", "");
        if (a.isEmpty()) return "";
        if (!a.toLowerCase(Locale.US).startsWith("http://")
                && !a.toLowerCase(Locale.US).startsWith("https://")) {
            a = "http://" + a;
        }
        int hash = a.indexOf('#');
        if (hash >= 0) a = a.substring(0, hash);
        int q = a.indexOf('?');
        if (q >= 0) {
            String base = a.substring(0, q);
            String query = a.substring(q + 1);
            StringBuilder kept = new StringBuilder();
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) continue;
                String key = pair.split("=", 2)[0].toLowerCase(Locale.US);
                if (key.equals("ac") || key.equals("t") || key.equals("pg")
                        || key.equals("wd") || key.equals("ids")) continue;
                if (kept.length() > 0) kept.append('&');
                kept.append(pair);
            }
            a = kept.length() > 0 ? base + "?" + kept : base;
        }
        while (a.endsWith("?") || a.endsWith("&")) a = a.substring(0, a.length() - 1);
        return a;
    }

    public static String join(String api, String query) {
        String a = normalizeApi(api);
        if (a.contains("?")) return a + "&" + query;
        return a + "?" + query;
    }

    /**
     * Base-address variants to try, most likely first. Users paste anything:
     * a bare domain, .../api.php/provide/vod/, .../at/json, or a site root.
     * We derive the standard MacCMS provide paths from whatever was given.
     */
    public static List<String> apiCandidates(String api) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String a = normalizeApi(api);
        if (a.isEmpty()) return new ArrayList<>(out);
        out.add(a);
        String noQuery = a.split("\\?", 2)[0];
        String lower = noQuery.toLowerCase(Locale.US);
        String trimmed = noQuery.endsWith("/")
                ? noQuery.substring(0, noQuery.length() - 1) : noQuery;
        if (lower.contains("api.php/provide/vod")) {
            // toggle the /at/json suffix both ways
            if (lower.endsWith("/at/json")) {
                out.add(trimmed.substring(0, trimmed.length() - "/at/json".length()) + "/");
            } else {
                out.add(trimmed + "/at/json");
            }
        } else if (lower.endsWith("/api.php")) {
            out.add(trimmed + "/provide/vod/");
            out.add(trimmed + "/provide/vod/at/json");
        } else if (lower.endsWith(".php")) {
            // some other php entry: try provide path beside it
            String dir = trimmed.substring(0, trimmed.lastIndexOf('/') + 1);
            out.add(dir + "api.php/provide/vod/");
            out.add(dir + "api.php/provide/vod/at/json");
        } else {
            out.add(trimmed + "/api.php/provide/vod/");
            out.add(trimmed + "/api.php/provide/vod/at/json");
            // MacCMS v8/v10 and common rewrites seen in the wild
            out.add(trimmed + "/provide/vod/");
            out.add(trimmed + "/api.php/provide/vod/at/xml");
            out.add(trimmed + "/index.php/api.php/provide/vod/");
            out.add(trimmed + "/api/vod");
        }
        // sibling variants when a provide path was given under a subdir
        if (lower.contains("/provide/vod") && !lower.contains("api.php")) {
            out.add(trimmed + "/at/json");
        }
        return new ArrayList<>(out);
    }

    // query strings (kept separate so ApiClient can mix base x query variants)
    public static String listQuery() { return "ac=list"; }
    public static String videolistQuery(String typeId, int page) {
        StringBuilder q = new StringBuilder("ac=videolist&pg=").append(Math.max(1, page));
        if (typeId != null && !typeId.isEmpty() && !"0".equals(typeId))
            q.append("&t=").append(enc(typeId));
        return q.toString();
    }
    public static String detailListQuery(String typeId, int page) {
        StringBuilder q = new StringBuilder("ac=detail&pg=").append(Math.max(1, page));
        if (typeId != null && !typeId.isEmpty() && !"0".equals(typeId))
            q.append("&t=").append(enc(typeId));
        return q.toString();
    }
    public static String detailQuery(String vodId) {
        return "ac=detail&ids=" + enc(vodId);
    }
    public static String searchQuery(String keyword, int page) {
        return "ac=videolist&wd=" + enc(keyword) + "&pg=" + Math.max(1, page);
    }
    public static String searchDetailQuery(String keyword) {
        return "ac=detail&wd=" + enc(keyword);
    }

    public static String listUrl(String api) {
        return join(api, "ac=list");
    }

    public static String videolistUrl(String api, String typeId, int page) {
        StringBuilder q = new StringBuilder("ac=videolist&pg=").append(Math.max(1, page));
        if (typeId != null && !typeId.isEmpty() && !"0".equals(typeId))
            q.append("&t=").append(enc(typeId));
        return join(api, q.toString());
    }

    public static String detailUrl(String api, String vodId) {
        return join(api, "ac=detail&ids=" + enc(vodId));
    }

    public static String searchUrl(String api, String keyword, int page) {
        return join(api, "ac=videolist&wd=" + enc(keyword) + "&pg=" + Math.max(1, page));
    }

    public static String searchDetailUrl(String api, String keyword) {
        return join(api, "ac=detail&wd=" + enc(keyword));
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (UnsupportedEncodingException e) { return s == null ? "" : s; }
    }

    // ---------- parsing ----------
    /** Parse JSON or XML collection response, tolerating BOM/JSONP/junk prefix. */
    public static Page parseAny(String text) {
        if (text == null) return new Page();
        String t = text.trim();
        if (t.startsWith("\uFEFF")) t = t.substring(1).trim();
        if (t.startsWith("<")) return parseXml(t);
        int brace = t.indexOf('{');
        int bracket = t.indexOf('[');
        int start = brace < 0 ? bracket : (bracket < 0 ? brace : Math.min(brace, bracket));
        if (start > 0) t = t.substring(start); // JSONP callback(...) or stray output
        if (t.startsWith("[")) {
            // bare array of vods
            Page p = new Page();
            List<Object> arr = Json.asList(Json.parse(t));
            if (arr != null) for (Object o : arr) {
                Vod v = parseVod(Json.asMap(o));
                if (v != null) p.list.add(v);
            }
            return p;
        }
        return parsePage(t);
    }

    public static Page parsePage(String json) {
        Page p = new Page();
        Map<String, Object> root = Json.asMap(Json.parse(json));
        if (root == null) return p;
        // class list variants: "class" (standard) / classes / types /
        // categories; items type_id|id|tid + type_name|name (ids may be
        // numbers). "filters" is ignored safely.
        List<Object> cls = null;
        for (String k : new String[]{"class", "classes", "types", "categories"}) {
            cls = Json.asList(root.get(k));
            if (cls != null) break;
        }
        if (cls != null) {
            for (Object o : cls) {
                Map<String, Object> m = Json.asMap(o);
                if (m == null) continue;
                Category c = new Category();
                c.id = Json.str(m, "type_id");
                if (c.id.isEmpty()) c.id = Json.str(m, "id");
                if (c.id.isEmpty()) c.id = Json.str(m, "tid");
                c.name = Json.str(m, "type_name");
                if (c.name.isEmpty()) c.name = Json.str(m, "name");
                c.parentId = Json.str(m, "type_pid");
                if (c.parentId.isEmpty()) c.parentId = Json.str(m, "pid");
                if (!c.id.isEmpty() && !c.name.isEmpty()) p.classes.add(c);
            }
        }
        List<Object> list = null;
        for (String k : new String[]{"list", "data", "videos", "vod_list"}) {
            list = Json.asList(root.get(k));
            if (list != null) break;
        }
        if (list != null) {
            for (Object o : list) {
                Vod v = parseVod(Json.asMap(o));
                if (v != null) p.list.add(v);
            }
        }
        p.page = (int) Math.max(1, Json.num(root, "page"));
        long pc = Json.num(root, "pagecount");
        p.total = (int) Json.num(root, "total");
        if (pc > 0) p.pageCount = (int) pc;
        else if (p.total > p.list.size() && !p.list.isEmpty()) {
            // pagecount missing: estimate so paging can continue
            p.pageCount = (int) Math.ceil((double) p.total / p.list.size());
        } else p.pageCount = p.page;
        return p;
    }

    public static Vod parseVod(Map<String, Object> m) {
        if (m == null) return null;
        Vod v = new Vod();
        v.id = Json.str(m, "vod_id");
        if (v.id.isEmpty()) v.id = Json.str(m, "id");
        v.name = Json.str(m, "vod_name");
        if (v.name.isEmpty()) v.name = Json.str(m, "name");
        if (v.name.isEmpty()) return null;
        v.pic = Json.str(m, "vod_pic");
        if (v.pic.isEmpty()) v.pic = Json.str(m, "pic");
        // v2.6 landscape art some interfaces/spiders carry in detail
        for (String k : new String[]{"vod_pic_slide", "pic_slide",
                "vod_backdrop", "backdrop_path", "vod_pic_thumb"}) {
            String cand = Json.str(m, k);
            if (!cand.isEmpty()) { v.backdrop = firstUrl(cand); break; }
        }
        v.remarks = Json.str(m, "vod_remarks");
        if (v.remarks.isEmpty()) v.remarks = Json.str(m, "vod_note");
        v.year = Json.str(m, "vod_year");
        v.area = Json.str(m, "vod_area");
        v.actor = Json.str(m, "vod_actor");
        v.director = Json.str(m, "vod_director");
        v.content = stripHtml(Json.str(m, "vod_content"));
        if (v.content.isEmpty()) v.content = stripHtml(Json.str(m, "vod_blurb"));
        v.typeName = Json.str(m, "type_name");
        v.playFrom = Json.str(m, "vod_play_from");
        v.playUrl = Json.str(m, "vod_play_url");
        v.score = Json.str(m, "vod_score");
        for (String k : new String[]{"vod_time",
                "vod_update_time", "update_time", "last",
                "vod_addtime"}) {
            String cand = Json.str(m, k);
            if (!cand.isEmpty()) { v.updateTime = cand; break; }
        }
        v.lang = Json.str(m, "vod_lang");
        return v;
    }

    /** First http(s) URL from a possibly multi-value slide field. */
    public static String firstUrl(String s) {
        if (s == null) return "";
        for (String part : s.split("[#|,\\s]+")) {
            String t = part.trim();
            if (t.startsWith("http://") || t.startsWith("https://"))
                return t;
        }
        return "";
    }

    public static String stripHtml(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .trim();
    }

    /** v2.16: base Vod bean has no vod_time field (javap:
     *  no time/date/update member; whole base jar contains
     *  no "vod_time" string), so Gson drops it. Extract
     *  id -> update time from raw JSON or XML content.
     *  JSON: list[].vod_id + vod_time (MacCMS standard,
     *  e.g. "2026-12-20 08:30:00"). XML: <video><id>..</id>
     *  <last>2026-12-20 08:30:00</last>. Pure. */
    public static Map<String, String> parseUpdateTimes(
            String content) {
        Map<String, String> out =
                new java.util.HashMap<>();
        if (content == null || content.isEmpty()) return out;
        String t = content.trim();
        if (t.startsWith("{") || t.startsWith("[")) {
            try {
                Page p = parsePage(t);
                for (Vod v : p.list)
                    if (!v.id.isEmpty()
                            && !v.updateTime.isEmpty())
                        out.put(v.id, v.updateTime);
                if (!out.isEmpty()) return out;
                // list may sit under other keys: walk maps
                Object parsed = Json.parse(t);
                collectTimes(parsed, out);
            } catch (Throwable ignored) {}
            return out;
        }
        // XML
        java.util.regex.Matcher vm = java.util.regex.Pattern
                .compile("(?is)<video>(.*?)</video>")
                .matcher(t);
        while (vm.find()) {
            String block = vm.group(1);
            String id = xmlTag(block, "id");
            if (id.isEmpty()) id = xmlTag(block, "vod_id");
            String time = xmlTag(block, "last");
            if (time.isEmpty()) time = xmlTag(block, "vod_time");
            if (time.isEmpty())
                time = xmlTag(block, "update_time");
            if (!id.isEmpty() && !time.isEmpty())
                out.put(id, time);
        }
        return out;
    }

    private static void collectTimes(Object o,
            Map<String, String> out) {
        if (o instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) o;
            Object id = m.get("vod_id");
            if (id == null) id = m.get("id");
            Object time = null;
            for (String k : new String[]{"vod_time",
                    "vod_update_time", "update_time", "last",
                    "vod_addtime"})
                if (m.get(k) != null) { time = m.get(k); break; }
            if (id != null && time != null
                    && !String.valueOf(time).trim().isEmpty())
                out.put(String.valueOf(id).trim(),
                        String.valueOf(time).trim());
            for (Object v : m.values()) collectTimes(v, out);
        } else if (o instanceof List) {
            for (Object v : (List<?>) o) collectTimes(v, out);
        }
    }

    private static String xmlTag(String block, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?is)<" + tag + ">(?:<!\\[CDATA\\[)?"
                        + "(.*?)(?:\\]\\]>)?</" + tag + ">")
                .matcher(block);
        return m.find() ? m.group(1).trim() : "";
    }

    /** Parse vod_play_from / vod_play_url into sources with episodes. */
    public static List<PlaySource> parsePlay(String playFrom, String playUrl) {
        List<PlaySource> out = new ArrayList<>();
        if (playUrl == null || playUrl.trim().isEmpty()) return out;
        String[] froms = (playFrom == null ? "" : playFrom).split("\\$\\$\\$", -1);
        String[] groups = playUrl.split("\\$\\$\\$", -1);
        for (int g = 0; g < groups.length; g++) {
            String group = groups[g].trim();
            if (group.isEmpty()) continue;
            PlaySource src = new PlaySource();
            src.name = g < froms.length && !froms[g].trim().isEmpty()
                    ? froms[g].trim() : ("线路" + (g + 1));
            for (String part : group.split("#", -1)) {
                String ep = part.trim();
                if (ep.isEmpty()) continue;
                Episode e = new Episode();
                int dollar = ep.indexOf('$');
                if (dollar >= 0) {
                    e.name = ep.substring(0, dollar).trim();
                    e.url = ep.substring(dollar + 1).trim();
                } else {
                    e.url = ep;
                }
                if (e.name.isEmpty()) e.name = "第" + (src.episodes.size() + 1) + "集";
                if (!e.url.isEmpty()) src.episodes.add(e);
            }
            if (!src.episodes.isEmpty()) out.add(src);
        }
        return out;
    }

    /** Guess top-level category bucket for rail grouping (fuzzy). */
    public static String bucketOf(String typeName) {
        if (typeName == null) return "其他";
        String t = typeName.trim();
        if (t.contains("纪录")) return "纪录片";
        if (t.contains("综艺") || t.contains("真人秀")) return "综艺";
        if (t.contains("动漫") || t.contains("动画") || t.contains("番剧")) return "动漫";
        if (t.contains("电视剧") || t.contains("连续剧") || t.contains("剧集")
                || t.endsWith("剧") || t.contains("国产剧") || t.contains("港台剧")
                || t.contains("日韩剧") || t.contains("欧美剧") || t.contains("海外剧")
                || t.contains("泰剧") || t.contains("韩剧") || t.contains("美剧")
                || t.contains("英剧") || t.contains("日剧")) return "电视剧";
        if (t.contains("电影") || t.contains("影片") || t.endsWith("片")
                || t.contains("院线") || t.contains("4K") || t.contains("蓝光"))
            return "电影";
        return t;
    }

    public static final String[] BUCKETS =
            {"电影", "电视剧", "综艺", "动漫", "纪录片"};

    /**
     * Categories that serve a bucket: exact name first, then fuzzy name match,
     * then children (type_pid) of a bucket parent — e.g. 电影 -> 动作片/喜剧片.
     */
    public static List<Category> categoriesForBucket(List<Category> cats, String bucket) {
        List<Category> exact = new ArrayList<>();
        List<Category> fuzzy = new ArrayList<>();
        if (cats == null) return exact;
        Set<String> parentIds = new LinkedHashSet<>();
        for (Category c : cats) {
            if (bucket.equals(c.name)) { exact.add(c); parentIds.add(c.id); }
        }
        for (Category c : cats) {
            if (exact.contains(c)) continue;
            boolean childOfBucket = parentIds.contains(c.parentId);
            if (childOfBucket || bucket.equals(bucketOf(c.name))) fuzzy.add(c);
        }
        // exact parent with children: prefer children rows (parent often empty),
        // but keep parent first when it has no children.
        List<Category> children = new ArrayList<>();
        for (Category c : fuzzy) if (parentIds.contains(c.parentId)) children.add(c);
        if (!children.isEmpty()) return children;
        if (!exact.isEmpty()) return exact;
        return fuzzy;
    }

    /** Top-level categories (type_pid 0/empty); falls back to all when flat. */
    public static List<Category> topCategories(List<Category> cats) {
        List<Category> top = new ArrayList<>();
        if (cats == null) return top;
        for (Category c : cats)
            if (c.parentId.isEmpty() || "0".equals(c.parentId)) top.add(c);
        return top.isEmpty() ? new ArrayList<>(cats) : top;
    }

    /**
     * Dynamic rail plan from the interface's OWN classes.
     * Returns {label, typeSpec}: "" 推荐， "@bucket:电影", "@type:<id>",
     * "@search"/"@history"/"@fav"/"@settings".
     * Standard buckets when present; otherwise the interface's own
     * top-level classes so content is always reachable.
     */
    public static List<String[]> railEntries(List<Category> cats) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{"推荐", ""});
        Set<String> usedIds = new LinkedHashSet<>();
        int content = 0;
        if (cats != null && !cats.isEmpty()) {
            for (String bucket : BUCKETS) {
                List<Category> serving = categoriesForBucket(cats, bucket);
                if (!serving.isEmpty()) {
                    out.add(new String[]{bucket, "@bucket:" + bucket});
                    for (Category c : serving) usedIds.add(c.id);
                    content++;
                }
            }
            // interface's own top classes not covered by a bucket
            for (Category c : topCategories(cats)) {
                if (content >= 8) break;
                if (usedIds.contains(c.id)) continue;
                boolean covered = false;
                for (String bucket : BUCKETS)
                    if (bucket.equals(bucketOf(c.name))) { covered = true; break; }
                if (covered) continue;
                out.add(new String[]{c.name, "@type:" + c.id});
                usedIds.add(c.id);
                content++;
            }
            // no standard bucket at all: show own classes directly
            if (content == 0) {
                for (Category c : topCategories(cats)) {
                    if (content >= 8) break;
                    out.add(new String[]{c.name, "@type:" + c.id});
                    content++;
                }
            }
        } else {
            for (String bucket : BUCKETS)
                out.add(new String[]{bucket, "@bucket:" + bucket});
        }
        out.add(new String[]{"搜索", "@search"});
        out.add(new String[]{"历史", "@history"});
        out.add(new String[]{"收藏", "@fav"});
        out.add(new String[]{"设置", "@settings"});
        return out;
    }

    /**
     * v2.0 single-row plan: one category = ONE row. Returns {title,typeId}
     * or null for special rail entries. Recommend uses home list when
     * present, else first top category; bucket prefers the exact parent
     * category (returns all), else first serving subcategory.
     */
    public static String[] singleRowPlan(List<Category> cats, String railType,
                                         String railName, boolean hasInitial) {
        if (railType == null) railType = "";
        if (railType.isEmpty()) {
            if (hasInitial) return new String[]{"热门推荐", ""};
            List<Category> top = topCategories(cats);
            if (!top.isEmpty())
                return new String[]{top.get(0).name, top.get(0).id};
            return new String[]{"热门推荐", ""};
        }
        if (railType.startsWith("@type:"))
            return new String[]{railName, railType.substring(6)};
        if (railType.startsWith("@bucket:")) {
            String bucket = railType.substring(8);
            if (cats != null) for (Category c : cats)
                if (bucket.equals(c.name))
                    return new String[]{bucket, c.id};
            List<Category> serving = categoriesForBucket(cats, bucket);
            if (!serving.isEmpty())
                return new String[]{bucket, serving.get(0).id};
            return new String[]{bucket, ""};
        }
        return null;
    }

    // ---------- XML (MacCMS rss/list/video) ----------
    private static final Pattern P_LIST_ATTRS =
            Pattern.compile("<list\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_VIDEO =
            Pattern.compile("<video\\b[^>]*>(.*?)</video>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern P_TY =
            Pattern.compile("<ty\\b[^>]*\\bid\\s*=\\s*[\"' ]?(\\d+)[^>]*>(.*?)</ty>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern P_DD =
            Pattern.compile("<dd\\b([^>]*)>(.*?)</dd>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    public static Page parseXml(String xml) {
        Page p = new Page();
        if (xml == null) return p;
        Matcher lm = P_LIST_ATTRS.matcher(xml);
        if (lm.find()) {
            String attrs = lm.group(1);
            p.page = Math.max(1, attrInt(attrs, "page", 1));
            p.pageCount = Math.max(p.page, attrInt(attrs, "pagecount", p.page));
            p.total = attrInt(attrs, "total", 0);
        }
        Matcher tm = P_TY.matcher(xml);
        while (tm.find()) {
            Category c = new Category();
            c.id = tm.group(1).trim();
            c.name = xmlText(tm.group(2));
            if (!c.id.isEmpty() && !c.name.isEmpty()) p.classes.add(c);
        }
        Matcher vm = P_VIDEO.matcher(xml);
        while (vm.find()) {
            String body = vm.group(1);
            Vod v = new Vod();
            v.id = tagText(body, "id");
            v.name = tagText(body, "name");
            if (v.name.isEmpty()) continue;
            v.pic = tagText(body, "pic");
            v.typeName = tagText(body, "type");
            v.lang = tagText(body, "lang");
            v.area = tagText(body, "area");
            v.year = tagText(body, "year");
            v.actor = tagText(body, "actor");
            v.director = tagText(body, "director");
            v.remarks = tagText(body, "note");
            if (v.remarks.isEmpty()) v.remarks = tagText(body, "state");
            v.content = stripHtml(tagText(body, "des"));
            StringBuilder from = new StringBuilder();
            StringBuilder url = new StringBuilder();
            Matcher dm = P_DD.matcher(body);
            while (dm.find()) {
                String flag = attrStr(dm.group(1), "flag");
                String eps = xmlText(dm.group(2));
                if (eps.isEmpty()) continue;
                if (from.length() > 0) { from.append("$$$"); url.append("$$$"); }
                from.append(flag.isEmpty() ? "线路" : flag);
                url.append(eps);
            }
            v.playFrom = from.toString();
            v.playUrl = url.toString();
            p.list.add(v);
        }
        if (p.total == 0) p.total = p.list.size();
        return p;
    }

    private static String tagText(String body, String tag) {
        Matcher m = Pattern.compile("<" + tag + "\\b[^>]*>(.*?)</" + tag + ">",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(body);
        return m.find() ? xmlText(m.group(1)) : "";
    }

    private static String xmlText(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        t = t.replaceAll("(?s)<!\\[CDATA\\[(.*?)\\]\\]>", "$1");
        return t.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&").trim();
    }

    private static int attrInt(String attrs, String name, int dflt) {
        String v = attrStr(attrs, name);
        try { return v.isEmpty() ? dflt : Integer.parseInt(v.trim()); }
        catch (Exception e) { return dflt; }
    }

    private static String attrStr(String attrs, String name) {
        if (attrs == null) return "";
        Matcher m = Pattern.compile("\\b" + name + "\\s*=\\s*\"([^\"]*)\"",
                Pattern.CASE_INSENSITIVE).matcher(attrs);
        if (m.find()) return m.group(1);
        m = Pattern.compile("\\b" + name + "\\s*=\\s*'([^']*)'",
                Pattern.CASE_INSENSITIVE).matcher(attrs);
        return m.find() ? m.group(1) : "";
    }
}

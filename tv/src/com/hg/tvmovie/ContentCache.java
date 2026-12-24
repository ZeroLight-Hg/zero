package com.hg.tvmovie;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Map;

/**
 * Persistent content cache (v2.0): home/categories/poster-list pages on
 * disk with TTL + stale-while-revalidate. Cached page shows instantly on
 * launch / category switch; network refresh happens in background and
 * only replaces content when it returns. Fresh (<30min) skips network.
 */
public final class ContentCache {
    public static final long FRESH_MS = 30L * 60 * 1000;
    public static final long USABLE_MS = 7L * 24 * 3600 * 1000;

    public static final class Cached {
        public Cms.Page page;
        public long ts;
        public boolean fresh(long now) { return isFresh(ts, now); }
    }

    private final File dir;
    // v8.21.05 in-memory layer: repeat interface/category switch
    // must not re-read + re-parse JSON from disk on the main
    // thread (switch lag). Disk stays the persistent copy.
    private final java.util.Map<String, Cached> mem =
            new java.util.concurrent.ConcurrentHashMap<>();

    public ContentCache(Context c) {
        dir = new File(c.getFilesDir(), "content-cache");
        if (!dir.exists()) dir.mkdirs();
    }

    public static boolean isFresh(long ts, long now) {
        return ts > 0 && now - ts < FRESH_MS;
    }

    public static boolean isUsable(long ts, long now) {
        return ts > 0 && now - ts < USABLE_MS;
    }

    public static String homeKey(String apiUrl) {
        return "home|" + apiUrl;
    }

    public static String categoryKey(String apiUrl, String typeId, int page) {
        return "cat|" + apiUrl + "|" + typeId + "|" + page;
    }

    public Cached get(String key) {
        Cached hit = mem.get(key);
        if (hit != null && isUsable(hit.ts, System.currentTimeMillis()))
            return hit;
        try {
            File f = new File(dir, PosterLoader.md5(key) + ".json");
            if (!f.exists() || f.length() == 0 || f.length() > 4 * 1024 * 1024)
                return null;
            java.io.ByteArrayOutputStream bos =
                    new java.io.ByteArrayOutputStream();
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            }
            Cached c = parseCached(new String(bos.toByteArray(), "UTF-8"));
            if (c == null || !isUsable(c.ts, System.currentTimeMillis()))
                return null;
            mem.put(key, c);
            return c;
        } catch (Exception e) {
            return null;
        }
    }

    public void put(String key, Cms.Page page) {
        if (page == null || (page.list.isEmpty() && page.classes.isEmpty()))
            return;
        Cached mc = new Cached();
        mc.page = page;
        mc.ts = System.currentTimeMillis();
        mem.put(key, mc);
        if (mem.size() > 120) mem.clear(); // bounded, disk refills
        try {
            File f = new File(dir, PosterLoader.md5(key) + ".json");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(serializePage(page, System.currentTimeMillis())
                        .getBytes("UTF-8"));
            }
            trim();
        } catch (Exception ignored) {}
    }

    public void clear() {
        mem.clear();
        try {
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
        } catch (Exception ignored) {}
    }

    private void trim() {
        try {
            File[] files = dir.listFiles();
            if (files == null || files.length <= 300) return;
            java.util.Arrays.sort(files,
                    (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (int i = 0; i < files.length - 300; i++) files[i].delete();
        } catch (Exception ignored) {}
    }

    // ---------- (de)serialization (pure, unit-tested) ----------
    public static String serializePage(Cms.Page p, long ts) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ts\":").append(ts)
          .append(",\"page\":").append(p.page)
          .append(",\"pageCount\":").append(p.pageCount)
          .append(",\"total\":").append(p.total)
          .append(",\"classes\":[");
        for (int i = 0; i < p.classes.size(); i++) {
            Cms.Category c = p.classes.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"").append(Json.escape(c.id))
              .append("\",\"name\":\"").append(Json.escape(c.name))
              .append("\",\"pid\":\"").append(Json.escape(c.parentId))
              .append("\",\"flag\":\"").append(Json.escape(c.flag))
              .append("\"}");
        }
        sb.append("],\"list\":[");
        for (int i = 0; i < p.list.size(); i++) {
            Cms.Vod v = p.list.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"").append(Json.escape(v.id))
              .append("\",\"name\":\"").append(Json.escape(v.name))
              .append("\",\"pic\":\"").append(Json.escape(v.pic))
              .append("\",\"remarks\":\"").append(Json.escape(v.remarks))
              .append("\",\"year\":\"").append(Json.escape(v.year))
              .append("\",\"area\":\"").append(Json.escape(v.area))
              .append("\",\"actor\":\"").append(Json.escape(v.actor))
              .append("\",\"director\":\"").append(Json.escape(v.director))
              .append("\",\"content\":\"").append(Json.escape(v.content))
              .append("\",\"typeName\":\"").append(Json.escape(v.typeName))
              .append("\",\"score\":\"").append(Json.escape(v.score))
              .append("\",\"lang\":\"").append(Json.escape(v.lang))
              .append("\",\"backdrop\":\"").append(Json.escape(v.backdrop))
              .append("\",\"siteKey\":\"").append(Json.escape(v.siteKey))
              .append("\",\"action\":\"").append(Json.escape(v.action))
              .append("\",\"tag\":\"").append(Json.escape(v.tag))
              .append("\"}");
        }
        sb.append("]}");
        return sb.toString();
    }

    public static Cached parseCached(String text) {
        try {
            Map<String, Object> m = Json.asMap(Json.parse(text));
            if (m == null) return null;
            Cached c = new Cached();
            c.ts = Json.num(m, "ts");
            Cms.Page p = new Cms.Page();
            p.page = Math.max(1, (int) Json.num(m, "page"));
            p.pageCount = Math.max(p.page, (int) Json.num(m, "pageCount"));
            p.total = (int) Json.num(m, "total");
            List<Object> classes = Json.asList(m.get("classes"));
            if (classes != null) for (Object o : classes) {
                Map<String, Object> cm = Json.asMap(o);
                if (cm == null) continue;
                Cms.Category cat = new Cms.Category();
                cat.id = Json.str(cm, "id");
                cat.name = Json.str(cm, "name");
                cat.parentId = Json.str(cm, "pid");
                cat.flag = Json.str(cm, "flag");
                if (!cat.name.isEmpty()) p.classes.add(cat);
            }
            List<Object> list = Json.asList(m.get("list"));
            if (list != null) for (Object o : list) {
                Map<String, Object> vm = Json.asMap(o);
                if (vm == null) continue;
                Cms.Vod v = new Cms.Vod();
                v.id = Json.str(vm, "id");
                v.name = Json.str(vm, "name");
                v.pic = Json.str(vm, "pic");
                v.remarks = Json.str(vm, "remarks");
                v.year = Json.str(vm, "year");
                v.area = Json.str(vm, "area");
                v.actor = Json.str(vm, "actor");
                v.director = Json.str(vm, "director");
                v.content = Json.str(vm, "content");
                v.typeName = Json.str(vm, "typeName");
                v.score = Json.str(vm, "score");
                v.lang = Json.str(vm, "lang");
                v.backdrop = Json.str(vm, "backdrop");
                v.siteKey = Json.str(vm, "siteKey");
                v.action = Json.str(vm, "action");
                v.tag = Json.str(vm, "tag");
                if (!v.name.isEmpty()) p.list.add(v);
            }
            if (p.list.isEmpty() && p.classes.isEmpty()) return null;
            c.page = p;
            return c;
        } catch (Exception e) {
            return null;
        }
    }
}

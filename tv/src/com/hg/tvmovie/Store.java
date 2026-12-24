package com.hg.tvmovie;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Local persistence: interfaces, favorites, history, resume positions, settings. */
public final class Store {
    private static final String PREF = "tvmovie";
    private final SharedPreferences sp;

    public Store(Context c) {
        sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static final class Api {
        public String name = "";
        public String url = "";       // CMS base, or configUrl#siteKey for spider
        public String resolved = "";  // working base variant found by probing
        public String kind = "cms";   // cms | spider
        public String spiderJar = ""; // spider jar URL (config spider field)
        public String spiderMd5 = "";
        public String siteApi = "";   // csp_Xxx / FQCN for spider sites
        public String ext = "";       // spider ext param
        public String configUrl = ""; // config this site came from
        public String siteKey = "";   // v8.0 FongMi site key
        public int type = 3;          // v8.0 FongMi site type

        public boolean isSpider() { return "spider".equals(kind); }
    }

    public static final class Record {
        public String apiUrl = "";
        public String vodId = "";
        public String name = "";
        public String pic = "";
        public String remarks = "";
        public String epName = "";
        public int sourceIdx;
        public int epIdx;
        public long positionMs;
        public long durationMs;
        public long time;
    }

    // ---------- interfaces ----------
    public List<Api> apis() {
        // v8.0: sites come from the FongMi base config when loaded
        if (Gateway.hasSites()) return Gateway.storeApis();
        List<Api> out = new ArrayList<>();
        Object parsed = Json.parse(sp.getString("apis", "[]"));
        List<Object> arr = Json.asList(parsed);
        if (arr != null) for (Object o : arr) {
            Map<String, Object> m = Json.asMap(o);
            if (m == null) continue;
            Api a = new Api();
            a.name = Json.str(m, "name");
            a.url = Json.str(m, "url");
            a.resolved = Json.str(m, "resolved");
            a.kind = Json.str(m, "kind");
            if (a.kind.isEmpty()) a.kind = "cms";
            a.spiderJar = Json.str(m, "jar");
            a.spiderMd5 = Json.str(m, "md5");
            a.siteApi = Json.str(m, "siteApi");
            a.ext = Json.str(m, "ext");
            a.configUrl = Json.str(m, "cfg");
            if (!a.url.isEmpty()) out.add(a);
        }
        return out;
    }

    public void saveApis(List<Api> apis) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < apis.size(); i++) {
            if (i > 0) sb.append(',');
            Store.Api a = apis.get(i);
            sb.append("{\"name\":\"").append(Json.escape(a.name))
              .append("\",\"url\":\"").append(Json.escape(a.url))
              .append("\",\"resolved\":\"").append(Json.escape(a.resolved))
              .append("\",\"kind\":\"").append(Json.escape(a.kind))
              .append("\",\"jar\":\"").append(Json.escape(a.spiderJar))
              .append("\",\"md5\":\"").append(Json.escape(a.spiderMd5))
              .append("\",\"siteApi\":\"").append(Json.escape(a.siteApi))
              .append("\",\"ext\":\"").append(Json.escape(a.ext))
              .append("\",\"cfg\":\"").append(Json.escape(a.configUrl))
              .append("\"}");
        }
        sb.append(']');
        sp.edit().putString("apis", sb.toString()).apply();
    }

    /** Persist the working base-address variant for an interface. */
    public void rememberResolved(String apiUrl, String base) {
        if (apiUrl == null || base == null || base.isEmpty()) return;
        List<Api> list = apis();
        boolean changed = false;
        for (Api a : list) {
            if (a.url.equals(apiUrl) && !base.equals(a.resolved)) {
                a.resolved = base;
                changed = true;
            }
        }
        if (changed) saveApis(list);
    }

    /** v4.3 aggregator extras: parses/doh/proxy/rules JSON blob. */
    public String configExtras() { return sp.getString("cfgExtras", ""); }
    public void setConfigExtras(String v) {
        sp.edit().putString("cfgExtras", v == null ? "" : v).apply();
    }

    public int currentApiIdx() {
        if (Gateway.hasSites()) return Gateway.homeIndex();
        return sp.getInt("apiIdx", 0);
    }
    public void setCurrentApiIdx(int i) {
        sp.edit().putInt("apiIdx", i).apply();
        if (Gateway.hasSites()) Gateway.setHomeByIndex(i);
    }

    // ---------- records (history / favorites) ----------
    public List<Record> records(String key) {
        List<Record> out = new ArrayList<>();
        List<Object> arr = Json.asList(Json.parse(sp.getString(key, "[]")));
        if (arr != null) for (Object o : arr) {
            Map<String, Object> m = Json.asMap(o);
            if (m == null) continue;
            Record r = new Record();
            r.apiUrl = Json.str(m, "api");
            r.vodId = Json.str(m, "id");
            r.name = Json.str(m, "name");
            r.pic = Json.str(m, "pic");
            r.remarks = Json.str(m, "remarks");
            r.epName = Json.str(m, "ep");
            r.sourceIdx = (int) Json.num(m, "src");
            r.epIdx = (int) Json.num(m, "epi");
            r.positionMs = Json.num(m, "pos");
            r.durationMs = Json.num(m, "dur");
            r.time = Json.num(m, "time");
            if (!r.name.isEmpty()) out.add(r);
        }
        return out;
    }

    public void saveRecords(String key, List<Record> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            Record r = list.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"api\":\"").append(Json.escape(r.apiUrl))
              .append("\",\"id\":\"").append(Json.escape(r.vodId))
              .append("\",\"name\":\"").append(Json.escape(r.name))
              .append("\",\"pic\":\"").append(Json.escape(r.pic))
              .append("\",\"remarks\":\"").append(Json.escape(r.remarks))
              .append("\",\"ep\":\"").append(Json.escape(r.epName))
              .append("\",\"src\":").append(r.sourceIdx)
              .append(",\"epi\":").append(r.epIdx)
              .append(",\"pos\":").append(r.positionMs)
              .append(",\"dur\":").append(r.durationMs)
              .append(",\"time\":").append(r.time).append('}');
        }
        sb.append(']');
        sp.edit().putString(key, sb.toString()).apply();
    }

    /** Insert/update at head, dedupe by api+vodId, cap size. */
    public void upsertRecord(String key, Record r, int cap) {
        List<Record> list = records(key);
        for (int i = list.size() - 1; i >= 0; i--) {
            Record o = list.get(i);
            if (o.apiUrl.equals(r.apiUrl) && o.vodId.equals(r.vodId)) list.remove(i);
        }
        list.add(0, r);
        while (list.size() > cap) list.remove(list.size() - 1);
        saveRecords(key, list);
    }

    public void removeRecord(String key, String apiUrl, String vodId) {
        List<Record> list = records(key);
        for (int i = list.size() - 1; i >= 0; i--) {
            Record o = list.get(i);
            if (o.apiUrl.equals(apiUrl) && o.vodId.equals(vodId)) list.remove(i);
        }
        saveRecords(key, list);
    }

    public boolean isFavorite(String apiUrl, String vodId) {
        for (Record r : records("favorites"))
            if (r.apiUrl.equals(apiUrl) && r.vodId.equals(vodId)) return true;
        return false;
    }

    public Record findHistory(String apiUrl, String vodId) {
        for (Record r : records("history"))
            if (r.apiUrl.equals(apiUrl) && r.vodId.equals(vodId)) return r;
        return null;
    }

    // ---------- settings / update ----------
    public int opacityPct() { return sp.getInt("opacity", 85); }
    public int bgTheme() { return sp.getInt("bgTheme", 6); }
    public void setBgTheme(int v) { sp.edit().putInt("bgTheme", v).apply(); }
    /** Zero TV logo colorway 0..6 (6 = orange, default). */
    public int iconIdx() { return sp.getInt("iconIdx", 6); }
    public void setIconIdx(int v) { sp.edit().putInt("iconIdx", v).apply(); }
    public void setOpacityPct(int v) { sp.edit().putInt("opacity", v).apply(); }

    public String tmdbKey() { return sp.getString("tmdbKey", ""); }
    // v3.6 persistent TMDB meta cache (backdrop/logo/overview/rating)
    public String tmdbMetaCache() { return sp.getString("tmdbMeta", ""); }
    public void setTmdbMetaCache(String s) {
        sp.edit().putString("tmdbMeta", s == null ? "" : s).apply();
    }
    // v8.21.06 persistent Douban art/rating/summary cache
    public String doubanCache() { return sp.getString("doubanMeta", ""); }
    public void setDoubanCache(String s) {
        sp.edit().putString("doubanMeta", s == null ? "" : s).apply();
    }
    public int posterCacheMb() { return sp.getInt("posterCacheMb", 300); }
    public void setPosterCacheMb(int v) {
        sp.edit().putInt("posterCacheMb", v).apply();
    }
    public int idleShowSec() { return sp.getInt("idleShowSec", 30); }
    public void setIdleShowSec(int v) { sp.edit().putInt("idleShowSec", v).apply(); }
    public int idleRotateSec() { return sp.getInt("idleRotateSec", 20); }
    public void setIdleRotateSec(int v) { sp.edit().putInt("idleRotateSec", v).apply(); }
    public boolean keySound() { return sp.getBoolean("keySound", true); }
    public void setKeySound(boolean v) { sp.edit().putBoolean("keySound", v).apply(); }
    public boolean smartSkip() { return sp.getBoolean("smartSkip", true); }
    public void setSmartSkip(boolean v) { sp.edit().putBoolean("smartSkip", v).apply(); }
    public void setTmdbKey(String k) {
        sp.edit().putString("tmdbKey", k == null ? "" : k.trim()).apply();
    }
    public long lastUpdateCheck() { return sp.getLong("updCheck", 0); }
    public void setLastUpdateCheck(long t) { sp.edit().putLong("updCheck", t).apply(); }
    public int knownNewVersion() { return sp.getInt("updKnown", 0); }
    public void setKnownNewVersion(int v) { sp.edit().putInt("updKnown", v).apply(); }
    public String crashLog() { return sp.getString("crash", ""); }
    public long lastCrashRestartAt() { return sp.getLong("crashRestartAt", 0); }
    public void setLastCrashRestartAt(long v) {
        sp.edit().putLong("crashRestartAt", v).apply();
    }
    public String crashSeen() { return sp.getString("crashSeen", ""); }
    public void setCrashSeen(String v) {
        sp.edit().putString("crashSeen", v == null ? "" : v).commit();
    }
    public void setCrashLog(String s) { sp.edit().putString("crash", s).commit(); }
    public void clearCachePrefs() {
        sp.edit().remove("crash").apply();
    }
}

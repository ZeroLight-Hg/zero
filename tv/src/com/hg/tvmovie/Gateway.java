package com.hg.tvmovie;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import androidx.collection.ArrayMap;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Prefers;
import com.github.catvod.utils.Trans;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.Response;

/**
 * v8.0 adapter: original 极简影视 UI on top of the proven FongMi base.
 * All content calls mirror SiteViewModel's own logic (spider type 3,
 * remote type 4, CMS type 0/1/2) but run synchronously with a timeout
 * so the original UI's background loaders keep their shape. Detail /
 * playback / config-center actions go through the base activities and
 * spider action mechanism exactly like v7.9.
 */
public final class Gateway {

    private Gateway() {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "hg-gateway");
        t.setDaemon(true);
        return t;
    });
    /** Only used for its public CMS helpers (call/fetchPic). */
    private static final SiteViewModel HELPER = new SiteViewModel();

    private static volatile boolean configStarted = false;
    private static volatile boolean configReady = false;
    private static final List<Runnable> configWaiters = new ArrayList<>();

    // ---------- config lifecycle ----------

    public static boolean hasSites() {
        try {
            return !VodConfig.get().getSites().isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    public static String configUrl() {
        try {
            return VodConfig.getUrl();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Load the saved config once (same init as base HomeActivity). */
    public static void ensureConfig(Runnable done) {
        synchronized (configWaiters) {
            if (configReady) {
                if (done != null) MAIN.post(done);
                return;
            }
            if (done != null) configWaiters.add(done);
            if (configStarted) return;
            configStarted = true;
        }
        try {
            VodConfig.get().init().load(new Callback() {
                @Override public void success() { configDone(); }
                @Override public void error(String msg) { configDone(); }
            });
            LiveConfig.get().init().load();
            WallConfig.get().init();
        } catch (Throwable t) {
            configDone();
        }
    }

    private static void configDone() {
        List<Runnable> waiters;
        synchronized (configWaiters) {
            configReady = true;
            waiters = new ArrayList<>(configWaiters);
            configWaiters.clear();
        }
        for (Runnable r : waiters) MAIN.post(r);
    }

    /** Import a new config/interface address through the base loader. */
    public static void importConfig(String url, Callback callback) {
        synchronized (configWaiters) {
            configStarted = true;
            configReady = false;
        }
        VodConfig.load(Config.find(url, 0), new Callback() {
            @Override public void success() {
                configDone();
                if (callback != null) callback.success();
            }
            @Override public void error(String msg) {
                configDone();
                if (callback != null) callback.error(msg);
            }
        });
    }

    // ---------- sites ----------

    public static List<Site> visibleSites() {
        List<Site> out = new ArrayList<>();
        try {
            for (Site s : VodConfig.get().getSites())
                if (!s.isHide()) out.add(s);
        } catch (Throwable ignored) {}
        return out;
    }

    public static Site siteByKey(String key) {
        if (key == null || key.isEmpty()) return null;
        try {
            Site s = VodConfig.get().getSite(key);
            return s == null || s.isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    public static Site homeSite() {
        try {
            Site s = VodConfig.get().getHome();
            return s == null || s.isEmpty() ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    public static int homeIndex() {
        List<Site> sites = visibleSites();
        Site home = homeSite();
        if (home != null)
            for (int i = 0; i < sites.size(); i++)
                if (sites.get(i).getKey().equals(home.getKey())) return i;
        return 0;
    }

    public static void setHomeByIndex(int idx) {
        List<Site> sites = visibleSites();
        if (idx < 0 || idx >= sites.size()) return;
        try {
            VodConfig.get().setHome(sites.get(idx));
        } catch (Throwable ignored) {}
    }

    /** Sites in the original UI's Store.Api shape (kind=spider routes
     *  every call through SpiderEngine -> Gateway). */
    public static List<Store.Api> storeApis() {
        List<Store.Api> out = new ArrayList<>();
        String cfg = configUrl();
        for (Site s : visibleSites()) {
            Store.Api a = new Store.Api();
            a.name = s.getName();
            a.siteKey = s.getKey();
            a.type = s.getType();
            a.kind = "spider";
            a.siteApi = s.getApi();
            a.ext = s.getExt();
            a.configUrl = cfg;
            a.url = (cfg.isEmpty() ? "vod" : cfg) + "#" + s.getKey();
            out.add(a);
        }
        return out;
    }

    // ---------- result conversion ----------

    public static Cms.Page toPage(Result result, Site site) {
        Cms.Page page = new Cms.Page();
        if (result == null) return page;
        for (com.fongmi.android.tv.bean.Class c : result.getTypes()) {
            Cms.Category cat = new Cms.Category();
            cat.id = c.getTypeId();
            cat.name = c.getTypeName();
            cat.flag = c.getTypeFlag();
            page.classes.add(cat);
        }
        for (Vod v : result.getList()) page.list.add(toVod(v, site));
        Integer pc = result.getPageCount();
        page.pageCount = pc == null || pc < 1 ? 1 : pc;
        return page;
    }

    public static Cms.Vod toVod(Vod v, Site site) {
        Cms.Vod out = new Cms.Vod();
        out.id = v.getId();
        out.name = v.getName();
        out.pic = v.getPic();
        out.remarks = v.getRemarks();
        out.year = v.getYear();
        out.area = v.getArea();
        out.actor = v.getActor();
        out.director = v.getDirector();
        out.content = v.getContent();
        out.typeName = v.getTypeName();
        out.playFrom = v.getPlayFrom();
        out.playUrl = v.getPlayUrl();
        out.action = v.getAction();
        out.tag = v.getTag();
        String key = v.getSiteKey();
        if (key == null || key.isEmpty())
            key = site != null ? site.getKey() : "";
        out.siteKey = key;
        return out;
    }

    // ---------- synchronous content calls (SiteViewModel logic) ----------

    public static final class Outcome {
        public Cms.Page page = new Cms.Page();
        public String error = "";
        public String msg = "";
    }

    private static Outcome run(Callable<Result> call, Site site, long timeoutMs) {
        Outcome out = new Outcome();
        Future<Result> f = POOL.submit(call);
        try {
            Result r = f.get(Math.max(1000, timeoutMs), TimeUnit.MILLISECONDS);
            if (r != null) {
                if (site != null) setTypes(site, r);
                out.page = toPage(r, site);
                out.msg = r.getMsg();
            }
        } catch (Throwable t) {
            f.cancel(true);
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            String m = cause.getMessage();
            out.error = m == null || m.isEmpty()
                    ? cause.getClass().getSimpleName() : m;
        }
        return out;
    }

    // v8.22.17 boss: interface category filter. Home result
    // carries per-type filter definitions; keep them keyed
    // site|tid so the filter panel can map selections to
    // source extend params.
    private static final java.util.Map<String,
            java.util.List<com.fongmi.android.tv.bean.Filter>>
            FILTERS = new java.util.concurrent.ConcurrentHashMap<>();

    public static java.util.List<com.fongmi.android.tv.bean.Filter>
            filtersFor(Site site, String tid) {
        if (site == null) return java.util.Collections.emptyList();
        java.util.List<com.fongmi.android.tv.bean.Filter> f =
                FILTERS.get(site.getKey() + "|" + tid);
        return f == null ? java.util.Collections.emptyList() : f;
    }

    private static void setTypes(Site site, Result result) {
        // v8.22.19 boss: panel still showed our local groups.
        // Roots: (1) filters embedded in each class entry were
        // ignored, only top-level filters map was harvested;
        // (2) fresh home cache skips Gateway.home entirely, so
        // FILTERS stayed empty all session (panel now fetches).
        try {
            for (java.util.Map.Entry<String,
                    java.util.List<com.fongmi.android.tv.bean.Filter>> e
                    : result.getFilters().entrySet())
                if (e.getValue() != null && !e.getValue().isEmpty())
                    FILTERS.put(site.getKey() + "|" + e.getKey(),
                            e.getValue());
            for (com.fongmi.android.tv.bean.Class c
                    : result.getTypes())
                if (c.getFilters() != null
                        && !c.getFilters().isEmpty())
                    FILTERS.put(site.getKey() + "|"
                            + c.getTypeId(), c.getFilters());
        } catch (Throwable ignored) {}
        result.getTypes().stream()
                .filter(type -> result.getFilters().containsKey(type.getTypeId()))
                .forEach(type -> type.setFilters(
                        result.getFilters().get(type.getTypeId())));
        List<com.fongmi.android.tv.bean.Class> types = site.getCategories()
                .stream()
                .flatMap(cate -> result.getTypes().stream()
                        .filter(type -> cate.equals(type.getTypeName())))
                .toList();
        if (!types.isEmpty()) result.setTypes(types);
    }

    public static Outcome home(Site site, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        return run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                boolean crash = Prefers.getBoolean("crash");
                String homeContent = crash ? "" : spider.homeContent(true);
                String homeVideoContent = crash ? "" : spider.homeVideoContent();
                Prefers.put("crash", false);
                SpiderDebug.log("home", homeContent);
                SpiderDebug.log("homeVideo", homeVideoContent);
                Result result = Result.fromJson(homeContent);
                List<Vod> list = Result.fromJson(homeVideoContent).getList();
                if (!list.isEmpty()) result.setList(list);
                setTypes(site, result);
                return result;
            } else if (site.getType() == 4) {
                ArrayMap<String, String> params = new ArrayMap<>();
                params.put("filter", "true");
                String homeContent = HELPER.call(site.fetchExt(), params);
                SpiderDebug.log("home", homeContent);
                Result result = Result.fromJson(homeContent);
                setTypes(site, result);
                return result;
            } else {
                try (Response response = OkHttp.newCall(
                        site.getApi(), site.getHeader()).execute()) {
                    String homeContent = response.body().string();
                    SpiderDebug.log("home", homeContent);
                    Result result = Result.fromType(site.getType(), homeContent);
                    setTypes(site, result);
                    HELPER.fetchPic(site, result);
                    return result;
                }
            }
        }, site, timeoutMs);
    }

    public static Outcome category(Site site, String tid, int page,
                                   long timeoutMs) {
        return category(site, tid, page, null, timeoutMs);
    }

    /** Category with source filter extend (v8.22.17). Type3
     *  spider categoryContent(tid,pg,true,extend); type4 ext
     *  base64 JSON; CMS types have no filter protocol ->
     *  caller falls back to local strict filtering. */
    public static Outcome category(Site site, String tid, int page,
            java.util.Map<String, String> extend, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        return run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                String content = spider.categoryContent(
                        tid, String.valueOf(page), true,
                        extend == null ? new HashMap<>()
                                : new HashMap<>(extend));
                SpiderDebug.log("category", content);
                return Result.fromJson(content);
            }
            ArrayMap<String, String> params = new ArrayMap<>();
            if (site.getType() == 4) {
                String extJson = "{}";
                if (extend != null && !extend.isEmpty()) {
                    StringBuilder eb = new StringBuilder("{");
                    boolean first = true;
                    for (java.util.Map.Entry<String, String> e
                            : extend.entrySet()) {
                        if (!first) eb.append(',');
                        first = false;
                        eb.append('"').append(e.getKey())
                          .append("\":\"")
                          .append(e.getValue().replace("\"", ""))
                          .append('"');
                    }
                    extJson = eb.append('}').toString();
                }
                params.put("ext", com.github.catvod.utils.Util.base64(
                        extJson, com.github.catvod.utils.Util.URL_SAFE));
            }
            params.put("ac", site.getType() == 0 ? "videolist" : "detail");
            params.put("t", tid);
            params.put("pg", String.valueOf(page));
            String content = HELPER.call(site, params);
            SpiderDebug.log("category", content);
            return Result.fromType(site.getType(), content);
        }, site, timeoutMs);
    }

    public static Outcome detail(Site site, String id, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        return run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                String content = spider.detailContent(Arrays.asList(id));
                SpiderDebug.log("detail", content);
                Result result = Result.fromJson(content);
                Source.get().parse(result.getVod().setFlags());
                return result;
            }
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("ac", site.getType() == 0 ? "videolist" : "detail");
            params.put("ids", id);
            String content = HELPER.call(site, params);
            SpiderDebug.log("detail", content);
            Result result = Result.fromType(site.getType(), content);
            Source.get().parse(result.getVod().setFlags());
            return result;
        }, site, timeoutMs);
    }

    public static Outcome search(Site site, String keyword, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        String kw = Trans.t2s(keyword);
        return run(() -> {
            if (site.getType() == 3) {
                String content = site.recent().spider()
                        .searchContent(kw, false);
                SpiderDebug.log("search", content);
                Result result = Result.fromJson(content);
                for (Vod vod : result.getList()) vod.setSite(site);
                return result;
            }
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("wd", kw);
            params.put("quick", "false");
            params.put("extend", "");
            String content = HELPER.call(site, params);
            SpiderDebug.log("search", content);
            Result result = HELPER.fetchPic(
                    site, Result.fromType(site.getType(), content));
            for (Vod vod : result.getList()) vod.setSite(site);
            return result;
        }, site, timeoutMs);
    }

    /** Spider action （配置中心扫码登录等）: the spider pops its own
     *  dialog on the foreground activity, exactly like the base. */
    public static Outcome action(Site site, String action, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        return run(() -> {
            if (site.getType() == 3)
                return Result.fromJson(
                        site.recent().spider().action(action));
            if (site.getType() == 4)
                return Result.fromJson(OkHttp.string(action));
            return Result.empty();
        }, site, timeoutMs);
    }

    private static Outcome emptyError(String msg) {
        Outcome out = new Outcome();
        out.error = msg;
        return out;
    }

    // ---------- open detail/play in the base ----------

    public static void openVod(Activity activity, Cms.Vod vod,
                               String fallbackSiteKey) {
        String key = vod.siteKey == null || vod.siteKey.isEmpty()
                ? fallbackSiteKey : vod.siteKey;
        // v8.2 click poster loaded nothing: a stale/bogus siteKey
        // (e.g. from content cache of another config) makes detail
        // resolve to an empty site and silently show nothing.
        // Validate against live config, fall back to current/home.
        if (siteByKey(key) == null) {
            if (siteByKey(fallbackSiteKey) != null) key = fallbackSiteKey;
            else {
                Site home = homeSite();
                if (home != null) key = home.getKey();
            }
        }
        android.util.Log.i("HgMovie", "openVod key=" + key
                + " id=" + vod.id + " name=" + vod.name);
        HgVideoActivity.start(activity, key, vod.id, vod.name, vod.pic,
                vod.year, vod.backdrop, vod.content);
    }

    // ---------- history / favorites from the base database ----------

    public static List<Cms.Vod> historyVods() {
        List<Cms.Vod> out = new ArrayList<>();
        try {
            for (History h : History.get()) {
                Cms.Vod v = new Cms.Vod();
                v.id = h.getVodId();
                v.name = h.getVodName();
                v.pic = h.getVodPic();
                v.remarks = h.getVodRemarks();
                v.siteKey = h.getSiteKey();
                out.add(v);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static List<Cms.Vod> keepVods() {
        List<Cms.Vod> out = new ArrayList<>();
        try {
            for (Keep k : Keep.getVod()) {
                Cms.Vod v = new Cms.Vod();
                v.id = k.getVodId();
                v.name = k.getVodName();
                v.pic = k.getVodPic();
                v.siteKey = k.getSiteKey();
                out.add(v);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void deleteHistory(Cms.Vod vod) {
        try {
            for (History h : History.get())
                if (h.getSiteKey().equals(vod.siteKey)
                        && h.getVodId().equals(vod.id)) h.delete();
        } catch (Throwable ignored) {}
    }

    public static void deleteKeep(Cms.Vod vod) {
        try {
            for (Keep k : Keep.getVod())
                if (k.getSiteKey().equals(vod.siteKey)
                        && k.getVodId().equals(vod.id)) k.delete();
        } catch (Throwable ignored) {}
    }
}

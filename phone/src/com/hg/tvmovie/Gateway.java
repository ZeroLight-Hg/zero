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
import java.util.Map;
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

    // v3.27 shell popup root cause (evidence, not guess):
    // Public CatVodSpider Init (the spider jar's own
    // com.github.catvod.spider.Init) keeps the foreground
    // activity in a PRIVATE INSTANCE field `activity`,
    // written by a PRIVATE INSTANCE setActivity(Activity),
    // fed only by ActivityLifecycleCallbacks registered in
    // Init.init(Application). JarLoader calls that init
    // when the jar first loads -- on the phone the single
    // activity is already resumed by then and never
    // re-resumes when a config category is tapped, so
    // Init.activity() stays null and the spider reports
    // the shell cannot pop a dialog. On TV the user
    // navigates to a new activity after jar load, whose
    // resume feeds the callback, so TV pops fine.
    // v3.26 reflection never injected anything:
    // getMethod("setActivity") finds public methods only
    // (the real one is private), and Field.set(null, act)
    // on an instance field throws; both were swallowed.
    // Its loader+activity dedupe also skipped re-inject
    // after onActivityPaused cleared the field.
    // Fix: resolve Init through the spider instance's own
    // classloader (Guard inner payload loader, not the
    // outer shell copy), get its singleton via get() /
    // Loader.INSTANCE, and write the instance field /
    // private instance setter on EVERY spider call that
    // can pop a dialog. Verify via activity() getter.
    private static final java.util.Map<ClassLoader, Object[]>
            shellInitCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    static void registerShellActivity(Spider spider) {
        try {
            Activity act = com.fongmi.android.tv.App
                    .activity();
            if (act == null)
                act = com.github.catvod.Init.getActivity();
            if (act == null || spider == null) return;
            com.github.catvod.Init.setActivity(act);
            ClassLoader loader = spider.getClass()
                    .getClassLoader();
            if (loader == null) return;
            Object[] h = shellInitCache.get(loader);
            if (h == null) {
                h = resolveSpiderInit(loader);
                if (h != null) shellInitCache.put(loader, h);
            }
            if (h == null) return;
            Class<?> init = (Class<?>) h[0];
            Object inst = h[1];
            java.lang.reflect.Method setter =
                    (java.lang.reflect.Method) h[2];
            java.lang.reflect.Field field =
                    (java.lang.reflect.Field) h[3];
            java.lang.reflect.Field appField =
                    (java.lang.reflect.Field) h[4];
            boolean done = false;
            if (setter != null) {
                try {
                    setter.invoke(
                            java.lang.reflect.Modifier
                                    .isStatic(setter
                                            .getModifiers())
                                    ? null : inst, act);
                    done = true;
                } catch (Throwable ignored) {}
            }
            if (!done && field != null) {
                try {
                    field.set(
                            java.lang.reflect.Modifier
                                    .isStatic(field
                                            .getModifiers())
                                    ? null : inst, act);
                    done = true;
                } catch (Throwable ignored) {}
            }
            if (appField != null) {
                try {
                    Object cur = appField.get(
                            java.lang.reflect.Modifier
                                    .isStatic(appField
                                            .getModifiers())
                                    ? null : inst);
                    if (cur == null)
                        appField.set(
                                java.lang.reflect.Modifier
                                        .isStatic(appField
                                                .getModifiers())
                                        ? null : inst,
                                com.fongmi.android.tv.App
                                        .get());
                } catch (Throwable ignored) {}
            }
            try {
                java.lang.reflect.Method getter = null;
                for (String n : new String[]{"activity",
                        "getActivity"}) {
                    try {
                        getter = init.getDeclaredMethod(n);
                        break;
                    } catch (Throwable ignored) {}
                }
                if (getter != null) {
                    getter.setAccessible(true);
                    Object cur = getter.invoke(
                            java.lang.reflect.Modifier
                                    .isStatic(getter
                                            .getModifiers())
                                    ? null : inst);
                    SpiderDebug.log("shellActivity inject="
                            + done + " verified="
                            + (cur == act) + " act="
                            + act.getClass().getName());
                }
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private static Object[] resolveSpiderInit(
            ClassLoader loader) {
        try {
            Class<?> init = Class.forName(
                    "com.github.catvod.spider.Init",
                    false, loader);
            Object inst = null;
            try {
                java.lang.reflect.Method get =
                        init.getDeclaredMethod("get");
                get.setAccessible(true);
                inst = get.invoke(null);
            } catch (Throwable ignored) {}
            if (inst == null) {
                try {
                    Class<?> holder = Class.forName(
                            "com.github.catvod.spider"
                                    + ".Init$Loader",
                            true, loader);
                    java.lang.reflect.Field f = holder
                            .getDeclaredField("INSTANCE");
                    f.setAccessible(true);
                    inst = f.get(null);
                } catch (Throwable ignored) {}
            }
            java.lang.reflect.Method setter = null;
            try {
                setter = init.getDeclaredMethod(
                        "setActivity", Activity.class);
                setter.setAccessible(true);
            } catch (Throwable ignored) {}
            java.lang.reflect.Field field = null;
            for (String name : new String[]{"activity",
                    "mActivity", "currentActivity"}) {
                try {
                    java.lang.reflect.Field f =
                            init.getDeclaredField(name);
                    if (Activity.class.isAssignableFrom(
                            f.getType())) {
                        f.setAccessible(true);
                        field = f;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
            java.lang.reflect.Field appField = null;
            for (String name : new String[]{"app",
                    "context", "application"}) {
                try {
                    java.lang.reflect.Field f =
                            init.getDeclaredField(name);
                    if (f.getType().isAssignableFrom(
                            com.fongmi.android.tv.App
                                    .class)) {
                        f.setAccessible(true);
                        appField = f;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
            if (setter == null && field == null)
                return null;
            return new Object[]{init, inst, setter, field,
                    appField};
        } catch (Throwable t) {
            return null;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // v2.42 boss: 榜单一个都加载不出来. Root: v2.41
    // bounded pool(32) + per-site gate acquired BEFORE
    // global gate. Every seed searches the current site
    // first, so ~31 pool threads blocked on that one
    // site gate holding all pool threads; category/other
    // site tasks queued behind them past the 90s queue
    // timeout and the rank pool stayed empty. Cached
    // pool again (callers are bounded: seed/search
    // pools), global gate before site gate below.
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(16, r -> {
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
            loadConfigWithRetry(0);
        } catch (Throwable t) {
            configDone();
        }
    }

    /** v2.6: cold-start config load failed once every entry
     *  (first fetch/DNS/spider init), retry silently twice
     *  before declaring ready-with-no-sites. */
    private static void loadConfigWithRetry(final int attempt) {
        try {
            VodConfig.get().init().load(new Callback() {
                @Override public void success() { configDone(); }
                @Override public void error(String msg) {
                    if (attempt < 2) {
                        MAIN.postDelayed(
                                () -> loadConfigWithRetry(attempt + 1),
                                attempt == 0 ? 800 : 1800);
                    } else configDone();
                }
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

    // v2.54 boss: 接口管理长按删除站点/恢复站点.
    // Deleted keys are owned/persisted by PhoneActivity
    // (scoped to the config url) and pushed here so every
    // consumer of visibleSites() honours them at once:
    // home, search, rankings, swap-source.
    private static final java.util.Set<String> deletedSiteKeys =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void setDeletedSiteKeys(
            java.util.Collection<String> keys) {
        deletedSiteKeys.clear();
        if (keys != null)
            for (String k : keys)
                if (k != null && !k.isEmpty())
                    deletedSiteKeys.add(k);
    }

    public static boolean isSiteDeleted(String key) {
        return key != null && deletedSiteKeys.contains(key);
    }

    /** All non-hidden sites incl. user-deleted (manager). */
    public static List<Site> allSites() {
        List<Site> out = new ArrayList<>();
        try {
            for (Site s : VodConfig.get().getSites())
                if (!s.isHide()) out.add(s);
        } catch (Throwable ignored) {}
        return out;
    }

    public static List<Site> visibleSites() {
        List<Site> out = new ArrayList<>();
        for (Site s : allSites())
            if (!deletedSiteKeys.contains(s.getKey()))
                out.add(s);
        return out;
    }

    /** v2.40 boss: search only searched the current site.
     *  All sites the interface marks searchable (same flag
     *  the base cross-site search uses), hidden excluded.
     *  If a config marks none searchable, fall back to all
     *  visible sites so search is never a dead end. */
    public static List<Site> searchableSites() {
        List<Site> out = new ArrayList<>();
        for (Site s : visibleSites()) {
            try {
                if (s.isSearchable()) out.add(s);
            } catch (Throwable ignored) {}
        }
        return out.isEmpty() ? visibleSites() : out;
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

    /** v3.03: restore the backed-up home site after a
     *  reinstall auto-reimport (key may no longer exist). */
    public static void setHomeByKey(String key) {
        if (key == null || key.isEmpty()) return;
        for (Site s : visibleSites()) {
            if (key.equals(s.getKey())) {
                try {
                    VodConfig.get().setHome(s);
                } catch (Throwable ignored) {}
                return;
            }
        }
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
            try {
                for (com.fongmi.android.tv.bean.Filter f
                        : c.getFilters()) {
                    if (f == null || f.getKey() == null
                            || f.getKey().trim().isEmpty()) continue;
                    Cms.FilterGroup g = new Cms.FilterGroup();
                    g.key = f.getKey().trim();
                    g.name = f.getName() == null
                            || f.getName().trim().isEmpty()
                            ? g.key : f.getName().trim();
                    // display-only rename, value sent unchanged
                    if (g.name.equals("剧情")) g.name = "类型";
                    for (com.fongmi.android.tv.bean.Value v
                            : f.getValue()) {
                        if (v == null) continue;
                        String n = v.getN() == null ? ""
                                : v.getN().trim();
                        String val = v.getV() == null ? ""
                                : v.getV().trim();
                        if (n.isEmpty() && val.isEmpty()) continue;
                        g.valueNames.add(n.isEmpty() ? val : n);
                        g.valueVals.add(val);
                    }
                    if (!g.valueNames.isEmpty())
                        cat.filters.add(g);
                }
            } catch (Throwable ignored) {}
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
        // v2.10: some spiders return episodes only as
        // vod_flags (flag + episodes) with empty
        // vod_play_from/url; fold them back into the
        // playFrom/playUrl shape the sheet parses, else
        // the sheet wrongly says no episodes returned.
        if ((out.playUrl == null || out.playUrl.trim().isEmpty())
                && v.getFlags() != null && !v.getFlags().isEmpty()) {
            StringBuilder from = new StringBuilder();
            StringBuilder url = new StringBuilder();
            StringBuilder codes = new StringBuilder();
            for (com.fongmi.android.tv.bean.Flag f : v.getFlags()) {
                StringBuilder eps = new StringBuilder();
                if (f.getEpisodes() != null) {
                    for (com.fongmi.android.tv.bean.Episode e
                            : f.getEpisodes()) {
                        if (e.getUrl() == null
                                || e.getUrl().trim().isEmpty())
                            continue;
                        if (eps.length() > 0) eps.append('#');
                        String nm = e.getName() == null ? ""
                                : e.getName().trim();
                        if (!nm.isEmpty())
                            eps.append(nm).append('$');
                        eps.append(e.getUrl().trim());
                    }
                }
                if (eps.length() == 0
                        && f.getUrls() != null
                        && !f.getUrls().trim().isEmpty())
                    eps.append(f.getUrls().trim());
                if (eps.length() == 0) continue;
                if (from.length() > 0) {
                    from.append("$$$");
                    url.append("$$$");
                    codes.append("$$$");
                }
                String fn = f.getShow();
                from.append(fn == null || fn.trim().isEmpty()
                        ? "线路" : fn.trim());
                // v2.17: keep the real flag code; folding
                // only the show name made playerContent
                // receive "夸克原画" instead of the code the
                // spider expects -> "这里什么都没有".
                String fc = f.getFlag();
                codes.append(fc == null || fc.trim().isEmpty()
                        ? (fn == null ? "" : fn.trim())
                        : fc.trim());
                url.append(eps);
            }
            if (url.length() > 0) {
                out.playFrom = from.toString();
                out.playUrl = url.toString();
                out.playFlag = codes.toString();
            }
        }
        out.action = v.getAction();
        out.tag = v.getTag();
        String key = v.getSiteKey();
        if (key == null || key.isEmpty())
            key = site != null ? site.getKey() : "";
        out.siteKey = key;
        // v2.40: carry the source site name so all-site
        // search results can label where each title is from.
        if (site != null && site.getName() != null)
            out.siteName = site.getName();
        else {
            Site byKey = siteByKey(key);
            if (byKey != null && byKey.getName() != null)
                out.siteName = byKey.getName();
        }
        return out;
    }

    // ---------- synchronous content calls (SiteViewModel logic) ----------

    public static final class Outcome {
        public Cms.Page page = new Cms.Page();
        public String error = "";
        public String msg = "";
        // v2.17: original base Vod bean from detail, kept
        // verbatim (flag codes/episode urls/tag) for inject
        // fallback; reconstruction from strings loses them.
        public Vod bean = null;
    }

    // v2.16: raw-content update times (vod_time/last),
    // captured inside the callable thread, merged by id.
    private static final ThreadLocal<Map<String, String>>
            TIMES = new ThreadLocal<>();

    private static void captureTimes(String content) {
        try {
            Map<String, String> holder = TIMES.get();
            if (holder != null)
                holder.putAll(Cms.parseUpdateTimes(content));
        } catch (Throwable ignored) {}
    }

    // v2.32 boss: 高分美剧/经典剧集出不来根源之一 --
    // 16 parallel searches + category fetches hammered the
    // same spider instance concurrently (not thread-safe),
    // returning empty. Cap concurrent interface calls at 3.
    // v2.38: fair gate so seed searches submitted early
    // are not starved by later category fetches.
    // v2.41 boss: 全站搜索/匹配太慢. The old single gate
    // (3) serialised DIFFERENT sites too, although only
    // the same spider instance is not thread-safe. Now:
    // per-site gate = 1 (same spider never concurrent),
    // global gate = 6 (different sites truly parallel).
    private static final java.util.concurrent.Semaphore
            CALL_GATE = new java.util.concurrent.Semaphore(
                    4, true);
    private static final java.util.Map<String,
            java.util.concurrent.Semaphore> SITE_GATES =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static java.util.concurrent.Semaphore
            siteGate(Site site) {
        String k = site == null || site.getKey() == null
                ? "" : site.getKey();
        return SITE_GATES.computeIfAbsent(k,
                x -> new java.util.concurrent.Semaphore(
                        1, true));
    }

    private static Outcome run(Callable<Result> call, Site site, long timeoutMs) {
        Outcome out = new Outcome();
        Map<String, String> times =
                new java.util.concurrent.ConcurrentHashMap<>();
        // v2.34 boss: 经典剧集/高分美剧从来没匹配出来过.
        // Root: timeout counted from submit, including
        // CALL_GATE queue wait. Rank build fires pool
        // category fetches + classic/US/CTV seed searches
        // at the same spider; gate=3, so seed searches
        // timed out in queue before ever running (classic
        // movie ran later, less contention, so it worked).
        // Fix: timeout starts when the gate is acquired;
        // queue wait gets its own generous cap.
        final long[] startedAt = {0};
        Future<Result> f = POOL.submit(() -> {
            TIMES.set(times);
            boolean gated = false, siteGated = false;
            java.util.concurrent.Semaphore sg = siteGate(site);
            try {
                // v2.43: site gate BEFORE global gate. With
                // global first, threads waiting on one busy
                // site held global permits and starved calls
                // to idle sites (seed charts all search the
                // current site first). POOL is a cached pool
                // since v2.42, so waiting threads no longer
                // exhaust a bounded pool.
                sg.acquire();
                siteGated = true;
                CALL_GATE.acquire();
                gated = true;
                startedAt[0] = System.currentTimeMillis();
                return call.call();
            } finally {
                if (gated) CALL_GATE.release();
                if (siteGated) sg.release();
                TIMES.remove();
            }
        });
        try {
            Result r = null;
            long waitStart = System.currentTimeMillis();
            while (true) {
                try {
                    r = f.get(500, TimeUnit.MILLISECONDS);
                    break;
                } catch (java.util.concurrent.TimeoutException te) {
                    long now = System.currentTimeMillis();
                    if (startedAt[0] > 0
                            && now - startedAt[0]
                                    > Math.max(1000, timeoutMs))
                        throw te;
                    if (startedAt[0] == 0
                            && now - waitStart > 90000)
                        throw te;
                }
            }
            if (r != null) {
                try { out.bean = r.getVod(); }
                catch (Throwable ignored) {}
                out.page = toPage(r, site);
                for (Cms.Vod v : out.page.list) {
                    String time = times.get(v.id);
                    if (time != null && !time.isEmpty())
                        v.updateTime = time;
                }
                out.msg = r.getMsg();
            }
        } catch (Throwable t) {
            f.cancel(true);
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            String m = cause.getMessage();
            // v3.28 boss: never show raw exception names
            // (TimeoutException) to the user.
            if (cause instanceof
                    java.util.concurrent.TimeoutException
                    || t instanceof
                    java.util.concurrent.TimeoutException)
                out.error = "接口响应太慢";
            else
                out.error = m == null || m.isEmpty()
                        ? "接口没有返回" : m;
        }
        return out;
    }

    private static void setTypes(Site site, Result result) {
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
                // v3.27: home/interface loading path stays
                // exactly pre-v3.26 (no reflection before
                // homeContent); popup injection runs on
                // category/action/detail/search only.
                boolean crash = Prefers.getBoolean("crash");
                String homeContent = crash ? "" : spider.homeContent(true);
                Prefers.put("crash", false);
                SpiderDebug.log("home", homeContent);
                captureTimes(homeContent);
                Result result = Result.fromJson(homeContent);
                // v3.29 boss: one load, directly in. Serial
                // homeContent+homeVideoContent shared one
                // budget and doubled wait; when homeContent
                // already carries films, skip second call.
                if (result.getList() == null
                        || result.getList().isEmpty()) {
                    String homeVideoContent = crash ? ""
                            : spider.homeVideoContent();
                    SpiderDebug.log("homeVideo", homeVideoContent);
                    List<Vod> list = Result.fromJson(
                            homeVideoContent).getList();
                    if (!list.isEmpty()) result.setList(list);
                }
                setTypes(site, result);
                return result;
            } else if (site.getType() == 4) {
                ArrayMap<String, String> params = new ArrayMap<>();
                params.put("filter", "true");
                String homeContent = HELPER.call(site.fetchExt(), params);
                SpiderDebug.log("home", homeContent);
                captureTimes(homeContent);
                Result result = Result.fromJson(homeContent);
                setTypes(site, result);
                return result;
            } else {
                try (Response response = OkHttp.newCall(
                        site.getApi(), site.getHeader()).execute()) {
                    String homeContent = response.body().string();
                    SpiderDebug.log("home", homeContent);
                captureTimes(homeContent);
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
        return category(site, tid, page, timeoutMs, null);
    }

    /** v2.11: category with interface filter extend, same
     *  shapes as base SiteApi.categoryContent (spider map,
     *  type1 f=json, type4 ext=base64 json). */
    public static Outcome category(Site site, String tid, int page,
                                   long timeoutMs,
                                   HashMap<String, String> extend) {
        if (site == null) return emptyError("站点不存在");
        final HashMap<String, String> ext = extend == null
                ? new HashMap<>() : new HashMap<>(extend);
        return run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                registerShellActivity(spider);
                String content = spider.categoryContent(
                        tid, String.valueOf(page), true, ext);
                SpiderDebug.log("category", content);
                captureTimes(content);
                return Result.fromJson(content);
            }
            ArrayMap<String, String> params = new ArrayMap<>();
            if (site.getType() == 1 && !ext.isEmpty())
                params.put("f", extendJson(ext));
            if (site.getType() == 4)
                params.put("ext", com.github.catvod.utils.Util.base64(
                        extendJson(ext),
                        com.github.catvod.utils.Util.URL_SAFE));
            params.put("ac", site.getType() == 0 ? "videolist" : "detail");
            params.put("t", tid);
            params.put("pg", String.valueOf(page));
            String content = HELPER.call(site, params);
            SpiderDebug.log("category", content);
                captureTimes(content);
            return Result.fromType(site.getType(), content);
        }, site, timeoutMs);
    }

    private static String extendJson(HashMap<String, String> ext) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (java.util.Map.Entry<String, String> e
                : ext.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(jsonEsc(e.getKey()))
                    .append("\":\"")
                    .append(jsonEsc(e.getValue() == null
                            ? "" : e.getValue())).append('"');
        }
        return sb.append('}').toString();
    }

    private static String jsonEsc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    public static Outcome detail(Site site, String id, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        Outcome o = run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                registerShellActivity(spider);
                String content = spider.detailContent(Arrays.asList(id));
                SpiderDebug.log("detail", content);
                captureTimes(content);
                Result result = Result.fromJson(content);
                Source.get().parse(result.getVod().setFlags());
                return result;
            }
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("ac", site.getType() == 0 ? "videolist" : "detail");
            params.put("ids", id);
            String content = HELPER.call(site, params);
            SpiderDebug.log("detail", content);
                captureTimes(content);
            Result result = Result.fromType(site.getType(), content);
            Source.get().parse(result.getVod().setFlags());
            return result;
        }, site, timeoutMs);
        if (o.bean != null) stashBean(id, o.bean);
        return o;
    }

    public static Outcome search(Site site, String keyword, long timeoutMs) {
        if (site == null) return emptyError("站点不存在");
        String kw = Trans.t2s(keyword);
        return run(() -> {
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                registerShellActivity(spider);
                String content = spider
                        .searchContent(kw, false);
                SpiderDebug.log("search", content);
                captureTimes(content);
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
                captureTimes(content);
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
            if (site.getType() == 3) {
                Spider spider = site.recent().spider();
                registerShellActivity(spider);
                return Result.fromJson(spider.action(action));
            }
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

    // ---------- v2.12: detail already fetched by the sheet ----------
    /** Sheet detail (lines/episodes) handed to the player so
     *  playback does not throw it away and re-query the spider
     *  once (base single attempt, 30s timeout, empty shell =
     *  stuck on loading). Keyed by site+id, consumed once. */
    public static final class PendingDetail {
        public String key = "", id = "", name = "", pic = "",
                year = "", area = "", actor = "", director = "",
                content = "", typeName = "", remarks = "",
                playFrom = "", playUrl = "", playFlag = "";
        public Vod bean = null;
    }

    private static PendingDetail pendingDetail;
    // v2.17: last original detail bean by vod id.
    private static Vod lastBean;
    private static String lastBeanId = "";
    public static synchronized void stashBean(String id, Vod bean) {
        if (bean == null) return;
        lastBean = bean;
        lastBeanId = id == null ? "" : id;
    }
    public static synchronized Vod lastDetailBean(String id) {
        if (lastBean == null) return null;
        if (id != null && !id.isEmpty()
                && !id.equals(lastBeanId)
                && !id.equals(lastBean.getId())) return null;
        return lastBean;
    }

    public static synchronized void stashDetail(String key,
            Cms.Vod vod) {
        if (vod == null || vod.playUrl == null
                || vod.playUrl.trim().isEmpty()
                || Cms.parsePlay(vod.playFrom, vod.playUrl)
                        .isEmpty()) {
            pendingDetail = null;
            return;
        }
        PendingDetail d = new PendingDetail();
        d.key = key == null ? "" : key;
        d.id = vod.id == null ? "" : vod.id;
        d.name = vod.name == null ? "" : vod.name;
        d.pic = vod.pic == null ? "" : vod.pic;
        d.year = vod.year == null ? "" : vod.year;
        d.area = vod.area == null ? "" : vod.area;
        d.actor = vod.actor == null ? "" : vod.actor;
        d.director = vod.director == null ? "" : vod.director;
        d.content = vod.content == null ? "" : vod.content;
        d.typeName = vod.typeName == null ? "" : vod.typeName;
        d.remarks = vod.remarks == null ? "" : vod.remarks;
        d.playFrom = vod.playFrom == null ? "" : vod.playFrom;
        d.playUrl = vod.playUrl;
        d.playFlag = vod.playFlag == null ? "" : vod.playFlag;
        d.bean = lastDetailBean(vod.id);
        pendingDetail = d;
    }

    public static synchronized PendingDetail takeDetail(
            String key, String id) {
        PendingDetail d = pendingDetail;
        pendingDetail = null;
        if (d == null) return null;
        if (id != null && !id.isEmpty() && !id.equals(d.id))
            return null;
        if (key != null && !key.isEmpty() && !d.key.isEmpty()
                && !key.equals(d.key)) return null;
        return d;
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
        stashDetail(key, vod);
        // v2.46: carry drawer detail into player so the
        // detail half is populated on frame one, not after
        // the base spider detail fetch (boss video: empty
        // detail ~4s).
        HgVideoActivity.start(activity, key, vod.id, vod.name, vod.pic,
                vod.year, vod.backdrop, vod.content,
                vod.area, vod.actor, vod.director,
                vod.typeName, vod.remarks);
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
                try { v.histPosition = h.getPosition(); } catch (Throwable ignored) {}
                try { v.histDuration = h.getDuration(); } catch (Throwable ignored) {}
                try { v.histTime = h.getCreateTime(); } catch (Throwable ignored) {}
                out.add(v);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** v2.10 episode-card progress: fraction watched (0..1)
     *  for the episode matching name/url in watch history,
     *  -1 when none. History keeps the latest episode per
     *  title, so only that card shows a bar - never faked. */
    public static float episodeProgress(String siteKey,
            String vodId, String vodName, String epName,
            String epUrl) {
        try {
            for (History h : History.get()) {
                boolean sameVod = vodId != null && !vodId.isEmpty()
                        && vodId.equals(h.getVodId())
                        && (siteKey == null || siteKey.isEmpty()
                            || siteKey.equals(h.getSiteKey()));
                if (!sameVod && vodName != null
                        && !vodName.isEmpty()
                        && vodName.equals(h.getVodName()))
                    sameVod = true;
                if (!sameVod) continue;
                boolean sameEp = epUrl != null && !epUrl.isEmpty()
                        && epUrl.equals(h.getEpisodeUrl());
                if (!sameEp && epName != null && !epName.isEmpty()
                        && h.getVodRemarks() != null
                        && (h.getVodRemarks().equals(epName)
                            || h.getVodRemarks().contains(epName)
                            || epName.contains(
                                    h.getVodRemarks())))
                    sameEp = true;
                if (!sameEp) continue;
                long pos = h.getPosition(), dur = h.getDuration();
                if (dur <= 0 || pos <= 0) return -1f;
                float f = (float) pos / (float) dur;
                return Math.max(0.02f, Math.min(1f, f));
            }
        } catch (Throwable ignored) {}
        return -1f;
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

    /** v2.23 settings: clear saved intro/outro skip points
     *  (跳过片头片尾 off). Returns rows cleared. */
    public static int clearSkipPoints() {
        int n = 0;
        try {
            for (History h : History.get()) {
                if (h.getOpening() > 0 || h.getEnding() > 0) {
                    h.setOpening(0);
                    h.setEnding(0);
                    h.save();
                    n++;
                }
            }
        } catch (Throwable ignored) {}
        return n;
    }

    /** v2.23 backup: history + favorites as local JSON. */
    public static String backupJson() {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("app", "Zero");
            root.put("version", 1);
            org.json.JSONArray hs = new org.json.JSONArray();
            for (History h : History.get()) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("key", h.getKey());
                o.put("name", h.getVodName());
                o.put("pic", h.getVodPic());
                o.put("flag", h.getVodFlag());
                o.put("remarks", h.getVodRemarks());
                o.put("episodeUrl", h.getEpisodeUrl());
                o.put("position", h.getPosition());
                o.put("duration", h.getDuration());
                o.put("opening", h.getOpening());
                o.put("ending", h.getEnding());
                o.put("createTime", h.getCreateTime());
                hs.put(o);
            }
            root.put("history", hs);
            org.json.JSONArray ks = new org.json.JSONArray();
            for (Keep k : Keep.getVod()) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("key", k.getKey());
                o.put("siteName", k.getSiteName());
                o.put("name", k.getVodName());
                o.put("pic", k.getVodPic());
                o.put("createTime", k.getCreateTime());
                o.put("type", k.getType());
                ks.put(o);
            }
            root.put("keep", ks);
            return root.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Restore backup JSON into base tables. Returns
     *  [historyCount, keepCount] or null on bad file. */
    public static int[] restoreJson(String raw) {
        try {
            org.json.JSONObject root =
                    new org.json.JSONObject(raw);
            if (!"Zero".equals(root.optString("app")))
                return null;
            int hc = 0, kc = 0;
            org.json.JSONArray hs =
                    root.optJSONArray("history");
            if (hs != null) for (int i = 0; i < hs.length(); i++) {
                org.json.JSONObject o = hs.optJSONObject(i);
                if (o == null || o.optString("key").isEmpty())
                    continue;
                History h = new History();
                h.setKey(o.optString("key"));
                h.setVodName(o.optString("name"));
                h.setVodPic(o.optString("pic"));
                h.setVodFlag(o.optString("flag"));
                h.setVodRemarks(o.optString("remarks"));
                h.setEpisodeUrl(o.optString("episodeUrl"));
                h.setPosition(o.optLong("position"));
                h.setDuration(o.optLong("duration"));
                h.setOpening(o.optLong("opening"));
                h.setEnding(o.optLong("ending"));
                h.setCreateTime(o.optLong("createTime"));
                h.save();
                hc++;
            }
            org.json.JSONArray ks = root.optJSONArray("keep");
            if (ks != null) for (int i = 0; i < ks.length(); i++) {
                org.json.JSONObject o = ks.optJSONObject(i);
                if (o == null || o.optString("key").isEmpty())
                    continue;
                Keep k = new Keep();
                k.setKey(o.optString("key"));
                k.setSiteName(o.optString("siteName"));
                k.setVodName(o.optString("name"));
                k.setVodPic(o.optString("pic"));
                k.setCreateTime(o.optLong("createTime"));
                k.setType(o.optInt("type"));
                k.save();
                kc++;
            }
            return new int[]{hc, kc};
        } catch (Throwable t) {
            return null;
        }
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

    // ---------- phone v2.1: favorites + episode prepare ----------

    public static String keepKey(Cms.Vod vod, String fallbackSiteKey) {
        String key = vod.siteKey == null || vod.siteKey.isEmpty()
                ? fallbackSiteKey : vod.siteKey;
        if (siteByKey(key) == null) {
            if (siteByKey(fallbackSiteKey) != null) key = fallbackSiteKey;
            else {
                Site home = homeSite();
                if (home != null) key = home.getKey();
            }
        }
        return (key == null ? "" : key) + "@@@" + (vod.id == null ? "" : vod.id);
    }

    public static boolean isKeep(Cms.Vod vod, String fallbackSiteKey) {
        try { return Keep.find(keepKey(vod, fallbackSiteKey)) != null; }
        catch (Throwable t) { return false; }
    }

    /** Toggle favorite in the base Keep table. Returns new state. */
    public static boolean toggleKeep(Cms.Vod vod, String fallbackSiteKey,
                                     String siteName) {
        try {
            String key = keepKey(vod, fallbackSiteKey);
            Keep old = Keep.find(key);
            if (old != null) { old.delete(); return false; }
            Keep keep = new Keep();
            keep.setKey(key);
            try { keep.setCid(VodConfig.getCid()); } catch (Throwable ignored) {}
            keep.setVodPic(vod.pic == null ? "" : vod.pic);
            keep.setVodName(vod.name == null ? "" : vod.name);
            keep.setSiteName(siteName == null ? "" : siteName);
            keep.setCreateTime(System.currentTimeMillis());
            keep.save();
            return true;
        } catch (Throwable t) {
            return isKeep(vod, fallbackSiteKey);
        }
    }

    /**
     * Phone detail-sheet episode pick: write the chosen episode into
     * the base History record (vodRemarks = episode name), which is
     * exactly how VideoActivity.findEpisode resumes an episode.
     * Same episode keeps its position; a different one restarts at 0.
     */
    public static void prepareEpisode(Cms.Vod vod, String fallbackSiteKey,
                                      String flag, String episodeName,
                                      String episodeUrl) {
        try {
            String key = keepKey(vod, fallbackSiteKey);
            History h = History.find(key);
            if (h == null) {
                h = new History();
                h.setKey(key);
                try { h.cid(VodConfig.getCid()); } catch (Throwable ignored) {}
            }
            boolean same = episodeName != null
                    && episodeName.equals(h.getVodRemarks());
            h.setVodName(vod.name == null ? "" : vod.name);
            h.setVodPic(vod.pic == null ? "" : vod.pic);
            if (flag != null && !flag.isEmpty()) h.setVodFlag(flag);
            h.setVodRemarks(episodeName == null ? "" : episodeName);
            if (episodeUrl != null) h.setEpisodeUrl(episodeUrl);
            if (!same) { h.setPosition(0); h.setDuration(0); }
            h.setCreateTime(System.currentTimeMillis());
            h.save();
        } catch (Throwable ignored) {}
    }
}

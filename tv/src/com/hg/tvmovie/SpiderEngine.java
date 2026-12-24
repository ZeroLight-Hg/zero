package com.hg.tvmovie;

import android.app.Activity;
import android.content.Context;

import com.fongmi.android.tv.bean.Site;

import java.util.ArrayList;
import java.util.List;

/**
 * v8.0 shim with the original SpiderEngine API surface the UI calls,
 * backed by Gateway (FongMi base) instead of the old self-built spider
 * host. The UI code paths stay byte-for-byte the original where
 * possible; only the engine underneath changed.
 */
public final class SpiderEngine {

    public static final long CALL_TIMEOUT_MS = 15000; // v8.2 fail faster
    public static final long PROBE_TIMEOUT_MS = 15000;
    public static final long DIAG_TIMEOUT_MS = 5000;

    public static volatile String lastPlayerRaw = "";
    public static volatile String lastPlayerSite = "";

    public static final class CategoryPage {
        public String name = "";
        public String typeId = "";
        public Cms.Page page = new Cms.Page();
    }

    public static final class Result {
        public Cms.Page page = new Cms.Page();
        public String error = "";
        public int homeClasses = 0;
        public int homeVideos = 0;
        public int firstCategoryVideos = 0;
        public final List<CategoryPage> categoryPages = new ArrayList<>();
        public boolean hasContent() {
            return !page.classes.isEmpty() || !page.list.isEmpty()
                    || homeClasses > 0 || homeVideos > 0;
        }
    }

    private static final SpiderEngine INSTANCE = new SpiderEngine();

    public static SpiderEngine get(Context ctx) { return INSTANCE; }

    /** Base App tracks the foreground activity itself (spider dialogs). */
    public static void setActivity(Activity act) {}
    public static void clearActivity(Activity act) {}
    public static void invalidateSpiders() {}
    public void clearFailure(Store.Api site) {}
    public void prepareForSwitch(Store.Api site) {}

    private Site siteOf(Store.Api api) {
        if (api == null) return null;
        Site s = Gateway.siteByKey(api.siteKey);
        if (s != null) return s;
        // fallback: url is configUrl#siteKey
        if (api.url != null && api.url.contains("#"))
            return Gateway.siteByKey(
                    api.url.substring(api.url.lastIndexOf('#') + 1));
        return null;
    }

    private Result wrap(Gateway.Outcome o) {
        Result r = new Result();
        if (o != null) {
            r.page = o.page;
            r.error = o.error;
            r.homeClasses = o.page.classes.size();
            r.homeVideos = o.page.list.size();
        }
        return r;
    }

    public Result home(Store.Api site, long timeoutMs) {
        return home(site, timeoutMs, true);
    }

    public Result home(Store.Api site, long timeoutMs,
                       boolean fillCategories) {
        Site s = siteOf(site);
        Result r = wrap(Gateway.home(s, timeoutMs));
        // Original engine shape: home list empty but classes exist ->
        // prefetch first 4 category pages, first fills the home row.
        if (fillCategories && s != null && r.page.list.isEmpty()
                && !r.page.classes.isEmpty()) {
            // v8.21.05 switch lag root cause: home waited for FOUR
            // serial category fetches before returning. Only the
            // first non-empty category is needed to paint; the
            // rest arrive via adjacent-category prefetch/cache.
            int n = Math.min(4, r.page.classes.size());
            for (int i = 0; i < n; i++) {
                Cms.Category c = r.page.classes.get(i);
                if (c.id == null || c.id.isEmpty()) continue;
                Gateway.Outcome o = Gateway.category(
                        s, c.id, 1, Math.min(timeoutMs, 15000));
                if (i == 0) r.firstCategoryVideos = o.page.list.size();
                if (!o.page.list.isEmpty()) {
                    CategoryPage cp = new CategoryPage();
                    cp.name = c.name;
                    cp.typeId = c.id;
                    cp.page = o.page;
                    r.categoryPages.add(cp);
                    r.page.list = o.page.list;
                    break; // paint now, prefetch fills the rest
                }
            }
        }
        if (!r.hasContent() && r.error.isEmpty())
            r.error = "站点未返回内容";
        return r;
    }

    public Result homeProbe(Store.Api site, long timeoutMs) {
        return wrap(Gateway.home(siteOf(site), timeoutMs));
    }

    public Result category(Store.Api site, String tid, int page,
                           long timeoutMs) {
        return wrap(Gateway.category(siteOf(site), tid, page, timeoutMs));
    }

    public Result categoryFiltered(Store.Api site, String tid,
            int page, java.util.Map<String, String> extend,
            long timeoutMs) {
        return wrap(Gateway.category(siteOf(site), tid, page,
                extend, timeoutMs));
    }

    /** Source filter defs for a category: each {key,name,
     *  optName1,optValue1,...}; empty = source unsupported. */
    public java.util.List<String[]> filtersFor(Store.Api site,
                                               String tid) {
        java.util.List<String[]> out = new ArrayList<>();
        for (com.fongmi.android.tv.bean.Filter f
                : Gateway.filtersFor(siteOf(site), tid)) {
            java.util.List<String> row = new ArrayList<>();
            row.add(f.getKey() == null ? "" : f.getKey());
            row.add(f.getName() == null ? "" : f.getName());
            if (f.getValue() != null)
                for (com.fongmi.android.tv.bean.Value v
                        : f.getValue()) {
                    row.add(v.getN() == null ? "" : v.getN());
                    row.add(v.getV() == null ? "" : v.getV());
                }
            out.add(row.toArray(new String[0]));
        }
        return out;
    }

    public Result detail(Store.Api site, String vodId, long timeoutMs) {
        return wrap(Gateway.detail(siteOf(site), vodId, timeoutMs));
    }

    public Result search(Store.Api site, String keyword, long timeoutMs) {
        return wrap(Gateway.search(siteOf(site), keyword, timeoutMs));
    }

    public String action(Store.Api site, String action, long timeoutMs) {
        Gateway.Outcome o = Gateway.action(siteOf(site), action, timeoutMs);
        if (!o.error.isEmpty()) return o.error;
        return o.msg == null ? "" : o.msg;
    }

    public String readLastPlayerLog() { return lastPlayerRaw; }

    public static String capDiag(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** Placeholder/info sites: skipped by auto-probe only. */
    public static boolean isPlaceholderSite(String name) {
        if (name == null) return false;
        String n = name.replaceAll("[^\\u4e00-\\u9fa5A-Za-z0-9]", "");
        return n.contains("免费分享") || n.contains("更新日期")
                || n.equals("免费") || n.contains("使用说明")
                || n.contains("公告") || n.contains("防失联");
    }

    /** Config/cloud-drive sites: real sites, open normally (v8.0 base
     *  handles their action dialogs), only skipped by auto-probe. */
    public static boolean isConfigSite(String name) {
        if (name == null) return false;
        String n = name.replaceAll("[^\\u4e00-\\u9fa5A-Za-z0-9]", "");
        return n.contains("配置中心") || n.contains("网盘中心");
    }

    public static List<Store.Api> probeOrder(List<Store.Api> candidates,
                                             int cap) {
        List<Store.Api> real = new ArrayList<>();
        for (Store.Api a : candidates) {
            String nn = a.name == null ? "" : a.name;
            if (!isPlaceholderSite(a.name) && !isConfigSite(a.name)
                    && !(nn.contains("我的") && nn.contains("网盘")))
                real.add(a);
        }
        List<Store.Api> src = real.isEmpty() ? candidates : real;
        return new ArrayList<>(src.subList(0, Math.min(cap, src.size())));
    }
}

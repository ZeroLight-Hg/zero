def sub(path, old, new, n=1):
    s=open(path,encoding='utf-8').read()
    assert old in s, (path, old[:90])
    open(path,'w',encoding='utf-8').write(s.replace(old,new,n))
H='src/com/hg/tvmovie/HgHomeActivity.java'
Gw='src/com/hg/tvmovie/Gateway.java'
SE='src/com/hg/tvmovie/SpiderEngine.java'

# Gateway: capture filters + category with extend
sub(Gw, "    private static void setTypes(Site site, Result result) {",
"""    // v8.22.17 boss: interface category filter. Home result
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
        try {
            for (java.util.Map.Entry<String,
                    java.util.List<com.fongmi.android.tv.bean.Filter>> e
                    : result.getFilters().entrySet())
                FILTERS.put(site.getKey() + "|" + e.getKey(),
                        e.getValue());
        } catch (Throwable ignored) {}""")
sub(Gw, """    public static Outcome category(Site site, String tid, int page,
                                   long timeoutMs) {""",
"""    public static Outcome category(Site site, String tid, int page,
                                   long timeoutMs) {
        return category(site, tid, page, null, timeoutMs);
    }

    /** Category with source filter extend (v8.22.17). Type3
     *  spider categoryContent(tid,pg,true,extend); type4 ext
     *  base64 JSON; CMS types have no filter protocol ->
     *  caller falls back to local strict filtering. */
    public static Outcome category(Site site, String tid, int page,
            java.util.Map<String, String> extend, long timeoutMs) {""")
sub(Gw, """                String content = spider.categoryContent(
                        tid, String.valueOf(page), true, new HashMap<>());""",
"""                String content = spider.categoryContent(
                        tid, String.valueOf(page), true,
                        extend == null ? new HashMap<>()
                                : new HashMap<>(extend));""")
sub(Gw, """            if (site.getType() == 4)
                params.put("ext", com.github.catvod.utils.Util.base64(
                        "{}", com.github.catvod.utils.Util.URL_SAFE));""",
"""            if (site.getType() == 4) {
                String extJson = "{}";
                if (extend != null && !extend.isEmpty()) {
                    StringBuilder eb = new StringBuilder("{");
                    boolean first = true;
                    for (java.util.Map.Entry<String, String> e
                            : extend.entrySet()) {
                        if (!first) eb.append(',');
                        first = false;
                        eb.append('"').append(e.getKey())
                          .append("\\":\\"")
                          .append(e.getValue().replace("\\"", ""))
                          .append('"');
                    }
                    extJson = eb.append('}').toString();
                }
                params.put("ext", com.github.catvod.utils.Util.base64(
                        extJson, com.github.catvod.utils.Util.URL_SAFE));
            }""")

# SpiderEngine passthrough
sub(SE, """    public Result category(Store.Api site, String tid, int page,
                           long timeoutMs) {
        return wrap(Gateway.category(siteOf(site), tid, page, timeoutMs));
    }""",
"""    public Result category(Store.Api site, String tid, int page,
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
    }""")

# Row state
sub(H, """        List<Cms.Vod> allVods = null;
        String filterKey = "";""",
"""        List<Cms.Vod> allVods = null;
        String filterKey = "";
        // v8.22.17 interface filter: source extend + criteria
        // the source could not handle (local strict post-filter)
        java.util.Map<String, String> filterExtend = null;
        int[] filterLocalSel = null;""")

# applyStoredFilter skip source-filtered row
sub(H, """        String key = sel == null ? ""
                : java.util.Arrays.toString(sel);
        if (key.equals(r.filterKey)) return;""",
"""        String key = sel == null ? ""
                : java.util.Arrays.toString(sel);
        if (r.filterExtend != null && key.equals(r.filterKey))
            return; // already source-filtered page
        if (key.equals(r.filterKey)) return;""")

# maybeLoadMore with extend + remaining local sel
sub(H, """            Cms.Page p = SpiderEngine.get(this).category(
                    api, r.typeId, nextPage,
                    SpiderEngine.CALL_TIMEOUT_MS).page;""",
"""            Cms.Page p = (r.filterExtend != null
                    ? SpiderEngine.get(this).categoryFiltered(
                            api, r.typeId, nextPage, r.filterExtend,
                            SpiderEngine.CALL_TIMEOUT_MS)
                    : SpiderEngine.get(this).category(
                            api, r.typeId, nextPage,
                            SpiderEngine.CALL_TIMEOUT_MS)).page;""")
sub(H, """                    int[] sel = filterApplied.get(
                            railTypeIds.get(railIdx));
                    if (sel != null)""",
"""                    int[] sel = r.filterLocalSel != null
                            ? r.filterLocalSel
                            : filterApplied.get(
                                    railTypeIds.get(railIdx));
                    if (sel != null)""")

# reset / all-全部 reload when source-filtered
sub(H, """            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                renderRows();
                enterPosters(true);
                toast("筛选已重置");
            }, true);""",
"""            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                if (!rows.isEmpty()
                        && rows.get(0).filterExtend != null) {
                    rows.get(0).filterExtend = null;
                    rows.get(0).filterLocalSel = null;
                    rows.get(0).filterKey = "";
                    loadRowsForRail();
                } else renderRows();
                enterPosters(true);
                toast("筛选已重置");
            }, true);""")
sub(H, """            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                renderRows();
                enterPosters(true);
            }, true);
            return;""",
"""            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                if (!rows.isEmpty()
                        && rows.get(0).filterExtend != null) {
                    rows.get(0).filterExtend = null;
                    rows.get(0).filterLocalSel = null;
                    rows.get(0).filterKey = "";
                    loadRowsForRail();
                } else renderRows();
                enterPosters(true);
            }, true);
            return;""")

# confirm: try source first inside filterEnrichThenApply
sub(H, """    private void filterEnrichThenApply(String type, int[] applied) {
        Row r = rows.get(0);""",
"""    private void filterEnrichThenApply(String type, int[] applied) {
        // v8.22.17 boss: interface category filter first --
        // source returns a full filtered page (pageable via
        // extend on load-more); unsupported criteria stay as
        // local strict post-filter; no source support at all
        // or empty source page -> local strict path below.
        Store.Api api = currentApi();
        Row row0 = rows.get(0);
        if (api != null && row0.typeId != null
                && !row0.typeId.isEmpty()
                && !row0.typeId.startsWith("@")) {
            java.util.Map<String, String> extend =
                    new java.util.HashMap<>();
            int[] localSel = applied.clone();
            buildSourceExtend(api, row0.typeId, applied,
                    extend, localSel);
            if (!extend.isEmpty()) {
                final java.util.Map<String, String> extF = extend;
                final int[] localF = localSel;
                bg.execute(() -> {
                    Cms.Page p = SpiderEngine.get(this)
                            .categoryFiltered(api, row0.typeId, 1,
                                    extF,
                                    SpiderEngine.CALL_TIMEOUT_MS)
                            .page;
                    main.post(() -> {
                        if (p == null || p.list.isEmpty()) {
                            filterLocalApply(type, applied);
                            return;
                        }
                        Row r = rows.get(0);
                        r.allVods = new ArrayList<>(p.list);
                        r.vods.clear();
                        for (Cms.Vod v : p.list)
                            if (filterMatch(v, localF))
                                r.vods.add(v);
                        if (r.vods.isEmpty()) {
                            filterLocalApply(type, applied);
                            return;
                        }
                        r.page = 1;
                        r.pageCount = Math.max(1, p.pageCount);
                        r.hasMore = r.pageCount > 1
                                || p.list.size() >= 10;
                        r.filterExtend = extF;
                        r.filterLocalSel = localF;
                        r.filterKey =
                                java.util.Arrays.toString(applied);
                        filterApplied.put(type, applied);
                        colIdx = 0;
                        closeFilterPanel(false, () -> {
                            renderRows();
                            enterPosters(true);
                            toast("已筛选出 " + r.vods.size()
                                    + " 部");
                        }, true);
                    });
                });
                return;
            }
        }
        filterLocalApply(type, applied);
    }

    /** Map panel selections to source filter options by
     *  group name/key + option name/value. Handled groups are
     *  zeroed in localSel; the rest stay local-strict. */
    private void buildSourceExtend(Store.Api api, String tid,
            int[] applied, java.util.Map<String, String> extend,
            int[] localSel) {
        String[][] g = filterGroups();
        String[][] groupKeys = {
            {"年份", "year"}, {"类型", "class", "genre", "type"},
            {"地区", "area", "region"}, {"评分", "score"},
            {"清晰度", "clarity", "quality"}};
        for (String[] f : SpiderEngine.get(this)
                .filtersFor(api, tid)) {
            if (f.length < 4) continue;
            String key = f[0], name = f[1];
            for (int gi = 0; gi < 5; gi++) {
                if (applied[gi] <= 0 || localSel[gi] <= 0)
                    continue;
                boolean groupHit = name.contains(g[gi][0]);
                for (String k : groupKeys[gi])
                    if (key.equalsIgnoreCase(k)
                            || name.contains(k)) groupHit = true;
                if (!groupHit) continue;
                String want = g[gi][applied[gi]];
                for (int oi = 2; oi + 1 < f.length; oi += 2) {
                    if (f[oi].equals(want)
                            || f[oi + 1].equals(want)) {
                        extend.put(key, f[oi + 1]);
                        localSel[gi] = 0;
                        break;
                    }
                }
            }
        }
    }

    private void filterLocalApply(String type, int[] applied) {
        Row r = rows.get(0);""")
print("patched b")

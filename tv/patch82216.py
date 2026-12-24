import io
def load(p): return io.open(p, encoding="utf-8").read()
def save(p,s): io.open(p,"w",encoding="utf-8").write(s)

p="src/com/hg/tvmovie/HgHomeActivity.java"; s=load(p)
def rep(old,new,n=1):
    global s
    assert s.count(old)==n,(s.count(old),old[:90])
    s=s.replace(old,new)

# fields for scrolls + panel view
rep("""    private final List<List<TextView>> filterChips =
            new ArrayList<>();""",
"""    private final List<List<TextView>> filterChips =
            new ArrayList<>();
    private final List<android.widget.HorizontalScrollView>
            filterScrolls = new ArrayList<>();
    private View filterPanelView;
    private boolean filterClosing = false;""")

# 1 years to 2021 + 5y ranges
rep("""        String[] years = {"年份", "全部", "2026", "2025", "2024",
                "2023", "更早"};""",
"""        String[] years = {"年份", "全部", "2026", "2025", "2024",
                "2023", "2022", "2021", "2020-2016", "2015-2011",
                "2010-2006", "2005-2001", "2000及更早"};""")

# 5 filterMatch enrich + ranges + unknown-pass
old_start = s.index("    private boolean filterMatch(Cms.Vod v, int[] sel) {")
old_end = s.index("    private void applyStoredFilter() {")
new_match = '''    private boolean filterMatch(Cms.Vod v, int[] sel) {
        String[][] g = filterGroups();
        // v8.22.16 root cause of "only 全部 works": list items
        // from spiders carry name/pic/remarks only -- typeName is
        // the category （电视剧）, score is never copied (FongMi Vod
        // has no score), year/area often empty. Enrich from the
        // TMDB/Douban meta caches the home row already prefetched;
        // a field that is still unknown does not exclude the item
        // (known mismatch does), so filters stay usable.
        TmdbArt.Meta meta = tmdbMetaFor(v.name, v.year);
        if (meta == null) meta = tmdbMetaFor(v.name, "");
        // year: vod_year, else meta year, else year in name
        if (sel[0] > 0) {
            int y = parseYear(v.year);
            if (y == 0 && meta != null) y = parseYear(meta.year);
            if (y == 0) y = yearInText(v.name);
            if (y != 0) {
                boolean ok;
                if (sel[0] <= 6) ok = y == 2027 - sel[0];
                else if (sel[0] == 7) ok = y >= 2016 && y <= 2020;
                else if (sel[0] == 8) ok = y >= 2011 && y <= 2015;
                else if (sel[0] == 9) ok = y >= 2006 && y <= 2010;
                else if (sel[0] == 10) ok = y >= 2001 && y <= 2005;
                else ok = y <= 2000;
                if (!ok) return false;
            }
        }
        // type: meta genres first, then typeName/name keywords
        if (sel[1] > 0) {
            String genres = meta == null ? "" : meta.genres;
            String hay = genres + " "
                    + (v.typeName == null ? "" : v.typeName)
                    + " " + (v.name == null ? "" : v.name)
                    + " " + (v.content == null ? "" : v.content);
            String want = g[1][sel[1]];
            boolean known = !genres.isEmpty()
                    || isGenreText(v.typeName);
            if (known && !genreHit(hay, want)) return false;
            if (!known && genreHit(hay, want)) { /* hit */ }
            else if (!known && isGenreText(hay)) return false;
        }
        // area
        if (sel[2] > 0) {
            String a = (v.area == null ? "" : v.area) + " "
                    + (v.lang == null ? "" : v.lang) + " "
                    + (v.typeName == null ? "" : v.typeName);
            String want = g[2][sel[2]];
            Boolean ok = areaHit(a, want);
            if (ok != null && !ok) return false;
        }
        // rating: vod_score / TMDB / Douban, best known
        if (sel[3] > 0) {
            double sc = parseScore(v.score);
            if (meta != null)
                sc = Math.max(sc, parseScore(meta.rating));
            String db = doubanRatingFor(v, v);
            if (db != null) sc = Math.max(sc, parseScore(db));
            if (sc > 0 && sc < 10 - sel[3]) return false;
        }
        // clarity: remarks/name tags; higher tier satisfies lower
        if (sel[4] > 0) {
            String hay = ((v.remarks == null ? "" : v.remarks)
                    + " " + (v.name == null ? "" : v.name))
                    .toUpperCase(Locale.US);
            String want = g[4][sel[4]];
            boolean has4k = hay.contains("4K")
                    || hay.contains("2160");
            boolean has1080 = has4k || hay.contains("1080");
            boolean has720 = hay.contains("720");
            boolean hasHd = has1080 || has720
                    || hay.contains("HD") || hay.contains("高清")
                    || hay.contains("更新至") || hay.contains("TC");
            boolean known = has4k || has1080 || has720 || hasHd;
            boolean ok;
            switch (want) {
                case "4K": ok = has4k; break;
                case "1080P": ok = has1080; break;
                case "720P": ok = has720 || has1080; break;
                default: ok = hasHd;
            }
            if (known && !ok) return false;
        }
        return true;
    }

    private static int parseYear(String ys) {
        try {
            if (ys == null) return 0;
            ys = ys.trim();
            if (ys.length() >= 4)
                return Integer.parseInt(ys.substring(0, 4));
        } catch (Throwable ignored) {}
        return 0;
    }

    private static int yearInText(String t) {
        if (t == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(19|20)\\\\d{2}").matcher(t);
        return m.find() ? Integer.parseInt(m.group()) : 0;
    }

    private static double parseScore(String s) {
        try { return Double.parseDouble(s.trim()); }
        catch (Throwable ignored) { return 0; }
    }

    private static boolean isGenreText(String t) {
        if (t == null) return false;
        String[] gs = {"剧情","喜剧","动作","科幻","悬疑","爱情",
                "犯罪","战争","冒险","动画","惊悚","恐怖","奇幻",
                "真人秀","脱口秀","选秀","访谈","竞技","美食",
                "旅行","热血","治愈","搞笑","恋爱","机甲","自然",
                "历史","人文","科技","探险","纪录"};
        for (String x : gs) if (t.contains(x)) return true;
        return false;
    }

    private static boolean genreHit(String hay, String want) {
        if (hay.contains(want)) return true;
        switch (want) {
            case "悬疑": return hay.contains("惊悚")
                    || hay.contains("推理") || hay.contains("犯罪");
            case "爱情": return hay.contains("浪漫");
            case "科幻": return hay.contains("奇幻");
            case "搞笑": return hay.contains("喜剧");
            case "恋爱": return hay.contains("爱情")
                    || hay.contains("浪漫");
            case "热血": return hay.contains("动作")
                    || hay.contains("冒险");
            case "治愈": return hay.contains("日常");
            case "自然": return hay.contains("纪录")
                    || hay.contains("动物");
            case "历史": return hay.contains("纪录")
                    || hay.contains("古装");
            default: return false;
        }
    }

    /** null = area unknown in list data (do not exclude). */
    private static Boolean areaHit(String a, String want) {
        String[] known = {"内地","大陆","中国","香港","台湾","港台",
                "美国","英国","法国","德国","欧美","加拿大","西班牙",
                "日本","韩国","日韩","泰国","印度","俄罗斯"};
        boolean any = false;
        for (String k : known) if (a.contains(k)) any = true;
        if (!any) return null;
        switch (want) {
            case "内地": case "国漫":
                return a.contains("内地") || a.contains("大陆")
                        || a.contains("中国");
            case "港台":
                return a.contains("香港") || a.contains("台湾")
                        || a.contains("港台");
            case "欧美": case "美漫":
                return a.contains("美国") || a.contains("英国")
                        || a.contains("法国") || a.contains("德国")
                        || a.contains("欧美") || a.contains("加拿大")
                        || a.contains("西班牙") || a.contains("俄罗斯");
            case "日韩":
                return a.contains("日本") || a.contains("韩国")
                        || a.contains("日韩");
            case "日漫": return a.contains("日本");
            case "韩漫": return a.contains("韩国");
            case "泰国": return a.contains("泰国");
            default: return a.contains(want);
        }
    }

'''
s = s[:old_start] + new_match + s[old_end:]

# 2 horizontal scroll per group
rep("""        filterChips.clear();""",
"""        filterChips.clear();
        filterScrolls.clear();""")
rep("""            panel.addView(chipRow);
            filterChips.add(row);""",
"""            android.widget.HorizontalScrollView hsv =
                    new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setClipToPadding(false);
            chipRow.setPadding(dp(2), dp(2), dp(10), dp(2));
            hsv.addView(chipRow);
            panel.addView(hsv);
            filterScrolls.add(hsv);
            filterChips.add(row);""")

# panel view ref + closing reset
rep("""        filterOverlay.addView(panel, plp);""",
"""        filterPanelView = panel;
        filterClosing = false;
        filterOverlay.addView(panel, plp);""")

# 3 selected check + scroll follow in paint
rep("""                TextView chip = row.get(oi);
                chip.setBackground(foc""",
"""                TextView chip = row.get(oi);
                String label = filterGroups()[gi][oi + 1];
                chip.setText(sel && oi > 0 ? "✓ " + label : label);
                chip.setBackground(foc""")
rep("""        if (filterResetBtn != null) {""",
"""        // keep focused chip fully visible (row scrolls)
        if (filterGroup < filterScrolls.size()
                && filterGroup < filterChips.size()) {
            final android.widget.HorizontalScrollView hsv =
                    filterScrolls.get(filterGroup);
            final TextView chip = filterChips.get(filterGroup)
                    .get(Math.min(filterPending[filterGroup],
                            filterChips.get(filterGroup).size() - 1));
            hsv.post(() -> {
                int left = chip.getLeft() - dp(6);
                int right = chip.getRight() + dp(6);
                int x = hsv.getScrollX(), w = hsv.getWidth();
                if (left < x) hsv.smoothScrollTo(left, 0);
                else if (right > x + w)
                    hsv.smoothScrollTo(right - w, 0);
            });
        }
        if (filterResetBtn != null) {""")

# slide-out close (boss addendum) + callback variant
rep("""    private void closeFilterPanel(boolean refocus) {
        if (filterOverlay != null) {
            root.removeView(filterOverlay);
            filterOverlay = null;
        }
        filterOpen = false;
        if (refocus) { focusZone = 7; paintHome(); }
    }""",
"""    private void closeFilterPanel(boolean refocus) {
        closeFilterPanel(refocus, null, true);
    }

    /** Slide-out symmetric with slide-in (boss). */
    private void closeFilterPanel(boolean refocus,
                                  Runnable after, boolean animate) {
        if (filterOverlay == null) {
            filterOpen = false;
            if (after != null) after.run();
            return;
        }
        if (filterClosing) return;
        final FrameLayout ov = filterOverlay;
        final View panel = filterPanelView;
        filterOpen = false;
        if (!animate || panel == null) {
            root.removeView(ov);
            if (filterOverlay == ov) filterOverlay = null;
            filterPanelView = null;
            if (refocus) { focusZone = 7; paintHome(); }
            if (after != null) after.run();
            return;
        }
        filterClosing = true;
        panel.animate().translationX(dp(480)).setDuration(240)
                .withEndAction(() -> {
                    root.removeView(ov);
                    if (filterOverlay == ov) filterOverlay = null;
                    filterPanelView = null;
                    filterClosing = false;
                    if (refocus) { focusZone = 7; paintHome(); }
                    if (after != null) after.run();
                }).start();
    }""")
# open: immediate close of stale panel
rep("        closeFilterPanel(false);\n        filterOverlay = new FrameLayout(this);",
    "        closeFilterPanel(false, null, false);\n        filterOverlay = new FrameLayout(this);")
# filterOk apply after slide-out: wrap bodies
rep("""        String type = railTypeIds.get(railIdx);
        if (filterBtn == 0) {
            filterApplied.remove(type);
            closeFilterPanel(false);
            colIdx = 0;
            renderRows();
            enterPosters(true);
            toast("筛选已重置");
            return;
        }""",
"""        String type = railTypeIds.get(railIdx);
        if (filterBtn == 0) {
            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                renderRows();
                enterPosters(true);
                toast("筛选已重置");
            }, true);
            return;
        }""")
rep("""        if (!any) {
            filterApplied.remove(type);
            closeFilterPanel(false);
            colIdx = 0;
            renderRows();
            enterPosters(true);
            return;
        }""",
"""        if (!any) {
            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                renderRows();
                enterPosters(true);
            }, true);
            return;
        }""")
rep("""        filterApplied.put(type, filterPending.clone());
        closeFilterPanel(false);
        colIdx = 0;
        renderRows();
        enterPosters(true);
        toast("已筛选出 " + hit + " 部");""",
"""        final int[] applied = filterPending.clone();
        final int hitF = hit;
        closeFilterPanel(false, () -> {
            filterApplied.put(type, applied);
            colIdx = 0;
            renderRows();
            enterPosters(true);
            toast("已筛选出 " + hitF + " 部");
        }, true);""")
save(p,s)

# ---- Glass upgrade (all glass boxes) ----
p="src/com/hg/tvmovie/Glass.java"; s=load(p)
def rep2(old,new,n=1):
    global s
    assert s.count(old)==n,(s.count(old),old[:90])
    s=s.replace(old,new)

# panel: sheen + edge layers, brighter stroke
rep2("""        GradientDrawable highlight = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{scale(0x33FFFFFF), 0x00FFFFFF});
        highlight.setCornerRadius(r);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{shadow, body, highlight});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
        layers.setLayerInset(2, dp(c, 1), dp(c, 1), dp(c, 1), dp(c, 40));""",
"""        GradientDrawable highlight = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{scale(0x4DFFFFFF), scale(0x14FFFFFF),
                        0x00FFFFFF});
        highlight.setCornerRadius(r);
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setCornerRadius(r);
        edge.setStroke(Math.max(1, dp(c, 1f)), 0x80FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        shadow, body, highlight, edge});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
        layers.setLayerInset(2, dp(c, 1), dp(c, 1), dp(c, 1), dp(c, 6));
        layers.setLayerInset(3, 0, 0, 0, dp(c, 6));""")
rep2("        body.setStroke(Math.max(1, dp(c, 1)), 0x59FFFFFF);\n        GradientDrawable highlight",
     "        body.setStroke(Math.max(1, dp(c, 1.2f)), 0x99FFFFFF);\n        GradientDrawable highlight")

# opaqueCard sheen+edge
rep2("""        body.setStroke(Math.max(1, dp(c, 1)), 0x59FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{shadow, body});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
        return layers;""",
"""        body.setStroke(Math.max(1, dp(c, 1.2f)), 0x99FFFFFF);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x12FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(r);
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setCornerRadius(r);
        edge.setStroke(Math.max(1, dp(c, 1f)), 0x80FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        shadow, body, sheen, edge});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
        layers.setLayerInset(2, dp(c, 1), dp(c, 1), dp(c, 1), dp(c, 6));
        layers.setLayerInset(3, 0, 0, 0, dp(c, 6));
        return layers;""")

# pill/rowIdle -> layered glass (body+sheen+edge), cached templates
rep2("""    /** Small glass pill/chip. */
    public static GradientDrawable pill(Context c, float radiusDp) {
        return cached("pill", c, radiusDp, () -> {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{scale(withAlpha(shade(backdropColors()[0], 1.25f), 0xA6)),
                            scale(withAlpha(shade(baseColor(), 1.35f), 0x8C))});
            g.setCornerRadius(dp(c, radiusDp));
            g.setStroke(Math.max(1, dp(c, 1)), 0x4DFFFFFF);
            return g;
        });
    }""",
"""    /** Layered frosted glass: tint gradient + top sheen +
     *  bright edge (v8.22.16 boss: all glass boxes upgraded
     *  to filter-panel quality; static layers, no blur cost). */
    public static LayerDrawable frost(Context c, float radiusDp,
                                      int[] bodyColors) {
        int r = dp(c, radiusDp);
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, bodyColors);
        body.setCornerRadius(r);
        body.setStroke(Math.max(1, dp(c, 1.2f)), 0x99FFFFFF);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{scale(0x40FFFFFF), scale(0x12FFFFFF),
                        0x00FFFFFF});
        sheen.setCornerRadius(r);
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setCornerRadius(r);
        edge.setStroke(Math.max(1, dp(c, 1f)), 0x66FFFFFF);
        return new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        body, sheen, edge});
    }

    /** Small glass pill/chip. */
    public static LayerDrawable pill(Context c, float radiusDp) {
        return frost(c, radiusDp, new int[]{
                scale(withAlpha(shade(backdropColors()[0], 1.25f), 0xB8)),
                scale(withAlpha(baseColor(), 0xC8)),
                scale(withAlpha(backdropColors()[2], 0xD8))});
    }""")
rep2("""    public static GradientDrawable rowIdle(Context c, float radiusDp) {
        return cached("rowI", c, radiusDp, () -> {
            GradientDrawable g = new GradientDrawable();
            g.setColor(scale(withAlpha(shade(baseColor(), 1.5f), 0x8C)));
            g.setCornerRadius(dp(c, radiusDp));
            g.setStroke(Math.max(1, dp(c, 1f)), 0x59FFFFFF);
            return g;
        });
    }""",
"""    public static LayerDrawable rowIdle(Context c, float radiusDp) {
        return frost(c, radiusDp, new int[]{
                scale(withAlpha(shade(backdropColors()[0], 1.1f), 0xA6)),
                scale(withAlpha(shade(baseColor(), 1.25f), 0x99)),
                scale(withAlpha(backdropColors()[2], 0xB3))});
    }""")
# chipSelected: solid theme accent + thick white stroke (boss: obvious)
rep2("""        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{withAlpha(shade(baseColor(), 2.2f), 0xCC), withAlpha(shade(baseColor(), 1.6f), 0xCC)});
        body.setCornerRadius(r);
        body.setStroke(Math.max(1, dp(c, 1f)), 0x80FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, body});""",
"""        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent1(), accent2()});
        body.setCornerRadius(r);
        body.setStroke(Math.max(2, dp(c, 2f)), 0xFFFFFFFF);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(r);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        glow, body, sheen});
        layers.setLayerInset(2, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));""")
save(p,s)
print("patched")

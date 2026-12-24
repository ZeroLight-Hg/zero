package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

/**
 * Frosted-glass simulated with layered translucent gradients (video shows through),
 * 1px light border, inner top highlight and soft shadow layer. Cheap and safe on TV
 * (no RenderScript / PixelCopy blur of SurfaceView, which is unreliable on targetSdk 28 TVs).
 */
public class Glass {
    /** UI opacity percent (40..100, default 70 = more transparent than v1.5).
        Scales glass background alpha; text stays full-strength with shadow. */
    public static volatile int opacityPct = 70;

    /** v8.22.04 boss: any truncated text flows when
     *  selected/focused (marquee), ellipsis otherwise. */
    public static void marquee(android.widget.TextView t,
                               boolean on) {
        if (t == null) return;
        t.setSingleLine(true);
        t.setEllipsize(on
                ? android.text.TextUtils.TruncateAt.MARQUEE
                : android.text.TextUtils.TruncateAt.END);
        t.setMarqueeRepeatLimit(-1);
        t.setSelected(on);
    }

    public static void setOpacityPct(int pct) {
        opacityPct = Math.max(40, Math.min(100, pct));
    }

    // ---------- background themes: the 7 Zero TV logo
    // colorways (v8.22.01 boss). Backgrounds are deep
    // shades of each logo color so white text and the
    // focus frame stay readable; accents are the logo
    // arc/dot colors. Order matches the logo picker:
    // 酒红 黑紫 紫 黄 青绿 蓝 橙红 (default 橙红). ----------
    public static final String[] THEME_NAMES =
            {"酒红", "黑紫", "紫", "黄", "青绿", "蓝", "橙红"};
    /** Per theme: {bgTop, bgMid, bgBottom, accent1, accent2} (opaque). */
    private static final int[][] THEMES = {
            {0xFF4A0E22, 0xFF2E0815, 0xFF1D050E, 0xFFFFD23F, 0xFFFF8A79},
            {0xFF1E0F26, 0xFF14091A, 0xFF0B0510, 0xFFFED849, 0xFFFF5A6E},
            {0xFF4B2A9E, 0xFF341C72, 0xFF22104E, 0xFFC9A7FF, 0xFFFFD33F},
            {0xFF4A3808, 0xFF2E2205, 0xFF1D1503, 0xFFFECF39, 0xFFFF4D4D},
            {0xFF06473D, 0xFF04302A, 0xFF021F1B, 0xFF14E0BF, 0xFF7CF5DF},
            {0xFF123A8F, 0xFF0B2560, 0xFF071840, 0xFF5B93FF, 0xFFFFD84D},
            {0xFF571F12, 0xFF38130B, 0xFF240C06, 0xFFFF7A45, 0xFFFFD23F},
    };
    public static volatile int themeIdx = 6;

    public static void setTheme(int idx) {
        themeIdx = Math.max(0, Math.min(THEMES.length - 1, idx));
        CACHE.clear();
    }

    public static int themeCount() { return THEMES.length; }

    public static String themeName(int idx) {
        return THEME_NAMES[Math.max(0, Math.min(THEMES.length - 1, idx))];
    }

    /** Backdrop gradient colors for the current theme. */
    public static int[] backdropColors() {
        int[] t = THEMES[themeIdx];
        return new int[]{t[0], t[1], t[2]};
    }

    /** Base (fade-into) color of the current theme. */
    public static int baseColor() { return THEMES[themeIdx][1]; }

    public static int accent1() { return THEMES[themeIdx][3]; }

    /** v8.22.02 preview swatches: colors of any theme. */
    public static int[] themeColors(int idx) {
        return THEMES[Math.max(0, Math.min(THEMES.length - 1, idx))].clone();
    }

    /** v8.22.02 boss: EVERY focused option gets the same
     *  colorful theme gradient as 弹幕设置 (accent1->accent2),
     *  not a flat blue. StateList so base views recolor on
     *  focus without listeners. */
    public static android.graphics.drawable.StateListDrawable
            focusState(Context c, float radiusDp) {
        android.graphics.drawable.StateListDrawable s =
                new android.graphics.drawable.StateListDrawable();
        GradientDrawable foc = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent1(), accent2()});
        foc.setCornerRadius(dp(c, radiusDp));
        foc.setStroke(Math.max(2, dp(c, 2f)), 0xFFFFFFFF);
        s.addState(new int[]{android.R.attr.state_focused}, foc);
        GradientDrawable sel = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{withAlpha(accent1(), 0xB3),
                        withAlpha(accent2(), 0xB3)});
        sel.setCornerRadius(dp(c, radiusDp));
        sel.setStroke(Math.max(1, dp(c, 1f)), 0xCCFFFFFF);
        s.addState(new int[]{android.R.attr.state_selected}, sel);
        s.addState(new int[]{android.R.attr.state_activated}, sel);
        s.addState(new int[]{}, rowIdle(c, radiusDp));
        return s;
    }

    /** v8.22.01 boss: the "TV" in Zero TV follows the
     *  selected icon colorway (brightened where the logo
     *  base is too dark to read on dark backgrounds):
     *  酒红 黑紫 紫 黄 青绿 蓝 橙红. */
    private static final int[] ICON_TV_COLORS = {
            0xFFFF8A79, 0xFFFF5A6E, 0xFFA678FF, 0xFFFECF39,
            0xFF14E0BF, 0xFF5B93FF, 0xFFFF7A45};

    public static int iconTvColor(int idx) {
        return ICON_TV_COLORS[Math.max(0,
                Math.min(ICON_TV_COLORS.length - 1, idx))];
    }

    /** Color every "TV" of "Zero TV" in text with the
     *  selected icon color; other text unchanged. */
    public static CharSequence colorZeroTv(String text, int iconIdx) {
        if (text == null || !text.contains("Zero TV")) return text;
        android.text.SpannableString sp =
                new android.text.SpannableString(text);
        int c = iconTvColor(iconIdx);
        for (int i = text.indexOf("Zero TV"); i >= 0;
                i = text.indexOf("Zero TV", i + 7)) {
            sp.setSpan(new android.text.style.ForegroundColorSpan(c),
                    i + 5, i + 7,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sp;
    }

    /** v8.21.14 boss: every glass box follows the background
     *  theme. Remap hardcoded dark-blue glass fills to the
     *  current theme base (same alpha, similar lightness) and
     *  bright-blue accents to the theme accent. Neutral
     *  white/black/gray and rating teal/green stay. */
    public static int themed(int color) {
        int a = (color >>> 24) & 0xFF;
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF,
                b = color & 0xFF;
        if (a == 0) return color;
        // bright blue accent -> theme accent
        if (b > 180 && g > 100 && r < 110 && b - r > 90)
            return withAlpha(accent1(), a);
        // v8.21.16 boss: ANY glass follows the background
        // theme -- translucent dark scrims too (opaque pure
        // black letterbox stays black).
        float lum0 = 0.299f * r + 0.587f * g + 0.114f * b;
        if (a < 0xFF && lum0 < 110 && b >= r - 8) {
            int base0 = baseColor();
            float bl0 = 0.299f * ((base0 >> 16) & 0xFF)
                    + 0.587f * ((base0 >> 8) & 0xFF)
                    + 0.114f * (base0 & 0xFF);
            float f0 = bl0 <= 1 ? 1f
                    : Math.max(0.45f, Math.min(2.6f, lum0 / bl0));
            return withAlpha(shade(base0, f0), a);
        }
        // dark blue glass fill -> theme base at same lightness
        if (b > r + 6 && b >= g - 6 && b < 200) {
            float lum = (0.299f * r + 0.587f * g + 0.114f * b);
            int base = baseColor();
            float bl = 0.299f * ((base >> 16) & 0xFF)
                    + 0.587f * ((base >> 8) & 0xFF)
                    + 0.114f * (base & 0xFF);
            float f = bl <= 1 ? 1f
                    : Math.max(0.45f, Math.min(2.6f, lum / bl));
            return withAlpha(shade(base, f), a);
        }
        return color;
    }
    public static int accent2() { return THEMES[themeIdx][4]; }

    /** v8.22.17: text on rowFocused (accent gradient) must
     *  contrast -- white on yellow accent was invisible
     *  (filter 确定 button). Dark text on light accents. */
    public static int focusTextColor() {
        // v8.22.18 boss: selected/focus text stays WHITE on
        // every theme (dark text looked wrong); rowFocused
        // darkens light accents so white stays clear.
        return 0xFFFFFFFF;
    }

    /** Darken/lighten an opaque color by factor (1 = unchanged). */
    public static int shade(int color, float f) {
        int r = Math.min(255, Math.round(((color >> 16) & 0xFF) * f));
        int g = Math.min(255, Math.round(((color >> 8) & 0xFF) * f));
        int b = Math.min(255, Math.round((color & 0xFF) * f));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    /** Scale a color's alpha by the UI opacity setting. */
    public static int scale(int color) {
        int a = (color >>> 24) & 0xFF;
        int na = Math.round(a * opacityPct / 100f);
        return (na << 24) | (color & 0x00FFFFFF);
    }

    /** Focus rows keep a floor so the selection never washes out. */
    static int scaleFocus(int color) {
        int a = (color >>> 24) & 0xFF;
        int na = Math.max(0x8C, Math.round(a * opacityPct / 100f));
        return (na << 24) | (color & 0x00FFFFFF);
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /**
     * Layer depth by shade (v1.9, user suggestion): stacked cards must read
     * as layers. Layer 0 = base （频道列表/横幅， lightest, most transparent),
     * layer 1 = above it （设置）, layer 2 = topmost （关于/节目单， darkest and
     * most opaque). Upper layers also get a dim scrim behind them in the UI.
     * Returns {top, mid, bottom} gradient colors (pre-opacity-scaling).
     */
    public static int[] layerColors(int layer) {
        int[] t = THEMES[themeIdx];
        switch (Math.max(0, Math.min(2, layer))) {
            case 2:  return new int[]{withAlpha(shade(t[0], 0.72f), 0xE6),
                    withAlpha(shade(t[1], 0.9f), 0xE0),
                    withAlpha(shade(t[2], 0.9f), 0xE6)};
            case 1:  return new int[]{withAlpha(shade(t[0], 0.92f), 0xCC),
                    withAlpha(t[1], 0xC4), withAlpha(shade(t[2], 1.05f), 0xC4)};
            default: return new int[]{withAlpha(shade(t[0], 1.12f), 0xB3),
                    withAlpha(shade(t[1], 1.25f), 0x99),
                    withAlpha(shade(t[2], 1.3f), 0xA6)};
        }
    }

    /** Effective alpha of a layer color after UI-opacity scaling (testable). */
    public static int layerAlpha(int layer, int opacityPct) {
        int a = (layerColors(layer)[0] >>> 24) & 0xFF;
        int scaled = Math.round(a * Math.max(40, Math.min(100, opacityPct)) / 100f);
        // upper layers keep a floor so they never wash into the layer below
        int floor = layer >= 2 ? 0xB8 : layer == 1 ? 0x96 : 0;
        return Math.max(floor, scaled);
    }

    private static int scaleLayer(int color, int layer) {
        int a = (color >>> 24) & 0xFF;
        int na = Math.round(a * opacityPct / 100f);
        int floor = layer >= 2 ? 0xB8 : layer == 1 ? 0x96 : 0;
        na = Math.max(floor, na);
        return (na << 24) | (color & 0x00FFFFFF);
    }

    /** Main glass panel: shadow + translucent gradient + border + highlight. */
    public static LayerDrawable panel(Context c, float radiusDp) {
        return panelLayer(c, radiusDp, 0);
    }

    /** Glass panel at a stacking layer (0 base / 1 middle / 2 topmost). */
    public static LayerDrawable panelLayer(Context c, float radiusDp, int layer) {
        int r = dp(c, radiusDp);
        GradientDrawable shadow = new GradientDrawable();
        shadow.setColor(scale(0x55000000));
        shadow.setCornerRadius(r);
        int[] lc = layerColors(layer);
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{scaleLayer(lc[0], layer), scaleLayer(lc[1], layer),
                        scaleLayer(lc[2], layer)});
        body.setCornerRadius(r);
        body.setStroke(Math.max(1, dp(c, 1.2f)), 0x99FFFFFF);
        GradientDrawable highlight = new GradientDrawable(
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
        layers.setLayerInset(3, 0, 0, 0, dp(c, 6));
        return layers;
    }

    /**
     * Fully opaque card for center dialogs (v1.3): diagnosis/about text must
     * never show the page behind through the card (overlapping-text bug).
     * Ignores the UI opacity setting on purpose.
     */
    public static LayerDrawable opaqueCard(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable shadow = new GradientDrawable();
        shadow.setColor(0x66000000);
        shadow.setCornerRadius(r);
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{shade(backdropColors()[0], 0.85f), baseColor(), backdropColors()[2]});
        body.setCornerRadius(r);
        body.setStroke(Math.max(1, dp(c, 1.2f)), 0x99FFFFFF);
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
        return layers;
    }

    // v1.12: row/pill drawables are shared + cached (key includes opacity).
    // Panel scrolling used to allocate a fresh GradientDrawable for every
    // row on every render/focus change -> GC churn -> 一卡一卡.
    private static final java.util.Map<String, GradientDrawable> CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Own functional interface: java.util.function needs API 24. */
    interface DrawableMaker { GradientDrawable get(); }

    private static GradientDrawable cached(String kind, Context c, float radiusDp,
                                           DrawableMaker make) {
        String key = kind + "|" + radiusDp + "|" + opacityPct + "|" + themeIdx + "|"
                + c.getResources().getDisplayMetrics().densityDpi;
        GradientDrawable g = CACHE.get(key);
        if (g == null) { g = make.get(); CACHE.put(key, g); }
        // v1.13: NEVER hand the same Drawable instance to two views — a
        // Drawable has one bounds/callback, so the clock chip background
        // was drawn with another pill's bounds (text overflowed the pill).
        // Clone from the cached template: cheap, own bounds per view.
        android.graphics.drawable.Drawable.ConstantState cs = g.getConstantState();
        GradientDrawable copy = cs == null ? make.get() : (GradientDrawable) cs.newDrawable();
        copy.mutate();
        return copy;
    }

    /** Layered frosted glass: tint gradient + top sheen +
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
    }

    public static final int FOCUS_BLUE = 0xFF2196F3;
    public static final int FOCUS_BLUE_LIGHT = 0xFF64B5F6;

    /**
     * Focused row (v2.2, user request): BLUE focus frame — blue glow halo
     * + dark blue glass body + 2dp blue border. Unfocused = dark/black.
     */
    public static LayerDrawable rowFocused(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(0x00000000);
        glow.setCornerRadius(r + dp(c, 3));
        glow.setStroke(dp(c, 3), withAlpha(accent1(), 0x59));
        // v4.0 selected vs unselected was indistinguishable:
        // selected = BRIGHT blue fill + white border, unselected
        // = dark translucent gray (rowIdle). Unmistakable at distance.
        int a1 = accent1(), a2 = accent2();
        double lum = 0.299 * ((a1 >> 16) & 0xFF)
                + 0.587 * ((a1 >> 8) & 0xFF) + 0.114 * (a1 & 0xFF);
        if (lum > 140) { a1 = shade(a1, 0.62f); a2 = shade(a2, 0.62f); }
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{a1, a2});
        body.setCornerRadius(r);
        body.setStroke(Math.max(2, dp(c, 2f)), 0xFFFFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, body});
        layers.setLayerInset(1, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return layers;
    }

    /** Unfocused row (v2.2): dark/black backing, near-black border. */
    public static LayerDrawable rowIdle(Context c, float radiusDp) {
        return frost(c, radiusDp, new int[]{
                scale(withAlpha(shade(backdropColors()[0], 1.1f), 0xA6)),
                scale(withAlpha(shade(baseColor(), 1.25f), 0x99)),
                scale(withAlpha(backdropColors()[2], 0xB3))});
    }

    /** v2.5 poster focus: thin blue border + soft glow, transparent
     *  body — no black frame around posters. */
    public static LayerDrawable posterFocus(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(0x00000000);
        glow.setCornerRadius(r + dp(c, 4));
        glow.setStroke(dp(c, 5), withAlpha(accent1(), 0x66));
        GradientDrawable body = new GradientDrawable();
        body.setColor(0x00000000);
        body.setCornerRadius(r);
        // v4.0 thick bright border so selected poster is obvious
        body.setStroke(Math.max(3, dp(c, 3.5f)), accent1());
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, body});
        layers.setLayerInset(1, dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        return layers;
    }

    /** v2.5 expanded-rail selection: solid blue pill, white text.
     *  Distinct from collapsed glow+dot. */
    public static GradientDrawable railPill(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{withAlpha(accent1(), 0xE6), withAlpha(accent2(), 0xE6)});
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1f)), withAlpha(accent1(), 0x66));
        return g;
    }

    /** Selected category chip: themed accent + thin soft border + glow. */
    public static LayerDrawable chipSelected(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(0x00000000);
        glow.setCornerRadius(r + dp(c, 3));
        glow.setStroke(dp(c, 3), withAlpha(accent1(), 0x40));
        // v4.0 current-but-unfocused: muted slate, NOT bright blue
        // (bright blue is reserved for the focused item only).
        // v8.22.16 boss: selected highlight obvious on EVERY
        // theme -- per-theme solid colors checked for contrast
        // vs white text (>=3.8) and vs theme bg (>=2.3), hue-
        // shifted where accent blends into bg （紫->品红，
        // 蓝->青蓝）; plus 2.5dp white stroke + check mark.
        int[][] selColors = {
                {0xFFC2183F, 0xFFAD1457},  // 酒红
                {0xFF7B1FA2, 0xFFC2185B},  // 黑紫
                {0xFFC2185B, 0xFFAD1457},  // 紫
                {0xFFE65100, 0xFFBF360C},  // 黄
                {0xFF00897B, 0xFF00695C},  // 青绿
                {0xFF0277BD, 0xFF01579B},  // 蓝
                {0xFFD84315, 0xFFBF360C}}; // 橙红
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                selColors[themeIdx]);
        body.setCornerRadius(r);
        body.setStroke(Math.max(2, dp(c, 2.5f)), 0xFFFFFFFF);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(r);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        glow, body, sheen});
        layers.setLayerInset(2, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        layers.setLayerInset(1, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return layers;
    }
}

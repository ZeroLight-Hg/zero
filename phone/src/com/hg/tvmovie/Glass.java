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

    public static void setOpacityPct(int pct) {
        opacityPct = Math.max(40, Math.min(100, pct));
    }

    // ---------- background gradient themes (v1.6) ----------
    public static final String[] THEME_NAMES =
            {"深蓝", "墨绿", "紫夜", "酒红", "石墨", "星空黑"};
    /** Per theme: {bgTop, bgMid, bgBottom, accent1, accent2} (opaque). */
    private static final int[][] THEMES = {
            {0xFF16283F, 0xFF0B1220, 0xFF08101E, 0xFF4FC3F7, 0xFF2E8FC7},
            {0xFF14302A, 0xFF0A1F1B, 0xFF061511, 0xFF4FD1A5, 0xFF2E9E7B},
            {0xFF2A1B45, 0xFF170F2E, 0xFF0E0820, 0xFFB388FF, 0xFF7E57C2},
            {0xFF3D1622, 0xFF260D16, 0xFF180810, 0xFFFF8A80, 0xFFE05260},
            {0xFF2B2F36, 0xFF1A1D21, 0xFF111317, 0xFFB0BEC5, 0xFF78909C},
            {0xFF101018, 0xFF08080F, 0xFF040408, 0xFF82B1FF, 0xFF536DFE},
    };
    public static volatile int themeIdx = 0;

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
    public static int accent2() { return THEMES[themeIdx][4]; }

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
        body.setStroke(Math.max(1, dp(c, 1)), 0x59FFFFFF);
        GradientDrawable highlight = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{scale(0x33FFFFFF), 0x00FFFFFF});
        highlight.setCornerRadius(r);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{shadow, body, highlight});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
        layers.setLayerInset(2, dp(c, 1), dp(c, 1), dp(c, 1), dp(c, 40));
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
        body.setStroke(Math.max(1, dp(c, 1)), 0x59FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{shadow, body});
        layers.setLayerInset(0, 0, dp(c, 6), 0, 0);
        layers.setLayerInset(1, 0, 0, 0, dp(c, 6));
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

    /** Small glass pill/chip. */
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
        glow.setStroke(dp(c, 3), 0x592196F3);
        // v4.0 selected vs unselected was indistinguishable:
        // selected = BRIGHT blue fill + white border, unselected
        // = dark translucent gray (rowIdle). Unmistakable at distance.
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF1E9BF0, 0xFF0D6FD6});
        body.setCornerRadius(r);
        body.setStroke(Math.max(2, dp(c, 2f)), 0xFFFFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, body});
        layers.setLayerInset(1, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return layers;
    }

    /** Unfocused row (v2.2): dark/black backing, near-black border. */
    public static GradientDrawable rowIdle(Context c, float radiusDp) {
        return cached("rowI", c, radiusDp, () -> {
            GradientDrawable g = new GradientDrawable();
            g.setColor(scale(0x8C232A36)); // v4.0 dark translucent gray
            g.setCornerRadius(dp(c, radiusDp));
            g.setStroke(Math.max(1, dp(c, 1f)), 0x59FFFFFF);
            return g;
        });
    }

    /** v2.5 poster focus: thin blue border + soft glow, transparent
     *  body — no black frame around posters. */
    public static LayerDrawable posterFocus(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(0x00000000);
        glow.setCornerRadius(r + dp(c, 4));
        glow.setStroke(dp(c, 5), 0x662196F3);
        GradientDrawable body = new GradientDrawable();
        body.setColor(0x00000000);
        body.setCornerRadius(r);
        // v4.0 thick bright border so selected poster is obvious
        body.setStroke(Math.max(3, dp(c, 3.5f)), 0xFF35B6FF);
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
                new int[]{0xE61E88E5, 0xE61565C0});
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1f)), 0x6664B5F6);
        return g;
    }

    /** Selected category chip: themed accent + thin soft border + glow. */
    public static LayerDrawable chipSelected(Context c, float radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable glow = new GradientDrawable();
        glow.setColor(0x00000000);
        glow.setCornerRadius(r + dp(c, 3));
        glow.setStroke(dp(c, 3), 0x402196F3);
        // v4.0 current-but-unfocused: muted slate, NOT bright blue
        // (bright blue is reserved for the focused item only).
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xCC3D4E66, 0xCC2A3648});
        body.setCornerRadius(r);
        body.setStroke(Math.max(1, dp(c, 1f)), 0x80FFFFFF);
        LayerDrawable layers = new LayerDrawable(
                new android.graphics.drawable.Drawable[]{glow, body});
        layers.setLayerInset(1, dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        return layers;
    }
}

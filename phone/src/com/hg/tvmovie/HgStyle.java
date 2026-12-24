package com.hg.tvmovie;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.TextView;

/** v8.1: our home UI language (deep-blue glass + blue focus) applied
 *  to base detail/play/settings screens. Engine untouched. */
public final class HgStyle {
    private HgStyle() {}

    public static void immersive(Activity a) {
        try {
            // v8.2 top black bar = theme ActionBar showing app title
            try { a.setTitle(""); } catch (Throwable ignored) {}
            try {
                if (a.getActionBar() != null) a.getActionBar().hide();
            } catch (Throwable ignored) {}
            try {
                androidx.appcompat.app.AppCompatActivity ac =
                        (androidx.appcompat.app.AppCompatActivity) a;
                if (ac.getSupportActionBar() != null)
                    ac.getSupportActionBar().hide();
            } catch (Throwable ignored) {}
            Window w = a.getWindow();
            // v8.3 white-flash fix: dark navy window + decor
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF0B1626));
            try { w.getDecorView().setBackgroundColor(0xFF0B1626); }
            catch (Throwable ignored) {}
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
                WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.statusBars()
                            | WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                w.getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        } catch (Throwable ignored) {}
    }

    public static GradientDrawable backdrop(Activity a) {
        int[] c = Glass.backdropColors();
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{c[0], c[1], c[2]});
    }

    private static GradientDrawable rounded(Activity a, int color, float r,
                                            int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(Glass.dp(a, r));
        if (strokeDp > 0) g.setStroke(Glass.dp(a, strokeDp), strokeColor);
        return g;
    }

    /** Blue pill when focused, dark glass when idle — same as home. */
    public static StateListDrawable focusBg(Activity a) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},
                rounded(a, 0xE61E6FD9, 14, 0xFF7FC4FF, 2));
        s.addState(new int[]{android.R.attr.state_selected},
                rounded(a, 0xCC1E6FD9, 14, 0xFF7FC4FF, 1));
        s.addState(new int[]{},
                rounded(a, 0x66334A66, 14, 0x33FFFFFF, 1));
        return s;
    }

    public static void styleTree(Activity a, View v) {
        if (v == null) return;
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            t.setTextColor(0xFFFFFFFF);
            t.setShadowLayer(3f, 0, 1f, 0xAA000000);
        }
        if (v instanceof SeekBar) {
            SeekBar sb = (SeekBar) v;
            try {
                sb.setProgressTintList(ColorStateList.valueOf(0xFF4FC3F7));
                sb.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
            } catch (Throwable ignored) {}
        }
        // v8.3: rows (HorizontalGridView) and the player must not
        // get the blue focus pill -- it painted full-width blue
        // bars on the detail page and blue letterbox bars in
        // fullscreen playback.
        String cn = v.getClass().getName();
        boolean skipBg = cn.contains("RecyclerView")
                || cn.contains("HorizontalGridView")
                || cn.contains("PlayerView")
                || cn.contains("NestedScrollView")
                || cn.contains("ScrollView");
        if (v.isFocusable() && !skipBg) v.setBackground(focusBg(a));
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                styleTree(a, g.getChildAt(i));
        }
    }

    /** Wrap content with our gradient behind it (replaces green wall). */
    public static void apply(Activity a) {
        immersive(a);
        View content = a.findViewById(android.R.id.content);
        if (content != null) content.setBackground(backdrop(a));
        styleTree(a, content);
    }
}

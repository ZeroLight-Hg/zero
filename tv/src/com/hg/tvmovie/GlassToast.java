package com.hg.tvmovie;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/** v8.21.19 boss: ALL tips (incl. base Notify white
 * toasts like 已取消收藏) use our glass tip, themed by
 * background colour, bottom-center. */
public class GlassToast {
    private static java.lang.ref.WeakReference<Activity> cur;
    private static TextView tip;
    private static final android.os.Handler main =
            new android.os.Handler(
                    android.os.Looper.getMainLooper());

    private static String pending;
    public static void register(Activity a) {
        cur = new java.lang.ref.WeakReference<>(a);
        String p = pending; pending = null;
        if (p != null && a != null) show(p);
    }
    public static void hide() {
        pending = null;
        main.post(() -> {
            main.removeCallbacksAndMessages("hgtoast");
            if (tip != null) tip.setVisibility(View.GONE);
        });
    }

    public static boolean show(String msg) {
        try {
            Activity a = cur == null ? null : cur.get();
            if (a == null || a.isFinishing()
                    || a.isDestroyed()) {
                // v8.21.28 never white-toast fallback: queue for
                // next registered activity, glass only.
                pending = msg;
                return true;
            }
            main.post(() -> {
                try {
                    ViewGroup decor = (ViewGroup) a.getWindow()
                            .getDecorView();
                    if (tip == null || tip.getParent() != decor) {
                        if (tip != null && tip.getParent()
                                instanceof ViewGroup)
                            ((ViewGroup) tip.getParent())
                                    .removeView(tip);
                        tip = new TextView(a);
                        tip.setTextSize(16);
                        tip.setGravity(Gravity.CENTER);
                        int pad = Glass.dp(a, 22);
                        tip.setPadding(pad, Glass.dp(a, 10),
                                pad, Glass.dp(a, 10));
                        FrameLayout.LayoutParams lp =
                                new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams
                                        .WRAP_CONTENT,
                                ViewGroup.LayoutParams
                                        .WRAP_CONTENT);
                        lp.gravity = Gravity.BOTTOM
                                | Gravity.CENTER_HORIZONTAL;
                        lp.bottomMargin = Glass.dp(a, 56);
                        decor.addView(tip, lp);
                    }
                    tip.setTextColor(Glass.themed(0xFFFFFFFF));
                    tip.setBackground(Glass.pill(a, 24));
                    tip.bringToFront();
                    tip.setText(msg);
                    tip.setVisibility(View.VISIBLE);
                    main.removeCallbacksAndMessages("hgtoast");
                    main.postAtTime(() -> {
                        if (tip != null)
                            tip.setVisibility(View.GONE);
                    }, "hgtoast",
                            android.os.SystemClock.uptimeMillis()
                                    + 2600);
                } catch (Throwable ignored) {}
            });
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}

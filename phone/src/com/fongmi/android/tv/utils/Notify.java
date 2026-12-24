package com.fongmi.android.tv.utils;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.databinding.ViewProgressBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class Notify {

    public static final String DEFAULT = "default";
    public static final int ID = 9527;
    private AlertDialog mDialog;
    private Toast mToast;
    private TextView mOverlay;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Runnable mHide = () -> {
        if (mOverlay != null) {
            mOverlay.animate().alpha(0f).setDuration(300)
                    .withEndAction(() -> {
                        if (mOverlay != null
                                && mOverlay.getParent() instanceof ViewGroup)
                            ((ViewGroup) mOverlay.getParent())
                                    .removeView(mOverlay);
                        mOverlay = null;
                    }).start();
        }
    };

    private static class Loader {
        static volatile Notify INSTANCE = new Notify();
    }

    private static Notify get() {
        return Loader.INSTANCE;
    }

    public static void createChannel() {
        NotificationManagerCompat notifyMgr = NotificationManagerCompat.from(App.get());
        notifyMgr.createNotificationChannel(new NotificationChannelCompat.Builder(DEFAULT, NotificationManagerCompat.IMPORTANCE_LOW).setName("TV").build());
    }

    public static String getError(int resId, Throwable e) {
        if (TextUtils.isEmpty(e.getMessage())) return ResUtil.getString(resId);
        return ResUtil.getString(resId) + "\n" + e.getMessage();
    }

    public static void show(Notification notification) {
        if (ContextCompat.checkSelfPermission(App.get(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManagerCompat.from(App.get()).notify(ID, notification);
    }

    public static void show(int resId) {
        if (resId != 0) show(ResUtil.getString(resId));
    }

    // v2.53 boss: 两个提示,下面小白条是哪里的. The small
    // white pill was this class falling back to a system
    // Toast, duplicating our glass prompt. Glass only now,
    // and near-duplicate dead-source messages within 3s
    // of a glass prompt already shown are dropped.
    private static volatile String lastGlassText = "";
    private static volatile long lastGlassAt = 0;

    public static void markGlass(String text) {
        lastGlassText = text == null ? "" : text;
        lastGlassAt = System.currentTimeMillis();
    }

    private static boolean duplicateOfGlass(String text) {
        if (System.currentTimeMillis() - lastGlassAt > 3000)
            return false;
        if (text.equals(lastGlassText)) return true;
        String[] keys = {"失效", "无法播放", "网盘",
                "没有找到", "暂无可用", "换个源", "换源"};
        boolean a = false, b = false;
        for (String k : keys) {
            if (text.contains(k)) a = true;
            if (lastGlassText.contains(k)) b = true;
        }
        return a && b;
    }

    public static void show(String text) {
        if (TextUtils.isEmpty(text)) return;
        if (text.contains("不可用") || text.contains("无可用")
                || text.contains("暂无可用")) return;
        if (duplicateOfGlass(text)) return;
        markGlass(text);
        get().makeText(text);
    }

    public static void progress(Context context) {
        dismiss();
        get().create(context);
    }

    public static void dismiss() {
        try {
            if (get().mDialog != null) get().mDialog.dismiss();
        } catch (Exception ignored) {
        }
    }

    private void create(Context context) {
        ViewProgressBinding binding = ViewProgressBinding.inflate(LayoutInflater.from(context));
        mDialog = new MaterialAlertDialogBuilder(context).setView(binding.getRoot()).create();
        mDialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        mDialog.show();
    }

    /** v2.32 boss: 小提示做大, 所有提示统一UI.
     *  Big glass pill overlay bottom-centre at phone
     *  proportion (16sp bold, generous padding), same
     *  language as PhoneActivity toast / PhonePlayer
     *  hint. Falls back to system toast with no activity. */
    private void makeText(String text) {
        mMain.post(() -> {
            try {
                Activity act = App.activity();
                if (act == null || act.isFinishing()
                        || act.isDestroyed())
                    throw new IllegalStateException("no activity");
                ViewGroup decor = (ViewGroup) act.getWindow()
                        .getDecorView();
                float u = Math.min(
                        act.getResources().getDisplayMetrics()
                                .widthPixels,
                        act.getResources().getDisplayMetrics()
                                .heightPixels) / 402f;
                if (mOverlay != null
                        && mOverlay.getParent() != null)
                    ((ViewGroup) mOverlay.getParent())
                            .removeView(mOverlay);
                TextView t = new TextView(act);
                t.setText(text);
                t.setTextSize(android.util.TypedValue
                        .COMPLEX_UNIT_PX, 16 * u);
                t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                t.setTextColor(Color.WHITE);
                t.setGravity(Gravity.CENTER);
                t.setMaxWidth(Math.round(350 * u));
                t.setPadding(Math.round(26 * u),
                        Math.round(14 * u),
                        Math.round(26 * u),
                        Math.round(14 * u));
                GradientDrawable body = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{0xE62A2A38, 0xE01B1B27,
                                0xEA12121B});
                GradientDrawable sheen = new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x4DFFFFFF, 0x14FFFFFF,
                                0x00FFFFFF});
                GradientDrawable edge = new GradientDrawable();
                edge.setColor(0x00000000);
                edge.setStroke(Math.max(1, Math.round(u)),
                        0x59FFFFFF);
                GradientDrawable[] layers = {body, sheen, edge};
                for (GradientDrawable g : layers)
                    g.setCornerRadius(999 * u);
                t.setBackground(new LayerDrawable(layers));
                t.setElevation(14 * u);
                t.setAlpha(0f);
                FrameLayout.LayoutParams lp =
                        new FrameLayout.LayoutParams(-2, -2,
                                Gravity.BOTTOM
                                        | Gravity.CENTER_HORIZONTAL);
                lp.bottomMargin = Math.round(96 * u);
                lp.leftMargin = Math.round(20 * u);
                lp.rightMargin = Math.round(20 * u);
                decor.addView(t, lp);
                mOverlay = t;
                t.animate().alpha(1f).setDuration(220).start();
                mMain.removeCallbacks(mHide);
                mMain.postDelayed(mHide, 2400);
            } catch (Throwable e) {
                // v2.53: no system-Toast white pill, ever.
                // No foreground activity = drop the prompt;
                // glass is the only prompt style.
                if (mToast != null) mToast.cancel();
            }
        });
    }
}

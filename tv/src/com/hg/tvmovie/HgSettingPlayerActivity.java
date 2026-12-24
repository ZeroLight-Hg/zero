package com.hg.tvmovie;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.fongmi.android.tv.ui.activity.SettingPlayerActivity;

/** v8.1 playback settings in our home UI; same real settings. */
public class HgSettingPlayerActivity extends SettingPlayerActivity {

    public static void start(Activity activity) {
        activity.startActivity(
                new Intent(activity, HgSettingPlayerActivity.class));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v8.3 white-flash fix: dark window before base builds UI
        try {
            if (getWindow() != null) getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Glass.themed(0xFF0B1626)));
        } catch (Throwable ignored) {}
        super.onCreate(savedInstanceState);
        try {
            getWindow().getDecorView().setBackgroundColor(Glass.baseColor());
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // v8.3: remotes sending ESCAPE / BUTTON_B mean BACK here too
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_ESCAPE
                || code == KeyEvent.KEYCODE_BUTTON_B) {
            return super.dispatchKeyEvent(new KeyEvent(
                    event.getDownTime(), event.getEventTime(),
                    event.getAction(), KeyEvent.KEYCODE_BACK,
                    event.getRepeatCount(), event.getMetaState()));
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected boolean customWall() {
        return false;
    }

    @Override
    protected void initView() {
        super.initView();
        HgStyle.apply(this);
        polish();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) HgStyle.immersive(this);
    }

    private void polish() {
        View content = findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) content;
        if (root.getChildCount() == 0) return;
        View scroll = root.getChildAt(0);
        // Center a glass panel like home settings, safe margins.
        if (scroll.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m =
                    (ViewGroup.MarginLayoutParams) scroll.getLayoutParams();
            m.leftMargin = Glass.dp(this, 64);
            m.rightMargin = Glass.dp(this, 64);
            m.topMargin = Glass.dp(this, 36);
            m.bottomMargin = Glass.dp(this, 36);
            scroll.setLayoutParams(m);
        }
        scroll.setBackground(Glass.panelLayer(this, 22, 1));
        scroll.setPadding(Glass.dp(this, 18), Glass.dp(this, 18),
                Glass.dp(this, 18), Glass.dp(this, 18));
        // Title row at top of the list.
        if (scroll instanceof ViewGroup
                && ((ViewGroup) scroll).getChildCount() > 0
                && ((ViewGroup) scroll).getChildAt(0) instanceof LinearLayout) {
            LinearLayout list =
                    (LinearLayout) ((ViewGroup) scroll).getChildAt(0);
            TextView title = new TextView(this);
            title.setText("播放设置");
            title.setTextSize(26);
            title.setTextColor(Glass.themed(0xFFFFFFFF));
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setPadding(Glass.dp(this, 20), Glass.dp(this, 8),
                    Glass.dp(this, 20), Glass.dp(this, 16));
            list.addView(title, 0);
            // Row spacing + padding for remote focus clarity.
            for (int i = 1; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                // v8.2 option boxes widened left-right
                row.setPadding(Glass.dp(this, 36), Glass.dp(this, 16),
                        Glass.dp(this, 36), Glass.dp(this, 16));
                if (row.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams lp =
                            (LinearLayout.LayoutParams) row.getLayoutParams();
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    lp.leftMargin = Glass.dp(this, 10);
                    lp.rightMargin = Glass.dp(this, 10);
                    row.setLayoutParams(lp);
                }
                if (row.getLayoutParams()
                        instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams m =
                            (ViewGroup.MarginLayoutParams) row.getLayoutParams();
                    m.bottomMargin = Glass.dp(this, 8);
                    row.setLayoutParams(m);
                }
                if (row.isFocusable()) row.setBackground(HgStyle.focusBg(this));
            }
        }
    }
}

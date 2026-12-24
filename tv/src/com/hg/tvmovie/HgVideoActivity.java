package com.hg.tvmovie;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.fongmi.android.tv.ui.activity.VideoActivity;

/** v8.1 playback/detail page in our UI; base engine unchanged. */
public class HgVideoActivity extends VideoActivity {

    public static void start(Activity activity, String key, String id,
                             String name, String pic) {
        start(activity, key, id, name, pic, "", "", "");
    }

    public static void start(Activity activity, String key, String id,
                             String name, String pic, String year,
                             String backdrop, String content) {
        Intent intent = new Intent(activity, HgVideoActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra("hgYear", year == null ? "" : year);
        intent.putExtra("hgBackdrop", backdrop == null ? "" : backdrop);
        intent.putExtra("hgContent", content == null ? "" : content);
        activity.startActivity(intent);
    }

    public static void startUrl(Activity activity, String url) {
        start(activity, "push_agent", url, url, null);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        disableDmLoad();
        ToastFilter.install();
        GlassToast.register(this);
        // v8.3 white-flash fix: dark window before base builds UI
        try {
            if (getWindow() != null) getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Glass.themed(0xFF0B1626)));
        } catch (Throwable ignored) {}
        try {
            super.onCreate(savedInstanceState);
        } catch (Throwable t) {
            // v8.22.19 boss: detail crash-restart once, not
            // reproducible. Log + exit detail gracefully
            // instead of process restart; root unproven.
            logDetailCrash("onCreate", t);
            try { Toast.makeText(this,
                    "详情打开异常，已返回", Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {}
            finish();
            return;
        }
        try {
            getWindow().getDecorView().setBackgroundColor(Glass.baseColor());
        } catch (Throwable ignored) {}
    }

    private final android.os.Handler main =
            new android.os.Handler(android.os.Looper.getMainLooper());

    // v8.21.04 boss: ALL small tips bottom-center. Custom overlay
    // (system Toast position is not controllable on Android 14).
    private TextView tipView;
    private void showTip(String msg) {
        GlassToast.register(this);
        GlassToast.show(msg);
    }
    private String detailBgKey() {
        try {
            String n = getIntent() != null
                    ? getIntent().getStringExtra("name") : "";
            String y = getIntent() != null
                    ? getIntent().getStringExtra("hgYear") : "";
            return (n == null ? "" : n) + "|" + (y == null ? "" : y);
        } catch (Throwable t) { return ""; }
    }
    private long lastChangeAt = 0;
    // v8.4 player top overlay + episode cover art
    private FrameLayout playerOverlay;
    private TextView overlayTitle, overlayRes, overlayClock, overlayEpisode;
    private android.graphics.Bitmap episodePoster;
    private PosterLoader posters;
    private boolean overlayLoopOn = false;
    // v8.5 detail art / loading / episode label state
    private BackdropView bgArtView; // v8.6 portrait-safe backdrop
    private ImageView logoView, overlayLogo;
    private boolean logoReady = false;
    private android.graphics.Bitmap episodeCoverCropped;
    private android.graphics.Bitmap episodeCoverSrc;
    private TextView loadingView;
    private String artOverview = "", artLogoUrl = "", currentEpisode = "";
    private long detailOpenedAt = 0;
    private boolean detailReady = false;
    private boolean originalMode = false; // v8.7 原始 episode list
    private boolean revSort = false; // v8.8 tracked 倒序 state
    private boolean revSortKnown = false;
    private boolean arrayListenerHooked = false;
    // v8.10: preview poster (no black reload), one-shot quick
    // focus, episode raw-text tracking across adapter rebinds
    private ImageView previewPoster;
    private View previewFrame; // v8.14 glass/blue frame on preview box
    private boolean quickFocusDone = false;
    private boolean quickSearchTriggered = false;
    private boolean verticalMode = false; // v8.16 横列/竖列
    private TextView layoutToggle; // beside 原始 in array row
    private boolean overlaySyncHooked = false;
    private int appliedEpRows = -1;
    private int selectedEpPos = -1; // v8.21 leanback selection
    private boolean epSelHooked = false;
    private final java.util.Set<View> epFocusHooked =
            java.util.Collections.newSetFromMap(
                    new java.util.WeakHashMap<>());
    private final java.util.WeakHashMap<View, String[]> epStyled =
            new java.util.WeakHashMap<>();
    // v8.20.04 boss: fixed chip row + own episode grid + popup
    private LinearLayout fixedRow, rangeRow, epBox;
    private TextView chipRev, chipOrig;
    private final java.util.List<EpButton> epButtons =
            new java.util.ArrayList<>();
    private String epGridSig = "";
    private android.app.Dialog quickDialog;
    private LinearLayout quickGridBox;
    private LinearLayout quickChipsBox;
    private String quickFilterSite = "";
    private TextView quickStatus;
    private boolean quickPopupWanted = false;
    // v8.20.06 popup crash/focus fix: incremental append only.
    // Old code removeAllViews()+rebuilt up to 95 cards with poster
    // loads every 400ms tick while search streamed in: focused
    // chip/card was destroyed (focus fell to first chip = 全部)
    // and bitmap churn OOM-crashed 32-bit TV (flash restart).
    private final java.util.Set<String> quickChipSites =
            new java.util.HashSet<>();
    private final java.util.Map<String,Integer> quickCardKeys =
            new java.util.HashMap<>();
    private final java.util.List<View> quickAllCards =
            new java.util.ArrayList<>();
    private LinearLayout quickLastRow;
    private int quickLastRowCount = 0;
    private long quickLastUpdateAt = 0;
    private int quickLastItemCount = -1;
    private boolean quickSwitching = false;
    private String ratingBadgeText = "";
    private int playingEpPos = -1; // v8.20.08 now-playing eq
    // v8.20.09 player bar + danmaku state
    private boolean controlWasVisible = false;
    private final Runnable autoHideControl = new Runnable() {
        @Override public void run() {
            if (HgVideoActivity.this.dmPickPanel == null
                    && HgVideoActivity.this.danmakuSettingsPanel == null)
                hideControlNow();
        }
    };
    private boolean controlShown() {
        View c = byName("control");
        View v = byName("video");
        return c != null && c.getVisibility() == View.VISIBLE
                && v != null && v.getWidth() > Glass.dp(this, 700);
    }
    private void armAutoHideControl() {
        main.removeCallbacks(autoHideControl);
        main.postDelayed(autoHideControl, 6000);
    }
    private boolean danmakuOn = false;
    private View danmakuBtn;
    private String danmakuBtnBase = "";
    // v8.21.14 own danmaku search/match state
    private boolean danmakuAutoPending = false;
    private String danmakuAutoKey = "";
    private String danmakuMatchedKey = "";
    private String danmakuLoadedUrl = "";
    // v8.21.13 danmaku settings (persisted, really applied
    // to DanmakuContext + DanmakuView area)
    private View danmakuSettingsPanel;
    private View danmakuSetBtn;
    private Object dmColorFilter;
    private Object dmFilterCtx;
    // v8.21.17 danmaku source info + manual switch
    private Object dmCurrentCand;
    @SuppressWarnings("rawtypes")
    private java.util.List dmLastCands;
    private String dmLastKey = "";
    private long dmMatchStartedAt = 0;
    private boolean dmWantPickPanel = false;
    // v8.22.02 boss: pick panel could not be closed, BACK
    // re-popped it. ROOT: no winner (only unresolved cand)
    // -> danmakuMatchedKey never set -> every overlay tick
    // syncCurrentEpisode->maybeAutoDanmakuForEpisode
    // restarted search -> routeDone re-showed the panel,
    // resetting focus each time (could not select either).
    // Remember dismissal + attempted key; auto path must
    // not reopen/restart for the same episode. Manual
    // entry (弹幕/弹幕设置换源) clears dismissal.
    private String dmDismissedKey = "";
    private String dmAttemptedKey = "";

    /** v8.20.08 now-playing animation drawn BY the episode card
     *  itself (boss: v8.20.07 foreground pill sat on the label
     *  text below the cover and never showed in 原始 mode).
     *  Cover mode: pill INSIDE the cover, bottom-left above the
     *  52dp label strip, bars + 正在播放, so it follows the
     *  cover wherever the card moves/scales. 原始 mode: pill
     *  inside the chip at the right. Only the playing card
     *  invalidates (~12fps), negligible CPU. */
    /** v8.20.15: episode chip is OUR OWN FrameLayout (like the
     *  cover card), not a base TextView. The now-playing badge
     *  is a real child TextView (system-drawn text + capsule
     *  background + animated bars in its onDraw), overlaid on
     *  the chip. Previous attempts drew the capsule inside the
     *  chip TextView (onDraw/onDrawForeground/draw) and it
     *  never appeared on the TV in 7-8 rounds; a child view
     *  cannot be skipped by the draw pipeline. */
    final class PlayingBadge extends TextView {
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
        PlayingBadge() {
            super(HgVideoActivity.this);
            setText("正在播放");
            setTextColor(Glass.themed(0xFFFFFFFF));
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            setGravity(Gravity.CENTER_VERTICAL);
            setSingleLine(true);
            setFocusable(false);
            setClickable(false);
            android.graphics.drawable.GradientDrawable g =
                    new android.graphics.drawable.GradientDrawable();
            g.setColor(Glass.themed(0xE606283D));
            g.setCornerRadius(Glass.dp(HgVideoActivity.this, 11));
            g.setStroke(Math.max(1,
                    Glass.dp(HgVideoActivity.this, 1)), Glass.themed(0xFF4FC3F7));
            setBackground(g);
            setElevation(Glass.dp(HgVideoActivity.this, 4));
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c); // capsule bg + 正在播放 text
            float d = Glass.dp(HgVideoActivity.this, 1);
            long t = android.os.SystemClock.uptimeMillis();
            float bw = 3.6f * d, gap = 3.4f * d;
            float bx = 7 * d;
            float base = getHeight() - 5 * d;
            float maxH = getHeight() - 10 * d;
            int[] cols = {Glass.themed(0xFF35B6FF), Glass.themed(0xFF4FC3F7), Glass.themed(0xFF8FE3FF)};
            paint.setStyle(android.graphics.Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                double ph = t / 240.0 + i * 2.1;
                float h = maxH * (0.3f + 0.7f
                        * (float) Math.abs(Math.sin(ph)));
                paint.setColor(cols[i]);
                c.drawRoundRect(bx + i * (bw + gap), base - h,
                        bx + i * (bw + gap) + bw, base,
                        bw / 2, bw / 2, paint);
            }
            if (getVisibility() == VISIBLE)
                postInvalidateDelayed(84);
        }
    }

    final class EpButton extends FrameLayout {
        boolean playing = false;
        boolean chipMode = false;
        final TextView label;
        final PlayingBadge badge;
        EpButton() {
            super(HgVideoActivity.this);
            setClipChildren(false);
            setClipToPadding(false);
            label = new TextView(HgVideoActivity.this);
            label.setFocusable(false);
            label.setClickable(false);
            addView(label, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            badge = new PlayingBadge();
            badge.setVisibility(GONE);
            addView(badge, new FrameLayout.LayoutParams(
                    Glass.dp(HgVideoActivity.this, 60),
                    Glass.dp(HgVideoActivity.this, 22)));
        }
        void setPlaying(boolean p, boolean chip) {
            chipMode = chip;
            playing = p;
            if (!p) { badge.setVisibility(GONE); return; }
            FrameLayout.LayoutParams lp =
                    new FrameLayout.LayoutParams(
                            Glass.dp(HgVideoActivity.this,
                                    chip ? 60 : 76),
                            Glass.dp(HgVideoActivity.this, 22));
            if (chip) {
                lp.gravity = Gravity.START
                        | Gravity.CENTER_VERTICAL;
                lp.leftMargin = Glass.dp(HgVideoActivity.this, 4);
            } else {
                lp.gravity = Gravity.START | Gravity.BOTTOM;
                lp.leftMargin = Glass.dp(HgVideoActivity.this, 6);
                lp.bottomMargin =
                        Glass.dp(HgVideoActivity.this, 58);
            }
            badge.setLayoutParams(lp);
            badge.setTextSize(chip ? 8f : 11.5f);
            badge.setPadding(Glass.dp(HgVideoActivity.this, chip ? 20 : 26),
                    0, Glass.dp(HgVideoActivity.this, 4), 0);
            badge.setVisibility(VISIBLE);
            badge.bringToFront();
            badge.invalidate();
        }
        // --- label delegates (call sites unchanged) ---
        void setText(CharSequence t) { label.setText(t); }
        CharSequence getText() { return label.getText(); }
        void setTextColor(int c) { label.setTextColor(c); }
        void setTypeface(android.graphics.Typeface tf) {
            label.setTypeface(tf);
        }
        void setGravity(int g) { label.setGravity(g); }
        void setSingleLine(boolean b) { label.setSingleLine(b); }
        void setEllipsize(android.text.TextUtils.TruncateAt e) {
            label.setEllipsize(e);
        }
        void setTextSize(float s) { label.setTextSize(s); }
        void setShadowLayer(float r, float dx, float dy, int c) {
            label.setShadowLayer(r, dx, dy, c);
        }
        void setMaxLines(int n) { label.setMaxLines(n); }
        void setMarqueeRepeatLimit(int n) {
            label.setMarqueeRepeatLimit(n);
        }
        @Override public void setPadding(int l, int t, int r,
                int b) {
            label.setPadding(l, t, r, b);
        }
        @Override public void setSelected(boolean s) {
            super.setSelected(s);
            label.setSelected(s);
        }
    }

    /**
     * v8.3 换源 no-response fix: base onChange() silently does
     * nothing visible when the cross-site search finds no other
     * source (or is still running), so the button looked dead.
     * Give immediate feedback on press and a clear message if
     * no other source turned up; the base search/switch itself
     * still runs untouched underneath.
     */
    private void onChangePressed() {
        long now = System.currentTimeMillis();
        if (now - lastChangeAt < 800) return;
        lastChangeAt = now;
        showTip("正在搜索更多源…");
        quickFocusDone = false;
        scrollToQuickSoon(); // v8.6 当前源 -> 更多源 cover row
        final View nameV = byName("name");
        final String name0 = nameV instanceof TextView
                ? String.valueOf(((TextView) nameV).getText()) : "";
        main.postDelayed(() -> {
            try {
                if (isFinishing()) return;
                View quick = byName("quick");
                int count = 0;
                if (quick instanceof androidx.recyclerview.widget.RecyclerView) {
                    androidx.recyclerview.widget.RecyclerView.Adapter ad =
                            ((androidx.recyclerview.widget.RecyclerView) quick)
                                    .getAdapter();
                    if (ad != null) count = ad.getItemCount();
                }
                String name1 = nameV instanceof TextView
                        ? String.valueOf(((TextView) nameV).getText()) : "";
                boolean switched = !name1.equals(name0);
                boolean hasQuick = quick != null
                        && quick.getVisibility() == View.VISIBLE && count > 0;
                if (!switched && !hasQuick)
                    showTip("还没找到其他源，可稍后再按换源");
            } catch (Throwable ignored) {}
        }, 15000);
    }

    private int quickCount() {
        View quick = byName("quick");
        if (quick instanceof androidx.recyclerview.widget.RecyclerView
                && ((androidx.recyclerview.widget.RecyclerView) quick)
                        .getAdapter() != null)
            return ((androidx.recyclerview.widget.RecyclerView) quick)
                    .getAdapter().getItemCount();
        return 0;
    }

    private void openOtherSources() {
        // v8.20.04 boss: 当前源 click opens a glass popup of
        // 更多源 cover cards (source name above each cover),
        // not an inline row below the episodes.
        quickPopupWanted = true;
        showQuickPopup();
        if (quickCount() == 0) {
            String kw = cleanSearchTitle(dramaTitle());
            try {
                java.lang.reflect.Method m = getClass().getSuperclass()
                        .getDeclaredMethod("initSearch", String.class,
                                boolean.class);
                m.setAccessible(true); m.invoke(this, kw, false);
            } catch (Throwable ignored) {}
        }
        pollQuickPopup(0);
    }
    private String dramaTitle() {
        View n = byName("name");
        if (n instanceof TextView) {
            String t = String.valueOf(((TextView) n).getText()).trim();
            if (!t.isEmpty()) return t;
        }
        String t = getIntent() != null ? getIntent().getStringExtra("name") : null;
        return t == null ? "" : t;
    }
    static String cleanSearchTitle(String t) {
        if (t == null) return "";
        t = t.replaceAll("[\\[【(（].*?[\\]】)）]", " ");
        t = t.replaceAll("(?i)\\b(19|20)\\d{2}\\b", " ");
        t = t.replaceAll("(第[一二三四五六七八九十\\d]+[季部]|全\\d+集|更新至.*|HD|4K|蓝光|国语|中字)", " ");
        t = t.replaceAll("\\s+", " ").trim();
        // v8.21.21 boss: 此刻的生活没找到弹幕。播放标题是
        // 「此刻的生活：1」(剧名+集数)，清洗没剥尾巴，拿整串
        // 去搜云端查无此剧。剥尾部 :集数/第N集/EPN。
        t = t.replaceAll("[：:]\\s*\\d{1,4}\\s*$", "");
        t = t.replaceAll("第\\s*\\d{1,4}\\s*[集话期]\\s*$", "");
        t = t.replaceAll("(?i)\\bEP?\\s*\\d{1,4}\\s*$", "");
        return t.trim();
    }
    private boolean emptyWatchStarted = false;
    /** v8.18 detail 暂无线路 (home switch interface): if flags
     *  still empty, search other sites non-auto and show list. */
    private void watchEmptyDetail() {
        if (emptyWatchStarted) return;
        emptyWatchStarted = true;
        main.postDelayed(() -> {
            try {
                if (isFinishing()) return;
                View f = byName("flag");
                int c = 0;
                if (f instanceof androidx.recyclerview.widget.RecyclerView
                        && ((androidx.recyclerview.widget.RecyclerView) f).getAdapter() != null)
                    c = ((androidx.recyclerview.widget.RecyclerView) f).getAdapter().getItemCount();
                if (c == 0 && quickCount() == 0) {
                    showTip("当前源暂无线路，正在搜索其他源…");
                    openOtherSources();
                }
            } catch (Throwable ignored) {}
        }, 9000);
    }

    private boolean isPreviewFocused() {
        View f = getCurrentFocus();
        View video = byName("video");
        if (f == null || video == null) return false;
        if (video.getWidth() > Glass.dp(this, 700)) return false;
        return f == video;
    }

    private boolean isChangeFocused() {
        View f = getCurrentFocus();
        if (f == null) return false;
        int id = f.getId();
        return id == getResources().getIdentifier(
                        "change1", "id", getPackageName())
                || id == getResources().getIdentifier(
                        "change2", "id", getPackageName());
    }

    private void logDetailCrash(String where, Throwable t) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(new java.util.Date()).append(" ")
              .append(where).append("\n");
            if (t != null) {
                sb.append(t).append("\n");
                for (StackTraceElement e : t.getStackTrace())
                    sb.append("  at ").append(e).append("\n");
            }
            try (java.io.FileOutputStream out =
                    new java.io.FileOutputStream(new java.io.File(
                            getFilesDir(), "last_crash.txt"))) {
                out.write(sb.toString().getBytes("UTF-8"));
            }
            android.util.Log.e("HgCrash", sb.toString(), t);
        } catch (Throwable ignored) {}
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        try {
            return dispatchKeyEventInner(event);
        } catch (Throwable t) {
            logDetailCrash("dispatchKeyEvent", t);
            return true; // swallow: no crash-restart
        }
    }

    private boolean dispatchKeyEventInner(KeyEvent event) {
        int raw = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0)
            KeySound.play(this, raw == KeyEvent.KEYCODE_ESCAPE
                    || raw == KeyEvent.KEYCODE_BUTTON_B
                    ? KeyEvent.KEYCODE_BACK : raw);
        // v8.21.16 boss: danmaku panels had no focus, could
        // not select/click/return; settings panel let the
        // progress bar take focus. Trap ALL keys while a
        // panel is open: UP/DOWN walk its rows, CENTER
        // clicks the focused row, BACK closes. Nothing
        // reaches the player bar underneath.
        if (dmPickPanel != null || danmakuSettingsPanel != null) {
            if (event.getAction() != KeyEvent.ACTION_DOWN)
                return true;
            java.util.List<View> rows = dmPickPanel != null
                    ? dmPickRows : dmSetRows;
            if (raw == KeyEvent.KEYCODE_BACK
                    || raw == KeyEvent.KEYCODE_ESCAPE
                    || raw == KeyEvent.KEYCODE_BUTTON_B) {
                if (dmPickPanel != null) cancelDmPickPanel();
                else hideDanmakuSettings(false);
                return true;
            }
            if (raw == KeyEvent.KEYCODE_DPAD_DOWN
                    || raw == KeyEvent.KEYCODE_DPAD_UP
                    || raw == KeyEvent.KEYCODE_DPAD_RIGHT
                    || raw == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (!rows.isEmpty()) {
                    boolean fwd = raw == KeyEvent.KEYCODE_DPAD_DOWN
                            || raw == KeyEvent.KEYCODE_DPAD_RIGHT;
                    int cur = rows.indexOf(getCurrentFocus());
                    int nxt = cur < 0 ? 0
                            : (cur + (fwd ? 1 : rows.size() - 1))
                              % rows.size();
                    rows.get(nxt).requestFocus();
                }
                return true;
            }
            if (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER
                    || raw == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                View f = getCurrentFocus();
                if (f != null && rows.contains(f)) f.performClick();
                else if (!rows.isEmpty()) rows.get(0).requestFocus();
                return true;
            }
            return true; // swallow everything else
        }
        // v8.22.18 boss: bar summoned, BACK did nothing.
        // Back closes control bar first (stay fullscreen);
        // swallow UP too so base never sees half a press.
        if ((raw == KeyEvent.KEYCODE_BACK
                || raw == KeyEvent.KEYCODE_ESCAPE
                || raw == KeyEvent.KEYCODE_BUTTON_B)
                && dmPickPanel == null
                && danmakuSettingsPanel == null
                && controlShown()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                main.removeCallbacks(autoHideControl);
                hideControlNow();
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && controlShown()) armAutoHideControl();
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (raw == KeyEvent.KEYCODE_BACK
                    || raw == KeyEvent.KEYCODE_ESCAPE)
                && danmakuSettingsPanel != null) {
            hideDanmakuSettings(false); // back = discard
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (raw == KeyEvent.KEYCODE_BACK
                    || raw == KeyEvent.KEYCODE_ESCAPE)
                && dmPickPanel != null) {
            cancelDmPickPanel();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER
                    || raw == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && isChangeFocused()) {
            // popup opens from click listener; no toast here
        }
        // v8.20.10 danmaku guaranteed clickable: OK on the
        // focused danmaku chip toggles it directly (base focus
        // search / injected chip click was unreliable).
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER
                    || raw == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && danmakuBtn != null
                && getCurrentFocus() == danmakuBtn) {
            danmakuBtn.performClick();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER
                    || raw == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && speedBtn != null
                && getCurrentFocus() == speedBtn) {
            speedBtn.performClick();
            return true;
        }
        // v8.10: switching episode/line/source reloads the
        // preview; put the poster up immediately, never black
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER)
                && (focusedInRow("flag", "quality")
                        || (epBox != null && isDescendant(
                                getCurrentFocus(), epBox))))
            showPreviewPoster(true);
        // v8.20.12 boss: player options, RIGHT on the last
        // option wraps to the first option.
        // v8.20.17 boss clarified: LEFT on first (刷新)
        // likewise wraps to the last option (symmetric);
        // v8.20.16 blocking it caused flash-exit on TV, so
        // intercept before base focus search ever sees it.
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && raw == KeyEvent.KEYCODE_DPAD_RIGHT
                && wrapPlayerOption(true)) return true;
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && raw == KeyEvent.KEYCODE_DPAD_LEFT
                && wrapPlayerOption(false)) return true;
        // v8.20.04 fixed chips + own episode grid keys
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && handleFixedEpKeys(raw)) return true;
        // v8.16 boss: preview box RIGHT -> 简介, LEFT stays
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (raw == KeyEvent.KEYCODE_DPAD_RIGHT
                    || raw == KeyEvent.KEYCODE_DPAD_LEFT)
                && isPreviewFocused()) {
            if (raw == KeyEvent.KEYCODE_DPAD_RIGHT) {
                View desc = byName("desc");
                if (desc != null) desc.requestFocus();
            }
            return true;
        }
        // v8.8 boss: detail D-pad UP/DOWN must walk visual rows
        // top-to-bottom (buttons->线路->画质->倒序行->选集->更多源),
        // base focus order still thinks episode is above array
        // (we moved array up), so DOWN looped wrongly.
        if ((raw == KeyEvent.KEYCODE_DPAD_DOWN
                || raw == KeyEvent.KEYCODE_DPAD_UP)
                && event.getAction() == KeyEvent.ACTION_DOWN
                && moveDetailFocus(raw == KeyEvent.KEYCODE_DPAD_DOWN))
            return true;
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
        return false; // no green base wallpaper
    }

    // v8.21.10 boss: detail back -> home had delay; double-back
    // prompt. First back only tips (bottom-center), second
    // within 2s returns home. Fullscreen/control/dialog keep
    // base behaviour (dialog back closes dialog first).
    private long lastDetailBackAt = 0;
    @Override
    protected void onBackInvoked() {
        try {
            // v8.21.16: Android 14 back arrives here, NOT via
            // dispatchKeyEvent -- panels must close first.
            if (dmPickPanel != null) { cancelDmPickPanel(); return; }
            if (danmakuSettingsPanel != null) {
                hideDanmakuSettings(false); return;
            }
            if (quickDialog != null && quickDialog.isShowing()) {
                quickDialog.dismiss();
                return;
            }
            View video = byName("video");
            boolean fullscreen = video != null
                    && video.getWidth() > Glass.dp(this, 700);
            View control = byName("control");
            boolean controlShown = control != null
                    && control.getVisibility() == View.VISIBLE
                    && fullscreen;
            if (controlShown) { // back closes bar, stay fullscreen
                main.removeCallbacks(autoHideControl);
                hideControlNow();
                return;
            }
            if (fullscreen) {
                super.onBackInvoked();
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastDetailBackAt < 2000) {
                lastDetailBackAt = 0;
                super.onBackInvoked();
            } else {
                lastDetailBackAt = now;
                showTip("再按一次返回首页");
            }
        } catch (Throwable t) {
            super.onBackInvoked();
        }
    }

    @Override
    protected void initEvent() {
        super.initEvent();
        // v8.6 ROOT CAUSE white synopsis dialog: base initEvent
        // runs AFTER initView/polish and overwrote our desc click
        // with its own DescDialog. Re-hook here, after super.
        hookDescDialog();
        moveArrayPartAboveEpisode();
        // v8.4 线路 only switches on OK/click, not on focus move:
        // base registers an OnChildViewHolderSelectedListener on
        // the flag row that activates whatever gains focus. Remove
        // it (click listener in FlagPresenter still switches).
        clearFlagAutoSelect();
        attachRowStylers();
        // v8.16 boss: 当前源 click must OPEN other-source list.
        // Base onChange: if quick already populated it calls
        // nextSite() (silently switches, no list) -- that is why
        // boss saw nothing open. Replace change1 listener: list
        // exists -> show+focus it; empty -> base search with
        // auto-switch disabled, then show list when it lands.
        View change1 = byName("change1");
        if (change1 != null) {
            change1.setFocusable(true);
            change1.setClickable(true);
            change1.setOnClickListener(v -> openOtherSources());
        }
        View change2v = byName("change2");
        if (change2v != null) {
            change2v.setFocusable(true);
            change2v.setClickable(true);
        }
        // v8.16 preview box is a focus stop (UP -> preview)
        View videoV = byName("video");
        if (videoV != null) {
            videoV.setFocusable(true);
            videoV.setOnFocusChangeListener((v, has) -> {
                if (previewFrame != null)
                    previewFrame.setAlpha(has ? 1f : 0.55f);
            });
        }
        verticalMode = getSharedPreferences("hg", MODE_PRIVATE)
                .getBoolean("epVertical", false);
        ensureLayoutToggle();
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

    private final java.util.Map<String,Integer> idCache =
            new java.util.HashMap<>();
    private View byName(String name) {
        Integer cached = idCache.get(name);
        int id = cached != null ? cached
                : getResources().getIdentifier(name, "id",
                        getPackageName());
        if (cached == null) idCache.put(name, id);
        return id == 0 ? null : findViewById(id);
    }

    /**
     * v8.3 detail page restored to our pre-base UI language
     * (boss: 界面不变，不管底座是谁的): full-page poster backdrop
     * with dark gradient, big bold title, glass pill actions
     * （简介/收藏/换源）, 播放线路/选集 section labels, glass chips
     * for line/episode rows -- no full-width blue bars. Base
     * engine, adapters and playback are untouched.
     * Fullscreen: video frame + player background pure black so
     * letterbox bars are black, never blue.
     */
    private void polish() {
        View content = findViewById(android.R.id.content);
        // --- backdrop poster + dim gradient (pre-base detail) ---
        try {
            if (content instanceof ViewGroup) {
                ViewGroup root = (ViewGroup) content;
                if (root.getChildCount() > 0
                        && root.getChildAt(0) instanceof ViewGroup) {
                    ViewGroup page = (ViewGroup) root.getChildAt(0);
                    page.setBackgroundColor(Glass.baseColor());
                    String pic = getIntent() != null
                            ? getIntent().getStringExtra("pic") : null;
                    String slide = getIntent() != null
                            ? getIntent().getStringExtra("hgBackdrop") : null;
                    // v8.5: fullscreen backdrop must be landscape
                    // hi-res (TMDB w1280 / interface slide), never a
                    // portrait poster stretched blurry. Poster is
                    // only a dim placeholder until art lands.
                    BackdropView bgArt = new BackdropView(this);
                    bgArtView = bgArt;
                    bgArt.setAlpha(0.9f);
                    page.addView(bgArt, 0, new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
                    if (posters == null) posters = new PosterLoader(this);
                    // BackdropView decides by bitmap aspect:
                    // landscape full-bleed, portrait blurred fill +
                    // complete poster. Never giant crop.
                    String bgUrl = slide != null && !slide.isEmpty()
                            ? TmdbArt.shrinkBackdrop(slide) : pic;
                    if (bgUrl != null && !bgUrl.isEmpty()) {
                        posters.loadHero(bgUrl, true, bmp -> {
                            if (bmp != null && !isFinishing())
                                bgArt.setBitmapFor(detailBgKey(), bmp);
                        });
                    }
                    if (true) {
                        View dim = new View(this);
                        dim.setBackground(new android.graphics.drawable
                                .GradientDrawable(
                                android.graphics.drawable.GradientDrawable
                                        .Orientation.LEFT_RIGHT,
                                new int[]{Glass.themed(0xE60B1626), Glass.themed(0x990B1626), Glass.themed(0x590B1626)}));
                        page.addView(dim, 1, new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                    }
                }
            }
        } catch (Throwable ignored) {}

        // --- title / meta like home hero ---
        View name = byName("name");
        if (name instanceof TextView) {
            TextView t = (TextView) name;
            t.setTextSize(36);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); // v8.6 art-font title fallback
            t.setTextColor(Glass.themed(0xFFFFE9C4));
            t.setShadowLayer(6f, 0, 2f, Glass.themed(0xCC000000));
        }
        for (String n : new String[]{"remark", "site", "year", "area",
                "type", "director", "actor", "content"}) {
            View v = byName(n);
            if (v instanceof TextView) {
                TextView t = (TextView) v;
                t.setTextColor(Glass.themed(0xFFDCE9FA));
                t.setShadowLayer(4f, 0, 1f, Glass.themed(0xCC000000));
            }
        }
        View contentTv = byName("content");
        if (contentTv instanceof TextView)
            ((TextView) contentTv).setMaxLines(2); // v8.20.05 boss 1-2 lines, full via 简介

        // --- actions: our glass pills, Chinese labels ---
        styleAction("desc", "简介");
        styleAction("keep", "收藏");
        styleAction("change1", "当前源"); // v8.6 label = current source
        View change2 = byName("change2");
        if (change2 instanceof TextView)
            ((TextView) change2).setText("换源");
        fixDetailLayout(); // v8.7 no-overlap detail columns

        // --- video frame: black (fullscreen letterbox black) ---
        View video = byName("video");
        if (video != null) {
            video.setBackgroundColor(Glass.themed(0xFF000000));
            // v8.14 boss: preview box needs a frame matching UI:
            // rounded corners clipped + glass/blue border overlay
            final int frameR = Glass.dp(this, 18);
            video.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), frameR);
                }
            });
            video.setClipToOutline(true);
            ensurePreviewFrame();
            ViewGroup.LayoutParams lp = video.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m =
                        (ViewGroup.MarginLayoutParams) lp;
                m.leftMargin = Glass.dp(this, 48);
                m.topMargin = Glass.dp(this, 36);
                video.setLayoutParams(m);
            }
            if (video instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) video;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View c = vg.getChildAt(i);
                    if (c.getClass().getName().contains("PlayerView"))
                        c.setBackgroundColor(Glass.themed(0xFF000000));
                }
            }
        }
        View exo = byName("exo");
        if (exo != null) exo.setBackgroundColor(Glass.themed(0xFF000000));

        // --- rows: no blue bars, safe padding, section labels ---
        for (String n : new String[]{"flag", "quality", "episode",
                "array", "part", "quick"}) {
            View v = byName(n);
            if (v != null) {
                v.setBackground(null);
                v.setPadding(Glass.dp(this, 48), v.getPaddingTop(),
                        Glass.dp(this, 48), v.getPaddingBottom());
            }
        }
        addSectionLabels();
        styleRowItemsSoon();

        // --- fullscreen control bar: glass pill, our focus ---
        View control = byName("control");
        if (control != null) {
            control.setBackground(Glass.pill(this, 20));
            if (control.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) control.getLayoutParams();
                lp.leftMargin = Glass.dp(this, 48);
                lp.rightMargin = Glass.dp(this, 48);
                lp.bottomMargin = Glass.dp(this, 28);
                control.setLayoutParams(lp);
            }
            HgStyle.styleTree(this, control);
            // styleTree may have re-painted change2 text/bg; keep label
            if (change2 instanceof TextView)
                ((TextView) change2).setText("换源");
            // v8.4 player bar options: wider borders/padding
            widenControlItems(control);
        }
        View widget = byName("widget");
        if (widget != null) HgStyle.styleTree(this, widget);
        buildPlayerOverlay();
        loadEpisodePoster();
        detailOpenedAt = System.currentTimeMillis();
        showLoadingHint();
        fetchArtMeta();
        hookDescDialog();
    }


    /** v8.8 visual row order for detail focus. Returns true when
     *  the key was consumed (focus moved, or already at the end
     *  row so it must not wrap around). */
    // ---------- v8.20.04 fixed chips + own episode grid ----------
    private boolean isDescendant(View v, View root) {
        while (v != null) {
            if (v == root) return true;
            v = v.getParent() instanceof View
                    ? (View) v.getParent() : null;
        }
        return false;
    }

    private java.util.List<TextView> fixedChips() {
        java.util.List<TextView> out = new java.util.ArrayList<>();
        if (layoutToggle != null) out.add(layoutToggle);
        if (chipOrig != null) out.add(chipOrig);
        if (rangeRow != null)
            for (int i = 0; i < rangeRow.getChildCount(); i++)
                if (rangeRow.getChildAt(i) instanceof TextView)
                    out.add((TextView) rangeRow.getChildAt(i));
        return out;
    }

    private boolean handleFixedEpKeys(int raw) {
        try {
            View f = getCurrentFocus();
            if (f == null) return false;
            boolean dpad = raw == KeyEvent.KEYCODE_DPAD_LEFT
                    || raw == KeyEvent.KEYCODE_DPAD_RIGHT
                    || raw == KeyEvent.KEYCODE_DPAD_UP
                    || raw == KeyEvent.KEYCODE_DPAD_DOWN;
            if (!dpad) return false;
            if (fixedRow != null && isDescendant(f, fixedRow)) {
                java.util.List<TextView> chips = fixedChips();
                int i = chips.indexOf(f);
                if (raw == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (i > 0) chips.get(i - 1).requestFocus();
                    return true;
                }
                if (raw == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (i >= 0 && i < chips.size() - 1)
                        chips.get(i + 1).requestFocus();
                    return true;
                }
                if (raw == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!epButtons.isEmpty())
                        focusEpButton(Math.max(0,
                                Math.min(selectedEpPos,
                                        epButtons.size() - 1)));
                    return true;
                }
                // UP: 线路 row, else preview
                View t = rowFocusTarget("flag", Glass.dp(this, 240));
                if (t != null) focusRowChild("flag", t);
                else {
                    View pv = rowFocusTarget("preview", 0);
                    if (pv != null) pv.requestFocus();
                }
                return true;
            }
            if (epBox != null && isDescendant(f, epBox)
                    && f instanceof EpButton) {
                int i = epButtons.indexOf(f);
                if (i < 0) return false;
                boolean grid = verticalMode || originalMode;
                int cols = grid ? 8 : Math.max(1, epButtons.size());
                if (raw == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (i > 0) focusEpButton(i - 1);
                    return true;
                }
                if (raw == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (i < epButtons.size() - 1)
                        focusEpButton(i + 1);
                    return true;
                }
                if (raw == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (i + cols < epButtons.size())
                        focusEpButton(i + cols);
                    return true; // bottom: stay, never wrap
                }
                // UP
                if (grid && i - cols >= 0) focusEpButton(i - cols);
                else if (!fixedChips().isEmpty())
                    fixedChips().get(0).requestFocus();
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void focusEpButton(int idx) {
        if (idx < 0 || idx >= epButtons.size()) return;
        EpButton b = epButtons.get(idx);
        selectedEpPos = idx;
        b.requestFocus();
        b.requestRectangleOnScreen(new android.graphics.Rect(0, 0,
                b.getWidth(), b.getHeight()), false);
    }

    private Object adapterField(String name) {
        try {
            java.lang.reflect.Field fld = getClass().getSuperclass()
                    .getDeclaredField(name);
            fld.setAccessible(true);
            return fld.get(this);
        } catch (Throwable t) { return null; }
    }

    private java.util.List<Object> adapterItems(String name) {
        java.util.List<Object> out = new java.util.ArrayList<>();
        try {
            Object ad = adapterField(name);
            if (ad == null) return out;
            int size = (Integer) ad.getClass()
                    .getMethod("size").invoke(ad);
            for (int i = 0; i < size; i++)
                out.add(ad.getClass().getMethod("get", int.class)
                        .invoke(ad, i));
        } catch (Throwable ignored) {}
        return out;
    }

    private TextView makeFixedChip(String label,
            View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Glass.themed(0xFFFFFFFF));
        t.setBackground(HgStyle.focusBg(this));
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(click);
        uniformChip(t, 100);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Glass.dp(this, 100), Glass.dp(this, 36));
        lp.rightMargin = Glass.dp(this, 8);
        t.setLayoutParams(lp);
        return t;
    }

    /** Boss v8.20.04: four chips FIXED, never move on focus:
     *  [倒序][原始][横列][集数范围]. Own row replaces the base
     *  leanback array (which scrolled/centered the focused chip
     *  and whose 2nd item is a →/← arrow that kept reappearing
     *  as the 封面 chip after 倒序 clicks). */
    private void ensureFixedChips() {
        try {
            View array = byName("array");
            if (array != null) array.setVisibility(View.GONE);
            if (fixedRow != null && fixedRow.getParent() != null) {
                updateFixedChips();
                return;
            }
            View episode = byName("episode");
            if (episode == null
                    || !(episode.getParent() instanceof ViewGroup))
                return;
            ViewGroup box = (ViewGroup) episode.getParent();
            fixedRow = new LinearLayout(this);
            fixedRow.setTag("hg_fixed_array");
            fixedRow.setOrientation(LinearLayout.HORIZONTAL);
            fixedRow.setGravity(Gravity.CENTER_VERTICAL);
            fixedRow.setPadding(Glass.dp(this, 48), 0,
                    Glass.dp(this, 48), 0);
            chipOrig = makeFixedChip("原始", v -> {
                toggleOriginalMode();
                if (chipOrig != null) chipOrig.requestFocus();
            });
            layoutToggle = makeFixedChip("竖列", v -> {
                verticalMode = !verticalMode;
                getSharedPreferences("hg", MODE_PRIVATE).edit()
                        .putBoolean("epVertical", verticalMode).apply();
                updateFixedChips();
                refreshEpisodeGrid(true);
                if (layoutToggle != null)
                    layoutToggle.requestFocus();
            });
            // boss: no 倒序 chip; 横列 takes its place
            fixedRow.addView(layoutToggle);
            fixedRow.addView(chipOrig);
            // range chips in their own scroller: the first three
            // (and the first range) never move; only extra ranges
            // scroll inside this segment
            android.widget.HorizontalScrollView hsv =
                    new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setFocusable(false);
            rangeRow = new LinearLayout(this);
            rangeRow.setOrientation(LinearLayout.HORIZONTAL);
            hsv.addView(rangeRow);
            fixedRow.addView(hsv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            int idx = box.indexOfChild(episode);
            LinearLayout.LayoutParams flp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Glass.dp(this, 44));
            flp.topMargin = Glass.dp(this, 10);
            box.addView(fixedRow, idx, flp);
            updateFixedChips();
        } catch (Throwable ignored) {}
    }

    private void updateFixedChips() {
        try {
            if (chipOrig != null) {
                chipOrig.setText(originalMode ? "封面" : "原始");
                chipOrig.setActivated(originalMode);
            }
            if (layoutToggle != null) {
                layoutToggle.setText(verticalMode ? "横列" : "竖列");
                layoutToggle.setActivated(verticalMode);
            }
            int total = episodeTotal();
            if (fixedRow != null)
                fixedRow.setVisibility(total > 0
                        ? View.VISIBLE : View.GONE);
            if (rangeRow == null) return;
            String sig = total + "|" + revSort;
            if (sig.equals(rangeRow.getTag())) return;
            rangeRow.setTag(sig);
            rangeRow.removeAllViews();
            if (total <= 0) return;
            int segments = (total + 19) / 20;
            for (int seg = 0; seg < segments; seg++) {
                final int segment = seg;
                TextView chip = makeFixedChip(
                        rangeLabel(seg, total), v -> {
                            int target = rangeScrollIndex(segment,
                                    episodeTotal(), revSort);
                            focusEpButton(Math.max(0, Math.min(
                                    target, epButtons.size() - 1)));
                        });
                rangeRow.addView(chip);
            }
        } catch (Throwable ignored) {}
    }

    private void ensureEpisodeGrid() {
        try {
            View episode = byName("episode");
            if (episode != null) episode.setVisibility(View.GONE);
            if (epBox != null && epBox.getParent() != null) return;
            if (episode == null
                    || !(episode.getParent() instanceof ViewGroup))
                return;
            ViewGroup box = (ViewGroup) episode.getParent();
            epBox = new LinearLayout(this);
            epBox.setTag("hg_ep_box");
            epBox.setOrientation(LinearLayout.VERTICAL);
            epBox.setPadding(Glass.dp(this, 48), Glass.dp(this, 6),
                    Glass.dp(this, 48), Glass.dp(this, 16));
            int idx = box.indexOfChild(episode);
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Glass.dp(this, 14); // lower, clear of chips
            box.addView(epBox, idx + 1, lp);
        } catch (Throwable ignored) {}
    }

    private final java.util.List<String> epNumbers =
            new java.util.ArrayList<>();

    /** Own episode grid: 横列 cover = one scrolling row;
     *  竖列 cover and 原始 (both) = 8 per row, left-to-right,
     *  top-to-bottom (base leanback grid filled column-first,
     *  which swallowed even episodes). Cover size identical in
     *  横列/竖列 (100x188); 原始 chips identical to option
     *  chips (100x36). */
    private android.graphics.drawable.GradientDrawable chipBg(
            int color, int stroke, int strokeDp) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(Glass.themed(color));
        g.setCornerRadius(Glass.dp(this, 14));
        g.setStroke(Glass.dp(this, strokeDp), Glass.themed(stroke));
        return g;
    }

    /** v8.20.08 player episode label follows auto-next:
     *  read activated episode straight from adapter every
     *  overlay tick (was only set when base row restyled). */
    private void syncCurrentEpisode() {
        try {
            java.util.List<Object> items =
                    adapterItems("mEpisodeAdapter");
            int total = items.size();
            java.util.Map<String, Integer> counts =
                    new java.util.HashMap<>();
            java.util.List<String> raws =
                    new java.util.ArrayList<>();
            for (Object b : items) {
                String raw = (beanStr(b, "getDesc")
                        + beanStr(b, "getName")).trim();
                raws.add(raw);
                String parsed = episodeBadge(raw);
                if (!parsed.isEmpty())
                    counts.put(parsed, counts.containsKey(parsed)
                            ? counts.get(parsed) + 1 : 1);
            }
            for (int i = 0; i < total; i++) {
                Object b = items.get(i);
                if ("true".equals(beanStr(b, "isActivated"))
                        || beanBool(b, "isActivated")) {
                    String parsed =
                            episodeBadge(raws.get(i));
                    boolean dup = !parsed.isEmpty()
                            && counts.containsKey(parsed)
                            && counts.get(parsed) > 1;
                    String num = pickEpisodeNumber(parsed, i,
                            total, revSort, dup);
                    if (!num.isEmpty())
                        currentEpisode = epLabelOf(num);
                    maybeAutoDanmakuForEpisode();
                    if (playingEpPos != i) {
                        playingEpPos = i;
                        refreshEpisodeGrid(true);
                    }
                    return;
                }
            }
        } catch (Throwable ignored) {}
    }

    private void refreshEpisodeGrid(boolean force) {
        try {
            ensureFixedChips();
            ensureEpisodeGrid();
            if (epBox == null) return;
            java.util.List<Object> items =
                    adapterItems("mEpisodeAdapter");
            int total = items.size();
            int activated = -1;
            String first = "", last = "";
            for (int i = 0; i < total; i++) {
                Object b = items.get(i);
                if ("true".equals(beanStr(b, "isActivated"))
                        || beanBool(b, "isActivated"))
                    activated = i;
                String raw = beanStr(b, "getDesc")
                        + beanStr(b, "getName");
                if (i == 0) first = raw;
                if (i == total - 1) last = raw;
            }
            // v8.20.10 boss: 原始 animation still invisible.
            // Adapter activated flag is unreliable after mode
            // switch; fall back to currentEpisode number match.
            if (activated < 0) {
                String cur = currentEpisode == null ? ""
                        : currentEpisode.replaceAll("[^0-9]", "");
                if (!cur.isEmpty())
                    for (int i = 0; i < total; i++) {
                        String raw0 = beanStr(items.get(i),
                                "getDesc")
                                + beanStr(items.get(i), "getName");
                        if (cur.equals(episodeNumber(raw0, null))) {
                            activated = i; break;
                        }
                    }
            }
            // v8.20.11 boss photo: ep1 playing, chip showed
            // NO animation. Adapter activated + currentEpisode
            // both came up empty on his source, so activated
            // stayed -1 and no chip was ever marked playing.
            // Fallback chain: last known playing -> selected
            // -> first episode (detail auto-plays ep1).
            if (activated < 0 && total > 0) {
                if (playingEpPos >= 0 && playingEpPos < total)
                    activated = playingEpPos;
                else if (selectedEpPos >= 0
                        && selectedEpPos < total)
                    activated = selectedEpPos;
                else activated = 0;
            }
            playingEpPos = activated;
            String sig = total + "|" + activated + "|" + first
                    + "|" + last + "|" + originalMode + "|"
                    + verticalMode + "|" + revSort + "|"
                    + System.identityHashCode(episodePoster);
            if (!force && sig.equals(epGridSig)) {
                // keep eq animation painting even when grid
                // itself needs no rebuild
                for (EpButton b : epButtons)
                    if (b instanceof EpButton
                            && ((EpButton) b).playing)
                        b.invalidate();
                return;
            }
            epGridSig = sig;
            View focused = getCurrentFocus();
            int focusIdx = focused instanceof EpButton
                    ? epButtons.indexOf(focused) : -1;
            epBox.removeAllViews();
            epButtons.clear();
            epNumbers.clear();
            epBox.setVisibility(total > 0
                    ? View.VISIBLE : View.GONE);
            if (total == 0) return;
            // duplicate parsed numbers -> position wins
            java.util.Map<String, Integer> counts =
                    new java.util.HashMap<>();
            java.util.List<String> raws = new java.util.ArrayList<>();
            for (Object b : items) {
                String raw = (beanStr(b, "getDesc")
                        + beanStr(b, "getName")).trim();
                raws.add(raw);
                String parsed = episodeBadge(raw);
                if (!parsed.isEmpty())
                    counts.put(parsed, counts.containsKey(parsed)
                            ? counts.get(parsed) + 1 : 1);
            }
            boolean grid = verticalMode || originalMode;
            LinearLayout row = null;
            LinearLayout singleRow = null;
            if (!grid) {
                android.widget.HorizontalScrollView hsv =
                        new android.widget.HorizontalScrollView(this);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setFocusable(false);
                hsv.setClipToPadding(false);
                singleRow = new LinearLayout(this);
                singleRow.setOrientation(LinearLayout.HORIZONTAL);
                hsv.addView(singleRow);
                epBox.addView(hsv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            for (int i = 0; i < total; i++) {
                if (grid && i % 8 == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    epBox.addView(row,
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams
                                            .WRAP_CONTENT,
                                    ViewGroup.LayoutParams
                                            .WRAP_CONTENT));
                }
                final int pos = i;
                final Object bean = items.get(i);
                String raw = raws.get(i);
                String parsed = episodeBadge(raw);
                boolean dup = !parsed.isEmpty()
                        && counts.containsKey(parsed)
                        && counts.get(parsed) > 1;
                String num = pickEpisodeNumber(parsed, pos, total,
                        revSort, dup);
                epNumbers.add(num);
                EpButton b = new EpButton();
                b.setTag(raw);
                b.setFocusable(true);
                b.setClickable(true);
                b.setTextColor(Glass.themed(0xFFFFFFFF));
                b.setTypeface(
                        android.graphics.Typeface.DEFAULT_BOLD);
                b.setActivated(pos == activated);
                if (originalMode) {
                    // v8.20.08 activated chip gets blue border so
                    // current episode is visible even unfocused
                    android.graphics.drawable.StateListDrawable st2 =
                            new android.graphics.drawable
                                    .StateListDrawable();
                    st2.addState(new int[]{
                            android.R.attr.state_focused},
                            Glass.rowFocused(this, 14));
                    st2.addState(new int[]{
                            android.R.attr.state_activated},
                            chipBg(Glass.themed(0xCC14406E), Glass.themed(0xFF35B6FF), 2));
                    st2.addState(new int[]{},
                            chipBg(Glass.themed(0x66334A66), Glass.themed(0x33FFFFFF), 1));
                    b.setBackground(st2);
                    b.setGravity(Gravity.CENTER);
                    b.setSingleLine(true);
                    b.setEllipsize(
                            android.text.TextUtils.TruncateAt.END);
                    b.setTextSize(13);
                } else {
                    b.setShadowLayer(4f, 0, 1f, Glass.themed(0xCC000000));
                    android.graphics.drawable.StateListDrawable st =
                            new android.graphics.drawable
                                    .StateListDrawable();
                    // v8.22.04 boss: focused ep cover went
                    // transparent blank. posterFocus is a
                    // transparent frame ONLY; as the whole
                    // background it replaced episodeBg (which
                    // carries the poster bitmap). Focused =
                    // poster + theme accent border.
                    st.addState(new int[]{
                            android.R.attr.state_focused},
                            episodeBg(Glass.accent1(), 3));
                    st.addState(new int[]{
                            android.R.attr.state_activated},
                            episodeBg(Glass.themed(0xFF4FC3F7), 2));
                    st.addState(new int[]{},
                            episodeBg(Glass.themed(0x33FFFFFF), 1));
                    b.setBackground(st);
                    b.setSingleLine(false);
                    b.setEllipsize(
                            android.text.TextUtils.TruncateAt.END);
                }
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(
                                Glass.dp(this, 100),
                                Glass.dp(this,
                                        originalMode ? 36 : 188));
                lp.rightMargin = Glass.dp(this, 8);
                lp.bottomMargin = Glass.dp(this, 8);
                b.setLayoutParams(lp);
                b.setOnFocusChangeListener((v, has) -> {
                    if (has) {
                        selectedEpPos = pos;
                        if (pos < epNumbers.size())
                            dmDetailPrefetchSoon(
                                    epNumbers.get(pos));
                    }
                    for (EpButton other : epButtons)
                        syncCustomEpLabel(other);
                });
                b.setOnClickListener(v -> {
                    showPreviewPoster(true);
                    selectedEpPos = pos;
                    playingEpPos = pos;
                    try {
                        java.lang.reflect.Method m = getClass()
                                .getSuperclass().getDeclaredMethod(
                                        "setEpisodeActivated",
                                        bean.getClass());
                        m.setAccessible(true);
                        m.invoke(this, bean);
                    } catch (Throwable ignored) {}
                    epGridSig = "";
                    main.postDelayed(
                            () -> refreshEpisodeGrid(true), 300);
                });
                epButtons.add(b);
                (grid ? row : singleRow).addView(b);
            }
            // v8.20.08 animation on the playing card itself,
            // both cover and 原始; also keep player episode
            // label in sync (auto-next changes activated)
            for (int i = 0; i < epButtons.size(); i++) {
                if (epButtons.get(i) instanceof EpButton)
                    ((EpButton) epButtons.get(i))
                            .setPlaying(i == activated,
                                    originalMode);
            }
            for (EpButton b : epButtons) syncCustomEpLabel(b);
            if (activated >= 0
                    && activated < epNumbers.size()) {
                String n = epNumbers.get(activated);
                if (!n.isEmpty()) {
                    currentEpisode = epLabelOf(n);
                    dmDetailPrefetchSoon(n);
                }
            }
            if (focusIdx >= 0 && focusIdx < epButtons.size())
                focusEpButton(focusIdx);
        } catch (Throwable ignored) {}
    }

    private boolean beanBool(Object bean, String method) {
        try {
            Object v = bean.getClass().getMethod(method).invoke(bean);
            return v instanceof Boolean && (Boolean) v;
        } catch (Throwable t) { return false; }
    }

    private void syncCustomEpLabel(EpButton b) {
        try {
            int pos = epButtons.indexOf(b);
            if (pos < 0) return;
            String raw = b.getTag() instanceof String
                    ? (String) b.getTag() : "";
            String num = pos < epNumbers.size()
                    ? epNumbers.get(pos) : "";
            boolean focused = b.isFocused();
            if (originalMode) {
                // uniform chip; focused shows full original name
                // (marquee), unfocused just 第N集
                boolean playingChip0 = b instanceof EpButton
                        && ((EpButton) b).playing;
                // v8.20.13: playing chip label is short 第N集
                // so capsule+label fit the 100dp chip (raw
                // filename was cut to "1.9GE" in boss photo)
                String shown = playingChip0 && !num.isEmpty()
                        ? epLabelOf(num)
                        : focused ? raw
                        : (num.isEmpty() ? raw : epLabelOf(num));
                b.setGravity(Gravity.CENTER);
                b.setTextSize(13);
                b.setEllipsize(focused
                        ? android.text.TextUtils.TruncateAt.MARQUEE
                        : android.text.TextUtils.TruncateAt.END);
                b.setMarqueeRepeatLimit(-1);
                b.setSelected(focused);
                boolean playingChip = b instanceof EpButton
                        && ((EpButton) b).playing;
                b.setPadding(Glass.dp(this,
                        playingChip ? 66 : 6), 0,
                        Glass.dp(this, 6), 0);
                // v8.20.12 boss: no music symbol; original chip
                // carries the SAME 3-bar + 正在播放 capsule as
                // cover mode (drawn in EpButton.onDraw), label
                // just shifts right to clear it.
                b.setTextColor(Glass.themed(0xFFFFFFFF));
                if (playingChip) {
                    b.setTextSize(11);
                    b.invalidate();
                }
                if (!shown.equals(String.valueOf(b.getText())))
                    b.setText(shown);
            } else {
                String full = raw.trim();
                if (focused && (full.isEmpty() || full.equals(num)
                        || full.matches("第\\s*\\d+\\s*[集话期]")))
                    full = dramaTitle() + (num.isEmpty()
                            ? "" : " " + epLabelOf(num));
                String shown = focused ? full : num;
                b.setGravity(focused
                        ? Gravity.START | Gravity.BOTTOM
                        : Gravity.END | Gravity.BOTTOM);
                b.setMaxLines(focused ? 2 : 1);
                b.setTextSize(focused ? 13 : 16);
                b.setPadding(Glass.dp(this, focused ? 4 : 8),
                        Glass.dp(this, 8),
                        Glass.dp(this, focused ? 4 : 10),
                        Glass.dp(this, focused ? 4 : 58));
                if (!shown.equals(String.valueOf(b.getText())))
                    b.setText(shown);
            }
        } catch (Throwable ignored) {}
    }

    // ---------- v8.20.05 更多源 popup (compact) ----------
    // Boss: fig2 popup too big; reference fig3 compact layout
    // (source-name chips on top, covers below) but NOT a copy:
    // our glass panel, blue focus, art-font title. Clicking a
    // source chip filters the covers to that source; clicking
    // a cover switches to it.
    private void showQuickPopup() {
        try {
            if (quickDialog != null && quickDialog.isShowing()) {
                updateQuickPopup();
                return;
            }
            quickFilterSite = "";
            quickChipSites.clear(); quickCardKeys.clear();
            quickAllCards.clear(); quickLastRow = null;
            quickLastRowCount = 0; quickLastUpdateAt = 0;
            quickLastItemCount = -1;
            quickSwitching = false;
            quickDialog = new android.app.Dialog(this);
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(Glass.dp(this, 24), Glass.dp(this, 18),
                    Glass.dp(this, 24), Glass.dp(this, 14));
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.TL_BR,
                            new int[]{Glass.themed(0xF21B2A44), Glass.themed(0xF20B1626)});
            bg.setCornerRadius(Glass.dp(this, 20));
            bg.setStroke(Glass.dp(this, 1), Glass.themed(0x664FC3F7));
            panel.setBackground(bg);
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(this);
            title.setText("更多源 · " + dramaTitle());
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setTextSize(22);
            title.setTextColor(Glass.themed(0xFFFFE9C4));
            title.setSingleLine(true);
            title.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            head.addView(title, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            quickStatus = new TextView(this);
            quickStatus.setTextSize(13);
            quickStatus.setTextColor(Glass.themed(0xFFB9CBE4));
            head.addView(quickStatus);
            panel.addView(head, new LinearLayout.LayoutParams(
                    Glass.dp(this, 688),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            // source-name chips row (top, horizontally scrollable)
            android.widget.HorizontalScrollView chipScroll =
                    new android.widget.HorizontalScrollView(this);
            chipScroll.setHorizontalScrollBarEnabled(false);
            quickChipsBox = new LinearLayout(this);
            quickChipsBox.setOrientation(LinearLayout.HORIZONTAL);
            quickChipsBox.setPadding(0, Glass.dp(this, 10), 0,
                    Glass.dp(this, 10));
            chipScroll.addView(quickChipsBox);
            panel.addView(chipScroll, new LinearLayout.LayoutParams(
                    Glass.dp(this, 688), Glass.dp(this, 56)));
            android.widget.ScrollView scroll =
                    new android.widget.ScrollView(this);
            scroll.setVerticalScrollBarEnabled(false);
            quickGridBox = new LinearLayout(this);
            quickGridBox.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(quickGridBox);
            panel.addView(scroll, new LinearLayout.LayoutParams(
                    Glass.dp(this, 688), Glass.dp(this, 292)));
            TextView hint = new TextView(this);
            hint.setText("点源名称看该源封面 · 点封面切换 · 按返回关闭");
            hint.setTextSize(12);
            hint.setTextColor(Glass.themed(0xFF8FA8C4));
            hint.setGravity(Gravity.END);
            hint.setPadding(0, Glass.dp(this, 8), 0, 0);
            panel.addView(hint);
            quickDialog.setContentView(panel);
            if (quickDialog.getWindow() != null) {
                quickDialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(
                                Glass.themed(0x00000000)));
                quickDialog.getWindow().setDimAmount(0.55f);
            }
            quickDialog.setOnDismissListener(d -> {
                quickPopupWanted = false;
                if (quickSwitching || isFinishing()) return;
                main.postDelayed(() -> {
                    try {
                        if (isFinishing()) return;
                        View change = byName("change1");
                        if (change != null) change.requestFocus();
                    } catch (Throwable ignored) {}
                }, 80);
            });
            quickDialog.show();
            updateQuickPopup();
        } catch (Throwable ignored) {}
    }

    private void pollQuickPopup(int attempt) {
        if (attempt > 30) return;
        main.postDelayed(() -> {
            try {
                if (isFinishing() || !quickPopupWanted) return;
                updateQuickPopup();
                if (attempt < 30) pollQuickPopup(attempt + 1);
            } catch (Throwable ignored) {}
        }, 1000);
    }

    private void layoutQuickCards() {
        // Filter change only: move EXISTING card views into rows
        // (no recreate, no poster reload). Focus is on the chip
        // at this moment, so moving cards cannot steal it.
        if (quickGridBox == null) return;
        quickGridBox.removeAllViews();
        quickLastRow = null; quickLastRowCount = 0;
        for (View card : quickAllCards) {
            String site = String.valueOf(card.getTag());
            boolean show = quickFilterSite.isEmpty()
                    || quickFilterSite.equals(site);
            card.setVisibility(show ? View.VISIBLE : View.GONE);
            if (!show) continue;
            if (quickLastRow == null || quickLastRowCount >= 5) {
                quickLastRow = new LinearLayout(this);
                quickLastRow.setOrientation(LinearLayout.HORIZONTAL);
                quickGridBox.addView(quickLastRow);
                quickLastRowCount = 0;
            }
            if (card.getParent() instanceof ViewGroup)
                ((ViewGroup) card.getParent()).removeView(card);
            quickLastRow.addView(card);
            quickLastRowCount++;
        }
    }

    private void updateQuickPopup() {
        try {
            if (quickGridBox == null || quickSwitching) return;
            if (quickDialog == null || !quickDialog.isShowing())
                return;
            long now = System.currentTimeMillis();
            if (now - quickLastUpdateAt < 700) return;
            quickLastUpdateAt = now;
            java.util.List<Object> items =
                    adapterItems("mQuickAdapter");
            // v8.21.10 no count change -> no work: 400ms tick
            // re-walking items + poster loads while spiders ran
            // froze/flashed the popup on 32-bit TV.
            if (items.size() == quickLastItemCount
                    && !items.isEmpty()) return;
            quickLastItemCount = items.size();
            if (quickStatus != null)
                quickStatus.setText(items.isEmpty()
                        ? "正在搜索…"
                        : "找到 " + items.size() + " 个源");
            if (items.isEmpty()) return;
            // --- append new source chips only, never rebuild ---
            if (quickChipsBox != null) {
                java.util.List<String> want =
                        new java.util.ArrayList<>();
                want.add("");
                for (Object b : items) {
                    String site = beanStr(b, "getSiteName");
                    if (!site.isEmpty() && !want.contains(site))
                        want.add(site);
                }
                for (String site : want) {
                    if (quickChipSites.contains(site)) continue;
                    quickChipSites.add(site);
                    TextView chip = new TextView(this);
                    chip.setText(site.isEmpty() ? "全部" : site);
                    chip.setTag(site);
                    chip.setTextColor(Glass.themed(0xFFFFFFFF));
                    chip.setBackground(HgStyle.focusBg(this));
                    chip.setFocusable(true);
                    chip.setClickable(true);
                    uniformChip(chip, 96);
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    Glass.dp(this, 36));
                    lp.rightMargin = Glass.dp(this, 8);
                    chip.setLayoutParams(lp);
                    final String fsite = site;
                    chip.setOnClickListener(v -> {
                        quickFilterSite = fsite;
                        for (int i = 0;
                                i < quickChipsBox.getChildCount(); i++)
                            quickChipsBox.getChildAt(i).setSelected(
                                    fsite.equals(String.valueOf(
                                        quickChipsBox.getChildAt(i)
                                                .getTag())));
                        layoutQuickCards();
                        v.requestFocus(); // same view, stays put
                    });
                    quickChipsBox.addView(chip);
                }
                for (int i = 0; i < quickChipsBox.getChildCount(); i++)
                    quickChipsBox.getChildAt(i).setSelected(
                            quickFilterSite.equals(String.valueOf(
                                    quickChipsBox.getChildAt(i)
                                            .getTag())));
            }
            // --- append new cards only, max 15 per pass ---
            if (posters == null) posters = new PosterLoader(this);
            String fallback = getIntent() != null
                    ? getIntent().getStringExtra("pic") : "";
            int added = 0;
            java.util.Map<String,Integer> seen =
                    new java.util.HashMap<>();
            for (Object bean : items) {
                if (quickAllCards.size() >= 60) break;
                String site = beanStr(bean, "getSiteName");
                String vod = beanStr(bean, "getName");
                String pic = beanStr(bean, "getPic");
                String remark = beanStr(bean, "getRemarks");
                String base = site + "|" + vod + "|" + pic
                        + "|" + remark;
                int occ = seen.containsKey(base)
                        ? seen.get(base) + 1 : 0;
                seen.put(base, occ);
                String key = base + "#" + occ;
                if (quickCardKeys.containsKey(key)) continue;
                if (added >= 8) break;
                quickCardKeys.put(key, 1);
                added++;
                LinearLayout card = new LinearLayout(this);
                card.setTag(site);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                card.setPadding(Glass.dp(this, 8),
                        Glass.dp(this, 8), Glass.dp(this, 8),
                        Glass.dp(this, 8));
                card.setBackground(HgStyle.focusBg(this));
                card.setFocusable(true);
                card.setClickable(true);
                LinearLayout.LayoutParams clp =
                        new LinearLayout.LayoutParams(
                                Glass.dp(this, 128),
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = Glass.dp(this, 8);
                clp.bottomMargin = Glass.dp(this, 8);
                card.setLayoutParams(clp);
                ImageView cover = new ImageView(this);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cover.setBackgroundColor(Glass.themed(0x14FFFFFF)); // v8.21.11 transparent placeholder
                // v8.20.08 subtle thin cover border
                android.graphics.drawable.GradientDrawable cb =
                        new android.graphics.drawable
                                .GradientDrawable();
                cb.setColor(Glass.themed(0x00000000));
                cb.setCornerRadius(Glass.dp(this, 10));
                cb.setStroke(Math.max(1, Glass.dp(this, 1)),
                        Glass.themed(0x40FFFFFF));
                cover.setForeground(cb);
                card.addView(cover, new LinearLayout.LayoutParams(
                        Glass.dp(this, 104), Glass.dp(this, 138)));
                String url = !pic.isEmpty() ? pic : fallback;
                if (url != null && !url.isEmpty())
                    posters.load(cover, url, fallback);
                else if (episodePoster != null
                        && !episodePoster.isRecycled())
                    cover.setImageBitmap(episodePoster);
                TextView nameTv = new TextView(this);
                nameTv.setText(vod);
                nameTv.setTextSize(12);
                nameTv.setTextColor(Glass.themed(0xFFDCE9FA));
                nameTv.setGravity(Gravity.CENTER);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(
                        android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.topMargin = Glass.dp(this, 5);
                card.addView(nameTv, nlp);
                TextView subTv = new TextView(this);
                subTv.setText(remark.isEmpty() ? site
                        : site + " · " + remark);
                subTv.setTextSize(11);
                subTv.setTextColor(Glass.themed(0xFF8FA8C4));
                subTv.setGravity(Gravity.CENTER);
                subTv.setSingleLine(true);
                subTv.setEllipsize(
                        android.text.TextUtils.TruncateAt.END);
                card.addView(subTv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                final Object fbean = bean;
                final String fsite2 = site;
                card.setOnClickListener(v -> {
                    if (quickSwitching) return;
                    quickSwitching = true;
                    quickPopupWanted = false;
                    try {
                        showTip("正在切换到 " + fsite2);
                        if (quickDialog != null)
                            quickDialog.dismiss();
                    } catch (Throwable ignored) {}
                    main.postDelayed(() -> {
                        try {
                            if (isFinishing()) return;
                            java.lang.reflect.Method m = getClass()
                                    .getSuperclass()
                                    .getDeclaredMethod("setSearch",
                                            fbean.getClass());
                            m.setAccessible(true);
                            m.invoke(this, fbean);
                            epGridSig = "";
                        } catch (Throwable ignored) {
                        } finally { quickSwitching = false; }
                    }, 150);
                });
                quickAllCards.add(card);
                boolean show = quickFilterSite.isEmpty()
                        || quickFilterSite.equals(site);
                card.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) {
                    if (quickLastRow == null
                            || quickLastRowCount >= 5) {
                        quickLastRow = new LinearLayout(this);
                        quickLastRow.setOrientation(
                                LinearLayout.HORIZONTAL);
                        quickGridBox.addView(quickLastRow);
                        quickLastRowCount = 0;
                    }
                    quickLastRow.addView(card);
                    quickLastRowCount++;
                }
            }
            if (added >= 8 && quickPopupWanted)
                main.postDelayed(() -> {
                    quickLastUpdateAt = 0;
                    updateQuickPopup();
                }, 400);
        } catch (Throwable ignored) {}
    }

    private boolean moveDetailFocus(boolean down) {
        try {
            View video = byName("video");
            if (video != null && video.getWidth() > Glass.dp(this, 700))
                return false; // fullscreen: base handles
            // v8.14 boss DOWN no response: control view stays
            // VISIBLE inside the small preview even when its bar
            // is not shown, so the old control-visible bail-out
            // handed keys to base focus search, which swallowed
            // DOWN at the episode grid. Detail = small video:
            // always walk rows ourselves here.
            View focused = getCurrentFocus();
            // v8.10: part (keyword split chips) is hidden; it
            // read as a 更多源 text list and stole focus steps
            // v8.16 boss: UP goes directly to preview box;
            // preview RIGHT -> 简介 (dispatch), DOWN -> 线路
            String[] rows = {"preview", "buttons", "flag", "quality",
                    "array", "episode"};
            int cur = -1;
            View v = focused; // may be null: handled below
            if (focused != null && fixedRow != null
                    && isDescendant(focused, fixedRow)) cur = 4;
            if (focused != null && epBox != null
                    && isDescendant(focused, epBox)) cur = 5;
            while (v != null && cur < 0) {
                int id = v.getId();
                if (id == idOf("video") && v == focused) cur = 0;
                else if (id == idOf("desc") || id == idOf("keep")
                        || id == idOf("change1")) cur = 1;
                else for (int i = 2; i < rows.length; i++)
                    if (id == idOf(rows[i])) { cur = i; break; }
                v = v.getParent() instanceof View
                        ? (View) v.getParent() : null;
            }
            int[] loc = new int[2];
            int centerX = Glass.dp(this, 240);
            if (focused != null) {
                focused.getLocationOnScreen(loc);
                centerX = loc[0] + focused.getWidth() / 2;
            }
            if (cur < 0) {
                // v8.14 focus lost / on preview: DOWN lands on
                // first usable row, UP on last, never dead key
                for (int k = 0; k < rows.length; k++) {
                    int i = down ? k : rows.length - 1 - k;
                    View target = rowFocusTarget(rows[i], centerX);
                    if (target != null) {
                        focusRowChild(rows[i], target);
                        return true;
                    }
                    if (rowHasItems(rows[i])
                            && scrollToRowSoon(rows[i])) return true;
                }
                return true;
            }
            // v8.16: UP from buttons/线路 directly to preview;
            // DOWN from preview to 线路 (buttons are right side)
            if (!down && (cur == 1 || cur == 2)) {
                View pv = rowFocusTarget("preview", centerX);
                if (pv != null) { focusRowChild("preview", pv); return true; }
            }
            if (down && cur == 0) {
                View t = rowFocusTarget("flag", centerX);
                if (t == null) t = rowFocusTarget("array", centerX);
                if (t == null) t = rowFocusTarget("episode", centerX);
                if (t != null) {
                    focusRowChild(t == byName("flag") ? "flag"
                            : focusedInRow("array") ? "array" : "episode", t);
                    return true;
                }
                return true;
            }
            if (!down && cur == 0) return true; // preview is top
            for (int i = cur + (down ? 1 : -1);
                    i >= 0 && i < rows.length; i += down ? 1 : -1) {
                View target = rowFocusTarget(rows[i], centerX);
                if (target != null) {
                    focusRowChild(rows[i], target);
                    return true;
                }
                // row exists below fold, children not laid out yet
                if (rowHasItems(rows[i])
                        && scrollToRowSoon(rows[i])) return true;
            }
            // v8.11 boss: DOWN at episode row did nothing.
            // 更多源 row may exist below the fold / not yet laid
            // out (no focusable children yet), or page simply
            // needs scrolling. Scroll toward it and focus when
            // it appears; only swallow when truly at page end.
            if (scrollDetailPage(down, focused)) return true;
            return true; // end row: swallow, never wrap
        } catch (Throwable t) {
            return false;
        }
    }

    /** v8.11 scroll detail page one step; if 更多源 row exists
     *  below, scroll it into view and focus its first card. */
    private boolean scrollDetailPage(boolean down, View focused) {
        try {
            if (down) {
                View quick = byName("quick");
                int count = 0;
                if (quick instanceof androidx.recyclerview.widget.RecyclerView
                        && ((androidx.recyclerview.widget.RecyclerView) quick)
                                .getAdapter() != null)
                    count = ((androidx.recyclerview.widget.RecyclerView) quick)
                            .getAdapter().getItemCount();
                if (quick != null && count > 0
                        && quick.getVisibility() == View.VISIBLE) {
                    quickFocusDone = false;
                    scrollToQuickSoon();
                    return true;
                }
            }
            View p = focused;
            while (p != null && !(p instanceof android.widget.ScrollView)
                    && !p.getClass().getName().contains("NestedScrollView"))
                p = p.getParent() instanceof View ? (View) p.getParent() : null;
            if (p == null) {
                // search whole tree for the detail scroller
                p = findScroller(findViewById(android.R.id.content));
            }
            // v8.14: only claim the key if page can really move;
            // old code smooth-scrolled at page end and swallowed
            // DOWN with nothing visible happening (boss photo:
            // focus on episode cover, DOWN dead)
            if (p != null && p.canScrollVertically(down ? 1 : -1)) {
                if (p instanceof android.widget.ScrollView) {
                    ((android.widget.ScrollView) p).smoothScrollBy(
                            0, (down ? 1 : -1) * Glass.dp(this, 320));
                    return true;
                }
                try {
                    p.getClass().getMethod("smoothScrollBy", int.class, int.class)
                            .invoke(p, 0, (down ? 1 : -1) * Glass.dp(this, 320));
                    return true;
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private View findScroller(View v) {
        if (v == null) return null;
        if (v instanceof android.widget.ScrollView
                || v.getClass().getName().contains("NestedScrollView"))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findScroller(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private int idOf(String name) {
        return getResources().getIdentifier(name, "id",
                getPackageName());
    }

    /** First usable focus target in a row: visible, focusable,
     *  closest to the current focus x. Null when row hidden/empty. */
    private View rowFocusTarget(String row, int centerX) {
        if ("preview".equals(row)) {
            View video = byName("video");
            if (video == null || video.getVisibility() != View.VISIBLE)
                return null;
            video.setFocusable(true);
            return video;
        }
        if ("buttons".equals(row)) {
            View best = null;
            int bestD = Integer.MAX_VALUE;
            for (String n : new String[]{"desc", "keep", "change1"}) {
                View b = byName(n);
                if (b == null || b.getVisibility() != View.VISIBLE)
                    continue;
                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                int d = Math.abs(loc[0] + b.getWidth() / 2 - centerX);
                if (d < bestD) { bestD = d; best = b; }
            }
            return best;
        }
        if ("array".equals(row)) {
            java.util.List<TextView> chips = fixedChips();
            if (chips.isEmpty()) return null;
            View bestChip = chips.get(0); int bestChipD = Integer.MAX_VALUE;
            for (TextView c : chips) {
                int[] loc = new int[2]; c.getLocationOnScreen(loc);
                int d = Math.abs(loc[0] + c.getWidth() / 2 - centerX);
                if (d < bestChipD) { bestChipD = d; bestChip = c; }
            }
            return bestChip;
        }
        if ("episode".equals(row)) {
            if (epButtons.isEmpty()) return null;
            int idx = selectedEpPos >= 0
                    && selectedEpPos < epButtons.size()
                    ? selectedEpPos : 0;
            return epButtons.get(idx);
        }
        View rv = byName(row);
        if (rv == null || rv.getVisibility() != View.VISIBLE
                || !(rv instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) rv;
        View best = null;
        int bestD = Integer.MAX_VALUE;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            // v8.11: 更多源 cover cards may not be focusable yet
            if (!c.isFocusable()) c.setFocusable(true);
            int[] loc = new int[2];
            c.getLocationOnScreen(loc);
            int d = Math.abs(loc[0] + c.getWidth() / 2 - centerX);
            if (d < bestD) { bestD = d; best = c; }
        }
        return best;
    }

    private boolean focusedInRow(String... rows) {
        View f = getCurrentFocus();
        while (f != null) {
            for (String r : rows) if (f.getId() == idOf(r)) return true;
            f = f.getParent() instanceof View
                    ? (View) f.getParent() : null;
        }
        return false;
    }

    /** Focus a grid child through the grid itself so its
     *  selected position and the real focus stay in sync
     *  (plain requestFocus on a recycled child got overridden
     *  by the grid, which looked like focus jumping). */
    private boolean rowHasItems(String row) {
        try {
            View rv = byName(row);
            if (rv == null || rv.getVisibility() != View.VISIBLE)
                return false;
            if (rv instanceof androidx.recyclerview.widget.RecyclerView) {
                androidx.recyclerview.widget.RecyclerView.Adapter ad =
                        ((androidx.recyclerview.widget.RecyclerView) rv)
                                .getAdapter();
                return ad != null && ad.getItemCount() > 0;
            }
            return rv instanceof ViewGroup
                    && ((ViewGroup) rv).getChildCount() > 0;
        } catch (Throwable t) { return false; }
    }

    /** Scroll row into view, then focus its first child once laid out. */
    private boolean scrollToRowSoon(final String row) {
        try {
            View rv = byName(row);
            if (rv == null) return false;
            rv.requestRectangleOnScreen(new android.graphics.Rect(
                    0, 0, Math.max(1, rv.getWidth()),
                    Math.max(1, Glass.dp(this, 200))), false);
            for (long d : new long[]{120, 350, 700}) {
                main.postDelayed(() -> {
                    try {
                        if (isFinishing() || focusedInRow(row)) return;
                        View t = rowFocusTarget(row, Glass.dp(this, 240));
                        if (t != null) focusRowChild(row, t);
                    } catch (Throwable ignored) {}
                }, d);
            }
            return true;
        } catch (Throwable t) { return false; }
    }

    private void focusRowChild(String row, View target) {
        if ("preview".equals(row) || "array".equals(row)
                || "episode".equals(row)) {
            try {
                target.setFocusable(true);
                target.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0,
                                Math.max(1, target.getWidth()),
                                Math.max(1, target.getHeight())), false);
                target.requestFocus();
            } catch (Throwable ignored) {}
            return;
        }
        // v8.14 ROOT CAUSE boss DOWN dead: setSelectedPositionSmooth
        // only moves the grid's selected position; when the grid
        // itself is not focused, real focus stays on the old row,
        // so DOWN looked like nothing happened, forever. Take
        // focus for real: grid + child, re-assert after layout.
        try {
            View rv = byName(row);
            target.setFocusable(true);
            if (rv != null) {
                rv.setFocusable(true);
                rv.requestRectangleOnScreen(new android.graphics.Rect(
                        0, 0, Math.max(1, rv.getWidth()),
                        Math.max(1, rv.getHeight())), false);
            }
            if (rv instanceof androidx.leanback.widget
                    .HorizontalGridView) {
                int pos = ((androidx.recyclerview.widget
                        .RecyclerView) rv)
                        .getChildAdapterPosition(target);
                if (pos >= 0)
                    ((androidx.leanback.widget.HorizontalGridView) rv)
                            .setSelectedPositionSmooth(pos);
            }
            if (rv != null) rv.requestFocus();
            target.requestFocus();
            final View t = target;
            main.postDelayed(() -> {
                try {
                    if (!isFinishing() && getCurrentFocus() != t
                            && t.getVisibility() == View.VISIBLE)
                        t.requestFocus();
                } catch (Throwable ignored) {}
            }, 90);
        } catch (Throwable ignored) {
            try { target.requestFocus(); } catch (Throwable ignored2) {}
        }
    }

    /** v8.14 preview frame: glass/blue rounded border matching
     *  pills/poster focus (thin blue + soft glow + white hairline),
     *  detail only; hidden in fullscreen. Non-focusable overlay. */
    private void ensurePreviewFrame() {
        // v8.21.35 boss: no cyan/blue border on player preview.
        if (previewFrame != null) previewFrame.setVisibility(View.GONE);
        return;
    }
    private void ensurePreviewFrameUnused() {
        try {
            View video = byName("video");
            if (!(video instanceof ViewGroup)) return;
            if (previewFrame != null
                    && previewFrame.getParent() == video) return;
            previewFrame = new View(this);
            int r = Glass.dp(this, 18);
            android.graphics.drawable.GradientDrawable glow =
                    new android.graphics.drawable.GradientDrawable();
            glow.setColor(Glass.themed(0x00000000));
            glow.setCornerRadius(r);
            glow.setStroke(Math.max(2, Glass.dp(this, 3)), Glass.themed(0x592196F3));
            android.graphics.drawable.GradientDrawable body =
                    new android.graphics.drawable.GradientDrawable();
            body.setColor(Glass.themed(0x00000000));
            body.setCornerRadius(r);
            body.setStroke(Math.max(1, Glass.dp(this, 1.5f)), Glass.themed(0xCC64B5F6));
            android.graphics.drawable.GradientDrawable hair =
                    new android.graphics.drawable.GradientDrawable();
            hair.setColor(Glass.themed(0x00000000));
            hair.setCornerRadius(r);
            hair.setStroke(Math.max(1, Glass.dp(this, 1)), Glass.themed(0x40FFFFFF));
            android.graphics.drawable.LayerDrawable layers =
                    new android.graphics.drawable.LayerDrawable(
                            new android.graphics.drawable.Drawable[]{
                                    glow, body, hair});
            layers.setLayerInset(1, Glass.dp(this, 2), Glass.dp(this, 2),
                    Glass.dp(this, 2), Glass.dp(this, 2));
            layers.setLayerInset(2, Glass.dp(this, 4), Glass.dp(this, 4),
                    Glass.dp(this, 4), Glass.dp(this, 4));
            previewFrame.setBackground(layers);
            previewFrame.setFocusable(false);
            previewFrame.setClickable(false);
            ((ViewGroup) video).addView(previewFrame,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
            previewFrame.bringToFront();
        } catch (Throwable ignored) {}
    }

    private void syncPreviewFrame() {
        try {
            ensurePreviewFrame();
            if (previewFrame == null) return;
            View video = byName("video");
            boolean fullscreen = video != null
                    && video.getWidth() > Glass.dp(this, 700);
            previewFrame.setVisibility(
                    fullscreen ? View.GONE : View.VISIBLE);
            if (!fullscreen) previewFrame.bringToFront();
        } catch (Throwable ignored) {}
    }

    /** v8.8 episode range label: always ascending 20-segments
     *  (1-20, 21-24), even in 倒序 (base gave 21-2, 1-1). */
    static String rangeLabel(int segment, int total) {
        int from = segment * 20 + 1;
        int to = Math.min(from + 19, total);
        return from + "-" + to;
    }

    /** Episode index a range segment scrolls to in display order. */
    static int rangeScrollIndex(int segment, int total,
            boolean reversed) {
        if (!reversed) return segment * 20;
        // segment 1-20 sits at the tail when reversed; its first
        // displayed episode is ep20 (or total) -> index total-20
        return Math.max(0, total - (segment + 1) * 20);
    }

    private int episodeTotal() {
        View ep = byName("episode");
        if (ep instanceof androidx.recyclerview.widget.RecyclerView) {
            androidx.recyclerview.widget.RecyclerView.Adapter ad =
                    ((androidx.recyclerview.widget.RecyclerView) ep)
                            .getAdapter();
            if (ad != null) return ad.getItemCount();
        }
        return 0;
    }

    /** Detect reversed episode order from visible episode numbers
     *  (initial state may come from persisted history). */
    private void detectRevSort() {
        if (revSortKnown) return;
        try {
            // history flag is authoritative when present
            Object hist = adapterField("mHistory");
            if (hist != null) {
                revSort = beanBool(hist, "isRevSort");
                revSortKnown = true;
                return;
            }
            java.util.List<Object> items =
                    adapterItems("mEpisodeAdapter");
            if (items.size() >= 2) {
                int first = lastInt(beanStr(items.get(0), "getName"));
                int second = lastInt(beanStr(items.get(1), "getName"));
                if (first >= 0 && second >= 0 && first != second) {
                    revSort = first > second;
                    revSortKnown = true;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static int lastInt(String t) {
        if (t == null) return -1;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)").matcher(t);
        int last = -1;
        while (m.find()) {
            try { last = Integer.parseInt(m.group(1)); }
            catch (Throwable ignored) {}
        }
        return last;
    }

    /** v8.8 range selection scrolls to the labelled segment in
     *  display order (base listener assumed forward order). */
    private void hookArrayRangeListener() {
        if (arrayListenerHooked) return;
        try {
            View array = byName("array");
            if (!(array instanceof androidx.leanback.widget
                    .HorizontalGridView)) return;
            Object lm = ((androidx.recyclerview.widget.RecyclerView)
                    array).getLayoutManager();
            if (lm != null) {
                java.lang.reflect.Field fld = lm.getClass()
                        .getDeclaredField(
                                "mChildViewHolderSelectedListeners");
                fld.setAccessible(true);
                Object list = fld.get(lm);
                if (list instanceof java.util.List)
                    ((java.util.List<?>) list).clear();
            }
            ((androidx.leanback.widget.HorizontalGridView) array)
                    .addOnChildViewHolderSelectedListener(
                    new androidx.leanback.widget
                            .OnChildViewHolderSelectedListener() {
                        @Override public void onChildViewHolderSelected(
                                @androidx.annotation.NonNull
                                androidx.recyclerview.widget.RecyclerView
                                        parent,
                                @androidx.annotation.Nullable
                                androidx.recyclerview.widget.RecyclerView
                                        .ViewHolder child,
                                int position, int subposition) {
                            int total = episodeTotal();
                            if (total > 20 && position > 1) {
                                View ep = byName("episode");
                                if (ep instanceof androidx.leanback
                                        .widget.HorizontalGridView)
                                    ((androidx.leanback.widget
                                            .HorizontalGridView) ep)
                                            .setSelectedPosition(
                                                    rangeScrollIndex(
                                                            position - 2,
                                                            total,
                                                            revSort));
                            }
                        }
                    });
            arrayListenerHooked = true;
        } catch (Throwable ignored) {}
    }

    private void ensureLayoutToggle() {
        ensureFixedChips();
        ensureEpisodeGrid();
    }

    private void applyEpisodeLayout() {
        updateFixedChips();
        refreshEpisodeGrid(true);
    }

    private void moveArrayPartAboveEpisode() {
        // v8.20.04: fixed chips + own grid sit above base
        // episode (hidden); inline quick row hidden (popup).
        ensureFixedChips();
        ensureEpisodeGrid();
        View quick = byName("quick");
        if (quick != null) quick.setVisibility(View.GONE);
        hidePartRow();
    }

    private void scrollToQuickSoon() {
        // popup replaces inline row; nothing to scroll
        if (quickPopupWanted) updateQuickPopup();
    }

    /** v8.6 change button shows current source, click switches
     *  (base onChange searches other sources -> cover cards). */
    private void updateChangeLabel() {
        View change1 = byName("change1");
        if (!(change1 instanceof TextView)) return;
        String site = "";
        try {
            String key = getIntent() != null ? getIntent().getStringExtra("key") : "";
            Object cfg = Class.forName("com.fongmi.android.tv.api.config.VodConfig")
                    .getMethod("get").invoke(null);
            Object st = cfg.getClass().getMethod("getSite", String.class).invoke(cfg, key == null ? "" : key);
            if (st != null) site = String.valueOf(st.getClass().getMethod("getName").invoke(st)).trim();
        } catch (Throwable ignored) {}
        if (site.isEmpty() || "null".equals(site)) {
            View siteV = byName("site");
            if (siteV instanceof TextView) site = String.valueOf(((TextView) siteV).getText()).trim();
            site = site.replaceFirst("^(站源|站点|来源|当前源)[:：]\\s*", "");
        }
        String label = site.isEmpty() ? "当前源 ⇄" : "当前源：" + site + " ⇄";
        TextView t = (TextView) change1;
        t.setEllipsize(null); t.setSingleLine(true);
        t.setMaxWidth(Glass.dp(this, 640));
        uniformChip(t, 96);
        t.setTextSize(label.length() > 22 ? 11 : 13);
        t.setTextScaleX(label.length() > 22 ? 0.85f : 1f);
        if (!label.equals(String.valueOf(t.getText()))) t.setText(label);
    }

    /** Logo overlay only on detail (small video), not fullscreen. */
    private void syncLogoVisibility() {
        if (logoView == null || !logoReady) return;
        View video = byName("video");
        boolean fullscreen = video != null
                && video.getWidth() > Glass.dp(this, 700);
        logoView.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        View name = byName("name");
        if (name != null)
            // INVISIBLE keeps layout anchors; GONE collapsed the
            // whole right column onto the preview (v8.6 photo)
            name.setVisibility(View.INVISIBLE);
    }


    /** v8.7 detail layout, boss photo item by item: left preview,
     *  right column art title/meta/synopsis/buttons, no overlap.
     *  Root causes in v8.6: name GONE collapsed RelativeLayout
     *  anchors (meta/buttons fell left over preview), logo fixed
     *  at 492dp floated right, long 当前源 label overlapped 收藏,
     *  meta single-lines ran off the right edge. Mutates existing
     *  LayoutParams objects (base restores video params object
     *  after fullscreen, replacing it would lose our size). */
    private void fixDetailLayout() {
        try {
            View video = byName("video");
            View name = byName("name");
            if (video == null || name == null) return;
            ViewGroup.LayoutParams vlp = video.getLayoutParams();
            if (vlp != null && vlp.width > 0) { // detail, not fullscreen
                vlp.width = Glass.dp(this, 440);
                vlp.height = Glass.dp(this, 248);
                if (vlp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams m =
                            (ViewGroup.MarginLayoutParams) vlp;
                    m.leftMargin = Glass.dp(this, 48);
                    m.topMargin = Glass.dp(this, 36);
                    m.rightMargin = 0;
                    m.bottomMargin = 0;
                }
                video.setLayoutParams(vlp);
            }
            // right column anchored to preview, bounded to safe
            // edge. v8.10: MATCH_PARENT width + RIGHT_OF pushed
            // the column past the right edge (title/synopsis cut
            // off in boss video); use the exact remaining width.
            int screenDp = getResources().getDisplayMetrics()
                    .widthPixels * 160
                    / getResources().getDisplayMetrics().densityDpi;
            int colDp = Math.max(300, screenDp - 48 - 440 - 28 - 48);
            if (name.getLayoutParams() instanceof
                    android.widget.RelativeLayout.LayoutParams) {
                android.widget.RelativeLayout.LayoutParams lp =
                        (android.widget.RelativeLayout.LayoutParams)
                                name.getLayoutParams();
                lp.width = Glass.dp(this, colDp);
                lp.height = Glass.dp(this, 60);
                lp.leftMargin = Glass.dp(this, 28);
                lp.topMargin = Glass.dp(this, 28);
                lp.rightMargin = Glass.dp(this, 48);
                lp.addRule(android.widget.RelativeLayout
                        .RIGHT_OF, video.getId());
                lp.addRule(android.widget.RelativeLayout
                        .ALIGN_PARENT_END);
                name.setLayoutParams(lp);
            }
            if (name instanceof TextView) {
                TextView t = (TextView) name;
                t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                t.setSingleLine(true);
                t.setEllipsize(android.text.TextUtils
                        .TruncateAt.END);
                if (!logoReady) t.setVisibility(View.VISIBLE);
            }
            for (String n : new String[]{"remark", "row1", "director",
                    "actor", "content", "row2"}) {
                View v = byName(n);
                if (v == null) continue;
                if (v.getLayoutParams() instanceof
                        android.widget.RelativeLayout.LayoutParams) {
                    android.widget.RelativeLayout.LayoutParams lp =
                            (android.widget.RelativeLayout.LayoutParams)
                                    v.getLayoutParams();
                    lp.width = Glass.dp(this, colDp);
                    if (!"row2".equals(n))
                        lp.topMargin = Glass.dp(this, 3);
                    lp.rightMargin = Glass.dp(this, 48);
                    lp.addRule(android.widget.RelativeLayout
                            .ALIGN_START, name.getId());
                    lp.addRule(android.widget.RelativeLayout
                            .ALIGN_PARENT_END);
                    v.setLayoutParams(lp);
                }
                if (v instanceof TextView) {
                    TextView t = (TextView) v;
                    t.setTextSize(14);
                    t.setEllipsize(android.text.TextUtils
                            .TruncateAt.END);
                    if ("content".equals(n)) {
                        // v8.20.05 boss: 1-2 lines only; full text
                        // via 简介 button. Ellipsize, never spill
                        // over the buttons below.
                        t.setSingleLine(false); t.setMaxLines(2);
                    } else if ("actor".equals(n)) {
                        t.setSingleLine(true); t.setMaxLines(1);
                    } else t.setSingleLine(true);
                }
            }
            // row1 children: cap widths so site/year/area/type fit
            View row1 = byName("row1");
            if (row1 instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) row1;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (c instanceof TextView) {
                        TextView t = (TextView) c;
                        t.setTextSize(14);
                        t.setSingleLine(true);
                        t.setEllipsize(android.text.TextUtils
                                .TruncateAt.END);
                        // 站源 first child gets the wide share
                        t.setMaxWidth(Glass.dp(this, i == 0
                                ? Math.max(220, colDp * 46 / 100)
                                : Math.max(80, colDp * 17 / 100)));
                    }
                }
            }
            // v8.20.05 ROOT overlap: row2 was alignBottom=video
            // (fixed), so a 3-line synopsis + 2-line actor ran
            // straight through the buttons (boss photo 1).
            // Anchor buttons BELOW the synopsis instead.
            View row2 = byName("row2");
            View contentV = byName("content");
            if (row2 != null && contentV != null
                    && row2.getLayoutParams() instanceof
                    android.widget.RelativeLayout.LayoutParams) {
                android.widget.RelativeLayout.LayoutParams lp =
                        (android.widget.RelativeLayout.LayoutParams)
                                row2.getLayoutParams();
                lp.removeRule(android.widget.RelativeLayout
                        .ALIGN_BOTTOM);
                lp.addRule(android.widget.RelativeLayout.BELOW,
                        contentV.getId());
                lp.topMargin = Glass.dp(this, 12);
                row2.setLayoutParams(lp);
            }
            // buttons: bounded, never overlap each other
            for (String n : new String[]{"desc", "keep", "change1"}) {
                View v = byName(n);
                if (v instanceof TextView) {
                    TextView t = (TextView) v;
                    t.setSingleLine(true);
                    // v8.21 当前源 full name, never ellipsis
                    t.setEllipsize("change1".equals(n) ? null
                            : android.text.TextUtils.TruncateAt.END);
                    t.setMaxWidth(Glass.dp(this,
                            "change1".equals(n) ? 640 : 130));
                }
            }
            // logo follows title bounds
            if (logoView != null && logoView.getLayoutParams()
                    instanceof android.widget.RelativeLayout
                            .LayoutParams) {
                android.widget.RelativeLayout.LayoutParams lp =
                        (android.widget.RelativeLayout.LayoutParams)
                                logoView.getLayoutParams();
                lp.width = Glass.dp(this, Math.min(380, colDp));
                lp.height = Glass.dp(this, 60);
                lp.leftMargin = 0;
                lp.topMargin = 0;
                lp.addRule(android.widget.RelativeLayout
                        .ALIGN_START, name.getId());
                lp.addRule(android.widget.RelativeLayout
                        .ALIGN_TOP, name.getId());
                logoView.setLayoutParams(lp);
            }
        } catch (Throwable ignored) {}
    }

    /** v8.20.03 boss: ALL option chips one uniform size. */
    private void uniformChip(TextView t, int minWidthDp) {
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinWidth(Glass.dp(this, minWidthDp));
        t.setMinHeight(Glass.dp(this, 36));
        t.setPadding(Glass.dp(this, 12), Glass.dp(this, 6),
                Glass.dp(this, 12), Glass.dp(this, 6));
        ViewGroup.LayoutParams lp = t.getLayoutParams();
        if (lp != null) {
            lp.height = Glass.dp(this, 36);
            t.setLayoutParams(lp);
        }
    }

    private void styleAction(String idName, String label) {
        View v = byName(idName);
        if (!(v instanceof TextView)) return;
        TextView t = (TextView) v;
        t.setText(label);
        t.setTextColor(Glass.themed(0xFFFFFFFF));
        uniformChip(t, 96);
        t.setBackground(HgStyle.focusBg(this));
        t.setFocusable(true);
        t.setClickable(true);
    }

    /** v8.4 small subtitles 线路 / 选集 / 换源 above their rows
     *  （换源 below the episodes), visibility synced with the row. */
    private void addSectionLabels() {
        try {
            View flag = byName("flag");
            if (flag == null || !(flag.getParent() instanceof LinearLayout))
                return;
            LinearLayout box = (LinearLayout) flag.getParent();
            TextView lineLabel = sectionLabel("线路");
            lineLabel.setTag("hg_label_flag");
            box.addView(lineLabel, box.indexOfChild(flag),
                    labelLp());
            View episode = byName("episode");
            TextView epLabel = null;
            if (episode != null && episode.getParent() == box) {
                epLabel = sectionLabel("选集");
                epLabel.setTag("hg_label_episode");
                box.addView(epLabel, box.indexOfChild(episode),
                        labelLp());
            }
            View quick = byName("quick");
            TextView quickLabel = null;
            if (quick != null && quick.getParent() == box) {
                quickLabel = sectionLabel("更多源"); // v8.6 boss rename
                quickLabel.setTag("hg_label_quick");
                box.addView(quickLabel, box.indexOfChild(quick),
                        labelLp());
            }
            final TextView fl = lineLabel, el = epLabel, ql = quickLabel;
            final View fv = flag, ev = episode, qv = quick;
            box.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                fl.setVisibility(fv.getVisibility());
                if (el != null)
                    el.setVisibility(episodeTotal() > 0
                            ? View.VISIBLE : View.GONE);
                if (ql != null) ql.setVisibility(View.GONE);
            });
            fl.setVisibility(fv.getVisibility());
            if (el != null) el.setVisibility(episodeTotal() > 0
                    ? View.VISIBLE : View.GONE);
            if (ql != null) ql.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    private LinearLayout.LayoutParams labelLp() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Glass.dp(this, 30));
    }

    /** Keep section subtitles in step with their rows (called
     *  repeatedly as data lands; global-layout sync alone left
     *  them GONE in emulator verification). */
    private void syncSectionLabels() {
        try {
            View flag = byName("flag");
            if (flag == null || !(flag.getParent() instanceof ViewGroup))
                return;
            ViewGroup box = (ViewGroup) flag.getParent();
            for (int i = 0; i < box.getChildCount(); i++) {
                View c = box.getChildAt(i);
                Object tag = c.getTag();
                if ("hg_label_flag".equals(tag))
                    c.setVisibility(flag.getVisibility());
                else if ("hg_label_episode".equals(tag)) {
                    c.setVisibility(episodeTotal() > 0
                            ? View.VISIBLE : View.GONE);
                } else if ("hg_label_quick".equals(tag)) {
                    c.setVisibility(View.GONE); // popup now
                }
            }
        } catch (Throwable ignored) {}
    }

    private TextView sectionLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14); // v8.4 small subtitle
        t.setTextColor(Glass.themed(0xFFB9CBE4));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setShadowLayer(4f, 0, 1f, Glass.themed(0xCC000000));
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(Glass.dp(this, 48), 0, Glass.dp(this, 48), 0);
        return t;
    }

    /** Line/episode chips in our glass style. Items are created
     *  by base adapters after initView, so restyle a few times
     *  as data lands; activated (current) text color is kept. */
    private void styleRowItemsSoon() {
        for (long delay : new long[]{400, 1200, 2500, 5000}) {
            main.postDelayed(() -> {
                if (isFinishing()) return;
                clearFlagAutoSelect();
                styleAllRows();
            }, delay);
        }
    }

    private void hookEpisodeSelection() {
        if (epSelHooked) return;
        View ep = byName("episode");
        if (!(ep instanceof androidx.leanback.widget.HorizontalGridView)) return;
        epSelHooked = true;
        ((androidx.leanback.widget.HorizontalGridView) ep)
            .addOnChildViewHolderSelectedListener(
            new androidx.leanback.widget.OnChildViewHolderSelectedListener() {
                @Override public void onChildViewHolderSelected(
                        @androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView parent,
                        @androidx.annotation.Nullable androidx.recyclerview.widget.RecyclerView.ViewHolder child,
                        int position, int subposition) {
                    selectedEpPos = position;
                    for (int i = 0; i < parent.getChildCount(); i++)
                        if (parent.getChildAt(i) instanceof TextView)
                            syncEpisodeLabel((TextView) parent.getChildAt(i));
                }
            });
    }

    private void styleAllRows() {
        hookEpisodeSelection();
        // v8.20.01 line options must not overlap preview box
        try {
            View flagV = byName("flag");
            if (flagV != null && flagV.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams fm = (ViewGroup.MarginLayoutParams) flagV.getLayoutParams();
                if (fm.topMargin < Glass.dp(this, 18)) {
                    fm.topMargin = Glass.dp(this, 18);
                    flagV.setLayoutParams(fm);
                }
            }
            View videoV = byName("video");
            if (videoV != null) videoV.bringToFront();
        } catch (Throwable ignored) {}
        watchEmptyDetail();
        for (String n : new String[]{"desc", "keep", "change1"}) {
            View v = byName(n);
            if (v instanceof TextView) uniformChip((TextView) v, 96);
        }
        hookFlagClicks();
        ensureLayoutToggle();
        hidePartRow();
        View quickV = byName("quick");
        if (quickV != null) quickV.setVisibility(View.GONE);
        syncSectionLabels();
        moveArrayPartAboveEpisode();
        styleArrayRow();
        for (String n : new String[]{"flag", "quality"}) {
            View v = byName(n);
            if (v instanceof ViewGroup) styleChips((ViewGroup) v);
        }
        refreshEpisodeGrid(false);
        View parse = byName("parse");
        if (parse instanceof ViewGroup) styleChips((ViewGroup) parse);
    }

    /** v8.10: base part row = title keyword chips for search.
     *  Boss read it as the 更多源 text list; 更多源 is the quick
     *  cover row (当前源 click searches). Hide part for good. */
    private void hidePartRow() {
        View part = byName("part");
        if (part != null && part.getVisibility() != View.GONE)
            part.setVisibility(View.GONE);
    }

    /** v8.8 boss toggle labels show the TARGET state: cover
     *  mode button reads 原始, original mode reads 封面; normal
     *  order reads 倒序, reversed reads 正序. Range labels are
     *  rewritten ascending (1-20, 21-24) in both orders.
     *  Tick-enforced because adapter recycling rebinds text;
     *  our own click listeners survive the rename (base presenter
     *  only binds click when text equals 倒序). */
    private void styleArrayRow() {
        detectRevSort();
        updateFixedChips();
    }

    /** v8.7 原始: episode list without covers, name+episode text. */
    private void toggleOriginalMode() {
        originalMode = !originalMode;
        showTip(originalMode
                ? "原始列表" : "封面列表");
        updateFixedChips();
        refreshEpisodeGrid(true);
    }

    private void styleChips(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView) {
                TextView t = (TextView) c;
                t.setBackground(HgStyle.focusBg(this));
                t.setFocusable(true);
                uniformChip(t, 96);
            } else if (c instanceof ViewGroup) {
                styleChips((ViewGroup) c);
            }
        }
    }

    // ---------- v8.4 线路 click-only ----------
    private void clearFlagAutoSelect() {
        try {
            View f = byName("flag");
            if (!(f instanceof androidx.recyclerview.widget.RecyclerView))
                return;
            Object lm = ((androidx.recyclerview.widget.RecyclerView) f)
                    .getLayoutManager();
            if (lm == null) return;
            java.lang.reflect.Field fld = lm.getClass()
                    .getDeclaredField("mChildViewHolderSelectedListeners");
            fld.setAccessible(true);
            Object list = fld.get(lm);
            if (list instanceof java.util.List)
                ((java.util.List<?>) list).clear();
        } catch (Throwable ignored) {}
    }


    // ---------- v8.17 线路 click: list only, no playback ----------
    // Boss: clicking another 线路 must NOT switch the playing
    // picture; it only swaps the episode list below. Playback
    // switches only when an episode cover/原始 item is clicked
    // (base EpisodePresenter -> setEpisodeActivated -> onRefresh).
    // Base setFlagActivated() also calls seamless()->playback, so
    // user clicks on flag chips are intercepted here and replicate
    // everything except seamless/onRefresh. Programmatic initial
    // flag activation is untouched.
    private void hookFlagClicks() {
        View f = byName("flag");
        if (f instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) f;
            for (int i = 0; i < g.getChildCount(); i++)
                hookFlagChip(g.getChildAt(i));
        }
    }

    private void hookFlagChip(View chip) {
        if (chip == null) return;
        chip.setOnClickListener(v -> {
            View f = byName("flag");
            int pos = -1;
            if (f instanceof androidx.recyclerview.widget.RecyclerView)
                pos = ((androidx.recyclerview.widget.RecyclerView) f)
                        .getChildAdapterPosition(v);
            if (pos >= 0) switchFlagListOnly(pos);
        });
    }

    private void switchFlagListOnly(int position) {
        try {
            java.lang.reflect.Field fld = getClass().getSuperclass()
                    .getDeclaredField("mFlagAdapter");
            fld.setAccessible(true);
            Object adapter = fld.get(this);
            if (adapter == null) return;
            int size = (Integer) adapter.getClass()
                    .getMethod("size").invoke(adapter);
            if (position < 0 || position >= size) return;
            Object item = adapter.getClass()
                    .getMethod("get", int.class).invoke(adapter, position);
            boolean already = (Boolean) item.getClass()
                    .getMethod("isActivated").invoke(item);
            if (already) return;
            for (int i = 0; i < size; i++) {
                Object flag = adapter.getClass()
                        .getMethod("get", int.class).invoke(adapter, i);
                flag.getClass().getMethod("setActivated",
                        item.getClass()).invoke(flag, item);
            }
            View f = byName("flag");
            if (f instanceof androidx.leanback.widget
                    .HorizontalGridView)
                ((androidx.leanback.widget.HorizontalGridView) f)
                        .setSelectedPosition(position);
            // refresh flag chips (activated highlight)
            try {
                java.lang.reflect.Method notify = getClass()
                        .getSuperclass().getDeclaredMethod(
                                "notifyItemChanged",
                                androidx.leanback.widget
                                        .HorizontalGridView.class,
                                androidx.leanback.widget
                                        .ArrayObjectAdapter.class);
                notify.setAccessible(true);
                notify.invoke(this, f, adapter);
            } catch (Throwable ignored) {
                if (f instanceof androidx.recyclerview.widget
                        .RecyclerView) {
                    androidx.recyclerview.widget.RecyclerView rv =
                            (androidx.recyclerview.widget
                                    .RecyclerView) f;
                    if (rv.getAdapter() != null)
                        rv.getAdapter().notifyDataSetChanged();
                }
            }
            Object episodes = item.getClass()
                    .getMethod("getEpisodes").invoke(item);
            java.lang.reflect.Method setEp = getClass()
                    .getSuperclass().getDeclaredMethod(
                            "setEpisodeAdapter", java.util.List.class);
            setEp.setAccessible(true);
            setEp.invoke(this, episodes);
            try {
                java.lang.reflect.Method setQ = getClass()
                        .getSuperclass().getDeclaredMethod(
                                "setQualityVisible", boolean.class);
                setQ.setAccessible(true);
                setQ.invoke(this, false);
            } catch (Throwable ignored) {}
            // NO seamless()/onRefresh(): picture keeps playing the
            // old line until boss clicks an episode.
            main.postDelayed(this::styleAllRows, 200);
        } catch (Throwable ignored) {}
    }

    /** Restyle episode/quick items as they attach (recycling). */
    private void attachRowStylers() {
        for (String n : new String[]{"episode", "quick", "flag"}) {
            View v = byName(n);
            if (!(v instanceof androidx.recyclerview.widget.RecyclerView))
                continue;
            final String row = n;
            ((androidx.recyclerview.widget.RecyclerView) v)
                    .addOnChildAttachStateChangeListener(
                    new androidx.recyclerview.widget.RecyclerView
                            .OnChildAttachStateChangeListener() {
                        @Override public void onChildViewAttachedToWindow(
                                View child) {
                            if ("episode".equals(row))
                                styleEpisodeItem(child);
                            else if ("flag".equals(row))
                                hookFlagChip(child);
                            else styleQuickItem(child);
                        }
                        @Override public void onChildViewDetachedFromWindow(
                                View child) {}
                    });
        }
    }

    // ---------- v8.4 选集竖版 (portrait cover cards) ----------
    private void loadEpisodePoster() {
        try {
            String pic = getIntent() != null
                    ? getIntent().getStringExtra("pic") : null;
            if (pic == null || pic.isEmpty()) return;
            if (posters == null) posters = new PosterLoader(this);
            android.graphics.Bitmap hit = posters.cachedBitmap(pic, true);
            if (hit != null) { episodePoster = hit; styleAllRows(); return; }
            posters.loadBitmap(pic, true, bmp -> {
                episodePoster = bmp;
                if (!isFinishing()) styleAllRows();
            });
        } catch (Throwable ignored) {}
    }

    private android.graphics.drawable.Drawable episodeBg(
            int strokeColor, int strokeDp) {
        java.util.List<android.graphics.drawable.Drawable> layers =
                new java.util.ArrayList<>();
        if (episodePoster != null && !episodePoster.isRecycled()) {
            android.graphics.drawable.BitmapDrawable bd =
                    new android.graphics.drawable.BitmapDrawable(
                            getResources(), episodeCover());
            bd.setGravity(Gravity.FILL);
            layers.add(bd);
        } else {
            android.graphics.drawable.GradientDrawable g =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.TL_BR,
                            new int[]{Glass.themed(0xCC2A4A73), Glass.themed(0xCC12263F)});
            g.setCornerRadius(Glass.dp(this, 14));
            layers.add(g);
        }
        android.graphics.drawable.GradientDrawable shade =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                        new int[]{Glass.themed(0x00000000), Glass.themed(0x00000000), Glass.themed(0xD9000000)});
        shade.setCornerRadius(Glass.dp(this, 14));
        layers.add(shade);
        android.graphics.drawable.GradientDrawable border =
                new android.graphics.drawable.GradientDrawable();
        border.setColor(Glass.themed(0x00000000));
        border.setCornerRadius(Glass.dp(this, 14));
        border.setStroke(Glass.dp(this, strokeDp), strokeColor);
        layers.add(border);
        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(
                        layers.toArray(
                                new android.graphics.drawable
                                        .Drawable[0]));
        // v8.16 cover occupies top part; label area below it
        for (int i = 0; i < layers.size(); i++)
            ld.setLayerInset(i, 0, 0, 0, Glass.dp(this, 52));
        return ld;
    }

    /** Episode cover bitmap center-cropped to card aspect 96:132
     *  (BitmapDrawable FILL would stretch). Cached per source. */
    private android.graphics.Bitmap episodeCover() {
        android.graphics.Bitmap b = episodePoster;
        if (b == null || b.isRecycled()) return b;
        if (episodeCoverSrc == b && episodeCoverCropped != null
                && !episodeCoverCropped.isRecycled())
            return episodeCoverCropped;
        try {
            float target = 96f / 132f;
            float aspect = (float) b.getWidth() / b.getHeight();
            int cw = b.getWidth(), ch = b.getHeight(), x = 0, y = 0;
            if (aspect > target) {
                cw = Math.max(1, Math.round(b.getHeight() * target));
                x = (b.getWidth() - cw) / 2;
            } else {
                ch = Math.max(1, Math.round(b.getWidth() / target));
                y = Math.max(0, (b.getHeight() - ch) / 3);
            }
            episodeCoverCropped = android.graphics.Bitmap
                    .createBitmap(b, x, y, cw, ch);
            episodeCoverSrc = b;
            return episodeCoverCropped;
        } catch (Throwable t) {
            return b;
        }
    }

    /** Raw episode text for a recycled item: if the visible
     *  text is exactly what we last wrote, the raw text is the
     *  one we stored; anything else is a fresh adapter bind.
     *  (Old tag check failed in 原始 mode, so every 400ms tick
     *  prepended the drama name again -> duplicated names.) */
    private String episodeRaw(TextView t) {
        String cur = String.valueOf(t.getText());
        String[] last = epStyled.get(t);
        if (last != null && cur.equals(last[1])) return last[0];
        return cur;
    }

    private void episodeStyled(TextView t, String raw, String shown) {
        epStyled.put(t, new String[]{raw, shown});
    }

    /** v8.10 原始 label: boss said keep original names
     *  verbatim, do not rename/clean. Show the source episode
     *  name exactly as given (no drama-name prefix added --
     *  that was the duplication), in a wide two-line cell so
     *  the episode number in the name is never cut off. */
    static String originalLabel(String raw, String drama) {
        return raw == null ? "" : raw.trim();
    }

    /** v8.16 boss: unselected episode shows only its number
     *  (cover bottom-right / original cell); focused (selected)
     *  dynamically shows the full name below. Both modes. */
    private void syncEpisodeLabel(TextView t) {
        try {
            String[] last = epStyled.get(t);
            if (last == null) return;
            String raw = last[0];
            String num = episodeDisplayNumber(raw, t);
            int adapterPos = -1;
            if (t.getParent() instanceof androidx.recyclerview.widget.RecyclerView)
                adapterPos = ((androidx.recyclerview.widget.RecyclerView) t.getParent()).getChildAdapterPosition(t);
            boolean focused = t.isFocused() || t.isSelected()
                    || (adapterPos >= 0 && adapterPos == selectedEpPos); // v8.21
            if (originalMode) {
                String shown = focused
                        ? (num.isEmpty() ? raw.trim()
                                : epLabelOf(num) + "\n" + raw.trim())
                        : (num.isEmpty() ? raw.trim() : epLabelOf(num));
                t.setGravity(focused
                        ? Gravity.CENTER_VERTICAL | Gravity.START
                        : Gravity.CENTER);
                t.setMaxLines(focused ? 3 : 1);
                t.setTextSize(focused ? 14 : 17);
                if (!shown.equals(String.valueOf(t.getText())))
                    t.setText(shown);
                episodeStyled(t, raw, shown);
            } else {
                // number stays on cover bottom-right; full name
                // appears in label area below cover when focused
                String full = raw.trim();
                if (focused && (full.isEmpty() || full.equals(num)
                        || full.matches("第\\s*\\d+\\s*[集话期]")))
                    full = dramaTitle() + (num.isEmpty()
                            ? "" : " " + epLabelOf(num));
                String shown = focused ? full : num;
                t.setGravity(focused
                        ? Gravity.START | Gravity.BOTTOM
                        : Gravity.END | Gravity.BOTTOM);
                t.setMaxLines(focused ? 2 : 1);
                t.setTextSize(focused ? 13 : 16);
                t.setPadding(Glass.dp(this, focused ? 2 : 8),
                        Glass.dp(this, 8), Glass.dp(this, focused ? 2 : 10),
                        Glass.dp(this, focused ? 4 : 60));
                if (!shown.equals(String.valueOf(t.getText())))
                    t.setText(shown);
                episodeStyled(t, raw, shown);
            }
        } catch (Throwable ignored) {}
    }

    private void styleEpisodeItem(View c) {
        try {
            if (!(c instanceof TextView)) return;
            TextView t = (TextView) c;
            ViewGroup.LayoutParams lp = t.getLayoutParams();
            String raw = episodeRaw(t);
            // focus listener: instant label swap, no 400ms wait
            if (t.getTag() == null
                    || !"hg_ep_focus".equals(t.getTag())) {
                // keep adapter tag if any: use separate marker via
                // listener replacement only once per view identity
                if (!epFocusHooked.contains(t)) {
                    epFocusHooked.add(t);
                    t.setOnFocusChangeListener((v, has) -> {
                        syncEpisodeLabel((TextView) v);
                        // refresh neighbours (previous focused)
                        View ep = byName("episode");
                        if (ep instanceof ViewGroup) {
                            ViewGroup g = (ViewGroup) ep;
                            for (int i = 0; i < g.getChildCount(); i++)
                                if (g.getChildAt(i) instanceof TextView)
                                    syncEpisodeLabel(
                                            (TextView) g.getChildAt(i));
                        }
                    });
                }
            }
            if (originalMode) {
                if (lp != null) {
                    lp.width = Glass.dp(this, verticalMode ? 300 : 400);
                    lp.height = Glass.dp(this, 68);
                    t.setLayoutParams(lp);
                }
                t.setSingleLine(false);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                t.setTextColor(Glass.themed(0xFFFFFFFF));
                t.setPadding(Glass.dp(this, 18), Glass.dp(this, 8),
                        Glass.dp(this, 18), Glass.dp(this, 8));
                t.setBackground(HgStyle.focusBg(this));
                episodeStyled(t, raw, String.valueOf(t.getText()));
                syncEpisodeLabel(t);
                return;
            }
            if (lp != null) {
                lp.width = Glass.dp(this, verticalMode ? 88 : 96);
                lp.height = Glass.dp(this, verticalMode ? 148 : 180);
                t.setLayoutParams(lp);
            }
            String num = episodeDisplayNumber(raw, c);
            if (t.isActivated() && !raw.trim().isEmpty())
                currentEpisode = epLabelOf(num);
            t.setSingleLine(false);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setTextColor(Glass.themed(0xFFFFFFFF));
            t.setShadowLayer(4f, 0, 1f, Glass.themed(0xCC000000));
            android.graphics.drawable.StateListDrawable st =
                    new android.graphics.drawable.StateListDrawable();
            // v8.22.04 same fix: focused keeps poster
            st.addState(new int[]{android.R.attr.state_focused},
                    episodeBg(Glass.accent1(), 3));
            st.addState(new int[]{android.R.attr.state_activated},
                    episodeBg(Glass.themed(0xFF4FC3F7), 2));
            st.addState(new int[]{}, episodeBg(Glass.themed(0x33FFFFFF), 1));
            t.setBackground(st);
            t.setClipToOutline(true);
            episodeStyled(t, raw, String.valueOf(t.getText()));
            syncEpisodeLabel(t);
        } catch (Throwable ignored) {}
    }

    // ---------- v8.6 换源 cover cards (merged 更多源) ----------
    private Object quickBean(View item) {
        try {
            View q = byName("quick");
            if (!(q instanceof androidx.recyclerview.widget.RecyclerView))
                return null;
            androidx.recyclerview.widget.RecyclerView rv =
                    (androidx.recyclerview.widget.RecyclerView) q;
            int pos = rv.getChildAdapterPosition(item);
            if (pos < 0 || rv.getAdapter() == null) return null;
            java.lang.reflect.Field f = rv.getAdapter().getClass()
                    .getDeclaredField("mAdapter");
            f.setAccessible(true);
            Object arr = f.get(rv.getAdapter());
            if (arr == null) return null;
            try {
                return arr.getClass().getMethod("get", int.class)
                        .invoke(arr, pos);
            } catch (Throwable ignored) {}
            java.lang.reflect.Field mf = arr.getClass()
                    .getDeclaredField("mItems");
            mf.setAccessible(true);
            Object items = mf.get(arr);
            if (items instanceof java.util.List
                    && pos < ((java.util.List<?>) items).size())
                return ((java.util.List<?>) items).get(pos);
        } catch (Throwable ignored) {}
        return null;
    }

    private String beanStr(Object bean, String method) {
        if (bean == null) return "";
        try {
            Object v = bean.getClass().getMethod(method).invoke(bean);
            return v == null ? "" : v.toString().trim();
        } catch (Throwable e) { return ""; }
    }

    private void styleQuickItem(View c) {
        try {
            if (!(c instanceof LinearLayout)) return;
            LinearLayout box = (LinearLayout) c;
            // v8.10: give the row room for cover cards (base row
            // height was wrap of text-only items)
            View qv = byName("quick");
            if (qv instanceof androidx.leanback.widget
                    .HorizontalGridView)
                ((androidx.leanback.widget.HorizontalGridView) qv)
                        .setRowHeight(Glass.dp(this, 276));
            Object bean = quickBean(c);
            String pic = beanStr(bean, "getPic");
            String siteName = beanStr(bean, "getSiteName");
            String vodName = beanStr(bean, "getName");
            String stateKey = pic + "|" + siteName + "|" + vodName;
            ImageView cover = null;
            for (int i = 0; i < box.getChildCount(); i++) {
                View ch = box.getChildAt(i);
                if ("hg_cover".equals(ch.getTag())
                        && ch instanceof ImageView)
                    cover = (ImageView) ch;
            }
            boolean already = cover != null
                    && stateKey.equals(box.getTag())
                    && box.getLayoutParams() != null
                    && box.getLayoutParams().width == Glass.dp(this, 152);
            if (already && cover.getDrawable() != null) return;
            box.setTag(stateKey);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(Glass.dp(this, 8), Glass.dp(this, 8),
                    Glass.dp(this, 8), Glass.dp(this, 10));
            box.setBackground(HgStyle.focusBg(this));
            // v8.22.04 focused card texts flow if truncated
            box.setOnFocusChangeListener((v, f) -> {
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++)
                        if (g.getChildAt(i) instanceof TextView)
                            Glass.marquee(
                                    (TextView) g.getChildAt(i), f);
                }
            });
            ViewGroup.LayoutParams lp = box.getLayoutParams();
            if (lp != null) {
                lp.width = Glass.dp(this, 152);
                box.setLayoutParams(lp);
            }
            if (cover == null) {
                cover = new ImageView(this);
                cover.setTag("hg_cover");
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cover.setBackgroundColor(Glass.themed(0x14FFFFFF)); // v8.21.11 transparent placeholder
                cover.setClipToOutline(true);
                box.addView(cover, 0, new LinearLayout.LayoutParams(
                        Glass.dp(this, 136), Glass.dp(this, 180)));
            }
            if (posters == null) posters = new PosterLoader(this);
            String fallback = getIntent() != null
                    ? getIntent().getStringExtra("pic") : "";
            if (!pic.isEmpty()) {
                if (!pic.equals(cover.getContentDescription())) {
                    cover.setContentDescription(pic);
                    posters.load(cover, pic, fallback);
                }
            } else if (fallback != null && !fallback.isEmpty()) {
                // same drama, other source: current poster as cover
                if (!fallback.equals(cover.getContentDescription())) {
                    cover.setContentDescription(fallback);
                    posters.load(cover, fallback);
                }
            } else if (episodePoster != null
                    && !episodePoster.isRecycled()) {
                cover.setImageBitmap(episodePoster);
            }
            // texts: source name prominent, then title, then remark
            // (base layout order is name/site/remark; swap first two)
            java.util.List<TextView> texts = new java.util.ArrayList<>();
            for (int i = 0; i < box.getChildCount(); i++)
                if (box.getChildAt(i) instanceof TextView)
                    texts.add((TextView) box.getChildAt(i));
            if (texts.size() >= 2 && !siteName.isEmpty()) {
                texts.get(0).setText(siteName);
                if (!vodName.isEmpty()) texts.get(1).setText(vodName);
            }
            int textIdx = 0;
            for (int i = 0; i < box.getChildCount(); i++) {
                View ch = box.getChildAt(i);
                if (ch instanceof TextView) {
                    TextView t = (TextView) ch;
                    t.setGravity(Gravity.CENTER);
                    t.setSingleLine(textIdx != 1);
                    t.setMaxLines(textIdx == 1 ? 2 : 1);
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    t.setTextSize(textIdx == 0 ? 14 : textIdx == 1 ? 12 : 11);
                    t.setLineSpacing(0, 1.1f);
                    t.setTypeface(textIdx == 0
                            ? android.graphics.Typeface.DEFAULT_BOLD
                            : android.graphics.Typeface.DEFAULT);
                    t.setTextColor(textIdx == 0 ? Glass.themed(0xFFFFFFFF) : Glass.themed(0xFFB9CBE4));
                    // v8.21.15: clone via parent (box may be
                    // LinearLayoutCompat; plain params crash)
                    ViewGroup.LayoutParams gen =
                            cloneLp(t.getLayoutParams());
                    gen.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    gen.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    if (gen instanceof ViewGroup.MarginLayoutParams)
                        ((ViewGroup.MarginLayoutParams) gen)
                                .topMargin = Glass.dp(this, 4);
                    t.setLayoutParams(gen);
                    textIdx++;
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---------- v8.4 player bar: wider options + top overlay ----------
    private void widenControlItems(View v) {
        if (v == null) return;
        String cn = v.getClass().getName();
        if (cn.contains("Seek")) return;
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            t.setPadding(Glass.dp(this, 18), Glass.dp(this, 8),
                    Glass.dp(this, 18), Glass.dp(this, 8));
            t.setMinWidth(Glass.dp(this, 84));
            t.setGravity(Gravity.CENTER);
            if (t.getLayoutParams() instanceof
                    ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m =
                        (ViewGroup.MarginLayoutParams) t.getLayoutParams();
                if (m.rightMargin > 0) m.rightMargin = Glass.dp(this, 16);
                t.setLayoutParams(m);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                widenControlItems(g.getChildAt(i));
        }
    }

    private android.graphics.Typeface artFont() {
        try {
            return android.graphics.Typeface.createFromAsset(
                    getAssets(), "artfont.ttf");
        } catch (Throwable e) {
            return android.graphics.Typeface.DEFAULT_BOLD;
        }
    }

    /** Shown with the player bar: top-left art-font title +
     *  resolution/fps below it, top-right time/weekday/date. */
    private void buildPlayerOverlay() {
        try {
            View video = byName("video");
            if (!(video instanceof ViewGroup) || playerOverlay != null)
                return;
            playerOverlay = new FrameLayout(this);
            playerOverlay.setClickable(false);
            playerOverlay.setFocusable(false);
            playerOverlay.setVisibility(View.GONE);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            overlayTitle = new TextView(this);
            overlayTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            overlayTitle.setTextSize(30);
            overlayTitle.setTextColor(Glass.themed(0xFFFFE9C4));
            overlayTitle.setSingleLine(true);
            overlayTitle.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            overlayTitle.setShadowLayer(8f, 0, 2f, Glass.themed(0xE6000000));
            // v8.5: no original drama name top-left; art title
            // + episode sit right above the progress bar.
            overlayRes = new TextView(this);
            overlayRes.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
            overlayRes.setTextColor(Glass.themed(0xFFDCE9FA));
            overlayRes.setGravity(Gravity.CENTER);
            overlayRes.setPadding(Glass.dp(this, 16), Glass.dp(this, 7),
                    Glass.dp(this, 16), Glass.dp(this, 7));
            overlayRes.setBackground(Glass.pill(this, 12));
            LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            resLp.topMargin = 0;
            left.addView(overlayRes, resLp);
            FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            leftLp.gravity = Gravity.TOP | Gravity.START;
            leftLp.setMargins(Glass.dp(this, 36), Glass.dp(this, 24),
                    Glass.dp(this, 220), 0);
            playerOverlay.addView(left, leftLp);
            LinearLayout titleBox = new LinearLayout(this);
            titleBox.setOrientation(LinearLayout.HORIZONTAL);
            titleBox.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            overlayLogo = new ImageView(this);
            overlayLogo.setScaleType(ImageView.ScaleType.FIT_START);
            overlayLogo.setVisibility(View.GONE);
            titleBox.addView(overlayLogo, new LinearLayout.LayoutParams(
                    Glass.dp(this, 220), Glass.dp(this, 44)));
            titleBox.addView(overlayTitle);
            overlayEpisode = new TextView(this);
            overlayEpisode.setTextSize(16); // v8.7 episode smaller
            overlayEpisode.setTextColor(Glass.themed(0xFFDCE9FA));
            overlayEpisode.setSingleLine(true);
            overlayEpisode.setShadowLayer(8f, 0, 2f, Glass.themed(0xE6000000));
            LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            epLp.leftMargin = Glass.dp(this, 14);
            titleBox.addView(overlayEpisode, epLp);
            FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.gravity = Gravity.BOTTOM | Gravity.START;
            titleLp.setMargins(Glass.dp(this, 20), 0,
                    Glass.dp(this, 48), Glass.dp(this, 152)); // v8.11 further left, clear of progress bar
            playerOverlay.addView(titleBox, titleLp);

            overlayClock = new TextView(this);
            overlayClock.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
            overlayClock.setSingleLine(true);
            overlayClock.setGravity(Gravity.CENTER);
            overlayClock.setMinWidth(0); // fit text
            overlayClock.setEllipsize(null);
            overlayClock.setTextColor(Glass.themed(0xFFDCE9FA));
            overlayClock.setPadding(Glass.dp(this, 16), Glass.dp(this, 7),
                    Glass.dp(this, 16), Glass.dp(this, 7));
            overlayClock.setBackground(Glass.pill(this, 16));
            FrameLayout.LayoutParams clockLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            clockLp.gravity = Gravity.TOP | Gravity.END;
            clockLp.setMargins(0, Glass.dp(this, 24), Glass.dp(this, 36), 0); // same line as resolution
            playerOverlay.addView(overlayClock, clockLp);

            ((ViewGroup) video).addView(playerOverlay,
                    new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
            // v8.16 boss: bar/title/time/resolution must appear
            // and disappear together, no 400ms tick delay. Sync
            // visibility+alpha in the same frame via PreDraw.
            hookOverlaySync();
            if (!overlayLoopOn) {
                overlayLoopOn = true;
                main.postDelayed(this::overlayTick, 400);
            }
        } catch (Throwable ignored) {}
    }

    /** v8.10 preview poster: sits over the player surface
     *  (under widget/control/progress) so switching episode,
     *  line or source shows the poster, never a black frame
     *  with a spinner. Hidden once playback is READY (a paused
     *  frame stays visible; only idle/buffering shows poster). */
    private void ensurePreviewPoster() {
        try {
            if (previewPoster != null) return;
            View video = byName("video");
            if (!(video instanceof ViewGroup)) return;
            previewPoster = new ImageView(this);
            previewPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            previewPoster.setBackgroundColor(Glass.baseColor());
            previewPoster.setClickable(false);
            previewPoster.setFocusable(false);
            ViewGroup vg = (ViewGroup) video;
            int idx = Math.min(2, vg.getChildCount());
            vg.addView(previewPoster, idx,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
            String pic = getIntent() != null
                    ? getIntent().getStringExtra("pic") : null;
            String slide = getIntent() != null
                    ? getIntent().getStringExtra("hgBackdrop") : null;
            String url = slide != null && !slide.isEmpty()
                    ? TmdbArt.shrinkBackdrop(slide) : pic;
            if (episodePoster != null && !episodePoster.isRecycled())
                previewPoster.setImageBitmap(episodePoster);
            if (url != null && !url.isEmpty()) {
                if (posters == null) posters = new PosterLoader(this);
                posters.load(previewPoster, url, pic);
            }
        } catch (Throwable ignored) {}
    }

    private void showPreviewPoster(boolean show) {
        ensurePreviewPoster();
        if (previewPoster != null)
            previewPoster.setVisibility(
                    show ? View.VISIBLE : View.GONE);
    }

    private void syncPreviewPoster() {
        try {
            ensurePreviewPoster();
            if (previewPoster == null) return;
            if (episodePoster != null && !episodePoster.isRecycled()
                    && previewPoster.getDrawable() == null)
                previewPoster.setImageBitmap(episodePoster);
            int state = -1;
            try {
                View exo = byName("exo");
                Object player = exo.getClass().getMethod("getPlayer")
                        .invoke(exo);
                if (player != null)
                    state = (Integer) player.getClass()
                            .getMethod("getPlaybackState")
                            .invoke(player);
            } catch (Throwable ignored) {}
            // 1 idle, 2 buffering, 3 ready, 4 ended
            if (state == 3)
                previewPoster.setVisibility(View.GONE);
            else if (state == 1 || state == 2)
                previewPoster.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {}
    }

    private void hookOverlaySync() {
        if (overlaySyncHooked) return;
        try {
            View control = byName("control");
            if (control == null) return;
            overlaySyncHooked = true;
            control.getViewTreeObserver().addOnPreDrawListener(() -> {
                try {
                    View c = byName("control");
                    if (c != null && playerOverlay != null) {
                        int vis = c.getVisibility();
                        if (playerOverlay.getVisibility() != vis)
                            playerOverlay.setVisibility(vis);
                        playerOverlay.setAlpha(c.getAlpha());
                        if (vis == View.VISIBLE) {
                            View top = byName("top");
                            if (top != null
                                    && top.getVisibility() == View.VISIBLE)
                                top.setVisibility(View.GONE);
                            // v8.20.09 bar summoned -> focus
                            // starts on progress bar (same
                            // frame, not 400ms tick later)
                            if (!controlWasVisible
                                    && c.getWidth()
                                        > Glass.dp(
                                            HgVideoActivity.this,
                                            700)) {
                                controlWasVisible = true;
                                armAutoHideControl();
                                main.post(() -> {
                                    View tb = byName("timeBar");
                                    if (tb != null) {
                                        tb.setFocusable(true);
                                        tb.requestFocus();
                                    }
                                });
                            }
                        } else {
                            controlWasVisible = false;
                        }
                    }
                } catch (Throwable ignored) {}
                return true;
            });
        } catch (Throwable ignored) {}
    }

    private int tickCount = 0;
    private void overlayTick() {
        tickCount++;
        // v8.21.29 boss: playback stutter/pause. Fullscreen
        // with control hidden: detail restyle work (episode
        // regex, control-tree walks, grid refresh) every
        // 400ms stole main-thread from decoding. Skip it;
        // only smart-skip + danmaku prefetch判定 run.
        try {
            View vfs = byName("video");
            View ctl = byName("control");
            boolean fs = vfs != null
                    && vfs.getWidth() > Glass.dp(this, 700);
            boolean ctlShow = ctl != null
                    && ctl.getVisibility() == View.VISIBLE;
            if (fs && !ctlShow
                    && danmakuSettingsPanel == null) { // v8.21.37 panel open: light tick, heavy restyle flickered popup
                controlWasVisible = false;
                // v8.21.32 boss: fullscreen playing but poster
                // stayed on screen -- this early return skipped
                // syncPreviewPoster, so READY never hid it.
                syncPreviewPoster();
                if (loadingView != null)
                    loadingView.setVisibility(View.GONE);
                smartSkipTick();
                // v8.21.40 boss: next episode danmaku gone.
                // Fullscreen light tick skipped episode sync,
                // so auto-match never ran for the new episode.
                // Every ~2s is enough and stays light.
                if (tickCount % 5 == 0) {
                    syncCurrentEpisode();
                    maybeAutoDanmakuForEpisode();
                }
                dmPrefetchTick();
                main.postDelayed(this::overlayTick, 400);
                return;
            }
        } catch (Throwable ignored) {}
        syncSectionLabels();
        checkDetailReady();
        // v8.6 enforce every tick: base adapters rebind episode/
        // quick items (full text returns), base re-shows array/part
        // rows, and desc listener must stay ours.
        try {
            hookDescDialog();
            hidePartRow();
            syncPreviewPoster(); syncPreviewFrame();
            moveArrayPartAboveEpisode();
            // v8.20.03 smoothness: heavy restyle every 1.2s, not
            // every 400ms tick (was janking remote navigation)
            if (tickCount % 3 == 0) {
                styleArrayRow();
                updateChangeLabel();
                fixDetailLayout();
            }
            syncLogoVisibility();
            syncCurrentEpisode();
            syncPlayerBar();
            refreshEpisodeGrid(false);
            // v8.20.11 every tick re-assert playing chip +
            // animated label (grid sig early-return path
            // previously left playing=false forever)
            if (playingEpPos >= 0
                    && playingEpPos < epButtons.size()) {
                for (int i = 0; i < epButtons.size(); i++)
                    if (epButtons.get(i) instanceof EpButton)
                        ((EpButton) epButtons.get(i))
                                .setPlaying(i == playingEpPos,
                                        originalMode);
                syncCustomEpLabel(epButtons.get(playingEpPos));
            }
            if (quickPopupWanted) updateQuickPopup();
        } catch (Throwable ignored) {}
        try {
            if (isFinishing() || isDestroyed()) return;
            View control = byName("control");
            boolean show = control != null
                    && control.getVisibility() == View.VISIBLE;
            hookOverlaySync();
            if (playerOverlay != null) {
                if (show) {
                    updateOverlay();
                    View top = byName("top");
                    if (top != null) top.setVisibility(View.GONE);
                }
            }
        } catch (Throwable ignored) {}
        smartSkipTick();
        dmPrefetchTick();
        main.postDelayed(this::overlayTick, 400);
    }

    /** v8.20.09 boss items 7+8.
     *  7: options stay where they are (above progress bar);
     *     when the bar is summoned focus starts ON the
     *     progress bar (timeBar), not on 片头/last option
     *     (base showControl focuses getFocus2()/opening).
     *     片头/片尾 renamed 跳过片头/跳过片尾 (only when the
     *     label is the plain word; a set time stays a time),
     *     options get non-overlap spacing/min-width.
     *  8: danmaku option (base 弹幕 or spider-injected
     *     弹幕（牛）) is focusable, shows 开/关 state, second
     *     click while on turns it off, and its push/search
     *     dialog gets the drama name prefilled + focusable
     *     controls so the remote can move/select. The push
     *     dialog itself is injected by the interface spider
     *     jar (not in our APK), so we fix it from outside:
     *     find its 影片名称 field in the window hierarchy. */
    private void collectOptions(View v,
            java.util.List<View> out) {
        if (v instanceof TextView
                && v.getVisibility() == View.VISIBLE
                && v.isFocusable() && v.getWidth() > 0
                && !String.valueOf(((TextView) v).getText())
                        .trim().isEmpty())
            out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                collectOptions(g.getChildAt(i), out);
        }
    }

    /** v8.20.17 boss: player options wrap both ways.
     *  RIGHT on last -> first; LEFT on first (刷新) -> last.
     *  Never let base focus search handle the boundary key
     *  (flash-exit on TV in v8.20.16): if focus is on the
     *  boundary option we always consume the key, even if
     *  requestFocus fails. Boundary is judged by screen x
     *  of the focused chip vs all option chips, so a stray
     *  label collected as an "option" cannot break it. */
    private boolean wrapPlayerOption(boolean right) {
        try {
            View control = byName("control");
            View f = getCurrentFocus();
            if (control == null || f == null
                    || control.getVisibility() != View.VISIBLE
                    || control.getWidth() <= Glass.dp(this, 700)
                    || !isDescendant(f, control)) return false;
            // Real option chips are siblings in one row.
            // Collecting every TextView under control can
            // pick up time/title labels left of 刷新, making
            // the boundary test miss and leaking LEFT to
            // base focus search (v8.20.16 flash-exit).
            java.util.List<View> opts = new java.util.ArrayList<>();
            android.view.ViewParent parent = f.getParent();
            if (parent instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) parent;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (c instanceof TextView
                            && c.getVisibility() == View.VISIBLE
                            && c.isFocusable()
                            && !String.valueOf(
                                ((TextView) c).getText())
                                .trim().isEmpty())
                        opts.add(c);
                }
            }
            if (opts.size() < 2 || !opts.contains(f)) {
                opts.clear();
                collectOptions(control, opts);
                opts.removeIf(v ->
                        v.getWidth() > Glass.dp(this, 320)
                        || v.getHeight() > Glass.dp(this, 90));
            }
            if (opts.size() < 2 || !opts.contains(f)) return false;
            opts.sort((a, b) -> a.getLeft() != b.getLeft()
                    ? a.getLeft() - b.getLeft()
                    : a.getTop() - b.getTop());
            View target;
            if (right) {
                if (f != opts.get(opts.size() - 1)) return false;
                target = opts.get(0);
            } else {
                if (f != opts.get(0)) return false;
                target = opts.get(opts.size() - 1);
            }
            try {
                target.setFocusable(true);
                target.requestFocus();
            } catch (Throwable ignored) {}
            return true; // consume regardless: no base search
        } catch (Throwable t) { return false; }
    }

    private void syncPlayerBar() {
        try {
            View control = byName("control");
            if (control == null) return;
            boolean show = control.getVisibility() == View.VISIBLE
                    && control.getWidth() > Glass.dp(this, 700);
            // rename + spacing, idempotent
            renameSkipChip("opening", "片头", "跳过片头");
            renameSkipChip("ending", "片尾", "跳过片尾");
            // v8.20.10 boss: delete 上集/下集/换源 from player
            // bar, no gap (GONE, others shift up). Only inside
            // control: detail 当前源 shares change2 id.
            hideControlChip(control, "next");
            hideControlChip(control, "prev");
            hideControlChip(control, "change2");
            spaceControlOptions(control);
            paintPlayerOptions(control);
            hookDanmakuButton(control);
            hookSkipChips(control);
            // v8.21.40 boss: 倍速选项删掉（没有作用），
            // GONE 后其余选项顺序补上、焦点连贯。
            hideControlChip(control, "speed");
            if (show && !controlWasVisible) {
                // bar just summoned -> focus progress bar.
                // Post so base showControl's requestFocus
                // (opening/next) has already run; ours wins.
                main.post(() -> {
                    if (dmPickPanel != null
                            || danmakuSettingsPanel != null) {
                        java.util.List<View> rows =
                                dmPickPanel != null
                                ? dmPickRows : dmSetRows;
                        if (!rows.isEmpty()
                                && !rows.contains(getCurrentFocus()))
                            rows.get(0).requestFocus();
                        return;
                    }
                    View tb = byName("timeBar");
                    if (tb != null) {
                        tb.setFocusable(true);
                        tb.requestFocus();
                    }
                });
            }
            controlWasVisible = show;
        } catch (Throwable ignored) {}
    }

    /** v8.22.02 boss: EVERY player option (字幕/音轨/视轨/
     *  跳过片头/跳过片尾/弹幕/弹幕设置/循环...) gets the
     *  colorful theme-gradient focus, same as 弹幕设置.
     *  Base chips kept their own flat selector (focus
     *  looked unchanged); re-assert ours every tick in
     *  case the base restyles on show. */
    private void paintPlayerOptions(View v) {
        if (v instanceof TextView && v.isFocusable()
                && v.getVisibility() == View.VISIBLE
                && !String.valueOf(((TextView) v).getText())
                        .trim().isEmpty()
                && v.getWidth() <= Glass.dp(this, 320)) {
            String tag = "hgFocus" + Glass.themeIdx;
            if (!tag.equals(v.getTag(0x7f0f0001))) {
                v.setBackground(Glass.focusState(this, 12));
                v.setTag(0x7f0f0001, tag);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                paintPlayerOptions(g.getChildAt(i));
        }
    }

    private void hideControlChip(View control, String id) {
        View v = byName(id);
        if (v != null && isDescendant(v, control)) {
            v.setVisibility(View.GONE);
            v.setFocusable(false);
        }
    }

    private void renameSkipChip(String id, String from,
                                String to) {
        View v = byName(id);
        if (!(v instanceof TextView)) return;
        TextView t = (TextView) v;
        String cur = String.valueOf(t.getText()).trim();
        if (from.equals(cur)) t.setText(to);
        // non-overlap: single line, room for 4 chars, gap kept
        t.setSingleLine(true);
        t.setMinWidth(Glass.dp(this, 104));
        if (t.getLayoutParams()
                instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m =
                    (ViewGroup.MarginLayoutParams)
                            t.getLayoutParams();
            if (m.rightMargin < Glass.dp(this, 12)) {
                m.rightMargin = Glass.dp(this, 12);
                t.setLayoutParams(m);
            }
        }
    }

    /** Options never overlap: single-line labels, real
     *  gaps between chips (row scrolls horizontally). */
    private void spaceControlOptions(View v) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            t.setSingleLine(true);
            if (t.getLayoutParams()
                    instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams m =
                        (ViewGroup.MarginLayoutParams)
                                t.getLayoutParams();
                if (m.rightMargin > 0
                        && m.rightMargin < Glass.dp(this, 12)) {
                    m.rightMargin = Glass.dp(this, 12);
                    t.setLayoutParams(m);
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                spaceControlOptions(g.getChildAt(i));
        }
    }

    private View.OnClickListener clickOf(View btn) {
        try {
            java.lang.reflect.Field f = View.class
                    .getDeclaredField("mListenerInfo");
            f.setAccessible(true);
            Object info = f.get(btn);
            java.lang.reflect.Field cf = info.getClass()
                    .getDeclaredField("mOnClickListener");
            cf.setAccessible(true);
            return (View.OnClickListener) cf.get(info);
        } catch (Throwable t) { return null; }
    }

    private View.OnLongClickListener longClickOf(View btn) {
        try {
            java.lang.reflect.Field f = View.class
                    .getDeclaredField("mListenerInfo");
            f.setAccessible(true);
            Object info = f.get(btn);
            java.lang.reflect.Field cf = info.getClass()
                    .getDeclaredField("mOnLongClickListener");
            cf.setAccessible(true);
            return (View.OnLongClickListener) cf.get(info);
        } catch (Throwable t) { return null; }
    }

    private void resetSkipChipText(String id, String label) {
        try {
            View v = byName(id);
            if (v instanceof TextView)
                ((TextView) v).setText(label);
        } catch (Throwable ignored) {}
    }

    private void collectDanmaku(View v,
            java.util.List<View> out) {
        if (v instanceof TextView) {
            String txt = String.valueOf(
                    ((TextView) v).getText()).trim();
            if (txt.startsWith("\u5f39\u5e55")) out.add(v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                collectDanmaku(g.getChildAt(i), out);
        }
    }

/** v8.21.14 boss: original danmaku logic DELETED.
* The spider-injected 弹幕(牛)/弹幕推送 dialog is never
* opened, clicked or restyled again (it flashed the
* purple keyboard before our UI). Danmaku is now fully
* ours: search our own danmu API (open-source
* huangxd-/danmu_api deployed on boss's Cloudflare as
* worker xingmu-danmu + pages mirror hg-danmu, since
* the TV cannot reach workers.dev), auto-match by
* title+episode, load XML via the base player's
* RefreshEvent.danmaku(url). Manual pick is our own
* glass list. */
private static final String[] DM_BASES = {
"https://hg-danmu.pages.dev/87654321",
"https://xingmu-danmu.h1353244167.workers.dev/87654321"};
/** v8.21.18 boss: 智能跳过片头片尾第一档. Clicking
* 跳过片头/跳过片尾 remembers this drama's position
* (by clean title, persisted); later episodes auto-seek
* past the opening and auto-next at the ending.
* Long-press (base reset) clears the remembered value.
* Setting switch in home settings (smartSkip, default on). */
private String skipAppliedKey = "";
private final java.util.Set<String> skipDoneKeys =
        new java.util.HashSet<>();
private String skipEndedKey = "";
private final java.util.Set<String> skipEndingArmedKeys =
        new java.util.HashSet<>();
private Object playersObj() {
Class<?> c = getClass();
while (c != null) {
try {
java.lang.reflect.Field f =
c.getDeclaredField("mPlayers");
f.setAccessible(true);
return f.get(this);
} catch (Throwable ignored) { c = c.getSuperclass(); }
}
return null;
}
private long playerLong(String method) {
try {
Object p = playersObj();
if (p == null) return -1;
Object v = p.getClass().getMethod(method).invoke(p);
return v instanceof Number
? ((Number) v).longValue() : -1;
} catch (Throwable t) { return -1; }
}
private boolean smartSkipOn() {
return true; // v8.21.20 boss: not in settings, always on
}

/** v8.21.20 boss: 1.25倍速按了没反应。底座 speed chip
* 点击不可靠，自己接管: 点击循环倍速并提示。 */
private View speedBtn;
private void hookSpeedChip(View control) {
try {
View v = byName("speed");
if (v == null || !isDescendant(v, control)) {
// fallback: chip whose text is a speed number
java.util.List<View> all = new java.util.ArrayList<>();
collectSpeed(control, all);
if (!all.isEmpty()) v = all.get(0);
}
if (v == null) return;
speedBtn = v;
if ("hgspeed".equals(v.getTag())) return;
v.setTag("hgspeed");
v.setOnClickListener(view -> cycleSpeed(view));
} catch (Throwable ignored) {}
}
private void collectSpeed(View v, java.util.List<View> out) {
if (v instanceof TextView) {
String t = String.valueOf(((TextView) v).getText()).trim();
if (t.matches("\\d+(\\.\\d+)?")) out.add(v);
}
if (v instanceof ViewGroup) {
ViewGroup g = (ViewGroup) v;
for (int i = 0; i < g.getChildCount(); i++)
collectSpeed(g.getChildAt(i), out);
}
}
private void cycleSpeed(View view) {
try {
Object p = playersObj();
if (p == null) return;
float cur = 1f;
try { cur = ((Number) p.getClass()
.getMethod("getSpeed").invoke(p)).floatValue(); }
catch (Throwable ignored) {}
float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f};
float next = speeds[0];
for (float sp : speeds) if (sp > cur + 0.01f) { next = sp; break; }
Object r = p.getClass().getMethod("setSpeed", float.class)
.invoke(p, next);
String label = r instanceof String && !((String) r).isEmpty()
? (String) r
: (next == Math.round(next)
? String.valueOf((int) next) + ".00"
: String.valueOf(next));
if (view instanceof TextView)
((TextView) view).setText(label);
showTip("倍速 " + label + "x");
} catch (Throwable ignored) {}
}
private void hookSkipChips(View control) {
hookSkipChip("opening", true);
hookSkipChip("ending", false);
}
private void hookSkipChip(String id, boolean opening) {
View v = byName(id);
if (v == null || "hgskip".equals(v.getTag())) return;
View.OnClickListener orig = clickOf(v);
if (orig == null) return;
v.setTag("hgskip");
v.setOnClickListener(view -> {
try {
// v8.21.40: capture position BEFORE any base handler.
// Base ending click only records ending=remaining into
// History + end-trim (it does not skip now); combined
// with our tick that made a bad ending point chain
// through every episode. Ending is ours alone now:
// manual click always goes to next episode once, and
// only a sane credits length is remembered.
long pos = playerLong("getPosition");
long dur = playerLong("getDuration");
String title = cleanSearchTitle(dramaTitle());
if (opening) {
orig.onClick(view);
if (title.isEmpty() || pos < 5000 || pos > 600000
|| dur <= 0 || pos >= dur / 3) return;
getSharedPreferences("hg_skip", MODE_PRIVATE).edit()
.putLong("op|" + title, pos).apply();
showTip("已记住本剧片头，后续集自动跳过");
return;
}
long remaining = dur - pos;
boolean sane = dur > 0 && pos > dur / 2
&& remaining >= 30000 && remaining <= 600000
&& remaining < dur / 3;
if (sane && !title.isEmpty()) {
getSharedPreferences("hg_skip", MODE_PRIVATE).edit()
.putLong("ed|" + title, remaining).apply();
showTip("已记住本剧片尾，后续集自动下一集");
} else if (remaining > 0 && remaining < 30000) {
// Already at the very end: skip now, remember
// nothing (a tiny/odd point must not poison
// later episodes).
showTip("跳过片尾，下一集");
} else {
showTip("本集剩余太长，未记录片尾，下一集");
}
clearBaseEnding();
resetSkipChipText("ending", "跳过片尾");
skipEndedKey = title + "|" + danmakuKey();
skipEndingArmedKeys.remove(skipEndedKey);
nextEpisodeNow();
} catch (Throwable ignored) {}
});
final View.OnLongClickListener origLong = longClickOf(v);
v.setOnLongClickListener(view -> {
try {
String title = cleanSearchTitle(dramaTitle());
// v8.21.19 boss: 长按清除不了。根因 return false 时
// 松手又触发 onClick，把刚清除的位置重新记住。
// 清除片头+片尾两条记忆并消费长按。
getSharedPreferences("hg_skip", MODE_PRIVATE).edit()
.remove("op|" + title).remove("ed|" + title).commit();
skipAppliedKey = ""; skipEndedKey = "";
skipDoneKeys.clear(); skipEndingArmedKeys.clear();
// v8.21.20 boss: 提示已清除但时间还在。04:52 是底座
// opening/ending chip 显示的已设时间，底座自己的记忆
// 没清。调用底座原长按重置，并把两个 chip 文字恢复
// 跳过片头/跳过片尾，界面同步消失。
try { if (origLong != null) origLong.onLongClick(view); }
catch (Throwable ignored) {}
clearBaseEnding();
resetSkipChipText("opening", "跳过片头");
resetSkipChipText("ending", "跳过片尾");
showTip("已清除本剧片头片尾记忆");
} catch (Throwable ignored) {}
return true;
});
// v8.21.19 boss: 聚焦跳过按钮时提示长按清除
final View.OnFocusChangeListener prevFocus =
v.getOnFocusChangeListener();
v.setOnFocusChangeListener((view, has) -> {
if (prevFocus != null) prevFocus.onFocusChange(view, has);
if (!has || !smartSkipOn()) return;
try {
String title = cleanSearchTitle(dramaTitle());
android.content.SharedPreferences sp =
getSharedPreferences("hg_skip", MODE_PRIVATE);
if (sp.getLong("op|" + title, 0) > 0
|| sp.getLong("ed|" + title, 0) > 0)
showTip("长按可清除本剧片头片尾记忆");
} catch (Throwable ignored) {}
});
}
private void clearBaseEnding() {
try {
Class<?> c = getClass();
while (c != null) {
try {
java.lang.reflect.Field f = c.getDeclaredField("mVod");
f.setAccessible(true);
Object vod = f.get(this);
if (vod != null) vod.getClass()
.getMethod("setEnding", long.class)
.invoke(vod, 0L);
return;
} catch (NoSuchFieldException e) { c = c.getSuperclass(); }
}
} catch (Throwable ignored) {}
}
private void nextEpisodeNow() {
Class<?> c = getClass();
while (c != null) {
try {
java.lang.reflect.Method m =
c.getDeclaredMethod("onNext", boolean.class);
m.setAccessible(true);
m.invoke(this, true);
return;
} catch (NoSuchMethodException e) {
c = c.getSuperclass();
} catch (Throwable t) { break; }
}
View next = byName("next");
if (next != null) next.performClick();
}
private void smartSkipTick() {
try {
if (!smartSkipOn()) return;
String title = cleanSearchTitle(dramaTitle());
if (title.isEmpty()) return;
long pos = playerLong("getPosition");
long dur = playerLong("getDuration");
if (pos < 0 || dur <= 0) return;
android.content.SharedPreferences sp =
getSharedPreferences("hg_skip", MODE_PRIVATE);
String key = title + "|" + danmakuKey();
long op = sp.getLong("op|" + title, 0);
if (op > 600000) {
sp.edit().remove("op|" + title).apply();
op = 0;
}
// v8.21.29: never seek during buffering/settle, never
// re-seek an episode already skipped (progress乱跳).
if (op > 1000 && pos > 3000 && pos < op - 2000
&& dur > op + 5000
&& !skipDoneKeys.contains(key)) {
skipDoneKeys.add(key);
skipAppliedKey = key;
Object p = playersObj();
p.getClass().getMethod("seekTo", long.class)
.invoke(p, op);
showTip("已智能跳过片头");
return;
}
long ed = sp.getLong("ed|" + title, 0);
// v8.21.40 self-heal bad remembered ending: too
// small/large, or at least half this episode, can
// never be a real credits length -> drop it and
// clear the base History ending too.
if (ed > 0 && (ed < 15000 || ed > 600000
|| ed >= dur / 2)) {
sp.edit().remove("ed|" + title).apply();
clearBaseEnding();
ed = 0;
}
if (ed >= 15000 && ed < dur / 3) {
long remaining = dur - pos;
// Arm only after seeing this episode play before
// the ending zone; an episode that starts/resumes
// already inside the zone never auto-ends, which
// stops the instant-end chain. Once per episode.
if (remaining > ed + 3000) {
skipEndingArmedKeys.add(key);
} else if (remaining <= ed && remaining > 0
&& pos > dur / 2 && pos > 60000
&& skipEndingArmedKeys.contains(key)
&& !key.equals(skipEndedKey)) {
skipEndedKey = key;
skipEndingArmedKeys.remove(key);
showTip("已智能跳过片尾，下一集");
nextEpisodeNow();
}
}
} catch (Throwable ignored) {}
}
private void hookDanmakuButton(View control) {
java.util.List<View> all = new java.util.ArrayList<>();
collectDanmaku(control, all);
View baseBtn = null;
View byId = byName("danmaku");
if (byId!= null && isDescendant(byId, control)
&& byId instanceof TextView) baseBtn = byId;
for (View v: all) {
String txt = String.valueOf(
((TextView) v).getText()).trim();
boolean niu = txt.contains("(牛)")
|| txt.contains("（牛）");
if (niu) {
// injected original entry: permanently hidden,
// never clicked (v8.21.14 boss: delete it)
v.setVisibility(View.GONE);
v.setFocusable(false);
v.setClickable(false);
} else if (baseBtn == null) {
baseBtn = v;
}
}
if (baseBtn == null) return;
baseBtn.setFocusable(true);
baseBtn.setClickable(true);
baseBtn.setVisibility(View.VISIBLE);
if (baseBtn!= danmakuBtn) {
danmakuBtn = baseBtn;
danmakuBtnBase = "弹幕";
danmakuBtn.setOnClickListener(v -> {
if (danmakuOn) {
setDanmakuOff();
showTip("弹幕已关闭");
} else {
danmakuOn = true;
dmRememberOn(true);
hideControlNow();
showDanmakuViews();
applyDanmakuSettings();
paintDanmakuBtn();
startOwnDanmaku(true);
}
});
}
paintDanmakuBtn();
ensureDanmakuSettingsBtn(baseBtn);
}

private void hideControlNow() {
try {
View control = byName("control");
if (control != null) control.setVisibility(View.GONE);
controlWasVisible = false;
Class<?> c = getClass();
while (c != null) {
try {
java.lang.reflect.Method m = c.getDeclaredMethod("hideControl");
m.setAccessible(true);
m.invoke(this);
break;
} catch (NoSuchMethodException e) { c = c.getSuperclass(); }
}
} catch (Throwable ignored) {}
}

private void paintDanmakuBtn() {
if (danmakuBtn instanceof TextView) {
String want = danmakuBtnBase
+ (danmakuOn? "·开": "·关");
TextView t = (TextView) danmakuBtn;
if (!want.equals(String.valueOf(t.getText())))
t.setText(want);
t.setSingleLine(true);
t.setMinWidth(Glass.dp(this, 104));
}
}

private void setDanmakuOff() {
danmakuOn = false;
dmRememberOn(false);
danmakuAutoPending = false;
paintDanmakuBtn();
try {
View video = byName("video");
if (video!= null) hideDanmakuViews(video);
} catch (Throwable ignored) {}
}

private void showDanmakuViews() {
try {
View video = byName("video");
if (video!= null) showDanmakuViews(video);
} catch (Throwable ignored) {}
}

private void showDanmakuViews(View v) {
if (v.getClass().getName().contains("DanmakuView")) {
v.setVisibility(View.VISIBLE);
try {
v.getClass().getMethod("show").invoke(v);
} catch (Throwable ignored) {}
}
if (v instanceof ViewGroup) {
ViewGroup g = (ViewGroup) v;
for (int i = 0; i < g.getChildCount(); i++)
showDanmakuViews(g.getChildAt(i));
}
}

private void hideDanmakuViews(View v) {
if (v.getClass().getName().contains("DanmakuView")) {
try {
v.getClass().getMethod("hide").invoke(v);
} catch (Throwable ignored) {}
v.setVisibility(View.INVISIBLE);
}
if (v instanceof ViewGroup) {
ViewGroup g = (ViewGroup) v;
for (int i = 0; i < g.getChildCount(); i++)
hideDanmakuViews(g.getChildAt(i));
}
}

private String danmakuKey() {
String badge = "";
if (playingEpPos >= 0 && playingEpPos < epNumbers.size())
badge = epNumbers.get(playingEpPos);
if (badge.isEmpty() && currentEpisode!= null)
badge = currentEpisode.replaceAll("[^0-9上下中]", "");
return cleanSearchTitle(dramaTitle()) + "|" + badge;
}

// v8.22.09 boss: manually picked source sticks for THIS
// episode only: return + re-enter same episode reloads the
// manual source, never auto-matches another; next episode
// (different key) auto-matches as before. Persisted so it
// survives leaving playback / activity recreation.
private void dmSaveManual(String key, DmCand c) {
try {
getSharedPreferences("hg_danmaku", MODE_PRIVATE).edit()
.putString("manual|" + key,
c.url + "\n" + c.anime + "\n" + c.epTitle + "\n"
+ (c.base == null ? "" : c.base)).commit();
} catch (Throwable ignored) {}
}
private DmCand dmManualCand(String key) {
try {
String v = getSharedPreferences("hg_danmaku", MODE_PRIVATE)
.getString("manual|" + key, "");
if (v == null || v.isEmpty()) return null;
String[] f = v.split("\n", -1);
if (f.length < 3 || f[0].isEmpty()) return null;
DmCand hit = dmXmlCache.get(key);
if (hit != null && f[0].equals(hit.url) && hit.xml != null)
return hit;
DmCand c = new DmCand();
c.url = f[0]; c.anime = f[1]; c.epTitle = f[2];
c.base = f.length > 3 && !f[3].isEmpty() ? f[3] : DM_BASES[0];
c.score = 999;
int cc = dmCachedCount(c.url);
if (cc > 0) c.count = cc;
return c;
} catch (Throwable t) { return null; }
}
private void dmRememberOn(boolean on) {
try {
String title = cleanSearchTitle(dramaTitle());
if (title.isEmpty()) return;
getSharedPreferences("hg_danmaku", MODE_PRIVATE)
.edit().putBoolean("on|" + title, on).apply();
} catch (Throwable ignored) {}
}
private boolean dmRememberedOn() {
try {
String title = cleanSearchTitle(dramaTitle());
return !title.isEmpty() && getSharedPreferences(
"hg_danmaku", MODE_PRIVATE)
.getBoolean("on|" + title, false);
} catch (Throwable t) { return false; }
}
/** v8.21.40 boss: once danmaku opened for a drama,
 * every later episode auto-opens (cloud auto-match,
 * same settings); turning it off stops that. State
 * is remembered per drama title, never across dramas.
 * Old logic kept danmakuOn only in this activity and
 * fullscreen tick never synced the new episode, so
 * next episode silently had no danmaku. */
private void maybeAutoDanmakuForEpisode() {
try {
if (danmakuAutoPending) return;
String key = danmakuKey();
if (key.equals(dmDismissedKey)) return;
if (key.endsWith("|") || key.startsWith("|")) return;
if (!danmakuOn) {
if (!dmRememberedOn()) return;
danmakuOn = true;
showDanmakuViews();
applyDanmakuSettings();
paintDanmakuBtn();
}
if (key.equals(danmakuMatchedKey)) return;
startOwnDanmaku(false);
} catch (Throwable ignored) {}
}

/** One search candidate: anime + episode + source url. */
private static class DmCand {
String anime, epTitle, url, base;
int score;
boolean iface; // v8.21.25 boss: 接口配置弹幕地址 (direct XML/JSON
// or danmu-api base from base Result/Players.getDanmakus),
// raced in parallel with our cloud 17-source search.
String dmTitle, dmBadge;
volatile int count = -1; // real <d p= count, -1 unknown
volatile String xml; // v8.21.19 cached XML: load/color/area
// reuse locally, never re-download (was fetched 3x)
// v8.21.27 boss: 点选没反应/笼统加载慢. viaApi = fetch via
// base comment endpoint (iface sub-candidates: renren etc,
// was direct-fetching the play page then searching it as an
// api base for 90s). unresolved = hongguo 待解析, no real
// XML exists (comment API 400s instantly, measured).
boolean viaApi, unresolved;
volatile String failReason = "";
volatile boolean fetching = false;
volatile boolean quickFailed = false; // v8.22.11 quick count-probe timed out; manual pick may retry full
}
// v8.21.19: prefetch + local XML cache/server
private static final java.util.Map<String, DmCand>
dmXmlCache = new java.util.concurrent.ConcurrentHashMap<>();
private static final java.util.Map<String,
java.util.List<DmCand>> dmCandCache =
new java.util.concurrent.ConcurrentHashMap<>();
// v8.22.12 REGRESSION: singleton current/manual fallback
// overwrote dmLastCands (20 sources -> 1) and background fill
// failing left the 1-source list forever. Merge by URL,
// never shrink a known list for the same episode.
private java.util.List<DmCand> dmMergeCands(
java.util.List<DmCand> a, java.util.List<DmCand> b) {
java.util.List<DmCand> out = new java.util.ArrayList<>();
java.util.Set<String> seen = new java.util.HashSet<>();
if (a != null) for (DmCand c : a)
if (c != null && c.url != null && seen.add(c.url)) out.add(c);
if (b != null) for (DmCand c : b)
if (c != null && c.url != null && seen.add(c.url)) out.add(c);
return out;
}
private void dmSetLastCands(String key,
java.util.List<DmCand> list) {
if (list == null || list.isEmpty()) return;
java.util.List<DmCand> merged = list;
if (key != null && key.equals(dmLastKey)
&& dmLastCands != null)
merged = dmMergeCands(
(java.util.List<DmCand>) dmLastCands, list);
java.util.List<DmCand> cached = dmCandCache.get(key);
if (cached != null) merged = dmMergeCands(cached, merged);
dmSortCands(merged);
dmLastCands = merged; dmLastKey = key;
if (merged.size() > 1) dmCandCache.put(key, merged);
}
// v8.22.14 REGRESSION ROOT (boss: still 1 source, 2 builds):
// a poisoned singleton list in dmCandCache made dmSearch
// return it instantly without ever searching, so the fill
// "succeeded" with 1 source forever; manual-source paths
// also never populate the list. Fill now force-searches
// fresh, retries, and failure shows a retry row.
private static final java.util.Set<String> dmFilling =
java.util.Collections.newSetFromMap(
new java.util.concurrent.ConcurrentHashMap<>());
private static final java.util.Map<String, Long> dmFillAt =
new java.util.concurrent.ConcurrentHashMap<>();
private volatile boolean dmFillFailed = false;
private void dmFillFullCands(String key) {
dmFillFullCands(key, false);
}
private void dmFillFullCands(String key, boolean force) {
if (key == null || key.endsWith("|")) return;
long now = System.currentTimeMillis();
Long last = dmFillAt.get(key);
if (!force && last != null && now - last < 60000
&& ((dmLastCands != null && dmLastCands.size() > 1)
|| dmFillFailed)) return; // fail: retry row forces
if (!dmFilling.add(key)) return;
dmFillAt.put(key, now);
final String t0 = cleanSearchTitle(dramaTitle());
final String b0 = key.contains("|")
? key.substring(key.indexOf('|') + 1) : "";
dmBg(() -> {
try {
java.util.List<DmCand> full = null;
for (int i = 0; i < 3; i++) {
full = dmSearch(t0, b0, true);
if (full != null && full.size() > 1) break;
if (i < 2) {
try { Thread.sleep(1500L * (i + 1)); }
catch (Throwable ig) {}
}
}
if (full == null || full.size() <= 1) {
dmFillFailed = true;
main.post(() -> {
if (dmPickPanel != null && key.equals(danmakuKey()))
showDmPickPanel(
(java.util.List<DmCand>) dmLastCands,
key, danmakuSetBtn);
});
return;
}
dmFillFailed = false;
final java.util.List<DmCand> ffull = full;
main.post(() -> {
dmSetLastCands(key, ffull);
if (dmPickPanel != null && key.equals(danmakuKey()))
showDmPickPanel(
(java.util.List<DmCand>) dmLastCands,
key, danmakuSetBtn);
});
} finally { dmFilling.remove(key); }
}, "hg-dm-fill");
}
private String dmPrefetchKey = "";
private String dmHiddenKey = "";
private long dmPrefetchAt = 0;
private static volatile byte[] dmServeBytes;
private static volatile int dmServePort = 0;
private static int dmServeSeq = 0;
/** Serve cached XML on loopback so the player loads it
* instantly instead of re-downloading from cloud. */
private static synchronized String dmServe(String xml) {
try {
dmServeBytes = xml.getBytes("UTF-8");
if (dmServePort == 0) {
java.net.ServerSocket ss =
new java.net.ServerSocket(0, 8,
java.net.InetAddress.getByName("127.0.0.1"));
dmServePort = ss.getLocalPort();
Thread t = new Thread(() -> {
while (true) {
try {
java.net.Socket c = ss.accept();
new Thread(() -> {
try {
java.io.InputStream in = c.getInputStream();
byte[] buf = new byte[2048];
in.read(buf);
byte[] body = dmServeBytes;
java.io.OutputStream out = c.getOutputStream();
out.write(("HTTP/1.1 200 OK\r\nContent-Type: "
+ "text/xml; charset=utf-8\r\nContent-Length: "
+ body.length + "\r\nConnection: close\r\n\r\n")
.getBytes("UTF-8"));
out.write(body); out.flush(); c.close();
} catch (Throwable ignored) {}
}).start();
} catch (Throwable ignored) { break; }
}
}, "hg-dm-serve");
t.setDaemon(true); t.start();
}
return "http://127.0.0.1:" + dmServePort
+ "/dm" + (++dmServeSeq) + ".xml";
} catch (Throwable t) { return ""; }
}
/** Thin huge XML evenly (14k -> ~6k) for 32-bit TV
* render smoothness; coverage over whole episode kept. */
static String dmThin(String xml, int max) {
int n = dmCountXml(xml);
if (n <= max) return xml;
double step = (double) n / max;
StringBuilder sb = new StringBuilder(xml.length() / 2);
int i = 0, idx = 0; double next = 0;
while (true) {
int a = xml.indexOf("<d p=", i);
if (a < 0) { sb.append(xml.substring(i)); break; }
int b = xml.indexOf("</d>", a);
if (b < 0) { sb.append(xml.substring(i)); break; }
b += 4;
if (idx >= next) { sb.append(xml, i, b); next += step; }
else sb.append(xml, i, a);
i = b; idx++;
}
return sb.toString();
}

private static String normDm(String t) {
return t == null? "": t.replaceAll(
"[\\s\\p{Punct}·：:，,。！？!?《》\\[\\]()（）_-]", "")
.toLowerCase();
}

/** Score an anime title from the danmu API, e.g.
* 后会友期(2026)from migu. -1 = reject. */
static int dmAnimeScore(String animeTitle, String title) {
if (animeTitle == null) return -1;
String core = animeTitle
.replaceAll("\\(\\d{4}\\)", "")
.replaceAll("【[^】]*】", "")
.replaceAll("(?i)from\\s*\\S+", "").trim();
String nc = normDm(core), nt = normDm(title);
if (nt.isEmpty() || nc.isEmpty()) return -1;
int score;
if (nc.equals(nt)) score = 70;
else if (nc.contains(nt) || nt.contains(nc)) score = 45;
else return -1;
String yr = String.valueOf(java.util.Calendar
.getInstance().get(java.util.Calendar.YEAR));
if (animeTitle.contains(yr)) score += 8;
if (animeTitle.contains("综艺")
|| animeTitle.contains("电视剧")
|| animeTitle.contains("国产剧")
|| animeTitle.contains("电影")) score += 6;
if (animeTitle.contains("动漫")
&&!title.contains("动漫")) score -= 8;
// v8.21.16 胜意昭华 vs 胜意昭华国际版: plain edition
// must win automatically; variant suffixes penalised
// unless the drama title itself carries them.
for (String var: new String[]{"国际版", "海外版",
"港版", "台版", "粤语版", "国语版", "英文版",
"特别版", "加长版", "删减版", "预告", "花絮"})
if (core.contains(var) &&!title.contains(var))
score -= 18;
// richer danmaku sources first
String low = animeTitle.toLowerCase();
if (low.contains("tencent") || low.contains("qq")) score += 4;
else if (low.contains("qiyi") || low.contains("iqiyi")) score += 4;
else if (low.contains("youku")) score += 3;
else if (low.contains("mgtv") || low.contains("mango")) score += 3;
else if (low.contains("bilibili") || low.contains("bili")) score += 3;
return score;
}

/** Episode match: badge like 3上 / 12; -1 reject, else bonus. */
static int dmEpScore(String epTitle, String badge) {
String num = badge == null? ""
: badge.replaceAll("[^0-9]", "");
if (num.isEmpty()) return 20; // movie: any single ep
int want = Integer.parseInt(num);
String suf = badge.replaceAll("[^上下中]", "");
java.util.regex.Matcher m = java.util.regex.Pattern
.compile("第\\s*(\\d{1,4})\\s*[集话期]\\s*[（(]?\\s*([上下中])?")
.matcher(epTitle == null? "": epTitle);
while (m.find()) {
if (Integer.parseInt(m.group(1))!= want) continue;
String s2 = m.group(2) == null? "": m.group(2);
if (!suf.isEmpty() &&!s2.isEmpty()
&&!suf.equals(s2)) continue;
return 40 + (!suf.isEmpty() && suf.equals(s2)? 10: 0);
}
// v8.21.21: aiyifan etc give bare episode titles
// ("01"/"02"/"【aiyifan】 03") -- old regex rejected
// every one, whole sources silently vanished.
String et = epTitle == null ? "" : epTitle
.replaceAll("【[^】]*】", " ").trim();
java.util.regex.Matcher m2 = java.util.regex.Pattern
.compile("(?i)(?:^|\\s)(?:EP?\\s*)?0*(\\d{1,4})\\s*$")
.matcher(et);
if (m2.find() && Integer.parseInt(m2.group(1)) == want)
return 38;
java.util.regex.Matcher m3 = java.util.regex.Pattern
.compile("(?i)S\\d{1,2}E0*(\\d{1,4})").matcher(et);
if (m3.find() && Integer.parseInt(m3.group(1)) == want)
return 38;
return -1;
}

/** v8.21.17: platform name from animeTitle, e.g.
* 胜意昭华(2026)【电视剧】from 360 · 【imgo】 -> 芒果TV */
static String dmSourceName(String animeTitle) {
if (animeTitle == null) return "未知源";
String low = animeTitle.toLowerCase();
if (low.contains("imgo") || low.contains("mgtv")
|| low.contains("mango") || animeTitle.contains("芒果"))
return "芒果TV";
if (low.contains("tencent") || low.contains("qq")
|| animeTitle.contains("腾讯")) return "腾讯视频";
if (low.contains("qiyi") || low.contains("iqiyi")
|| animeTitle.contains("爱奇艺")) return "爱奇艺";
if (low.contains("youku") || animeTitle.contains("优酷"))
return "优酷";
if (low.contains("bilibili") || low.contains("bili")
|| animeTitle.contains("哔哩")) return "哔哩哔哩";
if (low.contains("migu") || animeTitle.contains("咪咕"))
return "咪咕视频";
if (low.contains("sohu") || animeTitle.contains("搜狐"))
return "搜狐视频";
if (low.contains("le.com") || low.contains("letv")
|| animeTitle.contains("乐视")) return "乐视视频";
if (low.contains("hongguo") || animeTitle.contains("红果"))
return "红果短剧";
if (low.contains("renren") || animeTitle.contains("人人"))
return "人人视频";
if (low.contains("aiyifan")) return "爱一帆";
if (low.contains("xigua") || animeTitle.contains("西瓜"))
return "西瓜视频";
if (low.contains("dandan")) return "弹弹play";
if (low.contains("maiduidui")) return "埋堆堆";
java.util.regex.Matcher m = java.util.regex.Pattern
.compile("(?i)from\\s*(\\S+)").matcher(animeTitle);
if (m.find()) return m.group(1);
return "弹幕源";
}
static int dmCountXml(String xml) {
if (xml == null) return 0;
int n = 0, i = 0;
while ((i = xml.indexOf("<d p=", i)) >= 0) { n++; i += 5; }
return n;
}
/** v8.21.27: human source label, iface sub-source named. */
static String dmCandLabel(DmCand c) {
if (c.iface && c.viaApi)
return "接口弹幕·" + dmSourceName(c.anime);
if (c.iface) return "接口弹幕";
return "云端·" + dmSourceName(c.anime);
}
/** Real sources first by score, 待解析 always last. */
static void dmSortCands(java.util.List<DmCand> list) {
list.sort((x, y) -> {
if (x.unresolved != y.unresolved)
return x.unresolved ? 1 : -1;
boolean xg = x.count > 0, yg = y.count > 0;
if (xg != yg) return xg ? -1 : 1;
long xh = dmHealth.getOrDefault(dmSourceName(x.anime), 0L);
long yh = dmHealth.getOrDefault(dmSourceName(y.anime), 0L);
boolean xok = System.currentTimeMillis() - xh < 3600000;
boolean yok = System.currentTimeMillis() - yh < 3600000;
if (xok != yok) return xok ? -1 : 1;
return y.score - x.score;
});
}
/** Danmaku work runs below playback/UI priority so search
* and XML downloads do not stall the picture (boss:
* 搜索弹幕时播放暂停卡一下; no code paused the player --
* main-thread XML thin/colorize/bytes + thread/bandwidth
* contention did). */
private void dmBg(Runnable r, String name) {
Thread t = new Thread(r, name);
t.setPriority(3); t.setDaemon(true); t.start();
}
private final java.util.concurrent.atomic.AtomicInteger
dmLoadSeq = new java.util.concurrent.atomic.AtomicInteger();
private volatile DmCand dmLoadingCand = null;

/** v8.21.20 boss: 颜色切换没有用。Filter 注册时机/
* bitmap 缓存让颜色不生效。改本地重写 XML 每条弹幕
* p 属性第4字段(颜色十进制)，彩色=原样。 */
static String dmColorize(String xml, int colorIdx) {
int[] cols = {0, 0xFFFFFF, 0xFFD54F, 0x4DD0E1};
if (xml == null || colorIdx <= 0 || colorIdx >= cols.length)
return xml;
String col = String.valueOf(cols[colorIdx]);
StringBuilder sb = new StringBuilder(xml.length());
int i = 0;
while (true) {
int a = xml.indexOf("<d p=\"", i);
if (a < 0) { sb.append(xml.substring(i)); break; }
int pStart = a + 6;
int pEnd = xml.indexOf('"', pStart);
if (pEnd < 0) { sb.append(xml.substring(i)); break; }
String[] f = xml.substring(pStart, pEnd).split(",", -1);
if (f.length >= 4) f[3] = col;
sb.append(xml, i, pStart);
sb.append(String.join(",", f));
i = pEnd;
}
return sb.toString();
}
private int dmColorIdx() {
int[] v = dmTemp != null ? dmTemp : dmSaved();
return v[1];
}
private String dmInfoTip(DmCand c) {
int total = dmLastCands == null ? 1 : dmLastCands.size();
return "弹幕源：" + dmCandLabel(c)
+ " · 共" + total + "个匹配源 · "
+ (c.count > 0 ? c.count + "条弹幕" : "弹幕已加载")
+ "（弹幕设置里可换源）";
}
/** Search candidates on both bases in parallel (first
* non-empty wins); keep ALL sources (boss: only 2 shown
* -- dedupe was collapsing mirrors and exact filter hid
* variants; now only exact same URL dedupes). */
private volatile boolean dmLastSearchFailed = false;
// v8.22.09 healthy-source-first: last successful fetch time
// per platform, boosts sort so working sources list first.
private static final java.util.Map<String, Long> dmHealth =
new java.util.concurrent.ConcurrentHashMap<>();
// v8.22.11 boss: source list all 加载中 too slow. Real counts
// are cached per source URL (memory + prefs) so reopening the
// list shows counts instantly with zero probing.
private static final java.util.Map<String, Integer> dmCountCache =
new java.util.concurrent.ConcurrentHashMap<>();
private String dmUrlKey(String url) {
try {
byte[] d = java.security.MessageDigest.getInstance("MD5")
.digest(url.getBytes("UTF-8"));
StringBuilder sb = new StringBuilder();
for (byte b : d) sb.append(String.format("%02x", b));
return sb.toString();
} catch (Throwable t) { return String.valueOf(url.hashCode()); }
}
private int dmCachedCount(String url) {
if (url == null || url.isEmpty()) return -1;
Integer v = dmCountCache.get(url);
if (v != null) return v;
try {
int n = getSharedPreferences("hg_danmaku", MODE_PRIVATE)
.getInt("cnt|" + dmUrlKey(url), -1);
if (n > 0) dmCountCache.put(url, n);
return n;
} catch (Throwable t) { return -1; }
}
private void dmSaveCount(DmCand c) {
if (c == null || c.count <= 0 || c.url == null) return;
dmCountCache.put(c.url, c.count);
if (c.xml != null) dmDiskSave(c);
try {
getSharedPreferences("hg_danmaku", MODE_PRIVATE).edit()
.putInt("cnt|" + dmUrlKey(c.url), c.count).apply();
} catch (Throwable ignored) {}
}
// v8.22.13 boss: 越快越好. Fetched XML persists on TV
// disk (filesDir/dmxml, 24h fresh, cap ~60MB oldest-out)
// so return + re-enter / app restart opens danmaku with
// zero network. Winner per episode remembered too.
private java.io.File dmDiskFile(String url) {
try {
java.io.File d = new java.io.File(getFilesDir(), "dmxml");
if (!d.exists()) d.mkdirs();
return new java.io.File(d, dmUrlKey(url) + ".xml");
} catch (Throwable t) { return null; }
}
private void dmDiskSave(DmCand c) {
if (c == null || c.xml == null || c.url == null) return;
final String url = c.url, xml = c.xml;
dmBg(() -> {
try {
java.io.File f = dmDiskFile(url);
if (f == null) return;
if (f.exists() && f.length() == xml.length()
&& System.currentTimeMillis() - f.lastModified()
< 3600000) return;
java.io.File tmp = new java.io.File(
f.getParentFile(), f.getName() + ".tmp");
java.io.FileOutputStream o =
new java.io.FileOutputStream(tmp);
o.write(xml.getBytes("UTF-8")); o.close();
tmp.renameTo(f);
// cap: oldest out beyond ~60MB
java.io.File[] fs = f.getParentFile().listFiles();
if (fs != null) {
long total = 0;
for (java.io.File x : fs) total += x.length();
java.util.Arrays.sort(fs, (a, b) ->
Long.compare(a.lastModified(), b.lastModified()));
for (java.io.File x : fs) {
if (total <= 60L * 1024 * 1024) break;
total -= x.length(); x.delete();
}
}
} catch (Throwable ignored) {}
}, "hg-dm-disk");
}
/** Background only: load XML from TV disk into cand. */
private boolean dmDiskLoad(DmCand c) {
try {
if (c == null || c.url == null || c.xml != null)
return c != null && c.xml != null;
java.io.File f = dmDiskFile(c.url);
if (f == null || !f.exists() || f.length() == 0)
return false;
if (System.currentTimeMillis() - f.lastModified()
> 24L * 3600000) return false; // stale: refetch
byte[] buf = new byte[(int) f.length()];
java.io.FileInputStream in =
new java.io.FileInputStream(f);
int off = 0, n;
while (off < buf.length
&& (n = in.read(buf, off, buf.length - off)) > 0)
off += n;
in.close();
String xml = new String(buf, 0, off, "UTF-8");
int cnt = dmCountXml(xml);
if (cnt <= 0) { f.delete(); return false; }
c.xml = xml; c.count = cnt; c.failReason = "";
c.quickFailed = false;
return true;
} catch (Throwable t) { return false; }
}
private void dmSaveWinner(String key, DmCand c) {
try {
if (key == null || c == null || c.url == null) return;
getSharedPreferences("hg_danmaku", MODE_PRIVATE).edit()
.putString("win|" + key, c.url + "\n" + c.anime
+ "\n" + c.epTitle + "\n"
+ (c.base == null ? "" : c.base)).apply();
if (c.xml != null) dmDiskSave(c);
} catch (Throwable ignored) {}
}
/** Remembered winner cand (xml read later, background). */
private DmCand dmDiskWinner(String key) {
try {
String v = getSharedPreferences("hg_danmaku", MODE_PRIVATE)
.getString("win|" + key, "");
if (v == null || v.isEmpty()) return null;
String[] f = v.split("\n", -1);
if (f.length < 3 || f[0].isEmpty()) return null;
java.io.File file = dmDiskFile(f[0]);
if (file == null || !file.exists()) return null;
DmCand c = new DmCand();
c.url = f[0]; c.anime = f[1]; c.epTitle = f[2];
c.base = f.length > 3 && !f[3].isEmpty() ? f[3] : DM_BASES[0];
c.score = 998;
int cc = dmCachedCount(c.url);
if (cc > 0) c.count = cc;
return c;
} catch (Throwable t) { return null; }
}
// v8.22.13 prefetch engine: detail page (current/focused
// episode) + next episode while playing. Silent, low
// priority, deduped; manual source and disk winner first,
// else search (cloud shared cache) + exact-first probe.
private static final java.util.Set<String> dmPrefetching =
java.util.Collections.newSetFromMap(
new java.util.concurrent.ConcurrentHashMap<>());
private void dmPrefetchEpisode(String title, String badge) {
try {
if (title == null || title.isEmpty()
|| badge == null || badge.isEmpty()) return;
final String key = title + "|" + badge;
DmCand hit = dmXmlCache.get(key);
if (hit != null && hit.xml != null) return;
if (!dmPrefetching.add(key)) return;
dmBg(() -> {
try {
DmCand mc = dmManualCand(key);
if (mc == null) mc = dmDiskWinner(key);
if (mc != null) {
if (mc.xml == null && !dmDiskLoad(mc))
fetchDmCountOne(mc);
if (mc.xml != null && mc.count > 0) {
dmXmlCache.put(key, mc);
dmSaveWinner(key, mc);
}
return;
}
java.util.List<DmCand> cands = dmCandCache.get(key);
if (cands == null || cands.isEmpty()) {
cands = dmSearch(title, badge);
if (cands == null || cands.isEmpty()) return;
if (cands.size() > 1) dmCandCache.put(key, cands);
}
DmCand w = dmProbe(
new java.util.ArrayList<>(cands), 3, null);
if (w != null) {
dmXmlCache.put(key, w);
dmSaveWinner(key, w);
}
} catch (Throwable ignored) {
} finally { dmPrefetching.remove(key); }
}, "hg-dm-early");
} catch (Throwable ignored) {}
}
private int dmDetailToken = 0;
/** Detail page: prefetch after grid settles (debounced,
* silent -- no 正在查找弹幕 prompt, boss v8.21.28). */
private void dmDetailPrefetchSoon(String badge) {
try {
final String title = cleanSearchTitle(dramaTitle());
if (title.isEmpty() || badge == null || badge.isEmpty())
return;
String key = title + "|" + badge;
DmCand hit = dmXmlCache.get(key);
if ((hit != null && hit.xml != null)
|| dmPrefetching.contains(key)) return;
final int tok = ++dmDetailToken;
main.postDelayed(() -> {
if (tok == dmDetailToken)
dmPrefetchEpisode(title, badge);
}, 1200);
} catch (Throwable ignored) {}
}
/** While playing: prefetch next episode in background. */
private void dmPrefetchNextSoon() {
try {
final String title = cleanSearchTitle(dramaTitle());
final String curKey = danmakuKey();
String next = "";
if (playingEpPos >= 0
&& playingEpPos + 1 < epNumbers.size())
next = epNumbers.get(playingEpPos + 1);
if ((next == null || next.isEmpty())
&& epNumbers.isEmpty()) {
String b = curKey.contains("|")
? curKey.substring(curKey.indexOf('|') + 1) : "";
String num = b.replaceAll("[^0-9]", "");
if (!num.isEmpty())
next = String.valueOf(Integer.parseInt(num) + 1);
}
if (title.isEmpty() || next == null || next.isEmpty())
return;
final String nb = next;
main.postDelayed(() -> {
if (curKey.equals(danmakuKey()))
dmPrefetchEpisode(title, nb);
}, 6000);
} catch (Throwable ignored) {}
}
/** v8.21.21 boss: 好多剧没找到弹幕。云端17源搜索实测
* 13-46秒，超时/失败以前和真无弹幕混为一谈直接报
* 没找到。现在: 失败与真空区分，空结果换搜法重试
* (不带集数参数全集搜、去标点剧名)，都空才报没找到。 */
private final java.util.Map<String,
java.util.concurrent.CompletableFuture<java.util.List<DmCand>>>
dmSearchFlights = new java.util.concurrent.ConcurrentHashMap<>();
private java.util.List<DmCand> dmSearch(String title,
String badge) { return dmSearch(title, badge, false); }
private java.util.List<DmCand> dmSearch(String title,
String badge, boolean fresh) {
// v8.21.23 REGRESSION ROOT: prefetch + manual open ran
// dmSearch twice at once; each attempt hit BOTH bases
// (pages forwards to the same workers origin = 2 identical
// 17-source searches) and empty results retried 3 ways:
// up to 12 origin searches per drama, cloud crushed,
// every drama timed out (boss). Now: single-flight per
// title|badge (manual waits for prefetch), ONE base
// (pages, TV-reachable), no-episode search first so the
// edge-cache key is shared across episodes, workers only
// as transport-failure fallback, no triple retry.
String fk = title + "|" + badge;
java.util.List<DmCand> cached = dmCandCache.get(fk);
// v8.22.14: singleton cache is poison (partial/cold search
// or manual fallback), never authoritative: evict + search.
if (cached != null && cached.size() <= 1) {
dmCandCache.remove(fk); cached = null;
}
if (!fresh && cached != null && !cached.isEmpty())
return cached;
java.util.concurrent.CompletableFuture<java.util.List<DmCand>>
mine = new java.util.concurrent.CompletableFuture<>();
java.util.concurrent.CompletableFuture<java.util.List<DmCand>>
prev = dmSearchFlights.putIfAbsent(fk, mine);
if (prev != null) {
try { return prev.get(75, java.util.concurrent.TimeUnit.SECONDS); }
catch (Throwable t) { return new java.util.ArrayList<>(); }
}
try {
dmLastSearchFailed = false;
java.util.List<DmCand> r = dmSearchBase(DM_BASES[0], title, badge, false, 35);
// v8.21.29: no workers.dev fallback (TV cannot reach
// it; the 20s wait only stretched 正在匹配).
if (r == null) { dmLastSearchFailed = true; r = new java.util.ArrayList<>(); }
r.sort((x, y) -> y.score - x.score);
java.util.List<DmCand> uniq = new java.util.ArrayList<>();
java.util.Set<String> seen = new java.util.HashSet<>();
for (DmCand c : r) if (seen.add(c.url)) uniq.add(c);
if (uniq.size() > 1) dmCandCache.put(fk, uniq);
mine.complete(uniq);
return uniq;
} finally { dmSearchFlights.remove(fk, mine); }
}
private java.util.List<DmCand> dmSearchOnce(String title,
String badge, boolean useEp) {
java.util.concurrent.ExecutorService pool =
java.util.concurrent.Executors.newFixedThreadPool(2);
java.util.List<java.util.concurrent.Future<
java.util.List<DmCand>>> futs = new java.util.ArrayList<>();
for (String base : DM_BASES) {
final String b = base;
futs.add(pool.submit(() -> dmSearchBase(b, title, badge, useEp, 60)));
}
java.util.List<DmCand> best = new java.util.ArrayList<>();
long deadline = System.currentTimeMillis() + 60000;
long firstDoneAt = 0;
while (System.currentTimeMillis() < deadline) {
boolean allDone = true;
for (java.util.concurrent.Future<java.util.List<DmCand>> f
: futs) {
if (!f.isDone()) { allDone = false; continue; }
try {
java.util.List<DmCand> r = f.get();
if (r == null) dmLastSearchFailed = true;
else if (r.size() > best.size()) best = r;
} catch (Throwable ignored) { dmLastSearchFailed = true; }
}
if (!allDone && firstDoneAt == 0
&& futs.stream().anyMatch(f -> f.isDone()))
firstDoneAt = System.currentTimeMillis();
// v8.21.21: workers.dev unreachable from TV hung every
// search to the 95s deadline when pages answered empty.
// One base answered -> other gets 15s grace, then go.
if (best.isEmpty() && firstDoneAt > 0
&& System.currentTimeMillis() - firstDoneAt > 8000) {
dmLastSearchFailed = true;
break;
}
if (!best.isEmpty() && allDone) break;
// first base answered with sources: give the other a
// short grace to return more, then go (speed first)
if (!best.isEmpty()) {
try { Thread.sleep(1500); } catch (Throwable ig) {}
for (java.util.concurrent.Future<java.util.List<DmCand>> f
: futs) if (f.isDone()) try {
java.util.List<DmCand> r = f.get();
if (r != null && r.size() > best.size()) best = r;
} catch (Throwable ignored) {}
break;
}
if (allDone) break;
try { Thread.sleep(200); } catch (Throwable ig) {}
}
pool.shutdownNow();
best.sort((x, y) -> y.score - x.score);
java.util.List<DmCand> uniq = new java.util.ArrayList<>();
java.util.Set<String> seen = new java.util.HashSet<>();
for (DmCand c : best)
if (seen.add(c.url)) uniq.add(c);
if (uniq.size() > 1)
dmCandCache.put(title + "|" + badge, uniq);
return uniq;
}
/** v8.22.11 boss: 20 sources all 加载中, exact season buried.
* Search title strips 第X季, so every season scored alike.
* Boost the season actually playing, sink other seasons and
* 前传 spin-offs the drama title does not name. */
private int dmSeasonAdj(String animeTitle) {
try {
String raw = dramaTitle();
if (raw == null || animeTitle == null) return 0;
int adj = 0;
java.util.regex.Matcher rm = java.util.regex.Pattern
.compile("第([一二三四五六七八九十\\d]+)季").matcher(raw);
java.util.regex.Matcher am = java.util.regex.Pattern
.compile("第([一二三四五六七八九十\\d]+)季").matcher(animeTitle);
boolean rHas = rm.find(), aHas = am.find();
if (rHas && aHas) adj += rm.group(1).equals(am.group(1)) ? 30 : -30;
else if (rHas) adj -= 10;
if (animeTitle.contains("前传") && !raw.contains("前传")) adj -= 20;
if (animeTitle.contains("前传") && raw.contains("前传")) adj += 10;
return adj;
} catch (Throwable t) { return 0; }
}
private java.util.List<DmCand> dmSearchBase(String base,
String title, String badge, boolean useEp, int timeoutSec) {
java.util.List<DmCand> cands = new java.util.ArrayList<>();
try {
String epNum = badge.replaceAll("[^0-9]", "");
String url = base + "/api/v2/search/episodes?anime="
+ java.net.URLEncoder.encode(title, "UTF-8")
+ (!useEp || epNum.isEmpty() ? "" : "&episode=" + epNum);
Fetcher.Result r = Fetcher.getResultLong(url, timeoutSec); // search measured 19-25s assistant-side v8.21.27
if (r == null || !r.ok() || r.text == null
|| !r.text.contains("\"animes\"")) return null; // transport fail != no danmaku
Object parsed = Json.parse(r.text);
java.util.Map<String, Object> root = Json.asMap(parsed);
java.util.List<Object> animes = root == null ? null
: Json.asList(root.get("animes"));
if (animes == null) return null;
for (Object ao : animes) {
java.util.Map<String, Object> a = Json.asMap(ao);
if (a == null) continue;
String at = Json.str(a, "animeTitle");
int as = dmAnimeScore(at, title);
if (as < 0) continue;
as += dmSeasonAdj(at);
java.util.List<Object> eps =
Json.asList(a.get("episodes"));
if (eps == null) continue;
for (Object eo : eps) {
java.util.Map<String, Object> e = Json.asMap(eo);
if (e == null) continue;
String et = Json.str(e, "episodeTitle");
String eu = Json.str(e, "url");
if (eu == null || eu.isEmpty()) continue;
int es = dmEpScore(et, badge);
if (es < 0) continue;
// hongguo 待解析 entries have no real XML yet;
// never let them outrank a real platform source
if (et != null && et.contains("待解析")) es -= 30;
if (at != null && at.contains("短剧")
&& !title.contains("短剧")) es -= 10;
DmCand c = new DmCand();
c.anime = at; c.epTitle = et;
c.url = eu; c.base = base;
c.score = as + es;
// v8.21.27 measured: hongguo 待解析 url is
// hongguo:v1:...__unresolved__, comment API
// 400s in ~1s -- no real XML, never probe it.
int cc0 = dmCachedCount(eu);
if (cc0 > 0) c.count = cc0;
c.unresolved = (et != null && et.contains("待解析"))
|| eu.contains("__unresolved__")
|| !(eu.startsWith("http://")
|| eu.startsWith("https://"));
if (c.unresolved) c.failReason = "待解析·暂不可用";
cands.add(c);
}
}
} catch (Throwable ignored) { return null; }
return cands;
}
/** v8.21.27 boss: serial probing queued every source
* behind the slowest (cloud fetch was 6x45s retries per
* candidate, iface 60s+90s+serial sub-fetches), so usable
* sources sat behind dead ones showing 加载慢. Probe the
* top real candidates in parallel (max 3, 待解析 excluded),
* first real XML wins, losers stop retrying. */
private DmCand dmProbe(java.util.List<DmCand> cands,
int maxParallel,
java.util.function.Consumer<DmCand> onWin) {
java.util.List<DmCand> real = new java.util.ArrayList<>();
for (DmCand c : cands) if (!c.unresolved) real.add(c);
// v8.21.30: probing the interface candidate runs the
// spider search in-process (freeze + white bar). When a
// cloud candidate exists, auto-probe cloud only; the
// interface row stays in the pick list for manual use.
// No cloud candidate -> probe interface as before.
boolean hasCloud = false;
for (DmCand c : real) if (!c.iface) { hasCloud = true; break; }
if (hasCloud) real.removeIf(c -> c.iface);
dmSortCands(real);
java.util.List<DmCand> top = new java.util.ArrayList<>();
for (DmCand c : real) {
if (top.size() >= 6) break;
top.add(c);
}
if (top.isEmpty()) return null;
java.util.concurrent.atomic.AtomicReference<DmCand> win =
new java.util.concurrent.atomic.AtomicReference<>();
java.util.concurrent.atomic.AtomicBoolean stop =
new java.util.concurrent.atomic.AtomicBoolean();
java.util.concurrent.CountDownLatch latch =
new java.util.concurrent.CountDownLatch(top.size());
java.util.concurrent.ExecutorService pool =
java.util.concurrent.Executors.newFixedThreadPool(
Math.max(1, Math.min(maxParallel, top.size())));
for (DmCand c : top) {
pool.submit(() -> {
try {
if (!stop.get()) {
fetchDmCountOne(c, stop);
if (c.count > 0 && c.xml != null
&& win.compareAndSet(null, c)) {
stop.set(true);
if (onWin != null) onWin.accept(c);
}
}
} catch (Throwable ignored) {
} finally { latch.countDown(); }
});
}
pool.shutdown();
try {
long probeDeadline = System.currentTimeMillis() + 50000;
while (win.get() == null
&& System.currentTimeMillis() < probeDeadline
&& !latch.await(100,
java.util.concurrent.TimeUnit.MILLISECONDS)) {}
} catch (Throwable ignored) {}
return win.get();
}
/** v8.21.19 prefetch: while watching (danmaku off too),
* search + fetch best XML in background after playback
* settles, so opening danmaku is instant from cache. */
private void dmPrefetchTick() {
try {
// v8.21.28 boss: opening DETAIL showed 正在查找弹幕 + very
// laggy. Prefetch search/probe must NOT run on detail page;
// only fullscreen playback, after settle, background.
View vfs = byName("video");
boolean fullscreen = vfs != null
        && vfs.getWidth() > Glass.dp(this, 700);
if (!fullscreen) { dmPrefetchAt = 0; return; }
if (!danmakuOn && !danmakuKey().equals(dmHiddenKey)) {
dmHiddenKey = danmakuKey();
View video = byName("video");
if (video != null) hideDanmakuViews(video);
}
String key = danmakuKey();
if (key.endsWith("|") || key.equals(dmPrefetchKey)
|| dmXmlCache.containsKey(key)) return;
long now = System.currentTimeMillis();
if (dmPrefetchAt == 0) { dmPrefetchAt = now; return; }
if (now - dmPrefetchAt < (danmakuOn ? 1500 : 6000)) return;
dmPrefetchKey = key; dmPrefetchAt = 0;
final String title = cleanSearchTitle(dramaTitle());
final String badge = key.substring(key.indexOf('|') + 1);
dmBg(() -> {
try {
DmCand mc = dmManualCand(key);
if (mc != null) {
if (mc.xml == null) fetchDmCountOne(mc);
if (mc.xml != null && mc.count > 0)
dmXmlCache.put(key, mc);
return;
}
java.util.List<DmCand> cands =
new java.util.ArrayList<>(dmIfaceCands(title, badge));
cands.addAll(dmSearch(title, badge));
dmSortCands(cands);
DmCand w = dmProbe(cands, danmakuOn ? 2 : 1, null);
if (w != null) {
dmXmlCache.put(key, w);
dmSaveWinner(key, w);
main.post(this::dmPrefetchNextSoon);
}
main.post(() -> {
if (key.equals(danmakuKey())) {
dmSetLastCands(key, cands);
}
});
} catch (Throwable ignored) {}
}, "hg-dm-prefetch");
} catch (Throwable ignored) {}
}
private void startOwnDanmaku(boolean manual) {
if (manual) dmDismissedKey = "";
else if (danmakuKey().equals(dmDismissedKey)) return;
else if (danmakuKey().equals(dmAttemptedKey)
&& dmLastCands != null) return;
if (danmakuAutoPending) {
long waited = (System.currentTimeMillis()
- dmMatchStartedAt) / 1000;
if (waited < 55) {
if (manual) showTip("正在匹配弹幕…已等待"
+ waited + "秒，可在弹幕设置里换源");
return;
}
danmakuAutoPending = false; // watchdog: restart stale match
}
final String key = danmakuKey();
// v8.22.09 manual pick for this exact episode wins over
// cache/auto-match; no other source is matched.
DmCand manualCand = dmManualCand(key);
if (manualCand != null) {
if (dmWantPickPanel) {
dmWantPickPanel = false;
java.util.List<DmCand> cs0 = dmCandCache.get(key);
if (cs0 == null || cs0.isEmpty()) {
cs0 = new java.util.ArrayList<>();
cs0.add(manualCand);
}
dmSetLastCands(key, cs0);
showDmPickPanel((java.util.List<DmCand>) dmLastCands,
key, danmakuSetBtn);
if (((java.util.List<DmCand>) dmLastCands).size() <= 1)
dmFillFullCands(key);
return;
}
if (key.equals(danmakuMatchedKey)
&& dmCurrentCand instanceof DmCand
&& manualCand.url.equals(((DmCand) dmCurrentCand).url))
return;
loadOwnDanmaku(manualCand, key, false);
return;
}
DmCand hit = dmXmlCache.get(key);
if (hit != null && hit.xml != null) {
java.util.List<DmCand> cs = dmCandCache.get(key);
if (cs != null) dmSetLastCands(key, cs);
if (dmWantPickPanel) {
dmWantPickPanel = false;
if (cs == null || cs.isEmpty()) {
cs = new java.util.ArrayList<>();
cs.add(hit);
}
dmSetLastCands(key, cs);
showDmPickPanel((java.util.List<DmCand>) dmLastCands,
key, danmakuSetBtn);
if (((java.util.List<DmCand>) dmLastCands).size() <= 1)
dmFillFullCands(key);
return;
}
loadOwnDanmaku(hit, key, true);
return;
}
DmCand diskWin = dmDiskWinner(key);
if (diskWin != null && !dmWantPickPanel) {
loadOwnDanmaku(diskWin, key, true);
return;
}
danmakuAutoPending = true;
danmakuAutoKey = key;
dmMatchStartedAt = System.currentTimeMillis();
final String matchKey = key;
// v8.21.29 deadline: at 30s with candidates but no
// winner yet, open the pick list instead of silent
// 正在匹配 forever; background keeps filling it.
main.postDelayed(() -> {
if (!danmakuAutoPending
|| !matchKey.equals(danmakuAutoKey)
|| !danmakuOn
|| matchKey.equals(dmDismissedKey)
|| !matchKey.equals(danmakuKey())) return;
if (dmLastCands != null && !dmLastCands.isEmpty()
&& matchKey.equals(dmLastKey)
&& dmPickPanel == null
&& danmakuSettingsPanel == null) {
@SuppressWarnings("unchecked")
java.util.List<DmCand> cs =
(java.util.List<DmCand>) dmLastCands;
showDmPickPanel(cs, matchKey, danmakuBtn);
} else if (dmPickPanel == null
&& danmakuSettingsPanel == null) {
showTip("弹幕匹配慢，可在弹幕设置里换源或稍后再试");
}
}, 30000);
final String title = cleanSearchTitle(dramaTitle());
final String badge = key.contains("|")
? key.substring(key.indexOf('|') + 1) : "";
showTip("正在匹配弹幕…");
// v8.21.27: both routes probe in parallel and the first
// real XML loads at once; the slower route keeps filling
// the pick list in background instead of holding the
// winner hostage. Iface candidates are read off-main.
final java.util.List<DmCand> merged =
java.util.Collections.synchronizedList(
new java.util.ArrayList<>());
final java.util.concurrent.atomic.AtomicInteger done =
new java.util.concurrent.atomic.AtomicInteger();
final java.util.concurrent.atomic.AtomicBoolean loaded =
new java.util.concurrent.atomic.AtomicBoolean();
final java.util.function.Consumer<DmCand> onWin = w ->
main.post(() -> {
if (!danmakuOn || !key.equals(danmakuKey())) return;
if (dmManualCand(key) != null) return; // manual sticks
if (loaded.compareAndSet(false, true)) {
danmakuAutoPending = false;
java.util.List<DmCand> snap;
synchronized (merged) {
snap = new java.util.ArrayList<>(merged);
}
dmSetLastCands(key, snap);
loadOwnDanmaku(w, key, true);
}
});
final Runnable routeDone = () -> {
int routesDone = done.incrementAndGet();
// incremental: whichever route returns first fills
// the source list at once (settings换源 no longer
// waits for both routes / minutes).
main.post(() -> {
java.util.List<DmCand> snap0;
synchronized (merged) {
snap0 = new java.util.ArrayList<>(merged);
}
if (!snap0.isEmpty() && key.equals(danmakuKey())) {
dmSetLastCands(key, snap0);
}
});
if (routesDone < 2) return;
main.post(() -> {
if (key.equals(danmakuAutoKey))
danmakuAutoPending = false;
java.util.List<DmCand> all;
synchronized (merged) {
all = new java.util.ArrayList<>(merged);
}
dmSortCands(all);
if (key.equals(danmakuKey())) dmSetLastCands(key, all);
dmAttemptedKey = key;
if (!danmakuOn || !key.equals(danmakuKey())) return;
if (key.equals(dmDismissedKey) && !dmWantPickPanel) return;
if (dmWantPickPanel && !all.isEmpty()) {
dmWantPickPanel = false;
if (dmPickPanel == null)
showDmPickPanel(all, key, danmakuSetBtn);
return;
}
if (loaded.get()) return;
if (all.isEmpty()) {
showTip(dmLastSearchFailed
? "弹幕搜索失败，网络慢，可稍后再试"
: "没找到弹幕，可稍后再试");
} else showDmPickPanel(all, key, danmakuBtn);
});
};
dmBg(() -> {
try {
java.util.List<DmCand> iface =
dmIfaceCands(title, badge);
merged.addAll(iface);
dmProbe(iface, 2, onWin);
} catch (Throwable ignored) {}
routeDone.run();
}, "hg-dm-iface");
dmBg(() -> {
try {
java.util.List<DmCand> uniq = dmCandCache.get(key);
if (uniq == null || uniq.isEmpty()) {
uniq = dmSearch(title, badge);
if (uniq != null && uniq.size() > 1)
dmCandCache.put(key, uniq);
}
merged.addAll(uniq);
dmProbe(uniq, 4, onWin);
} catch (Throwable ignored) {}
routeDone.run();
}, "hg-danmaku");
}

/** Thin/colorize/serve-bytes for a fetched XML.
* BACKGROUND ONLY: on the main thread this froze keys
* and picture for large XML (13838条 ~1.5MB measured). */
private String dmPrepareLocal(DmCand c) {
if (c.xml == null) return "";
return dmServe(dmColorize(dmThin(c.xml, 6000),
dmColorIdx()));
}
/** Hand a prepared local XML to the base player (main). */
private void dmApplyLoaded(DmCand c, String key,
String local) {
dmXmlCache.put(key, c);
try {
Class.forName("com.fongmi.android.tv.event.RefreshEvent")
.getMethod("danmaku", String.class)
.invoke(null, local);
} catch (Throwable ignored) {}
danmakuMatchedKey = key;
danmakuLoadedUrl = local;
dmCurrentCand = c;
dmSaveWinner(key, c);
dmPrefetchNextSoon();
applyDanmakuSettings();
main.postDelayed(this::applyDanmakuSettings, 300);
main.postDelayed(this::applyDanmakuSettings, 1200);
main.postDelayed(this::applyDanmakuSettings, 3000);
dmSaveCount(c);
}
/** Load one candidate fully in background; main thread
* only receives the result. Superseded loads (newer pick
* or cancel) are discarded by sequence check. */
private void loadOwnDanmaku(DmCand c, String key,
boolean auto) {
final int seq = dmLoadSeq.incrementAndGet();
dmBg(() -> {
if (c.xml == null) fetchDmCountOne(c);
final boolean ok = c.xml != null && c.count > 0;
final String local = ok ? dmPrepareLocal(c) : "";
main.post(() -> {
if (seq != dmLoadSeq.get() || !danmakuOn) return;
if (!ok || local.isEmpty()) {
showTip(dmCandLabel(c) + " 加载失败："
+ (c.failReason == null
|| c.failReason.isEmpty()
? "源站暂无弹幕" : c.failReason)
+ "，可在弹幕设置里换源");
return;
}
dmApplyLoaded(c, key, local);
showTip(dmInfoTip(c));
});
}, "hg-danmaku-load");
}

private View dmPickPanel;
/** v8.21.16: after a danmaku panel closes, bring the
* player bar back and land focus on the chip that
* opened it (done/back used to lose focus entirely). */
private void restoreBarFocus(View chip) {
try {
View control = byName("control");
if (control != null) {
control.setVisibility(View.VISIBLE);
controlWasVisible = true; // no progress-bar steal
}
View target = chip != null ? chip : danmakuBtn;
if (target != null) main.post(() -> {
target.setFocusable(true);
target.requestFocus();
});
} catch (Throwable ignored) {}
}
private final java.util.List<View> dmPickRows =
new java.util.ArrayList<>();
private final java.util.List<View> dmSetRows =
new java.util.ArrayList<>();
private volatile String dmPickCurrentUrl = "";
private boolean dmIsCurrent(DmCand c) {
if (c == null) return false;
if (c == dmCurrentCand) return true;
return c.url != null && !dmPickCurrentUrl.isEmpty()
&& c.url.equals(dmPickCurrentUrl);
}
private String dmRowText(DmCand c) {
String cur = dmIsCurrent(c) ? "● 当前使用 · " : "";
String cnt;
if (c == dmLoadingCand) cnt = "加载中…（返回可取消）";
else if (c.count > 0) cnt = c.count + "条弹幕";
else if (c.unresolved) cnt = "待解析·暂不可用";
else if (c.fetching) cnt = "探测中…";
else if (c.count == -2) cnt = (c.failReason == null
|| c.failReason.isEmpty() ? "加载失败" : c.failReason)
+ " · 点选重试";
else cnt = "待探测 · 点选加载";
return cur + dmCandLabel(c)
+ " · " + c.anime + " · " + c.epTitle + " · " + cnt;
}
/** Fetch real counts for pick-list rows (top 8),
* update rows as they land. Never fabricate. */

/** v8.21.25 boss定: 底座接口配置的弹幕地址接到自研,
* 双路并行 (接口地址 + 云端17源), 先出真实弹幕用哪个,
* 选源列表合并显示来源. 只接地址数据源 (Players.
* getDanmakus from interface Result), 不恢复原始UI/逻辑. */
/** v8.21.26 boss: 底座之前就能搜出弹幕, 接口有地址咱们没拿到.
* ROOT: base Setting.isDanmakuLoad() defaults FALSE and
* Result.getDanmaku() returns EMPTY unless it is on; we deleted
* the base settings UI, so nobody ever turned it on and
* Players.danmakus was always empty. Turn it on ourselves,
* before playback parses the interface Result. */
static void disableDmLoad() {
try {
Class.forName("com.fongmi.android.tv.Setting")
.getMethod("putDanmakuLoad", boolean.class)
.invoke(null, false); // v8.21.31 boss: interface danmaku OFF, cloud only
} catch (Throwable ignored) {}
}
private java.util.List<DmCand> dmIfaceCands(String title,
String badge) {
// v8.21.31 boss: interface danmaku off entirely, cloud only.
if (true) return new java.util.ArrayList<>();
java.util.List<DmCand> out = new java.util.ArrayList<>();
try {
Object pl = playersObj();
if (pl == null) return out;
Object list = pl.getClass().getMethod("getDanmakus").invoke(pl);
if (!(list instanceof java.util.List)) return out;
java.util.Set<String> seen = new java.util.HashSet<>();
for (Object o : (java.util.List<?>) list) {
if (o == null) continue;
String url = "", name = "";
try { url = String.valueOf(o.getClass()
.getMethod("getRealUrl").invoke(o)); } catch (Throwable ig) {}
if (url == null || url.isEmpty() || "null".equals(url)) continue;
try { name = String.valueOf(o.getClass()
.getMethod("getName").invoke(o)); } catch (Throwable ig) {}
if (!seen.add(url)) continue;
DmCand c = new DmCand();
c.iface = true; c.url = url; c.base = "";
c.anime = name == null || name.isEmpty() || "null".equals(name)
|| name.equals(url) ? title : name;
c.epTitle = badge.isEmpty() ? "接口弹幕" : "第" + badge + "集";
c.score = 95; c.dmTitle = title; c.dmBadge = badge;
out.add(c);
}
} catch (Throwable ignored) {}
return out;
}
/** danmu-api JSON comments -> XML (interface may return JSON). */
static String dmJsonToXml(String text) {
if (text == null || !text.contains("\"comments\"")) return null;
java.util.regex.Matcher m = java.util.regex.Pattern.compile(
"\"p\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"m\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
.matcher(text);
StringBuilder sb = new StringBuilder("<?xml version=\"1.0\"?><i>");
int n = 0;
while (m.find()) {
String msg = m.group(2).replace("\\\"", "\"")
.replace("\\\\", "\\").replace("&", "&amp;")
.replace("<", "&lt;").replace(">", "&gt;");
sb.append("<d p=\"").append(m.group(1)).append("\">")
.append(msg).append("</d>");
n++;
}
if (n == 0) return null;
return sb.append("</i>").toString();
}
private boolean dmFetchDirect(DmCand c, String u) {
return dmFetchDirect(c, u, 15);
}
private boolean dmFetchDirect(DmCand c, String u, int sec) {
Fetcher.Result r = Fetcher.getResultLong(u, sec);
if (r == null || !r.ok() || r.text == null) {
c.failReason = r != null && r.code >= 500
? "源站繁忙，稍后再试" : "接口未返回弹幕";
return false;
}
int n = dmCountXml(r.text);
if (n > 0) { c.count = n; c.xml = r.text; return true; }
String xml = dmJsonToXml(r.text);
if (xml != null && dmCountXml(xml) > 0) {
c.count = dmCountXml(xml); c.xml = xml; return true;
}
c.failReason = "接口未返回弹幕";
return false;
}
/** Fetch one candidate's real count; -2 = failed with a
* human reason in failReason, never shown as 0 or a vague
* 加载慢. Single-flight per candidate. Bounded: comment
* fetch 3 tries x 25s (measured iqiyi 14.1s cold / 0.6s
* edge, 360 8.7s), 400/待解析 fails at once, iface direct
* 15s + api search 30s (was 60+90+serial sub-fetches). */
private void fetchDmCountOne(DmCand c) {
fetchDmCountOne(c, null);
}
private void fetchDmCountOne(DmCand c,
java.util.concurrent.atomic.AtomicBoolean stop) {
fetchDmCountOne(c, stop, false);
}
/** quick=true: count-probe only, one 25s try, no retry --
* probing 12 full XMLs (90KB-938KB each, measured 12.6s
* assistant-side even cloud-cached) clogged the list.
* A quick timeout is not final: manual pick retries full. */
private void fetchDmCountOne(DmCand c,
java.util.concurrent.atomic.AtomicBoolean stop,
boolean quick) {
synchronized (c) {
if (c.iface) { c.count = -2; c.failReason = "接口弹幕已关闭"; return; }
if (c.xml != null) {
int n = dmCountXml(c.xml);
if (n > 0) { c.count = n; c.failReason = "";
c.quickFailed = false; dmSaveCount(c); return; }
}
if (c.count > 0 && c.xml != null) return;
if (dmDiskLoad(c)) { dmSaveCount(c); return; }
// v8.22.12: timeout is retryable, never a dead end.
// Full (non-quick) fetch always retries a failed cand.
if (c.count == -2 && !c.quickFailed && quick) return;
if (c.unresolved) {
c.count = -2; c.failReason = "待解析·暂不可用";
return;
}
c.count = -1; c.xml = null; c.fetching = true;
try {
if (c.iface && !c.viaApi) {
// v8.21.30 ROOT (boss: interface danmaku never found,
// click = freeze): the interface address is usually the
// spider LOCAL proxy (UrlUtil.convert proxy:// ->
// http://127.0.0.1:port/proxy?...). Fetching it runs the
// spider search in-process (slow, white bar). Old code
// gave it 15s, then treated the proxy URL as a danmu-api
// BASE and appended /api/v2/search/episodes to it --
// nonsense URL, guaranteed 30s 接口弹幕搜索超时.
// Proxy/local address: direct fetch only, long timeout,
// background thread only, never api-search fallback.
String low0 = c.url.toLowerCase();
boolean localProxy = low0.contains("/proxy?")
|| low0.contains("127.0.0.1")
|| low0.contains("localhost");
if (localProxy) {
if (dmFetchDirect(c, c.url, 45)) return;
c.count = -2;
if (c.failReason == null || c.failReason.isEmpty()
|| "接口未返回弹幕".equals(c.failReason))
c.failReason = "接口弹幕暂无返回，可选云端源";
return;
}
if (dmFetchDirect(c, c.url)) return;
String low = c.url.toLowerCase();
if (low.contains("/api/v2/comment")
|| low.endsWith(".xml") || low.endsWith(".json")
|| low.endsWith(".html")) {
c.count = -2; return;
}
if (c.dmTitle == null || c.dmTitle.isEmpty()) {
c.count = -2; return;
}
String b = c.url.replaceAll("/+$", "");
java.util.List<DmCand> sub = dmSearchBase(
b, c.dmTitle,
c.dmBadge == null ? "" : c.dmBadge, false, 30);
if (sub == null) {
c.count = -2;
c.failReason = "接口弹幕搜索超时";
return;
}
for (DmCand sc : sub) {
sc.iface = true; sc.viaApi = true;
sc.base = b; sc.dmTitle = c.dmTitle;
sc.dmBadge = c.dmBadge;
}
DmCand w = dmProbe(sub, 3, null);
if (w != null) {
c.count = w.count; c.xml = w.xml;
c.anime = w.anime; c.epTitle = w.epTitle;
c.viaApi = true; c.failReason = "";
return;
}
c.count = -2;
if (c.failReason == null || c.failReason.isEmpty()
|| "接口未返回弹幕".equals(c.failReason))
c.failReason = "接口源站暂无弹幕";
return;
}
String base = c.base == null || c.base.isEmpty()
? DM_BASES[0] : c.base;
String enc = java.net.URLEncoder.encode(c.url, "UTF-8");
String u = base + "/api/v2/comment?url=" + enc
+ "&format=xml";
boolean sawEmpty = false, sawBusy = false;
for (int attempt = 0; attempt < (quick ? 1 : 2); attempt++) {
if (attempt > 0) {
if (stop != null && stop.get()) {
c.count = -1; return; // loser: stay unknown
}
try { Thread.sleep(1000); }
catch (Throwable ig) {}
}
Fetcher.Result r = Fetcher.getResultLong(u, quick ? 25 : (attempt == 0 ? 45 : 30));
if (r != null && r.ok() && r.text != null) {
int n = dmCountXml(r.text);
if (n > 0) {
c.count = n; c.xml = r.text;
c.failReason = ""; c.quickFailed = false;
dmSaveCount(c);
dmHealth.put(dmSourceName(c.anime),
System.currentTimeMillis());
return;
}
sawEmpty = true;
} else if (r != null && r.code == 400) {
c.count = -2;
c.failReason = "源站暂无弹幕";
return;
} else if (r != null && r.code >= 500) {
sawBusy = true;
}
}
c.count = -2;
c.quickFailed = quick && !sawEmpty;
c.failReason = sawEmpty ? "源站暂无弹幕"
: sawBusy ? "源站繁忙，稍后再试" : "加载超时";
} catch (Throwable ignored) {
c.count = -2; c.failReason = "加载超时";
} finally { c.fetching = false; }
}
}
private volatile java.util.concurrent.ExecutorService dmCountPool;
/** v8.22.11 boss: 20 sources all 加载中. Probe only the top
* 5 exact-first sources (3 parallel, quick single-try);
* known counts come from cache instantly; the rest stay
* 待探测 and probe lazily when focused, never blocking. */
private void fetchDmCounts(java.util.List<DmCand> cands) {
dmBg(() -> {
java.util.List<DmCand> real = new java.util.ArrayList<>();
for (DmCand c : cands)
if (!c.unresolved && !c.iface && c.count <= 0
&& !dmIsCurrent(c)) real.add(c);
if (real.size() > 5) real = real.subList(0, 5);
if (real.isEmpty()) return;
java.util.concurrent.ExecutorService pool =
java.util.concurrent.Executors.newFixedThreadPool(
Math.max(1, Math.min(3, real.size())));
dmCountPool = pool;
for (DmCand c : real)
pool.submit(() -> fetchDmCountOne(c, null, true));
pool.shutdown();
try { pool.awaitTermination(40,
java.util.concurrent.TimeUnit.SECONDS); }
catch (Throwable ignored) {}
}, "hg-dm-count");
}
private View dmPickOrigin = null;
private android.widget.ScrollView dmPickScroll = null;
private java.util.List<DmCand> dmPickCands = null;
/** Our own manual-pick list (glass, themed). Clicking a
* row responds at once: loading state on the row + tip,
* keys stay movable, BACK cancels and returns focus to
* the entry that opened the panel, success/failure is
* reported with count or reason (boss: 点选没反应). */
private void showDmPickPanel(java.util.List<DmCand> cands,
String key) {
showDmPickPanel(cands, key, danmakuBtn);
}
private void showDmPickPanel(java.util.List<DmCand> cands,
String key, View origin) {
try {
if (dmPickPanel != null) {
((ViewGroup) dmPickPanel.getParent())
.removeView(dmPickPanel);
dmPickPanel = null;
}
dmPickRows.clear();
dmPickOrigin = origin != null ? origin : danmakuBtn;
java.util.List<DmCand> sorted =
new java.util.ArrayList<>(cands);
dmSortCands(sorted);
// v8.22.11 boss: mark which source is in use. Identity
// failed when the loaded cand came from prefetch/manual
// cache (different object, same URL) -- match by URL,
// current source first with ● 当前使用 marker.
dmPickCurrentUrl = "";
if (dmCurrentCand instanceof DmCand)
dmPickCurrentUrl = ((DmCand) dmCurrentCand).url;
if (dmPickCurrentUrl == null || dmPickCurrentUrl.isEmpty()) {
DmCand mc0 = dmManualCand(key);
if (mc0 != null) dmPickCurrentUrl = mc0.url;
}
for (int i = 1; i < sorted.size(); i++)
if (dmIsCurrent(sorted.get(i))) {
sorted.add(0, sorted.remove(i));
break;
}
dmPickCands = sorted;
// v8.22.14: opening the list always backfills full sources
// in background and refreshes in place (fill dedupes).
dmFillFullCands(key, sorted.size() <= 1);
android.widget.FrameLayout decor =
(android.widget.FrameLayout)
getWindow().getDecorView();
LinearLayout panel = new LinearLayout(this);
panel.setOrientation(LinearLayout.VERTICAL);
panel.setPadding(Glass.dp(this, 28), Glass.dp(this, 22),
Glass.dp(this, 28), Glass.dp(this, 22));
panel.setBackground(Glass.opaqueCard(this, 20));
TextView title = new TextView(this);
title.setText("选择弹幕源（共" + sorted.size()
+ "个匹配本剧本集）");
title.setTextColor(Glass.themed(0xFFFFFFFF));
title.setTextSize(22);
title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
panel.addView(title);
TextView hint = new TextView(this);
hint.setText("● 当前使用为正在用的源 · 上下移动 · 确认加载 · 返回取消/关闭");
hint.setTextColor(Glass.themed(0xFFB9CBE8));
hint.setTextSize(14);
LinearLayout.LayoutParams hlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT);
hlp.topMargin = Glass.dp(this, 6);
panel.addView(hint, hlp);
android.widget.ScrollView scroll =
new android.widget.ScrollView(this);
dmPickScroll = scroll;
LinearLayout list = new LinearLayout(this);
list.setOrientation(LinearLayout.VERTICAL);
TextView first = null;
int shown = 0;
for (DmCand c : sorted) {
if (shown++ >= 20) break;
TextView row = dmChip(dmRowText(c));
row.setGravity(android.view.Gravity.CENTER_VERTICAL);
row.setPadding(Glass.dp(this, 18), 0,
Glass.dp(this, 18), 0);
row.setSingleLine(true);
row.setEllipsize(android.text.TextUtils.TruncateAt.END);
if (c.unresolved)
row.setTextColor(Glass.themed(0xFF8FA3C4));
final DmCand fc = c;
row.setOnClickListener(v -> pickDmCand(fc, key, row));
if (dmIsCurrent(c))
row.setBackground(Glass.chipSelected(this, 12));
row.setOnFocusChangeListener((v, f) -> {
v.setBackground(f ? Glass.rowFocused(this, 12)
: dmIsCurrent(fc) ? Glass.chipSelected(this, 12)
: Glass.pill(this, 12));
// v8.22.11 lazy count probe: resting focus on a
// 待探测 row probes just that one source.
if (f && !fc.unresolved && fc.count < 0
&& !fc.fetching && !dmIsCurrent(fc))
v.postDelayed(() -> {
if (v.isFocused() && dmPickPanel != null
&& fc.count < 0 && !fc.fetching
&& !dmIsCurrent(fc))
dmBg(() -> fetchDmCountOne(fc, null, true),
"hg-dm-lazy");
}, 600);
// v8.22.04 boss: long source text truncated;
// focused row scrolls (marquee), others ellipsis.
if (v instanceof TextView) {
TextView tv = (TextView) v;
tv.setEllipsize(f
? android.text.TextUtils.TruncateAt.MARQUEE
: android.text.TextUtils.TruncateAt.END);
tv.setMarqueeRepeatLimit(-1);
tv.setSelected(f);
}
if (f) v.post(() -> {
if (dmPickScroll != null)
dmPickScroll.requestChildRectangleOnScreen(
list, new android.graphics.Rect(
v.getLeft(), v.getTop(),
v.getRight(), v.getBottom()), false);
});
});
LinearLayout.LayoutParams rlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
Glass.dp(this, 52));
rlp.topMargin = Glass.dp(this, 10);
list.addView(row, rlp);
dmPickRows.add(row);
if (first == null && !c.unresolved) first = row;
}
if (first == null && !dmPickRows.isEmpty())
first = (TextView) dmPickRows.get(0);
// v8.21.32 boss: panel could not be closed (BACK never
// reached us on his TV). Explicit close row, always
// reachable with UP/DOWN + OK, no reliance on BACK.
if (sorted.size() <= 1) {
TextView retryRow = dmChip(dmFillFailed
? "源列表补全失败 · 点选重试"
: "正在补全全部弹幕源… 点选重试");
retryRow.setGravity(android.view.Gravity.CENTER);
retryRow.setOnClickListener(v -> {
dmFillFailed = false;
retryRow.setText("正在补全全部弹幕源…");
dmFillFullCands(key, true);
});
LinearLayout.LayoutParams rrlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
Glass.dp(this, 52));
rrlp.topMargin = Glass.dp(this, 10);
list.addView(retryRow, rrlp);
dmPickRows.add(retryRow);
}
TextView closeRow = dmChip("关闭");
closeRow.setGravity(android.view.Gravity.CENTER);
closeRow.setOnClickListener(v -> cancelDmPickPanel());
closeRow.setOnFocusChangeListener((v, f) ->
v.setBackground(f ? Glass.rowFocused(this, 12)
: Glass.pill(this, 12)));
LinearLayout.LayoutParams crlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
Glass.dp(this, 52));
crlp.topMargin = Glass.dp(this, 14);
list.addView(closeRow, crlp);
dmPickRows.add(closeRow);
scroll.addView(list);
LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
Glass.dp(this, 420));
slp.topMargin = Glass.dp(this, 14);
panel.addView(scroll, slp);
android.widget.FrameLayout.LayoutParams plp =
new android.widget.FrameLayout.LayoutParams(
Glass.dp(this, 860),
ViewGroup.LayoutParams.WRAP_CONTENT,
android.view.Gravity.CENTER);
panel.setFocusable(false);
scroll.setFocusable(false);
panel.setDescendantFocusability(
ViewGroup.FOCUS_AFTER_DESCENDANTS);
decor.addView(panel, plp);
panel.setElevation(Glass.dp(this, 24));
panel.bringToFront();
dmPickPanel = panel;
// v8.21.32: Android 14 back may bypass dispatchKeyEvent
// and our onBackInvoked override; register a callback
// for the panel's lifetime as a second path.
try {
if (android.os.Build.VERSION.SDK_INT >= 33) {
dmBackCb = new android.window.OnBackInvokedCallback() {
@Override public void onBackInvoked() {
cancelDmPickPanel();
}};
getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
android.window.OnBackInvokedDispatcher
.PRIORITY_OVERLAY, dmBackCb);
}
} catch (Throwable ignored) {}
hideControlNow();
fetchDmCounts(sorted);
refreshDmPickRows(panel);
if (first != null) {
first.requestFocus();
final View ff = first;
main.post(() -> ff.requestFocus());
main.postDelayed(() -> {
if (dmPickPanel != null
&& !dmPickRows.contains(getCurrentFocus()))
ff.requestFocus();
}, 300);
}
} catch (Throwable ignored) {}
}
/** Keep row counts/reasons live while the panel is open. */
private void refreshDmPickRows(View panel) {
main.postDelayed(() -> {
if (dmPickPanel != panel || dmPickCands == null) return;
for (int i = 0; i < dmPickRows.size()
&& i < dmPickCands.size(); i++) {
View r = dmPickRows.get(i);
if (r instanceof TextView) {
String nt = dmRowText(dmPickCands.get(i));
if (!nt.equals(String.valueOf(((TextView) r).getText())))
((TextView) r).setText(nt);
}
}
refreshDmPickRows(panel);
}, 1500);
}
/** Row click: immediate feedback, cancellable load. */
private void pickDmCand(DmCand c, String key, TextView row) {
if (c.unresolved) {
// v8.21.32: only-unresolved list trapped boss; click
// closes instead of just tipping.
cancelDmPickPanel();
showTip(dmCandLabel(c)
+ " 待解析，暂无弹幕");
return;
}
if (dmIsCurrent(c) && (c.count > 0 || c.xml != null)) {
showTip("已是当前源 · " + dmCandLabel(c)
+ " · " + c.count + "条弹幕");
return;
}
final int seq = dmLoadSeq.incrementAndGet();
// manual pick jumps the queue: cancel pending count probes
try {
if (dmCountPool != null) dmCountPool.shutdownNow();
} catch (Throwable ignored) {}
if (c.count == -2) { c.count = -1; c.quickFailed = true; }
dmLoadingCand = c;
row.setText(dmRowText(c));
showTip("正在加载 " + dmCandLabel(c) + " 弹幕…");
dmBg(() -> {
if (c.xml == null) fetchDmCountOne(c);
final boolean ok = c.xml != null && c.count > 0;
final String local = ok ? dmPrepareLocal(c) : "";
main.post(() -> {
if (seq != dmLoadSeq.get()) return;
dmLoadingCand = null;
if (!ok || local.isEmpty()) {
if (dmPickPanel != null) {
row.setText(dmRowText(c));
row.requestFocus();
}
showTip(dmCandLabel(c) + " 加载失败："
+ (c.failReason == null
|| c.failReason.isEmpty()
? "源站暂无弹幕" : c.failReason)
+ "，可选其他源");
return;
}
View origin = dmPickOrigin;
closeDmPickPanel(false);
dmSaveManual(key, c);
dmApplyLoaded(c, key, local);
showTip("已切换弹幕源：" + dmCandLabel(c)
+ " · " + c.count + "条弹幕");
restoreBarFocus(origin);
});
}, "hg-dm-pick");
}
private android.window.OnBackInvokedCallback dmBackCb;
private void closeDmPickPanel(boolean restoreFocus) {
try {
if (dmBackCb != null) {
try {
if (android.os.Build.VERSION.SDK_INT >= 33)
getOnBackInvokedDispatcher()
.unregisterOnBackInvokedCallback(dmBackCb);
} catch (Throwable ignored) {}
dmBackCb = null;
}
if (dmPickPanel != null) {
((ViewGroup) dmPickPanel.getParent())
.removeView(dmPickPanel);
dmPickPanel = null;
dmPickRows.clear();
dmPickScroll = null;
dmPickCands = null;
if (restoreFocus) restoreBarFocus(dmPickOrigin);
}
} catch (Throwable ignored) {}
}
/** BACK: cancel any in-flight pick load, close, refocus
* the entry that opened the panel. */
private void cancelDmPickPanel() {
dmDismissedKey = danmakuKey();
dmWantPickPanel = false;
danmakuAutoPending = false;
boolean wasLoading = dmLoadingCand != null;
if (wasLoading) {
dmLoadSeq.incrementAndGet();
dmLoadingCand = null;
}
closeDmPickPanel(true);
if (wasLoading)
showTip("已取消加载，保留当前弹幕");
}
private void hideDmPickPanel() {
closeDmPickPanel(true);
}

// ---------- danmaku settings (real, persisted) ----------
private android.content.SharedPreferences dmPrefs() {
return getSharedPreferences("hg", MODE_PRIVATE);
}
private int dmGet(String k, int def) {
return dmPrefs().getInt(k, def);
}
private void dmPut(String k, int v) {
dmPrefs().edit().putInt(k, v).commit();
}
// v8.21.17 boss: 完成后再点开又重置。Save with ONE
// synchronous commit + in-process cache, and reopen
// reads cache/prefs -- never defaults over saved.
private static int[] dmSavedCache = null;
private void dmSaveAll(int[] v) {
android.content.SharedPreferences.Editor e =
dmPrefs().edit();
for (int i = 0; i < 5; i++) e.putInt(DM_KEYS[i], v[i]);
e.commit();
// v8.22.11 boss: size/color/area/density/alpha must be
// remembered across manual source picks and re-entry.
// Dual-write to hg_danmaku so a cleared "hg" prefs can
// never silently reset them to defaults.
try {
android.content.SharedPreferences.Editor e2 =
getSharedPreferences("hg_danmaku", MODE_PRIVATE).edit();
for (int i = 0; i < 5; i++) e2.putInt(DM_KEYS[i], v[i]);
e2.commit();
} catch (Throwable ignored) {}
dmSavedCache = v.clone();
}
public static class DmColorFilter extends
master.flame.danmaku.controller.DanmakuFilters
.BaseDanmakuFilter<Object> {
public volatile int color = 0; // 0 = keep original
@Override public boolean filter(
master.flame.danmaku.danmaku.model.BaseDanmaku d,
int index, int total,
master.flame.danmaku.danmaku.model.DanmakuTimer t,
boolean fromCache,
master.flame.danmaku.danmaku.model.android
.DanmakuContext ctx) {
if (color!= 0 && d!= null) d.textColor = color;
return false;
}
@Override public void setData(Object o) {}
@Override public void reset() {}
@Override public void clear() {}
}
private static final float[] DM_SIZES = {0.6f, 0.8f, 1.0f, 1.3f};
private static final String[] DM_SIZE_L = {"小", "中", "大", "特大"};
private static final int[] DM_COLORS = {0, 0xFFFFFFFF, 0xFFFFD54F, 0xFF4DD0E1};
private static final String[] DM_COLOR_L = {"彩色", "白色", "黄色", "青色"};
private static final String[] DM_AREA_L = {"顶部1/4", "上半屏", "全屏", "下半屏"};
private static final int[] DM_LINES = {2, 4, 7, 12};
private static final String[] DM_DENSITY_L = {"稀疏", "适中", "密集", "满屏"};
private static final int[] DM_ALPHA = {40, 60, 80, 100};
private static final String[] DM_KEYS = {"dm_size", "dm_color",
"dm_area", "dm_density", "dm_alpha"};
private static final int[] DM_DEFS = {1, 0, 1, 1, 2};
private int[] dmTemp = null; // settings panel edit buffer

private int[] dmSaved() {
if (dmSavedCache != null) return dmSavedCache.clone();
int[] v = new int[5];
android.content.SharedPreferences bak =
getSharedPreferences("hg_danmaku", MODE_PRIVATE);
for (int i = 0; i < 5; i++) {
int def = bak.getInt(DM_KEYS[i], DM_DEFS[i]);
v[i] = Math.max(0, Math.min(3, dmGet(DM_KEYS[i], def)));
}
dmSavedCache = v.clone();
return v;
}
private void applyDanmakuSettings() {
applyDanmakuSettings(dmTemp!= null? dmTemp: dmSaved());
}
private void applyDanmakuSettings(int[] v) {
try {
View video = byName("video");
if (video!= null) applyDmToTree(video, v);
} catch (Throwable ignored) {}
}
private void applyDmToTree(View view, int[] v) {
if (view.getClass().getName().contains("DanmakuView")) {
try {
Object ctx = view.getClass().getMethod("getConfig")
.invoke(view);
if (ctx!= null) {
ctx.getClass().getMethod("setScaleTextSize",
float.class).invoke(ctx, DM_SIZES[v[0]]);
ctx.getClass().getMethod(
"setDanmakuTransparency", float.class)
.invoke(ctx, DM_ALPHA[v[4]] / 100f);
// v8.21.19 boss: 显示区域没反应。旧逻辑 lines=
// min(强度,区域) 强度适中4行时区域怎么切都是4行。
// 改真区域: DanmakuView 高度按比例+上下对齐,
// 行数只由强度决定; 同屏上限压低治一卡一卡,
// 重复弹幕合并。
int screenH = getResources()
.getDisplayMetrics().heightPixels;
float frac = v[2] == 0 ? 0.25f
: v[2] == 3 ? 0.5f
: v[2] == 1 ? 0.5f : 1.0f;
try {
ViewGroup.LayoutParams lp0 = view.getLayoutParams();
if (lp0 != null) {
int wantH = Math.round(screenH * frac);
if (lp0.height != wantH) lp0.height = wantH;
try {
java.lang.reflect.Field gf =
lp0.getClass().getField("gravity");
gf.setInt(lp0, v[2] == 3
? android.view.Gravity.BOTTOM
: android.view.Gravity.TOP);
} catch (Throwable ignored) {}
view.setLayoutParams(lp0);
view.requestLayout();
}
} catch (Throwable ignored) {}
int ln = DM_LINES[v[3]];
java.util.Map<Integer, Integer> lines =
new java.util.HashMap<>();
lines.put(1, ln);
lines.put(2, ln);
lines.put(5, Math.max(1, ln / 2));
lines.put(4, Math.max(1, ln / 2));
ctx.getClass().getMethod("setMaximumLines",
java.util.Map.class).invoke(ctx, lines);
int[] caps = {30, 50, 80, 120};
ctx.getClass().getMethod(
"setMaximumVisibleSizeInScreen", int.class)
.invoke(ctx, caps[v[3]]);
try {
ctx.getClass().getMethod(
"setDuplicateMergingEnabled", boolean.class)
.invoke(ctx, true);
} catch (Throwable ignored) {}
try {
ctx.getClass().getMethod("alignBottom",
boolean.class).invoke(ctx, false);
} catch (Throwable ignored) {}
if (dmColorFilter == null)
dmColorFilter = new DmColorFilter();
((DmColorFilter) dmColorFilter).color =
DM_COLORS[v[1]];
if (dmFilterCtx != ctx) {
dmFilterCtx = ctx;
ctx.getClass().getMethod("registerFilter",
master.flame.danmaku.controller
.DanmakuFilters
.BaseDanmakuFilter.class)
.invoke(ctx, dmColorFilter);
}
}
} catch (Throwable ignored) {}
}
if (view instanceof ViewGroup) {
ViewGroup g = (ViewGroup) view;
for (int i = 0; i < g.getChildCount(); i++)
applyDmToTree(g.getChildAt(i), v);
}
}
/** Color change needs a reload: already-rendered
* danmaku bitmaps keep their old color (boss: 白色
* still colorful). Reload current danmaku XML. */
private void reloadDanmakuForColor() {
// v8.21.19 boss: 切颜色弹幕消失。旧逻辑重新下载
// 云端XML(慢/超时=消失); 改用本地缓存XML经
// loopback秒重载重新上色。v8.21.27: thin/colorize/
// bytes move off the main thread (key/picture freeze).
if (!danmakuOn) return;
DmCand c = dmXmlCache.get(danmakuKey());
if (c == null && dmCurrentCand instanceof DmCand)
c = (DmCand) dmCurrentCand;
if (c == null || c.xml == null) return;
final DmCand fc = c;
dmBg(() -> {
String local = dmPrepareLocal(fc);
if (local.isEmpty()) return;
main.post(() -> {
try {
Class.forName(
"com.fongmi.android.tv.event.RefreshEvent")
.getMethod("danmaku", String.class)
.invoke(null, local);
danmakuLoadedUrl = local;
main.postDelayed(this::applyDanmakuSettings, 300);
main.postDelayed(this::applyDanmakuSettings, 1200);
} catch (Throwable ignored) {}
});
}, "hg-dm-color");
}
private TextView dmChip(String text) {
TextView t = new TextView(this);
t.setText(text);
t.setTextColor(Glass.themed(0xFFFFFFFF));
t.setTextSize(16);
t.setGravity(android.view.Gravity.CENTER);
t.setFocusable(true);
t.setClickable(true);
t.setBackground(Glass.pill(this, 12));
t.setOnFocusChangeListener((v, f) -> v.setBackground(
f? Glass.rowFocused(this, 12)
: Glass.pill(this, 12)));
return t;
}
/** Settings panel: edits preview live in dmTemp;
* 完成 saves, 返回 discards (boss v8.21.14). */
private void showDanmakuSettings() {
try {
if (danmakuSettingsPanel != null) {
((ViewGroup) danmakuSettingsPanel.getParent())
.removeView(danmakuSettingsPanel);
danmakuSettingsPanel = null;
}
dmSetRows.clear();
dmTemp = dmSaved();
android.widget.FrameLayout decor =
(android.widget.FrameLayout)
getWindow().getDecorView();
LinearLayout panel = new LinearLayout(this);
panel.setOrientation(LinearLayout.VERTICAL);
panel.setPadding(Glass.dp(this, 32), Glass.dp(this, 24),
Glass.dp(this, 32), Glass.dp(this, 24));
panel.setBackground(Glass.opaqueCard(this, 20));
TextView title = new TextView(this);
title.setText("弹幕设置");
title.setTextColor(Glass.themed(0xFFFFFFFF));
title.setTextSize(22);
title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
panel.addView(title);
String[] labels = {"字体大小", "弹幕颜色", "显示区域",
"弹幕强度", "透明度"};
String[][] vals = {DM_SIZE_L, DM_COLOR_L, DM_AREA_L,
DM_DENSITY_L, {"40%", "60%", "80%", "100%"}};
TextView firstChip = null;
// v8.21.17: danmaku source row -- current platform,
// matched-source total, real count; click to switch.
{
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(android.view.Gravity.CENTER_VERTICAL);
TextView lab = new TextView(this);
lab.setText("弹幕源");
lab.setTextColor(Glass.themed(0xFFDCE9FA));
lab.setTextSize(17);
row.addView(lab, new LinearLayout.LayoutParams(
Glass.dp(this, 140),
ViewGroup.LayoutParams.WRAP_CONTENT));
String srcTxt;
if (dmCurrentCand instanceof DmCand) {
DmCand cc = (DmCand) dmCurrentCand;
int total = dmLastCands == null ? 1
: dmLastCands.size();
srcTxt = dmCandLabel(cc) + " · 共" + total
+ "个源 · " + (cc.count > 0
? cc.count + "条" : "") + " 点击换源";
} else if (dmLastCands != null
&& !dmLastCands.isEmpty()) {
srcTxt = "共" + dmLastCands.size() + "个匹配源 点击选择";
} else {
srcTxt = "点击匹配并选择弹幕源";
}
TextView chip = dmChip(srcTxt);
chip.setTextSize(14);
chip.setOnClickListener(v -> {
// v8.22.11 boss: settings shows 共20个源·12505条 but
// clicking would not open the list. Root: a danmakuKey
// format drift (badge 2 vs 02) sent the click into the
// re-match branch, whose cache/manual early-return
// never opens the panel. Known candidates => open the
// list at once, same frame, no key gate, no post race.
@SuppressWarnings("unchecked")
java.util.List<DmCand> known =
danmakuKey().equals(dmLastKey)
? (java.util.List<DmCand>) dmLastCands : null;
if (known == null || known.isEmpty())
known = dmCandCache.get(danmakuKey());
if (known != null && known.size() <= 1) {
java.util.List<DmCand> kc = dmCandCache.get(danmakuKey());
if (kc != null && kc.size() > known.size()) known = kc;
}
if (known == null || known.isEmpty()) {
// badge format drift (2 vs 02): same-title cache entry
String tp = cleanSearchTitle(dramaTitle()) + "|";
String wantBadge = danmakuKey().contains("|")
? danmakuKey().substring(
danmakuKey().indexOf('|') + 1)
.replaceAll("[^0-9]", "") : "";
for (java.util.Map.Entry<String,
java.util.List<DmCand>> e : dmCandCache.entrySet())
if (e.getKey().startsWith(tp)
&& e.getValue() != null
&& !e.getValue().isEmpty()
&& e.getKey().substring(tp.length())
.replaceAll("[^0-9]", "").equals(wantBadge)) {
known = e.getValue();
break;
}
}
boolean onlyCurrent = known != null && known.size() <= 1;
if ((known == null || known.isEmpty())
&& dmCurrentCand instanceof DmCand) {
// danmaku already showing: open at once with the
// current source, fill the full list in background,
// never re-match / spin in front of the user.
known = new java.util.ArrayList<>();
known.add((DmCand) dmCurrentCand);
onlyCurrent = true;
}
if (known != null && !known.isEmpty()) {
dmWantPickPanel = false;
hideDanmakuSettings(true, false);
final java.util.List<DmCand> fcands = known;
showDmPickPanel(fcands, danmakuKey(), danmakuSetBtn);
if (onlyCurrent) dmFillFullCands(danmakuKey());
if (dmPickPanel == null)
main.postDelayed(() -> {
if (dmPickPanel == null)
showDmPickPanel(fcands, danmakuKey(),
danmakuSetBtn);
}, 300);
return;
}
if (true) {
// v8.21.29 boss: settings换源 was a dead end
// (先打开弹幕自动匹配). Trigger matching here
// and auto-open the pick list when it lands.
dmWantPickPanel = true;
if (!danmakuOn) {
danmakuOn = true;
dmRememberOn(true);
showDanmakuViews();
applyDanmakuSettings();
paintDanmakuBtn();
}
hideDanmakuSettings(true, false);
showTip("正在匹配弹幕，匹配到源后自动打开选择…");
startOwnDanmaku(true);
return;
}
});
dmSetRows.add(chip);
row.addView(chip, new LinearLayout.LayoutParams(
Glass.dp(this, 360), Glass.dp(this, 50)));
LinearLayout.LayoutParams rlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT);
rlp.topMargin = Glass.dp(this, 14);
panel.addView(row, rlp);
firstChip = chip;
}
for (int i = 0; i < labels.length; i++) {
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(android.view.Gravity.CENTER_VERTICAL);
TextView lab = new TextView(this);
lab.setText(labels[i]);
lab.setTextColor(Glass.themed(0xFFDCE9FA));
lab.setTextSize(17);
row.addView(lab, new LinearLayout.LayoutParams(
Glass.dp(this, 140),
ViewGroup.LayoutParams.WRAP_CONTENT));
final int idx = i;
TextView chip = dmChip(vals[i][dmTemp[i]]);
chip.setOnClickListener(v -> {
dmTemp[idx] = (dmTemp[idx] + 1) % 4;
chip.setText(vals[idx][dmTemp[idx]]);
applyDanmakuSettings(dmTemp);
if (idx == 1) reloadDanmakuForColor();
});
dmSetRows.add(chip);
row.addView(chip, new LinearLayout.LayoutParams(
Glass.dp(this, 360), Glass.dp(this, 50)));
LinearLayout.LayoutParams rlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT);
rlp.topMargin = Glass.dp(this, 14);
panel.addView(row, rlp);
if (firstChip == null) firstChip = chip;
}
// 完成 aligned with the option chips above
LinearLayout doneRow = new LinearLayout(this);
doneRow.setOrientation(LinearLayout.HORIZONTAL);
doneRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
TextView spacer = new TextView(this);
doneRow.addView(spacer, new LinearLayout.LayoutParams(
Glass.dp(this, 140),
ViewGroup.LayoutParams.WRAP_CONTENT));
TextView done = dmChip("完成");
done.setOnClickListener(v -> hideDanmakuSettings(true));
dmSetRows.add(done);
doneRow.addView(done, new LinearLayout.LayoutParams(
Glass.dp(this, 360), Glass.dp(this, 50)));
LinearLayout.LayoutParams drlp =
new LinearLayout.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.WRAP_CONTENT);
drlp.topMargin = Glass.dp(this, 20);
panel.addView(doneRow, drlp);
android.widget.FrameLayout.LayoutParams plp =
new android.widget.FrameLayout.LayoutParams(
Glass.dp(this, 660),
ViewGroup.LayoutParams.WRAP_CONTENT,
android.view.Gravity.CENTER);
panel.setFocusable(false);
panel.setDescendantFocusability(
ViewGroup.FOCUS_AFTER_DESCENDANTS);
decor.addView(panel, plp);
danmakuSettingsPanel = panel;
hideControlNow();
if (firstChip!= null) {
firstChip.requestFocus();
final View fc = firstChip;
main.post(() -> fc.requestFocus());
main.postDelayed(() -> {
if (danmakuSettingsPanel != null
&& !dmSetRows.contains(getCurrentFocus()))
fc.requestFocus();
}, 300);
}
} catch (Throwable ignored) {}
}
private void hideDanmakuSettings(boolean save) {
hideDanmakuSettings(save, true);
}
private void hideDanmakuSettings(boolean save,
boolean restoreFocus) {
try {
boolean wasPanel = danmakuSettingsPanel != null;
if (wasPanel) {
((ViewGroup) danmakuSettingsPanel.getParent())
.removeView(danmakuSettingsPanel);
danmakuSettingsPanel = null;
dmSetRows.clear();
if (restoreFocus) restoreBarFocus(danmakuSetBtn);
}
if (dmTemp!= null) {
if (save) dmSaveAll(dmTemp);
dmTemp = null;
applyDanmakuSettings(); // saved values (discard on back)
if (!save) reloadDanmakuForColor();
}
} catch (Throwable ignored) {}
}
/** v8.21.15: clone LayoutParams keeping the exact
* runtime type (LinearLayoutCompat parents crash on
* plain LinearLayout.LayoutParams in measure). */
private static ViewGroup.LayoutParams cloneLp(
ViewGroup.LayoutParams src) {
if (src == null) return new ViewGroup.LayoutParams(
ViewGroup.LayoutParams.WRAP_CONTENT,
ViewGroup.LayoutParams.WRAP_CONTENT);
try {
return (ViewGroup.LayoutParams) src.getClass()
.getConstructor(src.getClass()).newInstance(src);
} catch (Throwable ignored) {}
try {
return (ViewGroup.LayoutParams) src.getClass()
.getConstructor(ViewGroup.LayoutParams.class)
.newInstance(src);
} catch (Throwable ignored) {}
return src;
}
/** 弹幕设置 chip between 弹幕·关 and 循环, same size
* and spacing as its siblings (boss fig1). */
private void ensureDanmakuSettingsBtn(View baseBtn) {
try {
if (baseBtn == null
||!(baseBtn.getParent() instanceof ViewGroup))
return;
ViewGroup parent = (ViewGroup) baseBtn.getParent();
// sibling 循环 defines size/spacing
View loop = null;
for (int i = 0; i < parent.getChildCount(); i++) {
View c = parent.getChildAt(i);
if (c instanceof TextView && "循环".equals(
String.valueOf(((TextView) c).getText()).trim()))
loop = c;
}
if (danmakuSetBtn == null) {
TextView b = new TextView(this);
b.setText("弹幕设置");
b.setTextColor(Glass.themed(0xFFFFFFFF));
b.setTextSize(15);
b.setSingleLine(true);
b.setIncludeFontPadding(false);
b.setMinHeight(Glass.dp(this, 44));
b.setMinWidth(Glass.dp(this, 104));
b.setPadding(Glass.dp(this, 18), Glass.dp(this, 10),
Glass.dp(this, 18), Glass.dp(this, 10));
b.setGravity(android.view.Gravity.CENTER);
b.setFocusable(true);
b.setClickable(true);
b.setBackground(Glass.pill(this, 12));
b.setOnFocusChangeListener((v, f) -> v.setBackground(
f? Glass.rowFocused(this, 12)
: Glass.pill(this, 12)));
b.setOnClickListener(v -> {
hideControlNow();
showDanmakuSettings();
});
danmakuSetBtn = b;
}
// place right after danmaku chip (before 循环)
int want = parent.indexOfChild(baseBtn) + 1;
if (danmakuSetBtn.getParent()!= parent
|| parent.indexOfChild(danmakuSetBtn)!= want) {
if (danmakuSetBtn.getParent() instanceof ViewGroup)
((ViewGroup) danmakuSetBtn.getParent())
.removeView(danmakuSetBtn);
parent.addView(danmakuSetBtn, want);
}
// copy sibling layout: same width/height/margins
View ref = loop!= null? loop: baseBtn;
ViewGroup.LayoutParams rlp = ref.getLayoutParams();
if (rlp instanceof LinearLayout.LayoutParams) {
LinearLayout.LayoutParams src =
(LinearLayout.LayoutParams) rlp;
// v8.21.15 CRASH FIX: parent is LinearLayoutCompat;
// a plain LinearLayout.LayoutParams set via
// setLayoutParams crashes its measure cast.
// Clone through the parent so the params type
// is exactly the parent's own type.
ViewGroup.LayoutParams gen = cloneLp(src);
if (gen instanceof LinearLayout.LayoutParams) {
LinearLayout.LayoutParams nlp =
(LinearLayout.LayoutParams) gen;
nlp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
// v8.21.16 boss fig4: chip was a flat red strip --
// sibling height is WRAP_CONTENT, copying it with no
// padding/min-height collapsed the chip. Same real
// height as siblings, text centred.
nlp.height = src.height > 0 ? src.height
: (ref.getHeight() > 0 ? ref.getHeight()
: Glass.dp(this, 44));
// v8.21.17 boss: chip偏右。循环 is the LAST chip
// in view_control_vod.xml: no layout_marginEnd,
// so copying its margins gave rightMargin=0 and
// the chip hugged 循环 while the left gap kept
// 弹幕's 12dp. Every sibling gap is marginEnd
// 12dp: left 0 + right 12dp, exactly like them.
nlp.leftMargin = 0;
nlp.rightMargin = Glass.dp(this, 12);
nlp.topMargin = src.topMargin;
nlp.bottomMargin = src.bottomMargin;
nlp.gravity = src.gravity;
nlp.weight = src.weight;
danmakuSetBtn.setLayoutParams(nlp);
}
}
// normalise both neighbouring gaps to the sibling
// standard 12dp (弹幕 marginEnd / settings marginEnd)
try {
if (baseBtn.getLayoutParams() instanceof
ViewGroup.MarginLayoutParams) {
ViewGroup.MarginLayoutParams bm =
(ViewGroup.MarginLayoutParams)
baseBtn.getLayoutParams();
if (bm.rightMargin != Glass.dp(this, 12)) {
bm.rightMargin = Glass.dp(this, 12);
baseBtn.setLayoutParams(bm);
}
}
if (loop != null && loop.getLayoutParams() instanceof
ViewGroup.MarginLayoutParams) {
ViewGroup.MarginLayoutParams lm =
(ViewGroup.MarginLayoutParams)
loop.getLayoutParams();
if (lm.leftMargin != 0) {
lm.leftMargin = 0;
loop.setLayoutParams(lm);
}
}
} catch (Throwable ignored) {}
danmakuSetBtn.setVisibility(View.VISIBLE);
} catch (Throwable ignored) {}
}

    private void updateOverlay() {
        // title: drama name in art font
        String title = "";
        View name = byName("name");
        if (name instanceof TextView)
            title = String.valueOf(((TextView) name).getText());
        if (title.isEmpty() && getIntent() != null)
            title = getIntent().getStringExtra("name");
        if (overlayTitle != null && title != null) {
            String ep = currentEpisode == null ? "" : currentEpisode;
            boolean hasLogo = overlayLogo != null
                    && overlayLogo.getVisibility() == View.VISIBLE
                    && overlayLogo.getDrawable() != null;
            overlayTitle.setText(hasLogo ? ""
                    : DoubanArt.cleanTitle(title));
            if (overlayEpisode != null)
                overlayEpisode.setText(ep);
        }
        // resolution + fps from the player, fallback base size text
        String res = "";
        try {
            View exo = byName("exo");
            Object player = exo.getClass().getMethod("getPlayer")
                    .invoke(exo);
            Object fmt = player.getClass().getMethod("getVideoFormat")
                    .invoke(player);
            int w = fmt.getClass().getField("width").getInt(fmt);
            int h = fmt.getClass().getField("height").getInt(fmt);
            float fps = fmt.getClass().getField("frameRate").getFloat(fmt);
            if (w > 0 && h > 0) {
                res = w + "×" + h;
                if (fps > 0) res += " · " + Math.round(fps) + "fps";
            }
        } catch (Throwable ignored) {}
        // v8.16 boss: audio format + HDR/Dolby Vision beside res
        try {
            View exo2 = byName("exo");
            Object player2 = exo2.getClass().getMethod("getPlayer")
                    .invoke(exo2);
            String vf = "", af = "";
            try {
                Object fmt = player2.getClass()
                        .getMethod("getVideoFormat").invoke(player2);
                if (fmt != null) {
                    String mime = strField(fmt, "sampleMimeType");
                    String codecs = strField(fmt, "codecs");
                    int transfer = -1;
                    try {
                        Object ci = fmt.getClass()
                                .getField("colorInfo").get(fmt);
                        if (ci != null) transfer = ci.getClass()
                                .getField("colorTransfer").getInt(ci);
                    } catch (Throwable ignored) {}
                    vf = videoFormatLabel(mime, codecs, transfer);
                }
            } catch (Throwable ignored) {}
            try {
                Object fmt = player2.getClass()
                        .getMethod("getAudioFormat").invoke(player2);
                if (fmt != null) af = audioFormatLabel(
                        strField(fmt, "sampleMimeType"),
                        strField(fmt, "codecs"));
            } catch (Throwable ignored) {}
            if (!vf.isEmpty())
                res = res.isEmpty() ? vf : res + " · " + vf;
            if (!af.isEmpty())
                res = res.isEmpty() ? af : res + " · " + af;
        } catch (Throwable ignored) {}
        if (res.isEmpty()) {
            View size = byName("size");
            if (size instanceof TextView)
                res = String.valueOf(((TextView) size).getText())
                        .replace(" x ", "×");
        }
        if (overlayRes != null) {
            overlayRes.setText(res);
            overlayRes.setVisibility(
                    res.isEmpty() ? View.GONE : View.VISIBLE);
        }
        // clock: 10:11 星期二 12月15日
        java.util.Calendar cal = java.util.Calendar.getInstance();
        String text = new java.text.SimpleDateFormat(
                "HH:mm", java.util.Locale.CHINA).format(cal.getTime())
                + "  " + (cal.get(java.util.Calendar.MONTH) + 1) + "月"
                + cal.get(java.util.Calendar.DAY_OF_MONTH) + "日  "
                + Lunar.weekdayText(cal);
        if (overlayClock != null) {
            overlayClock.setText(text);
            try {
                int want = Math.round(overlayClock.getPaint()
                        .measureText(text)) + Glass.dp(this, 36); // fit text
                overlayClock.setMinWidth(want);
                if (overlayClock.getLayoutParams() != null
                        && overlayClock.getLayoutParams().width != want) {
                    overlayClock.getLayoutParams().width = want;
                    overlayClock.setLayoutParams(
                            overlayClock.getLayoutParams());
                }
            } catch (Throwable ignored) {}
        }
        // small preview frame (detail) -> smaller title
        View video = byName("video");
        if (video != null && overlayTitle != null)
            overlayTitle.setTextSize(
                    video.getWidth() < Glass.dp(this, 700) ? 18 : 30);
    }

    private static String strField(Object o, String name) {
        try {
            Object v = o.getClass().getField(name).get(o);
            return v == null ? "" : v.toString();
        } catch (Throwable t) { return ""; }
    }

    /** Pure, honest: unknown -> "" (omit, never fake). */
    static String audioFormatLabel(String mime, String codecs) {
        String m = (mime == null ? "" : mime).toLowerCase();
        String c = (codecs == null ? "" : codecs).toLowerCase();
        if (m.contains("eac3") || c.startsWith("ec-3"))
            return "Dolby Digital Plus";
        if (m.contains("ac3") || c.startsWith("ac-3"))
            return "Dolby Digital";
        if (m.contains("truehd") || c.contains("truehd"))
            return "Dolby TrueHD";
        if (m.contains("dts") || c.contains("dts")) return "DTS";
        if (m.contains("mp4a") || m.contains("aac")) return "AAC";
        if (m.contains("opus")) return "Opus";
        if (m.contains("flac")) return "FLAC";
        if (m.contains("vorbis")) return "Vorbis";
        if (m.contains("mpeg") || m.contains("mp3")) return "MP3";
        if (m.contains("av3a")) return "AV3A";
        return "";
    }

    /** transfer: Media3 C.COLOR_TRANSFER_* ST2084=6 HLG=7 SDR=3 */
    static String videoFormatLabel(String mime, String codecs,
            int transfer) {
        String m = (mime == null ? "" : mime).toLowerCase();
        String c = (codecs == null ? "" : codecs).toLowerCase();
        if (m.contains("dolby-vision") || c.startsWith("dvh")
                || c.startsWith("dav")) return "Dolby Vision";
        if (transfer == 6) return "HDR10";
        if (transfer == 7) return "HLG";
        if (transfer == 3) return "SDR";
        return "";
    }

    // ---------- v8.5 helpers ----------
    /** Pure: choose display number. Parsed wins unless it is
     *  duplicated across items or impossible for the list size,
     *  then position (1-based, reversed-aware) wins. */
    static String pickEpisodeNumber(String parsed, int pos, int total,
            boolean reversed, boolean duplicate) {
        // v8.21.11 parsed may be a badge like "3上"/"3下"
        // (boss: [5.7GB]03-第03期（上） showed position 5
        // because 上/下 share number 3 and duplicate forced
        // position). Real number+suffix wins; only an exact
        // duplicate badge falls back to position.
        int p = -1;
        try {
            java.util.regex.Matcher mm = java.util.regex.Pattern
                    .compile("^(\\d{1,4})").matcher(
                            parsed == null ? "" : parsed);
            if (mm.find()) p = Integer.parseInt(mm.group(1));
        } catch (Throwable ignored) {}
        boolean bad = p <= 0 || duplicate;
        if (!bad) return parsed;
        if (pos < 0) return p > 0 ? String.valueOf(p) : "";
        int n = reversed && total > 0 ? total - pos : pos + 1;
        return String.valueOf(Math.max(1, n));
    }

    private String episodeDisplayNumber(String raw, View item) {
        String parsed = episodeBadge(raw);
        int pos = -1, total = episodeTotal();
        boolean duplicate = false;
        try {
            View ep = byName("episode");
            if (ep instanceof androidx.recyclerview.widget.RecyclerView) {
                pos = ((androidx.recyclerview.widget.RecyclerView) ep)
                        .getChildAdapterPosition(item);
                if (ep instanceof ViewGroup && !parsed.isEmpty()) {
                    ViewGroup g = (ViewGroup) ep;
                    for (int i = 0; i < g.getChildCount(); i++) {
                        View c = g.getChildAt(i);
                        if (c == item || !(c instanceof TextView)) continue;
                        String otherRaw = episodeRaw((TextView) c);
                        // only compare fresh raw names, not our
                        // already-styled numbers
                        if (otherRaw.trim().equals(parsed)) continue;
                        if (parsed.equals(episodeBadge(otherRaw))) {
                            duplicate = true; break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        detectRevSort();
        return pickEpisodeNumber(parsed, pos, total, revSort, duplicate);
    }

    private String episodeLabel(String raw) {
        return epLabelOf(episodeBadge(raw));
    }

    /** v8.21.11 real episode badge from the original name:
     *  第03期（上）-> 3上, 第3集下 -> 3下, S01E03 -> 3,
     *  EP03 -> 3, 03期上 -> 3上. "" when nothing trustworthy
     *  (caller falls back to list position). Pure. */
    static String episodeBadge(String raw) {
        try {
            String t = raw == null ? "" : raw.trim();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("第\\s*(\\d{1,4})\\s*[集话期]\\s*[（(]?\\s*([上下中])?")
                    .matcher(t);
            if (m.find()) return Integer.parseInt(m.group(1))
                    + (m.group(2) == null ? "" : m.group(2));
            m = java.util.regex.Pattern.compile(
                    "(?i)(?:^|[^a-z0-9])s\\d{1,2}e(\\d{1,4})(?:[^0-9]|$)")
                    .matcher(t);
            if (m.find()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
            m = java.util.regex.Pattern.compile(
                    "(?i)(?:^|[^a-z0-9])(?:ep|e)\\s*(\\d{1,4})\\s*[（(]?\\s*([上下中])?")
                    .matcher(t);
            if (m.find()) return Integer.parseInt(m.group(1))
                    + (m.group(2) == null ? "" : m.group(2));
            m = java.util.regex.Pattern.compile(
                    "(?:^|[^0-9])(\\d{1,4})\\s*[集话期]\\s*[（(]?\\s*([上下中])")
                    .matcher(t);
            if (m.find()) return Integer.parseInt(m.group(1))
                    + m.group(2);
            if (t.matches("\\d{1,4}"))
                return String.valueOf(Integer.parseInt(t));
        } catch (Throwable ignored) {}
        return "";
    }
    /** Badge -> label: 3上 -> 第3上, 3 -> 第3集. Pure. */
    static String epLabelOf(String badge) {
        if (badge == null || badge.isEmpty()) return "";
        return badge.matches("\\d+[上下中]")
                ? "第" + badge : "第" + badge + "集";
    }

    /** Extract episode number: 第12集 / E12 / EP12 / trailing 12 /
     *  list position. Filename-style names yield their number. */
    private String episodeNumber(String raw, View item) {
        try {
            String t = raw == null ? "" : raw.trim();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("第\\s*(\\d{1,4})\\s*[集话期]")
                    .matcher(t);
            if (m.find()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
            m = java.util.regex.Pattern
                    .compile("(?i)(?:^|[^a-z0-9])(?:e|ep)\\s*(\\d{1,4})(?:[^0-9]|$)")
                    .matcher(t);
            if (m.find()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
            if (t.matches("\\d{1,4}")) return t;
            if (item != null) {
                View ep = byName("episode");
                if (ep instanceof androidx.recyclerview.widget.RecyclerView) {
                    int pos = ((androidx.recyclerview.widget.RecyclerView) ep)
                            .getChildAdapterPosition(item);
                    if (pos >= 0) return String.valueOf(pos + 1);
                }
            }
            m = java.util.regex.Pattern.compile("(\\d{1,3})\\s*$")
                    .matcher(t);
            if (m.find()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
        } catch (Throwable ignored) {}
        return "";
    }

    /** Never a blank detail page: backdrop+title are already up;
     *  this pill says loading, then slow/retry guidance. */
    private void showLoadingHint() {
        try {
            View content = findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return;
            ViewGroup root = (ViewGroup) content;
            if (root.getChildCount() == 0
                    || !(root.getChildAt(0) instanceof ViewGroup)) return;
            ViewGroup page = (ViewGroup) root.getChildAt(0);
            loadingView = new TextView(this);
            String name = getIntent() != null
                    ? getIntent().getStringExtra("name") : "";
            loadingView.setText("正在加载「" + (name == null ? "" : name)
                    + "」…");
            loadingView.setTextSize(16);
            loadingView.setTextColor(Glass.themed(0xFFFFFFFF));
            loadingView.setGravity(Gravity.CENTER);
            loadingView.setPadding(Glass.dp(this, 24), Glass.dp(this, 12),
                    Glass.dp(this, 24), Glass.dp(this, 12));
            loadingView.setBackground(Glass.pill(this, 18));
            loadingView.setClickable(false);
            loadingView.setFocusable(false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.CENTER;
            page.addView(loadingView, lp);
        } catch (Throwable ignored) {}
    }

    private void checkDetailReady() {
        try {
            if (detailReady || loadingView == null) return;
            int count = 0;
            View ep = byName("episode");
            if (ep instanceof androidx.recyclerview.widget.RecyclerView
                    && ((androidx.recyclerview.widget.RecyclerView) ep)
                            .getAdapter() != null)
                count = ((androidx.recyclerview.widget.RecyclerView) ep)
                        .getAdapter().getItemCount();
            View flag = byName("flag");
            boolean flagUp = flag != null
                    && flag.getVisibility() == View.VISIBLE;
            if (count > 0 || flagUp) {
                detailReady = true;
                loadingView.setVisibility(View.GONE);
                styleAllRows();
                return;
            }
            long waited = System.currentTimeMillis() - detailOpenedAt;
            if (waited > 20000)
                loadingView.setText("加载较慢，稍等一下；一直空着可按返回重试，或换源");
            else if (waited > 9000)
                loadingView.setText("还在加载，源站响应慢，正在等它返回…");
        } catch (Throwable ignored) {}
    }

    /** TMDB art (backdrop/logo/overview) from persisted cache
     *  first, then network with the TV-local key only; Douban
     *  hi-res poster fallback. No key is ever embedded. */
    private void fetchArtMeta() {
        final String name = getIntent() != null
                ? getIntent().getStringExtra("name") : "";
        final String year = getIntent() != null
                ? getIntent().getStringExtra("hgYear") : "";
        if (name == null || name.trim().isEmpty()) return;
        new Thread(() -> {
            try {
                Store store = new Store(this);
                TmdbArt.Meta meta = null;
                java.util.Map<String, TmdbArt.Meta> cache =
                        TmdbArt.parseMetaCache(store.tmdbMetaCache());
                meta = cache.get(name + "|" + (year == null ? "" : year));
                if (meta == null) meta = cache.get(name + "|");
                if (meta != null && meta.isEmpty()) meta = null;
                // v8.7 purge wrong-drama cached art (EXAM-type)
                if (meta != null && !TmdbArt.yearCompatible(
                        year == null ? "" : year, meta.year))
                    meta = null;
                String key = TmdbArt.effectiveKey(store.tmdbKey());
                if ((meta == null || meta.logo.isEmpty())
                        && !key.isEmpty()) {
                    TmdbArt.Meta fresh = TmdbArt.fetchMeta(
                            key, name, year == null ? "" : year);
                    if (fresh != null && !fresh.isEmpty()) {
                        meta = fresh;
                        try { // share with home hero cache
                            java.util.LinkedHashMap<String, TmdbArt.Meta> all =
                                    TmdbArt.parseMetaCache(
                                            store.tmdbMetaCache());
                            all.put(name + "|"
                                    + (year == null ? "" : year), fresh);
                            store.setTmdbMetaCache(
                                    TmdbArt.serializeMetaCache(all));
                        } catch (Throwable ignored) {}
                    }
                }
                final TmdbArt.Meta out = meta;
                // v8.20.03 always fetch 豆瓣 (rating badge + hi-res
                // portrait poster when TMDB backdrop missing)
                DoubanArt.Info info = DoubanArt.fetchInfo(
                        name, year == null ? "" : year);
                if (info.rating.isEmpty()) {
                    String alt = cleanSearchTitle(name);
                    if (!alt.isEmpty() && !alt.equals(name))
                        info = DoubanArt.fetchInfo(alt,
                                year == null ? "" : year);
                }
                if (info.rating.isEmpty()) {
                    String alt = DoubanArt.stripSeason(name);
                    if (!alt.isEmpty() && !alt.equals(name))
                        info = DoubanArt.fetchInfo(alt,
                                year == null ? "" : year);
                }
                final String dp = info.poster, ds = info.summary;
                final String dr = info.rating;
                main.post(() -> { applyArt(out, dp, ds);
                    showDoubanRating(dr,
                            out == null ? "" : out.rating); });
            } catch (Throwable ignored) {}
        }, "hg-art").start();
    }

    /** v8.20.09 boss: 豆瓣评分 shows on HOME only; detail
     *  page must NOT show 豆瓣. Detail keeps MOVIE DB badge.
     *  (Douban fetch above still supplies hi-res poster.) */
    private void showDoubanRating(String douban, String tmdb) {
        // v8.20.10 boss: no TMDB/MOVIE DB rating on detail
        // page (home keeps its rating badge). Hide any badge
        // an earlier version of this page already added.
        try {
            View content0 = findViewById(android.R.id.content);
            if (content0 instanceof ViewGroup
                    && ((ViewGroup) content0).getChildCount() > 0
                    && ((ViewGroup) content0).getChildAt(0)
                            instanceof ViewGroup) {
                ViewGroup page0 = (ViewGroup)
                        ((ViewGroup) content0).getChildAt(0);
                for (int i = 0; i < page0.getChildCount(); i++)
                    if ("hg_rating".equals(
                            page0.getChildAt(i).getTag()))
                        page0.getChildAt(i)
                                .setVisibility(View.GONE);
            }
        } catch (Throwable ignored) {}
        if (true) return;
        try {
            String text = "";
            if (tmdb != null && !tmdb.isEmpty())
                text = "MOVIE DB " + tmdb;
            if (text.isEmpty()) return;
            ratingBadgeText = text;
            View content = findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)
                    || ((ViewGroup) content).getChildCount() == 0
                    || !(((ViewGroup) content).getChildAt(0)
                            instanceof ViewGroup)) return;
            ViewGroup page = (ViewGroup)
                    ((ViewGroup) content).getChildAt(0);
            TextView badge = null;
            for (int i = 0; i < page.getChildCount(); i++)
                if ("hg_rating".equals(page.getChildAt(i).getTag())
                        && page.getChildAt(i) instanceof TextView)
                    badge = (TextView) page.getChildAt(i);
            if (badge == null) {
                badge = new TextView(this);
                badge.setTag("hg_rating");
                badge.setTextSize(14);
                badge.setTypeface(
                        android.graphics.Typeface.DEFAULT_BOLD);
                badge.setTextColor(Glass.themed(0xFFFFFFFF));
                badge.setGravity(Gravity.CENTER);
                badge.setSingleLine(true);
                badge.setFocusable(false);
                badge.setPadding(Glass.dp(this, 14),
                        Glass.dp(this, 6), Glass.dp(this, 14),
                        Glass.dp(this, 6));
                android.graphics.drawable.GradientDrawable bg =
                        new android.graphics.drawable
                                .GradientDrawable();
                bg.setColor(Glass.themed(0xE601B4E4)); // MOVIE DB teal
                bg.setCornerRadius(Glass.dp(this, 10));
                bg.setStroke(Glass.dp(this, 1), Glass.themed(0x66FFFFFF));
                badge.setBackground(bg);
                android.widget.RelativeLayout.LayoutParams lp =
                        new android.widget.RelativeLayout
                                .LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                Glass.dp(this, 36));
                lp.addRule(android.widget.RelativeLayout
                        .ALIGN_PARENT_END);
                lp.rightMargin = Glass.dp(this, 48);
                lp.topMargin = Glass.dp(this, 30);
                page.addView(badge, lp);
            }
            badge.setText(text);
            badge.setVisibility(View.VISIBLE);
            badge.bringToFront();
        } catch (Throwable ignored) {}
    }

    private void applyArt(TmdbArt.Meta meta, String doubanPoster,
                          String doubanSummary) {
        try {
            if (isFinishing()) return;
            if (posters == null) posters = new PosterLoader(this);
            if (meta != null) {
                if (!meta.overview.isEmpty()) {
                    artOverview = meta.overview;
                    View c = byName("content");
                    if (c instanceof TextView)
                        ((TextView) c).setText("简介：" + meta.overview);
                }
                String artUrl = !meta.backdrop.isEmpty()
                        ? meta.backdrop : meta.poster;
                if (!artUrl.isEmpty() && bgArtView != null) {
                    final String u = TmdbArt.shrinkBackdrop(artUrl);
                    bgArtView.setAlpha(0.9f);
                    // v8.21.30 portrait poster must not decode
                    // in banner mode (720x1080 -> 360x540 -> blur)
                    posters.loadHero(u, !meta.backdrop.isEmpty(), bmp -> {
                        if (bmp != null && !isFinishing())
                            bgArtView.setBitmapFor(detailBgKey(), bmp);
                    });
                    // warm episode-cover art too
                    posters.prefetchLarge(u);
                }
                if (!meta.logo.isEmpty()) {
                    artLogoUrl = meta.logo;
                    showLogo(meta.logo);
                }
            }
            if (artOverview.isEmpty() && doubanSummary != null
                    && !doubanSummary.isEmpty()) {
                artOverview = doubanSummary;
                View c = byName("content");
                if (c instanceof TextView)
                    ((TextView) c).setText("简介：" + doubanSummary);
            }
            if (doubanPoster != null && !doubanPoster.isEmpty()) {
                posters.loadBitmap(doubanPoster, true, bmp -> {
                    if (bmp == null || isFinishing()) return;
                    episodePoster = bmp;
                    episodeCoverSrc = null;
                    styleAllRows();
                    // portrait-safe backdrop if no TMDB backdrop
                    if ((meta == null || meta.backdrop.isEmpty())
                            && bgArtView != null)
                        // v8.21.28 rank guard: douban portrait never
                        // overwrites a shown landscape backdrop
                        bgArtView.setBitmapFor(detailBgKey(), bmp);
                });
            }
        } catch (Throwable ignored) {}
    }

    private void showLogo(String url) {
        try {
            if (posters == null) posters = new PosterLoader(this);
            posters.loadBitmap(url, true, bmp -> {
                if (bmp == null || isFinishing()) return;
                // v8.6 ROOT CAUSE logo never showed: name's parent
                // is the base RelativeLayout page, not LinearLayout,
                // so the old insert condition was always false.
                // Overlay the logo where the title sits instead.
                try {
                    View content = findViewById(android.R.id.content);
                    if (content instanceof ViewGroup
                            && ((ViewGroup) content).getChildCount() > 0
                            && ((ViewGroup) content).getChildAt(0)
                                    instanceof ViewGroup) {
                        ViewGroup page = (ViewGroup)
                                ((ViewGroup) content).getChildAt(0);
                        if (logoView == null) {
                            logoView = new ImageView(this);
                            logoView.setScaleType(
                                    ImageView.ScaleType.FIT_START);
                            logoView.setAdjustViewBounds(true);
                            android.widget.RelativeLayout.LayoutParams lp =
                                    new android.widget.RelativeLayout
                                            .LayoutParams(
                                            Glass.dp(this, 380),
                                            Glass.dp(this, 60));
                            View nameV = byName("name");
                            if (nameV != null && nameV.getId() != 0) {
                                lp.addRule(android.widget.RelativeLayout
                                        .ALIGN_START, nameV.getId());
                                lp.addRule(android.widget.RelativeLayout
                                        .ALIGN_TOP, nameV.getId());
                            } else {
                                lp.leftMargin = Glass.dp(this, 516);
                                lp.topMargin = Glass.dp(this, 28);
                            }
                            page.addView(logoView, lp);
                        }
                        logoView.setImageBitmap(bmp);
                        logoReady = true;
                        syncLogoVisibility();
                    }
                } catch (Throwable ignored) {}
                if (overlayLogo != null) {
                    overlayLogo.setImageBitmap(bmp);
                    overlayLogo.setVisibility(View.VISIBLE);
                }
            });
        } catch (Throwable ignored) {}
    }

    /** v8.5 synopsis popup in our glass-dark UI (base white
     *  AlertDialog looked abrupt against the backdrop). */
    private void hookDescDialog() {
        View desc = byName("desc");
        if (desc != null) desc.setOnClickListener(v -> showSynopsis());
        View content = byName("content");
        if (content != null) {
            content.setClickable(true);
            content.setOnClickListener(v -> showSynopsis());
        }
    }

    private void showSynopsis() {
        try {
            // v8.8 boss: popup must match detail synopsis exactly,
            // so read the detail content view first (artOverview
            // could differ from what detail actually shows)
            String text = "";
            View c0 = byName("content");
            if (c0 instanceof TextView)
                text = String.valueOf(((TextView) c0).getText())
                        .replaceFirst("^简介[:：]\\s*", "").trim();
            // v8.20.05 detail shows only 1-2 lines; 简介 popup
            // must show the FULL text: take the longest source.
            if (artOverview != null
                    && artOverview.trim().length() > text.length())
                text = artOverview.trim();
            if (getIntent() != null) {
                String hg = getIntent().getStringExtra("hgContent");
                if (hg != null && hg.trim().length() > text.length())
                    text = hg.trim();
            }
            if (text == null || text.trim().isEmpty())
                text = "暂无简介";
            android.app.Dialog dialog = new android.app.Dialog(this);
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(Glass.dp(this, 36), Glass.dp(this, 28),
                    Glass.dp(this, 36), Glass.dp(this, 28));
            android.graphics.drawable.GradientDrawable panelBg =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.TL_BR,
                            new int[]{Glass.themed(0xF21B2A44), Glass.themed(0xF20B1626)});
            panelBg.setCornerRadius(Glass.dp(this, 22));
            panelBg.setStroke(Glass.dp(this, 1), Glass.themed(0x664FC3F7));
            panel.setBackground(panelBg);
            TextView title = new TextView(this);
            String name = getIntent() != null
                    ? getIntent().getStringExtra("name") : "";
            title.setText(name == null ? "简介" : name);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setTextSize(28);
            title.setTextColor(Glass.themed(0xFFFFE9C4));
            panel.addView(title);
            android.widget.ScrollView scroll =
                    new android.widget.ScrollView(this);
            TextView body = new TextView(this);
            body.setText(text.trim());
            body.setTextSize(17);
            body.setTextColor(Glass.themed(0xFFDCE9FA));
            body.setLineSpacing(0, 1.35f);
            body.setPadding(0, Glass.dp(this, 16), 0, 0);
            scroll.addView(body);
            panel.addView(scroll, new LinearLayout.LayoutParams(
                    Glass.dp(this, 720), Glass.dp(this, 300)));
            TextView hint = new TextView(this);
            hint.setText("按返回关闭");
            hint.setTextSize(13);
            hint.setTextColor(Glass.themed(0xFF8FA8C4));
            hint.setGravity(Gravity.END);
            hint.setPadding(0, Glass.dp(this, 14), 0, 0);
            panel.addView(hint);
            dialog.setContentView(panel);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(
                                Glass.themed(0x00000000)));
                dialog.getWindow().setDimAmount(0.55f);
            }
            dialog.show();
        } catch (Throwable ignored) {}
    }
}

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
import android.widget.RelativeLayout;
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
        start(activity, key, id, name, pic, year, backdrop,
                content, "", "", "", "", "");
    }

    public static void start(Activity activity, String key, String id,
                             String name, String pic, String year,
                             String backdrop, String content,
                             String area, String actor,
                             String director, String type,
                             String remarks) {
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
        intent.putExtra("hgArea", area == null ? "" : area);
        intent.putExtra("hgActor", actor == null ? "" : actor);
        intent.putExtra("hgDirector",
                director == null ? "" : director);
        intent.putExtra("hgType", type == null ? "" : type);
        intent.putExtra("hgRemarks",
                remarks == null ? "" : remarks);
        activity.startActivity(intent);
        try { activity.overridePendingTransition(
                android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Throwable ignored) {}
    }

    public static void startUrl(Activity activity, String url) {
        start(activity, "push_agent", url, url, null);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v3.05 download/buffer: base LoadControl reads
        // Prefers "buffer" (1..10, default clamped 1 =
        // 50s min/max). x4 = 200s target so mid/high
        // bitrate keeps downloading ahead instead of
        // stopping at 50s; byte cap (~144MB muxed)
        // still bounds memory. Set before super so the
        // player built in base onCreate picks it up.
        try {
            Class<?> pf = Class.forName(
                    "com.github.catvod.utils.Prefers");
            pf.getMethod("put", String.class, Object.class)
                    .invoke(null, "buffer",
                            Integer.valueOf(4));
        } catch (Throwable ignored) {}
        // v8.3 white-flash fix: dark window before base builds UI
        try {
            if (getWindow() != null) getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0xFF0B1626));
        } catch (Throwable ignored) {}
        try {
            setRequestedOrientation(android.content.pm
                    .ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } catch (Throwable ignored) {}
        try {
            if (!getSharedPreferences("phone", MODE_PRIVATE)
                    .getBoolean("skip_intro_outro", true))
                Gateway.clearSkipPoints();
        } catch (Throwable ignored) {}
        super.onCreate(savedInstanceState);
        try {
            getWindow().getDecorView().setBackgroundColor(0xFF0B1626);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        // v3.22: account sync pauses while player page up
        AccountSync.playbackActive = true;
    }

    @Override
    protected void onPause() {
        AccountSync.playbackActive = false;
        super.onPause();
    }

    /** v3.22 boss: every title hangs on 正在加载.
     *  Base parse/url/timeout errors used to leave the
     *  loading pill spinning forever with no message.
     *  Surface the failure plainly instead. */
    @Override
    public void onErrorEvent(
            com.fongmi.android.tv.event.ErrorEvent event) {
        super.onErrorEvent(event);
        try {
            playErrorShown = true;
            String msg = event == null ? ""
                    : event.getMsg();
            // v3.25: error != unconfigured. Only claim
            // netdisk when no config proof exists;
            // configured users get the real error.
            boolean proven = false;
            try {
                java.util.Map<String, ?> all =
                        getSharedPreferences("phone",
                                MODE_PRIVATE).getAll();
                for (java.util.Map.Entry<String, ?> e
                        : all.entrySet())
                    if ((e.getKey().startsWith(
                                    "netdisk_ok_")
                            || e.getKey().equals(
                                    "netdisk_proven_playback"))
                            && Boolean.TRUE.equals(
                                    e.getValue()))
                        proven = true;
            } catch (Throwable ignored) {}
            String text = proven
                    ? "播放失败，请换线路重试"
                            + (msg == null || msg.isEmpty()
                                    ? "" : "（" + msg + "）")
                    : "网盘还没有配置，请先配置网盘登录"
                            + (msg == null || msg.isEmpty()
                                    ? "" : "（" + msg + "）");
            // v3.25 boss: prompt below player only,
            // nothing inside player frame.
            if (skinLoading != null)
                skinLoading.setVisibility(View.GONE);
            com.fongmi.android.tv.utils.Notify.show(text);
        } catch (Throwable ignored) {}
    }

    private final android.os.Handler main =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private long lastChangeAt = 0;
    // v8.4 player top overlay + episode cover art
    private FrameLayout playerOverlay;
    private PhonePlayer phonePlayer;
    private TextView overlayTitle, overlayRes, overlayClock, overlayEpisode;
    private View overlayLeft, overlayTitleBox;
    private android.graphics.Bitmap episodePoster;
    private PosterLoader posters;
    private boolean overlayLoopOn = false;
    private int overlayTickCount = 0; // v3.03 perf
    // v3.18 boss: 观影统计拖进度不算看一遍, 统计全部
    // 真实播放时长. Real-watch ledger sampled from the
    // player every patrol tick: only media time that
    // actually played is credited (a seek jump credits
    // at most the wall-clock x speed that really
    // elapsed, never the skipped span). Coverage
    // intervals (union, per episode) decide 一遍/看完/
    // 成就集数, so rewatching the same minutes or
    // dragging past half cannot farm them; total/title/
    // day duration ledgers credit every real second,
    // rewatches included.
    private String watchKey = "";
    private String watchTitle = "";
    private String watchEpKey = "";
    private long watchSamplePos = -1;
    private long watchSampleAt = 0;
    private long watchPendingMs = 0;
    private long watchLastFlushAt = 0;
    private boolean watchMigChecked = false;
    private java.util.List<long[]> watchCov =
            new java.util.ArrayList<>();
    private java.util.List<long[]> watchCycleCov =
            new java.util.ArrayList<>();
    private long watchCovEpMs = 0;
    private long watchCycleCovEpMs = 0;
    private long watchCovTitleMs = 0;
    private long watchCycleCovTitleMs = 0;
    private boolean watchCovDirty = false;
    // v8.5 detail art / loading / episode label state
    private BackdropView bgArtView; // v8.6 portrait-safe backdrop
    private ImageView logoView, overlayLogo;
    private boolean logoReady = false;
    private android.graphics.Bitmap episodeCoverCropped;
    private android.graphics.Bitmap episodeCoverSrc;
    private TextView loadingView;
    private String artOverview = "", artLogoUrl = "", currentEpisode = "";
    // v3.16 boss: 自动播放下一集集数不变化. currentEpisode
    // was only stamped when the playing item happened to be
    // a VISIBLE cover-mode grid child being restyled; in
    // fullscreen auto-next the new episode is off-screen
    // (and text mode never stamped at all), so the old
    // label stuck. Real state now comes from the base
    // player itself (VideoActivity.getEpisode() /
    // getEpisodePosition(), i.e. the activated episode in
    // mEpisodeAdapter), refreshed on every title read.
    private java.lang.reflect.Method baseGetEpisode;
    private java.lang.reflect.Method baseGetEpisodePosition;
    private java.lang.reflect.Field baseEpisodeAdapter;
    private int lastBaseEpisodePos = -1;
    private String lastBaseEpisodeTitle = "";
    private long detailOpenedAt = 0;
    private boolean detailReady = false;
    private boolean detailRetried = false;
    private boolean playErrorShown = false;
    private boolean originalMode = false; // v8.7 原始 episode list
    private boolean revSort = false; // v8.8 tracked 倒序 state
    private boolean revSortKnown = false;
    private boolean arrayListenerHooked = false;
    // v8.10: preview poster (no black reload), one-shot quick
    // focus, episode raw-text tracking across adapter rebinds
    private ImageView previewPoster;
    private ImageView skinPreview; // v2.46 holder-level preview
    private View skinLoading; // v2.48 glass loading over preview
    private boolean quickFocusDone = false;
    private final java.util.WeakHashMap<View, String[]> epStyled =
            new java.util.WeakHashMap<>();
    // v2.30 boss: 正在播放小动画+封面下方小进度条
    private final java.util.WeakHashMap<TextView, EpFxDrawable>
            epFx = new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<TextView, String>
            epSig = new java.util.WeakHashMap<>();
    private boolean epFxLoopOn = false;

    /** Equalizer bars + bottom progress over playing episode. */
    final class EpFxDrawable extends
            android.graphics.drawable.Drawable {
        float progress = 0f;
        int phase = 0;
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            android.graphics.Paint pt = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            float trackH = Math.max(4f, sdp(4));
            float y0 = b.bottom - trackH - sdp(4);
            float x0 = b.left + sdp(8), x1 = b.right - sdp(8);
            pt.setColor(0x66FFFFFF);
            c.drawRoundRect(x0, y0, x1, y0 + trackH,
                    trackH / 2, trackH / 2, pt);
            pt.setColor(skinAccent());
            float fx = x0 + (x1 - x0)
                    * Math.max(0f, Math.min(1f, progress));
            if (fx > x0) c.drawRoundRect(x0, y0, fx,
                    y0 + trackH, trackH / 2, trackH / 2, pt);
            // v2.31 boss: 封面没有正在播放小动画 -- bars
            // were tiny white on busy poster. Dark pill
            // backdrop + bigger accent bars, unmissable.
            float bw = Math.max(5f, sdp(6f));
            float gap = sdp(4);
            float base = y0 - sdp(8);
            float pillW = sdp(10) + 3 * bw + 2 * gap + sdp(10);
            float pillH = sdp(34);
            // v2.31 boss: 两选集统一抽屉款 -- bars top-right
            x0 = b.right - pillW - sdp(4);
            base = b.top + pillH + sdp(4);
            pt.setShadowLayer(0, 0, 0, 0);
            pt.setColor(0xB3000000);
            c.drawRoundRect(x0 - sdp(2), base - pillH,
                    x0 - sdp(2) + pillW, base + sdp(4),
                    pillH / 2, pillH / 2, pt);
            pt.setColor(skinAccent());
            pt.setStrokeWidth(Math.max(1.5f, sdp(1.5f)));
            pt.setStyle(android.graphics.Paint.Style.STROKE);
            c.drawRoundRect(x0 - sdp(2), base - pillH,
                    x0 - sdp(2) + pillW, base + sdp(4),
                    pillH / 2, pillH / 2, pt);
            pt.setStyle(android.graphics.Paint.Style.FILL);
            float[] hs = {0.45f, 1f, 0.65f};
            pt.setColor(0xFFFFFFFF);
            for (int i = 0; i < 3; i++) {
                double wave = 0.55 + 0.45 * Math.sin(
                        phase * 0.9 + i * 2.1);
                float h = (float) (sdp(20) * hs[i] * wave) + sdp(4);
                float x = x0 + sdp(6) + i * (bw + gap);
                c.drawRoundRect(x, base - h, x + bw, base,
                        bw / 2, bw / 2, pt);
            }
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(
                android.graphics.ColorFilter f) {}
        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private float playbackFraction() {
        try {
            View exo = byName("exo");
            Object player = exo == null ? null : exo.getClass()
                    .getMethod("getPlayer").invoke(exo);
            if (player == null) return 0f;
            long pos = ((Number) player.getClass()
                    .getMethod("getCurrentPosition")
                    .invoke(player)).longValue();
            long dur = ((Number) player.getClass()
                    .getMethod("getDuration")
                    .invoke(player)).longValue();
            return dur > 0 ? Math.max(0f,
                    Math.min(1f, (float) pos / dur)) : 0f;
        } catch (Throwable t) { return 0f; }
    }

    private void epFxTick() {
        if (isFinishing() || isDestroyed()) {
            epFxLoopOn = false;
            return;
        }
        try {
            float frac = playbackFraction();
            for (java.util.Map.Entry<TextView, EpFxDrawable> e
                    : new java.util.ArrayList<>(epFx.entrySet())) {
                EpFxDrawable d = e.getValue();
                d.phase++;
                d.progress = frac;
                e.getKey().invalidate();
            }
        } catch (Throwable ignored) {}
        main.postDelayed(this::epFxTick, 160);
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
        com.fongmi.android.tv.utils.Notify.show("正在搜索更多源…");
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
com.fongmi.android.tv.utils.Notify.show("还没找到其他源，可稍后再按换源");
            } catch (Throwable ignored) {}
        }, 15000);
    }

    private boolean isChangeFocused() {
        View f = getCurrentFocus();
        if (f == null) return false;
        int id = f.getId();
        return id == getResources().getIdentifier(
                        "change1", "id", "com.hg.tvmovie")
                || id == getResources().getIdentifier(
                        "change2", "id", "com.hg.tvmovie");
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int raw = event.getKeyCode();
        if (raw == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_DOWN
                && skinExtras != null
                && skinExtras.handleBack())
            return true;
        if (skinLandscape
                && raw == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_DOWN) {
            toggleSkinLandscape();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER
                    || raw == KeyEvent.KEYCODE_NUMPAD_ENTER)
                && isChangeFocused()) {
            onChangePressed(); // feedback only; base click proceeds
        }
        // v8.10: switching episode/line/source reloads the
        // preview; put the poster up immediately, never black
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0
                && (raw == KeyEvent.KEYCODE_DPAD_CENTER
                    || raw == KeyEvent.KEYCODE_ENTER)
                && focusedInRow("episode", "flag", "quality",
                        "quick"))
            showPreviewPoster(true);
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

    private androidx.activity.OnBackPressedCallback skinBackCb;

    /** v2.28 boss: 全屏按返回回到竖屏, 不退出播放.
     *  Key BACK already handled in dispatchKeyEvent; gesture/
     *  predictive back goes through OnBackPressedDispatcher,
     *  so register a callback enabled only in landscape. */
    private void ensureSkinBackCallback() {
        try {
            if (skinBackCb != null) return;
            skinBackCb = new androidx.activity
                    .OnBackPressedCallback(false) {
                @Override public void handleOnBackPressed() {
                    if (skinLandscape) toggleSkinLandscape();
                }
            };
            getOnBackPressedDispatcher().addCallback(this, skinBackCb);
        } catch (Throwable ignored) {}
    }

    /** v2.29 crash guard: base updateFocus() calls
     *  isVisible(findViewById(id)) with no null check; a view
     *  temporarily detached (skin move) made findViewById
     *  return null -> NPE at BaseActivity.isVisible:70
     *  (boss v2.28 stack). Null-safe override. */
    @Override
    protected boolean isVisible(View view) {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    @Override
    protected boolean isGone(View view) {
        return view == null || view.getVisibility() == View.GONE;
    }

    // ---------- v2.29 boss: 自动小窗播放 (PiP) ----------
    private boolean pipPlaying = false;

    private boolean pipShouldEnter() {
        try {
            return skinOn && android.os.Build.VERSION.SDK_INT >= 26
                    && getPackageManager().hasSystemFeature(
                            android.content.pm.PackageManager
                                    .FEATURE_PICTURE_IN_PICTURE)
                    && pipIsPlaying();
        } catch (Throwable ignored) { return false; }
    }

    private boolean pipIsPlaying() {
        try {
            View exo = byName("exo");
            if (exo == null) return false;
            Object player = exo.getClass().getMethod("getPlayer")
                    .invoke(exo);
            return player != null && Boolean.TRUE.equals(
                    player.getClass().getMethod("isPlaying")
                            .invoke(player));
        } catch (Throwable ignored) { return false; }
    }

    private float pipAspectSig = 0f; // v2.71

    private android.app.PictureInPictureParams pipParams() {
        // v2.71 boss: 小窗黑边去掉. Fixed 16:9 window +
        // wider/taller video = black bands inside the
        // small window. Window aspect now follows the
        // real video aspect (clamped to the system PiP
        // range), and selfTransform cover-fills in PiP.
        float a = readVideoAspect();
        if (a <= 0) a = 16f / 9f;
        a = Math.max(0.42f, Math.min(2.39f, a));
        pipAspectSig = a;
        android.app.PictureInPictureParams.Builder b =
                new android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(new android.util.Rational(
                                Math.round(a * 1000), 1000));
        try {
            if (skinHolder != null && skinHolder.getWidth() > 0) {
                int[] loc = new int[2];
                skinHolder.getLocationInWindow(loc);
                b.setSourceRectHint(new android.graphics.Rect(
                        loc[0], loc[1],
                        loc[0] + skinHolder.getWidth(),
                        loc[1] + skinHolder.getHeight()));
            }
        } catch (Throwable ignored) {}
        if (android.os.Build.VERSION.SDK_INT >= 31)
            b.setAutoEnterEnabled(pipPlaying);
        return b.build();
    }

    /** Keep PiP params current so Android 12+ auto-enters
     *  small window on Home while playing. */
    private void syncPipParams() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) return;
            boolean playing = pipShouldEnter();
            float a = readVideoAspect();
            boolean aspectChanged = a > 0
                    && Math.abs(a - pipAspectSig) > 0.02f;
            if (playing == pipPlaying && !aspectChanged)
                return;
            pipPlaying = playing;
            setPictureInPictureParams(pipParams());
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // pre-Android-12 (and gesture-home) fallback
        try {
            if (pipShouldEnter()
                    && !isInPictureInPictureMode())
                enterPictureInPictureMode(pipParams());
        } catch (Throwable ignored) {}
    }

    /** v2.36 boss: 小窗放大回软件播放框变小居中、弹幕
     *  溢出. Root: PiP exit only restored the portrait
     *  branch; returning while skinLandscape (or with the
     *  holder left at PiP/fullscreen size) left the holder
     *  full-height, picture FIT-centred small with black
     *  bands, and the danmaku layer (full holder size)
     *  drawing over the bands. Restore holder/video/
     *  phonePlayer sizes deterministically on exit, and
     *  patrol-enforce in overlayTick so any base/PiP
     *  resize self-heals. Danmaku clipped to the frame. */
    /** v2.72 boss: 详情黑条之前没有. Compare old:
     *  home (PhoneActivity) fills to the screen bottom
     *  with bars SHOWN transparent + LAYOUT_* flags and
     *  decorFitsSystemWindows left at its default; the
     *  player detail instead hid both bars +
     *  FLAG_FULLSCREEN + decorFits=false, and on this
     *  phone that reserves a pure-black strip at the
     *  bottom outside the window (v2.67-v2.71 painting /
     *  explicit overlay sizing / filler could never
     *  reach it; v2.71 showing the nav bar still kept
     *  decorFits=false + NO_LIMITS + explicit sizing,
     *  so the strip stayed, now with the gesture pill).
     *  Portrait detail now restores the exact home
     *  window setup; only the status bar stays hidden
     *  over the black player frame. Landscape keeps
     *  immersive hide (fullscreen fills, boss-verified
     *  v2.66). */
    private void applySkinBars() {
        try {
            android.view.Window w = getWindow();
            w.setNavigationBarColor(
                    android.graphics.Color.TRANSPARENT);
            w.setStatusBarColor(
                    android.graphics.Color.TRANSPARENT);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
                w.setStatusBarContrastEnforced(false);
            }
            try {
                android.view.WindowManager.LayoutParams a =
                        w.getAttributes();
                boolean changed = false;
                if (a.layoutInDisplayCutoutMode != 1) {
                    a.layoutInDisplayCutoutMode = 1;
                    changed = true;
                }
                if (changed) w.setAttributes(a);
            } catch (Throwable ignored) {}
            if (skinLandscape) {
                if (android.os.Build.VERSION.SDK_INT >= 30)
                    w.setDecorFitsSystemWindows(false);
                w.addFlags(android.view.WindowManager
                        .LayoutParams.FLAG_FULLSCREEN);
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.view.WindowInsetsController c =
                            w.getInsetsController();
                    if (c != null) {
                        c.hide(android.view.WindowInsets
                                .Type.statusBars()
                                | android.view.WindowInsets
                                        .Type.navigationBars());
                        c.setSystemBarsBehavior(
                                android.view
                                        .WindowInsetsController
                                        .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    }
                }
            } else {
                // v2.73 boss: 黑条还是有, 从 v2.49 代码找.
                // v2.49 portrait detail ran HgStyle.immersive:
                // decorFits=false + FLAG_FULLSCREEN + BOTH
                // bars hidden, so the decor overlay truly
                // reached the screen bottom. v2.72 showing
                // the nav bar + decorFits=true inset the
                // decor by the nav area = black strip with
                // gesture pill (boss photo). Restore the
                // exact v2.49 immersive window in portrait.
                // v2.75 boss: 底部条还有, 之前版本没有
                // 看代码. v2.49 ran HgStyle.immersive
                // exactly: SDK>=30 insets-controller hide
                // ONLY, legacy SYSTEM_UI flags only below
                // 30. v2.73 set both at once; on Android
                // 17 the legacy flags fight the insets
                // controller and the nav area stayed
                // reserved under the drawer. Match v2.49.
                // v2.76 boss: 黑条依旧. v2.49 immersive
                // included FLAG_FULLSCREEN, but v2.67+
                // patrol re-applies bars every 400ms;
                // legacy fullscreen flag + repeated
                // re-apply can make OEM resize the
                // window excluding the nav area.
                // Modern immersive: decorFits=false +
                // insets hide, no FLAG_FULLSCREEN,
                // layout in screen/no limits so the
                // window surface itself spans the
                // full display incl. nav area.
                w.clearFlags(android.view.WindowManager
                        .LayoutParams.FLAG_FULLSCREEN);
                w.addFlags(android.view.WindowManager
                        .LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | android.view.WindowManager
                                .LayoutParams
                                .FLAG_LAYOUT_NO_LIMITS);
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    w.setDecorFitsSystemWindows(false);
                    android.view.WindowInsetsController c =
                            w.getInsetsController();
                    if (c != null) {
                        c.hide(android.view.WindowInsets
                                .Type.statusBars()
                                | android.view.WindowInsets
                                        .Type.navigationBars());
                        c.setSystemBarsBehavior(
                                android.view
                                        .WindowInsetsController
                                        .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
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
            }
        } catch (Throwable ignored) {}
    }

    /** v2.74 boss: 底部变成模糊条了. The v2.73 blurred
     *  poster + scrim covered the gap under the drawer,
     *  so the black strip became a blurred strip. Blur
     *  layer deleted outright; the drawer gradient itself
     *  paves the bottom (overlay carries the same
     *  gradient, drawer extended to the real screen
     *  bottom in restoreSkinFrame). */
    private android.graphics.drawable.GradientDrawable
            drawerGradient() {
        return new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable
                        .Orientation.TOP_BOTTOM,
                new int[]{0xFF2A2438, 0xFF1A1626,
                        0xFF14101E});
    }

    private void restoreSkinFrame() {
        try {
            if (!skinOn || skinHolder == null) return;
            // v2.68 boss: 底部黑条去掉. v2.67 painted
            // decor/nav once, but onWindowFocus ->
            // HgStyle.immersive repaints decor navy-black
            // + transparent nav every focus change, so
            // the strip under the drawer came back.
            // Patrol-enforce drawer bottom colour on
            // window/decor/nav + overlay full-bleed.
            try {
                // v2.72: restore old/home window setup
                // (see applySkinBars) and old overlay
                // sizing: MATCH_PARENT in decor, no
                // explicit real-display size, no insets
                // consumption, no filler -- those v2.70/
                // v2.71 trials kept the black strip.
                // Layers painted drawer-bottom colour so
                // any residual edge blends with gradient.
                applySkinBars();
                getWindow().setBackgroundDrawable(
                        new android.graphics.drawable
                                .ColorDrawable(0xFF14101E));
                View decor = getWindow().getDecorView();
                decor.setBackgroundColor(0xFF14101E);
                View content = findViewById(android.R.id.content);
                if (content != null)
                    content.setBackgroundColor(0xFF14101E);
                if (skinOverlay != null) {
                    // v2.75: solid drawer-bottom colour.
                    // A full-height gradient behind the
                    // drawer met the drawer gradient at a
                    // different phase = visible strip at
                    // the seam. Solid #14101E is exactly
                    // the drawer bottom colour, so any
                    // residual gap is invisible.
                    skinOverlay.setBackgroundColor(0xFF14101E); // v2.77 drawer bottom colour
                    skinOverlay.setPadding(0, 0, 0, 0);
                    skinOverlay.setFitsSystemWindows(false);
                    ViewGroup.LayoutParams olp =
                            skinOverlay.getLayoutParams();
                    boolean oMargin = olp instanceof ViewGroup
                            .MarginLayoutParams
                            && (((ViewGroup.MarginLayoutParams)
                                    olp).leftMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    olp).topMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    olp).rightMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    olp).bottomMargin != 0);
                    if (olp == null || olp.width != -1
                            || olp.height != -1 || oMargin) {
                        FrameLayout.LayoutParams nlp =
                                new FrameLayout.LayoutParams(
                                        -1, -1);
                        nlp.setMargins(0, 0, 0, 0);
                        skinOverlay.setLayoutParams(nlp);
                    }
                    if (skinBottomFiller != null)
                        skinBottomFiller.setVisibility(
                                View.GONE); // v2.76 blur covers bottom
                }
                if (skinCol != null) {
                    skinCol.setBackgroundColor(0x00000000); // v2.76 blur through
                    skinCol.setPadding(0, 0, 0, 0);
                }
            } catch (Throwable ignored) {}
            if (android.os.Build.VERSION.SDK_INT >= 26
                    && isInPictureInPictureMode()) return;
            android.util.DisplayMetrics dm =
                    getResources().getDisplayMetrics();
            int sw = Math.min(dm.widthPixels, dm.heightPixels);
            ViewGroup.LayoutParams raw =
                    skinHolder.getLayoutParams();
            if (raw instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp =
                        (LinearLayout.LayoutParams) raw;
                int wantH = skinLandscape ? -1
                        : (skinHolderCustomH > 0
                        ? skinHolderCustomH
                        : smartPortraitH(sw)) + drawerOverlap();
                if (!skinRestoring
                        && (lp.width != -1 || lp.height != wantH
                        || lp.leftMargin != 0
                        || lp.rightMargin != 0
                        || lp.topMargin != 0
                        || lp.bottomMargin != 0)) {
                    lp.width = -1;
                    lp.height = wantH;
                    lp.setMargins(0, 0, 0, 0);
                    lp.gravity = Gravity.TOP
                            | Gravity.CENTER_HORIZONTAL;
                    skinHolder.setLayoutParams(lp);
                }
            }
            if (skinScroll != null)
                skinScroll.setVisibility(skinLandscape
                        ? View.GONE : View.VISIBLE);
            if (skinDetailWrap != null) {
                skinDetailWrap.setVisibility(skinLandscape
                        ? View.GONE : View.VISIBLE);
                // v2.70 boss: 播放框背景纯黑. Wrap corner
                // zone behind drawer rounded top = pure
                // black, seamless with black player frame.
                skinDetailWrap.setBackground(
                        new android.graphics.drawable
                                .GradientDrawable(
                                android.graphics.drawable
                                        .GradientDrawable
                                        .Orientation.TOP_BOTTOM,
                                new int[]{0xFF000000,
                                        0x00000000,
                                        0x00000000})); // v2.76 black corners top, transparent bottom over blur
                skinDetailWrap.setPadding(0, 0, 0, 0);
                skinDetailWrap.setFitsSystemWindows(false);
            }
            if (skinScroll != null) {
                skinScroll.setPadding(0, 0, 0, 0);
                skinScroll.setFitsSystemWindows(false);
            }
            // video fills holder, phonePlayer (danmaku)
            // fills video: danmaku can never draw outside
            // the player frame.
            // v2.67 landscape: un-clip holder+ancestors
            // so full-display geometry can cover inset
            // strips; portrait keeps clipping (drawer
            // rounded corners / danmaku bounds).
            // v2.70 boss: 播放框背景纯黑 (portrait bands
            // above/below fitted video were drawer
            // purple). Holder pure black both ways.
            skinHolder.setBackgroundColor(0xFF000000);
            skinHolder.setClipChildren(!skinLandscape);
            skinHolder.setClipToPadding(!skinLandscape);
            skinHolder.setPadding(0, 0, 0, 0);
            android.view.ViewParent anc =
                    skinHolder.getParent();
            while (anc instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) anc;
                vg.setClipChildren(!skinLandscape);
                vg.setClipToPadding(!skinLandscape);
                if (skinLandscape) {
                    vg.setPadding(0, 0, 0, 0);
                    vg.setFitsSystemWindows(false);
                }
                anc = vg.getParent();
            }
            // v2.77 boss: 黑条依旧. Extend col (direct
            // overlay child, FrameLayout negative bottom
            // margin -- the exact mechanism the blur
            // layer proved paints the strip area) by
            // 160dp in portrait; landscape margin 0 so
            // fullscreen holder is exact. Drawer margin
            // stays 0. Ancestors un-clipped in portrait.
            try {
                if (skinCol != null) {
                    skinCol.setClipChildren(false);
                    skinCol.setClipToPadding(false);
                    ViewGroup.LayoutParams clp =
                            skinCol.getLayoutParams();
                    if (clp instanceof FrameLayout.LayoutParams) {
                        FrameLayout.LayoutParams flp =
                                (FrameLayout.LayoutParams) clp;
                        int wantM = skinLandscape ? 0 : -sdp(160);
                        if (flp.bottomMargin != wantM) {
                            flp.bottomMargin = wantM;
                            skinCol.setLayoutParams(flp);
                        }
                    }
                }
                if (skinOverlay != null) {
                    skinOverlay.setClipChildren(false);
                    skinOverlay.setClipToPadding(false);
                }
                View decor2 = getWindow().getDecorView();
                if (decor2 instanceof ViewGroup) {
                    ((ViewGroup) decor2).setClipChildren(false);
                    ((ViewGroup) decor2).setClipToPadding(false);
                }
                if (skinDetailWrap != null
                        && skinDetailWrap.getLayoutParams()
                        instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams dlp =
                            (LinearLayout.LayoutParams)
                                    skinDetailWrap.getLayoutParams();
                    if (dlp.bottomMargin != 0) {
                        dlp.bottomMargin = 0;
                        skinDetailWrap.setLayoutParams(dlp);
                    }
                }
            } catch (Throwable ignored) {}
            View video = byName("video");
            if (video != null) {
                if (video.getParent() == skinHolder) {
                    ViewGroup.LayoutParams vlp =
                            video.getLayoutParams();
                    int wantVh = skinLandscape ? -1
                            : Math.max(sdp(120),
                                    skinHolder.getHeight()
                                            - drawerOverlap());
                    boolean vMargin = vlp instanceof ViewGroup
                            .MarginLayoutParams
                            && (((ViewGroup.MarginLayoutParams)
                                    vlp).leftMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    vlp).topMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    vlp).rightMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    vlp).bottomMargin != 0);
                    if (vlp == null || vlp.width != -1
                            || vlp.height != wantVh || vMargin)
                        video.setLayoutParams(
                                new RelativeLayout
                                        .LayoutParams(-1, wantVh));
                    // v2.66 no base padding can inset picture
                    if (video.getPaddingLeft() != 0
                            || video.getPaddingTop() != 0
                            || video.getPaddingRight() != 0
                            || video.getPaddingBottom() != 0)
                        video.setPadding(0, 0, 0, 0);
                }
                if (video instanceof ViewGroup) {
                    // v2.87 boss: 横屏弹幕只在一半显示 --
                    // landscape danmaku draws in display
                    // coordinates (holder may be inset);
                    // clipping to the holder box cut it
                    // to part of the screen. Portrait
                    // keeps clipping to the frame.
                    ((ViewGroup) video)
                            .setClipChildren(!skinLandscape);
                    ((ViewGroup) video)
                            .setClipToPadding(!skinLandscape);
                }
            }
            View exo = byName("exo");
            if (exo != null
                    && exo.getParent() instanceof ViewGroup) {
                ViewGroup.LayoutParams elp =
                        exo.getLayoutParams();
                if (elp == null || elp.width != -1
                        || elp.height != -1)
                    exo.setLayoutParams(convertLp(
                            (ViewGroup) exo.getParent(),
                            new ViewGroup.LayoutParams(
                                    -1, -1)));
            }
            if (phonePlayer != null) {
                phonePlayer.setClipChildren(!skinLandscape);
                phonePlayer.setClipToPadding(!skinLandscape);
                ViewGroup.LayoutParams plp =
                        phonePlayer.getLayoutParams();
                if ((plp == null || plp.width != -1
                        || plp.height != -1)
                        && phonePlayer.getParent()
                                instanceof ViewGroup)
                    phonePlayer.setLayoutParams(convertLp(
                            (ViewGroup) phonePlayer
                                    .getParent(),
                            new ViewGroup.LayoutParams(
                                    -1, -1)));
            }
            skinHolder.requestLayout();
        } catch (Throwable ignored) {}
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip,
            android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        try {
            if (skinHolder != null) {
                android.view.ViewGroup.LayoutParams lp =
                        skinHolder.getLayoutParams();
                if (inPip) {
                    lp.width = -1; lp.height = -1;
                    // v2.77 no col extension in PiP
                    try {
                        if (skinCol != null && skinCol
                                .getLayoutParams() instanceof
                                FrameLayout.LayoutParams) {
                            FrameLayout.LayoutParams flp =
                                    (FrameLayout.LayoutParams)
                                            skinCol.getLayoutParams();
                            flp.bottomMargin = 0;
                            skinCol.setLayoutParams(flp);
                        }
                    } catch (Throwable ignored) {}
                    if (skinScroll != null)
                        skinScroll.setVisibility(View.GONE);
                    // v2.71: detailWrap (pure black) kept
                    // weight space in the small window =
                    // black edge. Gone in PiP, filler too.
                    if (skinDetailWrap != null)
                        skinDetailWrap
                                .setVisibility(View.GONE);
                    if (skinBottomFiller != null)
                        skinBottomFiller
                                .setVisibility(View.GONE);
                    selfTxSig = "";
                    if (phonePlayer != null) {
                        phonePlayer.closeSourceSheet();
                        phonePlayer.setVisibility(View.GONE);
                    }
                    skinHolder.setLayoutParams(lp);
                } else {
                    // restore full-width frame (portrait
                    // 16:9 / landscape fullscreen), now
                    // and again after the window settles
                    selfTxSig = "";
                    restoreSkinFrame();
                    if (phonePlayer != null)
                        phonePlayer.setActive(true);
                    for (String n : new String[]{"control",
                            "widget", "top"}) {
                        View v = byName(n);
                        if (v != null) v.setVisibility(View.GONE);
                    }
                    main.postDelayed(
                            this::restoreSkinFrame, 350);
                    main.postDelayed(
                            this::restoreSkinFrame, 900);
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onBackPressed() {
        if (skinExtras != null && skinExtras.handleBack())
            return;
        // v2.38 换源底部抽屉: back closes sheet first
        if (phonePlayer != null
                && phonePlayer.isSourceSheetOpen()) {
            phonePlayer.closeSourceSheet();
            return;
        }
        if (skinLandscape) { toggleSkinLandscape(); return; }
        super.onBackPressed();
    }

    @Override
    protected boolean customWall() {
        return false; // no green base wallpaper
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
        for (String n : new String[]{"change1", "change2"}) {
            View v = byName(n);
            if (v != null) {
                v.setFocusable(true);
                v.setClickable(true);
                v.setOnTouchListener((view, ev) -> {
                    if (ev.getAction()
                            == android.view.MotionEvent.ACTION_UP)
                        onChangePressed();
                    return false; // base OnClickListener still fires
                });
            }
        }
    }

    @Override
    protected void initView() {
        super.initView();
        HgStyle.apply(this);
        polish();
        // v2.23 boss: 点立即观看先跳TV界面. Root: skin was
        // delayed 350ms. Apply synchronously before first frame.
        applyPhoneSkin();
        if (!skinOn) main.post(this::applyPhoneSkin);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // v2.72: immersive hide-both is what reserved
            // the bottom black strip; skin portrait uses
            // home window setup instead.
            if (skinOn) applySkinBars();
            else HgStyle.immersive(this);
        }
    }

    private View byName(String name) {
        int id = getResources().getIdentifier(name, "id", "com.hg.tvmovie");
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
                    page.setBackgroundColor(0xFF0B1626);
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
                                bgArt.setBitmap(bmp);
                        });
                    }
                    if (true) {
                        View dim = new View(this);
                        dim.setBackground(new android.graphics.drawable
                                .GradientDrawable(
                                android.graphics.drawable.GradientDrawable
                                        .Orientation.LEFT_RIGHT,
                                new int[]{0xE60B1626, 0x990B1626, 0x590B1626}));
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
            t.setTypeface(artFont()); // v8.6 art-font title fallback
            t.setTextColor(0xFFFFE9C4);
            t.setShadowLayer(6f, 0, 2f, 0xCC000000);
        }
        for (String n : new String[]{"remark", "site", "year", "area",
                "type", "director", "actor", "content"}) {
            View v = byName(n);
            if (v instanceof TextView) {
                TextView t = (TextView) v;
                t.setTextColor(0xFFDCE9FA);
                t.setShadowLayer(4f, 0, 1f, 0xCC000000);
            }
        }
        View contentTv = byName("content");
        if (contentTv instanceof TextView)
            ((TextView) contentTv).setMaxLines(2);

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
            video.setBackgroundColor(0xFF000000);
            video.setClipToOutline(true);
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
                        c.setBackgroundColor(0xFF000000);
                }
            }
        }
        View exo = byName("exo");
        if (exo != null) exo.setBackgroundColor(0xFF000000);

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
    private boolean moveDetailFocus(boolean down) {
        try {
            View video = byName("video");
            if (video != null && video.getWidth() > Glass.dp(this, 700))
                return false; // fullscreen: base handles
            View control = byName("control");
            if (control != null
                    && control.getVisibility() == View.VISIBLE)
                return false;
            View focused = getCurrentFocus();
            if (focused == null) return false;
            // v8.10: part (keyword split chips) is hidden; it
            // read as a 更多源 text list and stole focus steps
            String[] rows = {"buttons", "flag", "quality", "array",
                    "episode", "quick"};
            int cur = -1;
            View v = focused;
            while (v != null && cur < 0) {
                int id = v.getId();
                if (id == idOf("desc") || id == idOf("keep")
                        || id == idOf("change1")) cur = 0;
                else for (int i = 1; i < rows.length; i++)
                    if (id == idOf(rows[i])) { cur = i; break; }
                v = v.getParent() instanceof View
                        ? (View) v.getParent() : null;
            }
            if (cur < 0) return false;
            int[] loc = new int[2];
            focused.getLocationOnScreen(loc);
            int centerX = loc[0] + focused.getWidth() / 2;
            for (int i = cur + (down ? 1 : -1);
                    i >= 0 && i < rows.length; i += down ? 1 : -1) {
                View target = rowFocusTarget(rows[i], centerX);
                if (target != null) {
                    focusRowChild(rows[i], target);
                    return true;
                }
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
            if (p instanceof android.widget.ScrollView) {
                android.widget.ScrollView sv = (android.widget.ScrollView) p;
                int before = sv.getScrollY();
                sv.smoothScrollBy(0, (down ? 1 : -1) * Glass.dp(this, 320));
                return true;
            } else if (p != null) {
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
                "com.hg.tvmovie");
    }

    /** First usable focus target in a row: visible, focusable,
     *  closest to the current focus x. Null when row hidden/empty. */
    private View rowFocusTarget(String row, int centerX) {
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
    private void focusRowChild(String row, View target) {
        try {
            View rv = byName(row);
            if (rv instanceof androidx.leanback.widget
                    .HorizontalGridView) {
                int pos = ((androidx.recyclerview.widget
                        .RecyclerView) rv)
                        .getChildAdapterPosition(target);
                if (pos >= 0) {
                    ((androidx.leanback.widget.HorizontalGridView) rv)
                            .setSelectedPositionSmooth(pos);
                    return;
                }
            }
        } catch (Throwable ignored) {}
        target.requestFocus();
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
            View ep = byName("episode");
            if (!(ep instanceof ViewGroup)) return;
            ViewGroup g = (ViewGroup) ep;
            int first = -1, second = -1;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (!(c instanceof TextView)) continue;
                Object tag = c.getTag();
                String t = tag instanceof String ? (String) tag
                        : String.valueOf(((TextView) c).getText());
                int n = lastInt(t);
                if (n < 0) continue;
                if (first < 0) first = n;
                else { second = n; break; }
            }
            if (first >= 0 && second >= 0 && first != second) {
                revSort = first > second;
                revSortKnown = true;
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

    /** v8.7 boss: 倒序 row (array only; part/quick stay below as
     *  更多源) directly ABOVE episode covers, every tick. Generic
     *  ViewGroup parent (LinearLayoutCompat check was fine but
     *  keep no assumptions), order verified by index each call. */
    private void moveArrayPartAboveEpisode() {
        try {
            View episode = byName("episode");
            View array = byName("array");
            if (episode == null || array == null) return;
            if (!(episode.getParent() instanceof ViewGroup)) return;
            ViewGroup box = (ViewGroup) episode.getParent();
            if (array.getParent() != box) return;
            int epIdx = box.indexOfChild(episode);
            if (box.indexOfChild(array) != epIdx - 1) {
                box.removeView(array);
                box.addView(array, box.indexOfChild(episode),
                        convertLp(box, array.getLayoutParams()));
            }
            // row always available when episodes are (原始 toggle)
            if (episode.getVisibility() == View.VISIBLE
                    && array instanceof androidx.recyclerview.widget
                            .RecyclerView
                    && ((androidx.recyclerview.widget.RecyclerView)
                            array).getAdapter() != null
                    && ((androidx.recyclerview.widget.RecyclerView)
                            array).getAdapter().getItemCount() > 0)
                array.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {}
    }

    /** Clicking 当前源 scrolls to the 更多源 cover row (and focuses
     *  it) once the base cross-site search has populated it. */
    private void scrollToQuickSoon() {
        for (long delay : new long[]{600, 2000, 5000, 10000, 18000}) {
            main.postDelayed(() -> {
                try {
                    if (isFinishing()) return;
                    View quick = byName("quick");
                    if (quick == null
                            || quick.getVisibility() != View.VISIBLE)
                        return;
                    int count = 0;
                    if (quick instanceof
                            androidx.recyclerview.widget.RecyclerView
                            && ((androidx.recyclerview.widget.RecyclerView)
                                    quick).getAdapter() != null)
                        count = ((androidx.recyclerview.widget
                                .RecyclerView) quick).getAdapter()
                                .getItemCount();
                    if (count <= 0 || quickFocusDone) return;
                    // v8.10: focus the cover row ONCE. The old
                    // code re-stole focus at 0.6/2/5/10/18s,
                    // yanking it away while boss navigated.
                    quickFocusDone = true;
                    View p = quick;
                    while (p != null && !(p instanceof
                            android.widget.ScrollView)
                            && !p.getClass().getName()
                                    .contains("NestedScrollView"))
                        p = p.getParent() instanceof View
                                ? (View) p.getParent() : null;
                    if (p instanceof android.widget.ScrollView) {
                        int y = Math.max(0, quick.getTop()
                                - Glass.dp(this, 72));
                        ((android.widget.ScrollView) p)
                                .smoothScrollTo(0, y);
                    } else if (p != null) {
                        try {
                            p.getClass().getMethod("smoothScrollTo",
                                    int.class, int.class).invoke(p, 0,
                                    Math.max(0, quick.getTop()
                                            - Glass.dp(this, 72)));
                        } catch (Throwable ignored) {}
                    }
                    if (quick instanceof ViewGroup
                            && ((ViewGroup) quick).getChildCount() > 0)
                        ((ViewGroup) quick).getChildAt(0).requestFocus();
                    else quick.requestFocus();
                } catch (Throwable ignored) {}
            }, delay);
        }
    }

    /** v8.6 change button shows current source, click switches
     *  (base onChange searches other sources -> cover cards). */
    private void updateChangeLabel() {
        View change1 = byName("change1");
        if (!(change1 instanceof TextView)) return;
        String site = "";
        View siteV = byName("site");
        if (siteV instanceof TextView)
            site = String.valueOf(((TextView) siteV).getText()).trim();
        site = site.replaceFirst("^(站源|站点|来源|当前源)[:：]\\s*", "");
        String label = "当前源 ⇄"; // v8.7 short: source name is in meta line, long label overlapped 收藏
        TextView t = (TextView) change1;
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
                    t.setTextSize(15);
                    t.setEllipsize(android.text.TextUtils
                            .TruncateAt.END);
                    if (!"content".equals(n)) t.setSingleLine(true);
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
                        t.setTextSize(15);
                        t.setSingleLine(true);
                        t.setEllipsize(android.text.TextUtils
                                .TruncateAt.END);
                        t.setMaxWidth(Glass.dp(this,
                                Math.max(90, colDp / 4 - 12)));
                    }
                }
            }
            // buttons: bounded, never overlap each other
            for (String n : new String[]{"desc", "keep", "change1"}) {
                View v = byName(n);
                if (v instanceof TextView) {
                    TextView t = (TextView) v;
                    t.setSingleLine(true);
                    t.setEllipsize(android.text.TextUtils
                            .TruncateAt.END);
                    t.setMaxWidth(Glass.dp(this, 150));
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

    private void styleAction(String idName, String label) {
        View v = byName(idName);
        if (!(v instanceof TextView)) return;
        TextView t = (TextView) v;
        t.setText(label);
        t.setTextSize(16);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Glass.dp(this, 22), Glass.dp(this, 10),
                Glass.dp(this, 22), Glass.dp(this, 10));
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
                if (el != null && ev != null)
                    el.setVisibility(ev.getVisibility());
                if (ql != null && qv != null)
                    ql.setVisibility(qv.getVisibility());
            });
            fl.setVisibility(fv.getVisibility());
            if (el != null && ev != null) el.setVisibility(ev.getVisibility());
            if (ql != null && qv != null) ql.setVisibility(qv.getVisibility());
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
                    View ep = byName("episode");
                    if (ep != null) c.setVisibility(ep.getVisibility());
                } else if ("hg_label_quick".equals(tag)) {
                    View q = byName("quick");
                    if (q != null) c.setVisibility(q.getVisibility());
                }
            }
        } catch (Throwable ignored) {}
    }

    private TextView sectionLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14); // v8.4 small subtitle
        t.setTextColor(0xFFB9CBE4);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setShadowLayer(4f, 0, 1f, 0xCC000000);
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

    private void styleAllRows() {
        hidePartRow();
        syncSectionLabels();
        moveArrayPartAboveEpisode();
        styleArrayRow();
        for (String n : new String[]{"flag", "quality"}) {
            View v = byName(n);
            if (v instanceof ViewGroup) styleChips((ViewGroup) v);
        }
        if (skinEpCount != null && skinEpRv != null
                && skinEpRv.getAdapter() != null)
            skinEpCount.setText("共 "
                    + skinEpRv.getAdapter().getItemCount() + " 集");
        View ep = skinEpRv != null ? skinEpRv
                : byName("episode");
        if (ep instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) ep;
            for (int i = 0; i < g.getChildCount(); i++)
                styleEpisodeItem(g.getChildAt(i));
        }
        View q = byName("quick");
        if (q instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) q;
            for (int i = 0; i < g.getChildCount(); i++)
                styleQuickItem(g.getChildAt(i));
        }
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
        hookArrayRangeListener();
        for (String n : new String[]{"array", "part"}) {
            View v = byName(n);
            if (!(v instanceof ViewGroup)) continue;
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (!(c instanceof TextView)) continue;
                TextView tv = (TextView) c;
                String t = String.valueOf(tv.getText()).trim();
                c.setVisibility(View.VISIBLE);
                c.setFocusable(true);
                tv.setBackground(HgStyle.focusBg(this));
                c.setPadding(Glass.dp(this, 18), Glass.dp(this, 9),
                        Glass.dp(this, 18), Glass.dp(this, 9));
                if (!"array".equals(n)) continue;
                boolean toggleMode = "→".equals(t) || "←".equals(t)
                        || "➔".equals(t) || "➜".equals(t)
                        || "原始".equals(t) || "封面".equals(t);
                if (toggleMode) {
                    tv.setText(originalMode ? "封面" : "原始");
                    tv.setActivated(originalMode);
                    c.setOnClickListener(vv -> toggleOriginalMode());
                } else if ("倒序".equals(t) || "正序".equals(t)) {
                    tv.setText(revSort ? "正序" : "倒序");
                    tv.setActivated(revSort);
                    c.setOnClickListener(vv -> {
                        revSort = !revSort;
                        revSortKnown = true;
                        onRevSort(); // base reverses + rebuilds row
                        main.postDelayed(this::styleAllRows, 300);
                    });
                } else if (t.matches("\\d+-\\d+")) {
                    int total = episodeTotal();
                    int pos = -1;
                    if (v instanceof androidx.recyclerview.widget
                            .RecyclerView)
                        pos = ((androidx.recyclerview.widget
                                .RecyclerView) v)
                                .getChildAdapterPosition(c);
                    if (total > 0 && pos > 1)
                        tv.setText(rangeLabel(pos - 2, total));
                }
            }
        }
    }

    /** v8.7 原始: episode list without covers, name+episode text. */
    private void toggleOriginalMode() {
        originalMode = !originalMode;
com.fongmi.android.tv.utils.Notify.show(originalMode ? "原始列表：剧名+集数" : "封面列表");
        View ep = byName("episode");
        if (ep instanceof androidx.recyclerview.widget.RecyclerView) {
            androidx.recyclerview.widget.RecyclerView rv =
                    (androidx.recyclerview.widget.RecyclerView) ep;
            if (rv.getAdapter() != null)
                rv.getAdapter().notifyDataSetChanged();
        }
        styleAllRows();
    }

    private void styleChips(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView) {
                TextView t = (TextView) c;
                if (skinOn) continue; // styleSkinRows owns skin chips
                t.setBackground(HgStyle.focusBg(this));
                t.setPadding(Glass.dp(this, 18), Glass.dp(this, 9),
                        Glass.dp(this, 18), Glass.dp(this, 9));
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

    /** Restyle episode/quick items as they attach (recycling). */
    private void attachRowStylers() {
        for (String n : new String[]{"episode", "quick"}) {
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
                            new int[]{0xCC2A4A73, 0xCC12263F});
            g.setCornerRadius(skinOn ? sdp(16) : Glass.dp(this, 14));
            layers.add(g);
        }
        android.graphics.drawable.GradientDrawable shade =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                        new int[]{0x00000000, 0x00000000, 0xD9000000});
        shade.setCornerRadius(skinOn ? sdp(16) : Glass.dp(this, 14));
        layers.add(shade);
        android.graphics.drawable.GradientDrawable border =
                new android.graphics.drawable.GradientDrawable();
        border.setColor(0x00000000);
        border.setCornerRadius(skinOn ? sdp(16) : Glass.dp(this, 14));
        border.setStroke(Glass.dp(this, strokeDp), strokeColor);
        layers.add(border);
        return new android.graphics.drawable.LayerDrawable(
                layers.toArray(
                        new android.graphics.drawable.Drawable[0]));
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

    /** v2.30 boss: 文字集数 = 集数数字 + 大小. */
    private String episodeTextLabel(String raw, View item) {
        String num = episodeDisplayNumber(raw, item);
        StringBuilder sb = new StringBuilder();
        sb.append(num == null || num.isEmpty()
                ? "选集" : "第" + num + "集");
        if (raw != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(GB|MB|TB|G|M)\\b")
                    .matcher(raw);
            if (m.find()) {
                String unit = m.group(2).toUpperCase(
                        java.util.Locale.ROOT);
                if (unit.length() == 1) unit += "B";
                sb.append(" · ").append(m.group(1)).append(unit);
            }
        }
        return sb.toString();
    }

    /** Attach/remove playing fx (equalizer + progress). */
    private void syncEpFx(TextView t, boolean playing) {
        if (playing && skinOn) {
            EpFxDrawable d = epFx.get(t);
            if (d == null) {
                d = new EpFxDrawable();
                epFx.put(t, d);
            }
            d.progress = playbackFraction();
            t.setForeground(d);
            if (!epFxLoopOn) {
                epFxLoopOn = true;
                main.postDelayed(this::epFxTick, 160);
            }
        } else {
            epFx.remove(t);
            t.setForeground(null);
        }
    }

    private void styleEpisodeItem(View c) {
        try {
            if (!(c instanceof TextView)) return;
            TextView t = (TextView) c;
            // v2.75: adapter_episode.xml has the same
            // focusableInTouchMode=true two-tap trap
            // as the line chips; touch UI one tap.
            if (skinOn) {
                t.setFocusable(false);
                t.setFocusableInTouchMode(false);
            }
            // v2.28 boss: 长按封面/文字集数看全名
            if (skinOn) t.setOnLongClickListener(v -> {
                String full = episodeRaw((TextView) v);
                if (full != null && !full.trim().isEmpty())
com.fongmi.android.tv.utils.Notify.show(full.trim());
                return true;
            });
            ViewGroup.LayoutParams lp = t.getLayoutParams();
            String raw = episodeRaw(t);
            if (originalMode) {
                boolean selT = t.isActivated() || t.isSelected();
                String label = skinOn
                        ? episodeTextLabel(raw, c)
                        : originalLabel(raw, "");
                String sigT = "text|" + selT + "|" + raw;
                if (skinOn && sigT.equals(epSig.get(t))
                        && label.equals(String.valueOf(t.getText()))) {
                    syncEpFx(t, selT);
                    return;
                }
                epSig.put(t, sigT);
                if (lp != null) {
                    // v2.28 boss: 文字集数一排三集竖列, 缩小
                    lp.width = skinOn ? -1 : Glass.dp(this, 400);
                    lp.height = skinOn ? sdp(46) : Glass.dp(this, 64);
                    if (lp instanceof ViewGroup.MarginLayoutParams)
                        ((ViewGroup.MarginLayoutParams) lp)
                                .setMargins(sdp(4), sdp(4),
                                        sdp(4), sdp(4));
                    t.setLayoutParams(lp);
                }
                if (skinOn) {
                    t.setGravity(Gravity.CENTER);
                    t.setMaxLines(2);
                }
                t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                t.setMaxLines(2);
                t.setSingleLine(false);
                t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if (skinOn) t.setTextSize(android.util.TypedValue
                        .COMPLEX_UNIT_PX, 12.5f * skinU());
                else t.setTextSize(16);
                t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                t.setTextColor(0xFFFFFFFF);
                if (skinOn) t.setPadding(sdp(18), sdp(9),
                        sdp(18), sdp(9));
                else t.setPadding(Glass.dp(this, 18), Glass.dp(this, 9),
                        Glass.dp(this, 18), Glass.dp(this, 9));
                if (skinOn) {
                    // v2.31 drawer text style: sel accent grad
                    android.graphics.drawable.GradientDrawable bg =
                            selT ? new android.graphics.drawable
                                    .GradientDrawable(
                                    android.graphics.drawable
                                            .GradientDrawable
                                            .Orientation.TL_BR,
                                    new int[]{skinAccent(),
                                            skinAccent2()})
                            : skinRound(0x14FFFFFF, 14);
                    if (selT) bg.setCornerRadius(sdp(14));
                    bg.setStroke(sdp(selT ? 2 : 1),
                            selT ? skinAccent() : 0x33FFFFFF);
                    t.setBackground(bg);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(sdp(8), sdp(6), sdp(8), sdp(14));
                } else t.setBackground(HgStyle.focusBg(this));
                if (!label.equals(String.valueOf(t.getText())))
                    t.setText(label);
                episodeStyled(t, raw, label);
                syncEpFx(t, selT);
                return;
            }
            if (lp != null) {
                // v2.28 boss: 选集封面缩小, 一排三集
                lp.width = skinOn ? -1 : Glass.dp(this, 96);
                lp.height = skinOn ? sdp(138) : Glass.dp(this, 132);
                if (skinOn && lp instanceof
                        ViewGroup.MarginLayoutParams)
                    ((ViewGroup.MarginLayoutParams) lp)
                            .setMargins(sdp(4), sdp(4),
                                    sdp(4), sdp(4));
                t.setLayoutParams(lp);
            }
            // v8.6 boss: cover bottom only episode number
            // v8.11 boss: every cover showed 10 -- source names
            // all carry the same 第10期/敬请期待 text, so parsed
            // number duplicates across items. Duplicate (or
            // out-of-range) parsed numbers fall back to the
            // item's own position in the list.
            String num = episodeDisplayNumber(raw, c);
            if (t.isActivated() && !raw.trim().isEmpty())
                currentEpisode = num.isEmpty() ? "" : "第" + num + "集";
            boolean sel = t.isActivated() || t.isSelected();
            String cur = String.valueOf(t.getText());
            // v2.31 boss: 两选集统一抽屉款 -- cover label
            // 第N集·大小 centered on bottom gradient
            String label = skinOn ? episodeTextLabel(raw, c) : num;
            String sig = "cover|" + sel + "|"
                    + (episodePoster != null
                            && !episodePoster.isRecycled())
                    + "|" + raw;
            if (cur.equals(label) && t.getBackground() != null
                    && sig.equals(epSig.get(t))) {
                syncEpFx(t, sel);
                return;
            }
            epSig.put(t, sig);
            t.setText(label);
            episodeStyled(t, raw, label);
            t.setGravity(skinOn ? Gravity.CENTER | Gravity.BOTTOM
                    : Gravity.END | Gravity.BOTTOM);
            t.setMaxLines(1);
            t.setSingleLine(true);
            t.setEllipsize(null);
            if (skinOn) t.setTextSize(android.util.TypedValue
                    .COMPLEX_UNIT_PX, 12.5f * skinU());
            else t.setTextSize(16);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setTextColor(0xFFFFFFFF);
            t.setShadowLayer(4f, 0, 1f, 0xCC000000);
            if (skinOn) t.setPadding(sdp(6), sdp(8),
                    sdp(6), sdp(12));
            else t.setPadding(Glass.dp(this, 8), Glass.dp(this, 8),
                    Glass.dp(this, 10), Glass.dp(this, 8));
            // v2.30: playing episode keeps poster cover with
            // accent ring (never solid fill), plus fx overlay
            // equalizer + progress via foreground.
            t.setBackground(episodeBg(
                    sel ? skinAccent() : 0x33FFFFFF, sel ? 3 : 1));
            // v2.30 boss: 选集封面四角全圆裁切 (bitmap layer
            // itself is square; clip whole cell to round rect)
            final float cornerR = skinOn ? sdp(16)
                    : Glass.dp(this, 14);
            t.setOutlineProvider(
                    new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(),
                            v.getHeight(), cornerR);
                }
            });
            t.setClipToOutline(true);
            syncEpFx(t, sel);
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
                        .setRowHeight(Glass.dp(this, 232));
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
                    && box.getLayoutParams().width == Glass.dp(this, 132);
            if (already && cover.getDrawable() != null) return;
            box.setTag(stateKey);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(Glass.dp(this, 8), Glass.dp(this, 8),
                    Glass.dp(this, 8), Glass.dp(this, 10));
            box.setBackground(HgStyle.focusBg(this));
            ViewGroup.LayoutParams lp = box.getLayoutParams();
            if (lp != null) {
                lp.width = Glass.dp(this, 132);
                box.setLayoutParams(lp);
            }
            if (cover == null) {
                cover = new ImageView(this);
                cover.setTag("hg_cover");
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cover.setBackgroundColor(0xFF1B2A44);
                cover.setClipToOutline(true);
                box.addView(cover, 0, new LinearLayout.LayoutParams(
                        Glass.dp(this, 116), Glass.dp(this, 154)));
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
                    t.setSingleLine(true);
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    t.setTextSize(textIdx == 0 ? 14 : textIdx == 1 ? 12 : 11);
                    t.setTypeface(textIdx == 0
                            ? android.graphics.Typeface.DEFAULT_BOLD
                            : android.graphics.Typeface.DEFAULT);
                    t.setTextColor(textIdx == 0 ? 0xFFFFFFFF : 0xFFB9CBE4);
                    LinearLayout.LayoutParams tlp =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    tlp.topMargin = Glass.dp(this, 4);
                    t.setLayoutParams(tlp);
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
            t.setPadding(Glass.dp(this, 26), Glass.dp(this, 12),
                    Glass.dp(this, 26), Glass.dp(this, 12));
            t.setMinWidth(Glass.dp(this, 104));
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
            overlayLeft = left;
            left.setOrientation(LinearLayout.VERTICAL);
            overlayTitle = new TextView(this);
            overlayTitle.setTypeface(artFont());
            overlayTitle.setTextSize(42); // v3.06 boss: 全屏艺术字放大
            overlayTitle.setTextColor(0xFFFFE9C4);
            overlayTitle.setSingleLine(true);
            overlayTitle.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            overlayTitle.setShadowLayer(8f, 0, 2f, 0xE6000000);
            // v8.5: no original drama name top-left; art title
            // + episode sit right above the progress bar.
            overlayRes = new TextView(this);
            overlayRes.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
            overlayRes.setTextColor(0xFFDCE9FA);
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
            overlayTitleBox = titleBox;
            titleBox.setOrientation(LinearLayout.HORIZONTAL);
            titleBox.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            overlayLogo = new ImageView(this);
            overlayLogo.setScaleType(ImageView.ScaleType.FIT_START);
            overlayLogo.setVisibility(View.GONE);
            titleBox.addView(overlayLogo, new LinearLayout.LayoutParams(
                    Glass.dp(this, 300), Glass.dp(this, 60)));
            titleBox.addView(overlayTitle);
            overlayEpisode = new TextView(this);
            overlayEpisode.setTextSize(16); // v8.7 episode smaller
            overlayEpisode.setTextColor(0xFFDCE9FA);
            overlayEpisode.setSingleLine(true);
            overlayEpisode.setShadowLayer(8f, 0, 2f, 0xE6000000);
            LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            epLp.leftMargin = Glass.dp(this, 14);
            titleBox.addView(overlayEpisode, epLp);
            FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.gravity = Gravity.BOTTOM | Gravity.START;
            // v3.11 boss: 全屏艺术字向右移一点 --
            // left margin 20 -> 36dp, everything else
            // (bottom 152 above control bar) unchanged.
            titleLp.setMargins(Glass.dp(this, 36), 0,
                    Glass.dp(this, 48), Glass.dp(this, 152));
            playerOverlay.addView(titleBox, titleLp);

            overlayClock = new TextView(this);
            overlayClock.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
            overlayClock.setSingleLine(true);
            overlayClock.setGravity(Gravity.CENTER);
            overlayClock.setMinWidth(0); // fit text
            overlayClock.setEllipsize(null);
            overlayClock.setTextColor(0xFFDCE9FA);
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
            if (phonePlayer == null) {
                phonePlayer = new PhonePlayer(this,
                        () -> {
                            try {
                                View exo = byName("exo");
                                return exo == null ? null : exo.getClass()
                                        .getMethod("getPlayer").invoke(exo);
                            } catch (Throwable t) { return null; }
                        },
                        this::episodeNames,
                        this::clickEpisode,
                        this::currentEpisodePos,
                        () -> {
                            // v3.15 boss: 剧名集数返回旁边.
                            // Title fallback to the intent
                            // name; episode fallback to the
                            // selected list item (same number
                            // rule as the episode grid) when
                            // currentEpisode has not been
                            // stamped yet, so fullscreen
                            // never shows a bare title for a
                            // multi-episode drama. Single
                            // item (movie) shows title only.
                            View n = byName("name");
                            String t = n instanceof TextView
                                    ? String.valueOf(((TextView) n).getText())
                                    : "";
                            if ((t == null || t.trim().isEmpty())
                                    && getIntent() != null) {
                                String in = getIntent()
                                        .getStringExtra("name");
                                if (in != null) t = in;
                            }
                            String ep = refreshCurrentEpisodeFromBase();
                            if (ep.isEmpty()) {
                                try {
                                    java.util.List<String> names =
                                            episodeNames();
                                    int pos = currentEpisodePos();
                                    if (names.size() > 1
                                            && pos >= 0
                                            && pos < names.size()) {
                                        String num = drawerEpNumber(
                                                names.get(pos), pos);
                                        if (!num.isEmpty())
                                            ep = "第" + num + "集";
                                    }
                                } catch (Throwable ignored) {}
                            }
                            if (t == null) t = "";
                            if (!ep.isEmpty()
                                    && !t.contains(ep))
                                t = t.trim().isEmpty() ? ep
                                        : t.trim() + "  " + ep;
                            return t;
                        });
                ((ViewGroup) video).addView(phonePlayer,
                        new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                // v3.03 boss: 全屏控制条左上方艺术字剧名
                // 随显隐 -- art title follows the controls
                // the moment they toggle, no patrol lag.
                phonePlayer.setControlsListener(
                        this::syncPlayerOverlay);
            }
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
            previewPoster.setBackgroundColor(0xFF0B1626);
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
        // v2.49 boss: 正在加载总出现全屏预览图, 加载只
        // 小胶囊不全屏海报. Fullscreen preview poster is
        // retired; loading = small glass capsule only.
        ensurePreviewPoster();
        if (previewPoster != null)
            previewPoster.setVisibility(View.GONE);
        if (skinPreview != null)
            skinPreview.setVisibility(View.GONE);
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
            // v2.49 boss: 快退一按就正在加载. While long-
            // press hold / swipe scrubbing, stepped seeks
            // report buffering; the preview poster + loading
            // cover must not hide the real-time frame.
            boolean scrubHold = phonePlayer != null
                    && (phonePlayer.speedHold
                        || phonePlayer.scrubbing);
            if (state == 3 || state == 4 || scrubHold) {
                previewPoster.setVisibility(View.GONE);
                if (skinPreview != null)
                    skinPreview.setVisibility(View.GONE);
                if (skinLoading != null)
                    skinLoading.setVisibility(View.GONE);
            } else {
                // v2.49 boss: loading = small capsule only,
                // never a fullscreen poster over the frame.
                previewPoster.setVisibility(View.GONE);
                if (skinPreview != null)
                    skinPreview.setVisibility(View.GONE);
                // v2.58 boss: 正在加载有两个. Holder pill +
                // PhonePlayer pill both showed. PhonePlayer
                // pill is the single one once it exists.
                if (skinLoading != null)
                    skinLoading.setVisibility(phonePlayer == null
                            && skinOn ? View.VISIBLE : View.GONE);
            }
        } catch (Throwable ignored) {}
    }

    /** Hide base TV player chrome: widget (left/right
     *  volume/brightness/speed hints), control, top, and
     *  buffering ProgressBars. Our PhonePlayer glass UI
     *  (hint pill, loading pill, control bar) replaces
     *  them at phone proportion. */
    private void hideBasePlayerChrome(View v) {
        if (v == null) return;
        try {
            if (v instanceof android.widget.ProgressBar)
                v.setVisibility(View.GONE);
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++)
                    hideBasePlayerChrome(g.getChildAt(i));
            }
        } catch (Throwable ignored) {}
    }

    private void overlayTick() {
        // v3.03 播放卡优化/发挥手机最大性能: this patrol
        // runs every 400ms and used to restyle the whole
        // (invisible in fullscreen) detail page -- episode
        // rows, quick rows, labels -- on the main thread
        // while 4K/HFR frames were decoding. Portrait
        // keeps the full patrol every tick; fullscreen
        // does heavy detail styling every 3rd tick
        // (1.2s, still heals), player-surface healing
        // (restoreSkinFrame/smartFit/ensureSelfPlayer)
        // stays every tick.
        overlayTickCount++;
        View v0 = byName("video");
        int dw0 = getWindow().getDecorView().getWidth();
        boolean full0 = v0 != null && dw0 > 0
                && v0.getWidth() >= dw0 * 0.92f
                && v0.getHeight() >= getWindow()
                        .getDecorView().getHeight() * 0.8f;
        // v3.04 stutter: fullscreen detail page is
        // invisible; restyling it every 1.2s on main
        // thread competed with 1440p decode. 6s heal.
        boolean heavy = !full0 || overlayTickCount % 15 == 0;
        if (heavy) {
            syncSectionLabels();
            checkDetailReady();
        }
        // v8.6 enforce every tick: base adapters rebind episode/
        // quick items (full text returns), base re-shows array/part
        // rows, and desc listener must stay ours.
        try {
            if (heavy) {
                hookDescDialog();
                hidePartRow();
                moveArrayPartAboveEpisode();
                styleArrayRow();
                updateChangeLabel();
            }
            syncPreviewPoster();
            if (skinOn) {
                restoreSkinFrame(); // v2.36 PiP return heal
                smartFit(); // v2.55 boss: 黑条适配铺满
                countHalfPlay(); // v2.56 看完一半算一遍
                stripVideoFrame(byName("video"));
                if (heavy) {
                    syncSkinEpisodes();
                    styleSkinRows();
                }
                ensureLpType(byName("video"));
                if (heavy) {
                    ensureLpType(byName("flag"));
                    ensureLpType(byName("episode"));
                }
            } else if (heavy) fixDetailLayout();
            if (heavy) syncLogoVisibility();
            syncPipParams();
            if (heavy) {
                View ep = skinEpRv != null ? skinEpRv
                        : byName("episode");
                if (ep instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) ep;
                    for (int i = 0; i < g.getChildCount(); i++)
                        styleEpisodeItem(g.getChildAt(i));
                }
                View q = byName("quick");
                if (q instanceof ViewGroup && q.getVisibility() == View.VISIBLE) {
                    ViewGroup g = (ViewGroup) q;
                    for (int i = 0; i < g.getChildCount(); i++)
                        styleQuickItem(g.getChildAt(i));
                }
            }
        } catch (Throwable ignored) {}
        try {
            if (isFinishing() || isDestroyed()) return;
            View control = byName("control");
            View video = byName("video");
            int decorW = getWindow().getDecorView().getWidth();
            boolean full = video != null && decorW > 0
                    && video.getWidth() >= decorW * 0.92f
                    && video.getHeight() >=
                            getWindow().getDecorView().getHeight() * 0.8f;
            // v2.26 boss: 播放控制条还是电视版小字. Root:
            // phone controls only activated in fullscreen
            // (video >=80% height); portrait merged player
            // never qualifies, base TV control showed. In
            // skin, phone controls always active, base
            // control/widget/top always hidden.
            if (phonePlayer != null)
                phonePlayer.setActive(full || skinOn);
            // v2.32: danmaku self-rendered in PhonePlayer;
            // base DanmakuView hidden there when data loaded.
            // v2.32 boss: 播放界面左右底座提示/动画/加载
            // 全部换咱们UI比例 -- patrol: hide base widget/
            // control/top, base buffering spinner, and any
            // base ProgressBar inside video/exo (our glass
            // loading pill in PhonePlayer replaces it).
            // v3.04: tree walk every 400ms -> 2s in
            // fullscreen (base chrome stays hidden)
            if (!full || overlayTickCount % 5 == 0) {
                hideBasePlayerChrome(byName("video"));
                hideBasePlayerChrome(byName("exo"));
            }
            if (full || skinOn) {
                // phone playback: TV control/widget/top never show
                if (control != null) control.setVisibility(View.GONE);
                View widget = byName("widget");
                if (widget != null) widget.setVisibility(View.GONE);
                View top = byName("top");
                if (top != null) top.setVisibility(View.GONE);
                // v3.03 boss: 全屏控制条左上方艺术字剧名
                // 随显隐. Was forced GONE in phone mode, so
                // the art title never followed the controls
                // in fullscreen. Now: fullscreen + controls
                // on -> art title (only that block) shows;
                // controls off / popup / portrait -> hidden.
                syncPlayerOverlay(full);
            } else if (playerOverlay != null) {
                if (overlayLeft != null)
                    overlayLeft.setVisibility(View.VISIBLE);
                if (overlayClock != null)
                    overlayClock.setVisibility(View.VISIBLE);
                if (overlayTitleBox != null)
                    overlayTitleBox.setVisibility(View.VISIBLE);
                boolean show = control != null
                        && control.getVisibility() == View.VISIBLE;
                playerOverlay.setVisibility(
                        show ? View.VISIBLE : View.GONE);
                if (show) updateOverlay();
            }
        } catch (Throwable ignored) {}
        main.postDelayed(this::overlayTick, 400);
    }

    /** v3.03: fullscreen art title follows controls. */
    private void syncPlayerOverlay() {
        try {
            View video = byName("video");
            int decorW = getWindow().getDecorView().getWidth();
            boolean full = video != null && decorW > 0
                    && video.getWidth() >= decorW * 0.92f
                    && video.getHeight() >=
                            getWindow().getDecorView()
                                    .getHeight() * 0.8f;
            syncPlayerOverlay(full);
        } catch (Throwable ignored) {}
    }

    private void syncPlayerOverlay(boolean full) {
        if (playerOverlay == null) return;
        // v3.15: skinLandscape IS fullscreen on the
        // phone; the video-size guess alone could miss
        // (inset/cutout) and hide the art title even
        // with controls up, as in the boss photo.
        boolean show = (full || skinLandscape)
                && phonePlayer != null
                && phonePlayer.controlsVisible();
        // phone fullscreen: art title block only, the TV
        // resolution pill / clock stay out of the way
        if (overlayLeft != null)
            overlayLeft.setVisibility(View.GONE);
        if (overlayClock != null)
            overlayClock.setVisibility(View.GONE);
        if (overlayTitleBox != null)
            overlayTitleBox.setVisibility(
                    show ? View.VISIBLE : View.GONE);
        if (show) {
            updateOverlay();
            if (playerOverlay.getVisibility()
                    != View.VISIBLE) {
                playerOverlay.setAlpha(0f);
                playerOverlay.setVisibility(View.VISIBLE);
                playerOverlay.animate().alpha(1f)
                        .setDuration(260).start();
            }
            playerOverlay.bringToFront();
            if (phonePlayer != null)
                phonePlayer.bringToFront();
        } else if (playerOverlay.getVisibility()
                == View.VISIBLE) {
            playerOverlay.animate().cancel();
            playerOverlay.setVisibility(View.GONE);
            playerOverlay.setAlpha(1f);
        }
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
            if (overlayEpisode != null) {
                // v3.04 boss: 只艺术字不要集数
                overlayEpisode.setText("");
                overlayEpisode.setVisibility(View.GONE);
            }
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
        // small preview frame (detail) -> smaller title;
        // fullscreen art title enlarged (v3.06 boss),
        // capped to the frame width so it never clips
        // off the right edge.
        View video = byName("video");
        if (video != null && overlayTitle != null) {
            boolean small = video.getWidth()
                    < Glass.dp(this, 700);
            overlayTitle.setTextSize(small ? 18 : 42);
            overlayTitle.setMaxWidth(Math.max(
                    Glass.dp(this, 240),
                    video.getWidth() - Glass.dp(this, 96)));
        }
    }

    // ---------- v8.5 helpers ----------
    /** Pure: choose display number. Parsed wins unless it is
     *  duplicated across items or impossible for the list size,
     *  then position (1-based, reversed-aware) wins. */
    static String pickEpisodeNumber(String parsed, int pos, int total,
            boolean reversed, boolean duplicate) {
        int p = -1;
        try { p = Integer.parseInt(parsed); } catch (Throwable ignored) {}
        boolean bad = p <= 0 || duplicate
                || (total > 0 && p > total && duplicate);
        if (!bad) return String.valueOf(p);
        if (pos < 0) return p > 0 ? String.valueOf(p) : "";
        int n = reversed && total > 0 ? total - pos : pos + 1;
        return String.valueOf(Math.max(1, n));
    }

    /** v2.31 boss: 两处集数识别不一样, 抽屉对/播放详情错,
     *  弹幕识别也错. Root: player grabbed trailing digits
     *  and remapped via duplicate/rev-sort, and position was
     *  read from base episode RV while items live in
     *  skinEpRv (pos=-1). Now identical to drawer epShort:
     *  pure 第N集/N/EpN, else SxxE/EP/第N in filename, else
     *  list position. currentEpisode (danmaku match) uses
     *  this same number. */
    private String episodeDisplayNumber(String raw, View item) {
        int pos = -1;
        try {
            androidx.recyclerview.widget.RecyclerView rv =
                    skinEpRv != null ? skinEpRv
                    : (byName("episode") instanceof
                            androidx.recyclerview.widget.RecyclerView
                            ? (androidx.recyclerview.widget
                                    .RecyclerView) byName("episode")
                            : null);
            if (rv != null && item != null)
                pos = rv.getChildAdapterPosition(item);
        } catch (Throwable ignored) {}
        return drawerEpNumber(raw, pos);
    }

    static String drawerEpNumber(String raw, int index) {
        String name = raw == null ? "" : raw.trim();
        if (!name.isEmpty()) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^(?:第\\s*)?(\\d{1,4})\\s*(?:集|话|期)?$")
                    .matcher(name);
            if (m.matches()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
            m = java.util.regex.Pattern
                    .compile("(?i)^e(?:p)?\\s*(\\d{1,4})$")
                    .matcher(name);
            if (m.matches()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
            m = java.util.regex.Pattern.compile(
                    "(?i)(?:S\\d{1,2}E|EP|第\\s*)(\\d{1,4})(?:集|话|期)?")
                    .matcher(name);
            if (m.find()) return String.valueOf(
                    Integer.parseInt(m.group(1)));
        }
        return index >= 0 ? String.valueOf(index + 1) : "";
    }

    private String episodeLabel(String raw) {
        String n = episodeNumber(raw, null);
        return n.isEmpty() ? "" : "第" + n + "集";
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
            loadingView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 15 * skinU()); // v2.32 咱们比例
            loadingView.setTextColor(0xFFFFFFFF);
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
            if (waited > 25000) {
                // v3.22: stop pretending it is loading --
                // the source did not return episodes.
                loadingView.setText("这部剧加载失败：源站没返回选集，返回换个源试试");
            } else if (waited > 12000 && !detailRetried) {
                detailRetried = true;
                loadingView.setText("源站响应慢，正在重试加载选集…");
                try {
                    com.fongmi.android.tv.event
                            .RefreshEvent.detail();
                } catch (Throwable ignored) {}
            } else if (waited > 9000)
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
                String doubanPoster = "", doubanSummary = "";
                if (out == null || out.overview.isEmpty()
                        || (out.backdrop.isEmpty() && out.logo.isEmpty())) {
                    DoubanArt.Info info = DoubanArt.fetchInfo(
                            name, year == null ? "" : year);
                    doubanPoster = info.poster;
                    doubanSummary = info.summary;
                }
                final String dp = doubanPoster, ds = doubanSummary;
                main.post(() -> applyArt(out, dp, ds));
            } catch (Throwable ignored) {}
        }, "hg-art").start();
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
                if (!meta.backdrop.isEmpty() && bgArtView != null) {
                    final String u = TmdbArt.shrinkBackdrop(meta.backdrop);
                    bgArtView.setAlpha(0.9f);
                    posters.loadHero(u, true, bmp -> {
                        if (bmp != null && !isFinishing())
                            bgArtView.setBitmap(bmp);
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
                        bgArtView.setBitmap(bmp);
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
            if (text.isEmpty()) text = artOverview;
            if ((text == null || text.isEmpty()) && getIntent() != null)
                text = getIntent().getStringExtra("hgContent");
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
                            new int[]{0xF21B2A44, 0xF20B1626});
            panelBg.setCornerRadius(Glass.dp(this, 22));
            panelBg.setStroke(Glass.dp(this, 1), 0x664FC3F7);
            panel.setBackground(panelBg);
            TextView title = new TextView(this);
            String name = getIntent() != null
                    ? getIntent().getStringExtra("name") : "";
            title.setText(name == null ? "简介" : name);
            title.setTypeface(artFont());
            title.setTextSize(28);
            title.setTextColor(0xFFFFE9C4);
            panel.addView(title);
            android.widget.ScrollView scroll =
                    new android.widget.ScrollView(this);
            // v2.57: do not clobber skinScroll (drawer)
            TextView body = new TextView(this);
            body.setText(text.trim());
            body.setTextSize(17);
            body.setTextColor(0xFFDCE9FA);
            body.setLineSpacing(0, 1.35f);
            body.setPadding(0, Glass.dp(this, 16), 0, 0);
            scroll.addView(body);
            panel.addView(scroll, new LinearLayout.LayoutParams(
                    Glass.dp(this, 720), Glass.dp(this, 300)));
            TextView hint = new TextView(this);
            hint.setText("按返回关闭");
            hint.setTextSize(13);
            hint.setTextColor(0xFF8FA8C4);
            hint.setGravity(Gravity.END);
            hint.setPadding(0, Glass.dp(this, 14), 0, 0);
            panel.addView(hint);
            dialog.setContentView(panel);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(
                                0x00000000));
                dialog.getWindow().setDimAmount(0.55f);
            }
            dialog.show();
        } catch (Throwable ignored) {}
    }

    /** Episode names for the phone player drawer. */
    private java.util.List<String> episodeNames() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            View ep = byName("episode");
            if (ep instanceof androidx.recyclerview.widget.RecyclerView) {
                androidx.recyclerview.widget.RecyclerView.Adapter ad =
                        ((androidx.recyclerview.widget.RecyclerView) ep)
                                .getAdapter();
                if (ad != null) {
                    for (int i = 0; i < ad.getItemCount(); i++) {
                        String name = "";
                        try {
                            Object item = ad.getClass()
                                    .getMethod("get", int.class)
                                    .invoke(ad, i);
                            if (item != null) {
                                try {
                                    Object n = item.getClass()
                                            .getMethod("getName")
                                            .invoke(item);
                                    name = n == null ? "" : String.valueOf(n);
                                } catch (Throwable ignored) {
                                    name = String.valueOf(item);
                                }
                            }
                        } catch (Throwable ignored) {}
                        out.add(name.isEmpty()
                                ? String.valueOf(i + 1) : name);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** v3.16: read the REAL playing episode from the base
     *  player (activated item in mEpisodeAdapter via
     *  getEpisode()/getEpisodePosition()) instead of the
     *  visible-grid stamp, so fullscreen auto-next, manual
     *  pick and prev/next all move the label. Guards:
     *  getEpisodePosition() returns 0 when NOTHING is
     *  activated (e.g. browsing another line select-only),
     *  so only trust it when an activated item truly
     *  exists; otherwise keep the last real label. A title
     *  change clears the stale label. Single-episode
     *  (movie) clears it too: title only, no invented
     *  episode. Returns currentEpisode ("" when none). */
    private String refreshCurrentEpisodeFromBase() {
        try {
            String title = baseText("name");
            if ((title == null || title.trim().isEmpty())
                    && getIntent() != null) {
                String in = getIntent().getStringExtra("name");
                if (in != null) title = in;
            }
            title = title == null ? "" : title.trim();
            if (!title.isEmpty()
                    && !lastBaseEpisodeTitle.isEmpty()
                    && !title.equals(lastBaseEpisodeTitle)) {
                currentEpisode = "";
                lastBaseEpisodePos = -1;
            }
            if (!title.isEmpty())
                lastBaseEpisodeTitle = title;
            if (baseGetEpisode == null) {
                baseGetEpisode = VideoActivity.class
                        .getDeclaredMethod("getEpisode");
                baseGetEpisode.setAccessible(true);
                baseGetEpisodePosition = VideoActivity.class
                        .getDeclaredMethod("getEpisodePosition");
                baseGetEpisodePosition.setAccessible(true);
                baseEpisodeAdapter = VideoActivity.class
                        .getDeclaredField("mEpisodeAdapter");
                baseEpisodeAdapter.setAccessible(true);
            }
            Object adapter = baseEpisodeAdapter.get(this);
            if (adapter == null)
                return currentEpisode == null ? "" : currentEpisode;
            int total = (Integer) adapter.getClass()
                    .getMethod("size").invoke(adapter);
            int pos = -1;
            Object ep = null;
            for (int i = 0; i < total; i++) {
                Object item = adapter.getClass()
                        .getMethod("get", int.class)
                        .invoke(adapter, i);
                if (item != null && Boolean.TRUE.equals(
                        item.getClass().getMethod("isActivated")
                                .invoke(item))) {
                    pos = i;
                    ep = item;
                    break;
                }
            }
            if (pos < 0 || ep == null)
                return currentEpisode == null ? "" : currentEpisode;
            // activated item exists: base accessors are the
            // authoritative playing episode/position now
            int basePos = (Integer) baseGetEpisodePosition
                    .invoke(this);
            Object baseEp = baseGetEpisode.invoke(this);
            if (basePos >= 0 && basePos < total
                    && baseEp != null) {
                pos = basePos;
                ep = baseEp;
            }
            lastBaseEpisodePos = pos;
            if (total <= 1) {
                currentEpisode = "";
                return "";
            }
            Object nm = ep.getClass().getMethod("getName")
                    .invoke(ep);
            String name = nm == null ? "" : String.valueOf(nm);
            String num = drawerEpNumber(name, -1);
            if (num.isEmpty()) {
                int bn = -1;
                try {
                    bn = (Integer) ep.getClass()
                            .getMethod("getNumber").invoke(ep);
                } catch (Throwable ignored) {}
                num = bn >= 1 && bn <= total
                        ? String.valueOf(bn)
                        : String.valueOf(pos + 1);
            }
            currentEpisode = "第" + num + "集";
            return currentEpisode;
        } catch (Throwable ignored) {
            return currentEpisode == null ? "" : currentEpisode;
        }
    }

    /** v2.62 boss: 横屏左边加上下集图标. Current episode
     *  position from the base list's own selected child;
     *  fallback: match currentEpisode's number against
     *  the episode names. -1 when unknown. */
    private int currentEpisodePos() {
        // v3.16: real base position first (auto-next moves
        // it even when the grid item is off-screen)
        refreshCurrentEpisodeFromBase();
        if (lastBaseEpisodePos >= 0)
            return lastBaseEpisodePos;
        try {
            View[] rvs = {skinEpRv, byName("episode")};
            for (View v : rvs) {
                if (!(v instanceof androidx.recyclerview.widget
                        .RecyclerView)) continue;
                androidx.recyclerview.widget.RecyclerView rv =
                        (androidx.recyclerview.widget
                                .RecyclerView) v;
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View c = rv.getChildAt(i);
                    if (c.isActivated() || c.isSelected()) {
                        int p = rv.getChildAdapterPosition(c);
                        if (p >= 0) return p;
                    }
                }
            }
            String num = epNumOf(currentEpisode);
            if (!num.isEmpty()) {
                java.util.List<String> names = episodeNames();
                for (int i = 0; i < names.size(); i++)
                    if (num.equals(epNumOf(names.get(i))))
                        return i;
                int n = Integer.parseInt(num) - 1;
                if (n >= 0 && n < names.size()) return n;
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private static String epNumOf(String s) {
        if (s == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{1,4})").matcher(s);
        return m.find() ? String.valueOf(
                Integer.parseInt(m.group(1))) : "";
    }

    /** Switch episode through the base list's own click. */
    private void clickEpisode(int pos) {
        try {
            View ep = byName("episode");
            if (!(ep instanceof androidx.recyclerview.widget.RecyclerView))
                return;
            androidx.recyclerview.widget.RecyclerView rv =
                    (androidx.recyclerview.widget.RecyclerView) ep;
            rv.scrollToPosition(pos);
            main.postDelayed(() -> {
                try {
                    for (int i = 0; i < rv.getChildCount(); i++) {
                        View c = rv.getChildAt(i);
                        if (rv.getChildAdapterPosition(c) == pos) {
                            c.performClick();
                            return;
                        }
                    }
                    // fallback: click by visible order
                    if (pos < rv.getChildCount())
                        rv.getChildAt(pos).performClick();
                } catch (Throwable ignored) {}
            }, 350);
        } catch (Throwable ignored) {}
    }

    // ===== v2.20 phone skin: portrait player + our detail =====
    // Skin only: reparent base video/flag/episode views into
    // portrait layout. No intent/flag/episode/playerContent
    // changes; base chain identical to v2.19.
    private ViewGroup skinOverlay;
    private androidx.recyclerview.widget.RecyclerView skinEpRv;
    private RelativeLayout skinHolder;
    private ImageView skinBackdrop;
    private float videoAspect = 0f;
    private String smartSig = "";
    private int skinHolderCustomH = -1; // v2.56 handle drag
    // v2.57 boss: drawer overlaps holder by corner radius
    // so rounded corners reveal blurred backdrop, not a
    // square black holder corner behind (double corner).
    private int drawerOverlap() { return sdp(30); }
    private boolean skinRestoring = false;
    private android.widget.ScrollView skinScroll;
    private FrameLayout skinDetailWrap;
    private View skinBottomFiller; // v2.71 gap cover
    private LinearLayout skinCol; // v2.71
    private TextView skinFsBtn;
    private boolean skinOn = false, skinLandscape = false;
    private final java.util.Map<View, Object[]> skinOrig =
            new java.util.HashMap<>();
    private TextView skinTitle, skinMeta, skinContent, skinActor;
    private TextView skinEpCount;
    private TextView skinRating;
    private TextView skinDoubanVal, skinTmdbVal;
    private PhoneActivity.IconView skinFavIcon;
    private LinearLayout skinActorHead;
    private LinearLayout skinActorRow, skinCapsules;
    private LinearLayout skinBadgeWrap;
    private String skinBadgeSig = "";
    // v2.81 detail extras shared with home detail
    private DetailExtras skinExtras;
    private boolean skinExtrasCastFilled = false;
    private String skinCapsuleSig = "";

    /** v2.25 boss: 播放界面字体整体太小/还是TV感觉. Root:
     *  the shell manifest keeps AutoSize design_width=960
     *  (TV), so on a 1080px phone AutoSize compresses
     *  density to ~1.1 instead of the real ~2.75 -- every
     *  Glass.dp()/sp in the skin rendered ~2.4x too small.
     *  PhoneActivity avoids this with px units (width/402);
     *  the skin now uses the same unit: sdp = prototype dp
     *  in px, text sized in px. Base TV pages keep Glass.dp. */
    private float skinU() {
        android.util.DisplayMetrics dm =
                getResources().getDisplayMetrics();
        return Math.min(dm.widthPixels, dm.heightPixels) / 402f;
    }
    private int sdp(float v) { return Math.round(v * skinU()); }

    private int skinAccent() {
        try {
            int idx = getSharedPreferences("phone", MODE_PRIVATE)
                    .getInt("theme_idx", 6);
            if (idx < 0 || idx > 6) idx = 6;
            return PhoneActivity.ACCENTS[idx][0];
        } catch (Throwable t) { return 0xFFFF5A2A; }
    }
    private int skinAccent2() {
        try {
            int idx = getSharedPreferences("phone", MODE_PRIVATE)
                    .getInt("theme_idx", 6);
            if (idx < 0 || idx > 6) idx = 6;
            return PhoneActivity.ACCENTS[idx][1];
        } catch (Throwable t) { return 0xFFFF2E63; }
    }
    private android.graphics.drawable.GradientDrawable skinRound(
            int color, float radiusDp) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(sdp(radiusDp));
        return g;
    }
    private android.graphics.drawable.Drawable skinGlass(float r) {
        android.graphics.drawable.GradientDrawable body =
                new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable
                        .Orientation.TOP_BOTTOM,
                new int[]{0xE62A2438, 0xE61A1626, 0xF214101E});
        body.setCornerRadius(sdp(r));
        body.setStroke(Math.max(1, sdp(1)), 0x40FFFFFF);
        return body;
    }
    private android.graphics.drawable.Drawable skinAccentGrad(float r) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable
                        .Orientation.LEFT_RIGHT,
                new int[]{skinAccent(), skinAccent2()});
        g.setCornerRadius(sdp(r));
        return g;
    }

    // v2.92: playback detail synced with home detail --
    // same IconView kinds/shapes, score chips, section
    // titles and action buttons as PhoneActivity sheet.
    private PhoneActivity.IconView skinIcon(int kind,
            int color, float sizeDp) {
        PhoneActivity.IconView iv =
                new PhoneActivity.IconView(this, kind);
        iv.setColors(color, color);
        iv.setActive(true);
        iv.setLayoutParams(new LinearLayout.LayoutParams(
                sdp(sizeDp), sdp(sizeDp)));
        return iv;
    }

    private LinearLayout skinIconTitle(int kind, String title) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(skinIcon(kind, 0xFFFFFFFF, 20));
        TextView t = skinText(title, 16, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams tp =
                new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = sdp(8);
        r.addView(t, tp);
        View line = new View(this);
        android.graphics.drawable.GradientDrawable lg =
                new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable
                        .Orientation.LEFT_RIGHT,
                new int[]{skinAccent(), skinAccent2()});
        lg.setCornerRadius(sdp(999));
        line.setBackground(lg);
        LinearLayout.LayoutParams llp =
                new LinearLayout.LayoutParams(0, sdp(2), 1f);
        llp.leftMargin = sdp(12);
        r.addView(line, llp);
        return r;
    }

    private LinearLayout skinIconPill(int kind, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER);
        r.setPadding(sdp(14), sdp(6), sdp(14), sdp(6));
        r.setBackground(skinGlass(999));
        r.addView(skinIcon(kind, 0xFFFFFFFF, 15));
        TextView t = skinText(label, 12.5f, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams tp =
                new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = sdp(6);
        r.addView(t, tp);
        return r;
    }

    private LinearLayout skinScoreChip(String label,
            int labelColor, int fill, int stroke) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(sdp(9), sdp(4), sdp(9), sdp(4));
        chip.setMinimumWidth(sdp(114));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(sdp(999));
        bg.setStroke(Math.max(1, sdp(1)), stroke);
        chip.setBackground(bg);
        chip.addView(skinText(label, 11, labelColor, true));
        LinearLayout.LayoutParams sp =
                new LinearLayout.LayoutParams(sdp(13), sdp(13));
        sp.leftMargin = sdp(4);
        PhoneActivity.IconView star = skinIcon(
                PhoneActivity.IconView.STAR, 0xFFFFB02E, 13);
        star.setLayoutParams(sp);
        chip.addView(star);
        TextView val = skinText("暂无评分", 13, 0xFFFFFFFF, true);
        val.setSingleLine(true);
        LinearLayout.LayoutParams vp =
                new LinearLayout.LayoutParams(-2, -2);
        vp.leftMargin = sdp(3);
        chip.addView(val, vp);
        chip.setTag(val);
        return chip;
    }

    /** v3.02:唤出详情页 (home detail sheet) for a tapped
     *  actor work / similar / series title instead of
     *  playing it straight away. CLEAR_TOP returns to the
     *  existing PhoneActivity and delivers onNewIntent. */
    private void openDetailPage(Cms.Vod vod) {
        if (vod == null) return;
        try {
            Intent i = new Intent(this, VodActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            String key = vod.siteKey == null
                    || vod.siteKey.isEmpty()
                    ? (getIntent() == null ? ""
                            : getIntent().getStringExtra("key"))
                    : vod.siteKey;
            i.putExtra("hgDetailId", vod.id == null ? "" : vod.id);
            i.putExtra("hgDetailKey", key == null ? "" : key);
            i.putExtra("hgDetailName",
                    vod.name == null ? "" : vod.name);
            i.putExtra("hgDetailPic",
                    vod.pic == null ? "" : vod.pic);
            i.putExtra("hgDetailYear",
                    vod.year == null ? "" : vod.year);
            i.putExtra("hgDetailRemarks",
                    vod.remarks == null ? "" : vod.remarks);
            i.putExtra("hgDetailArea",
                    vod.area == null ? "" : vod.area);
            i.putExtra("hgDetailActor",
                    vod.actor == null ? "" : vod.actor);
            i.putExtra("hgDetailDirector",
                    vod.director == null ? "" : vod.director);
            i.putExtra("hgDetailContent",
                    vod.content == null ? "" : vod.content);
            i.putExtra("hgDetailType",
                    vod.typeName == null ? "" : vod.typeName);
            i.putExtra("hgDetailBackdrop",
                    vod.backdrop == null ? "" : vod.backdrop);
            startActivity(i);
            try { overridePendingTransition(
                    android.R.anim.fade_in,
                    android.R.anim.fade_out); }
            catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private Cms.Vod skinVod() {
        Cms.Vod v = new Cms.Vod();
        if (getIntent() != null) {
            v.id = getIntent().getStringExtra("id");
            v.siteKey = getIntent().getStringExtra("key");
            v.name = getIntent().getStringExtra("name");
            v.pic = getIntent().getStringExtra("pic");
        }
        return v;
    }

    private void syncSkinFav() {
        if (skinFavIcon == null) return;
        boolean faved = false;
        try {
            faved = Gateway.isKeep(skinVod(),
                    getIntent() == null ? ""
                            : getIntent().getStringExtra("key"));
        } catch (Throwable ignored) {}
        skinFavIcon.setActive(faved);
    }

    /** v2.21: LayoutParams must match the target parent type.
     *  Base enterFullscreen() setLayoutParams(new
     *  RelativeLayout.LayoutParams(-1,-1)) on video assuming its
     *  original RelativeLayout parent; with video reparented
     *  into a FrameLayout holder that crashed FrameLayout
     *  .onMeasure with ClassCastException (boss stack). Convert
     *  width/height/margins/gravity/weight/rules to the target
     *  parent's params type on every reparent/restore. */
    static ViewGroup.LayoutParams convertLp(ViewGroup parent,
            ViewGroup.LayoutParams old) {
        if (parent == null || old == null) return old;
        int w = old.width, h = old.height;
        ViewGroup.MarginLayoutParams m =
                old instanceof ViewGroup.MarginLayoutParams
                ? (ViewGroup.MarginLayoutParams) old : null;
        int gravity = -1;
        float weight = 0f;
        if (old instanceof FrameLayout.LayoutParams)
            gravity = ((FrameLayout.LayoutParams) old).gravity;
        else if (old instanceof LinearLayout.LayoutParams) {
            gravity = ((LinearLayout.LayoutParams) old).gravity;
            weight = ((LinearLayout.LayoutParams) old).weight;
        }
        ViewGroup.LayoutParams out;
        if (parent instanceof RelativeLayout) {
            RelativeLayout.LayoutParams r =
                    new RelativeLayout.LayoutParams(w, h);
            if (old instanceof RelativeLayout.LayoutParams)
                System.arraycopy(((RelativeLayout.LayoutParams) old)
                        .getRules(), 0, r.getRules(), 0,
                        r.getRules().length);
            out = r;
        } else if (parent instanceof LinearLayout) {
            LinearLayout.LayoutParams l =
                    new LinearLayout.LayoutParams(w, h, weight);
            if (gravity >= 0) l.gravity = gravity;
            out = l;
        } else if (parent instanceof FrameLayout) {
            FrameLayout.LayoutParams f =
                    new FrameLayout.LayoutParams(w, h);
            if (gravity >= 0) f.gravity = gravity;
            out = f;
        } else if (parent instanceof android.widget.ScrollView
                || parent instanceof android.widget
                        .HorizontalScrollView) {
            out = new FrameLayout.LayoutParams(w, h);
        } else {
            out = new ViewGroup.MarginLayoutParams(w, h);
        }
        if (m != null && out instanceof ViewGroup.MarginLayoutParams)
            ((ViewGroup.MarginLayoutParams) out).setMargins(
                    m.leftMargin, m.topMargin,
                    m.rightMargin, m.bottomMargin);
        return out;
    }

    /** If a view's params type no longer matches its parent
     *  (base fullscreen writes RelativeLayout params directly),
     *  convert in place preserving size/margins. */
    private void ensureLpType(View v) {
        try {
            if (v == null || !(v.getParent() instanceof ViewGroup))
                return;
            ViewGroup parent = (ViewGroup) v.getParent();
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp == null) return;
            boolean ok;
            if (parent instanceof RelativeLayout)
                ok = lp instanceof RelativeLayout.LayoutParams;
            else if (parent instanceof LinearLayout)
                ok = lp instanceof LinearLayout.LayoutParams;
            else if (parent instanceof FrameLayout)
                ok = lp instanceof FrameLayout.LayoutParams;
            else ok = true;
            if (!ok) v.setLayoutParams(convertLp(parent, lp));
        } catch (Throwable ignored) {}
    }

    private void skinMove(View v, ViewGroup parent,
            ViewGroup.LayoutParams lp) {
        if (v == null || v.getParent() == parent) return;
        if (!skinOrig.containsKey(v) && v.getParent() != null) {
            ViewGroup p = (ViewGroup) v.getParent();
            skinOrig.put(v, new Object[]{p, p.indexOfChild(v),
                    v.getLayoutParams()});
            p.removeView(v);
        } else if (v.getParent() != null) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
        parent.addView(v, convertLp(parent, lp));
    }

    private void skinRestore(View v) {
        Object[] o = skinOrig.get(v);
        if (v == null || o == null) return;
        if (v.getParent() != null)
            ((ViewGroup) v.getParent()).removeView(v);
        ViewGroup p = (ViewGroup) o[0];
        int idx = Math.min((Integer) o[1], p.getChildCount());
        p.addView(v, idx, convertLp(p,
                (ViewGroup.LayoutParams) o[2]));
    }

    private TextView skinText(String t, float sp, int color,
            boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(t == null ? "" : t);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                sp * skinU());
        tv.setIncludeFontPadding(false);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return tv;
    }

    /** v2.28 boss: 播放框白框去掉 (竖屏+全屏). Root: HgStyle
     *  focusBg stroke on focusable video container + holder
     *  elevation shadow read as a white frame. */
    private void stripVideoFrame(View video) {
        try {
            if (video == null) return;
            int bg = !selfFailed
                    ? 0x00000000 : 0xFF000000; // v2.64 corners
            video.setBackgroundColor(bg);
            video.setElevation(0);
            video.setForeground(null);
            View exo = byName("exo");
            if (exo != null) {
                exo.setBackgroundColor(bg);
                exo.setElevation(0);
                exo.setForeground(null);
            }
            if (skinHolder != null) {
                skinHolder.setElevation(0);
                skinHolder.setForeground(null);
                // v2.70 boss: 播放框背景纯黑.
                skinHolder.setBackgroundColor(0xFF000000);
            }
        } catch (Throwable ignored) {}
    }

    // ---------- v3.41 boss: 剧评小圈同步播放详情 ----------
    // SYNC RULE (boss 2026-12-24): 首页详情页加的任何
    // 东西必须同步到播放界面的详情页, and vice versa.
    // This mirrors PhoneActivity sheet circle exactly:
    // 详情 | 剧评小圈 top tabs, 热门/最新/只看第N集,
    // real comments/like/reply/delete, login to post,
    // banned-word filter (Circle.hasBannedWord + server).
    // Loads only when the tab is opened; playback chain
    // and start chain untouched.

    private LinearLayout skinDetailBox, skinCircleBox;
    private TextView skinTabDetail, skinTabCircle;
    private boolean skinCircleTab = false;
    private boolean skinCircleLoaded = false;
    private boolean skinCircleLoading = false;
    private boolean skinCircleOnlyEp = false;
    private String skinCircleSort = "hot";
    private String skinCircleTitle = "";
    private String skinCircleYear = "";
    private java.util.List<Circle.Comment> skinCircleComments =
            new java.util.ArrayList<>();
    private Circle.Comment skinCircleReplyTo = null;

    private LinearLayout skinRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout skinColBox() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private android.graphics.drawable.Drawable skinStroke(
            int fill, float radiusDp, int stroke) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(sdp(radiusDp));
        g.setStroke(Math.max(1, sdp(1)), stroke);
        return g;
    }

    private void skinToast(String msg) {
        try {
            com.fongmi.android.tv.utils.Notify.show(msg);
        } catch (Throwable t) {
            Toast.makeText(this, msg,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private String skinCircleTitleNow() {
        String nm = getIntent() == null ? ""
                : getIntent().getStringExtra("name");
        if (nm == null || nm.trim().isEmpty())
            nm = baseText("name");
        return nm == null ? "" : nm.trim();
    }

    private int skinCircleEp() {
        try {
            refreshCurrentEpisodeFromBase();
            String num = epNumOf(currentEpisode);
            if (num.isEmpty()) return 0;
            int n = Integer.parseInt(num);
            return n > 0 ? n : 0;
        } catch (Throwable t) { return 0; }
    }

    private void showSkinTab(boolean circle) {
        skinCircleTab = circle;
        if (skinDetailBox != null)
            skinDetailBox.setVisibility(circle
                    ? View.GONE : View.VISIBLE);
        if (skinCircleBox != null)
            skinCircleBox.setVisibility(circle
                    ? View.VISIBLE : View.GONE);
        if (skinTabDetail != null) {
            skinTabDetail.setBackground(circle
                    ? null : skinAccentGrad(999));
            skinTabDetail.setTextColor(circle
                    ? 0xFFA7A5B3 : 0xFFFFFFFF);
            skinTabCircle.setBackground(circle
                    ? skinAccentGrad(999) : null);
            skinTabCircle.setTextColor(circle
                    ? 0xFFFFFFFF : 0xFFA7A5B3);
        }
        if (skinScroll != null) skinScroll.scrollTo(0, 0);
        if (circle) {
            // Title/year may only be complete after the
            // base detail lands; re-read on every open and
            // reload if the work changed (换源同剧不变).
            String title = skinCircleTitleNow();
            String year = getIntent() == null ? ""
                    : getIntent().getStringExtra("hgYear");
            year = year == null ? "" : year.trim();
            if (!title.equals(skinCircleTitle)
                    || !year.equals(skinCircleYear)) {
                skinCircleTitle = title;
                skinCircleYear = year;
                skinCircleLoaded = false;
                skinCircleLoading = false;
                skinCircleComments =
                        new java.util.ArrayList<>();
                skinCircleReplyTo = null;
                skinCircleOnlyEp = false;
            }
            if (!skinCircleLoaded && !skinCircleLoading)
                loadSkinCircle();
            else renderSkinCircle();
        }
    }

    private void loadSkinCircle() {
        if (skinCircleTitle.isEmpty()) return;
        skinCircleLoading = true;
        renderSkinCircle();
        final String title = skinCircleTitle;
        final String year = skinCircleYear;
        Circle.fetch(title, year, new Circle.ListCallback() {
            @Override public void ok(
                    java.util.List<Circle.Comment> list) {
                if (!title.equals(skinCircleTitle)) return;
                skinCircleLoading = false;
                skinCircleLoaded = true;
                skinCircleComments = list;
                if (skinCircleTab) renderSkinCircle();
            }
            @Override public void fail(String message) {
                if (!title.equals(skinCircleTitle)) return;
                skinCircleLoading = false;
                skinCircleLoaded = false;
                if (skinCircleTab)
                    renderSkinCircleError(message);
            }
        });
    }

    private TextView skinCircleChip(String label, boolean sel,
                                    Runnable onTap) {
        TextView t = skinText(label, 13,
                sel ? 0xFFFFFFFF : 0xFFA7A5B3, sel);
        t.setGravity(Gravity.CENTER);
        t.setPadding(sdp(14), sdp(7), sdp(14), sdp(7));
        t.setBackground(sel ? skinAccentGrad(999)
                : skinStroke(0x1AFFFFFF, 999, 0x33FFFFFF));
        t.setOnClickListener(v -> onTap.run());
        return t;
    }

    private String skinCircleTime(long t) {
        if (t <= 0) return "";
        long diff = System.currentTimeMillis() - t;
        if (diff < 60_000) return "刚刚";
        if (diff < 3600_000) return diff / 60_000 + "分钟前";
        if (diff < 24 * 3600_000L)
            return diff / 3600_000 + "小时前";
        if (diff < 30L * 24 * 3600_000)
            return diff / (24 * 3600_000L) + "天前";
        return new java.text.SimpleDateFormat("M月d日",
                java.util.Locale.CHINA)
                .format(new java.util.Date(t));
    }

    private void renderSkinCircleError(String message) {
        if (skinCircleBox == null) return;
        skinCircleBox.removeAllViews();
        TextView t = skinText(message + "，点这里重试",
                13.5f, 0xFFA7A5B3, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(sdp(16), sdp(28), sdp(16), sdp(28));
        t.setBackground(skinGlass(18));
        t.setOnClickListener(v -> loadSkinCircle());
        skinCircleBox.addView(t,
                new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderSkinCircle() {
        if (skinCircleBox == null) return;
        skinCircleBox.removeAllViews();

        LinearLayout chips = skinRow();
        chips.addView(skinCircleChip("热门",
                "hot".equals(skinCircleSort), () -> {
                    skinCircleSort = "hot";
                    renderSkinCircle();
                }), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams newLp =
                new LinearLayout.LayoutParams(-2, -2);
        newLp.leftMargin = sdp(8);
        chips.addView(skinCircleChip("最新",
                "new".equals(skinCircleSort), () -> {
                    skinCircleSort = "new";
                    renderSkinCircle();
                }), newLp);
        int ep = skinCircleEp();
        if (ep > 0) {
            LinearLayout.LayoutParams onlyLp =
                    new LinearLayout.LayoutParams(-2, -2);
            onlyLp.leftMargin = sdp(8);
            chips.addView(skinCircleChip("只看第" + ep + "集",
                    skinCircleOnlyEp, () -> {
                        skinCircleOnlyEp = !skinCircleOnlyEp;
                        renderSkinCircle();
                    }), onlyLp);
        }
        View spacer = new View(this);
        chips.addView(spacer,
                new LinearLayout.LayoutParams(0, 1, 1f));
        int total = 0;
        for (Circle.Comment c : skinCircleComments)
            if (!c.deleted) total++;
        chips.addView(skinText(total + " 条评论", 12.5f,
                0xFF8B8896, false),
                new LinearLayout.LayoutParams(-2, -2));
        skinCircleBox.addView(chips,
                new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams compLp =
                new LinearLayout.LayoutParams(-1, -2);
        compLp.topMargin = sdp(14);
        skinCircleBox.addView(buildSkinCircleComposer(),
                compLp);

        if (skinCircleLoading && !skinCircleLoaded) {
            TextView t = skinText("正在加载评论…", 13.5f,
                    0xFFA7A5B3, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, sdp(30), 0, sdp(30));
            skinCircleBox.addView(t,
                    new LinearLayout.LayoutParams(-1, -2));
            return;
        }

        java.util.List<Circle.Comment> tops =
                new java.util.ArrayList<>();
        java.util.Map<String,
                java.util.List<Circle.Comment>> replies =
                new java.util.HashMap<>();
        for (Circle.Comment c : skinCircleComments) {
            if (c.parent == null || c.parent.isEmpty())
                tops.add(c);
            else replies.computeIfAbsent(c.parent,
                    k -> new java.util.ArrayList<>()).add(c);
        }
        java.util.Collections.sort(tops, (a, b) -> {
            if ("hot".equals(skinCircleSort)
                    && a.likes != b.likes)
                return Integer.compare(b.likes, a.likes);
            return Long.compare(b.createdAt, a.createdAt);
        });
        int shown = 0;
        for (Circle.Comment c : tops) {
            java.util.List<Circle.Comment> kids =
                    replies.get(c.id);
            boolean hasKids = kids != null && !kids.isEmpty();
            if (c.deleted && !hasKids) continue;
            if (skinCircleOnlyEp && ep > 0 && c.ep != ep)
                continue;
            shown++;
            LinearLayout.LayoutParams rowLp =
                    new LinearLayout.LayoutParams(-1, -2);
            rowLp.topMargin = sdp(14);
            skinCircleBox.addView(
                    buildSkinCircleRow(c, false), rowLp);
            if (hasKids) {
                java.util.Collections.sort(kids, (a, b) ->
                        Long.compare(a.createdAt,
                                b.createdAt));
                for (Circle.Comment kid : kids) {
                    if (kid.deleted) continue;
                    LinearLayout kidWrap = skinRow();
                    kidWrap.setGravity(Gravity.TOP);
                    kidWrap.addView(new View(this),
                            new LinearLayout.LayoutParams(
                                    sdp(46), 1));
                    kidWrap.addView(
                            buildSkinCircleRow(kid, true),
                            new LinearLayout.LayoutParams(
                                    0, -2, 1f));
                    LinearLayout.LayoutParams kidLp =
                            new LinearLayout.LayoutParams(-1, -2);
                    kidLp.topMargin = sdp(10);
                    skinCircleBox.addView(kidWrap, kidLp);
                }
            }
        }
        if (shown == 0) {
            TextView t = skinText(skinCircleOnlyEp
                    ? "这一集还没有评论，来写第一条吧"
                    : "还没有评论，来写第一条吧",
                    13.5f, 0xFFA7A5B3, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, sdp(30), 0, sdp(30));
            skinCircleBox.addView(t,
                    new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private View buildSkinCircleComposer() {
        LinearLayout box = skinColBox();
        box.setBackground(skinGlass(20));
        box.setPadding(sdp(14), sdp(12), sdp(14), sdp(12));
        if (!AccountSync.loggedIn()) {
            TextView t = skinText(
                    "登录后参与评论，和大家一起聊这部剧",
                    13.5f, 0xFFFFFFFF, false);
            t.setGravity(Gravity.CENTER);
            box.addView(t,
                    new LinearLayout.LayoutParams(-1, -2));
            TextView login = skinText("登录 / 注册", 14.5f,
                    0xFFFFFFFF, true);
            login.setGravity(Gravity.CENTER);
            login.setPadding(0, sdp(11), 0, sdp(11));
            login.setBackground(skinAccentGrad(14));
            login.setOnClickListener(
                    v -> showSkinAccountDialog());
            LinearLayout.LayoutParams loginLp =
                    new LinearLayout.LayoutParams(-1, -2);
            loginLp.topMargin = sdp(12);
            box.addView(login, loginLp);
            return box;
        }
        LinearLayout head = skinRow();
        Circle.AvatarView avatar = new Circle.AvatarView(
                this, AccountSync.avatarIdx());
        head.addView(avatar, new LinearLayout.LayoutParams(
                sdp(34), sdp(34)));
        LinearLayout who = skinColBox();
        TextView name = skinText(AccountSync.displayName(),
                14, 0xFFFFFFFF, true);
        name.setSingleLine(true);
        name.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        who.addView(name);
        int ep = skinCircleEp();
        String sub = skinCircleReplyTo != null
                ? "回复 @" + skinCircleReplyTo.name
                : ep > 0 ? "评论会标上第" + ep + "集"
                : "和大家一起聊这部剧";
        TextView subT = skinText(sub, 12, 0xFFA7A5B3, false);
        LinearLayout.LayoutParams subLp =
                new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = sdp(2);
        who.addView(subT, subLp);
        LinearLayout.LayoutParams whoLp =
                new LinearLayout.LayoutParams(0, -2, 1f);
        whoLp.leftMargin = sdp(10);
        head.addView(who, whoLp);
        if (skinCircleReplyTo != null) {
            TextView cancel = skinText("取消回复", 12.5f,
                    0xFFA7A5B3, false);
            cancel.setPadding(sdp(10), sdp(7),
                    sdp(10), sdp(7));
            cancel.setBackground(skinStroke(
                    0x1AFFFFFF, 999, 0x33FFFFFF));
            cancel.setOnClickListener(v -> {
                skinCircleReplyTo = null;
                renderSkinCircle();
            });
            head.addView(cancel,
                    new LinearLayout.LayoutParams(-2, -2));
        }
        box.addView(head,
                new LinearLayout.LayoutParams(-1, -2));

        LinearLayout inputRow = skinRow();
        android.widget.EditText input =
                new android.widget.EditText(this);
        input.setHint(skinCircleReplyTo != null
                ? "回复 @" + skinCircleReplyTo.name + "…"
                : "说说你的看法…");
        input.setHintTextColor(0xFF8B8896);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_PX,
                14.5f * skinU());
        input.setMaxLines(4);
        input.setPadding(sdp(14), sdp(11),
                sdp(14), sdp(11));
        input.setBackground(skinStroke(
                0x14FFFFFF, 16, 0x33FFFFFF));
        inputRow.addView(input,
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView send = skinText("发送", 14.5f,
                0xFFFFFFFF, true);
        send.setGravity(Gravity.CENTER);
        send.setPadding(sdp(18), sdp(12),
                sdp(18), sdp(12));
        send.setBackground(skinAccentGrad(16));
        LinearLayout.LayoutParams sendLp =
                new LinearLayout.LayoutParams(-2, -2);
        sendLp.leftMargin = sdp(10);
        inputRow.addView(send, sendLp);
        final boolean[] sending = {false};
        send.setOnClickListener(v -> {
            if (sending[0]) return;
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                skinToast("先写点什么再发送");
                return;
            }
            if (text.codePointCount(0, text.length())
                    > 500) {
                skinToast("评论最多 500 个字");
                return;
            }
            // v3.41 boss: 评论违禁词过滤.
            if (Circle.hasBannedWord(text)) {
                skinToast(Circle.BANNED_MSG);
                return;
            }
            sending[0] = true;
            send.setText("发送中…");
            String parent = skinCircleReplyTo == null
                    ? "" : skinCircleReplyTo.id;
            int postEp = skinCircleReplyTo != null
                    ? skinCircleReplyTo.ep : skinCircleEp();
            Circle.post(skinCircleTitle, skinCircleYear,
                    text, postEp, parent,
                    new Circle.OneCallback() {
                @Override public void ok(
                        Circle.Comment comment) {
                    sending[0] = false;
                    skinCircleComments.add(comment);
                    skinCircleReplyTo = null;
                    skinToast("评论成功");
                    renderSkinCircle();
                }
                @Override public void fail(String message) {
                    sending[0] = false;
                    send.setText("发送");
                    skinToast(message);
                }
            });
        });
        LinearLayout.LayoutParams inputLp =
                new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = sdp(12);
        box.addView(inputRow, inputLp);
        return box;
    }

    private View buildSkinCircleRow(Circle.Comment c,
                                    boolean isReply) {
        LinearLayout rowBox = skinRow();
        rowBox.setGravity(Gravity.TOP);
        Circle.AvatarView avatar = new Circle.AvatarView(
                this, c.avatar);
        int av = isReply ? 30 : 38;
        rowBox.addView(avatar, new LinearLayout.LayoutParams(
                sdp(av), sdp(av)));
        LinearLayout colBox = skinColBox();
        LinearLayout nameRow = skinRow();
        TextView name = skinText(c.name, 13.5f,
                0xFFFFFFFF, true);
        name.setSingleLine(true);
        name.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        nameRow.addView(name,
                new LinearLayout.LayoutParams(-2, -2));
        if (c.ep > 0) {
            TextView badge = skinText("第" + c.ep + "集",
                    11, skinAccent(), true);
            badge.setPadding(sdp(7), sdp(2),
                    sdp(7), sdp(2));
            badge.setBackground(skinStroke(
                    0x1AFFFFFF, 999, 0x33FFFFFF));
            LinearLayout.LayoutParams badgeLp =
                    new LinearLayout.LayoutParams(-2, -2);
            badgeLp.leftMargin = sdp(8);
            nameRow.addView(badge, badgeLp);
        }
        TextView time = skinText(
                skinCircleTime(c.createdAt),
                11.5f, 0xFF8B8896, false);
        LinearLayout.LayoutParams timeLp =
                new LinearLayout.LayoutParams(-2, -2);
        timeLp.leftMargin = sdp(8);
        nameRow.addView(time, timeLp);
        colBox.addView(nameRow,
                new LinearLayout.LayoutParams(-1, -2));

        TextView body = skinText(c.deleted
                ? "该评论已删除" : c.text,
                14.5f, c.deleted ? 0xFF8B8896 : 0xFFFFFFFF,
                false);
        body.setLineSpacing(sdp(4), 1f);
        LinearLayout.LayoutParams bodyLp =
                new LinearLayout.LayoutParams(-1, -2);
        bodyLp.topMargin = sdp(4);
        colBox.addView(body, bodyLp);

        if (!c.deleted) {
            LinearLayout actions = skinRow();
            TextView like = skinText(
                    (c.likedByMe ? "♥ " : "♡ ")
                            + (c.likes > 0 ? c.likes : "点赞"),
                    12.5f, c.likedByMe ? 0xFFFF4D7A
                            : 0xFFA7A5B3, c.likedByMe);
            like.setPadding(0, sdp(6), sdp(14), sdp(6));
            final boolean[] liking = {false};
            like.setOnClickListener(v -> {
                if (liking[0]) return;
                if (!AccountSync.loggedIn()) {
                    showSkinAccountDialog();
                    return;
                }
                liking[0] = true;
                Circle.like(skinCircleTitle, skinCircleYear,
                        c.id, new Circle.SimpleCallback() {
                    @Override public void ok(
                            org.json.JSONObject json) {
                        liking[0] = false;
                        c.likes = json.optInt("likes",
                                c.likes);
                        c.likedByMe = json.optBoolean(
                                "likedByMe", c.likedByMe);
                        renderSkinCircle();
                    }
                    @Override public void fail(
                            String message) {
                        liking[0] = false;
                        skinToast(message);
                    }
                });
            });
            actions.addView(like,
                    new LinearLayout.LayoutParams(-2, -2));
            if (!isReply) {
                TextView reply = skinText("回复", 12.5f,
                        0xFFA7A5B3, false);
                reply.setPadding(0, sdp(6), sdp(14), sdp(6));
                reply.setOnClickListener(v -> {
                    if (!AccountSync.loggedIn()) {
                        showSkinAccountDialog();
                        return;
                    }
                    skinCircleReplyTo = c;
                    renderSkinCircle();
                    if (skinScroll != null)
                        skinScroll.smoothScrollTo(0, 0);
                });
                actions.addView(reply,
                        new LinearLayout.LayoutParams(-2, -2));
            }
            if (c.mine) {
                TextView del = skinText("删除", 12.5f,
                        0xFFA7A5B3, false);
                del.setPadding(0, sdp(6), sdp(14), sdp(6));
                del.setOnClickListener(v -> {
                    Circle.delete(skinCircleTitle,
                            skinCircleYear, c.id,
                            new Circle.SimpleCallback() {
                        @Override public void ok(
                                org.json.JSONObject json) {
                            c.deleted = true;
                            c.text = "";
                            skinToast("已删除");
                            renderSkinCircle();
                        }
                        @Override public void fail(
                                String message) {
                            skinToast(message);
                        }
                    });
                });
                actions.addView(del,
                        new LinearLayout.LayoutParams(-2, -2));
            }
            LinearLayout.LayoutParams actLp =
                    new LinearLayout.LayoutParams(-1, -2);
            actLp.topMargin = sdp(2);
            colBox.addView(actions, actLp);
        }
        LinearLayout.LayoutParams colLp =
                new LinearLayout.LayoutParams(0, -2, 1f);
        colLp.leftMargin = sdp(10);
        rowBox.addView(colBox, colLp);
        return rowBox;
    }

    /** Login/register from the playback circle (same
     *  account as home; sync stays paused while playing
     *  via AccountSync.playbackActive). */
    private void showSkinAccountDialog() {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(
                android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = skinColBox();
        box.setBackground(skinGlass(26));
        box.setPadding(sdp(22), sdp(22), sdp(22), sdp(20));
        TextView title = skinText("登录 Zero 账号", 17,
                0xFFFFFFFF, true);
        box.addView(title);
        TextView sub = skinText(
                "登录后参与评论，收藏历史设置接口云同步",
                12.5f, 0xFFA7A5B3, false);
        LinearLayout.LayoutParams subLp =
                new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = sdp(8);
        box.addView(sub, subLp);

        android.widget.EditText userEt =
                new android.widget.EditText(this);
        userEt.setHint("用户名（3–24 位，可中文）");
        android.widget.EditText passEt =
                new android.widget.EditText(this);
        passEt.setHint("密码（6–128 位）");
        passEt.setInputType(android.text.InputType
                .TYPE_CLASS_TEXT | android.text.InputType
                .TYPE_TEXT_VARIATION_PASSWORD);
        for (android.widget.EditText et :
                new android.widget.EditText[]{userEt, passEt}) {
            et.setHintTextColor(0xFF8B8896);
            et.setTextColor(0xFFFFFFFF);
            et.setSingleLine(true);
            et.setTextSize(android.util.TypedValue
                    .COMPLEX_UNIT_PX, 14.5f * skinU());
            et.setPadding(sdp(14), sdp(12),
                    sdp(14), sdp(12));
            et.setBackground(skinStroke(
                    0x14FFFFFF, 14, 0x33FFFFFF));
            LinearLayout.LayoutParams etLp =
                    new LinearLayout.LayoutParams(-1, -2);
            etLp.topMargin = sdp(14);
            box.addView(et, etLp);
        }
        TextView err = skinText("", 13, 0xFFFF4D7A, false);
        err.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp =
                new LinearLayout.LayoutParams(-1, -2);
        errLp.topMargin = sdp(12);
        box.addView(err, errLp);

        final boolean[] registerMode = {false};
        final boolean[] busy = {false};
        LinearLayout btns = skinRow();
        TextView toggle = skinText("去注册", 14.5f,
                0xFFA7A5B3, false);
        toggle.setGravity(Gravity.CENTER);
        toggle.setPadding(0, sdp(13), 0, sdp(13));
        toggle.setBackground(skinStroke(
                0x0DFFFFFF, 14, 0x33FFFFFF));
        TextView go = skinText("登录", 14.5f,
                0xFFFFFFFF, true);
        go.setGravity(Gravity.CENTER);
        go.setPadding(0, sdp(13), 0, sdp(13));
        go.setBackground(skinAccentGrad(14));
        toggle.setOnClickListener(v -> {
            registerMode[0] = !registerMode[0];
            title.setText(registerMode[0]
                    ? "注册 Zero 账号" : "登录 Zero 账号");
            sub.setText(registerMode[0]
                    ? "忘记密码无法找回，请记好密码"
                    : "登录后参与评论，收藏历史设置接口云同步");
            toggle.setText(registerMode[0]
                    ? "去登录" : "去注册");
            go.setText(registerMode[0] ? "注册" : "登录");
            err.setVisibility(View.GONE);
        });
        go.setOnClickListener(v -> {
            if (busy[0]) return;
            String user = userEt.getText().toString().trim();
            String pass = passEt.getText().toString();
            String bad = AccountSync.validate(user, pass);
            if (bad == null && registerMode[0]
                    && Circle.hasBannedWord(user))
                bad = Circle.BANNED_NAME_MSG;
            if (bad != null) {
                err.setText(bad);
                err.setVisibility(View.VISIBLE);
                return;
            }
            busy[0] = true;
            err.setVisibility(View.GONE);
            go.setText(registerMode[0]
                    ? "注册中…" : "登录中…");
            AccountSync.AuthCallback cb =
                    new AccountSync.AuthCallback() {
                @Override public void ok(String username) {
                    busy[0] = false;
                    d.dismiss();
                    skinToast(registerMode[0]
                            ? "注册成功" : "登录成功");
                    // Reload so mine/likedByMe are right.
                    skinCircleLoaded = false;
                    if (skinCircleTab) loadSkinCircle();
                }
                @Override public void fail(String message) {
                    busy[0] = false;
                    go.setText(registerMode[0]
                            ? "注册" : "登录");
                    err.setText(message);
                    err.setVisibility(View.VISIBLE);
                }
            };
            if (registerMode[0])
                AccountSync.register(user, pass, cb);
            else AccountSync.login(user, pass, cb);
        });
        LinearLayout.LayoutParams togLp =
                new LinearLayout.LayoutParams(0, -2, 1f);
        togLp.rightMargin = sdp(10);
        btns.addView(toggle, togLp);
        btns.addView(go,
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams btnsLp =
                new LinearLayout.LayoutParams(-1, -2);
        btnsLp.topMargin = sdp(18);
        box.addView(btns, btnsLp);

        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT));
            w.setLayout((int) (getResources()
                    .getDisplayMetrics().widthPixels * 0.9f),
                    -2);
            w.setSoftInputMode(android.view.WindowManager
                    .LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        d.show();
    }

    private void applyPhoneSkin() {
        try {
            if (skinOn) return;
            View video = byName("video");
            if (video == null) return;
            setRequestedOrientation(android.content.pm
                    .ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            int sw = getResources().getDisplayMetrics().widthPixels;
            FrameLayout overlay = new FrameLayout(this);
            // v2.74 boss: 现在变成模糊的条了. v2.73 blur
            // layer covered the bottom gap as a blurred
            // strip. Deleted: overlay carries the drawer
            // gradient itself and the drawer is extended
            // to the real bottom (restoreSkinFrame), so
            // the gradient paves the bottom, no blur,
            // no black strip. Rounded top corners keep
            // pure-black wrap behind them (v2.70).
            overlay.setBackgroundColor(0xFF14101E); // v2.77 drawer bottom colour
            overlay.setFitsSystemWindows(false);
            overlay.setPadding(0, 0, 0, 0);
            // v2.67 boss: 播放详情底部黑条去掉. The
            // strip under the detail drawer was the
            // window/nav-bar area showing black behind
            // a drawer that stopped short of it. Paint
            // decor + navigation bar the drawer's
            // bottom colour and let every layer run
            // full-bleed to the screen bottom.
            try {
                getWindow().setNavigationBarColor(
                        android.graphics.Color.TRANSPARENT);
                getWindow().getDecorView()
                        .setBackgroundColor(0xFF14101E);
                applySkinBars(); // v2.72 home window setup
            } catch (Throwable ignored) {}
            String picUrl = getIntent() == null ? ""
                    : getIntent().getStringExtra("pic");
            if (posters == null) posters = new PosterLoader(this);
            // v2.76 boss: 抽屉半透明模糊层 (v2.49 exact).
            // Evidence: v2.73 blur painted the strip area
            // below the drawer (blurred strip photo), so
            // that area is inside the window surface;
            // v2.75 strip stayed pure black because the
            // only layers there were opaque drawer +
            // pure-black wrap. Restore v2.49: blurred
            // poster + scrim behind a semi-transparent
            // drawer, both extended below overlay bottom
            // so no edge can show at screen bottom.
            // v2.77 boss: 黑条依旧, 这就是你的9成5?
            // Evidence chain: blur layer (direct overlay
            // child, FrameLayout MATCH_PARENT with
            // bottomMargin=-96dp) DID paint the strip
            // area (v2.73/v2.76 blurred-strip photos),
            // while the drawer inside LinearLayout col
            // (weight + negative bottom margin) never
            // extended there. So extend col itself the
            // exact way blur extended: direct overlay
            // child, negative bottom margin. Drawer
            // opaque gradient then paves the strip.
            // Blur/scrim deleted: no washed strip.
            overlay.setClipChildren(false);
            overlay.setClipToPadding(false);
            LinearLayout col = new LinearLayout(this);
            skinCol = col; // v2.71
            col.setOrientation(LinearLayout.VERTICAL);
            col.setBackgroundColor(0x00000000); // v2.76 blur shows through semi-transparent drawer
            col.setPadding(0, 0, 0, 0);
            col.setFitsSystemWindows(false);
            // RelativeLayout holder: base enterFullscreen writes
            // RelativeLayout.LayoutParams on video directly, so
            // the holder must be the same parent type as the
            // original page or measure crashes (v2.20 stack).
            RelativeLayout holder = new RelativeLayout(this);
            skinHolder = holder;
            holder.setBackgroundColor(0xFF000000); // v2.70 pure black frame
            // v2.55 boss: 横屏黑条区用模糊海报垫满, 不裁关键画面
            skinBackdrop = new ImageView(this);
            skinBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            skinBackdrop.setAlpha(0.55f);
            skinBackdrop.setVisibility(View.GONE);
            holder.addView(skinBackdrop,
                    new RelativeLayout.LayoutParams(-1, -1));
            if (picUrl != null && !picUrl.isEmpty())
                posters.loadBlurred(skinBackdrop, picUrl);
            skinMove(video, holder,
                    new RelativeLayout.LayoutParams(-1, -1));
            stripVideoFrame(video);
            TextView fs = skinText("全屏", 13, 0xFFFFFFFF, true);
            fs.setPadding(sdp(14), sdp(7),
                    sdp(14), sdp(7));
            fs.setBackground(skinGlass(999));
            RelativeLayout.LayoutParams fsp =
                    new RelativeLayout.LayoutParams(-2, -2);
            fsp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            fsp.addRule(RelativeLayout.ALIGN_PARENT_END);
            fsp.setMargins(0, 0, sdp(12), sdp(12));
            skinFsBtn = fs;
            fs.setVisibility(View.GONE); // v2.27 duplicate
            fs.setOnClickListener(x -> toggleSkinLandscape());
            holder.addView(fs, fsp);
            // v2.46 boss video: player frame pure black ~4s.
            // Old preview sat INSIDE exo view under the video
            // surface. Holder-level preview covers the frame
            // with the poster until playback is READY.
            skinPreview = new ImageView(this);
            skinPreview.setScaleType(
                    ImageView.ScaleType.CENTER_CROP);
            skinPreview.setBackgroundColor(0xFF000000); // v2.70
            skinPreview.setVisibility(View.GONE); // v2.49
            holder.addView(skinPreview,
                    new RelativeLayout.LayoutParams(-1, -1));
            String pvPic = getIntent() == null ? ""
                    : getIntent().getStringExtra("pic");
            String pvBg = getIntent() == null ? ""
                    : getIntent().getStringExtra("hgBackdrop");
            String pvUrl = pvBg != null && !pvBg.isEmpty()
                    ? TmdbArt.shrinkBackdrop(pvBg) : pvPic;
            if (pvUrl != null && !pvUrl.isEmpty())
                posters.load(skinPreview, pvUrl, pvPic);
            // v2.48 glass loading pill above preview
            LinearLayout loadPill = new LinearLayout(this);
            loadPill.setOrientation(LinearLayout.HORIZONTAL);
            loadPill.setGravity(android.view.Gravity.CENTER);
            loadPill.setBackground(skinGlass(999));
            loadPill.setElevation(sdp(12));
            loadPill.setPadding(sdp(20), sdp(12),
                    sdp(20), sdp(12));
            loadPill.setClickable(false);
            loadPill.setFocusable(false);
            for (int i = 0; i < 3; i++) {
                View dot = new View(this);
                dot.setBackground(skinRound(0xFFFFFFFF, 999));
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(
                                sdp(7), sdp(7));
                dlp.setMargins(sdp(3), 0, sdp(3), 0);
                loadPill.addView(dot, dlp);
                android.animation.ObjectAnimator a =
                        android.animation.ObjectAnimator
                                .ofFloat(dot, "alpha", 0.25f, 1f);
                a.setDuration(480);
                a.setStartDelay(i * 160L);
                a.setRepeatCount(
                        android.animation.ValueAnimator.INFINITE);
                a.setRepeatMode(
                        android.animation.ValueAnimator.REVERSE);
                a.start();
            }
            TextView loadText = skinText("正在加载", 15,
                    0xFFFFFFFF, true);
            loadText.setPadding(sdp(10), 0, 0, 0);
            loadPill.addView(loadText);
            loadPill.setVisibility(View.GONE);
            skinLoading = loadPill;
            RelativeLayout.LayoutParams llp =
                    new RelativeLayout.LayoutParams(-2, -2);
            llp.addRule(RelativeLayout.CENTER_IN_PARENT);
            holder.addView(loadPill, llp);
            holder.setClipToOutline(true);
            holder.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            0);
                }
            });
            holder.setElevation(0); // v2.28 白框去掉
            // v2.26 boss: 播放框和详情页放一块. Top poster
            // area IS the player frame (full-bleed 16:9,
            // preview poster fills it until playback starts,
            // then video plays in place); detail drawer below.
            LinearLayout.LayoutParams holderLp =
                    new LinearLayout.LayoutParams(
                            -1, smartPortraitH(sw)
                                    + drawerOverlap());
            holderLp.setMargins(0, 0, 0, 0);
            col.addView(holder, holderLp);
            android.widget.ScrollView scroll =
                    new android.widget.ScrollView(this);
            skinScroll = scroll;
            // v2.28 boss: 详情页透明一点, 背景用海报(模糊底)
            android.graphics.drawable.GradientDrawable detailBg =
                    new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable
                            .Orientation.TOP_BOTTOM,
                    new int[]{0xFF2A2438, 0xFF1A1626, 0xFF14101E}); // v2.77 opaque drawer paves bottom
            // v2.56 boss: 播放详情抽屉上面两个角圆润.
            // Root of no-change: v2.55 edited the home
            // sheet only; here cornerRadius was hard 0.
            float dr = sdp(30);
            // v2.60 boss: 背后重影删掉, no white stroke outline
            detailBg.setCornerRadii(new float[]{
                    dr, dr, dr, dr, 0, 0, 0, 0});
            scroll.setBackground(detailBg);
            scroll.setFillViewport(true);
            scroll.setPadding(0, 0, 0, 0);
            scroll.setFitsSystemWindows(false);
            scroll.setElevation(0); // v2.60 no ghost shadow
            scroll.setClipToOutline(false); // v2.76 convex outline clip may cut drawer bottom on OEM; bg radii keep rounded top
            scroll.setOutlineProvider(
                    new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline o) {
                    android.graphics.Path path =
                            new android.graphics.Path();
                    path.addRoundRect(new android.graphics
                            .RectF(0, 0, v.getWidth(),
                            v.getHeight() + dr),
                            dr, dr, android.graphics
                            .Path.Direction.CW);
                    o.setConvexPath(path);
                }
            });
            LinearLayout detail = new LinearLayout(this);
            detail.setOrientation(LinearLayout.VERTICAL);
            detail.setPadding(sdp(18), sdp(40),
                    sdp(18), sdp(196)); // v2.77 +160 col extension, end reachable
            // v3.41 boss: 剧评小圈同步播放详情 -- same
            // top tabs as home detail sheet (详情 | 剧评
            // 小圈). SYNC RULE: 首页详情加任何东西必须
            // 同步这里, and vice versa.
            LinearLayout skinTabs = skinRow();
            skinTabs.setBackground(skinGlass(999));
            skinTabs.setPadding(sdp(4), sdp(4),
                    sdp(4), sdp(4));
            skinTabDetail = skinText("详情", 14.5f,
                    0xFFFFFFFF, true);
            skinTabCircle = skinText("剧评小圈", 14.5f,
                    0xFFA7A5B3, false);
            for (TextView t : new TextView[]{skinTabDetail,
                    skinTabCircle}) {
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, sdp(9), 0, sdp(9));
            }
            skinTabDetail.setBackground(skinAccentGrad(999));
            skinTabDetail.setOnClickListener(
                    v -> showSkinTab(false));
            skinTabCircle.setOnClickListener(
                    v -> showSkinTab(true));
            skinTabs.addView(skinTabDetail,
                    new LinearLayout.LayoutParams(0, -2, 1f));
            skinTabs.addView(skinTabCircle,
                    new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams skinTabsLp =
                    new LinearLayout.LayoutParams(-1, -2);
            skinTabsLp.bottomMargin = sdp(16);
            detail.addView(skinTabs, skinTabsLp);
            skinDetailBox = skinColBox();
            detail.addView(skinDetailBox,
                    new LinearLayout.LayoutParams(-1, -2));
            skinCircleBox = skinColBox();
            skinCircleBox.setVisibility(View.GONE);
            detail.addView(skinCircleBox,
                    new LinearLayout.LayoutParams(-1, -2));
            skinCircleTab = false;
            skinCircleLoaded = false;
            skinCircleLoading = false;
            skinCircleReplyTo = null;
            skinCircleOnlyEp = false;
            skinCircleComments = new java.util.ArrayList<>();
            skinCircleTitle = "";
            skinCircleYear = "";
            // v2.56 boss: 小白条真拖动 (was inside the
            // ScrollView with no touch handler = fake).
            // Header lives outside scroll below; drag
            // resizes the player frame with it.
            String nm = getIntent() == null ? ""
                    : getIntent().getStringExtra("name");
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(sdp(2), sdp(2),
                    sdp(2), sdp(2));
            // v2.27 boss: 详情下半严格按咱们详情抽屉UI:
            // 艺术字片名30/评分单独一行/信息胶囊/简介展开/
            // 演员圆头像 (same sizes as PhoneActivity sheet).
            skinTitle = skinText(nm, 30, 0xFFFFFFFF, true);
            try {
                skinTitle.setTypeface(android.graphics.Typeface
                        .createFromAsset(getAssets(),
                                "fonts/MaShanZheng-subset.ttf"));
            } catch (Throwable ignored3) {}
            skinTitle.setMaxLines(2);
            skinTitle.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            skinTitle.setLineSpacing(0, 1.15f);
            card.addView(skinTitle);
            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.VERTICAL);
            metaRow.setPadding(0, sdp(10), 0, 0);
            metaRow.setMinimumHeight(sdp(92));
            // v2.92 sync: douban/TMDB score chips side by
            // side, same as home detail (was one text line
            // with a star glyph).
            LinearLayout scoreRow = new LinearLayout(this);
            scoreRow.setOrientation(LinearLayout.HORIZONTAL);
            scoreRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout doubanChip = skinScoreChip("豆瓣",
                    0xFF7BE382, 0x3300B51D, 0x6600B51D);
            skinDoubanVal = (TextView) doubanChip.getTag();
            scoreRow.addView(doubanChip);
            LinearLayout tmdbChip = skinScoreChip("TMDB",
                    0xFF7ED6F7, 0x3301B4E4, 0x6601B4E4);
            skinTmdbVal = (TextView) tmdbChip.getTag();
            LinearLayout.LayoutParams tcp =
                    new LinearLayout.LayoutParams(-2, -2);
            tcp.leftMargin = sdp(10);
            scoreRow.addView(tmdbChip, tcp);
            metaRow.addView(scoreRow);
            skinRating = skinDoubanVal;
            // v3.02 sync with home detail: 4K/杜比等原标
            // row between score chips and info capsules.
            skinBadgeWrap = new LinearLayout(this);
            skinBadgeWrap.setOrientation(LinearLayout.VERTICAL);
            skinBadgeWrap.setVisibility(View.GONE);
            metaRow.addView(skinBadgeWrap);
            skinCapsules = new LinearLayout(this);
            skinCapsules.setOrientation(LinearLayout.HORIZONTAL);
            skinCapsules.setGravity(Gravity.CENTER_VERTICAL);
            skinCapsules.setPadding(0, sdp(9), 0, 0);
            metaRow.addView(skinCapsules);
            skinMeta = skinText("", 12.5f, 0xFFCFC9DE, false);
            skinMeta.setPadding(0, sdp(8), 0, 0);
            skinMeta.setMaxLines(2);
            skinMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            metaRow.addView(skinMeta);
            card.addView(metaRow);
            skinContent = skinText(getIntent() == null ? ""
                    : getIntent().getStringExtra("hgContent"),
                    13.5f, 0xFFCFCCD9, false);
            skinContent.setMaxLines(3);
            skinContent.setLineSpacing(0, 1.35f);
            skinContent.setPadding(0, sdp(14), 0, 0);
            skinContent.setOnClickListener(x ->
                    skinContent.setMaxLines(
                            skinContent.getMaxLines() == 3 ? 100 : 3));
            card.addView(skinContent);
            LinearLayout expand = skinIconPill(
                    PhoneActivity.IconView.CHEVRON_DOWN,
                    "展开简介");
            final TextView expandText =
                    (TextView) expand.getChildAt(1);
            LinearLayout.LayoutParams expandLp =
                    new LinearLayout.LayoutParams(-2, -2);
            expandLp.topMargin = sdp(8);
            expand.setOnClickListener(x -> {
                skinContent.performClick();
                expandText.setText(
                        skinContent.getMaxLines() == 3
                                ? "展开简介" : "收起简介");
            });
            card.addView(expand, expandLp);
            skinActorHead = skinIconTitle(
                    PhoneActivity.IconView.PERSON, "演员");
            skinActorHead.setPadding(0, sdp(14), 0, sdp(8));
            skinActorHead.setVisibility(View.GONE);
            skinActor = (TextView) skinActorHead.getChildAt(1);
            card.addView(skinActorHead);
            skinActorRow = new LinearLayout(this);
            skinActorRow.setOrientation(LinearLayout.VERTICAL);
            card.addView(skinActorRow);
            skinDetailBox.addView(card);
            // v2.93 boss: 播放详情线路右侧删换源文字胶囊,
            // 上方收藏/换源大图标等比例缩小 (48->36dp,
            // icon 22->17, radius 18->14) 放线路右侧.
            // Playback already playing: no 立即播放 button.
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout favBtn = new LinearLayout(this);
            favBtn.setOrientation(LinearLayout.HORIZONTAL);
            favBtn.setGravity(Gravity.CENTER);
            favBtn.setBackground(skinGlass(14));
            favBtn.setContentDescription("收藏");
            skinFavIcon = new PhoneActivity.IconView(this,
                    PhoneActivity.IconView.HEART);
            skinFavIcon.setColors(0xFFFF4D7A, 0xFFFFFFFF);
            favBtn.addView(skinFavIcon,
                    new LinearLayout.LayoutParams(
                            sdp(17), sdp(17)));
            favBtn.setOnClickListener(x -> {
                try {
                    Gateway.toggleKeep(skinVod(),
                            getIntent() == null ? ""
                                    : getIntent()
                                            .getStringExtra("key"),
                            "");
                } catch (Throwable ignored) {}
                syncSkinFav();
            });
            actions.addView(favBtn,
                    new LinearLayout.LayoutParams(
                            sdp(36), sdp(36)));
            LinearLayout swapBtn = new LinearLayout(this);
            swapBtn.setOrientation(LinearLayout.HORIZONTAL);
            swapBtn.setGravity(Gravity.CENTER);
            swapBtn.setBackground(skinGlass(14));
            swapBtn.setContentDescription("换源");
            swapBtn.addView(skinIcon(
                    PhoneActivity.IconView.SWAP,
                    0xFFFFFFFF, 17));
            swapBtn.setOnClickListener(x -> {
                if (phonePlayer != null)
                    phonePlayer.openSourceDrawer();
                else
                    com.fongmi.android.tv.utils.Notify
                            .show("播放器还没准备好，稍后再试");
            });
            LinearLayout.LayoutParams swp =
                    new LinearLayout.LayoutParams(
                            sdp(36), sdp(36));
            swp.leftMargin = sdp(8);
            actions.addView(swapBtn, swp);
            // v2.93: actions not added here; moved to
            // lineHead right below (see 线路 row).
            syncSkinFav();
            // v2.81: 剧照/系列/相似推荐 (款一选集上方) shared
            // DetailExtras, same data/sections as home detail.
            skinExtras = new DetailExtras(this, skinU(),
                    posters, skinAccent(), skinAccent2(),
                    new DetailExtras.Host() {
                @Override public void openVod(Cms.Vod vod) {
                    // v3.02 boss: 点演员作品不要直接播放,
                    // 做成点演员作品唤出详情页. Similar/
                    // series share this host, same rule:
                    // open the detail sheet, boss taps
                    // 立即播放 himself. Start chain untouched.
                    openDetailPage(vod);
                }
                @Override public boolean active() {
                    return skinOn && !isFinishing();
                }
            });
            skinExtras.setCastListener((cast, directors) -> {
                if (skinActorRow == null) return;
                skinExtrasCastFilled = true;
                if (skinActorHead != null)
                    skinActorHead.setVisibility(View.VISIBLE);
                skinActorRow.removeAllViews();
                if (!cast.isEmpty())
                    skinActorRow.addView(
                            skinExtras.peopleRow(cast));
                if (!directors.isEmpty()) {
                    LinearLayout dh = skinIconTitle(
                            PhoneActivity.IconView.PERSON,
                            "导演");
                    dh.setPadding(0, sdp(14), 0, 0);
                    skinActorRow.addView(dh);
                    skinActorRow.addView(
                            skinExtras.peopleRow(directors));
                }
            });
            LinearLayout.LayoutParams exLp =
                    new LinearLayout.LayoutParams(-1, -2);
            exLp.topMargin = sdp(20);
            skinDetailBox.addView(skinExtras.stillsBox, exLp);
            LinearLayout.LayoutParams exLp2 =
                    new LinearLayout.LayoutParams(-1, -2);
            exLp2.topMargin = sdp(20);
            skinDetailBox.addView(skinExtras.seriesBox, exLp2);
            LinearLayout.LayoutParams exLp3 =
                    new LinearLayout.LayoutParams(-1, -2);
            exLp3.topMargin = sdp(20);
            skinDetailBox.addView(skinExtras.similarBox, exLp3);
            // v2.93 boss: 线路右侧原换源文字+图标胶囊删掉,
            // 收藏/换源小图标放这里 (换源仍开 PhonePlayer
            // source drawer, 收藏原 toggle 不变).
            LinearLayout lineHead = new LinearLayout(this);
            lineHead.setOrientation(LinearLayout.HORIZONTAL);
            lineHead.setGravity(Gravity.CENTER_VERTICAL);
            lineHead.setPadding(sdp(4), sdp(24), 0, sdp(12));
            LinearLayout lineLabel = skinIconTitle(
                    PhoneActivity.IconView.LINK, "线路");
            lineHead.addView(lineLabel,
                    new LinearLayout.LayoutParams(0, -2, 1f));
            lineHead.addView(actions);
            skinDetailBox.addView(lineHead);
            View flag = byName("flag");
            if (flag != null) {
                flag.setPadding(0, 0, 0, 0);
                skinMove(flag, skinDetailBox,
                        new LinearLayout.LayoutParams(-1, sdp(42)));
            }
            LinearLayout epHead = new LinearLayout(this);
            epHead.setOrientation(LinearLayout.HORIZONTAL);
            epHead.setGravity(Gravity.CENTER_VERTICAL);
            epHead.setPadding(sdp(4), sdp(20), 0, sdp(10));
            LinearLayout epLabel = skinIconTitle(
                    PhoneActivity.IconView.EPISODES, "选集");
            epHead.addView(epLabel,
                    new LinearLayout.LayoutParams(0, -2, 1f));
            // v2.31 boss: 两选集统一抽屉款 (共N集)
            skinEpCount = skinText("", 12.5f, 0xFFA7A5B3, false);
            LinearLayout.LayoutParams cntLp =
                    new LinearLayout.LayoutParams(-2, -2);
            cntLp.rightMargin = sdp(10);
            epHead.addView(skinEpCount, cntLp);
            // v2.28 boss: 可切换文字集数, 也是竖列
            final TextView epToggle = skinText(
                    originalMode ? "封面" : "文字", 12.5f,
                    0xFFFFFFFF, true);
            epToggle.setPadding(sdp(14), sdp(6), sdp(14), sdp(6));
            epToggle.setBackground(skinGlass(999));
            epToggle.setOnClickListener(x -> {
                toggleOriginalMode();
                epToggle.setText(originalMode ? "封面" : "文字");
                styleAllRows();
            });
            epHead.addView(epToggle);
            skinDetailBox.addView(epHead);
            View episode = byName("episode");
            if (episode instanceof androidx.recyclerview.widget
                    .RecyclerView) {
                // v2.29 ROOT CAUSE of v2.28 crash: episode is a
                // leanback HorizontalGridView; its
                // BaseGridView.setLayoutManager checkcasts to
                // leanback GridLayoutManager, so passing a
                // RecyclerView GridLayoutManager threw
                // ClassCastException here, applyPhoneSkin's
                // catch swallowed it AFTER flag was moved into
                // the not-yet-attached overlay, so base
                // findViewById(flag)==null and updateFocus()
                // NPE'd in isVisible. Fix: keep base episode
                // view in the base page (findViewById always
                // resolves), show episodes in our own plain
                // RecyclerView (3-col vertical grid, boss
                // 一排三集竖列) sharing the base adapter, so
                // clicks/selection/playback chain are original.
                androidx.recyclerview.widget.RecyclerView baseEp =
                        (androidx.recyclerview.widget
                                .RecyclerView) episode;
                skinEpRv = new androidx.recyclerview.widget
                        .RecyclerView(this);
                skinEpRv.setLayoutManager(new androidx.recyclerview
                        .widget.GridLayoutManager(this, 3));
                skinEpRv.setNestedScrollingEnabled(false);
                skinEpRv.setItemAnimator(null);
                if (baseEp.getAdapter() != null)
                    skinEpRv.setAdapter(baseEp.getAdapter());
                skinEpRv.addOnChildAttachStateChangeListener(
                        new androidx.recyclerview.widget.RecyclerView
                                .OnChildAttachStateChangeListener() {
                            @Override
                            public void onChildViewAttachedToWindow(
                                    View child) {
                                styleEpisodeItem(child);
                            }
                            @Override
                            public void onChildViewDetachedFromWindow(
                                    View child) {}
                        });
                skinDetailBox.addView(skinEpRv,
                        new LinearLayout.LayoutParams(-1, -2));
            }
            // v2.81: 短评气泡 under episodes (shared)
            if (skinExtras != null) {
                LinearLayout.LayoutParams cmLp =
                        new LinearLayout.LayoutParams(-1, -2);
                cmLp.topMargin = sdp(22);
                skinDetailBox.addView(skinExtras.commentsBox, cmLp);
            }
            scroll.addView(detail);
            FrameLayout detailWrap = new FrameLayout(this);
            skinDetailWrap = detailWrap;
            detailWrap.setElevation(0); // v2.60 boss: 详情页背后重影删掉 (elevation shadow)
            // v2.70 boss: 播放框背景纯黑 -- wrap behind
            // drawer rounded top corners pure black,
            // seamless with black player frame above.
            detailWrap.setBackground(
                    new android.graphics.drawable
                            .GradientDrawable(
                            android.graphics.drawable
                                    .GradientDrawable
                                    .Orientation.TOP_BOTTOM,
                            new int[]{0xFF000000, 0x00000000,
                                    0x00000000})); // v2.76 black corners, transparent bottom
            detailWrap.setPadding(0, 0, 0, 0);
            detailWrap.setFitsSystemWindows(false);
            detailWrap.addView(scroll,
                    new FrameLayout.LayoutParams(-1, -1));
            FrameLayout handleHead = new FrameLayout(this);
            View handle = new View(this);
            handle.setBackground(skinRound(0x80FFFFFF, 999));
            FrameLayout.LayoutParams handleLp =
                    new FrameLayout.LayoutParams(
                            sdp(52), sdp(6),
                            Gravity.TOP
                                    | Gravity.CENTER_HORIZONTAL);
            handleLp.topMargin = sdp(12);
            handleHead.addView(handle, handleLp);
            handleHead.setContentDescription("按住上下拖动详情");
            final float[] dragY = new float[1];
            final int[] dragStartH = new int[1];
            final boolean[] dragMoved = new boolean[1];
            handleHead.setOnTouchListener((v, e) -> {
                int screenH = getResources()
                        .getDisplayMetrics().heightPixels;
                int sw2 = Math.min(getResources()
                        .getDisplayMetrics().widthPixels,
                        screenH);
                int minH = Math.round(sw2 * 0.50f); // v2.67 bigger frame
                int maxH = Math.round(screenH * 0.62f);
                if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                    dragY[0] = e.getRawY();
                    dragStartH[0] = skinHolder.getHeight()
                            - drawerOverlap();
                    dragMoved[0] = false;
                    v.getParent()
                            .requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                    float dy = e.getRawY() - dragY[0];
                    if (Math.abs(dy) > sdp(4))
                        dragMoved[0] = true;
                    int want = Math.max(minH, Math.min(maxH,
                            Math.round(dragStartH[0] + dy)));
                    skinHolderCustomH = want;
                    LinearLayout.LayoutParams hp2 =
                            (LinearLayout.LayoutParams)
                                    skinHolder.getLayoutParams();
                    hp2.height = want + drawerOverlap();
                    skinHolder.setLayoutParams(hp2);
                    smartSig = "";
                    return true;
                }
                if (e.getAction() == android.view.MotionEvent.ACTION_UP
                        || e.getAction()
                                == android.view.MotionEvent.ACTION_CANCEL) {
                    // v2.57 boss corrected: release auto-
                    // restores to default height (animated),
                    // does not stay where dropped.
                    skinHolderCustomH = -1;
                    int def = smartPortraitH(sw2)
                            + drawerOverlap();
                    int from = skinHolder.getHeight();
                    android.animation.ValueAnimator anim =
                            android.animation.ValueAnimator
                                    .ofInt(from, def);
                    anim.setDuration(280);
                    skinRestoring = true;
                    anim.addListener(new android.animation
                            .AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(
                                android.animation.Animator a) {
                            skinRestoring = false;
                        }
                        @Override public void onAnimationCancel(
                                android.animation.Animator a) {
                            skinRestoring = false;
                        }
                    });
                    anim.addUpdateListener(a -> {
                        LinearLayout.LayoutParams hp2 =
                                (LinearLayout.LayoutParams)
                                        skinHolder
                                                .getLayoutParams();
                        hp2.height = (Integer)
                                a.getAnimatedValue();
                        skinHolder.setLayoutParams(hp2);
                    });
                    anim.start();
                    smartSig = "";
                    return true;
                }
                return false;
            });
            detailWrap.addView(handleHead,
                    new FrameLayout.LayoutParams(
                            -1, sdp(40), Gravity.TOP));
            LinearLayout.LayoutParams detailLp =
                    new LinearLayout.LayoutParams(-1, 0, 1f);
            detailLp.topMargin = -drawerOverlap();
            detailLp.bottomMargin = 0; // v2.77 col extends, not drawer
            col.addView(detailWrap, detailLp);
            FrameLayout.LayoutParams colLp =
                    new FrameLayout.LayoutParams(-1, -1);
            colLp.bottomMargin = -sdp(160); // v2.77 like blur layer
            overlay.addView(col, colLp);
            // v2.71: measured-gap filler (drawer bottom
            // colour), patrol-sized, hidden at zero gap.
            View bottomFiller = new View(this);
            bottomFiller.setBackgroundColor(0xFF14101E);
            bottomFiller.setVisibility(View.GONE);
            bottomFiller.setClickable(false);
            bottomFiller.setFocusable(false);
            skinBottomFiller = bottomFiller;
            overlay.addView(bottomFiller,
                    new FrameLayout.LayoutParams(-1, 0,
                            Gravity.BOTTOM));
            // v2.24 boss: 播放界面还是那样/字太小. Base detail
            // page is now fully hidden; lower half is entirely
            // our self-built big-type glass detail. Only the
            // base video/flag/episode views live in the skin,
            // so adapter clicks (line/episode) are the original
            // ones -- playback chain untouched.
            try {
                View content = findViewById(android.R.id.content);
                if (content instanceof ViewGroup
                        && ((ViewGroup) content).getChildCount() > 0)
                    ((ViewGroup) content).getChildAt(0)
                            .setVisibility(View.INVISIBLE);
            } catch (Throwable ignored2) {}
            ViewGroup decor = (ViewGroup) getWindow().getDecorView();
            decor.addView(overlay,
                    new FrameLayout.LayoutParams(-1, -1));
            skinOverlay = overlay;
            skinOn = true;
            showPreviewPoster(true); // v2.45 never black frame
            ensureSkinBackCallback();
            skinLandscape = false;
            refreshSkinMeta(0);
            if (skinExtras != null && getIntent() != null)
                skinExtras.load(
                        getIntent().getStringExtra("name"),
                        getIntent().getStringExtra("hgYear"),
                        "",
                        getIntent().getStringExtra("key"));
        } catch (Throwable ignored) {
            // v2.29: never leave base views trapped in a
            // detached overlay (v2.28 crash chain). Restore
            // every moved view to the base page.
            try {
                skinRestore(byName("video"));
                skinRestore(byName("flag"));
                skinRestore(byName("episode"));
                if (skinOverlay != null
                        && skinOverlay.getParent() instanceof ViewGroup)
                    ((ViewGroup) skinOverlay.getParent())
                            .removeView(skinOverlay);
                View content = findViewById(android.R.id.content);
                if (content instanceof ViewGroup
                        && ((ViewGroup) content).getChildCount() > 0)
                    ((ViewGroup) content).getChildAt(0)
                            .setVisibility(View.VISIBLE);
            } catch (Throwable ignored2) {}
            skinOn = false;
            skinOverlay = null;
            skinEpRv = null;
        }
    }

    private String baseText(String n) {
        View v = byName(n);
        return v instanceof TextView
                ? String.valueOf(((TextView) v).getText()).trim() : "";
    }

    private void refreshSkinMeta(int tries) {
        if (!skinOn || tries > 30) return;
        try {
            String nm = baseText("name");
            if (!nm.isEmpty()) skinTitle.setText(nm);
            java.util.List<String> caps = new java.util.ArrayList<>();
            // v2.46: drawer detail extras fill frame one;
            // base detail replaces when it lands.
            String[] capExtra = {"hgYear", "hgType",
                    "hgArea", "hgRemarks"};
            String[] capNames = {"year", "type", "area", "remark"};
            for (int ci = 0; ci < capNames.length; ci++) {
                String n = capNames[ci];
                String t = baseText(n);
                if (t.isEmpty() && getIntent() != null) {
                    String ex = getIntent()
                            .getStringExtra(capExtra[ci]);
                    if (ex != null) t = ex.trim();
                }
                // v2.32 boss: 年份栏后面空胶囊 -- remark
                // carried invisible chars only. Require
                // visible content.
                String vis = t.replaceAll(
                        "[\\p{C}\\s]+", "");
                if (!vis.isEmpty() && t.length() <= 16)
                    caps.add(t);
            }
            // v3.02 original-style spec badges, same
            // detection as home detail; hay from title /
            // remark / type (intent first, base detail
            // replaces when it lands). Source text only.
            StringBuilder hay = new StringBuilder();
            for (String bn : new String[]{"name", "remark",
                    "type"}) {
                String bt = baseText(bn);
                if (!bt.isEmpty()) hay.append(' ').append(bt);
            }
            if (getIntent() != null) {
                for (String ex : new String[]{"name",
                        "hgRemarks", "hgType"}) {
                    String ev = getIntent().getStringExtra(ex);
                    if (ev != null && !ev.isEmpty())
                        hay.append(' ').append(ev);
                }
            }
            // v3.03 boss: 播放详情与首页详情同步含原标.
            // Gap: home specHay also scans playFrom +
            // episode FILE names (1080p/Atmos/HDR live
            // there), playback only scanned name/remark/
            // type -- badges showed at home, vanished in
            // playback. Same hay now: current episode +
            // first episode names (spec repeats per file).
            refreshCurrentEpisodeFromBase();
            if (currentEpisode != null
                    && !currentEpisode.isEmpty())
                hay.append(' ').append(currentEpisode);
            try {
                java.util.List<String> epNames =
                        episodeNames();
                for (int i = 0; i < epNames.size()
                        && i < 12; i++)
                    hay.append(' ').append(epNames.get(i));
            } catch (Throwable ignored) {}
            java.util.List<PhoneActivity.SpecBadge> badges =
                    PhoneActivity.specBadges(hay.toString());
            String badgeSig = "";
            for (PhoneActivity.SpecBadge b : badges)
                badgeSig += b.key() + ";";
            if (skinBadgeWrap != null
                    && !badgeSig.equals(skinBadgeSig)) {
                skinBadgeSig = badgeSig;
                skinBadgeWrap.removeAllViews();
                if (badges.isEmpty()) {
                    skinBadgeWrap.setVisibility(View.GONE);
                } else {
                    int maxW = getResources()
                            .getDisplayMetrics().widthPixels
                            - sdp(48);
                    LinearLayout rows = PhoneActivity
                            .specBadgeRows(this, skinU(),
                                    badges,
                                    Math.max(sdp(200), maxW));
                    LinearLayout.LayoutParams brLp =
                            new LinearLayout.LayoutParams(-1, -2);
                    brLp.topMargin = sdp(10);
                    skinBadgeWrap.addView(rows, brLp);
                    skinBadgeWrap.setVisibility(View.VISIBLE);
                }
            }
            if (!badges.isEmpty())
                caps.removeIf(c -> c.length() <= 14
                        && !PhoneActivity.specBadges(c)
                                .isEmpty());
            else {
                // home detail shows a quality capsule
                // when no badge; playback now matches
                // (same token, same position).
                String q = PhoneActivity.qualityOfText(
                        hay.toString());
                if (!q.isEmpty() && !caps.contains(q))
                    caps.add(Math.min(3, caps.size()), q);
            }
            String sig = caps.toString();
            if (skinCapsules != null && !sig.equals(skinCapsuleSig)) {
                skinCapsuleSig = sig;
                skinCapsules.removeAllViews();
                skinCapsules.setOrientation(
                        LinearLayout.VERTICAL);
                LinearLayout capRow = null;
                int capUsed = 0;
                int capMax = Math.max(sdp(200),
                        getResources().getDisplayMetrics()
                                .widthPixels - sdp(48));
                for (String cap : caps) {
                    TextView pill = skinText(cap, 12.5f,
                            0xFFCFC9DE, false);
                    pill.setSingleLine(true);
                    pill.setEllipsize(
                            android.text.TextUtils.TruncateAt.END);
                    pill.setPadding(sdp(9), sdp(3), sdp(9), sdp(3));
                    pill.setBackground(skinGlass(7));
                    pill.measure(View.MeasureSpec.UNSPECIFIED,
                            View.MeasureSpec.UNSPECIFIED);
                    int cw = pill.getMeasuredWidth() + sdp(8);
                    if (capRow == null
                            || (capUsed + cw > capMax
                                && capRow.getChildCount() > 0)) {
                        capRow = new LinearLayout(this);
                        capRow.setOrientation(
                                LinearLayout.HORIZONTAL);
                        LinearLayout.LayoutParams rp =
                                new LinearLayout.LayoutParams(
                                        -2, -2);
                        if (skinCapsules.getChildCount() > 0)
                            rp.topMargin = sdp(7);
                        skinCapsules.addView(capRow, rp);
                        capUsed = 0;
                    }
                    LinearLayout.LayoutParams pp =
                            new LinearLayout.LayoutParams(-2, -2);
                    pp.rightMargin = sdp(8);
                    capRow.addView(pill, pp);
                    capUsed += cw;
                }
            }
            StringBuilder m = new StringBuilder();
            String act0 = baseText("actor");
            if (act0.isEmpty() && getIntent() != null) {
                String ex = getIntent().getStringExtra("hgActor");
                if (ex != null) act0 = ex.trim();
            }
            if (!act0.isEmpty()) m.append("主演：").append(act0);
            String dir0 = baseText("director");
            if (dir0.isEmpty() && getIntent() != null) {
                String ex = getIntent()
                        .getStringExtra("hgDirector");
                if (ex != null) dir0 = ex.trim();
            }
            if (!dir0.isEmpty()) {
                if (m.length() > 0) m.append("\n");
                m.append("导演：").append(dir0);
            }
            if (m.length() > 0) skinMeta.setText(m.toString());
            String c = baseText("content");
            if (!c.isEmpty()) skinContent.setText(c.replaceFirst(
                    "^(简介)[:：]\\s*", ""));
            String a = baseText("actor");
            if (a.isEmpty() && getIntent() != null) {
                String ex = getIntent().getStringExtra("hgActor");
                if (ex != null) a = ex.trim();
            }
            if (!a.isEmpty()) {
                String clean = a.replaceFirst(
                        "^(演员|主演)[:：]\\s*", "");
                if (skinActorHead != null)
                    skinActorHead.setVisibility(View.VISIBLE);
                if (skinActorRow != null && skinExtras != null
                        && !skinExtrasCastFilled
                        && skinActorRow.getChildCount() == 0) {
                    // v2.81: shared clickable people row;
                    // TMDB cast (avatars/ids) replaces it
                    // when extras land.
                    java.util.List<TmdbArt.Cast> people =
                            new java.util.ArrayList<>();
                    for (String one : clean.split(
                            "[/、,，;；\\s]+")) {
                        if (one == null
                                || one.trim().isEmpty()
                                || people.size() >= 12)
                            continue;
                        TmdbArt.Cast pc = new TmdbArt.Cast();
                        pc.name = one.trim();
                        pc.role = "演员";
                        people.add(pc);
                    }
                    if (!people.isEmpty())
                        skinActorRow.addView(
                                skinExtras.peopleRow(people));
                }
            }
            if (tries == 0 && skinRating != null) {
                final String title0 = getIntent() == null ? ""
                        : getIntent().getStringExtra("name");
                final String year0 = getIntent() == null ? ""
                        : getIntent().getStringExtra("hgYear");
                new Thread(() -> {
                    try {
                        DoubanArt.Info info = DoubanArt.fetchInfo(
                                title0 == null ? "" : title0,
                                year0 == null ? "" : year0);
                        final String r = info == null ? ""
                                : info.rating;
                        String tmdbR = "";
                        try {
                            Store store = new Store(
                                    HgVideoActivity.this);
                            String key = TmdbArt.effectiveKey(
                                    store.tmdbKey());
                            if (!key.isEmpty()) {
                                TmdbArt.Meta meta =
                                        TmdbArt.fetchMetaLite(key,
                                                title0 == null ? ""
                                                        : title0,
                                                year0 == null ? ""
                                                        : year0);
                                if (meta != null)
                                    tmdbR = meta.rating;
                            }
                        } catch (Throwable ignored) {}
                        final String tr = tmdbR;
                        main.post(() -> {
                            if (skinDoubanVal != null)
                                skinDoubanVal.setText(r == null
                                        || r.trim().isEmpty()
                                        ? "暂无评分" : r.trim());
                            if (skinTmdbVal != null)
                                skinTmdbVal.setText(tr == null
                                        || tr.trim().isEmpty()
                                        ? "暂无评分" : tr.trim());
                        });
                    } catch (Throwable ignored) {}
                }, "hg-skin-rating").start();
            }
        } catch (Throwable ignored) {}
        main.postDelayed(() -> refreshSkinMeta(tries + 1), 1000);
    }

    /** v2.21 phone skin rows: glass capsules, selected =
     *  theme accent gradient + white text (never TV yellow);
     *  episode cards larger, rounded, accent ring when current. */
    /** v2.30 boss: 打开详情集数显示缺失/不全. Root: skin
     *  grid copied the base adapter once at skin-apply time;
     *  detail/episodes load async, so adapter was null or
     *  swapped later and the grid stayed empty/partial.
     *  Sync adapter + explicit full height every tick. */
    private void syncSkinEpisodes() {
        try {
            if (skinEpRv == null) return;
            View ep = byName("episode");
            if (ep instanceof androidx.recyclerview.widget
                    .RecyclerView) {
                androidx.recyclerview.widget.RecyclerView.Adapter ad =
                        ((androidx.recyclerview.widget.RecyclerView)
                                ep).getAdapter();
                if (ad != null && skinEpRv.getAdapter() != ad)
                    skinEpRv.setAdapter(ad);
            }
            androidx.recyclerview.widget.RecyclerView.Adapter ad =
                    skinEpRv.getAdapter();
            int count = ad == null ? 0 : ad.getItemCount();
            if (count > 0) {
                int rows = (count + 2) / 3;
                int cellH = originalMode ? sdp(60) : sdp(146);
                int want = rows * cellH;
                ViewGroup.LayoutParams lp =
                        skinEpRv.getLayoutParams();
                if (lp != null && lp.height != want) {
                    lp.height = want;
                    skinEpRv.setLayoutParams(lp);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** v2.73 boss: 点线路不切换视频, 点集数才切换.
     *  Select line only: activated flags + episode list
     *  swap via base setEpisodeAdapter, NO seamless /
     *  setEpisodeActivated / onRefresh, so current video
     *  keeps playing. No setSelectedPosition / adapter
     *  notify on the flag row either -- that scrolled
     *  the row back (线路回跳); chip backgrounds are
     *  updated in place by clearing style sigs. */
    private void selectFlagNoPlay(int pos) {
        try {
            if (pos < 0) return;
            java.lang.reflect.Field ff = VideoActivity.class
                    .getDeclaredField("mFlagAdapter");
            ff.setAccessible(true);
            Object adapter = ff.get(this);
            int size = (Integer) adapter.getClass()
                    .getMethod("size").invoke(adapter);
            if (pos >= size) return;
            Object clicked = adapter.getClass()
                    .getMethod("get", int.class)
                    .invoke(adapter, pos);
            java.lang.reflect.Field act = clicked.getClass()
                    .getDeclaredField("activated");
            act.setAccessible(true);
            for (int i = 0; i < size; i++) {
                Object f = adapter.getClass()
                        .getMethod("get", int.class)
                        .invoke(adapter, i);
                act.setBoolean(f, i == pos);
            }
            java.util.List<?> eps = (java.util.List<?>)
                    clicked.getClass()
                            .getMethod("getEpisodes")
                            .invoke(clicked);
            java.lang.reflect.Method sea = VideoActivity.class
                    .getDeclaredMethod("setEpisodeAdapter",
                            java.util.List.class);
            sea.setAccessible(true);
            sea.invoke(this, eps);
            try {
                java.lang.reflect.Method qv = VideoActivity.class
                        .getDeclaredMethod("setQualityVisible",
                                boolean.class);
                qv.setAccessible(true);
                qv.invoke(this, false);
            } catch (Throwable ignored) {}
            // repaint chips in place, no row scroll/notify
            View flag = byName("flag");
            if (flag instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) flag;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (c instanceof TextView) {
                        int p = flag instanceof
                                androidx.recyclerview.widget
                                        .RecyclerView
                                ? ((androidx.recyclerview.widget
                                        .RecyclerView) flag)
                                        .getChildAdapterPosition(c)
                                : i;
                        ((TextView) c).setActivated(p == pos);
                        c.setTag(null);
                    }
                }
            }
            styleSkinRows();
            syncSkinEpisodes();
        } catch (Throwable ignored) {}
    }

    private void styleSkinRows() {
        try {
            View flag = byName("flag");
            if (flag instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) flag;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (!(c instanceof TextView)) continue;
                    TextView t = (TextView) c;
                    // v2.73 boss: 点线路不切换视频, 点集数
                    // 才切换. Base flag click ->
                    // setFlagActivated -> seamless ->
                    // setEpisodeActivated -> onRefresh plays
                    // immediately. Replace chip click with
                    // select-only (line + episode list swap,
                    // no play); episode click keeps the
                    // original base chain and plays then.
                    // v2.74 boss: 线路点一下. Resolve the
                    // position at click time, not style
                    // time: a recycled/rebound chip kept
                    // the captured pos, so one tap could
                    // select the wrong line (or none).
                    // One tap = select that line only,
                    // episode list swaps, video keeps
                    // playing (v2.73 rule unchanged).
                    final int idx = i;
                    // v2.75 boss: 线路还是点两次. Root in
                    // base adapter_flag.xml:
                    // focusableInTouchMode=true -- first
                    // tap only takes TV focus, second tap
                    // is the click. Touch UI: not
                    // focusable, one tap = click.
                    t.setFocusable(false);
                    t.setFocusableInTouchMode(false);
                    t.setClickable(true);
                    t.setOnClickListener(v -> {
                        int pos = idx;
                        if (flag instanceof
                                androidx.recyclerview.widget
                                        .RecyclerView) {
                            int p2 = ((androidx.recyclerview
                                    .widget.RecyclerView) flag)
                                    .getChildAdapterPosition(v);
                            if (p2 >= 0) pos = p2;
                        }
                        selectFlagNoPlay(pos);
                    });
                    boolean sel = t.isActivated() || t.isSelected();
                    // v2.73 boss: 线路回跳大小变. Tick
                    // restyle re-set text size/padding every
                    // 400ms and base rebind reset them, so
                    // chips visibly changed size; fixed
                    // height + single line + style only on
                    // change (tag sig) keeps size stable.
                    String sig = sel + "|" + t.getText();
                    if (sig.equals(t.getTag())) continue;
                    t.setTag(sig);
                    t.setSingleLine(true);
                    t.setIncludeFontPadding(false);
                    t.setTextSize(android.util.TypedValue
                            .COMPLEX_UNIT_PX, 13.5f * skinU());
                    t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    t.setTextColor(sel ? 0xFFFFFFFF : 0xFFE8E4F2);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(sdp(16), 0, sdp(16), 0);
                    ViewGroup.LayoutParams clp =
                            t.getLayoutParams();
                    if (clp != null && clp.height != sdp(34)) {
                        clp.height = sdp(34);
                        t.setLayoutParams(clp);
                    }
                    t.setBackground(sel ? skinAccentGrad(999)
                            : skinGlass(999));
                }
            }
            View ep = skinEpRv != null ? skinEpRv
                    : byName("episode");
            if (ep instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) ep;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (!(c instanceof TextView)) continue;
                    TextView t = (TextView) c;
                    ViewGroup.LayoutParams lp = t.getLayoutParams();
                    if (lp != null) {
                        // v2.29: 3-col grid cell; cover tall,
                        // text mode short, both full cell width
                        lp.width = -1;
                        lp.height = originalMode
                                ? sdp(48) : sdp(138);
                        if (lp instanceof ViewGroup
                                .MarginLayoutParams) {
                            ViewGroup.MarginLayoutParams mlp =
                                    (ViewGroup.MarginLayoutParams) lp;
                            mlp.setMargins(sdp(4), sdp(4),
                                    sdp(4), sdp(4));
                        }
                        t.setLayoutParams(lp);
                    }
                    // v2.30 boss: 正在播放集封面透明. Root:
                    // selected bg overwritten solid every tick.
                    t.setTextColor(0xFFFFFFFF);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** v2.23 boss: 点全屏到TV横屏, 返回才到咱们UI. Fullscreen
     *  now stays inside our skin: rotate landscape, holder fills
     *  the screen, detail scroll hides, our glass button exits.
     *  Base views are never restored to the TV page. */

    // ---------- v2.64 boss: 自研播放界面 ----------
    // v2.65 boss: 自研后还有黑边. Deep-dig: v2.64 geometry
    // lived only in TextureView.setTransform + a sig cache.
    // That is fragile three ways: (a) smart portrait was
    // FIT inside a frame whose height is clamped / drag-
    // resized / computed from a possibly stale aspect, so
    // any mismatch letterboxes; baked-in bars in a 16:9
    // stream also survive FIT untouched. (b) the player
    // itself may rewrite the TextureView transform when
    // video size / rotation lands, and the sig cache then
    // saw "nothing changed" and never re-applied -- the
    // same stale-cache trap as v2.59. (c) the hidden base
    // PlayerView / black container backgrounds show
    // through any gap as black bars. v2.65: geometry is
    // the TextureView's own layout size + translation
    // (cover-crop by parent clipping), smart fills in
    // BOTH orientations, transform forced identity and
    // read back every patrol tick, base exo kept
    // INVISIBLE every tick, container clips to the
    // rounded outline. Layout geometry cannot be reset
    // by setScale / resizeMode / player transform.
    // Boss approved full self-research. The base start chain
    // (Players.start / parse / decode / episodes / source
    // switch) is untouched -- 能播第一. What changes is only
    // the rendering surface: instead of fighting the base
    // PlayerView (its resizeMode is reset by setScale on
    // every play start, black bars survived v2.55-v2.59),
    // the ExoPlayer video output is moved to OUR
    // TextureView. Bytecode-verified: PlayerView.setPlayer
    // is called exactly once (Players.init in initView), so
    // nothing steals the output back during play; a new
    // player instance (decode re-init) is detected by
    // identity in the patrol and re-attached. We own the
    // transform (适配/智能铺满/填充/拉伸), rounded-corner
    // clip and frame geometry -- no base black bars.
    // SubtitleView is reparented above our texture so
    // embedded subtitles keep rendering. Any attach
    // failure falls back to the base PlayerView path.
    private android.view.TextureView selfTex;
    private FrameLayout selfWrap; // v2.68 overflow-safe parent
    private boolean skinInsetsSet; // v2.70 insets consumed
    private Object selfPlayerRef;
    private boolean selfTexReady = false, selfFailed = false;
    private View selfSubtitle;
    private int selfBufW = 0, selfBufH = 0;
    private String selfTxSig = "";
    private boolean selfOutlineSet = false;
    private int selfFailTicks = 0; // v2.66 retry, never dead
    // v3.02 boss: 大文件高帧率播放优化. Cached reflection
    // (patrol runs every 400ms; getDeclaredField/getMethod
    // each tick was pure main-thread waste during HFR play)
    // + display refresh-rate matching to the video fps.
    private java.lang.reflect.Field texFieldCache;
    private java.lang.reflect.Method videoSizeCache;
    private java.lang.reflect.Method videoFormatCache;
    private int appliedDisplayModeId = -1;
    private float appliedFps = 0f;

    private Object exoPlayerObj() {
        try {
            View exo = byName("exo");
            return exo == null ? null : exo.getClass()
                    .getMethod("getPlayer").invoke(exo);
        } catch (Throwable t) { return null; }
    }

    private View findSubtitle(View v) {
        if (v == null) return null;
        if (v.getClass().getName().contains("SubtitleView"))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findSubtitle(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private void hideBaseTexture(View v) {
        try {
            if (v == null || v == selfTex) return;
            if (v instanceof android.view.TextureView
                    || v instanceof android.view.SurfaceView) {
                if (v.getVisibility() != View.GONE)
                    v.setVisibility(View.GONE);
                return;
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++)
                    hideBaseTexture(g.getChildAt(i));
            }
        } catch (Throwable ignored) {}
    }

    private void ensureSelfPlayer() {
        if (!skinOn) return;
        // v2.66 boss: 黑边还是有. One transient exception
        // used to set selfFailed forever, silently leaving
        // the base PlayerView FIT picture (black bars) for
        // the whole session. Retry every ~2s instead.
        if (selfFailed && ++selfFailTicks < 5) return;
        selfFailed = false; selfFailTicks = 0;
        try {
            View video = byName("video");
            if (!(video instanceof ViewGroup)) return;
            // v2.66: our texture lives in OUR holder, not
            // the base video FrameLayout -- no base
            // padding/margin/aspect container can shrink
            // or offset it. Holder is RelativeLayout,
            // portrait height = frame + drawer overlap.
            ViewGroup vg = skinHolder != null
                    ? skinHolder : (ViewGroup) video;
            // v2.68 boss: 竖横屏画面偏移右侧空. Root:
            // holder is RelativeLayout, which caps an
            // oversized exact-width child at parent width
            // during measure; our cover texture (tw>w)
            // was measured only w wide, then negative
            // centring translation pushed it left and
            // left the right side empty (worse after
            // v2.67 taller portrait frame = bigger tw).
            // FrameLayout measures exact size uncapped,
            // so texture now lives in our FrameLayout
            // wrap filling the holder; cover geometry
            // and centring translation work as intended.
            if (selfWrap == null) {
                selfWrap = new FrameLayout(this);
                selfWrap.setBackgroundColor(0x00000000);
            }
            if (selfWrap.getParent() != vg) {
                if (selfWrap.getParent() instanceof ViewGroup)
                    ((ViewGroup) selfWrap.getParent())
                            .removeView(selfWrap);
                vg.addView(selfWrap,
                        Math.min(1, vg.getChildCount()),
                        convertLp(vg, new ViewGroup
                                .LayoutParams(-1, -1)));
            } else {
                ViewGroup.LayoutParams wlp =
                        selfWrap.getLayoutParams();
                if (wlp == null || wlp.width != -1
                        || wlp.height != -1)
                    selfWrap.setLayoutParams(convertLp(vg,
                            new ViewGroup.LayoutParams(-1, -1)));
            }
            ViewGroup texParent = selfWrap;
            if (selfTex == null) {
                selfTex = new android.view.TextureView(this);
                selfTex.setOpaque(true);
                selfTex.setClipToOutline(true);
                selfTex.setOutlineProvider(
                        new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View v,
                            android.graphics.Outline o) {
                        float r = skinLandscape ? 0 : sdp(30);
                        android.graphics.Path path =
                                new android.graphics.Path();
                        path.addRoundRect(new android.graphics
                                .RectF(0, -r, v.getWidth(),
                                v.getHeight()), r, r,
                                android.graphics.Path
                                        .Direction.CW);
                        o.setConvexPath(path);
                    }
                });
                selfTex.setSurfaceTextureListener(
                        new android.view.TextureView
                                .SurfaceTextureListener() {
                    @Override public void onSurfaceTextureAvailable(
                            android.graphics.SurfaceTexture st,
                            int w, int h) {
                        selfTexReady = true;
                        selfPlayerRef = null; // force re-attach
                        selfTxSig = ""; // v2.65 re-apply geometry
                    }
                    @Override public void onSurfaceTextureSizeChanged(
                            android.graphics.SurfaceTexture st,
                            int w, int h) { selfTxSig = ""; }
                    @Override public boolean onSurfaceTextureDestroyed(
                            android.graphics.SurfaceTexture st) {
                        selfTexReady = false;
                        selfPlayerRef = null;
                        selfTxSig = "";
                        return true;
                    }
                    @Override public void onSurfaceTextureUpdated(
                            android.graphics.SurfaceTexture st) {}
                });
                texParent.addView(selfTex,
                        new FrameLayout.LayoutParams(-1, -1));
            }
            if (selfTex.getParent() != texParent) {
                if (selfTex.getParent() instanceof ViewGroup)
                    ((ViewGroup) selfTex.getParent())
                            .removeView(selfTex);
                texParent.addView(selfTex,
                        new FrameLayout.LayoutParams(-1, -1));
                selfTxSig = "";
            }
            // subtitles above our texture, below controls
            if (selfSubtitle == null)
                selfSubtitle = findSubtitle(byName("exo"));
            if (selfSubtitle != null
                    && selfSubtitle.getParent() != vg) {
                if (selfSubtitle.getParent() instanceof ViewGroup)
                    ((ViewGroup) selfSubtitle.getParent())
                            .removeView(selfSubtitle);
                vg.addView(selfSubtitle, convertLp(vg,
                        new ViewGroup.LayoutParams(-1, -1)));
            }
            if (phonePlayer != null
                    && phonePlayer.getParent() == vg)
                phonePlayer.bringToFront();
            // v2.65: oversized cover-crop texture is cropped
            // by the container; container itself clips to
            // the bottom-rounded outline (portrait) so the
            // crop corners reveal the drawer, never black.
            // portrait: wrap clips cover overflow to
            // frame; landscape: un-clipped so full-
            // display geometry covers inset strips
            // v2.70 boss: 播放框背景纯黑 both orientations.
            selfWrap.setBackgroundColor(0xFF000000);
            selfWrap.setClipToOutline(!skinLandscape);
            selfWrap.setClipChildren(!skinLandscape);
            selfWrap.setClipToPadding(!skinLandscape);
            selfWrap.setPadding(0, 0, 0, 0);
            vg.setClipChildren(!skinLandscape);
            vg.setClipToPadding(!skinLandscape);
            if (!selfOutlineSet) {
                selfOutlineSet = true;
                selfWrap.setOutlineProvider(
                        new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View v,
                            android.graphics.Outline o) {
                        float r = skinLandscape ? 0 : sdp(30);
                        android.graphics.Path path =
                                new android.graphics.Path();
                        path.addRoundRect(new android.graphics
                                .RectF(0, -r, v.getWidth(),
                                v.getHeight()), r, r,
                                android.graphics.Path
                                        .Direction.CW);
                        o.setConvexPath(path);
                    }
                });
            }
            // v2.66 root hunt, bytecode-verified in the
            // shipped media3: (a) setVideoTextureView
            // REPLACES our SurfaceTextureListener with the
            // player's, so selfTexReady went stale after
            // first attach; use isAvailable() live.
            // (b) PlayerView.setPlayer re-points output to
            // ITS TextureView (AspectRatioFrameLayout FIT
            // = black bars) whenever the base re-inits /
            // switches decode, and our identity check
            // (player != selfPlayerRef) never noticed
            // because the player object is the same.
            // Read the player's private textureView field
            // every tick; re-attach only when it is not
            // ours (no flicker when already ours).
            Object player = exoPlayerObj();
            if (player != null && selfTex.isAvailable()) {
                Object curTex = null;
                try {
                    if (texFieldCache == null) {
                        texFieldCache = player.getClass()
                                .getDeclaredField("textureView");
                        texFieldCache.setAccessible(true);
                    }
                    curTex = texFieldCache.get(player);
                } catch (Throwable ignored) {}
                if (curTex != selfTex) {
                    player.getClass().getMethod(
                            "setVideoTextureView",
                            android.view.TextureView.class)
                            .invoke(player, selfTex);
                    selfTxSig = "";
                    selfBufW = 0; selfBufH = 0;
                }
                selfPlayerRef = player;
            }
            // v2.66: base PlayerView + its inner texture
            // stay hidden every tick; inner texture GONE
            // so it can never show a FIT picture or black
            // surface through any gap.
            if (selfPlayerRef != null) {
                View exo = byName("exo");
                if (exo != null) {
                    if (exo.getVisibility() != View.INVISIBLE)
                        exo.setVisibility(View.INVISIBLE);
                    hideBaseTexture(exo);
                }
            }
            // v2.66: extend into display cutout (landscape
            // notch side bar is black otherwise)
            try {
                android.view.Window w = getWindow();
                android.view.WindowManager.LayoutParams a =
                        w.getAttributes();
                if (a.layoutInDisplayCutoutMode != 1) {
                    a.layoutInDisplayCutoutMode = 1;
                    w.setAttributes(a);
                }
            } catch (Throwable ignored) {}
            selfTransform();
        } catch (Throwable t) {
            // fallback: base PlayerView path, still playable
            selfFailed = true;
            try {
                if (selfTex != null)
                    selfTex.setVisibility(View.GONE);
                View exo = byName("exo");
                if (exo != null) exo.setVisibility(View.VISIBLE);
            } catch (Throwable ignored) {}
        }
    }

    /** Our own picture geometry (v2.65 layout-based):
     *  5智能铺满 = cover-fill in BOTH orientations
     *  (portrait frame already hugs the aspect, so crop
     *  is near zero for clean streams; baked-in bars /
     *  clamp / drag-height mismatch are cropped away,
     *  bottom-anchored so subtitles survive),
     *  0适配 fit centred, 4填充 cover, 3拉伸 exact.
     *  Geometry is the TextureView layout size +
     *  translation, cropped by the container clip --
     *  not setTransform, which the player can rewrite
     *  on video-size/rotation changes. Every patrol
     *  tick reads the actual size/translation/transform
     *  back and re-applies on any drift (no stale sig). */
    /** v3.02 大文件高帧率: match the panel refresh rate
     *  to the video frame rate (60fps -> 120Hz, 48 -> 96/
     *  144, 50 -> 100, 24/30 -> 120) so HFR frames land
     *  evenly instead of juddering on a mismatched panel
     *  rate. Same-resolution modes only; applied once per
     *  fps change, never per tick. No mode match = leave
     *  the panel exactly as it was. */
    private void matchRefreshRate(Object player, int vw,
                                  int vh) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 23) return;
            if (videoFormatCache == null)
                videoFormatCache = player.getClass()
                        .getMethod("getVideoFormat");
            Object fmt = videoFormatCache.invoke(player);
            if (fmt == null) return;
            float fps = fmt.getClass().getField("frameRate")
                    .getFloat(fmt);
            if (fps < 20f || fps > 240f) return;
            if (Math.abs(fps - appliedFps) < 0.6f
                    && appliedDisplayModeId > 0) return;
            android.view.Display display = getWindowManager()
                    .getDefaultDisplay();
            android.view.Display.Mode cur = display.getMode();
            android.view.Display.Mode best = null;
            for (android.view.Display.Mode m
                    : display.getSupportedModes()) {
                if (m.getPhysicalWidth() != cur.getPhysicalWidth()
                        || m.getPhysicalHeight()
                                != cur.getPhysicalHeight())
                    continue;
                float r = m.getRefreshRate();
                float mult = r / fps;
                // refresh must be (near) an integer multiple
                // of the frame rate for even frame pacing
                if (Math.abs(mult - Math.round(mult)) > 0.03f
                        || Math.round(mult) < 1) continue;
                if (best == null
                        || r > best.getRefreshRate())
                    best = m;
            }
            appliedFps = fps;
            if (best == null
                    || best.getModeId() == cur.getModeId()
                    || best.getModeId() == appliedDisplayModeId)
                return;
            android.view.Window w = getWindow();
            android.view.WindowManager.LayoutParams a =
                    w.getAttributes();
            a.preferredDisplayModeId = best.getModeId();
            try { // API30+ field, reflection for safety
                java.lang.reflect.Field prf = a.getClass()
                        .getField("preferredRefreshRate");
                prf.setFloat(a, best.getRefreshRate());
            } catch (Throwable ignored) {}
            w.setAttributes(a);
            appliedDisplayModeId = best.getModeId();
        } catch (Throwable ignored) {}
    }

    private void selfTransform() {
        try {
            if (selfTex == null) return;
            View parent = selfTex.getParent() instanceof View
                    ? (View) selfTex.getParent() : null;
            int w = parent != null ? parent.getWidth()
                    : selfTex.getWidth();
            int h = parent != null ? parent.getHeight()
                    : selfTex.getHeight();
            boolean inPip = android.os.Build.VERSION.SDK_INT
                    >= 26 && isInPictureInPictureMode();
            // v2.66: texture parent is the holder; portrait
            // frame height excludes drawer-overlap zone
            // v2.71: PiP has no drawer -- no deduction,
            // picture must fill the whole small window.
            if ((parent == skinHolder || parent == selfWrap)
                    && !skinLandscape && !inPip)
                h = Math.max(1, h - drawerOverlap());
            if (w <= 0 || h <= 0) return;
            // v2.67 boss: 横屏智能铺满还有黑边. Cover
            // filled the HOLDER, but if the holder is
            // inset (cutout/system bars/base padding)
            // the strip outside it stayed black and
            // holder clipping hid any overflow. Target
            // the real display size in landscape and
            // offset by the holder's window position;
            // restoreSkinFrame un-clips ancestors in
            // landscape so the picture can cover it.
            int ox = 0, oy = 0;
            if (skinLandscape && parent != null) {
                android.util.DisplayMetrics dm =
                        getResources().getDisplayMetrics();
                w = Math.max(w, Math.max(dm.widthPixels,
                        dm.heightPixels));
                h = Math.max(h, Math.min(dm.widthPixels,
                        dm.heightPixels));
                int[] loc = new int[2];
                // offset from holder (wrap fills it, but
                // holder is the frame of reference)
                (skinHolder != null ? skinHolder : parent)
                        .getLocationInWindow(loc);
                ox = -loc[0]; oy = -loc[1];
            }
            float a = readVideoAspect();
            if (a <= 0) a = 16f / 9f;
            int mode = resizeMode();
            // v3.02 大文件高帧率: buffer capped at the
            // display's long edge. A 4K60 stream used to
            // queue 3840x2160 buffers through the GPU every
            // frame on a ~2.8K screen -- pure bandwidth/heat
            // for pixels the panel cannot show. Decoder and
            // start chain untouched; only the surface buffer
            // (what the panel can actually display) shrinks.
            try {
                Object player = exoPlayerObj();
                if (player != null && videoSizeCache == null)
                    videoSizeCache = player.getClass()
                            .getMethod("getVideoSize");
                Object vs = player == null ? null
                        : videoSizeCache.invoke(player);
                if (vs != null) {
                    int vw = vs.getClass().getField("width")
                            .getInt(vs);
                    int vh = vs.getClass().getField("height")
                            .getInt(vs);
                    if (vw > 0 && vh > 0) {
                        // v3.05 boss: 分辨率2560还是假的吗.
                        // v3.02 capped the surface buffer at
                        // the panel long edge (2560), which
                        // can feed back into the reported
                        // video size and adds a decoder
                        // downscale. Native buffer now: the
                        // decoder outputs the coded size and
                        // the GPU scales to the panel, so
                        // the corner resolution is the true
                        // coded size (if it still reads
                        // 2560x1440, the source itself is).
                        int bw = vw, bh = vh;
                        if (selfTex.isAvailable()
                                && (bw != selfBufW
                                        || bh != selfBufH)
                                && selfTex.getSurfaceTexture()
                                        != null) {
                            selfTex.getSurfaceTexture()
                                    .setDefaultBufferSize(bw, bh);
                            selfBufW = bw; selfBufH = bh;
                            selfTxSig = "";
                        }
                        matchRefreshRate(player, vw, vh);
                    }
                }
            } catch (Throwable ignored) {}
            // v2.71 boss: 小窗黑边去掉 -- PiP always
            // cover-fill (适配 fit left black bands in
            // the small window); portrait/landscape
            // modes unchanged outside PiP.
            boolean fill = mode == 4 || inPip;
            int tw, th;
            if (mode == 3) { tw = w; th = h; }
            else if (fill) { // cover: no gap, crop overflow
                if ((float) w / h < a) {
                    th = h; tw = Math.round(h * a);
                } else {
                    tw = w; th = Math.round(w / a);
                }
                // v2.69 boss: 智能铺满删掉, 填充纯 cover.
                tw += 4; th += 4; // overscan: no hairline gap
            } else { // fit: whole picture, centred
                if ((float) w / h > a) {
                    th = h; tw = Math.round(h * a);
                } else {
                    tw = w; th = Math.round(w / a);
                }
            }
            tw = Math.max(1, tw); th = Math.max(1, th);
            float tx = ox + (w - tw) / 2f;
            // fill bottom-anchored (subtitles kept, top
            // crops first); fit/stretch centred vertically
            // smart: 75% bottom-anchored (subtitles kept,
            // top baked bar crops first, small bottom crop)
            // v2.67 boss: 竖屏偏移, 修居中 -- portrait
            // picture centred both axes (was 75%
            // bottom-anchored, read as offset in the
            // taller frame); landscape keeps the
            // subtitle anchor.
            float ty = oy + (!skinLandscape
                    ? (h - th) / 2f
                    : fill ? (h - th) : (h - th) / 2f);
            String sig = w + "x" + h + "/" + a + "/" + mode
                    + "/" + skinLandscape + "/" + inPip
                    + "/" + tw + "x" + th
                    + "/" + tx + "/" + ty;
            ViewGroup.LayoutParams lp = selfTex.getLayoutParams();
            boolean drift = lp == null || lp.width != tw
                    || lp.height != th
                    || (selfTex.getWidth() > 0
                            && selfTex.getWidth() != tw)
                    || (selfTex.getHeight() > 0
                            && selfTex.getHeight() != th)
                    || (lp instanceof ViewGroup
                            .MarginLayoutParams
                            && (((ViewGroup.MarginLayoutParams)
                                    lp).leftMargin != 0
                            || ((ViewGroup.MarginLayoutParams)
                                    lp).topMargin != 0))
                    || Math.abs(selfTex.getTranslationX() - tx) > 0.5f
                    || Math.abs(selfTex.getTranslationY() - ty) > 0.5f;
            // transform must stay identity now; if the
            // player rewrote it, that is drift too
            try {
                android.graphics.Matrix cur =
                        new android.graphics.Matrix();
                selfTex.getTransform(cur);
                float[] v = new float[9];
                cur.getValues(v);
                if (Math.abs(v[0] - 1f) > 0.001f
                        || Math.abs(v[4] - 1f) > 0.001f
                        || Math.abs(v[1]) > 0.001f
                        || Math.abs(v[3]) > 0.001f
                        || Math.abs(v[2]) > 0.5f
                        || Math.abs(v[5]) > 0.5f)
                    drift = true;
            } catch (Throwable ignored) {}
            if (!drift && sig.equals(selfTxSig)) return;
            selfTxSig = sig;
            if (lp == null || lp.width != tw || lp.height != th) {
                ViewGroup.LayoutParams nlp =
                        parent instanceof ViewGroup
                        ? convertLp((ViewGroup) parent,
                                new ViewGroup.LayoutParams(tw, th))
                        : new ViewGroup.LayoutParams(tw, th);
                if (nlp instanceof ViewGroup.MarginLayoutParams)
                    ((ViewGroup.MarginLayoutParams) nlp)
                            .setMargins(0, 0, 0, 0);
                if (nlp instanceof RelativeLayout.LayoutParams) {
                    RelativeLayout.LayoutParams r =
                            (RelativeLayout.LayoutParams) nlp;
                    r.addRule(RelativeLayout.ALIGN_PARENT_TOP);
                    r.addRule(RelativeLayout.ALIGN_PARENT_START);
                    r.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
                }
                if (nlp instanceof FrameLayout.LayoutParams)
                    ((FrameLayout.LayoutParams) nlp).gravity =
                            Gravity.TOP | Gravity.START;
                selfTex.setLayoutParams(nlp);
            }
            selfTex.setTranslationX(tx);
            selfTex.setTranslationY(ty);
            selfTex.setTransform(new android.graphics.Matrix());
            selfTex.invalidateOutline();
            if (parent != null) parent.invalidateOutline();
        } catch (Throwable ignored) {}
    }

    /** v2.33 boss: 画面调节真生效 (0适配 4填充 3拉伸). */
    public void applyResizeMode(int mode) {
        smartSig = "";
        selfTxSig = "";
        ensureSelfPlayer();
        try {
            View exo = byName("exo");
            if (exo != null) {
                exo.setScaleX(1f); exo.setScaleY(1f);
                exo.getClass()
                        .getMethod("setResizeMode", int.class)
                        .invoke(exo, mode);
            }
        } catch (Throwable ignored) {}
        smartFit();
    }

    private int resizeMode() {
        android.content.SharedPreferences sp =
                getSharedPreferences("hg_phone", MODE_PRIVATE);
        // v2.69 boss: 把智能铺满删掉, 只适配/填充/拉伸.
        // One-time migration: old smart (5) -> 适配 (0,
        // complete picture, subtitles never cropped);
        // manual 适配/填充/拉伸 choices are kept.
        if (!sp.getBoolean("resize_no_smart_v269", false)) {
            int cur = sp.getInt("resize_mode", 0);
            sp.edit().putInt("resize_mode",
                            cur == 4 || cur == 3 ? cur : 0)
                    .putBoolean("resize_no_smart_v269", true)
                    .apply();
        }
        int m = sp.getInt("resize_mode", 0);
        return m == 4 || m == 3 ? m : 0;
    }

    private float readVideoAspect() {
        try {
            View exo = byName("exo");
            Object player = exo == null ? null : exo.getClass()
                    .getMethod("getPlayer").invoke(exo);
            if (player == null) return videoAspect;
            Object vs = player.getClass()
                    .getMethod("getVideoSize").invoke(player);
            if (vs == null) return videoAspect;
            int w = vs.getClass().getField("width").getInt(vs);
            int h = vs.getClass().getField("height").getInt(vs);
            float par = 1f;
            try {
                par = vs.getClass()
                        .getField("pixelWidthHeightRatio")
                        .getFloat(vs);
            } catch (Throwable ignored) {}
            int rot = 0;
            try {
                rot = vs.getClass()
                        .getField("unappliedRotationDegrees")
                        .getInt(vs);
            } catch (Throwable ignored) {}
            if (w > 0 && h > 0)
                videoAspect = (rot == 90 || rot == 270)
                        ? h / (w * par) : w * par / h;
        } catch (Throwable ignored) {}
        return videoAspect;
    }

    /** v2.55 boss: 竖屏横屏黑条没适配, 视频铺满去黑条
     *  不裁切关键. Smart (default): portrait frame height
     *  follows the real video aspect (no bars, no crop);
     *  landscape splits the gap half mild zoom (bottom
     *  anchored, subtitles kept) half mild stretch, caps
     *  keep faces sane, any remainder is blurred-poster
     *  backdrop instead of black bars. Manual 适配/填充/
     *  拉伸 choices still respected. */
    private int smartPortraitH(int sw) {
        // v2.62 boss: 竖屏播放详情下面又出黑边. Root:
        // v2.60 restored 适配 (FIT) inside a fixed 16:9
        // frame, so a wider-than-16:9 film letterboxes
        // black above/below inside the frame -- the band
        // under the picture. The portrait frame height
        // now follows the real video aspect in every
        // mode: picture stays complete (适配, no crop,
        // subtitles kept), frame hugs it, no black band.
        float a = readVideoAspect();
        int hug = a <= 0 ? sw * 9 / 16
                : Math.round(sw / a);
        hug = Math.max(Math.round(sw / 2.6f),
                Math.min(Math.round(sw * 1.25f), hug));
        // v2.67 boss: 竖屏怎么这么小. Hugging a wide
        // film's aspect (2.39+) squeezed the portrait
        // frame to ~0.42x screen width. Smart/fill/
        // stretch now get a taller frame (min 0.66x
        // width, ~1.52 ratio): cover geometry fills it
        // with no black bars, sides crop instead.
        // 适配 (fit) keeps hugging the aspect so the
        // whole picture shows with no bands.
        if (resizeMode() == 0) return hug;
        return Math.max(Math.round(sw * 0.66f), hug);
    }

    private void smartFit() {
        try {
            if (!skinOn || skinHolder == null) return;
            ensureSelfPlayer(); // v2.64 自研渲染巡逻
            if (!selfFailed) return; // ours owns geometry
            int mode = resizeMode();
            View exo = byName("exo");
            if (exo == null) return;
            // v2.59 boss: 圆角有了黑边还有. Root finally
            // proven from the base bytecode: VideoActivity
            // calls setScale(getScale()) on every detail /
            // play start, resetting PlayerView resizeMode
            // to the base scale (default FIT = black bars)
            // AFTER our ZOOM was set. The old sig cache
            // then saw "nothing changed" and never
            // re-applied, so every version's fix was
            // silently undone at play start. Enforce the
            // desired mode on every patrol tick instead:
            // read the live mode, re-set only when the
            // base has overwritten it (no relayout churn
            // when it already matches).
            int want = mode; // fallback only
            int live = -1;
            try {
                live = (Integer) exo.getClass()
                        .getMethod("getResizeMode").invoke(exo);
            } catch (Throwable ignored) {}
            if (live != want) {
                exo.setScaleX(1f); exo.setScaleY(1f);
                exo.getClass().getMethod("setResizeMode",
                        int.class).invoke(exo, want);
                stripVideoFrame(byName("video"));
            }
            if (skinBackdrop != null)
                skinBackdrop.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    // ---------- v2.37 boss: 手机好像没有换源 ----------
    // Verified: base HAS cross-site change-source (change1/
    // change2 -> onChange -> checkSearch -> initSearch ->
    // SiteViewModel.searchContent over all searchable sites,
    // results land in mQuickAdapter/quick row, pick ->
    // setSearch(Vod) -> getDetail(Vod) reloads detail and
    // plays). But the phone skin hides the whole base detail
    // page (v2.24), so both the button and the 更多源 row
    // became unreachable -- boss is right, no entry existed.
    // Phone entry now sits right of the 线路 title (boss);
    // it opens the PhonePlayer drawer and calls
    // the three methods below. Search runs NON-auto
    // (initSearch(name,false)): base onChange auto-switches
    // to the first hit (nextSite), which on a phone would
    // yank playback away without the user choosing; here
    // results only fill the list, switching happens on tap.

    private Object quickAdapter() {
        try {
            java.lang.reflect.Field f = VideoActivity.class
                    .getDeclaredField("mQuickAdapter");
            f.setAccessible(true);
            return f.get(this);
        } catch (Throwable t) { return null; }
    }

    private int quickCount() {
        try {
            Object ad = quickAdapter();
            if (ad == null) return 0;
            return (Integer) ad.getClass()
                    .getMethod("size").invoke(ad);
        } catch (Throwable t) { return 0; }
    }

    private Object quickItem(int i) {
        try {
            Object ad = quickAdapter();
            if (ad == null || i < 0 || i >= quickCount())
                return null;
            return ad.getClass().getMethod("get", int.class)
                    .invoke(ad, i);
        } catch (Throwable t) { return null; }
    }

    /** Start cross-interface same-title search. Returns true
     *  if a fresh search was started, false if results from
     *  an earlier search are already listed (force=true
     *  always re-searches). */
    public boolean startSourceSearch(boolean force) {
        try {
            if (!force && quickCount() > 0) return false;
            String name = baseText("name");
            if (name.isEmpty() && getIntent() != null) {
                String n = getIntent().getStringExtra("name");
                if (n != null) name = n.trim();
            }
            if (name.isEmpty()) return false;
            java.lang.reflect.Method m = VideoActivity.class
                    .getDeclaredMethod("initSearch",
                            String.class, boolean.class);
            m.setAccessible(true);
            m.invoke(this, name, false);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Current other-source results as display labels:
     *  站点 · 片名 · 年份/备注. Empty while searching. */
    public java.util.List<String> sourceLabels() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String curKey = getIntent() == null ? ""
                    : getIntent().getStringExtra("key");
            int n = quickCount();
            for (int i = 0; i < n; i++) {
                Object bean = quickItem(i);
                if (bean == null) continue;
                String site = beanStr(bean, "getSiteName");
                String vod = beanStr(bean, "getName");
                String year = beanStr(bean, "getYear");
                String remark = beanStr(bean, "getRemarks");
                StringBuilder sb = new StringBuilder();
                if (!site.isEmpty()) sb.append(site);
                if (!vod.isEmpty()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(vod);
                }
                String extra = !year.isEmpty() ? year : remark;
                if (!extra.isEmpty()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(extra);
                }
                if (curKey != null && !curKey.isEmpty()
                        && curKey.equals(
                                beanStr(bean, "getSiteKey")))
                    sb.append("（当前源）");
                out.add(sb.length() == 0
                        ? "源 " + (i + 1) : sb.toString());
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** v2.37 boss: 换源卡片做漂亮 + 按接口来源分类.
     *  Structured rows for PhonePlayer glass cards:
     *  [site, name, pic, year, remarks, area/type, current, lines].
     *  Clarity/episodes parsed; line count from playFrom/flags, from
     *  name+remarks by the drawer (base Vod bean carries
     *  no rating/time fields; rating comes from Douban,
     *  same title for every source). */
    public java.util.List<String[]> sourceCards() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            String curKey = getIntent() == null ? ""
                    : getIntent().getStringExtra("key");
            int n = quickCount();
            for (int i = 0; i < n; i++) {
                Object bean = quickItem(i);
                if (bean == null) continue;
                String area = beanStr(bean, "getArea");
                String type = beanStr(bean, "getTypeName");
                String meta = area.isEmpty() ? type
                        : type.isEmpty() ? area
                        : area + " · " + type;
                out.add(new String[]{
                        beanStr(bean, "getSiteName"),
                        beanStr(bean, "getName"),
                        beanStr(bean, "getPic"),
                        beanStr(bean, "getYear"),
                        beanStr(bean, "getRemarks"),
                        meta,
                        curKey != null && !curKey.isEmpty()
                                && curKey.equals(beanStr(
                                        bean, "getSiteKey"))
                                ? "1" : "",
                        lineCount(bean)});
            }
        } catch (Throwable ignored) {}
        return out;
    }


    /** v2.39 boss: 卡片更新时间换线路数量. Search beans
     *  may carry vod_play_from (lines joined by $$$)
     *  and/or parsed flags; count whichever is present,
     *  "" when the interface gave neither (drawer then
     *  says 线路未知, never invents a number). */
    private String lineCount(Object bean) {
        try {
            Object flags = bean.getClass()
                    .getMethod("getFlags").invoke(bean);
            if (flags instanceof java.util.List
                    && !((java.util.List<?>) flags).isEmpty())
                return String.valueOf(
                        ((java.util.List<?>) flags).size());
        } catch (Throwable ignored) {}
        String from = beanStr(bean, "getPlayFrom");
        if (from.isEmpty()) return "";
        int n = 0;
        for (String part : from.split("\\$\\$\\$"))
            if (!part.trim().isEmpty()) n++;
        return n > 0 ? String.valueOf(n) : "";
    }

    /** Title|year for the Douban rating shown on cards. */
    public String sourceMeta() {
        String name = baseText("name");
        if (name.isEmpty() && getIntent() != null) {
            String n = getIntent().getStringExtra("name");
            if (n != null) name = n.trim();
        }
        String year = baseText("year");
        if (year.isEmpty() && getIntent() != null) {
            String y = getIntent().getStringExtra("hgYear");
            if (y != null) year = y.trim();
        }
        return name + "|" + year;
    }

    /** Card poster via the shared HD poster loader. */
    public void loadSourcePoster(ImageView iv, String url) {
        try {
            if (posters == null) posters = new PosterLoader(this);
            String fb = getIntent() == null ? ""
                    : getIntent().getStringExtra("pic");
            if (url != null && !url.isEmpty())
                posters.load(iv, url, fb);
            else if (fb != null && !fb.isEmpty())
                posters.load(iv, fb);
        } catch (Throwable ignored) {}
    }

    /** Switch playback to the i-th listed source via the
     *  base chain setSearch(Vod)->getDetail(Vod): intent
     *  key/id/pic swap, player reset, detail reload, history
     *  episode mark carried by base checkHistory. */
    public boolean pickSource(int i) {
        try {
            Object bean = quickItem(i);
            if (bean == null) return false;
            String site = beanStr(bean, "getSiteName");
            showPreviewPoster(true); // never black on switch
            java.lang.reflect.Method m = VideoActivity.class
                    .getDeclaredMethod("setSearch",
                            com.fongmi.android.tv.bean.Vod.class);
            m.setAccessible(true);
            m.invoke(this, bean);
            com.fongmi.android.tv.utils.Notify.show(
                    site.isEmpty() ? "正在切换源…"
                            : "正在切换到 " + site + " …");
            // skin detail meta must follow the new source
            skinCapsuleSig = "";
            if (skinActorRow != null)
                skinActorRow.removeAllViews();
            main.postDelayed(() -> refreshSkinMeta(0), 1500);
            main.postDelayed(() -> refreshSkinMeta(0), 4000);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** v3.18 boss: 观影统计拖进度不算看一遍, 统计
     *  全部真实播放时长. Root of the old bug: this
     *  patrol only looked at the CURRENT position
     *  fraction (pos/dur >= 0.5 -> +1遍, episode half
     *  -> achievement), so dragging the seek bar past
     *  half counted instantly, and every duration
     *  stat summed history positions (drag-inflated).
     *  Now each 400ms tick credits only media time
     *  that really played: position advance is capped
     *  by wall-clock elapsed x playback speed, a seek
     *  jump (drag / smart-skip / episode switch)
     *  credits at most that elapsed slice and never
     *  the skipped span, scrubbing/paused/buffering
     *  credit nothing. 一遍/已看完/成就集数 use the
     *  union of really-watched intervals per episode
     *  (coverage), so rewatching the same minutes
     *  does not farm them; total/title/day duration
     *  ledgers credit every real second, rewatches
     *  included. Whole-drama half = coverage >= half
     *  of (episode duration x episode count), the
     *  v2.73 whole-drama rule kept. Drop below 30%
     *  whole progress re-arms the next 遍 (cycle
     *  coverage cleared), as before. */
    private void countHalfPlay() {
        try {
            android.content.SharedPreferences sp =
                    getSharedPreferences("phone", MODE_PRIVATE);
            migrateRealWatch(sp);
            View exo = byName("exo");
            Object player = exo == null ? null : exo.getClass()
                    .getMethod("getPlayer").invoke(exo);
            if (player == null) return;
            long pos = ((Number) player.getClass()
                    .getMethod("getCurrentPosition")
                    .invoke(player)).longValue();
            long dur = ((Number) player.getClass()
                    .getMethod("getDuration")
                    .invoke(player)).longValue();
            if (dur <= 0 || pos < 0) return;
            if (pos > dur) pos = dur;
            String name = baseText("name");
            if (name == null) name = "";
            name = name.trim();
            if (name.isEmpty() && getIntent() != null) {
                String n = getIntent().getStringExtra("name");
                if (n != null) name = n.trim();
            }
            if (name.isEmpty()) return;
            int epIdx = 0, epTotal = 1;
            try {
                java.lang.reflect.Method gf = VideoActivity.class
                        .getDeclaredMethod("getFlag");
                gf.setAccessible(true);
                Object flag = gf.invoke(this);
                java.util.List<?> eps = (java.util.List<?>)
                        flag.getClass()
                                .getMethod("getEpisodes")
                                .invoke(flag);
                java.lang.reflect.Method gep = VideoActivity.class
                        .getDeclaredMethod("getEpisodePosition");
                gep.setAccessible(true);
                int idx = (Integer) gep.invoke(this);
                if (eps != null && eps.size() > 1
                        && idx >= 0 && idx < eps.size()) {
                    epTotal = eps.size();
                    epIdx = idx;
                }
            } catch (Throwable ignored) {}
            // episode identity by real episode number when
            // known (line switches keep the same episode),
            // else list index; movie is episode 0.
            String epKey = "0";
            if (epTotal > 1) {
                String epLabel = refreshCurrentEpisodeFromBase();
                String num = epNumOf(epLabel);
                epKey = num.isEmpty()
                        ? String.valueOf(epIdx + 1) : num;
            }
            long now = android.os.SystemClock.elapsedRealtime();
            String key = name + "\n" + epKey;
            if (!key.equals(watchKey)) {
                flushRealWatch(sp, true);
                watchKey = key;
                watchTitle = name;
                watchEpKey = epKey;
                loadWatchCoverage(sp, name, epKey);
                watchSamplePos = pos;
                watchSampleAt = now;
                return;
            }
            boolean playing = false;
            int state = -1;
            try {
                playing = Boolean.TRUE.equals(player.getClass()
                        .getMethod("isPlaying").invoke(player));
                state = ((Number) player.getClass()
                        .getMethod("getPlaybackState")
                        .invoke(player)).intValue();
            } catch (Throwable ignored) {}
            boolean scrubbing = phonePlayer != null
                    && phonePlayer.scrubbing;
            long wall = now - watchSampleAt;
            long delta = pos - watchSamplePos;
            long credit = 0;
            long segStart = watchSamplePos;
            if (playing && state == 3 && !scrubbing
                    && wall > 0 && delta > 0) {
                float speed = watchSpeed(sp);
                long expected = Math.round(wall * speed);
                long tol = Math.max(1000L,
                        expected / 2 + 500L);
                if (delta <= expected + tol) {
                    // genuine advance (buffering makes it
                    // smaller, speed drift a bit larger)
                    credit = Math.min(delta, expected + tol);
                } else {
                    // seek jump inside this tick: only the
                    // slice that could really have played
                    // before the jump, never the skip.
                    credit = expected;
                    segStart = pos - credit;
                }
                if (credit > delta) credit = delta;
                if (segStart < 0) segStart = 0;
            }
            watchSamplePos = pos;
            watchSampleAt = now;
            long epCovBefore = watchCovEpMs;
            if (credit > 0) {
                watchPendingMs += credit;
                long segEnd = Math.min(dur, segStart + credit);
                if (segEnd > segStart) {
                    watchCovTitleMs += addCoverage(
                            watchCov, segStart, segEnd);
                    watchCycleCovTitleMs += addCoverage(
                            watchCycleCov, segStart, segEnd);
                    watchCovEpMs = coverageMs(watchCov);
                    watchCycleCovEpMs =
                            coverageMs(watchCycleCov);
                    watchCovDirty = true;
                }
            }
            long wholeDur = dur * Math.max(1, epTotal);
            float wholeFrac = epTotal > 1
                    ? (epIdx + pos * 1f / dur) / epTotal
                    : pos * 1f / dur;
            // achievement episode half: real coverage of
            // this episode, once per episode per day.
            if (credit > 0 && epCovBefore * 2 < dur
                    && watchCovEpMs * 2 >= dur) {
                recordAchEpisode(sp, name, epKey);
            }
            // 已看完: real coverage >= 95% of the whole.
            if (credit > 0
                    && watchCovTitleMs * 100 >= wholeDur * 95
                    && !sp.getBoolean("real_done|" + name,
                            false)) {
                sp.edit().putBoolean("real_done|" + name,
                        true).apply();
            }
            boolean armed = sp.getBoolean(
                    "halfArmed|" + name, true);
            if (!armed && wholeFrac < 0.30f) {
                // rewatch from the start: next 遍 can
                // count again, cycle coverage restarts.
                sp.edit().putBoolean("halfArmed|" + name,
                        true).apply();
                clearCycleCoverage(sp, name);
            } else if (armed && credit > 0
                    && watchCycleCovTitleMs * 2 >= wholeDur) {
                int n = sp.getInt("plays|" + name, 0);
                sp.edit().putInt("plays|" + name, n + 1)
                        .putBoolean("halfArmed|" + name, false)
                        .apply();
                flushRealWatch(sp, true);
            }
            if (watchPendingMs >= 5000
                    || now - watchLastFlushAt >= 5000)
                flushRealWatch(sp, false);
        } catch (Throwable ignored) {}
    }

    private float watchSpeed(
            android.content.SharedPreferences sp) {
        float speed = sp.getFloat("last_speed", 0f);
        if (speed <= 0)
            speed = sp.getFloat("default_speed", 1f);
        if (phonePlayer != null && phonePlayer.speedHold)
            speed = Math.max(speed, 2f);
        if (speed < 0.25f) speed = 0.25f;
        if (speed > 3f) speed = 3f;
        return speed;
    }

    /** One-time v3.18 migration: counts derived from
     *  history position / seek position cannot tell
     *  really-watched from dragged, so they are
     *  cleared once and the real ledger starts from
     *  this version (same treatment as the v2.73
     *  inflated-count clear). Big-file / festival
     *  badges are not position-derived and stay. */
    private void migrateRealWatch(
            android.content.SharedPreferences sp) {
        if (watchMigChecked) return;
        watchMigChecked = true;
        try {
            if (sp.getBoolean("real_watch_v318", false))
                return;
            android.content.SharedPreferences.Editor ed =
                    sp.edit();
            for (String k : sp.getAll().keySet())
                if (k.startsWith("plays|")
                        || k.startsWith("halfArmed|"))
                    ed.remove(k);
            ed.remove("ach_day").remove("ach_day_eps")
                    .remove("ach_day_best")
                    .remove("ach_danmu_eps")
                    .remove("ach_last_ep")
                    .remove("ach_night")
                    .remove("ach_lit_seen")
                    .putBoolean("real_watch_v318", true)
                    .apply();
        } catch (Throwable ignored) {}
    }

    private void recordAchEpisode(
            android.content.SharedPreferences sp,
            String name, String epKey) {
        try {
            java.util.Calendar cal =
                    java.util.Calendar.getInstance();
            String today = String.format(java.util.Locale.US,
                    "%04d%02d%02d",
                    cal.get(java.util.Calendar.YEAR),
                    cal.get(java.util.Calendar.MONTH) + 1,
                    cal.get(java.util.Calendar.DAY_OF_MONTH));
            String doneKey = "ach_ep_done|" + today + "|"
                    + name + "|" + epKey;
            if (sp.getBoolean(doneKey, false)) return;
            int dayN = today.equals(sp.getString("ach_day", ""))
                    ? sp.getInt("ach_day_eps", 0) + 1 : 1;
            android.content.SharedPreferences.Editor ed =
                    sp.edit()
                    .putBoolean(doneKey, true)
                    .putBoolean("real_ep_half|" + name + "|"
                            + epKey, true)
                    .putString("ach_day", today)
                    .putInt("ach_day_eps", dayN)
                    .putInt("ach_day_best", Math.max(dayN,
                            sp.getInt("ach_day_best", 0)));
            if (sp.getBoolean("danmu_show", true))
                ed.putInt("ach_danmu_eps",
                        sp.getInt("ach_danmu_eps", 0) + 1);
            if (cal.get(java.util.Calendar.HOUR_OF_DAY) < 5)
                ed.putBoolean("ach_night", true);
            ed.apply();
        } catch (Throwable ignored) {}
    }

    private java.util.List<long[]> parseCoverage(String s) {
        java.util.List<long[]> out =
                new java.util.ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        for (String part : s.split(",")) {
            String[] ab = part.split("-", -1);
            if (ab.length != 2) continue;
            try {
                long a = Long.parseLong(ab[0]);
                long b = Long.parseLong(ab[1]);
                if (b > a && a >= 0) out.add(new long[]{a, b});
            } catch (Throwable ignored) {}
        }
        java.util.Collections.sort(out,
                (x, y) -> Long.compare(x[0], y[0]));
        return out;
    }

    private String formatCoverage(
            java.util.List<long[]> list) {
        StringBuilder sb = new StringBuilder();
        for (long[] iv : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(iv[0]).append('-').append(iv[1]);
        }
        return sb.toString();
    }

    private long coverageMs(java.util.List<long[]> list) {
        long total = 0;
        for (long[] iv : list) total += iv[1] - iv[0];
        return total;
    }

    /** Add [a,b] to a merged interval list; returns the
     *  newly-covered milliseconds (0 if already seen). */
    private long addCoverage(java.util.List<long[]> list,
            long a, long b) {
        if (b <= a) return 0;
        long before = coverageMs(list);
        list.add(new long[]{a, b});
        java.util.Collections.sort(list,
                (x, y) -> Long.compare(x[0], y[0]));
        java.util.List<long[]> merged =
                new java.util.ArrayList<>();
        for (long[] iv : list) {
            if (!merged.isEmpty()
                    && iv[0] <= merged.get(
                            merged.size() - 1)[1] + 1000) {
                long[] last = merged.get(merged.size() - 1);
                if (iv[1] > last[1]) last[1] = iv[1];
            } else {
                merged.add(new long[]{iv[0], iv[1]});
            }
        }
        list.clear();
        list.addAll(merged);
        return Math.max(0, coverageMs(list) - before);
    }

    private void loadWatchCoverage(
            android.content.SharedPreferences sp,
            String name, String epKey) {
        watchCov = parseCoverage(sp.getString(
                "real_cov|" + name + "|" + epKey, ""));
        watchCycleCov = parseCoverage(sp.getString(
                "real_cycle_cov|" + name + "|" + epKey, ""));
        watchCovEpMs = coverageMs(watchCov);
        watchCycleCovEpMs = coverageMs(watchCycleCov);
        watchCovTitleMs = 0;
        watchCycleCovTitleMs = 0;
        String covPrefix = "real_cov|" + name + "|";
        String cyclePrefix = "real_cycle_cov|" + name + "|";
        for (java.util.Map.Entry<String, ?> e
                : sp.getAll().entrySet()) {
            String k = e.getKey();
            if (k.startsWith(covPrefix)
                    && e.getValue() instanceof String)
                watchCovTitleMs += coverageMs(parseCoverage(
                        (String) e.getValue()));
            else if (k.startsWith(cyclePrefix)
                    && e.getValue() instanceof String)
                watchCycleCovTitleMs += coverageMs(
                        parseCoverage((String) e.getValue()));
        }
        watchCovDirty = false;
    }

    private void clearCycleCoverage(
            android.content.SharedPreferences sp,
            String name) {
        try {
            String prefix = "real_cycle_cov|" + name + "|";
            android.content.SharedPreferences.Editor ed =
                    sp.edit();
            for (String k : sp.getAll().keySet())
                if (k.startsWith(prefix)) ed.remove(k);
            ed.apply();
        } catch (Throwable ignored) {}
        watchCycleCov.clear();
        watchCycleCovEpMs = 0;
        watchCycleCovTitleMs = 0;
        watchCovDirty = true;
    }

    private void flushRealWatch(
            android.content.SharedPreferences sp,
            boolean force) {
        try {
            if (watchTitle == null || watchTitle.isEmpty())
                return;
            if (!force && watchPendingMs <= 0
                    && !watchCovDirty) return;
            android.content.SharedPreferences.Editor ed =
                    sp.edit();
            if (watchPendingMs > 0) {
                java.util.Calendar cal =
                        java.util.Calendar.getInstance();
                String today = String.format(
                        java.util.Locale.US, "%04d%02d%02d",
                        cal.get(java.util.Calendar.YEAR),
                        cal.get(java.util.Calendar.MONTH) + 1,
                        cal.get(java.util.Calendar
                                .DAY_OF_MONTH));
                ed.putLong("real_total_ms",
                        sp.getLong("real_total_ms", 0)
                                + watchPendingMs);
                ed.putLong("real_title_ms|" + watchTitle,
                        sp.getLong("real_title_ms|"
                                + watchTitle, 0)
                                + watchPendingMs);
                ed.putLong("real_day_ms|" + today,
                        sp.getLong("real_day_ms|" + today, 0)
                                + watchPendingMs);
                watchPendingMs = 0;
            }
            if (watchCovDirty) {
                ed.putString("real_cov|" + watchTitle + "|"
                        + watchEpKey, formatCoverage(watchCov));
                ed.putString("real_cycle_cov|" + watchTitle
                        + "|" + watchEpKey,
                        formatCoverage(watchCycleCov));
                watchCovDirty = false;
            }
            ed.apply();
            watchLastFlushAt =
                    android.os.SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {}
    }

    private void toggleSkinLandscape() {
        try {
            if (!skinOn || skinHolder == null) return;
            skinLandscape = !skinLandscape;
            ensureSkinBackCallback();
            if (skinBackCb != null)
                skinBackCb.setEnabled(skinLandscape);
            setRequestedOrientation(skinLandscape
                    ? android.content.pm.ActivityInfo
                            .SCREEN_ORIENTATION_SENSOR_LANDSCAPE // v2.28 boss: 全屏方向跟随手机, 左右横屏都可
                    : android.content.pm.ActivityInfo
                            .SCREEN_ORIENTATION_PORTRAIT);
            LinearLayout.LayoutParams hp =
                    (LinearLayout.LayoutParams)
                            skinHolder.getLayoutParams();
            if (skinLandscape) {
                hp.width = -1; hp.height = -1;
                hp.setMargins(0, 0, 0, 0);
                if (skinScroll != null)
                    skinScroll.setVisibility(View.GONE);
                if (skinDetailWrap != null)
                    skinDetailWrap.setVisibility(View.GONE);
                if (skinFsBtn != null)
                    skinFsBtn.setText("退出全屏");
            } else {
                // v2.30 boss: 全屏返回后播放框变大. Root:
                // still landscape, widthPixels = long side.
                android.util.DisplayMetrics dm =
                        getResources().getDisplayMetrics();
                int sw = Math.min(dm.widthPixels, dm.heightPixels);
                hp.width = -1;
                hp.height = (skinHolderCustomH > 0
                        ? skinHolderCustomH
                        : smartPortraitH(sw)) + drawerOverlap();
                if (phonePlayer != null) phonePlayer.clearLock();
                hp.setMargins(0, 0, 0, 0);
                if (skinScroll != null)
                    skinScroll.setVisibility(View.VISIBLE);
                if (skinDetailWrap != null)
                    skinDetailWrap.setVisibility(View.VISIBLE);
                if (skinFsBtn != null)
                    skinFsBtn.setText("全屏");
            }
            skinHolder.setLayoutParams(hp);
            stripVideoFrame(byName("video"));
            // v2.28 boss: 全屏适配屏幕铺满无黑边白框.
            // PlayerView ZOOM (4) fills landscape, FIT (0)
            // back in portrait frame.
            try {
                View exo = byName("exo");
                if (exo != null) exo.getClass()
                        .getMethod("setResizeMode", int.class)
                        .invoke(exo, resizeMode()); smartSig = ""; selfTxSig = ""; smartFit(); // v2.64 自研变换
            } catch (Throwable ignored2) {}
            // v2.77 col extension portrait only
            try {
                if (skinCol != null && skinCol.getLayoutParams()
                        instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams flp =
                            (FrameLayout.LayoutParams)
                                    skinCol.getLayoutParams();
                    flp.bottomMargin = skinLandscape ? 0 : -sdp(160);
                    skinCol.setLayoutParams(flp);
                }
            } catch (Throwable ignored2) {}
            applySkinBars(); // v2.72 home setup portrait
            if (phonePlayer != null) {
                // fullscreen icon state handled in PhonePlayer
                phonePlayer.setActive(true);
            }
        } catch (Throwable ignored) {}
    }

}

package com.hg.tvmovie;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.fongmi.android.tv.Setting;

import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Zero 手机版播放界面: pure touch, no TV focus logic.
 * Gestures: tap toggle controls, double-tap left/right -/+10s,
 * horizontal drag seek, vertical drag left=brightness
 * right=volume, long-press left 2x rewind / right 2x
 * forward. Glass top/bottom bars, glass
 * drawers for episodes / speed / danmaku.
 */
public final class PhonePlayer extends FrameLayout {

    private final Activity act;
    private final Supplier<Object> playerSupplier;
    private final Supplier<List<String>> episodeSupplier;
    private final IntConsumer episodeClick;
    private final Supplier<Integer> episodePosSupplier;
    private final Supplier<String> titleSupplier;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float u;
    private final int accent, accent2;

    private LinearLayout topBar, bottomBar;
    private TextView titleView, epTitleView, timeView, speedBtnText;
    private java.util.Map<Integer,String> epTitles;
    private String epTitlesKey = "";
    private LinearLayout speedBtn;
    private IconView playBtn, danmuBtn, fsBtn, lockBtn,
            danmuSetBtn, episodeBtn, backBtn, prevBtn, nextBtn;
    private TextView scaleBtn; // v2.36 portrait: no 画面
    private TextView skipBtn; // v2.83 智能跳过片头片尾入口
    private TextView hotBtn; // v2.85 热词/高能入口 (无弹幕不显示)
    // v3.12 boss: 全屏右上时间/网络/电池, 热词三下移.
    // Landscape only, above 热词/跳过/画面 (those pills
    // shift down one row); portrait layout untouched.
    // Order left->right: 时间, 网络图标, 电池电量.
    private LinearLayout statusBar;
    private TextView statusClock, statusBattPct;
    private StatusIconView statusNetIcon, statusBattIcon;
    private long statusLastRefresh = 0;
    // v2.85 boss: 自动换源续播. Stall -> probe other
    // sources (strict name/episode check, line-count
    // rank) -> switch only to a checked candidate ->
    // resume patrol seeks back to saved position/episode.
    // Max 2 attempts per episode, grace+cooldown, can be
    // turned off in settings (auto_source_switch).
    private long stallSince = 0, lastPosSeen = -1,
            lastPosAdvanceAt = 0, lastSeekAt = 0;
    private int autoSwitchAttempts = 0, autoSwitchGen = 0;
    private long autoSwitchCooldownUntil = 0,
            autoSwitchGraceUntil = 0, autoSwitchLastAt = 0;
    private String autoSwitchEpisodeKey = "";
    private boolean autoSwitchBusy = false;
    private boolean autoSwitchPromptShowing = false;
    private LinearLayout autoSwitchPrompt;
    private final Runnable autoSwitchPromptTimeout = () -> {
        if (!autoSwitchPromptShowing) return;
        hideAutoSwitchPrompt();
        autoSwitchCooldownUntil =
                System.currentTimeMillis() + 180000;
        showHintLong("留在当前源");
    };
    private final java.util.Set<String> autoSwitchTried =
            new java.util.HashSet<>();
    private long resumePosMs = 0, resumeUntil = 0,
            resumeStartAt = 0;
    private int resumeEpisode = -1, resumeSeeks = 0;
    private boolean resumeEpisodeClicked = false;
    // v2.85 boss: 弹幕高能时刻+热词云, 跟随当前集实际
    // 显示的弹幕源 (setDmItems is the single entry for
    // auto-load AND manual source pick, so stats always
    // match what is on screen; empty -> nothing shown).
    private volatile java.util.List<float[]> dmPeaks =
            java.util.Collections.emptyList(); // sec,count,heat
    private volatile java.util.List<Object[]> dmHotWords =
            java.util.Collections.emptyList(); // word,count,firstSec
    private volatile String dmStatsKey = "";
    private long peakDurApplied = -1;
    // v2.85 弹幕氛围灯: edge glow follows relative
    // danmaku heat, capped by this episode's own peak
    // (never brighter than the hottest moment allows).
    private AmbientView ambientView;
    private float ambientHeat = 0f;
    // v2.83 boss: 智能跳过片头片尾, 每剧标记一次自动跳.
    // opening = absolute ms; ending = remaining ms (episode
    // durations differ). Stored per drama title in prefs.
    private long skipOpeningMs = 0, skipEndingRemainMs = 0;
    private String skipTitle = null, skipEpisodeKey = "";
    private boolean skipIntroDone = false,
            skipOutroDone = false;
    private int sourceGen = 0; // v2.37 换源抽屉轮询代次
    private boolean locked = false;
    boolean speedHold = false; // long-press 2x
    private int holdDir = 0; // v2.36 -1 rewind +1 forward
    private boolean barLand = true, barScaled = false; // v2.34
    private long lastDmApply = 0;
    private float danmuSize = 1.6f, danmuAlpha = 1f; // v2.32 boss: range 0.8-5
    private int danmuColor = 0, danmuArea = 1, danmuDensity = 1;
    private float danmuSpeed = 1.2f;
    // v2.51 boss: 接口剧无删减版,匹配弹幕是删减版,
    // 时间对不上. Per-show danmaku time offset (sec):
    // + = danmaku delayed, - = danmaku earlier.
    private int danmuOffsetSec = 0;
    private String dmOffsetTitle = null;
    // v2.32 boss: 弹幕颜色/位置依旧摆设 -> 自研渲染层.
    // We parse the cloud XML ourselves and draw it; every
    // setting (size/color/area/density/alpha/speed) is read
    // directly in onDraw, so nothing can be a prop.
    private DanmuLayer danmuLayer;
    private LinearLayout loadingPill;
    private String dmLoadedKey = "", dmLoadingKey = "";
    private String dmCurrentUrl = "";
    // v2.53 boss: 当前弹幕要显示出来 (设置里搜索按钮上方
    // + 源列表里). Label/count of what is actually loaded.
    private String dmCurrentLabel = "";
    private int dmCurrentCount = 0;
    // v3.49 boss: 电影弹幕前20多分钟后全无. Root: cloud
    // relay subrequest cap truncated segment fetch at
    // 24min (tencent) / 47min (youku/iqiyi). Phone now
    // fills missing segments in background (see
    // startDmSegmentFill). dmGen cancels stale fills on
    // episode/source switch.
    private String dmCurrentBase = "";
    private volatile int dmGen = 0;
    private volatile float dmCoverSec = 0f;
    private SliderView seek;
    private TextView hint;
    private IconView centerIcon; // v2.68 中间暂停图标统一
    // v2.49 boss: 滑动快进快退小预览图 + 长按快退实时.
    // scrubbing = media3 scrubbing mode on (seek frames
    // render in real time, playback suppressed, no
    // buffering/loading cover). HgVideoActivity reads
    // this + speedHold to keep preview poster/loading
    // from covering the frame while scrubbing.
    public volatile boolean scrubbing = false;
    private LinearLayout previewCard;
    // v3.02 boss: 大文件剧播放框角落实时网速/帧率/码率/
    // 大小小提示. Small glass pill, 1s refresh, dims
    // with controls. v3.07 boss: landscape top-centre,
    // portrait keeps the original top-left corner.
    private TextView statsPill;
    // v3.03 boss: 大文件剧播放框全黑不受主题 (普通正常):
    // black chrome performance mode, set from the same
    // detection as the corner stats / start hint.
    private boolean bigFileMode = false;
    private TextView loadingText;
    private LoadBars loadBars;
    private long statsLastAt = 0, statsLastRx = -1;
    private double statsSpeedBps = -1;
    // v3.04: measured bitrate/fps estimation state.
    // Format fps/bitrate are -1 for this REMUX class, so
    // bitrate is measured from bytes downloaded per media
    // second buffered, fps from decoder rendered frames.
    private long estLastBuffered = -1, estLastRx2 = -1;
    private long estLastPos = -1, estSampleMs = 0;
    private double estBitrateBps = 0;
    // v3.08 boss: 估算稳再判定防虚高锁定. Cumulative
    // bytes/media-seconds (not EMA of instant samples:
    // an early spike used to stick), pending sample
    // accumulation, consecutive-crossing ticks, and the
    // episode signature the latch belongs to.
    private double estTotalBytes = 0, estTotalMediaSec = 0;
    private double estPendBytes = 0, estPendMediaSec = 0;
    private int estCrossTicks = 0;
    // v3.11 boss: 8Mbps/8.4GB误开 -- sustained-cross
    // confirmation ticks for true-value triggers too.
    private int trueCrossTicks = 0;
    private String latchSig = null;
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    private long estFramesLast = -1, estFramesAt = 0;
    private float estFps = 0f;
    private boolean hiSpecMode = false;
    // v3.04 loading-loop guard
    private int lastPlayState = -1, bufferLoopCount = 0;
    private long bufferLoopWindowAt = 0, bufferBoostUntil = 0;
    private boolean bufferBoosting = false;
    private long loadingSince = 0; // v3.22 start timeout
    private boolean netdiskHintShown = false;
    private boolean netdiskProvenCache = false;
    // v3.25: real config proof only -- a drive category
    // loaded items (netdisk_ok_*), config page finished,
    // or playback reached READY. Timeout alone is NOT
    // proof of unconfigured (big files start slow).
    private boolean netdiskProven() {
        if (netdiskProvenCache) return true;
        try {
            java.util.Map<String, ?> all = act
                    .getSharedPreferences("phone",
                            Context.MODE_PRIVATE).getAll();
            for (java.util.Map.Entry<String, ?> e
                    : all.entrySet())
                if ((e.getKey().startsWith("netdisk_ok_")
                        || e.getKey().equals(
                                "netdisk_proven_playback"))
                        && Boolean.TRUE.equals(e.getValue())) {
                    netdiskProvenCache = true;
                    return true;
                }
        } catch (Throwable ignored) {}
        return false;
    }
    private void markNetdiskProven() {
        if (netdiskProvenCache) return;
        netdiskProvenCache = true;
        try {
            act.getSharedPreferences("phone",
                    Context.MODE_PRIVATE).edit()
                    .putBoolean("netdisk_proven_playback",
                            true).apply();
        } catch (Throwable ignored) {}
    }
    private TextView optHint;
    // v3.06 boss: 提示一会开一会关, 只弹一次; 迈线
    // 一次一直开锁定 -- both latch per episode.
    private boolean optHintShown = false;
    private boolean bigFileLatched = false;
    private boolean achBigRecorded = false; // v3.17 成就
    private int latchEpisodePos = Integer.MIN_VALUE;
    private android.widget.ImageView previewImg;
    private TextView previewTime;
    private long lastScrubSeek = 0, lastCapture = 0;
    private boolean captureBusy = false;
    private android.graphics.Bitmap capBmpA, capBmpB;
    private boolean capFlip = false;
    private FrameLayout drawer;
    private LinearLayout drawerBox;
    // v2.38 boss: 换源弹窗不要在播放框里. The right drawer
    // above is a child of PhonePlayer, which sits inside the
    // portrait player frame, so the source list was squeezed
    // into that frame. Source picker is now a bottom sheet
    // attached to the activity decor view: full screen width,
    // slides up from the bottom over the detail page.
    private FrameLayout sourceSheet;
    private LinearLayout sourceSheetBox;
    private boolean active, controlsOn = true, seeking;
    // v3.03 播放卡优化: reflection cache. sync() runs
    // every 500ms and danmaku smoothedPos() every frame;
    // getMethod/getDeclaredField lookups each time were
    // pure main-thread waste during HFR playback.
    private Class<?> reflPlayerCls;
    private final java.util.Map<String,
            java.lang.reflect.Method> reflMethods =
            new java.util.HashMap<>();
    private Object playersCache;
    private java.lang.reflect.Method playersGetSpeed,
            playersSetSpeed;
    private java.lang.reflect.Method playerMethod(
            Object p, String name, Class<?>... sig) {
        try {
            if (p.getClass() != reflPlayerCls) {
                reflPlayerCls = p.getClass();
                reflMethods.clear();
            }
            String key = name + "/" + sig.length;
            java.lang.reflect.Method m = reflMethods.get(key);
            if (m == null) {
                m = p.getClass().getMethod(name, sig);
                reflMethods.put(key, m);
            }
            return m;
        } catch (Throwable t) { return null; }
    }
    private Runnable controlsListener;

    /** v3.03 boss: 全屏控制条左上方艺术字剧名随显隐.
     *  Host overlay (art title) follows this state. */
    public void setControlsListener(Runnable r) {
        controlsListener = r;
    }

    public boolean controlsVisible() {
        return active && controlsOn && !locked
                && !isPopupOpen();
    }

    private void notifyControls() {
        try {
            if (controlsListener != null)
                controlsListener.run();
        } catch (Throwable ignored) {}
    }
    private float speed = 1f;
    private final Runnable hideRunnable = () -> setControls(false);
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active) return;
            sync();
            main.postDelayed(this, 500);
        }
    };

    private static final int[][] ACCENTS = {
            {0xFFC21847, 0xFF7A0E2E}, {0xFF5B3DF0, 0xFFFF5B9D},
            {0xFF8B5CF6, 0xFFD946EF}, {0xFFF5A623, 0xFFFF7847},
            {0xFF0FBFA8, 0xFF2DD4BF}, {0xFF2F7BFF, 0xFF38C6FF},
            {0xFFFF5A2A, 0xFFFF2E63}};

    public PhonePlayer(Activity act, Supplier<Object> playerSupplier,
                       Supplier<List<String>> episodeSupplier,
                       IntConsumer episodeClick,
                       Supplier<Integer> episodePosSupplier,
                       Supplier<String> titleSupplier) {
        super(act);
        this.act = act;
        this.playerSupplier = playerSupplier;
        this.episodeSupplier = episodeSupplier;
        this.episodeClick = episodeClick;
        this.episodePosSupplier = episodePosSupplier;
        this.titleSupplier = titleSupplier;
        int w = act.getResources().getDisplayMetrics().widthPixels;
        int h = act.getResources().getDisplayMetrics().heightPixels;
        u = Math.min(w, h) / 402f; // v2.26 phone units, portrait+landscape
        int idx = act.getSharedPreferences("phone", Context.MODE_PRIVATE)
                .getInt("theme_idx", 6);
        if (idx < 0 || idx > 6) idx = 6;
        accent = ACCENTS[idx][0];
        accent2 = ACCENTS[idx][1];
        // v2.26: base Setting.getSpeed() clamps 2.0..5.0;
        // use own prefs: default_speed, last_speed if memory.
        android.content.SharedPreferences sp =
                act.getSharedPreferences("phone",
                        Context.MODE_PRIVATE);
        speed = sp.getFloat("default_speed", 1.0f);
        if (sp.getBoolean("speed_memory", true)) {
            float last = sp.getFloat("last_speed", 0f);
            if (last > 0) speed = last;
        }
        if (speed <= 0) speed = 1f;
        danmuSize = Math.max(0.8f, Math.min(5f,
                sp.getFloat("danmu_size", 1.6f)));
        danmuAlpha = sp.getFloat("danmu_alpha", 1f);
        danmuColor = sp.getInt("danmu_color", 0);
        danmuArea = sp.getInt("danmu_area", 1);
        danmuDensity = sp.getInt("danmu_density", 1);
        danmuSpeed = sp.getFloat("danmu_speed", 1.2f);
        setClipChildren(true); // v2.36 danmaku in frame
        setClipToPadding(true);
        build();
        setVisibility(GONE);
    }

    private int dp(float v) { return Math.round(v * u); }
    private static int alpha(int c, int a) {
        return (a << 24) | (c & 0xFFFFFF);
    }

    /** Frosted glass: gradient body + theme tint + top sheen + edge. */
    private Drawable glass(float radius) {
        // v3.06 boss: 高帧率弹窗设置全黑 -- every
        // glass surface built in big-file mode (drawer,
        // source sheet, chips, prompts) is flat black.
        if (bigFileMode) return blackGlass(radius);
        float r = dp(radius);
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                PhoneActivity.scaleGlassAlphas(
                        new int[]{0xE62A2A38, 0xE01B1B27,
                                0xEA12121B},
                        PhoneActivity.glassAlphaPct));
        GradientDrawable tint = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(accent, 0x38), alpha(accent2, 0x12),
                        0x00000000});
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF});
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setStroke(Math.max(1, dp(1)), 0x59FFFFFF);
        GradientDrawable[] layers = {body, tint, sheen, edge};
        for (GradientDrawable g : layers) g.setCornerRadius(r);
        LayerDrawable ld = new LayerDrawable(layers);
        ld.setLayerInset(2, 0, 0, 0, dp(50));
        return ld;
    }

    /** v3.03 big-file black chrome: ONE flat black layer
     *  (glass() stacks 4 tinted layers per button -- pure
     *  GPU overdraw during 4K/HFR play), no theme tint.
     *  Glyphs/text stay white so nothing goes invisible. */
    private Drawable blackGlass(float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xE6000000);
        g.setCornerRadius(dp(radius));
        g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        return g;
    }

    private Drawable frameBg(float radius) {
        return bigFileMode ? blackGlass(radius) : glass(radius);
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sp * u);
        t.setTextColor(bigFileMode
                && (color == accent || color == accent2)
                ? Color.WHITE : color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView pill(String s, View.OnClickListener click) {
        // v2.27 boss: 控制条巨大显示不全 -> 纤细玻璃胶囊
        TextView t = text(s, 12.5f, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(11), dp(6), dp(11), dp(6));
        t.setBackground(frameBg(999));
        t.setElevation(dp(8));
        t.setOnClickListener(click);
        return t;
    }

    // v2.92 unified icon helpers (player IconView kinds:
    // 14 close 15 gauge 16 dot-on 17 dot-off 18 star
    // 19 swap 20 episodes 21 flame 22 skip 23 scale
    // 24 refresh 25 search 26 check 27 link)
    private LinearLayout iconText(int kind, String label,
            float sp, int color, boolean bold) {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        IconView iv = new IconView(kind);
        iv.frameIcon = bigFileMode;
        r.addView(iv, new LinearLayout.LayoutParams(
                dp(20), dp(20)));
        TextView t = text(label, sp, color, bold);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tp =
                new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(5);
        r.addView(t, tp);
        return r;
    }

    private LinearLayout iconPill(int kind, String label,
            View.OnClickListener click) {
        LinearLayout r = iconText(kind, label, 12.5f,
                Color.WHITE, true);
        r.setGravity(Gravity.CENTER);
        r.setPadding(dp(11), dp(6), dp(11), dp(6));
        r.setBackground(frameBg(999));
        r.setElevation(dp(8));
        r.setOnClickListener(click);
        if (r.getChildCount() > 0
                && r.getChildAt(0) instanceof IconView)
            ((IconView) r.getChildAt(0)).frameIcon = true;
        return r;
    }

    private LinearLayout iconTitle(int kind, String title,
                                   float sp) {
        return iconText(kind, title, sp, Color.WHITE, true);
    }

    private LinearLayout closePill(
            View.OnClickListener click) {
        return iconPill(14, "关闭", click);
    }

    /** v2.62 boss: 控制条所有图标全部重新设计, 大小
     *  间距一致, 美观精致. One hand-drawn icon family:
     *  same optical size (r), same stroke, round caps,
     *  white on glass, accent only as a small live dot.
     *  kinds: 0 danmu 1 danmu-off 2 fullscreen 3 exit-fs
     *  4 lock 5 unlock 6 danmu-settings 7 pause 8 play
     *  9 back 10 prev-episode 11 next-episode
     *  12 rewind 13 fast-forward (v2.69 boss 重做) */
    final class IconView extends View {
        int kind;
        boolean on = true;
        boolean frameIcon = false; // player-frame icon
        IconView(int kind) { super(act); this.kind = kind; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) * 0.30f;
            android.graphics.Paint pt = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setStyle(android.graphics.Paint.Style.STROKE);
            pt.setStrokeWidth(Math.max(2f, dp(2)));
            pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pt.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            pt.setColor(on ? Color.WHITE : 0xFF8E8AA3);
            android.graphics.Paint fill = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(android.graphics.Paint.Style.FILL);
            fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
            // v3.03 big-file: frame icons black-mode --
            // every theme-accent part goes white/grey,
            // no theme colour anywhere in the frame.
            int a2 = bigFileMode
                    ? Color.WHITE : accent2;
            if (kind == 0 || kind == 1) {
                // danmaku: rounded bubble, two flying lines,
                // accent live dot; off = soft diagonal slash
                android.graphics.RectF box = new android.graphics.RectF(
                        cx - r * 1.3f, cy - r * 1.05f,
                        cx + r * 1.3f, cy + r * 0.8f);
                c.drawRoundRect(box, r * 0.55f, r * 0.55f, pt);
                android.graphics.Path tail =
                        new android.graphics.Path();
                tail.moveTo(cx - r * 0.5f, cy + r * 0.8f);
                tail.lineTo(cx - r * 0.72f, cy + r * 1.32f);
                tail.lineTo(cx + r * 0.02f, cy + r * 0.8f);
                c.drawPath(tail, pt);
                // v2.91 UI装修: 弹幕图标重绘 -- three
                // flying lines of varied length (motion
                // feel), accent live dot, same optical box
                pt.setStrokeWidth(Math.max(1.8f, dp(1.8f)));
                pt.setColor(a2); // 效果图 top line accent
                c.drawLine(cx - r * 0.84f, cy - r * 0.52f,
                        cx + r * 0.52f, cy - r * 0.52f, pt);
                pt.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                c.drawLine(cx - r * 0.58f, cy - r * 0.10f,
                        cx + r * 0.84f, cy - r * 0.10f, pt);
                c.drawLine(cx - r * 0.84f, cy + r * 0.34f,
                        cx + r * 0.18f, cy + r * 0.34f, pt);
                if (kind == 0) {
                    fill.setColor(a2);
                    c.drawCircle(cx + r * 0.66f, cy + r * 0.34f,
                            r * 0.18f, fill);
                } else {
                    pt.setColor(a2); // v2.92 slash follows theme
                    pt.setStrokeWidth(Math.max(2f, dp(2)));
                    c.drawLine(cx - r * 1.42f, cy + r * 1.12f,
                            cx + r * 1.42f, cy - r * 1.12f, pt);
                }
            } else if (kind == 2 || kind == 3) {
                // fullscreen corners, same optical box
                float d = kind == 2 ? 1f : -1f;
                float[][] cs = {{-1,-1},{1,-1},{-1,1},{1,1}};
                for (float[] k : cs) {
                    float x = cx + k[0] * r * 1.18f;
                    float y = cy + k[1] * r * 1.18f;
                    // v2.91: rounded elbow joint
                    c.drawCircle(x, y, Math.max(1.6f, dp(1.6f)),
                            fill);
                    c.drawLine(x, y, x - k[0] * r * 0.8f * d, y, pt);
                    c.drawLine(x, y, x, y - k[1] * r * 0.8f * d, pt);
                }
                fill.setColor(a2);
                c.drawCircle(cx, cy, r * 0.14f, fill);
            } else if (kind == 4 || kind == 5) {
                // lock: rounded body + shackle + accent keyhole
                android.graphics.RectF body =
                        new android.graphics.RectF(
                        cx - r * 0.98f, cy - r * 0.12f,
                        cx + r * 0.98f, cy + r * 1.18f);
                fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                c.drawRoundRect(body, r * 0.38f, r * 0.38f, fill);
                android.graphics.Path sh =
                        new android.graphics.Path();
                if (kind == 4) {
                    sh.addArc(new android.graphics.RectF(
                            cx - r * 0.62f, cy - r * 1.22f,
                            cx + r * 0.62f, cy + r * 0.08f),
                            180, 180);
                } else {
                    sh.addArc(new android.graphics.RectF(
                            cx - r * 0.62f, cy - r * 1.38f,
                            cx + r * 0.62f, cy - r * 0.08f),
                            180, 138);
                }
                c.drawPath(sh, pt);
                fill.setColor(0xFF1B1B27);
                c.drawCircle(cx, cy + r * 0.42f, r * 0.2f, fill);
                pt.setColor(0xFF1B1B27);
                c.drawLine(cx, cy + r * 0.55f,
                        cx, cy + r * 0.85f, pt);
            } else if (kind == 6) {
                // v2.91 UI装修: 弹幕设置图标重绘 -- sliders
                // with accent-filled portion + white knob
                // ringed in accent, same optical box
                float[] ys = {cy - r * 0.80f, cy, cy + r * 0.80f};
                float[] xs = {cx + r * 0.42f, cx - r * 0.50f,
                        cx + r * 0.05f};
                for (int i = 0; i < 3; i++) {
                    pt.setColor(on ? 0x66FFFFFF : 0xFF8E8AA3);
                    c.drawLine(xs[i], ys[i],
                            cx + r * 1.18f, ys[i], pt);
                    pt.setColor(a2);
                    c.drawLine(cx - r * 1.18f, ys[i],
                            xs[i], ys[i], pt);
                    fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                    c.drawCircle(xs[i], ys[i], r * 0.36f, fill);
                    pt.setColor(a2);
                    pt.setStrokeWidth(Math.max(1.6f, dp(1.6f)));
                    c.drawCircle(xs[i], ys[i], r * 0.36f, pt);
                    pt.setStrokeWidth(Math.max(2f, dp(2)));
                    fill.setColor(a2);
                    c.drawCircle(xs[i], ys[i], r * 0.12f, fill);
                }
                pt.setColor(on ? Color.WHITE : 0xFF8E8AA3);
            } else if (kind == 7) {
                // pause: two rounded bars
                float bw = r * 0.42f, bh = r * 1.05f;
                c.drawRoundRect(new android.graphics.RectF(
                        cx - r * 0.72f, cy - bh,
                        cx - r * 0.72f + bw, cy + bh),
                        bw / 2f, bw / 2f, fill);
                c.drawRoundRect(new android.graphics.RectF(
                        cx + r * 0.72f - bw, cy - bh,
                        cx + r * 0.72f, cy + bh),
                        bw / 2f, bw / 2f, fill);
            } else if (kind == 8) {
                // play: soft-corner triangle, optically centred
                android.graphics.Path tri =
                        new android.graphics.Path();
                tri.moveTo(cx - r * 0.62f, cy - r * 1.02f);
                tri.lineTo(cx + r * 0.98f, cy);
                tri.lineTo(cx - r * 0.62f, cy + r * 1.02f);
                tri.close();
                pt.setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
                pt.setStrokeWidth(Math.max(2f, dp(2.4f)));
                c.drawPath(tri, pt);
            } else if (kind == 9) {
                // back: clean chevron
                android.graphics.Path ch =
                        new android.graphics.Path();
                ch.moveTo(cx + r * 0.55f, cy - r * 1.05f);
                ch.lineTo(cx - r * 0.55f, cy);
                ch.lineTo(cx + r * 0.55f, cy + r * 1.05f);
                pt.setStrokeWidth(Math.max(2.2f, dp(2.4f)));
                c.drawPath(ch, pt);
                fill.setColor(a2);
                c.drawCircle(cx - r * 0.55f, cy, r * 0.16f,
                        fill);
            } else if (kind == 12 || kind == 13) {
                // v2.69 boss: 快进快退图标重做美观. Twin
                // soft-corner triangles in the same hand-
                // drawn family (same optical size/stroke as
                // pause/play), rear triangle accent-tinted
                // and slightly smaller for depth, no emoji.
                float d = kind == 13 ? 1f : -1f;
                for (int i = 0; i < 2; i++) {
                    float off = (i == 0 ? -0.52f : 0.42f) * d;
                    float s = i == 0 ? 0.88f : 1.02f;
                    android.graphics.Path tri =
                            new android.graphics.Path();
                    tri.moveTo(cx + off * r - d * r * 0.52f * s,
                            cy - r * 0.92f * s);
                    tri.lineTo(cx + off * r + d * r * 0.62f * s,
                            cy);
                    tri.lineTo(cx + off * r - d * r * 0.52f * s,
                            cy + r * 0.92f * s);
                    tri.close();
                    pt.setStyle(android.graphics.Paint
                            .Style.FILL_AND_STROKE);
                    pt.setStrokeWidth(Math.max(2f, dp(2.2f)));
                    pt.setColor(i == 0 ? a2
                            : (on ? Color.WHITE : 0xFF8E8AA3));
                    c.drawPath(tri, pt);
                }
            } else if (kind == 14) {
                // close X, accent centre dot
                c.drawLine(cx - r * 0.78f, cy - r * 0.78f,
                        cx + r * 0.78f, cy + r * 0.78f, pt);
                c.drawLine(cx + r * 0.78f, cy - r * 0.78f,
                        cx - r * 0.78f, cy + r * 0.78f, pt);
                fill.setColor(a2);
                c.drawCircle(cx, cy, r * 0.17f, fill);
            } else if (kind == 15) {
                // gauge: arc + ticks + accent needle
                android.graphics.RectF arc =
                        new android.graphics.RectF(
                        cx - r * 1.15f, cy - r * 1.05f,
                        cx + r * 1.15f, cy + r * 1.25f);
                c.drawArc(arc, 150, 240, false, pt);
                for (int i = 0; i <= 4; i++) {
                    double a = Math.toRadians(150 + i * 60);
                    float x1 = cx + (float) Math.cos(a)
                            * r * 0.88f;
                    float y1 = cy + r * 0.1f
                            + (float) Math.sin(a) * r * 0.88f;
                    float x2 = cx + (float) Math.cos(a)
                            * r * 1.08f;
                    float y2 = cy + r * 0.1f
                            + (float) Math.sin(a) * r * 1.08f;
                    c.drawLine(x1, y1, x2, y2, pt);
                }
                pt.setColor(a2);
                c.drawLine(cx, cy + r * 0.1f,
                        cx + r * 0.62f, cy - r * 0.52f, pt);
                fill.setColor(a2);
                c.drawCircle(cx, cy + r * 0.1f, r * 0.2f,
                        fill);
            } else if (kind == 16 || kind == 17) {
                // dot on/off (selected state)
                if (kind == 16) {
                    fill.setColor(a2);
                    c.drawCircle(cx, cy, r * 0.62f, fill);
                    fill.setColor(Color.WHITE);
                    c.drawCircle(cx, cy, r * 0.24f, fill);
                } else {
                    c.drawCircle(cx, cy, r * 0.62f, pt);
                }
            } else if (kind == 18) {
                // star gold
                android.graphics.Path star =
                        new android.graphics.Path();
                for (int i = 0; i < 10; i++) {
                    double a = Math.toRadians(-90 + i * 36);
                    float rr = i % 2 == 0 ? r * 1.15f
                            : r * 0.52f;
                    float px = cx + (float) Math.cos(a) * rr;
                    float py = cy + (float) Math.sin(a) * rr;
                    if (i == 0) star.moveTo(px, py);
                    else star.lineTo(px, py);
                }
                star.close();
                fill.setColor((bigFileMode ? Color.WHITE : 0xFFFFB02E));
                c.drawPath(star, fill);
            } else if (kind == 19 || kind == 24) {
                // swap / refresh: circular arrows,
                // one accent one white (效果图)
                android.graphics.RectF arc =
                        new android.graphics.RectF(
                        cx - r * 1.05f, cy - r * 1.05f,
                        cx + r * 1.05f, cy + r * 1.05f);
                pt.setColor(a2);
                c.drawArc(arc, -70, 150, false, pt);
                pt.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                c.drawArc(arc, 110, 150, false, pt);
                fill.setColor(a2);
                android.graphics.Path ah =
                        new android.graphics.Path();
                ah.moveTo(cx + r * 0.98f, cy - r * 0.62f);
                ah.lineTo(cx + r * 1.32f, cy - r * 0.30f);
                ah.lineTo(cx + r * 0.72f, cy - r * 0.18f);
                ah.close();
                c.drawPath(ah, fill);
                fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                android.graphics.Path ah2 =
                        new android.graphics.Path();
                ah2.moveTo(cx - r * 0.98f, cy + r * 0.62f);
                ah2.lineTo(cx - r * 1.32f, cy + r * 0.30f);
                ah2.lineTo(cx - r * 0.72f, cy + r * 0.18f);
                ah2.close();
                c.drawPath(ah2, fill);
            } else if (kind == 20) {
                // episodes: list lines + accent dot
                float[] ys = {cy - r * 0.8f, cy,
                        cy + r * 0.8f};
                for (int i = 0; i < 3; i++) {
                    fill.setColor(i == 0 ? a2
                            : (on ? Color.WHITE
                                    : 0xFF8E8AA3));
                    c.drawCircle(cx - r * 0.95f, ys[i],
                            r * 0.2f, fill);
                    c.drawLine(cx - r * 0.5f, ys[i],
                            cx + r * 1.1f, ys[i], pt);
                }
            } else if (kind == 21) {
                // flame with gold core
                android.graphics.Path fl =
                        new android.graphics.Path();
                fl.moveTo(cx, cy - r * 1.25f);
                fl.quadTo(cx + r * 0.95f, cy - r * 0.25f,
                        cx + r * 0.72f, cy + r * 0.55f);
                fl.quadTo(cx + r * 0.45f, cy + r * 1.2f,
                        cx, cy + r * 1.2f);
                fl.quadTo(cx - r * 0.45f, cy + r * 1.2f,
                        cx - r * 0.72f, cy + r * 0.55f);
                fl.quadTo(cx - r * 0.95f, cy - r * 0.25f,
                        cx, cy - r * 1.25f);
                fl.close();
                c.drawPath(fl, pt);
                fill.setColor((bigFileMode ? Color.WHITE : 0xFFFFB02E));
                c.drawCircle(cx, cy + r * 0.55f, r * 0.34f,
                        fill);
            } else if (kind == 22) {
                // skip: white + accent twin triangles
                for (int i = 0; i < 2; i++) {
                    float off = i == 0 ? -r * 0.55f
                            : r * 0.35f;
                    android.graphics.Path tri =
                            new android.graphics.Path();
                    tri.moveTo(cx + off - r * 0.45f,
                            cy - r * 0.85f);
                    tri.lineTo(cx + off + r * 0.55f, cy);
                    tri.lineTo(cx + off - r * 0.45f,
                            cy + r * 0.85f);
                    tri.close();
                    fill.setColor(i == 0
                            ? (on ? Color.WHITE
                                    : 0xFF8E8AA3)
                            : a2);
                    c.drawPath(tri, fill);
                }
            } else if (kind == 23) {
                // scale: viewfinder corners + mountain
                float[][] cs = {{-1,-1},{1,-1},{-1,1},{1,1}};
                for (float[] k : cs) {
                    float x = cx + k[0] * r * 1.18f;
                    float y = cy + k[1] * r * 1.18f;
                    c.drawLine(x, y, x - k[0] * r * 0.62f,
                            y, pt);
                    c.drawLine(x, y, x,
                            y - k[1] * r * 0.62f, pt);
                }
                pt.setColor(a2);
                android.graphics.Path mt =
                        new android.graphics.Path();
                mt.moveTo(cx - r * 0.85f, cy + r * 0.75f);
                mt.lineTo(cx - r * 0.25f, cy - r * 0.1f);
                mt.lineTo(cx + r * 0.2f, cy + r * 0.35f);
                mt.lineTo(cx + r * 0.5f, cy - r * 0.05f);
                mt.lineTo(cx + r * 0.85f, cy + r * 0.75f);
                c.drawPath(mt, pt);
                fill.setColor((bigFileMode ? Color.WHITE : 0xFFFFB02E));
                c.drawCircle(cx + r * 0.55f, cy - r * 0.55f,
                        r * 0.2f, fill);
            } else if (kind == 25) {
                // search, no centre dot, accent handle tip
                c.drawCircle(cx - r * 0.22f, cy - r * 0.22f,
                        r * 0.85f, pt);
                c.drawLine(cx + r * 0.42f, cy + r * 0.42f,
                        cx + r * 1.1f, cy + r * 1.1f, pt);
                fill.setColor(a2);
                c.drawCircle(cx + r * 1.1f, cy + r * 1.1f,
                        r * 0.2f, fill);
            } else if (kind == 26) {
                // check
                android.graphics.Path ck =
                        new android.graphics.Path();
                ck.moveTo(cx - r * 1.0f, cy + r * 0.05f);
                ck.lineTo(cx - r * 0.3f, cy + r * 0.8f);
                ck.lineTo(cx + r * 1.05f, cy - r * 0.85f);
                c.drawPath(ck, pt);
                fill.setColor(a2);
                c.drawCircle(cx + r * 1.05f, cy - r * 0.85f,
                        r * 0.18f, fill);
            } else if (kind == 27) {
                // link: circuit nodes
                c.drawLine(cx - r * 0.8f, cy + r * 0.8f,
                        cx, cy, pt);
                c.drawLine(cx, cy, cx + r * 0.8f,
                        cy - r * 0.8f, pt);
                c.drawCircle(cx - r * 0.8f, cy + r * 0.8f,
                        r * 0.34f, pt);
                fill.setColor(a2);
                c.drawCircle(cx, cy, r * 0.3f, fill);
                fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                c.drawCircle(cx + r * 0.8f, cy - r * 0.8f,
                        r * 0.34f, fill);
            } else if (kind == 28) {
                // v3.46 ambient glow: centre dot + soft
                // rings, grey when off
                fill.setColor(on ? (bigFileMode
                        ? Color.WHITE : 0xFFFFB02E)
                        : 0xFF8E8AA3);
                c.drawCircle(cx, cy, r * 0.34f, fill);
                pt.setColor(on ? a2 : 0xFF8E8AA3);
                c.drawCircle(cx, cy, r * 0.72f, pt);
                pt.setColor(on ? (bigFileMode
                        ? Color.WHITE : 0x66FFB02E)
                        : 0x558E8AA3);
                c.drawCircle(cx, cy, r * 1.08f, pt);
            } else {
                // prev / next episode: bar + triangle
                float d = kind == 11 ? 1f : -1f;
                float barX = cx + d * r * 1.02f;
                float bw = r * 0.34f;
                fill.setColor(a2); // v3.04 black-mode white bar
                c.drawRoundRect(new android.graphics.RectF(
                        Math.min(barX, barX + d * bw), cy - r * 1.02f,
                        Math.max(barX, barX + d * bw), cy + r * 1.02f),
                        bw / 2f, bw / 2f, fill);
                fill.setColor(on ? Color.WHITE : 0xFF8E8AA3);
                android.graphics.Path tri =
                        new android.graphics.Path();
                tri.moveTo(cx - d * r * 1.05f, cy - r * 1.02f);
                tri.lineTo(cx + d * r * 0.55f, cy);
                tri.lineTo(cx - d * r * 1.05f, cy + r * 1.02f);
                tri.close();
                pt.setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
                pt.setStrokeWidth(Math.max(2f, dp(2.2f)));
                c.drawPath(tri, pt);
            }
        }
    }

    /** v2.31 boss: 弹幕源选项框上面的透明白条去掉 --
     *  glass() sheen layer made a white strip on each row.
     *  Plain body+tint+edge, no sheen. */
    private Drawable plainGlass(float radius) {
        if (bigFileMode) return blackGlass(radius);
        float r = dp(radius);
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                PhoneActivity.scaleGlassAlphas(
                        new int[]{0xE62A2A38, 0xE01B1B27,
                                0xEA12121B},
                        PhoneActivity.glassAlphaPct));
        GradientDrawable tint = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(accent, 0x30), 0x00000000});
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
        GradientDrawable[] layers = {body, tint, edge};
        for (GradientDrawable g : layers) g.setCornerRadius(r);
        return new LayerDrawable(layers);
    }

    /** v2.38 bottom-sheet glass: rounded top corners only,
     *  square bottom flush with the screen edge. */
    private Drawable sheetGlass(float radius) {
        if (bigFileMode) {
            float r0 = dp(radius);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xF2000000);
            g.setCornerRadii(new float[]{r0, r0, r0, r0,
                    0, 0, 0, 0});
            g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
            return g;
        }
        float r = dp(radius);
        float[] radii = {r, r, r, r, 0, 0, 0, 0};
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                PhoneActivity.scaleGlassAlphas(
                        new int[]{0xF22A2A38, 0xEE1B1B27,
                                0xF212121B},
                        Math.max(55,
                                PhoneActivity.glassAlphaPct)));
        GradientDrawable tint = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(accent, 0x30), 0x00000000});
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
        GradientDrawable[] layers = {body, tint, edge};
        for (GradientDrawable g : layers) g.setCornerRadii(radii);
        return new LayerDrawable(layers);
    }

    private IconView iconBtn(int kind, View.OnClickListener click) {
        IconView iv = new IconView(kind);
        iv.frameIcon = true;
        iv.setBackground(frameBg(999));
        iv.setElevation(dp(8));
        // v2.91 UI装修: player icon press pop (GPU only)
        iv.setOnTouchListener((view, e) -> {
            if (e.getAction()
                    == android.view.MotionEvent.ACTION_DOWN)
                view.animate().scaleX(0.88f).scaleY(0.88f)
                        .setDuration(100).start();
            else if (e.getAction()
                    == android.view.MotionEvent.ACTION_UP
                    || e.getAction()
                    == android.view.MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(320)
                        .setInterpolator(new android.view
                                .animation.OvershootInterpolator(2.6f))
                        .start();
            return false;
        });
        iv.setOnClickListener(click);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(36))); // v2.30 uniform
        return iv;
    }

    /** v3.12/v3.13 boss: hand-drawn network / battery icons,
     *  same family as the player icons (white stroke,
     *  round caps, accent only as the live fill/dot;
     *  big-file black mode = white glyphs, no theme). */
    final class StatusIconView extends View {
        final boolean network;
        // network: 0 none 1 wifi 2 cellular 3 ethernet;
        // level 0..4 (4 = full / unknown-but-connected)
        int netType = 0, netLevel = 0;
        int battPct = -1;
        boolean charging = false;
        StatusIconView(boolean network) {
            super(act);
            this.network = network;
            setClickable(false);
            setFocusable(false);
        }
        @Override protected void onDraw(
                android.graphics.Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // v3.13 boss: 网络电池图标重新设计精致 +
            // 电量数字放电池里. Finer strokes, layered
            // alpha, gradient live fill, number centred
            // inside the battery body (no outside %).
            android.graphics.Paint pt =
                    new android.graphics.Paint(
                            android.graphics.Paint
                                    .ANTI_ALIAS_FLAG);
            pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pt.setStrokeJoin(
                    android.graphics.Paint.Join.ROUND);
            int dim = 0x59FFFFFF;
            int live = bigFileMode ? Color.WHITE : accent2;
            int live2 = bigFileMode ? 0xFFD8D8E2 : accent;
            if (network) {
                // v3.14: no capsule behind the row any
                // more, so the glyph carries a dark
                // shadow to survive bright video.
                pt.setShadowLayer(dp(1.6f), 0, dp(0.8f),
                        0xB3000000);
                if (netType == 2) {
                    // cellular: slim rising bars, gradient
                    // on lit bars, ghost track behind all
                    float bw = w * 0.145f, gap = w * 0.085f;
                    float x = (w - (bw * 4 + gap * 3)) / 2f;
                    float base = h * 0.92f;
                    for (int i = 0; i < 4; i++) {
                        float bh = h * (0.30f + i * 0.20f);
                        android.graphics.RectF bar =
                                new android.graphics.RectF(
                                        x, base - bh,
                                        x + bw, base);
                        pt.setStyle(android.graphics.Paint
                                .Style.FILL);
                        pt.setShader(null);
                        pt.setColor(dim);
                        c.drawRoundRect(bar, bw * 0.45f,
                                bw * 0.45f, pt);
                        if (i < netLevel) {
                            pt.setShader(new android.graphics
                                    .LinearGradient(x,
                                            base - bh, x, base,
                                            Color.WHITE, live,
                                            android.graphics.Shader
                                                    .TileMode
                                                    .CLAMP));
                            c.drawRoundRect(bar, bw * 0.45f,
                                    bw * 0.45f, pt);
                            pt.setShader(null);
                        }
                        x += bw + gap;
                    }
                } else if (netType == 3) {
                    // ethernet: fine plug + pins + cable
                    pt.setStyle(android.graphics.Paint
                            .Style.STROKE);
                    pt.setStrokeWidth(Math.max(1.2f,
                            dp(1.45f)));
                    pt.setColor(0xE6FFFFFF);
                    float bw = w * 0.50f, bh = h * 0.50f;
                    float x = (w - bw) / 2f, y = h * 0.05f;
                    c.drawRoundRect(
                            new android.graphics.RectF(
                                    x, y, x + bw, y + bh),
                            dp(3.2f), dp(3.2f), pt);
                    for (int i = -1; i <= 1; i++)
                        c.drawLine(w / 2f + i * bw * 0.22f,
                                y + bh * 0.28f,
                                w / 2f + i * bw * 0.22f,
                                y + bh * 0.62f, pt);
                    c.drawLine(w / 2f, y + bh,
                            w / 2f, h * 0.80f, pt);
                    c.drawArc(new android.graphics.RectF(
                                    w / 2f, h * 0.66f,
                                    w / 2f + w * 0.30f,
                                    h * 0.94f),
                            180f, 90f, false, pt);
                    pt.setStyle(android.graphics.Paint
                            .Style.FILL);
                    pt.setColor(live);
                    c.drawCircle(w / 2f, y + bh * 0.45f,
                            Math.max(1.2f, dp(1.35f)), pt);
                } else {
                    // wifi: three fine arcs, outer softer,
                    // small live dot; disconnected = ghost
                    // arcs + fine slash
                    float cx = w / 2f, cy = h * 0.86f;
                    pt.setStyle(android.graphics.Paint
                            .Style.STROKE);
                    for (int i = 0; i < 3; i++) {
                        float r = h * (0.30f + i * 0.27f);
                        boolean lit = netType == 1
                                && netLevel > i;
                        pt.setStrokeWidth(Math.max(1.25f,
                                dp(1.55f - i * 0.12f)));
                        pt.setColor(lit
                                ? (i == 2 ? 0xD9FFFFFF
                                        : Color.WHITE)
                                : dim);
                        c.drawArc(new android.graphics
                                        .RectF(cx - r, cy - r,
                                        cx + r, cy + r),
                                222f, 96f, false, pt);
                    }
                    pt.setStyle(android.graphics.Paint
                            .Style.FILL);
                    pt.setColor(netType == 1 ? live : dim);
                    c.drawCircle(cx, cy,
                            Math.max(1.5f, dp(1.75f)), pt);
                    if (netType == 0) {
                        pt.setStyle(android.graphics.Paint
                                .Style.STROKE);
                        pt.setStrokeWidth(Math.max(1.2f,
                                dp(1.45f)));
                        pt.setColor(0xE6FFFFFF);
                        c.drawLine(w * 0.20f, h * 0.88f,
                                w * 0.80f, h * 0.10f, pt);
                    }
                }
            } else {
                // v3.14 boss: 电量数字看不清, 电池图标窄
                // 一点. Narrower shell (view dp30x16, was
                // dp37x19) but the number gets BIGGER and
                // simpler: one solid fill (no gradient /
                // sheen washing it out), condensed bold
                // digits, and a single glyph colour with
                // a dark outline instead of the v3.13
                // two-tone clip, which split digits at
                // the fill edge and read as a smudge at
                // this size. White digits on the accent
                // fill; dark digits only when the fill
                // itself is white (big-file black mode).
                float capW = Math.max(1.8f, dp(2));
                float bw = w - capW - dp(1.2f);
                float bh = h * 0.82f;
                float x = dp(0.5f), y = (h - bh) / 2f;
                android.graphics.RectF shell =
                        new android.graphics.RectF(
                                x, y, x + bw, y + bh);
                pt.setShadowLayer(dp(1.6f), 0, dp(0.8f),
                        0xB3000000);
                // dark glass body so the number stays
                // readable over bright video (no capsule
                // behind the row any more)
                pt.setStyle(android.graphics.Paint
                        .Style.FILL);
                pt.setColor(0x80000000);
                c.drawRoundRect(shell, dp(3.6f),
                        dp(3.6f), pt);
                boolean low = battPct >= 0
                        && battPct <= 20 && !charging
                        && !bigFileMode;
                if (battPct > 0) {
                    float inset = Math.max(1.2f, dp(1.4f));
                    float fw = Math.max(dp(2.5f),
                            (bw - inset * 2)
                            * Math.min(100, battPct)
                            / 100f);
                    android.graphics.RectF fill =
                            new android.graphics.RectF(
                                    x + inset, y + inset,
                                    x + inset + fw,
                                    y + bh - inset);
                    pt.setShader(null);
                    pt.setColor(low ? 0xFFFF3B30 : live);
                    c.drawRoundRect(fill, dp(2.6f),
                            dp(2.6f), pt);
                }
                pt.clearShadowLayer();
                pt.setStyle(android.graphics.Paint
                        .Style.STROKE);
                pt.setStrokeWidth(Math.max(1.2f,
                        dp(1.35f)));
                pt.setColor(0xE6FFFFFF);
                c.drawRoundRect(shell, dp(3.6f),
                        dp(3.6f), pt);
                pt.setStyle(android.graphics.Paint
                        .Style.FILL);
                pt.setColor(0xE6FFFFFF);
                float capH = bh * 0.40f;
                c.drawRoundRect(new android.graphics.RectF(
                        x + bw + dp(0.9f),
                        y + (bh - capH) / 2f,
                        x + bw + dp(0.9f) + capW,
                        y + (bh + capH) / 2f),
                        capW / 2f, capW / 2f, pt);
                // number inside, as large as the narrow
                // shell allows; bolt tucks left of it
                String num = battPct >= 0
                        ? String.valueOf(battPct) : "--";
                pt.setTypeface(android.graphics.Typeface
                        .create("sans-serif-condensed",
                                android.graphics.Typeface
                                        .BOLD));
                pt.setTextSize(dp(num.length() >= 3
                        ? 9.4f : 10.4f));
                pt.setTextAlign(android.graphics.Paint
                        .Align.CENTER);
                float boltW = charging ? dp(6) : 0;
                float tx = x + bw / 2f + boltW / 2f;
                android.graphics.Paint.FontMetrics fm =
                        pt.getFontMetrics();
                float ty = h / 2f
                        - (fm.ascent + fm.descent) / 2f;
                boolean darkGlyph = bigFileMode
                        && battPct > 0;
                // dark outline first, then the glyph:
                // crisp at dp10 over any fill/video
                pt.setStyle(android.graphics.Paint
                        .Style.STROKE);
                pt.setStrokeWidth(Math.max(1.6f,
                        dp(1.9f)));
                pt.setColor(darkGlyph
                        ? 0xCCFFFFFF : 0xE6000000);
                c.drawText(num, tx, ty, pt);
                pt.setStyle(android.graphics.Paint
                        .Style.FILL);
                pt.setColor(darkGlyph
                        ? 0xFF1A1A22 : Color.WHITE);
                c.drawText(num, tx, ty, pt);
                if (charging) {
                    // centre bolt+number as one group
                    // (tx already shifted right by
                    // boltW/2) so 100+charging still
                    // fits inside the narrow shell
                    float cx = tx
                            - pt.measureText(num) / 2f
                            - dp(3.6f);
                    float cy = h / 2f, ss = bh * 0.32f;
                    android.graphics.Path bolt =
                            new android.graphics.Path();
                    bolt.moveTo(cx + ss * 0.38f, cy - ss);
                    bolt.lineTo(cx - ss * 0.58f,
                            cy + ss * 0.16f);
                    bolt.lineTo(cx - ss * 0.04f,
                            cy + ss * 0.16f);
                    bolt.lineTo(cx - ss * 0.38f, cy + ss);
                    bolt.lineTo(cx + ss * 0.58f,
                            cy - ss * 0.16f);
                    bolt.lineTo(cx + ss * 0.04f,
                            cy - ss * 0.16f);
                    bolt.close();
                    pt.setShadowLayer(dp(1.2f), 0,
                            dp(0.6f), 0x99000000);
                    pt.setColor(darkGlyph
                            ? 0xFF1A1A22 : Color.WHITE);
                    c.drawPath(bolt, pt);
                    pt.clearShadowLayer();
                }
            }
        }
    }

    /** v3.12: status row follows the controls exactly
     *  (landscape only, hidden with bars / lock / popup). */
    private void updateStatusBarVisibility() {
        if (statusBar == null) return;
        View decor = act.getWindow().getDecorView();
        boolean land = decor.getWidth() > 0
                ? decor.getWidth() > decor.getHeight()
                : barLand;
        boolean show = land && controlsOn && !locked
                && !isPopupOpen();
        statusBar.animate().cancel();
        if (show) {
            statusBar.setVisibility(VISIBLE);
            statusBar.animate().alpha(1f)
                    .setDuration(260).start();
            refreshStatusBar(true);
        } else {
            statusBar.setVisibility(INVISIBLE);
            statusBar.setAlpha(0f);
        }
    }

    /** v3.12: real clock / network / battery, refreshed
     *  from the 500ms sync tick but throttled to 4s so
     *  it costs nothing during playback (no receiver
     *  held, sticky battery intent read on demand). */
    private void refreshStatusBar(boolean force) {
        if (statusBar == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - statusLastRefresh < 4000)
            return;
        statusLastRefresh = now;
        try {
            java.util.Calendar cal =
                    java.util.Calendar.getInstance();
            String clock = String.format(Locale.CHINA,
                    "%02d:%02d",
                    cal.get(java.util.Calendar.HOUR_OF_DAY),
                    cal.get(java.util.Calendar.MINUTE));
            if (statusClock != null && !clock.contentEquals(
                    statusClock.getText()))
                statusClock.setText(clock);
        } catch (Throwable ignored) {}
        try {
            android.content.Intent batt = act
                    .registerReceiver(null,
                            new android.content.IntentFilter(
                                    android.content.Intent
                                            .ACTION_BATTERY_CHANGED));
            if (batt != null && statusBattIcon != null) {
                int level = batt.getIntExtra(
                        android.os.BatteryManager.EXTRA_LEVEL,
                        -1);
                int scale = batt.getIntExtra(
                        android.os.BatteryManager.EXTRA_SCALE,
                        100);
                int status = batt.getIntExtra(
                        android.os.BatteryManager.EXTRA_STATUS,
                        -1);
                int pct = level >= 0 && scale > 0
                        ? Math.round(level * 100f / scale)
                        : -1;
                boolean chg = status == android.os
                        .BatteryManager.BATTERY_STATUS_CHARGING
                        || status == android.os.BatteryManager
                                .BATTERY_STATUS_FULL;
                if (pct != statusBattIcon.battPct
                        || chg != statusBattIcon.charging) {
                    statusBattIcon.battPct = pct;
                    statusBattIcon.charging = chg;
                    statusBattIcon.invalidate();
                }
                String pctText = pct >= 0 ? pct + "%" : "--%";
                if (statusBattPct != null
                        && !pctText.contentEquals(
                                statusBattPct.getText()))
                    statusBattPct.setText(pctText);
            }
        } catch (Throwable ignored) {}
        try {
            int type = 0, level = 0;
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) act
                            .getSystemService(
                                    Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                android.net.Network net = cm.getActiveNetwork();
                android.net.NetworkCapabilities caps =
                        net == null ? null
                                : cm.getNetworkCapabilities(net);
                if (caps != null) {
                    if (caps.hasTransport(android.net
                            .NetworkCapabilities.TRANSPORT_WIFI))
                        type = 1;
                    else if (caps.hasTransport(android.net
                            .NetworkCapabilities
                            .TRANSPORT_CELLULAR))
                        type = 2;
                    else if (caps.hasTransport(android.net
                            .NetworkCapabilities
                            .TRANSPORT_ETHERNET))
                        type = 3;
                    if (type > 0) {
                        level = 4;
                        if (android.os.Build.VERSION.SDK_INT
                                >= 29) {
                            int ss = caps.getSignalStrength();
                            if (ss != Integer.MIN_VALUE) {
                                // dBm -> 1..4 bars/arcs
                                level = ss >= -55 ? 4
                                        : ss >= -66 ? 3
                                        : ss >= -77 ? 2 : 1;
                                if (type == 1)
                                    level = Math.min(3, level);
                            }
                        }
                    }
                }
            }
            if (statusNetIcon != null
                    && (type != statusNetIcon.netType
                    || level != statusNetIcon.netLevel)) {
                statusNetIcon.netType = type;
                statusNetIcon.netLevel = level;
                statusNetIcon.invalidate();
            }
            if (statusBar != null)
                statusBar.setContentDescription("时间"
                        + (statusClock == null ? ""
                                : statusClock.getText())
                        + "，网络" + (type == 1 ? "Wi-Fi"
                                : type == 2 ? "移动网络"
                                : type == 3 ? "有线网络"
                                : "未连接")
                        + "，电量" + (statusBattPct == null
                                ? "" : statusBattPct.getText()));
        } catch (Throwable ignored) {}
    }

    private void build() {
        // gesture layer (bottom-most, receives touches on video)
        View gesture = new View(act);
        gesture.setOnTouchListener(new GestureListener());
        addView(gesture, new LayoutParams(-1, -1));

        // top glass bar: back + title
        topBar = new LinearLayout(act);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(10), dp(14), dp(6));
        // v3.13 boss: 热词那三个呢 -- v3.12 translated
        // the pills down one row INSIDE this wrap-height
        // bar (dp50 tall, pills dp48..82 after +dp38), so
        // the bar clipped them away entirely. Never clip
        // children here, and applyBarScale grows the bar
        // in landscape so the second row is inside its
        // bounds for both drawing and touch.
        topBar.setClipChildren(false);
        topBar.setClipToPadding(false);
        // v2.62 boss: 返回也换成图标, 与控制条同尺寸
        backBtn = iconBtn(9, v -> act.onBackPressed());
        topBar.addView(backBtn);
        titleView = text("", 14.5f, Color.WHITE, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        // v3.15 boss: 剧名集数返回旁边 -- bare text over
        // the picture (no capsule), dark shadow keeps it
        // readable on bright/red frames like the photo.
        titleView.setShadowLayer(dp(3), 0, dp(1), 0xE6000000);
        // v3.38 boss: 全屏左上角剧名下面真实集名,浅色区分
        LinearLayout titleBox = new LinearLayout(act);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setGravity(Gravity.CENTER_VERTICAL);
        titleBox.addView(titleView,
                new LinearLayout.LayoutParams(-1, -2));
        epTitleView = text("", 12f, 0xFFD8D2E8, false);
        epTitleView.setSingleLine(true);
        epTitleView.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        epTitleView.setShadowLayer(dp(3), 0, dp(1),
                0xE6000000);
        epTitleView.setVisibility(GONE);
        titleBox.addView(epTitleView,
                new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, -2, 1f);
        tp.leftMargin = dp(14);
        topBar.addView(titleBox, tp);
        // v2.33 boss: 画面调节 适配/填充/拉伸
        // v2.36 boss: 竖屏播放删画面选项, 全屏保留
        hotBtn = pill("热词", v -> openHotDrawer());
        hotBtn.setContentDescription("本集弹幕热词和高能时刻");
        hotBtn.setVisibility(GONE); // v2.85 无弹幕不显示
        LinearLayout.LayoutParams hotLp =
                new LinearLayout.LayoutParams(-2, dp(36));
        hotLp.leftMargin = dp(8);
        topBar.addView(hotBtn, hotLp);
        skipBtn = pill("跳过", v -> openSkipDrawer());
        skipBtn.setContentDescription("智能跳过片头片尾");
        LinearLayout.LayoutParams skLp =
                new LinearLayout.LayoutParams(-2, dp(36));
        skLp.leftMargin = dp(8);
        topBar.addView(skipBtn, skLp);
        scaleBtn = pill("画面", v -> openScaleDrawer());
        scaleBtn.setVisibility(GONE);
        LinearLayout.LayoutParams scLp =
                new LinearLayout.LayoutParams(-2, dp(36));
        scLp.leftMargin = dp(8);
        topBar.addView(scaleBtn, scLp);
        // v2.62 boss: 锁定图标放到屏幕右边中间, 画面
        // 选项补位到顶栏右端 (scaleBtn above is now the
        // last top-bar item). Lock itself is added as a
        // right-centre overlay after the bottom bar.
        LayoutParams topLp = new LayoutParams(-1, -2, Gravity.TOP);
        topLp.setMargins(dp(4), dp(2), dp(4), 0);
        addView(topBar, topLp);

        // v3.12 boss: 时间三个图标放在上面, 热词那三个
        // 往下移一点. Status row sits top-right (right
        // edge aligned with the pills below it); the
        // pills themselves are translated down one row
        // in landscape by applyBarScale, so portrait
        // (status hidden, no translation) is unchanged.
        statusBar = new LinearLayout(act);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        // v3.14 boss: 这三个图标不要加胶囊, 电池图标和
        // 网络图标缩小一点, 电池图标窄一点. No capsule
        // background/elevation/padding at all -- clock,
        // network and battery sit bare on the video
        // (each glyph carries its own dark shadow so it
        // stays readable over bright frames). Battery
        // right edge still aligns with the pills below
        // (dp18 right margin, no capsule padding now).
        statusBar.setPadding(0, 0, 0, 0);
        statusBar.setBackground(null);
        statusBar.setElevation(0);
        statusBar.setClickable(false);
        statusBar.setFocusable(false);
        statusClock = text("--:--", 12f, Color.WHITE, true);
        statusClock.setSingleLine(true);
        statusClock.setShadowLayer(dp(2), 0, dp(1),
                0xCC000000);
        statusBar.addView(statusClock);
        statusNetIcon = new StatusIconView(true);
        LinearLayout.LayoutParams netLp =
                new LinearLayout.LayoutParams(dp(19), dp(15));
        netLp.leftMargin = dp(7);
        statusBar.addView(statusNetIcon, netLp);
        statusBattIcon = new StatusIconView(false);
        LinearLayout.LayoutParams battLp =
                new LinearLayout.LayoutParams(dp(30), dp(16));
        battLp.leftMargin = dp(7);
        statusBar.addView(statusBattIcon, battLp);
        // v3.13 boss: 电量数字放电池里 -- the number is
        // drawn inside the battery icon; this text view
        // only carries the value for the content
        // description and is never added to the row.
        statusBattPct = text("--%", 12.5f, Color.WHITE, true);
        statusBattPct.setSingleLine(true);
        statusBar.setVisibility(GONE);
        // v3.12: aligned with the landscape stats pill
        // (帧率检测条): same top margin dp6, same fixed
        // height dp28, so top/bottom/centre all line up.
        LayoutParams statusLp = new LayoutParams(-2, dp(28),
                Gravity.TOP | Gravity.END);
        statusLp.setMargins(0, dp(6), dp(18), 0);
        addView(statusBar, statusLp);

        // v2.32 self danmaku layer (behind bars, above video)
        danmuLayer = new DanmuLayer();
        addView(danmuLayer, 0, new LayoutParams(-1, -1));
        ambientView = new AmbientView();
        ambientView.setClickable(false);
        addView(ambientView, new LayoutParams(-1, -1));
        // v2.32 boss: 进播放加载动画咱们UI比例 -- glass pill
        // + three jumping bars, phone proportion.
        loadingPill = new LinearLayout(act);
        loadingPill.setOrientation(LinearLayout.HORIZONTAL);
        loadingPill.setGravity(Gravity.CENTER);
        loadingPill.setBackground(glass(999));
        loadingPill.setElevation(dp(12));
        loadingPill.setPadding(dp(20), dp(12), dp(20), dp(12));
        loadBars = new LoadBars();
        loadingPill.addView(loadBars,
                new LinearLayout.LayoutParams(dp(26), dp(20)));
        loadingText = text("正在加载", 15, Color.WHITE, true);
        loadingText.setPadding(dp(10), 0, 0, 0);
        loadingPill.addView(loadingText);
        loadingPill.setVisibility(GONE);
        // v3.22: timeout pill is the button straight to
        // netdisk config (not the Zero account).
        loadingPill.setOnClickListener(v -> {
            if (!netdiskHintShown) return;
            try {
                android.content.Intent it =
                        new android.content.Intent(act,
                                VodActivity.class);
                it.putExtra("hgOpenNetdisk", true);
                it.addFlags(android.content.Intent
                        .FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent
                                .FLAG_ACTIVITY_SINGLE_TOP);
                act.startActivity(it);
                act.finish();
            } catch (Throwable ignored) {}
        });
        addView(loadingPill,
                new LayoutParams(-2, -2, Gravity.CENTER));
        // center hint pill (v2.32 boss: 提示做大, 统一玻璃UI)
        hint = text("", 17, Color.WHITE, true);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(26), dp(14), dp(26), dp(14));
        hint.setBackground(glass(999));
        hint.setElevation(dp(12));
        hint.setAlpha(0f);
        addView(hint, new LayoutParams(-2, -2, Gravity.CENTER));
        // v2.68 boss: 中间暂停图标统一控制条. Centre
        // play/pause feedback was emoji text,
        // unlike the hand-drawn control-bar family.
        // Same IconView kind 7/8 on same glass circle,
        // just larger.
        centerIcon = new IconView(7);
        centerIcon.frameIcon = true;
        centerIcon.setBackground(frameBg(999));
        centerIcon.setElevation(dp(12));
        centerIcon.setAlpha(0f);
        centerIcon.setClickable(false);
        centerIcon.setFocusable(false);
        addView(centerIcon,
                new LayoutParams(dp(72), dp(72), Gravity.CENTER));
        // v3.07 boss: 帧率检测放到屏幕中间正上方,
        // 竖屏位置不变横屏中间上方 -- portrait keeps
        // the original top-left spot below; landscape
        // centres it hugging the top edge (v3.09;
        // applyBarScale switches pill and start hint).
        statsPill = text("", 10.5f, 0xFFEDEAF6, true);
        statsPill.setSingleLine(true);
        statsPill.setGravity(Gravity.CENTER);
        statsPill.setPadding(dp(9), dp(4), dp(9), dp(4));
        statsPill.setBackground(glass(999));
        statsPill.setElevation(dp(10));
        statsPill.setClickable(false);
        statsPill.setFocusable(false);
        statsPill.setVisibility(GONE);
        LayoutParams statsLp = new LayoutParams(-2, -2,
                Gravity.TOP | Gravity.START);
        statsLp.setMargins(dp(10), dp(52), 0, 0);
        addView(statsPill, statsLp);
        // v3.02 boss: 开始播放自动小提示高分辨率已开优化
        optHint = text("", 11.5f, Color.WHITE, true);
        optHint.setGravity(Gravity.CENTER);
        optHint.setSingleLine(true);
        optHint.setPadding(dp(14), dp(7), dp(14), dp(7));
        optHint.setBackground(glass(999));
        optHint.setElevation(dp(12));
        optHint.setAlpha(0f);
        optHint.setClickable(false);
        optHint.setFocusable(false);
        LayoutParams optLp = new LayoutParams(-2, -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        // v3.07: portrait unchanged (dp54); landscape
        // applyBarScale puts it one row below the
        // top-hugging stats pill (dp36, v3.09).
        optLp.setMargins(0, dp(54), 0, 0);
        addView(optHint, optLp);
        // v2.49 small preview card for swipe seek: frame
        // thumbnail + target time, glass, above bottom bar
        previewCard = new LinearLayout(act);
        previewCard.setOrientation(LinearLayout.VERTICAL);
        previewCard.setGravity(Gravity.CENTER_HORIZONTAL);
        previewCard.setBackground(glass(16));
        previewCard.setElevation(dp(14));
        previewCard.setPadding(dp(6), dp(6), dp(6), dp(4));
        previewImg = new android.widget.ImageView(act);
        previewImg.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_CROP);
        previewImg.setBackgroundColor(0xFF000000); // v2.70 pure black frame
        previewCard.addView(previewImg,
                new LinearLayout.LayoutParams(dp(160), dp(90)));
        previewTime = text("", 13, Color.WHITE, true);
        previewTime.setGravity(Gravity.CENTER);
        previewTime.setPadding(0, dp(4), 0, dp(2));
        previewCard.addView(previewTime);
        previewCard.setVisibility(GONE);
        LayoutParams pvLp = new LayoutParams(-2, -2,
                Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        pvLp.bottomMargin = dp(64);
        addView(previewCard, pvLp);

        // bottom glass control bar
        bottomBar = new LinearLayout(act);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackground(glass(18));
        bottomBar.setElevation(dp(12));
        bottomBar.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout row1 = new LinearLayout(act);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        // v2.62 boss: 横屏左边加上下集图标 (prev/play/
        // next cluster), 竖屏不显示. All icons one size,
        // one spacing (dp8) -- see applyBarScale.
        prevBtn = iconBtn(10, v -> stepEpisode(-1));
        prevBtn.setVisibility(GONE);
        row1.addView(prevBtn);
        playBtn = iconBtn(7, v -> togglePlay());
        LinearLayout.LayoutParams playLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        playLp.leftMargin = dp(8);
        row1.addView(playBtn, playLp);
        nextBtn = iconBtn(11, v -> stepEpisode(1));
        nextBtn.setVisibility(GONE);
        LinearLayout.LayoutParams nextLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        nextLp.leftMargin = dp(8);
        row1.addView(nextBtn, nextLp);
        timeView = text("00:00/00:00", 11, 0xFFD9D6E2, false);
        timeView.setSingleLine(true);
        LinearLayout.LayoutParams timeLp =
                new LinearLayout.LayoutParams(-2, -2);
        timeLp.leftMargin = dp(8);
        row1.addView(timeView, timeLp);
        seek = new SliderView();
        seek.frameSlider = true;
        seek.snapMarks = true; // v2.85 点高能标记吸附跳转
        seek.onChange = f -> {
            long dur = duration();
            if (dur > 0) showHint(fmt((long)(dur * f))
                    + " / " + fmt(dur));
        };
        seek.onStart = () -> {
            seeking = true;
            main.removeCallbacks(hideRunnable);
        };
        seek.onStop = f -> {
            seeking = false;
            long dur = duration();
            if (dur > 0) seekTo((long)(dur * f));
            scheduleHide();
        };
        // v2.27: seek inline in the single slim row (weighted),
        // whole bar ~44dp tall, nothing clipped on portrait.
        LinearLayout.LayoutParams seekLp =
                new LinearLayout.LayoutParams(0, dp(30), 1f); // v2.34 slim
        seekLp.leftMargin = dp(8);
        row1.addView(seek, seekLp);
        danmuBtn = iconBtn(danmuOn() ? 0 : 1, v -> toggleDanmu());
        LinearLayout.LayoutParams dmLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        dmLp.leftMargin = dp(8);
        row1.addView(danmuBtn, dmLp);
        // v2.28 boss: 弹幕设置图标 (竖屏+全屏都在控制条)
        danmuSetBtn = iconBtn(6, v -> openDanmuDrawer());
        danmuSetBtn.setVisibility(GONE); // v2.30 portrait: no danmu-settings icon
        LinearLayout.LayoutParams dsLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        dsLp.leftMargin = dp(8);
        row1.addView(danmuSetBtn, dsLp);
        // v3.16 boss: 弹幕设置和倍速中间加选集, 图标A款
        // 列表线 (kind20: three episode rows, first-row
        // accent dot = playing; same hand-drawn family,
        // accent follows theme/poster dressing, big-file
        // black mode all white). Landscape only, exactly
        // between danmu-settings and speed; portrait
        // control bar unchanged. Opens the existing
        // episode drawer.
        episodeBtn = iconBtn(20, v -> openEpisodeDrawer());
        episodeBtn.setContentDescription("选集");
        episodeBtn.setVisibility(GONE);
        LinearLayout.LayoutParams epLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        epLp.leftMargin = dp(8);
        row1.addView(episodeBtn, epLp);
        speedBtn = iconPill(15, speedLabel(),
                v -> openSpeedDrawer());
        speedBtnText = (TextView) speedBtn.getChildAt(1);
        speedBtn.setPadding(dp(4), 0, dp(6), 0);
        LinearLayout.LayoutParams spLp =
                new LinearLayout.LayoutParams(dp(64), dp(36));
        spLp.leftMargin = dp(8);
        row1.addView(speedBtn, spLp);
        fsBtn = iconBtn(2, v -> {
            try {
                java.lang.reflect.Method m = act.getClass()
                        .getDeclaredMethod("toggleSkinLandscape");
                m.setAccessible(true);
                m.invoke(act);
            } catch (Throwable ignored) {}
        });
        LinearLayout.LayoutParams fsLp =
                new LinearLayout.LayoutParams(dp(40), dp(36));
        fsLp.leftMargin = dp(8);
        row1.addView(fsBtn, fsLp);
        bottomBar.addView(row1);
        LayoutParams botLp = new LayoutParams(-1, dp(36), Gravity.BOTTOM); // v2.34 slim
        botLp.setMargins(dp(10), 0, dp(10), dp(10));
        addView(bottomBar, botLp);

        // v2.62 boss: 锁定图标屏幕右边中间 (landscape
        // only, follows controls; locked = brief show).
        lockBtn = iconBtn(5, v -> setLocked(!locked));
        lockBtn.setVisibility(GONE);
        LayoutParams lockLp = new LayoutParams(dp(40), dp(36),
                Gravity.END | Gravity.CENTER_VERTICAL);
        lockLp.rightMargin = dp(14);
        addView(lockBtn, lockLp);

        // right glass drawer
        drawer = new FrameLayout(act);
        drawer.setBackgroundColor(0x66030306);
        drawer.setVisibility(GONE);
        drawer.setOnClickListener(v -> closeDrawer());
        drawerBox = new LinearLayout(act);
        drawerBox.setOrientation(LinearLayout.VERTICAL);
        drawerBox.setBackground(glass(24));
        drawerBox.setElevation(dp(20));
        drawerBox.setPadding(dp(18), dp(16), dp(18), dp(16));
        drawerBox.setOnClickListener(v -> {});
        LayoutParams boxLp = new LayoutParams(dp(340), -1,
                Gravity.END);
        boxLp.setMargins(0, dp(14), dp(14), dp(14)); // v2.75 controls hide under popup
        drawer.addView(drawerBox, boxLp);
        addView(drawer, new LayoutParams(-1, -1));
    }

    /** v3.03 boss: 大文件全黑 / 普通正常. Switches every
     *  player-frame surface (back, all control icons,
     *  热词/跳过/画面/倍速 pills, centre icon, lock,
     *  loading pill, hint, corner stats, start hint,
     *  bottom control bar) to flat black with white
     *  glyphs and zero theme tint; ordinary playback
     *  restores the themed glass exactly as before.
     *  Drawer/source-sheet (popups) are not frame chrome
     *  and keep their normal look. */
    private void applyBigFileMode(boolean big) {
        if (big == bigFileMode) return;
        bigFileMode = big;
        IconView[] icons = {backBtn, prevBtn, playBtn,
                nextBtn, danmuBtn, danmuSetBtn, episodeBtn, fsBtn,
                lockBtn, centerIcon};
        for (IconView iv : icons) {
            if (iv == null) continue;
            iv.setBackground(frameBg(999));
            iv.invalidate();
        }
        // v3.14: statusBar excluded -- boss: 时间/网络/
        // 电池不要加胶囊, black mode included.
        View[] pills = {hotBtn, skipBtn, scaleBtn,
                speedBtn, loadingPill, hint, statsPill,
                optHint};
        for (View v : pills)
            if (v != null) v.setBackground(frameBg(999));
        if (bottomBar != null)
            bottomBar.setBackground(frameBg(18));
        // v3.06 boss: 高帧率模式去掉上面黑框 -- top
        // bar itself stays transparent; only its
        // icons/pills are black, no black frame strip.
        if (topBar != null)
            topBar.setBackground(null);
        // v3.06 boss: 高帧率弹窗设置全黑
        if (drawer != null)
            drawer.setBackgroundColor(big
                    ? 0x99000000 : 0x66030306);
        if (drawerBox != null)
            drawerBox.setBackground(big
                    ? blackGlass(24) : glass(24));
        if (sourceSheet != null)
            sourceSheet.setBackgroundColor(big
                    ? 0x99000000 : 0x80030306);
        if (sourceSheetBox != null)
            sourceSheetBox.setBackground(sheetGlass(26));
        if (previewCard != null)
            previewCard.setBackground(frameBg(16));
        if (skipBtn != null && big)
            skipBtn.setTextColor(Color.WHITE);
        if (titleView != null)
            titleView.setTextColor(Color.WHITE);
        if (timeView != null)
            timeView.setTextColor(big ? Color.WHITE
                    : 0xFFD9D6E2);
        if (speedBtn != null && speedBtn.getChildCount() > 0
                && speedBtn.getChildAt(0) instanceof IconView) {
            IconView sv = (IconView) speedBtn.getChildAt(0);
            sv.frameIcon = true;
            sv.invalidate();
        }
        if (statusNetIcon != null)
            statusNetIcon.invalidate();
        if (statusBattIcon != null)
            statusBattIcon.invalidate();
        if (seek != null) seek.invalidate();
        if (loadBars != null) loadBars.invalidate();
        if (ambientView != null && big) {
            // edge glow is decoration; big-file frames
            // get the GPU budget instead
            ambientView.heat = 0f;
            ambientView.invalidate();
        }
    }

    public void setActive(boolean on) {
        // v2.30 boss: 小窗放大后进度条变电视蓝条点一下闪一下.
        // Root: PiP setVisibility(GONE) but active stayed true,
        // so setActive(true) early-returned without restoring
        // visibility; taps fell through to base TV control.
        setVisibility(on ? VISIBLE : GONE);
        if (active == on) {
            if (on) sync();
            return;
        }
        active = on;
        setVisibility(on ? VISIBLE : GONE);
        main.removeCallbacks(tick);
        if (on) {
            setControls(true);
            applyDanmuSettings();
            main.post(tick);
        }
    }

    public boolean isActive() { return active; }

    /** v2.75 boss: 弹窗出来的时候控制条和别的图标
     *  就都消失，不要和弹窗一样一直在 (v2.74 read
     *  this backwards and brought the bars in front,
     *  so 画面压住关闭、锁定图标压住弹窗边).
     *  Any popup (倍速/弹幕设置/画面/选集 drawer or
     *  换源 sheet) hides top bar, bottom bar and the
     *  lock icon outright; closing restores them. */
    private boolean isPopupOpen() {
        return (drawer != null
                && drawer.getVisibility() == VISIBLE)
                || isSourceSheetOpen();
    }

    private void hideControlsForPopup() {
        controlsOn = false;
        notifyControls();
        main.removeCallbacks(hideRunnable);
        if (topBar != null) {
            topBar.animate().cancel();
            topBar.setVisibility(INVISIBLE);
            topBar.setAlpha(0f);
            topBar.setTranslationY(0);
        }
        if (bottomBar != null) {
            bottomBar.animate().cancel();
            bottomBar.setVisibility(INVISIBLE);
            bottomBar.setAlpha(0f);
            bottomBar.setTranslationY(0);
        }
        if (lockBtn != null) {
            lockBtn.animate().cancel();
            lockBtn.setVisibility(INVISIBLE);
            lockBtn.setAlpha(1f);
        }
        if (centerIcon != null) {
            centerIcon.animate().cancel();
            centerIcon.setAlpha(0f);
        }
        // v3.03: corner stats + start hint never over popup
        if (statsPill != null) {
            statsPill.animate().cancel();
            statsPill.setVisibility(INVISIBLE);
        }
        if (optHint != null) {
            optHint.animate().cancel();
            optHint.setAlpha(0f);
        }
        // v3.12: status row never over a popup
        if (statusBar != null) {
            statusBar.animate().cancel();
            statusBar.setVisibility(INVISIBLE);
            statusBar.setAlpha(0f);
        }
    }

    private void restoreControlsAfterPopup() {
        if (locked || isPopupOpen()) return;
        setControls(true); // also re-arms 4s auto-hide
    }

    private void setControls(boolean on) {
        if (locked) return;
        if (isPopupOpen()) {
            // v2.75: nothing may resurrect the bars over
            // an open popup (tap toggle, auto-hide,
            // setActive, unlock all land here).
            hideControlsForPopup();
            return;
        }
        controlsOn = on;
        notifyControls();
        float a = on ? 1f : 0f;
        topBar.animate().alpha(a).translationY(on ? 0 : -dp(12))
                .setDuration(260).start();
        bottomBar.animate().alpha(a).translationY(on ? 0 : dp(12))
                .setDuration(260).start();
        topBar.setVisibility(on ? VISIBLE : INVISIBLE);
        bottomBar.setVisibility(on ? VISIBLE : INVISIBLE);
        // v3.02 boss: 角落信息跟控制条显隐
        if (statsPill != null) {
            statsPill.animate().cancel();
            statsPill.animate().alpha(on ? 0.95f : 0f)
                    .setDuration(260).start();
            statsPill.setVisibility(on
                    && statsPill.getText() != null
                    && statsPill.getText().length() > 0
                    ? VISIBLE : INVISIBLE);
        }
        if (lockBtn != null && !locked)
            lockBtn.setVisibility(on && barLand
                    ? VISIBLE : INVISIBLE);
        updateStatusBarVisibility(); // v3.12
        if (on) scheduleHide();
    }

    private void scheduleHide() {
        if (isPopupOpen()) {
            main.removeCallbacks(hideRunnable);
            return;
        }
        main.removeCallbacks(hideRunnable);
        main.postDelayed(hideRunnable, 4000);
    }

    private void showCenterIcon(boolean playingNow) {
        showCenterKind(playingNow ? 8 : 7, false);
    }

    /** v2.69 boss: 快进快退图标重做 -- same centre glass
     *  circle + hand-drawn IconView as pause/play.
     *  hold=true keeps it up during a long-press. */
    private void showCenterKind(int kind, boolean hold) {
        if (centerIcon == null || isPopupOpen()) return;
        centerIcon.kind = kind;
        centerIcon.invalidate();
        centerIcon.bringToFront();
        centerIcon.animate().cancel();
        centerIcon.setScaleX(0.82f);
        centerIcon.setScaleY(0.82f);
        centerIcon.setAlpha(1f);
        centerIcon.animate().scaleX(1f).scaleY(1f)
                .setDuration(180).start();
        if (!hold)
            centerIcon.animate().alpha(0f).setStartDelay(750)
                    .setDuration(350).start();
    }

    private void hideCenterKind() {
        if (centerIcon == null) return;
        centerIcon.animate().cancel();
        centerIcon.animate().alpha(0f).setDuration(250).start();
    }

    private void showHint(String s) {
        hint.setText(s);
        hint.animate().cancel();
        hint.setAlpha(1f);
        hint.animate().alpha(0f).setStartDelay(1100)
                .setDuration(350).start();
    }

    /** v2.87 boss: 自动换源无提示. Switch notices stay
     *  up 3s and sit above the danmaku layer (the
     *  watchdog bringToFront buried the 1.1s hint). */
    private void showHintLong(String s) {
        hint.setText(s);
        hint.animate().cancel();
        hint.setAlpha(1f);
        hint.bringToFront();
        hint.animate().alpha(0f).setStartDelay(3000)
                .setDuration(350).start();
    }

    // ---- player reflection (media3 Player) ----
    private Object player() {
        try { return playerSupplier.get(); }
        catch (Throwable t) { return null; }
    }

    private long callLong(String m) {
        try {
            Object p = player();
            if (p == null) return 0;
            java.lang.reflect.Method mm = playerMethod(p, m);
            Object v = mm == null ? null : mm.invoke(p);
            return v instanceof Number ? ((Number) v).longValue() : 0;
        } catch (Throwable t) { return 0; }
    }

    private long position() { return callLong("getCurrentPosition"); }
    private long duration() { return Math.max(0, callLong("getDuration")); }

    private boolean playing() {
        try {
            Object p = player();
            if (p == null) return false;
            java.lang.reflect.Method mm =
                    playerMethod(p, "getPlayWhenReady");
            return mm != null && Boolean.TRUE.equals(
                    mm.invoke(p));
        } catch (Throwable t) { return false; }
    }

    private void togglePlay() {
        try {
            Object p = player();
            if (p == null) return;
            boolean now = !playing();
            java.lang.reflect.Method mm = playerMethod(p,
                    "setPlayWhenReady", boolean.class);
            if (mm != null) mm.invoke(p, now);
            showCenterIcon(now); // v2.68 unified icon, no emoji
            sync();
            scheduleHide();
        } catch (Throwable ignored) {}
    }

    /** v2.62 boss: 上下集图标真切集 (base list click,
     *  same chain as the episode drawer). */
    private void stepEpisode(int dir) {
        try {
            List<String> eps = episodeSupplier.get();
            int count = eps == null ? 0 : eps.size();
            int pos = -1;
            try {
                Integer p = episodePosSupplier.get();
                if (p != null) pos = p;
            } catch (Throwable ignored) {}
            if (count <= 1 || pos < 0) {
                showHint("没有其他集数");
                return;
            }
            int target = pos + dir;
            if (target < 0) { showHint("已经是第一集"); return; }
            if (target >= count) {
                showHint("已经是最后一集");
                return;
            }
            episodeClick.accept(target);
            showHint(dir > 0 ? "下一集" : "上一集");
            scheduleHide();
        } catch (Throwable ignored) {}
    }

    private int seekGen = 0; // v2.75 danmaku re-decide guard

    private void seekTo(long ms) {
        lastSeekAt = System.currentTimeMillis();
        // v2.87 boss: 拖进度误触发换源. A seek (esp.
        // backwards) left lastPosSeen ahead of the new
        // position, so normal playback read as frozen
        // and auto-switch fired once grace expired.
        stallSince = 0;
        lastPosSeen = -1;
        lastPosAdvanceAt = lastSeekAt;
        try {
            Object p = player();
            if (p == null) return;
            long dur = duration();
            long target = Math.max(0, dur > 0 ? Math.min(ms, dur) : ms);
            java.lang.reflect.Method mm =
                    playerMethod(p, "seekTo", long.class);
            if (mm != null) mm.invoke(p, target);
            // v2.58 boss: 滑动进度条弹幕不显示. Items that
            // tried to enter during seek buffering were
            // permanently dropped (state=2), and shown
            // items kept lanes from the old clock. Reset
            // every item so entry is re-decided at the
            // new position, then wake the draw chain.
            resetDanmuStates();
            if (danmuLayer != null) {
                danmuLayer.invalidate();
                // v2.75 boss: 弹幕滑动进度没了. Buffering
                // after a seek can outlast 1.5s, and
                // scrub-seeks every 90ms stacked dozens
                // of resets. Generation-guarded ladder:
                // only the LAST seek re-decides, out to
                // 3s, once frames are really flowing.
                final int gen = ++seekGen;
                for (long d : new long[]{300, 800, 1600,
                        3000})
                    main.postDelayed(() -> {
                        if (gen == seekGen
                                && danmuLayer != null) {
                            resetDanmuStates();
                            danmuLayer.invalidate();
                            danmuLayer
                                    .postInvalidateOnAnimation();
                        }
                    }, d);
            }
        } catch (Throwable ignored) {}
    }

    /** v2.31 boss: 倍速切换没有作用. Use base Players
     *  .setSpeed(float) (bytecode: checks command, calls
     *  setPlaybackParameters(withSpeed)) instead of raw
     *  reflection on the player, and read back actual. */
    private Object playersObj() {
        try {
            if (playersCache != null) return playersCache;
            java.lang.reflect.Field pf = act.getClass()
                    .getSuperclass().getDeclaredField("mPlayers");
            pf.setAccessible(true);
            playersCache = pf.get(act);
            if (playersCache != null) {
                playersGetSpeed = playersCache.getClass()
                        .getMethod("getSpeed");
                playersSetSpeed = playersCache.getClass()
                        .getMethod("setSpeed", float.class);
            }
            return playersCache;
        } catch (Throwable t) { return null; }
    }

    private float actualSpeed() {
        try {
            Object pl = playersObj();
            if (pl != null && playersGetSpeed != null)
                return ((Number) playersGetSpeed.invoke(pl))
                        .floatValue();
        } catch (Throwable ignored) {}
        return -1f;
    }

    private void setSpeed(float s) {
        speed = s;
        try {
            Object pl = playersObj();
            if (pl != null && playersSetSpeed != null)
                playersSetSpeed.invoke(pl, s);
            else {
                Object p = player();
                if (p != null) p.getClass()
                        .getMethod("setPlaybackSpeed", float.class)
                        .invoke(p, s);
            }
            android.content.SharedPreferences sp =
                    act.getSharedPreferences("phone",
                            Context.MODE_PRIVATE);
            if (sp.getBoolean("speed_memory", true)) {
                sp.edit().putFloat("last_speed", s).apply();
                Setting.putSpeed(s);
            }
        } catch (Throwable ignored) {}
        if (speedBtnText != null)
            speedBtnText.setText(speedLabel());
    }

    /** v2.49 boss: 播放快进没作用. Long-press forward
     *  used raw player.setPlaybackSpeed(2f) -- the same
     *  raw-reflection path v2.31 proved ineffective for
     *  the speed drawer -- while the drawer goes through
     *  base Players.setSpeed (command check +
     *  setPlaybackParameters) and works. Hold speed now
     *  uses that proven path, without touching the
     *  chosen speed / last_speed prefs. */
    private void applyHoldSpeed(float s) {
        try {
            Object pl = playersObj();
            if (pl != null) {
                if (playersSetSpeed != null)
                    playersSetSpeed.invoke(pl, s);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            Object p = player();
            if (p != null) {
                java.lang.reflect.Method m = p.getClass()
                        .getMethod("setPlaybackSpeed", float.class);
                m.setAccessible(true);
                m.invoke(p, s);
            }
        } catch (Throwable ignored) {}
    }

    /** v2.49: hold hint stays up while holding (old
     *  showHint faded after 1.1s, so a long hold looked
     *  like nothing was happening). */
    private void showHintHold(String s) {
        hint.setText(s);
        hint.animate().cancel();
        hint.setAlpha(1f);
        // v2.71 boss: 快退快进中间图标删, 只留下面提示.
    }

    /** v2.49 boss: 快退一按就正在加载, 要实时快退.
     *  Root: rewind was pause + seekTo every 250ms; each
     *  seek went buffering and the loading cover came up.
     *  Media3 scrubbing mode renders seek frames in real
     *  time with playback suppressed -- real-time rewind
     *  / swipe preview with no loading. Forward hold is
     *  real 2x speed, no seek at all. */
    private void setScrubbing(boolean on) {
        scrubbing = on;
        try {
            Object p = player();
            if (p != null) {
                java.lang.reflect.Method m = p.getClass()
                        .getMethod("setScrubbingModeEnabled",
                                boolean.class);
                m.setAccessible(true);
                m.invoke(p, on);
            }
        } catch (Throwable ignored) {}
    }

    private void scrubSeekTo(long ms) {
        long now = System.currentTimeMillis();
        if (now - lastScrubSeek < 90) return;
        lastScrubSeek = now;
        seekTo(ms);
    }

    private void showPreview(long target, long dur) {
        if (previewCard == null) return;
        previewTime.setText(fmt(target) + " / " + fmt(dur));
        if (previewCard.getVisibility() != VISIBLE)
            previewCard.setVisibility(VISIBLE);
        previewCard.bringToFront();
        captureFrame();
    }

    private void hidePreview() {
        if (previewCard != null)
            previewCard.setVisibility(GONE);
    }

    /** Grab the current video frame into the small
     *  preview. During swipe the player is scrub-seeking
     *  to the target, so the captured frame is the
     *  target frame (throttled, best effort). */
    private void captureFrame() {
        long now = System.currentTimeMillis();
        if (captureBusy || now - lastCapture < 220) return;
        try {
            android.view.SurfaceView sv = findSurface(
                    act.getWindow().getDecorView());
            if (sv == null || sv.getWidth() == 0) return;
            captureBusy = true;
            lastCapture = now;
            capFlip = !capFlip;
            android.graphics.Bitmap bmp = capFlip ? capBmpA : capBmpB;
            if (bmp == null || bmp.isRecycled()) {
                bmp = android.graphics.Bitmap.createBitmap(
                        320, 180,
                        android.graphics.Bitmap.Config.ARGB_8888);
                if (capFlip) capBmpA = bmp; else capBmpB = bmp;
            }
            final android.graphics.Bitmap dst = bmp;
            android.view.PixelCopy.request(sv, dst, result -> {
                captureBusy = false;
                if (result == android.view.PixelCopy.SUCCESS
                        && previewImg != null
                        && previewCard.getVisibility() == VISIBLE)
                    previewImg.setImageBitmap(dst);
            }, main);
        } catch (Throwable t) { captureBusy = false; }
    }

    private android.view.SurfaceView findSurface(View v) {
        if (v instanceof android.view.SurfaceView
                && v.getVisibility() == VISIBLE
                && v.getWidth() > 0)
            return (android.view.SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            android.view.SurfaceView best = null;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.view.SurfaceView f =
                        findSurface(g.getChildAt(i));
                if (f != null && (best == null
                        || f.getWidth() * f.getHeight()
                        > best.getWidth() * best.getHeight()))
                    best = f;
            }
            return best;
        }
        return null;
    }

    private String speedLabel() {
        return (speed == Math.round(speed)
                ? String.valueOf(Math.round(speed)) : String.valueOf(speed))
                + "x";
    }

    // v2.38 boss: 自动加载弹幕每次进软件都得开一次.
    // Root: settings toggle callback always wrote
    // Setting.putDanmakuLoad(false) (v2.33 base-off), so
    // the switch never persisted. Own phone prefs now:
    // danmu_show + danmu_auto_load, remembered across
    // entries; base danmaku load stays off (self layer).
    private boolean danmuOn() {
        android.content.SharedPreferences sp =
                act.getSharedPreferences("phone",
                        Context.MODE_PRIVATE);
        if (sp.contains("danmu_show"))
            return sp.getBoolean("danmu_show", true);
        try { return Setting.isDanmakuShow(); }
        catch (Throwable t) { return true; }
    }

    private void setDanmuShow(boolean on) {
        act.getSharedPreferences("phone",
                Context.MODE_PRIVATE).edit()
                .putBoolean("danmu_show", on).apply();
        try { Setting.putDanmakuShow(on); }
        catch (Throwable ignored) {}
    }

    private boolean danmuAutoLoadOn() {
        return act.getSharedPreferences("phone",
                Context.MODE_PRIVATE)
                .getBoolean("danmu_auto_load", true);
    }

    private String danmuLabel() {
        return danmuOn() ? "弹幕·开" : "弹幕·关";
    }

    /** Find the real DanmakuView inside the video container. */
    private View danmakuView() {
        try {
            ViewGroup root = (ViewGroup) act.getWindow()
                    .getDecorView();
            return findDanmaku(root);
        } catch (Throwable t) { return null; }
    }

    private View findDanmaku(View v) {
        if (v == null) return null;
        if (v.getClass().getName().contains("DanmakuView"))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findDanmaku(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    /** v2.32 self-rendered danmaku: hide the base
     *  DanmakuView whenever our layer has data; only fall
     *  back to base rendering when cloud fetch found
     *  nothing (interface danmaku may still exist). */
    private void applyDanmuVisibility() {
        boolean on = danmuOn();
        boolean self = danmuLayer != null
                && !danmuLayer.items.isEmpty();
        if (danmuLayer != null) {
            danmuLayer.setVisibility(on && self
                    ? VISIBLE : GONE);
            if (on && self) danmuLayer.invalidate();
        }
        // v2.33 boss: 底座弹幕提示小+字号忽小. Base danmaku
        // fully off: never load/render/toast, self layer only.
        try { Setting.putDanmakuLoad(false); }
        catch (Throwable ignored) {}
        View dv = danmakuView();
        if (dv != null) {
            try {
                dv.getClass().getMethod("hide").invoke(dv);
            } catch (Throwable ignored) {}
            dv.setVisibility(GONE);
        }
        if (danmuBtn != null) {
            danmuBtn.on = on;
            danmuBtn.kind = on ? 0 : 1;
            danmuBtn.invalidate();
        }
    }

    private void toggleDanmu() {
        try {
            boolean on = !danmuOn();
            setDanmuShow(on);
            Setting.putDanmakuLoad(false); // v2.33 base off
            showHint(on ? "弹幕已开" : "弹幕已关");
            if (on) maybeAutoLoadDm(true);
        } catch (Throwable ignored) {}
        applyDanmuVisibility();
        scheduleHide();
    }

    private void saveDanmuPrefs() {
        act.getSharedPreferences("phone", Context.MODE_PRIVATE)
                .edit().putFloat("danmu_size", danmuSize)
                .putFloat("danmu_alpha", danmuAlpha)
                .putInt("danmu_color", danmuColor)
                .putInt("danmu_area", danmuArea)
                .putInt("danmu_density", danmuDensity)
                .putFloat("danmu_speed", danmuSpeed).apply();
    }

    /** v2.32: settings feed the self layer directly. */
    private String danmuOffsetLabel() {
        if (danmuOffsetSec == 0) return "弹幕偏移  0秒";
        return "弹幕偏移  " + (danmuOffsetSec > 0
                ? "延后" + danmuOffsetSec + "秒"
                : "提前" + (-danmuOffsetSec) + "秒");
    }

    /** v2.51: offset remembered per show (title without
     *  episode), so next episode / next time auto-applies. */
    private void refreshDanmuOffset() {
        String title = dmTitle();
        if (title.equals(dmOffsetTitle)) return;
        dmOffsetTitle = title;
        int v = act.getSharedPreferences("hg_danmaku",
                Context.MODE_PRIVATE)
                .getInt("offset|" + title, 0);
        v = Math.max(-120, Math.min(120, v));
        if (v != danmuOffsetSec) {
            danmuOffsetSec = v;
            resetDanmuStates();
        }
    }

    private void resetDanmuStates() {
        if (danmuLayer == null) return;
        for (DmItem it : danmuLayer.items) {
            it.state = 0;
            it.laneAssigned = -1;
            it.firstAge = -1f;
        }
        danmuLayer.invalidate();
    }

    private void setDanmuOffset(int sec) {
        sec = Math.max(-120, Math.min(120, sec));
        String title = dmTitle();
        dmOffsetTitle = title;
        act.getSharedPreferences("hg_danmaku",
                Context.MODE_PRIVATE).edit()
                .putInt("offset|" + title, sec).apply();
        if (sec == danmuOffsetSec) return;
        danmuOffsetSec = sec;
        // realtime: re-decide entry at the shifted clock
        resetDanmuStates();
        applyDanmuVisibility();
    }

    private void applyDanmuSettings() {
        if (danmuLayer != null) danmuLayer.invalidate();
        applyDanmuVisibility();
    }

    // ---- self danmaku data (cloud XML, parsed by us) ----
    private static final class DmItem {
        float time; int mode; int color; String text = "";
        int lane;
        // v2.36 boss: 弹幕各种跳 -- lane decided once at
        // entry and kept for the whole flight.
        // state 0 unseen 1 shown 2 dropped 3 done
        int state; int laneAssigned = -1;
        // v2.87 boss: 横屏弹幕只在一半显示. Age when
        // first seen: ~0 = normal right-edge entry,
        // large = seek / late load (mid-flight).
        float firstAge = -1f;
        float twCache = -1f, twSize = -1f; // v3.03 perf
    }

    private java.util.List<DmItem> parseDmXml(String xml) {
        java.util.List<DmItem> out = new java.util.ArrayList<>();
        if (xml == null) return out;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<d p=\"([^\"]*)\"[^>]*>([^<]*)</d>")
                .matcher(xml);
        while (m.find()) {
            try {
                String[] f = m.group(1).split(",");
                if (f.length < 4) continue;
                DmItem it = new DmItem();
                it.time = Float.parseFloat(f[0]);
                it.mode = Integer.parseInt(f[1].trim());
                long col = Long.parseLong(f[3].trim());
                it.color = 0xFF000000 | (int) (col & 0xFFFFFF);
                it.text = m.group(2)
                        .replace("&lt;", "<").replace("&gt;", ">")
                        .replace("&quot;", "\"")
                        .replace("&amp;", "&").trim();
                if (!it.text.isEmpty()) out.add(it);
            } catch (Throwable ignored) {}
        }
        out.sort((a, b) -> Float.compare(a.time, b.time));
        // lane allocation: earliest free lane wins
        float[] laneFree = new float[24];
        for (DmItem it : out) {
            int best = 0;
            for (int i = 1; i < laneFree.length; i++)
                if (laneFree[i] < laneFree[best]) best = i;
            it.lane = best;
            laneFree[best] = it.time + 7f;
        }
        return out;
    }

    private void setDmItems(java.util.List<DmItem> items,
                            String key) {
        setDmItems(items, key, dmCurrentLabel);
    }

    private void setDmItems(java.util.List<DmItem> items,
                            String key, String label) {
        // v2.85: 热词/高能跟随实际显示的弹幕源. This is
        // the single entry for auto-load and manual pick,
        // so recomputing here keeps stats in sync with
        // the source on screen; empty clears everything.
        computeDmStats(items, key);
        final int gen = ++dmGen;
        dmCoverSec = dmCoverage(items);
        final String fillUrl = dmCurrentUrl;
        final String fillBase = dmCurrentBase;
        main.post(() -> {
            applyDmStatsUi(key);
            if (danmuLayer != null) {
                danmuLayer.items = items;
                // v2.53 boss: 已切换有条数画面没弹幕.
                // Fresh items must re-decide entry at the
                // current clock, and the layer must sit
                // above the gesture view (it was added at
                // index 0) but below bars/drawer/hint.
                resetDanmuStates();
                danmuLayer.bringToFront();
                // v2.75: popup stays on top; bars/icons
                // are hidden while it is open and must
                // not be brought back over it when
                // danmaku lands mid-popup.
                if (drawer != null) drawer.bringToFront();
                if (!isPopupOpen()) {
                    if (topBar != null)
                        topBar.bringToFront();
                    if (bottomBar != null)
                        bottomBar.bringToFront();
                    if (lockBtn != null)
                        lockBtn.bringToFront();
                    if (loadingPill != null)
                        loadingPill.bringToFront();
                    if (hint != null) hint.bringToFront();
                }
                danmuLayer.invalidate();
            }
            dmLoadedKey = key;
            dmLoadingKey = "";
            dmCurrentCount = items.size();
            if (label != null && !label.isEmpty())
                dmCurrentLabel = label;
            applyDanmuSettings();
            if (danmuLayer != null)
                danmuLayer.postInvalidateOnAnimation();
        });
        // v3.49: coverage far below film length -> fill
        // missing tail segments behind playback.
        startDmSegmentFill(items, key, gen, fillBase, fillUrl);
    }

    /** v2.53: what danmaku is on screen right now. */
    private String currentDanmuText() {
        int n = danmuLayer == null ? 0
                : danmuLayer.items.size();
        if (n > 0) {
            String lab = dmCurrentLabel.isEmpty()
                    ? "云端源" : dmCurrentLabel;
            return "当前弹幕：" + lab + " · " + n + "条";
        }
        if (dmCurrentCount > 0
                && !dmCurrentLabel.isEmpty())
            return "当前弹幕：" + dmCurrentLabel + " · "
                    + dmCurrentCount + "条";
        return "当前弹幕：暂无";
    }


    // ---- v3.49 segment fill (24/47min truncation fix) ----
    private static float dmCoverage(
            java.util.List<DmItem> items) {
        float m = 0f;
        if (items != null)
            for (DmItem it : items)
                if (it.time > m) m = it.time;
        return m;
    }

    private static boolean dmIsPreview(String anime,
            String epTitle) {
        String t = (anime == null ? "" : anime) + " "
                + (epTitle == null ? "" : epTitle);
        String[] kw = {"预告", "花絮", "片段", "彩蛋",
                "幕后", "独家", "解说", "速看", "混剪"};
        for (String k : kw) if (t.contains(k)) return true;
        return false;
    }

    private String httpPostJson(String url, String body,
            int timeoutSec) {
        try {
            java.net.HttpURLConnection c =
                    (java.net.HttpURLConnection) new java.net.URL(url)
                            .openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(timeoutSec * 1000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("User-Agent", "ZeroPhone/2.28");
            c.setRequestProperty("Content-Type",
                    "application/json");
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(b); os.close();
            int code = c.getResponseCode();
            java.io.InputStream in = code >= 400
                    ? c.getErrorStream() : c.getInputStream();
            if (in == null) return null;
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return code >= 400 ? null
                    : new String(out.toByteArray(), "UTF-8");
        } catch (Throwable e) { return null; }
    }

    private java.io.File dmFillCacheFile(String epUrl) {
        try {
            byte[] h = java.security.MessageDigest
                    .getInstance("SHA-1")
                    .digest(epUrl.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder("dmseg_");
            for (byte x : h) sb.append(String.format(
                    "%02x", x & 0xff));
            return new java.io.File(act.getCacheDir(),
                    sb + ".xml");
        } catch (Throwable e) { return null; }
    }

    private void dmFillCacheWrite(String epUrl,
            java.util.List<DmItem> items) {
        java.io.File f = dmFillCacheFile(epUrl);
        if (f == null || items == null || items.isEmpty())
            return;
        try {
            StringBuilder sb = new StringBuilder(
                    items.size() * 48);
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
              .append("<i>");
            for (DmItem it : items) {
                sb.append("<d p=\"").append(it.time)
                  .append(',').append(it.mode)
                  .append(",25,")
                  .append(it.color & 0xFFFFFF)
                  .append("\">")
                  .append(it.text.replace("&", "&amp;")
                          .replace("<", "&lt;")
                          .replace(">", "&gt;"))
                  .append("</d>");
            }
            sb.append("</i>");
            java.io.File tmp = new java.io.File(
                    f.getParentFile(), f.getName() + ".tmp");
            java.io.FileOutputStream os =
                    new java.io.FileOutputStream(tmp);
            os.write(sb.toString().getBytes("UTF-8"));
            os.close();
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Throwable ignored) {}
    }

    /** Merge filled items into the live layer without
     *  resetting states of items already on screen. */
    private java.util.List<DmItem> dmMergeFilled(
            java.util.List<DmItem> base,
            java.util.List<DmItem> extra, String key,
            int gen) {
        if (extra == null || extra.isEmpty()) return base;
        float cover = dmCoverage(base);
        java.util.Set<String> tail = new java.util.HashSet<>();
        for (DmItem it : base)
            if (it.time > cover - 120f)
                tail.add(Math.round(it.time * 10) + "|"
                        + it.text);
        java.util.List<DmItem> add =
                new java.util.ArrayList<>();
        for (DmItem it : extra) {
            if (it.time <= cover - 1f) continue;
            if (!tail.add(Math.round(it.time * 10) + "|"
                    + it.text)) continue;
            add.add(it);
        }
        if (add.isEmpty()) return base;
        java.util.List<DmItem> merged =
                new java.util.ArrayList<>(base.size()
                        + add.size());
        merged.addAll(base);
        merged.addAll(add);
        merged.sort((a, b) -> Float.compare(a.time, b.time));
        if (gen != dmGen) return base;
        dmCoverSec = dmCoverage(merged);
        // stats follow the filled data, not the 24min stub
        computeDmStats(merged, key);
        main.post(() -> {
            if (gen != dmGen) return;
            if (danmuLayer != null) {
                danmuLayer.items = merged;
                danmuLayer.invalidate();
            }
            dmCurrentCount = merged.size();
            applyDmStatsUi(key);
        });
        return merged;
    }

    private void startDmSegmentFill(
            final java.util.List<DmItem> initial,
            final String key, final int gen,
            final String base, final String epUrl) {
        if (initial == null || initial.isEmpty()
                || base == null || base.isEmpty()
                || epUrl == null || epUrl.isEmpty()) return;
        new Thread(() -> {
            try {
                java.util.List<DmItem> cur = initial;
                // local filled cache first: a previous
                // fill must not be re-fetched, and the
                // relay's 24min stub never counts as full.
                java.io.File cf = dmFillCacheFile(epUrl);
                if (cf != null && cf.isFile()
                        && cf.length() > 0) {
                    try {
                        byte[] data = new byte[
                                (int) cf.length()];
                        java.io.FileInputStream in =
                                new java.io.FileInputStream(cf);
                        int off = 0, n;
                        while ((n = in.read(data, off,
                                data.length - off)) > 0)
                            off += n;
                        in.close();
                        java.util.List<DmItem> cached =
                                parseDmXml(new String(data,
                                        0, off, "UTF-8"));
                        if (dmCoverage(cached)
                                > dmCoverage(cur) + 60f)
                            cur = dmMergeFilled(cur, cached,
                                    key, gen);
                    } catch (Throwable ignored) {}
                }
                if (gen != dmGen) return;
                String segUrl = base
                        + "/api/v2/comment?url="
                        + java.net.URLEncoder.encode(
                                epUrl, "UTF-8")
                        + "&segmentflag=true&duration=true";
                String body = httpGet(segUrl, 30);
                if (body == null) return;
                java.util.Map<String, Object> root =
                        Json.asMap(Json.parse(body));
                if (root == null) return;
                long videoDur = Json.num(root,
                        "videoDuration");
                java.util.Map<String, Object> comments =
                        Json.asMap(root.get("comments"));
                java.util.List<Object> segList = comments
                        == null ? null : Json.asList(
                                comments.get("segmentList"));
                if (segList == null || segList.isEmpty())
                    return;
                float cover = dmCoverage(cur);
                // already covers the film (or a short ep
                // whose danmaku simply ends early): only
                // fill a clear truncation cliff.
                if (videoDur > 0
                        && cover >= videoDur * 0.82f) {
                    dmFillCacheWrite(epUrl, cur);
                    return;
                }
                if (videoDur <= 0) {
                    long lastEnd = 0;
                    for (Object o : segList) {
                        java.util.Map<String, Object> m =
                                Json.asMap(o);
                        if (m != null) lastEnd = Math.max(
                                lastEnd, Json.num(m,
                                        "segment_end"));
                    }
                    videoDur = lastEnd;
                    if (videoDur <= 0
                            || cover >= videoDur * 0.82f)
                        return;
                }
                // missing segments past current coverage
                final java.util.List<java.util.Map<String,
                        Object>> missing =
                        new java.util.ArrayList<>();
                for (Object o : segList) {
                    java.util.Map<String, Object> m =
                            Json.asMap(o);
                    if (m == null) continue;
                    long st = Json.num(m, "segment_start");
                    if (st >= cover - 15f) missing.add(m);
                }
                if (missing.isEmpty()) return;
                // low concurrency, paced: fill behind
                // playback, never burst 100+ requests.
                final Object lock = new Object();
                final java.util.List<DmItem> pending =
                        new java.util.ArrayList<>();
                final int[] doneSeg = {0};
                final java.util.List<DmItem>[] curBox =
                        new java.util.List[]{cur};
                int workers = 3;
                Thread[] ts = new Thread[workers];
                for (int w = 0; w < workers; w++) {
                    ts[w] = new Thread(() -> {
                        while (gen == dmGen) {
                            java.util.Map<String, Object> seg;
                            synchronized (lock) {
                                if (missing.isEmpty()) return;
                                // nearest to playhead first,
                                // so a seek to 80% fills
                                // there before the middle.
                                float pos = position() / 1000f;
                                float anchor = Math.max(pos,
                                        dmCoverSec);
                                int best = 0;
                                float bd = Float.MAX_VALUE;
                                for (int i = 0;
                                        i < missing.size();
                                        i++) {
                                    float st = Json.num(
                                            missing.get(i),
                                            "segment_start");
                                    float d = Math.abs(
                                            st - anchor);
                                    if (d < bd) {
                                        bd = d; best = i;
                                    }
                                }
                                seg = missing.remove(best);
                            }
                            java.util.List<DmItem> got =
                                    java.util.Collections
                                            .emptyList();
                            for (int attempt = 0;
                                    attempt < 2
                                    && got.isEmpty()
                                    && gen == dmGen;
                                    attempt++) {
                                String xml = httpPostJson(base
                                        + "/api/v2/segmentcomment"
                                        + "?format=xml",
                                        Json.stringify(seg),
                                        30);
                                got = parseDmXml(xml);
                                if (got.isEmpty()) {
                                    try { Thread.sleep(800); }
                                    catch (Throwable ignored) {}
                                }
                            }
                            synchronized (lock) {
                                pending.addAll(got);
                                doneSeg[0]++;
                                if (pending.size() >= 1500
                                        || missing.isEmpty()) {
                                    curBox[0] = dmMergeFilled(
                                            curBox[0],
                                            new java.util
                                                .ArrayList<>(
                                                    pending),
                                            key, gen);
                                    pending.clear();
                                }
                            }
                            try { Thread.sleep(250); }
                            catch (Throwable ignored) {}
                        }
                    }, "hg-dm-fill");
                    ts[w].start();
                }
                for (Thread t : ts) t.join();
                if (gen != dmGen) return;
                synchronized (lock) {
                    if (!pending.isEmpty())
                        curBox[0] = dmMergeFilled(curBox[0],
                                pending, key, gen);
                }
                if (dmCoverage(curBox[0]) > cover + 60f)
                    dmFillCacheWrite(epUrl, curBox[0]);
            } catch (Throwable ignored) {}
        }, "hg-dm-fill-main").start();
    }

    /** Auto-load cloud danmaku for current title+episode
     *  (manual pick stored per title|ep wins). */
    private void maybeAutoLoadDm(boolean force) {
        if (!force && (!danmuOn() || !danmuAutoLoadOn()))
            return;
        String title = dmTitle();
        if (title.isEmpty()) return;
        String key = title + "|" + dmEpisodeNum();
        if (key.equals(dmLoadedKey)
                || key.equals(dmLoadingKey)) return;
        dmLoadingKey = key;
        final String ep = dmEpisodeNum();
        new Thread(() -> {
            try {
                String manual = act.getSharedPreferences(
                        "hg_danmaku", Context.MODE_PRIVATE)
                        .getString("manual_xml|" + key, "");
                if (!manual.isEmpty()) {
                    java.util.List<DmItem> items =
                            parseDmXml(httpGet(manual, 30));
                    if (!items.isEmpty()) {
                        String lab = act.getSharedPreferences(
                                "hg_danmaku",
                                Context.MODE_PRIVATE)
                                .getString("manual_label|"
                                        + key, "");
                        dmCurrentUrl = act
                                .getSharedPreferences(
                                        "hg_danmaku",
                                        Context.MODE_PRIVATE)
                                .getString("manual|" + key,
                                        "");
                        int mi = manual.indexOf(
                                "/api/v2/comment");
                        dmCurrentBase = mi > 0
                                ? manual.substring(0, mi)
                                : DM_BASES[0];
                        setDmItems(items, key, lab);
                        return;
                    }
                }
                for (String base : DM_BASES) {
                    String url = base
                            + "/api/v2/search/episodes?anime="
                            + java.net.URLEncoder.encode(
                                    title, "UTF-8")
                            + (ep.isEmpty() ? ""
                                    : "&episode=" + ep);
                    String body = httpGet(url, 35);
                    if (body == null
                            || !body.contains("\"animes\""))
                        continue;
                    java.util.Map<String, Object> root =
                            Json.asMap(Json.parse(body));
                    java.util.List<Object> animes = root == null
                            ? null : Json.asList(
                                    root.get("animes"));
                    if (animes == null) continue;
                    // v3.49: skip 预告/片段 candidates
                    // (重生 first hit was 重生2正片片段),
                    // probe top 3 by coverage with an
                    // order penalty so a same-name other
                    // year cannot win on coverage alone.
                    java.util.List<String[]> cand =
                            new java.util.ArrayList<>();
                    for (Object ao : animes) {
                        java.util.Map<String, Object> a =
                                Json.asMap(ao);
                        if (a == null) continue;
                        String at = Json.str(a,
                                "animeTitle");
                        java.util.List<Object> eps =
                                Json.asList(a.get("episodes"));
                        if (eps == null) continue;
                        for (Object eo : eps) {
                            java.util.Map<String, Object> e =
                                    Json.asMap(eo);
                            if (e == null) continue;
                            String eu = Json.str(e, "url");
                            String et = Json.str(e,
                                    "episodeTitle");
                            if (eu == null
                                    || !(eu.startsWith("http://")
                                        || eu.startsWith(
                                                "https://"))
                                    || eu.contains(
                                            "__unresolved__")
                                    || (et != null && et.contains(
                                            "待解析"))
                                    || dmIsPreview(at, et))
                                continue;
                            boolean dup = false;
                            for (String[] x : cand)
                                if (x[0].equals(eu))
                                    dup = true;
                            if (!dup) cand.add(new String[]{
                                    eu, at == null ? "" : at});
                            if (cand.size() >= 6) break;
                        }
                        if (cand.size() >= 6) break;
                    }
                    if (cand.isEmpty()) continue;
                    int probe = Math.min(3, cand.size());
                    final java.util.List<DmItem>[] probed =
                            new java.util.List[probe];
                    Thread[] pts = new Thread[probe];
                    for (int i = 0; i < probe; i++) {
                        final int idx = i;
                        pts[i] = new Thread(() -> {
                            try {
                                String xmlUrl = base
                                        + "/api/v2/comment?url="
                                        + java.net.URLEncoder
                                                .encode(cand
                                                        .get(idx)[0],
                                                        "UTF-8")
                                        + "&format=xml";
                                probed[idx] = parseDmXml(
                                        httpGet(xmlUrl, 30));
                            } catch (Throwable ignored) {}
                        }, "hg-dm-probe");
                        pts[i].start();
                    }
                    for (Thread t : pts) t.join();
                    int bestIdx = -1;
                    float bestScore = -1f;
                    for (int i = 0; i < probe; i++) {
                        if (probed[i] == null
                                || probed[i].isEmpty())
                            continue;
                        float score = dmCoverage(probed[i])
                                - i * 600f
                                + Math.min(probed[i].size(),
                                        30000) / 300f;
                        if (score > bestScore) {
                            bestScore = score;
                            bestIdx = i;
                        }
                    }
                    if (bestIdx >= 0) {
                        dmCurrentUrl = cand.get(bestIdx)[0];
                        dmCurrentBase = base;
                        setDmItems(probed[bestIdx], key,
                                dmPlatform(cand
                                        .get(bestIdx)[1]));
                        return;
                    }
                    // probed empty: try the rest in order
                    for (int i = probe; i < cand.size();
                            i++) {
                        String xmlUrl = base
                                + "/api/v2/comment?url="
                                + java.net.URLEncoder.encode(
                                        cand.get(i)[0],
                                        "UTF-8")
                                + "&format=xml";
                        java.util.List<DmItem> items =
                                parseDmXml(httpGet(
                                        xmlUrl, 30));
                        if (!items.isEmpty()) {
                            dmCurrentUrl = cand.get(i)[0];
                            dmCurrentBase = base;
                            setDmItems(items, key,
                                    dmPlatform(cand
                                            .get(i)[1]));
                            return;
                        }
                    }
                }
            } catch (Throwable ignored) {}
            main.post(() -> {
                if (key.equals(dmLoadingKey))
                    dmLoadingKey = "";
                // no cloud data: base view fallback stays
                applyDanmuVisibility();
            });
        }, "hg-dm-auto").start();
    }

    /** Self danmaku renderer: size/color/area/density/
     *  alpha/speed all read live in onDraw. */
    final class DanmuLayer extends View {
        volatile java.util.List<DmItem> items =
                new java.util.ArrayList<>();
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
        // v2.36 boss: 弹幕各种跳. Roots: (1) lane was
        // re-picked every frame by occupancy scan, so one
        // item teleported between rows; (2) cap sampling
        // changed the shown set mid-flight (pop in/out);
        // (3) raw player position updates in steps.
        // Fix: lane assigned once at entry, kept whole
        // flight; over-cap / no-lane items dropped at
        // entry, never appear mid-screen; constant
        // velocity for every item (gap in a lane never
        // closes); smoothed position clock.
        private float smoothPos = -1f;
        private long lastFrameMs = 0;
        private int lastLanes = -1;
        private int laneCursor = 0; // v2.87 spread lanes
        private java.util.List<java.util.List<float[]>>
                occCache; // v3.03 perf reuse
        DanmuLayer() { super(act); setClickable(false); }

        private float smoothedPos() {
            float raw = position() / 1000f;
            long now = android.os.SystemClock
                    .elapsedRealtime();
            if (smoothPos < 0 || lastFrameMs == 0
                    || Math.abs(raw - smoothPos) > 0.45f) {
                // v2.58: big jump = seek (any entry path):
                // re-decide danmaku entry at new clock.
                if (smoothPos >= 0
                        && Math.abs(raw - smoothPos) > 2f)
                    resetDanmuStates();
                smoothPos = raw; // first frame / seek: snap
            } else if (playing()
                    || (speedHold && holdDir < 0)) {
                float dt = (now - lastFrameMs) / 1000f;
                float rate = actualSpeed();
                if (rate <= 0) rate = speed;
                if (speedHold && holdDir < 0) rate = -2f;
                float expected = smoothPos + dt * rate;
                // ease toward the real position: step
                // updates from the player become smooth
                smoothPos = expected
                        + (raw - expected) * 0.25f;
            } else {
                smoothPos += (raw - smoothPos) * 0.5f;
            }
            lastFrameMs = now;
            return smoothPos;
        }

        private float dmTextWidth(DmItem it, float textPx) {
            if (it.twCache < 0 || it.twSize != textPx) {
                it.twCache = paint.measureText(it.text);
                it.twSize = textPx;
            }
            return it.twCache;
        }

        @Override protected void onDraw(
                android.graphics.Canvas c) {
            super.onDraw(c);
            if (!danmuOn() || items.isEmpty()) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // v2.87 boss: 横屏弹幕只在一半显示. The
            // picture already targets the real display
            // in landscape (v2.67: holder may be inset),
            // but danmaku stayed inside the holder box,
            // so it flew in only part of the screen.
            // Landscape: draw in display coordinates,
            // offset by this layer's window position.
            // Portrait unchanged: clipped to the frame.
            int ox = 0, oy = 0;
            try {
                View decor = act.getWindow().getDecorView();
                if (decor.getWidth() > decor.getHeight()
                        && (decor.getWidth() > w
                        || decor.getHeight() > h)) {
                    int[] loc = new int[2];
                    getLocationInWindow(loc);
                    ox = -loc[0]; oy = -loc[1];
                    w = decor.getWidth();
                    h = decor.getHeight();
                }
            } catch (Throwable ignored) {}
            c.save();
            c.translate(ox, oy);
            c.clipRect(0, 0, w, h); // never overflow screen
            // v2.51: shifted danmaku clock (+delay/-early)
            float pos = smoothedPos() - danmuOffsetSec;
            // phone-pixel text size (u fixed), same
            // portrait/fullscreen (v2.32)
            float textPx = (6f + danmuSize * 4f) * u;
            float lineH = textPx * 1.45f;
            float regionH = danmuArea == 0 ? h * 0.25f
                    : danmuArea == 2 ? h : h * 0.5f;
            float regionTop = danmuArea == 3
                    ? h - regionH : 0;
            int lanes = Math.max(1,
                    (int) (regionH / lineH));
            int[] caps = {30, 50, 90, 140};
            int cap = caps[Math.max(0,
                    Math.min(3, danmuDensity))];
            float dur = 9f / Math.max(0.3f, danmuSpeed);
            // constant velocity px/s, same for all items
            float vel = w / dur;
            int[] cols = {0, 0xFFFFFFFF, 0xFFFFD54F,
                    0xFF4DD0E1};
            int forced = cols[Math.max(0,
                    Math.min(3, danmuColor))];
            paint.setTextSize(textPx);
            paint.setTypeface(
                    android.graphics.Typeface.DEFAULT_BOLD);
            if (bigFileMode) paint.setShadowLayer(0, 0, 0, 0);
            else paint.setShadowLayer(dp(2), 0, dp(1),
                    0xCC000000);
            paint.setAlpha(Math.round(
                    255 * Math.max(0.1f,
                            Math.min(1f, danmuAlpha))));
            // lane count changed (rotate / area / size):
            // only items whose lane no longer exists are
            // re-decided; everyone else keeps their lane
            if (lanes != lastLanes) {
                if (lastLanes > 0)
                    for (DmItem it : items)
                        if (it.state == 1
                                && it.laneAssigned >= lanes) {
                            it.state = 0;
                            it.laneAssigned = -1;
                            it.firstAge = -1f;
                        }
                lastLanes = lanes;
            }
            // pass 1: lifecycle + occupied intervals.
            // Old items are skipped without measuring.
            float maxLife = Math.max(5f, dur * 2.2f);
            int shown = 0;
            // v3.03 perf: reuse occupancy lists across
            // frames instead of allocating lanes*3 lists
            // + float[] per shown item every frame.
            if (occCache == null) occCache =
                    new java.util.ArrayList<>();
            while (occCache.size() < lanes * 3)
                occCache.add(new java.util.ArrayList<>());
            for (int i = 0; i < lanes * 3; i++)
                occCache.get(i).clear();
            java.util.List<java.util.List<float[]>> occ =
                    occCache;
            for (DmItem it : items) {
                float age = pos - it.time;
                if (age < 0) {
                    // seeked back before it: fresh entry
                    if (it.state != 0) {
                        it.state = 0;
                        it.laneAssigned = -1;
                        it.firstAge = -1f;
                    }
                    continue;
                }
                if (age > maxLife) { it.state = 3; continue; }
                boolean fixed = it.mode == 4 || it.mode == 5;
                float tw = dmTextWidth(it, textPx);
                float life = fixed ? 5f : (w + tw) / vel;
                if (age > life) { it.state = 3; continue; }
                if (it.state == 1) {
                    shown++;
                    int pool = it.mode == 5 ? lanes
                            : it.mode == 4 ? lanes * 2 : 0;
                    float x = fixed ? (w - tw) / 2f
                            : w - age * vel;
                    int idx = pool + it.laneAssigned;
                    if (idx >= 0 && idx < occ.size())
                        occ.get(idx).add(
                                new float[]{x, x + tw});
                }
            }
            // pass 2: assign newcomers (entry only), draw.
            // Start near the visible window (sorted list).
            int lo = 0, hi = items.size();
            while (lo < hi) {
                int mid = (lo + hi) / 2;
                if (items.get(mid).time < pos - maxLife)
                    lo = mid + 1;
                else hi = mid;
            }
            for (int n = lo; n < items.size(); n++) {
                DmItem it = items.get(n);
                float age = pos - it.time;
                if (age < 0) break; // sorted by time
                boolean fixed = it.mode == 4 || it.mode == 5;
                float tw = dmTextWidth(it, textPx);
                float life = fixed ? 5f : (w + tw) / vel;
                if (age > life) continue;
                float x = fixed ? (w - tw) / 2f
                        : w - age * vel;
                if (it.state == 0 || it.state == 2) {
                    // v2.87 boss: 横屏弹幕只在一半显示.
                    // Root: a newcomer blocked at the
                    // right edge (lane occupied / cap
                    // full) kept retrying (v2.75) and
                    // finally popped in mid-screen once
                    // a slot freed, so the right half
                    // stayed empty and danmaku appeared
                    // from the middle. Normal entry
                    // (first seen at the edge) now waits
                    // only briefly, then drops for good;
                    // only items first seen mid-flight
                    // (seek / late load, v2.74/v2.75)
                    // take the emptiest lane at once.
                    // Lanes are picked round-robin among
                    // free ones instead of always the
                    // top lane, so the chosen area
                    // (上半屏 etc.) is actually used.
                    if (it.firstAge < 0) it.firstAge = age;
                    boolean midFirst = it.firstAge > 1.0f;
                    int pool = it.mode == 5 ? lanes
                            : it.mode == 4 ? lanes * 2 : 0;
                    int lane = -1;
                    if (shown < cap) {
                        for (int k = 0; k < lanes; k++) {
                            int i = (laneCursor + k) % lanes;
                            boolean free = true;
                            for (float[] iv
                                    : occ.get(pool + i)) {
                                if (x < iv[1] + dp(24)
                                        && x + tw
                                                > iv[0]
                                                        - dp(24)) {
                                    free = false; break;
                                }
                            }
                            if (free) { lane = i; break; }
                        }
                    }
                    if (lane < 0) {
                        if (shown == 0
                                || (midFirst && shown < cap)) {
                            int bestLane = 0, bestOcc =
                                    Integer.MAX_VALUE;
                            for (int k = 0; k < lanes; k++) {
                                int i = (laneCursor + k)
                                        % lanes;
                                int occN = occ.get(pool + i)
                                        .size();
                                if (occN < bestOcc) {
                                    bestOcc = occN;
                                    bestLane = i;
                                }
                            }
                            lane = bestLane;
                        } else if (age > (midFirst
                                ? it.firstAge + 2.0f
                                : 0.8f)) {
                            it.state = 3; // dropped at entry
                            continue;
                        } else {
                            it.state = 2; // brief wait, retry
                            continue;
                        }
                    }
                    it.state = 1;
                    it.laneAssigned = lane;
                    laneCursor = lane + 1;
                    shown++;
                    occ.get(pool + lane).add(
                            new float[]{x, x + tw});
                }
                if (it.state != 1) continue;
                if (x + tw < 0 || x > w) continue;
                float y = it.mode == 4
                        ? regionTop + regionH
                                - lineH * it.laneAssigned
                                - textPx * 0.25f
                        : regionTop
                                + lineH * (it.laneAssigned + 1)
                                - textPx * 0.25f;
                paint.setColor(forced != 0
                        ? forced : it.color);
                paint.setAlpha(Math.round(
                        255 * Math.max(0.1f,
                                Math.min(1f, danmuAlpha))));
                c.drawText(it.text, x, y, paint);
            }
            paint.setShadowLayer(0, 0, 0, 0);
            c.restore();
            if (active && (playing() || speedHold
                    || scrubbing))
                postInvalidateOnAnimation();
        }
    }

    /** Loading bars (our proportion, accent). */
    final class LoadBars extends View {
        LoadBars() { super(act); }
        @Override protected void onDraw(
                android.graphics.Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            android.graphics.Paint p =
                    new android.graphics.Paint(
                            android.graphics.Paint
                                    .ANTI_ALIAS_FLAG);
            p.setColor(bigFileMode ? Color.WHITE : accent);
            float bw = w / 5f;
            long now = System.currentTimeMillis();
            for (int i = 0; i < 3; i++) {
                double ph = now / 260.0 + i * 1.1;
                float frac = 0.3f + 0.7f
                        * (float) Math.abs(Math.sin(ph));
                float bh = h * frac;
                float x = bw * (0.5f + i * 1.5f);
                c.drawRoundRect(x, h - bh, x + bw, h,
                        bw / 2f, bw / 2f, p);
            }
            if (getVisibility() == VISIBLE)
                postInvalidateOnAnimation();
        }
    }

    private LinearLayout chipRow(String label, String[] opts,
            int sel, java.util.function.IntConsumer pick) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout lab = iconTitle(6, label, 14);
        lab.setPadding(0, dp(18), 0, dp(8));
        box.addView(lab);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        java.util.List<TextView> chips =
                new java.util.ArrayList<>();
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            // v2.30 boss: 点一个选项不要重新弹窗 -- update
            // chip highlight in place, drawer stays put.
            TextView chip = pill(opts[i], v -> {
                pick.accept(idx);
                saveDanmuPrefs();
                applyDanmuSettings();
                for (int j = 0; j < chips.size(); j++)
                    chips.get(j).setTextColor(j == idx
                            ? (bigFileMode ? Color.WHITE : accent) : Color.WHITE);
            });
            if (i == sel) chip.setTextColor(bigFileMode ? Color.WHITE : accent);
            chips.add(chip);
            LinearLayout.LayoutParams cp =
                    new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) cp.leftMargin = dp(6);
            row.addView(chip, cp);
        }
        box.addView(row);
        return box;
    }

    // ---- manual danmaku source (cloud, same API as TV) ----
    private static final String[] DM_BASES = {
            "https://hg-danmu.pages.dev/87654321",
            "https://xingmu-danmu.h1353244167.workers.dev/87654321"};

    private static class DmCand {
        String anime, epTitle, url, base;
        int count = -1;
        float coverSec = 0f;
        boolean unresolved;
    }

    private String dmTitle() {
        try {
            String t = titleSupplier.get();
            if (t == null) return "";
            return t.replaceAll("\\s*第\\d+集.*$", "").trim();
        } catch (Throwable e) { return ""; }
    }

    private String dmEpisodeNum() {
        try {
            String t = titleSupplier.get();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("第(\\d+)集").matcher(t == null ? "" : t);
            return m.find() ? m.group(1) : "";
        } catch (Throwable e) { return ""; }
    }

    private String httpGet(String url, int timeoutSec) {
        try {
            java.net.HttpURLConnection c =
                    (java.net.HttpURLConnection) new java.net.URL(url)
                            .openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(timeoutSec * 1000);
            c.setRequestProperty("User-Agent", "ZeroPhone/2.28");
            int code = c.getResponseCode();
            java.io.InputStream in = code >= 400
                    ? c.getErrorStream() : c.getInputStream();
            if (in == null) return null;
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return code >= 400 ? null
                    : new String(out.toByteArray(), "UTF-8");
        } catch (Throwable e) { return null; }
    }

    private static String dmPlatform(String anime) {
        if (anime == null) return "弹幕源";
        String low = anime.toLowerCase(java.util.Locale.ROOT);
        if (low.contains("tencent") || anime.contains("腾讯"))
            return "腾讯视频";
        if (low.contains("iqiyi") || anime.contains("爱奇艺"))
            return "爱奇艺";
        if (low.contains("youku") || anime.contains("优酷"))
            return "优酷";
        if (low.contains("mgtv") || anime.contains("芒果"))
            return "芒果TV";
        if (low.contains("bilibili") || anime.contains("哔哩"))
            return "哔哩哔哩";
        if (low.contains("migu") || anime.contains("咪咕"))
            return "咪咕视频";
        if (low.contains("sohu") || anime.contains("搜狐"))
            return "搜狐视频";
        if (low.contains("hongguo") || anime.contains("红果"))
            return "红果短剧";
        if (low.contains("xigua") || anime.contains("西瓜"))
            return "西瓜视频";
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)from\\s*(\\S+)").matcher(anime);
        return m.find() ? m.group(1) : "云端源";
    }

    private String dmCommentUrl(DmCand c) {
        try {
            return c.base + "/api/v2/comment?url="
                    + java.net.URLEncoder.encode(c.url, "UTF-8")
                    + "&format=xml";
        } catch (Throwable e) { return ""; }
    }

    private int dmFetchCount(DmCand c) {
        String xml = httpGet(dmCommentUrl(c), 30);
        if (xml == null) { c.count = -2; return -2; }
        int n = 0, i = 0;
        float cover = 0f;
        java.util.regex.Matcher mm = java.util.regex.Pattern
                .compile("<d p=\"([0-9.]+),").matcher(xml);
        while (mm.find()) {
            n++;
            try {
                float t = Float.parseFloat(mm.group(1));
                if (t > cover) cover = t;
            } catch (Throwable ignored) {}
        }
        c.coverSec = cover;
        c.count = n > 0 ? n : -2;
        return c.count;
    }

    private void openDmSourceList(LinearLayout box) {
        box.removeAllViews();
        TextView status = text("正在搜索弹幕源…", 13,
                0xFFCFC9DE, false);
        status.setPadding(0, dp(10), 0, dp(6));
        box.addView(status);
        final String title = dmTitle();
        final String ep = dmEpisodeNum();
        final String key = title + "|" + ep;
        dmCurrentUrl = act.getSharedPreferences("hg_danmaku",
                Context.MODE_PRIVATE).getString("manual|" + key, "");
        new Thread(() -> {
            java.util.List<DmCand> cands = new java.util.ArrayList<>();
            for (String base : DM_BASES) {
                try {
                    String url = base
                            + "/api/v2/search/episodes?anime="
                            + java.net.URLEncoder.encode(title, "UTF-8")
                            + (ep.isEmpty() ? "" : "&episode=" + ep);
                    String body = httpGet(url, 35);
                    if (body == null || !body.contains("\"animes\""))
                        continue;
                    java.util.Map<String, Object> root =
                            Json.asMap(Json.parse(body));
                    java.util.List<Object> animes = root == null
                            ? null : Json.asList(root.get("animes"));
                    if (animes == null) continue;
                    for (Object ao : animes) {
                        java.util.Map<String, Object> a =
                                Json.asMap(ao);
                        if (a == null) continue;
                        String at = Json.str(a, "animeTitle");
                        java.util.List<Object> eps =
                                Json.asList(a.get("episodes"));
                        if (eps == null) continue;
                        for (Object eo : eps) {
                            java.util.Map<String, Object> e =
                                    Json.asMap(eo);
                            if (e == null) continue;
                            String eu = Json.str(e, "url");
                            if (eu == null || eu.isEmpty()) continue;
                            boolean dup = false;
                            for (DmCand x : cands)
                                if (eu.equals(x.url)) dup = true;
                            if (dup) continue;
                            DmCand c = new DmCand();
                            c.anime = at;
                            c.epTitle = Json.str(e, "episodeTitle");
                            c.url = eu; c.base = base;
                            c.unresolved = (c.epTitle != null
                                    && c.epTitle.contains("待解析"))
                                    || eu.contains("__unresolved__")
                                    || !(eu.startsWith("http://")
                                            || eu.startsWith("https://"));
                            cands.add(c);
                        }
                    }
                    if (!cands.isEmpty()) break;
                } catch (Throwable ignored) {}
            }
            cands.sort((x, y) -> Boolean.compare(
                    x.unresolved, y.unresolved));
            main.post(() -> {
                if (drawer.getVisibility() != VISIBLE) return;
                box.removeAllViews();
                if (cands.isEmpty()) {
                    box.addView(text("没找到弹幕源，可稍后再试",
                            13, 0xFFCFC9DE, false));
                    return;
                }
                LinearLayout head = iconTitle(25,
                        "选择弹幕源（共" + cands.size()
                        + "个，点选切换本集）", 13);
                head.setPadding(0, dp(10), 0, dp(8));
                box.addView(head);
                // v2.53 boss: 源列表里也要有当前弹幕,
                // pinned first even if auto-matched source
                // is not among the candidates.
                LinearLayout curRow = iconPill(16,
                        currentDanmuText(),
                        v -> showHint("已是当前弹幕"));
                curRow.setBackground(plainGlass(18));
                ((TextView) curRow.getChildAt(1))
                        .setTextColor(bigFileMode ? Color.WHITE : accent);
                ((TextView) curRow.getChildAt(1))
                        .setSingleLine(false);
                curRow.setGravity(Gravity.START
                        | Gravity.CENTER_VERTICAL);
                box.addView(curRow,
                        new LinearLayout.LayoutParams(-1, -2));
                java.util.List<TextView> rows =
                        new java.util.ArrayList<>();
                for (DmCand c : cands) {
                    boolean curDm = c.url != null
                            && c.url.equals(dmCurrentUrl);
                    LinearLayout row = iconPill(
                            curDm ? 16 : 17, dmRowText(c),
                            v -> pickDmSource(c, key));
                    row.setBackground(plainGlass(18));
                    row.setGravity(Gravity.START
                            | Gravity.CENTER_VERTICAL);
                    TextView rowText =
                            (TextView) row.getChildAt(1);
                    rowText.setSingleLine(false);
                    LinearLayout.LayoutParams rp =
                            new LinearLayout.LayoutParams(-1, -2);
                    rp.topMargin = dp(6);
                    box.addView(row, rp);
                    rows.add(rowText);
                }
                // probe real counts for top sources in parallel
                java.util.List<DmCand> top =
                        new java.util.ArrayList<>();
                for (DmCand c : cands)
                    if (!c.unresolved && top.size() < 6) top.add(c);
                for (DmCand c : top) {
                    new Thread(() -> {
                        dmFetchCount(c);
                        main.post(() -> {
                            int i = cands.indexOf(c);
                            if (i >= 0 && i < rows.size())
                                rows.get(i).setText(dmRowText(c));
                        });
                    }, "hg-dm-count").start();
                }
            });
        }, "hg-dm-search").start();
    }

    private String dmRowText(DmCand c) {
        boolean cur = c.url != null && c.url.equals(dmCurrentUrl);
        String cnt = c.unresolved ? "待解析·暂不可用"
                : c.count > 0 ? c.count + "条弹幕"
                        + (c.coverSec > 0
                                ? " · 覆盖到"
                                        + Math.round(
                                                c.coverSec
                                                        / 60f)
                                        + "分钟"
                                : "")
                : c.count == -2 ? "暂无弹幕·点选重试" : "探测中…";
        return (cur ? "当前使用 · " : "")
                + dmPlatform(c.anime) + " · " + c.anime
                + " · " + c.epTitle + " · " + cnt;
    }

    private void pickDmSource(DmCand c, String key) {
        if (c.unresolved) {
            showHint("该源待解析，暂无弹幕");
            return;
        }
        showHint("正在加载 " + dmPlatform(c.anime) + " 弹幕…");
        // v2.53 boss: 显示已切换650条,画面却没弹幕. Root:
        // count came from one fetch, rendering from a
        // SECOND fetch whose failure/empty was swallowed,
        // yet 已切换 + manual save happened regardless.
        // Now one fetch, parsed, retried once; only a
        // non-empty parsed list switches/saves/toasts,
        // and the toast count is the parsed size.
        new Thread(() -> {
            java.util.List<DmItem> items = parseDmXml(
                    httpGet(dmCommentUrl(c), 30));
            if (items.isEmpty())
                items = parseDmXml(
                        httpGet(dmCommentUrl(c), 30));
            final java.util.List<DmItem> got = items;
            main.post(() -> {
                if (got.isEmpty()) {
                    showHint(dmPlatform(c.anime)
                            + " 加载失败，未切换，可选其他源");
                    return;
                }
                try {
                    setDanmuShow(true);
                    Setting.putDanmakuLoad(false); // v2.33 base off
                } catch (Throwable ignored) {}
                dmCurrentUrl = c.url;
                dmCurrentBase = c.base;
                act.getSharedPreferences("hg_danmaku",
                        Context.MODE_PRIVATE).edit()
                        .putString("manual_xml|" + key,
                                dmCommentUrl(c))
                        .putString("manual|" + key, c.url)
                        .putString("manual_label|" + key,
                                dmPlatform(c.anime))
                        .apply();
                setDmItems(got, key, dmPlatform(c.anime));
                showHint("已切换弹幕源：" + dmPlatform(c.anime)
                        + " · " + got.size() + "条弹幕");
                closeDrawer();
            });
        }, "hg-dm-pick").start();
    }

    /** v2.28 boss: 弹幕设置图标 -> 玻璃抽屉: 开关/手动选源/
     *  大小/颜色/位置/数量/透明度/速度, 真生效并记住.
     *  竖屏全屏同一控制条入口. */
    // ---------- v2.37 boss: 手机没有换源功能 ----------
    // Entry sits right of the 线路 title in the skin detail
    // (boss placement). Base cross-site search does the work
    // (HgVideoActivity.startSourceSearch/sourceCards/
    // pickSource); this drawer only lists and picks, so
    // playback never jumps until the user taps a source.

    private boolean callSourceSearch(boolean force) {
        try {
            java.lang.reflect.Method m = act.getClass()
                    .getMethod("startSourceSearch", boolean.class);
            Object r = m.invoke(act, force);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) { return false; }
    }

    @SuppressWarnings("unchecked")
    private java.util.List<String[]> callSourceCards() {
        try {
            java.lang.reflect.Method m = act.getClass()
                    .getMethod("sourceCards");
            Object r = m.invoke(act);
            if (r instanceof java.util.List)
                return (java.util.List<String[]>) r;
        } catch (Throwable ignored) {}
        return java.util.Collections.emptyList();
    }

    private String callSourceMeta() {
        try {
            Object r = act.getClass()
                    .getMethod("sourceMeta").invoke(act);
            return r == null ? "" : r.toString();
        } catch (Throwable t) { return ""; }
    }

    private void callLoadPoster(ImageView iv, String url) {
        try {
            act.getClass().getMethod("loadSourcePoster",
                    ImageView.class, String.class)
                    .invoke(act, iv, url);
        } catch (Throwable ignored) {}
    }

    private boolean callPickSource(int i) {
        // v2.85: any source switch gets a grace window so
        // auto-switch never fights a switch in flight.
        autoSwitchGraceUntil =
                System.currentTimeMillis() + 12000;
        stallSince = 0;
        try {
            java.lang.reflect.Method m = act.getClass()
                    .getMethod("pickSource", int.class);
            Object r = m.invoke(act, i);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable t) { return false; }
    }

    // v2.37 boss: 卡片标清晰度/集数/更新时间. Base Vod
    // bean has no such fields; parse name+remarks, and
    // say 未知 plainly instead of inventing values.
    private static String parseClarity(String name,
                                       String remark) {
        String s = (name + " " + remark).toUpperCase(
                java.util.Locale.ROOT);
        String[][] table = {
                {"8K", "8K"}, {"4K", "4K"}, {"2160P", "4K"},
                {"1080P", "1080P"}, {"720P", "720P"},
                {"蓝光", "蓝光"}, {"臻彩", "臻彩"},
                {"HDR", "HDR"}, {"超清", "超清"},
                {"高清", "高清"}, {"HD", "HD"},
                {"标清", "标清"}, {"TC", "TC"}, {"TS", "TS"}};
        for (String[] t : table)
            if (s.contains(t[0])) return t[1];
        return "清晰度未知";
    }

    private static String parseEpisodes(String name,
                                        String remark) {
        String s = remark + " " + name;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(更新至|更至|更新到)\\s*(\\d+)\\s*([集话期])")
                .matcher(s);
        if (m.find()) return "更新至" + m.group(2) + m.group(3);
        m = java.util.regex.Pattern
                .compile("(全|共)\\s*(\\d+)\\s*([集话期])")
                .matcher(s);
        if (m.find()) return "全" + m.group(2) + m.group(3);
        m = java.util.regex.Pattern
                .compile("(\\d+)\\s*([集话期])(完|全)?")
                .matcher(remark);
        if (m.find()) return m.group(1) + m.group(2);
        if (remark.contains("完结")) return "已完结";
        return "集数未知";
    }

    private static String parseUpdate(String name,
                                      String remark) {
        String s = remark + " " + name;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(20\\d{2})[-/.](\\d{1,2})[-/.](\\d{1,2})")
                .matcher(s);
        if (m.find())
            return m.group(1) + "-" + m.group(2)
                    + "-" + m.group(3) + " 更新";
        m = java.util.regex.Pattern
                .compile("(\\d{1,2})[-/.](\\d{1,2})\\s*更新")
                .matcher(s);
        if (m.find())
            return m.group(1) + "-" + m.group(2) + " 更新";
        return "更新时间未知";
    }

    /** v2.39 boss: chips wrap to next line instead of
     *  being clipped at the card edge. */
    private static final class ChipFlow extends ViewGroup {
        private final int gap;
        ChipFlow(Context c, int gap) { super(c); this.gap = gap; }
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec)
                    - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0, widest = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                measureChild(ch, wSpec, hSpec);
                int cw = ch.getMeasuredWidth();
                int chh = ch.getMeasuredHeight();
                if (x > 0 && x + gap + cw > maxW) {
                    widest = Math.max(widest, x);
                    y += rowH + gap; x = 0; rowH = 0;
                }
                if (x > 0) x += gap;
                x += cw; rowH = Math.max(rowH, chh);
            }
            widest = Math.max(widest, x);
            setMeasuredDimension(
                    resolveSize(widest + getPaddingLeft()
                            + getPaddingRight(), wSpec),
                    resolveSize(y + rowH + getPaddingTop()
                            + getPaddingBottom(), hSpec));
        }
        @Override protected void onLayout(boolean changed,
                int l, int t, int r, int b) {
            int maxW = r - l - getPaddingLeft() - getPaddingRight();
            int x = getPaddingLeft(), y = getPaddingTop(), rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                int cw = ch.getMeasuredWidth();
                int chh = ch.getMeasuredHeight();
                if (x > getPaddingLeft()
                        && x - getPaddingLeft() + gap + cw > maxW) {
                    y += rowH + gap; x = getPaddingLeft(); rowH = 0;
                }
                if (x > getPaddingLeft()) x += gap;
                ch.layout(x, y, x + cw, y + chh);
                x += cw; rowH = Math.max(rowH, chh);
            }
        }
    }

    private TextView sourceChip(String s, boolean accentChip) {
        TextView t = text(s, 11, accentChip
                ? 0xFFFFFFFF : 0xFFD9D6E2, accentChip);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(accentChip ? glass(999)
                : plainGlass(999));
        if (accentChip) t.setTextColor(bigFileMode ? Color.WHITE : accent);
        return t;
    }

    public boolean isSourceSheetOpen() {
        return sourceSheet != null
                && sourceSheet.getParent() != null;
    }

    public void closeSourceSheet() {
        sourceGen++; // stop 换源 polling
        boolean wasOpen = isSourceSheetOpen();
        removeSourceSheet(true);
        // v2.75: controls were hidden under the sheet;
        // bring them back once it has slid away so
        // they never overlap the closing popup.
        if (wasOpen && !isPopupOpen())
            main.postDelayed(
                    this::restoreControlsAfterPopup, 300);
        else
            scheduleHide();
    }

    private void removeSourceSheet(boolean animate) {
        if (sourceSheet == null) return;
        final FrameLayout sheet = sourceSheet;
        final LinearLayout box = sourceSheetBox;
        sourceSheet = null;
        sourceSheetBox = null;
        Runnable detach = () -> {
            if (sheet.getParent() instanceof ViewGroup)
                ((ViewGroup) sheet.getParent())
                        .removeView(sheet);
        };
        if (animate && box != null && box.getHeight() > 0) {
            sheet.animate().alpha(0f).setDuration(260).start();
            box.animate().translationY(box.getHeight())
                    .setDuration(280)
                    .setInterpolator(
                            new android.view.animation
                                    .PathInterpolator(
                                            0.22f, 1f, 0.36f, 1f))
                    .withEndAction(detach).start();
        } else {
            detach.run();
        }
    }

    /** v2.38 boss: 换源弹窗不要在播放框里 -- bottom sheet
     *  on the activity decor view, full screen width,
     *  sliding up over the detail page (portrait player
     *  frame no longer confines it). */
    public void openSourceDrawer() {
        if (drawer != null) drawer.setVisibility(GONE);
        removeSourceSheet(false);
        hideControlsForPopup(); // v2.75 换源弹窗同理
        final int gen = ++sourceGen;
        ViewGroup decor = (ViewGroup) act.getWindow()
                .getDecorView();
        sourceSheet = new FrameLayout(act);
        sourceSheet.setBackgroundColor(bigFileMode ? 0x99000000 : 0x80030306);
        sourceSheet.setOnClickListener(
                v -> closeSourceSheet());
        sourceSheetBox = new LinearLayout(act);
        sourceSheetBox.setOrientation(LinearLayout.VERTICAL);
        sourceSheetBox.setBackground(sheetGlass(26));
        sourceSheetBox.setElevation(dp(24));
        sourceSheetBox.setPadding(dp(18), dp(10),
                dp(18), dp(20));
        sourceSheetBox.setOnClickListener(v -> {});
        // drag handle
        View handle = new View(act);
        handle.setBackground(plainGlass(999));
        LinearLayout.LayoutParams handleLp =
                new LinearLayout.LayoutParams(dp(44), dp(5));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(12);
        sourceSheetBox.addView(handle, handleLp);
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(19, "换源", 18),
                new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(closePill(v -> closeSourceSheet()));
        sourceSheetBox.addView(head);
        int screenW = decor.getWidth() > 0 ? decor.getWidth()
                : act.getResources().getDisplayMetrics()
                        .widthPixels;
        int screenH = decor.getHeight() > 0
                ? decor.getHeight()
                : act.getResources().getDisplayMetrics()
                        .heightPixels;
        boolean landscape = screenW > screenH;
        int sheetH = Math.round(screenH
                * (landscape ? 0.86f : 0.74f));
        FrameLayout.LayoutParams boxLp =
                new FrameLayout.LayoutParams(-1, sheetH,
                        Gravity.BOTTOM);
        sourceSheet.addView(sourceSheetBox, boxLp);
        decor.addView(sourceSheet,
                new ViewGroup.LayoutParams(-1, -1));
        main.removeCallbacks(hideRunnable);
        sourceSheetBox.setTranslationY(sheetH);
        sourceSheetBox.animate().translationY(0)
                .setDuration(380)
                .setInterpolator(
                        new android.view.animation
                                .PathInterpolator(
                                        0.22f, 1f, 0.36f, 1f))
                .start();
        TextView status = text("正在跨接口搜索同名源…",
                13.5f, 0xFFCFC9DE, false);
        status.setPadding(0, dp(14), 0, dp(4));
        sourceSheetBox.addView(status);
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(6), 0, dp(6));
        sv.addView(col);
        sourceSheetBox.addView(sv,
                new LinearLayout.LayoutParams(-1, 0, 1f));
        // Douban rating: same title for every source,
        // fetched once, filled into cards when it lands.
        final String[] rating = {""};
        final java.util.List<TextView> ratingViews =
                new java.util.ArrayList<>();
        String meta = callSourceMeta();
        String[] parts = meta.split("\\|", -1);
        final String title0 = parts.length > 0 ? parts[0] : "";
        final String year0 = parts.length > 1 ? parts[1] : "";
        if (!title0.isEmpty()) {
            new Thread(() -> {
                try {
                    DoubanArt.Info info = DoubanArt.fetchInfo(
                            title0, year0);
                    final String r = info == null ? ""
                            : info.rating;
                    main.post(() -> {
                        if (gen != sourceGen) return;
                        rating[0] = r == null ? "" : r.trim();
                        for (TextView tv : ratingViews)
                            tv.setText(rating[0].isEmpty()
                                    ? "暂无评分"
                                    : rating[0] + " 豆瓣评分");
                    });
                } catch (Throwable ignored) {}
            }, "hg-source-rating").start();
        }
        LinearLayout again = iconPill(24, "重新搜索", v -> {
            callSourceSearch(true);
            status.setText("正在跨接口搜索同名源…");
            col.removeAllViews();
            ratingViews.clear();
            pollSources(gen, status, col, rating,
                    ratingViews, 0, "");
        });
        again.setBackground(plainGlass(999));
        LinearLayout.LayoutParams againLp =
                new LinearLayout.LayoutParams(-1, -2);
        againLp.topMargin = dp(10);
        sourceSheetBox.addView(again, againLp);
        boolean fresh = callSourceSearch(false);
        if (!fresh && !callSourceCards().isEmpty())
            status.setText("已找到其他源，点选切换");
        pollSources(gen, status, col, rating, ratingViews,
                0, "");
    }

    /** Poll base search results; rebuild grouped glass
     *  cards only when the result set changes. ~60s cap. */
    private void pollSources(int gen, TextView status,
                             LinearLayout col, String[] rating,
                             java.util.List<TextView> ratingViews,
                             int tick, String lastSig) {
        if (gen != sourceGen || !isSourceSheetOpen()) return;
        java.util.List<String[]> cards = callSourceCards();
        StringBuilder sigB = new StringBuilder();
        for (String[] c : cards)
            sigB.append(java.util.Arrays.toString(c));
        String sig = sigB.toString();
        if (!sig.equals(lastSig)) {
            col.removeAllViews();
            ratingViews.clear();
            // classify by interface source, keep base order
            java.util.LinkedHashMap<String,
                    java.util.List<Integer>> groups =
                    new java.util.LinkedHashMap<>();
            for (int i = 0; i < cards.size(); i++) {
                String site = cards.get(i)[0].isEmpty()
                        ? "未知接口" : cards.get(i)[0];
                groups.computeIfAbsent(site,
                        k -> new java.util.ArrayList<>())
                        .add(i);
            }
            boolean firstGroup = true;
            for (java.util.Map.Entry<String,
                    java.util.List<Integer>> e
                    : groups.entrySet()) {
                LinearLayout head = iconText(27,
                        e.getKey() + "  ·  "
                        + e.getValue().size() + " 个源",
                        13, accent, true);
                LinearLayout.LayoutParams headLp =
                        new LinearLayout.LayoutParams(-1, -2);
                headLp.topMargin = dp(firstGroup ? 4 : 16);
                headLp.bottomMargin = dp(8);
                head.setPadding(dp(2), 0, 0, 0);
                col.addView(head, headLp);
                firstGroup = false;
                for (int pos : e.getValue()) {
                    col.addView(sourceCard(cards.get(pos),
                            pos, rating, ratingViews));
                }
            }
            if (!cards.isEmpty())
                status.setText("已找到 " + cards.size()
                        + " 个源，点选切换");
        }
        if (tick >= 75) {
            status.setText(cards.isEmpty()
                    ? "没找到其他源，可点重新搜索"
                    : "已找到 " + cards.size()
                            + " 个源，点选切换");
            return;
        }
        final String nextSig = sig;
        main.postDelayed(() -> pollSources(gen, status, col,
                rating, ratingViews, tick + 1, nextSig), 800);
    }

    /** One glass source card: poster + title + rating +
     *  clarity/episodes/update chips (no source name, v2.39). */
    private View sourceCard(String[] c, int pos,
                            String[] rating,
                            java.util.List<TextView> ratingViews) {
        // c: site,name,pic,year,remarks,area/type,current,lines
        boolean current = "1".equals(c[6]);
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(plainGlass(16));
        card.setElevation(dp(6));
        card.setPadding(dp(10), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams cardLp =
                new LinearLayout.LayoutParams(-1, -2);
        cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);
        ImageView poster = new ImageView(act);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(plainGlass(10));
        poster.setClipToOutline(true);
        poster.setOutlineProvider(
                new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(View v,
                            android.graphics.Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(),
                                v.getHeight(), dp(10));
                    }
                });
        card.addView(poster, new LinearLayout.LayoutParams(
                dp(54), dp(72)));
        callLoadPoster(poster, c[2]);
        LinearLayout right = new LinearLayout(act);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightLp =
                new LinearLayout.LayoutParams(0, -2, 1f);
        rightLp.leftMargin = dp(12);
        card.addView(right, rightLp);
        LinearLayout titleRow = new LinearLayout(act);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(c[1].isEmpty() ? "未命名"
                : c[1], 14.5f, Color.WHITE, true);
        title.setSingleLine(true);
        title.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        titleRow.addView(title,
                new LinearLayout.LayoutParams(0, -2, 1f));
        if (current) {
            LinearLayout badge = iconText(16, "当前源",
                    11, accent, true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(glass(999));
            LinearLayout.LayoutParams badgeLp =
                    new LinearLayout.LayoutParams(-2, -2);
            badgeLp.leftMargin = dp(8);
            titleRow.addView(badge, badgeLp);
        }
        right.addView(titleRow);
        LinearLayout rateRow = iconText(18,
                rating[0].isEmpty() ? "暂无评分"
                        : rating[0] + " 豆瓣评分",
                12, 0xFFF5C518, true);
        rateRow.setPadding(0, dp(4), 0, 0);
        ratingViews.add((TextView) rateRow.getChildAt(1));
        right.addView(rateRow);
        String metaLine = c[3]
                + (c[5].isEmpty() ? ""
                        : (c[3].isEmpty() ? "" : " · ") + c[5]);
        if (!metaLine.isEmpty()) {
            TextView meta = text(metaLine, 11.5f,
                    0xFFA7A5B3, false);
            meta.setSingleLine(true);
            meta.setEllipsize(
                    android.text.TextUtils.TruncateAt.END);
            meta.setPadding(0, dp(3), 0, 0);
            right.addView(meta);
        }
        // v2.39 boss: 每条不要显示源名, 上面已有源名分组;
        // 后面没显示完整的显示全 -> chips wrap, never clip.
        ChipFlow chips = new ChipFlow(act, dp(6));
        chips.setPadding(0, dp(7), 0, 0);
        String[] chipTexts = {
                parseClarity(c[1], c[4]),
                parseEpisodes(c[1], c[4]),
                // v2.39 boss: 更新时间换线路数量
                c.length > 7 && !c[7].isEmpty()
                        ? c[7] + " 条线路" : "线路未知"};
        for (String chipText : chipTexts)
            chips.addView(sourceChip(chipText, false));
        right.addView(chips);
        card.setOnClickListener(v -> {
            if (current) {
                showHint("已是当前源");
            } else if (callPickSource(pos)) {
                closeSourceSheet();
                showHint("正在切换源…");
            } else {
                showHint("切换失败，请重试");
            }
        });
        return card;
    }

    /** v2.33 boss: 画面调节, 真生效记住. 0适配FIT 4填充ZOOM
     *  3拉伸FILL (ExoPlayerView resize modes). */
    private void openScaleDrawer() {
        openDrawer("画面调节");
        int cur = act.getSharedPreferences("hg_phone",
                Context.MODE_PRIVATE).getInt("resize_mode", 0);
        // v2.69 boss: 把智能铺满删掉, 只留适配/填充/拉伸.
        // Old smart (5) migrates to 适配 in HgVideoActivity.
        if (cur == 5) cur = 0;
        String[] names = {"适配（完整画面，字幕不裁）",
                "填充（铺满屏幕，边缘裁切）",
                "拉伸（铺满屏幕，画面变形）"};
        int[] modes = {0, 4, 3};
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        java.util.List<IconView> rows =
                new java.util.ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            final int mode = modes[i];
            LinearLayout row = iconPill(
                    mode == cur ? 16 : 17, names[i], v -> {
                act.getSharedPreferences("hg_phone",
                        Context.MODE_PRIVATE).edit()
                        .putInt("resize_mode", mode).apply();
                try {
                    java.lang.reflect.Method m = act.getClass()
                            .getDeclaredMethod("applyResizeMode",
                                    int.class);
                    m.setAccessible(true);
                    m.invoke(act, mode);
                } catch (Throwable ignored) {}
                for (int j = 0; j < rows.size(); j++) {
                    rows.get(j).kind = modes[j] == mode
                            ? 16 : 17;
                    rows.get(j).invalidate();
                }
                showHint("画面：" + (mode == 0 ? "适配"
                        : mode == 4 ? "填充" : "拉伸"));
            });
            rows.add((IconView) row.getChildAt(0));
            row.setGravity(Gravity.START
                    | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(14);
            col.addView(row, lp);
        }
        drawerBox.addView(col);
    }

   
// ---------- v2.85 弹幕高能时刻 + 热词云 ----------
// Stats are computed from the exact items being
// rendered (setDmItems entry), so manual danmaku
// source picks and episode changes stay in sync.
// No danmaku -> no marks, no hot pill, no fake data.

private void computeDmStats(java.util.List<DmItem> items,
String key) {
dmStatsKey = key;
if (items == null || items.size() < 30) {
dmPeaks = java.util.Collections.emptyList();
dmHotWords = java.util.Collections.emptyList();
return;
}
// --- peaks: 20s bins, smoothed, local maxima ---
float maxT = items.get(items.size() - 1).time;
int bins = Math.max(1, (int) (maxT / 20f) + 1);
int[] cnt = new int[bins];
for (DmItem it: items) {
int b = (int) (it.time / 20f);
if (b >= 0 && b < bins) cnt[b]++;
}
double mean = items.size() * 1.0 / bins;
java.util.List<float[]> cand = new java.util.ArrayList<>();
float maxSmooth = 1f;
for (int i = 0; i < bins; i++) {
float sm = cnt[i] * 2f
+ (i > 0? cnt[i - 1]: 0)
+ (i < bins - 1? cnt[i + 1]: 0);
if (sm > maxSmooth) maxSmooth = sm;
boolean localMax = (i == 0 || sm >= cnt[i - 1] * 2f
+ (i > 1? cnt[i - 2]: 0) + cnt[i])
&& (i == bins - 1 || sm >= cnt[i + 1] * 2f
+ cnt[i] + (i < bins - 2? cnt[i + 2]: 0));
if (localMax && cnt[i] >= Math.max(8, mean * 1.7))
cand.add(new float[]{i * 20f + 10f,
cnt[i] + (i > 0? cnt[i - 1]: 0)
+ (i < bins - 1? cnt[i + 1]: 0),
sm});
}
cand.sort((a, b) -> Float.compare(b[2], a[2]));
java.util.List<float[]> peaks = new java.util.ArrayList<>();
for (float[] c: cand) {
if (peaks.size() >= 8) break;
boolean far = true;
for (float[] q: peaks)
if (Math.abs(q[0] - c[0]) < 60f) far = false;
if (far) peaks.add(new float[]{c[0], c[1],
Math.min(1f, c[2] / maxSmooth)});
}
peaks.sort((a, b) -> Float.compare(a[0], b[0]));
dmPeaks = peaks;
// --- hot words: exact repeats + CJK n-grams ---
java.util.Map<String, float[]> exact =
new java.util.HashMap<>(); // count, firstSec
java.util.Map<String, float[]> gram =
new java.util.HashMap<>();
String stop = "的了是我你他她它这那就都也和与在有没很太真个们么吧啊呢哦嗯";
int stride = items.size() > 15000
? items.size() / 15000 + 1: 1;
for (int idx = 0; idx < items.size(); idx += stride) {
DmItem it = items.get(idx);
String t = normalizeDmText(it.text);
if (t.length() < 2) continue;
if (t.length() <= 12) {
float[] v = exact.get(t);
if (v == null) exact.put(t,
new float[]{1, it.time});
else v[0]++;
}
String g = t.length() > 24
? t.substring(0, 24): t;
java.util.Set<String> seen =
new java.util.HashSet<>();
for (int len = 2; len <= 4; len++)
for (int i = 0; i + len <= g.length(); i++) {
String w = g.substring(i, i + len);
if (!isCjkWord(w, stop) ||!seen.add(w))
continue;
float[] v = gram.get(w);
if (v == null) gram.put(w,
new float[]{1, it.time});
else v[0]++;
}
}
java.util.List<Object[]> all = new java.util.ArrayList<>();
for (java.util.Map.Entry<String, float[]> e
: exact.entrySet())
if (e.getValue()[0] >= 3)
all.add(new Object[]{e.getKey(),
(int) e.getValue()[0], e.getValue()[1], Boolean.TRUE});
for (java.util.Map.Entry<String, float[]> e
: gram.entrySet())
if (e.getValue()[0] >= 4)
all.add(new Object[]{e.getKey(),
(int) e.getValue()[0], e.getValue()[1], Boolean.FALSE});
all.sort((a, b) -> Float.compare(
hotScore(b), hotScore(a)));
java.util.List<Object[]> hot = new java.util.ArrayList<>();
for (Object[] w: all) {
if (hot.size() >= 24) break;
String word = (String) w[0];
boolean dup = false;
for (Object[] q: hot) {
String qw = (String) q[0];
// drop fragments of an accepted longer word
// and near-duplicate substrings either way
if (qw.contains(word) || word.contains(qw)) {
dup = true;
break;
}
}
if (!dup) hot.add(w);
}
dmHotWords = hot;
}

private static float hotScore(Object[] w) {
String word = (String) w[0];
int count = (Integer) w[1];
float exactBonus = w.length > 3 && Boolean.TRUE.equals(w[3]) ? 1.3f : 1f;
return count * exactBonus * (1f + 0.35f * (word.length() - 2));
}

private static boolean isCjkWord(String w, String stop) {
for (int i = 0; i < w.length(); i++) {
char c = w.charAt(i);
if (c < 0x4E00 || c > 0x9FFF) return false;
if (stop.indexOf(c) >= 0) return false;
}
return true;
}

private static String normalizeDmText(String t) {
if (t == null) return "";
StringBuilder sb = new StringBuilder();
char prev = 0;
int run = 0;
for (int i = 0; i < t.length(); i++) {
char c = t.charAt(i);
if (Character.isWhitespace(c)) continue;
if (c == prev) {
if (++run > 3) continue;
} else {
prev = c;
run = 1;
}
sb.append(c);
}
String s = sb.toString();
while (s.length() > 0 && "。！？!?~…、,，.·"
.indexOf(s.charAt(s.length() - 1)) >= 0)
s = s.substring(0, s.length() - 1);
return s;
}

private String dmCurrentKey() {
return dmTitle() + "|" + dmEpisodeNum();
}

private void applyDmStatsUi(String key) {
peakDurApplied = -1; // force mark recompute
boolean show = key!= null && key.equals(dmCurrentKey())
&& danmuLayer!= null
&&!danmuLayer.items.isEmpty()
&& (!dmHotWords.isEmpty() ||!dmPeaks.isEmpty());
if (hotBtn!= null)
hotBtn.setVisibility(show? VISIBLE: GONE);
if (!show && seek!= null) seek.setMarks(null, null);
}

/** 切集/换剧后旧集统计立即藏起, 新集弹幕到了再露. */
private void dmStatsGuard() {
boolean ok = dmLoadedKey!= null
&& dmLoadedKey.equals(dmCurrentKey())
&& danmuLayer!= null
&&!danmuLayer.items.isEmpty();
if (!ok) {
if (hotBtn!= null
&& hotBtn.getVisibility() == VISIBLE)
hotBtn.setVisibility(GONE);
if (seek!= null && seek.markFrac!= null)
seek.setMarks(null, null);
peakDurApplied = -1;
} else if (hotBtn!= null
&& hotBtn.getVisibility()!= VISIBLE
&& (!dmHotWords.isEmpty()
||!dmPeaks.isEmpty())) {
hotBtn.setVisibility(VISIBLE);
peakDurApplied = -1;
}
}

private void updatePeakMarks(long dur) {
if (seek == null || dur <= 0) return;
if (dur == peakDurApplied) return;
peakDurApplied = dur;
if (dmPeaks.isEmpty()
||!dmLoadedKey.equals(dmCurrentKey())) {
seek.setMarks(null, null);
return;
}
java.util.List<Float> fr = new java.util.ArrayList<>();
java.util.List<Float> ht = new java.util.ArrayList<>();
for (float[] pk: dmPeaks) {
// danmaku clock -> video clock (offset sign
// matches DanmuLayer: pos - offset = dm time)
float f = (pk[0] + danmuOffsetSec) * 1000f / dur;
if (f > 0.015f && f < 0.985f) {
fr.add(f);
ht.add(pk[2]);
}
}
if (fr.isEmpty()) {
seek.setMarks(null, null);
return;
}
float[] fa = new float[fr.size()];
float[] ha = new float[ht.size()];
for (int i = 0; i < fa.length; i++) {
fa[i] = fr.get(i);
ha[i] = ht.get(i);
}
seek.setMarks(fa, ha);
}

private void jumpToDmSec(float sec, String hintText) {
long target = (long) ((sec + danmuOffsetSec) * 1000);
seekTo(Math.max(0, target));
closeDrawer();
showHint(hintText);
scheduleHide();
}

private void openHotDrawer() {
openDrawer("本集弹幕");
ScrollView sv = new ScrollView(act);
sv.setVerticalScrollBarEnabled(false);
LinearLayout col = new LinearLayout(act);
col.setOrientation(LinearLayout.VERTICAL);
boolean has = dmLoadedKey.equals(dmCurrentKey())
&& danmuLayer!= null
&&!danmuLayer.items.isEmpty();
if (!has || (dmHotWords.isEmpty()
&& dmPeaks.isEmpty())) {
TextView empty = text("本集暂无弹幕数据",
14, 0xFFA7A5B3, false);
empty.setPadding(0, dp(18), 0, 0);
col.addView(empty);
sv.addView(col);
drawerBox.addView(sv,
new LinearLayout.LayoutParams(-1, 0, 1f));
return;
}
TextView sub = text(currentDanmuText()
+ " · 点热词或高能时刻直接跳过去",
12.5f, 0xFFA7A5B3, false);
sub.setPadding(0, dp(10), 0, dp(4));
col.addView(sub);
if (!dmPeaks.isEmpty()) {
LinearLayout head = iconTitle(21, "高能时刻", 15);
head.setPadding(0, dp(16), 0, dp(8));
col.addView(head);
for (float[] pk: dmPeaks) {
final float sec = pk[0];
LinearLayout row = iconPill(21, fmt((long) (sec
+ danmuOffsetSec) * 1000)
+ " 弹幕约" + (int) pk[1] + "条",
v -> jumpToDmSec(sec, "高能时刻 "
+ fmt((long) (sec
+ danmuOffsetSec)
* 1000)));
row.setGravity(Gravity.START
| Gravity.CENTER_VERTICAL);
((TextView) row.getChildAt(1))
.setTextColor(bigFileMode ? Color.WHITE : 0xFFFFD54F);
LinearLayout.LayoutParams lp =
new LinearLayout.LayoutParams(-1, -2);
lp.topMargin = dp(8);
col.addView(row, lp);
}
}
if (!dmHotWords.isEmpty()) {
LinearLayout head = iconTitle(21, "弹幕热词", 15);
head.setPadding(0, dp(20), 0, dp(10));
col.addView(head);
int[] palette = {0xFFFFD54F, 0xFFFF8A65,
0xFF4DD0E1, 0xFFF48FB1, 0xFFA5D6A7,
0xFFFFFFFF, 0xFFCE93D8, 0xFFFFAB91};
int maxW = dp(340) - dp(36);
LinearLayout line = null;
int lineW = 0;
for (int i = 0; i < dmHotWords.size(); i++) {
Object[] w = dmHotWords.get(i);
String word = (String) w[0];
int count = (Integer) w[1];
float first = (Float) w[2];
float size = i < 3? 21f: i < 8? 17.5f
: i < 16? 15f: 13f;
TextView chip = text(word, size,
bigFileMode ? Color.WHITE
: palette[i % palette.length], i < 8);
chip.setSingleLine(true);
chip.setPadding(dp(10), dp(5), dp(10), dp(5));
chip.setBackground(glass(999));
chip.setOnClickListener(v -> jumpToDmSec(
first, "热词「" + word + "」· "
+ count + "条"));
chip.measure(View.MeasureSpec.UNSPECIFIED,
View.MeasureSpec.UNSPECIFIED);
int cw = chip.getMeasuredWidth() + dp(8);
if (line == null || lineW + cw > maxW) {
line = new LinearLayout(act);
line.setOrientation(
LinearLayout.HORIZONTAL);
LinearLayout.LayoutParams llp =
new LinearLayout.LayoutParams(-1, -2);
llp.topMargin = dp(8);
col.addView(line, llp);
lineW = 0;
}
LinearLayout.LayoutParams clp =
new LinearLayout.LayoutParams(-2, -2);
clp.rightMargin = dp(8);
line.addView(chip, clp);
lineW += cw;
}
}
sv.addView(col);
drawerBox.addView(sv,
new LinearLayout.LayoutParams(-1, 0, 1f));
}

// ---------- v2.85 自动换源续播 ----------
// Boss logic: not on first stutter. Buffering >6s
// (12s on first load) or position frozen >12s while
// playing -> probe other sources first (strict title
// match, episode count must cover current episode,
// ranked by line count, already-tried sites skipped)
// -> switch only to a checked candidate -> resume
// patrol restores episode+position, danmaku items
// stay loaded (same title|episode key). No candidate
// or all tried -> stay, never thrash. Max 2 attempts
// per episode; settings toggle can turn it off.
// Honest limit: probe is metadata-level; real stream
// speed can only be known after switching, so a
// still-stalling new source may trigger attempt 2.

private boolean autoSwitchEnabled() {
return act.getSharedPreferences("phone",
Context.MODE_PRIVATE)
.getBoolean("auto_source_switch", true);
}

private int currentEpPos() {
try {
Integer p = episodePosSupplier.get();
return p == null? -1: p;
} catch (Throwable t) { return -1;}
}

private void maybeAutoSwitch(int state, long pos, long dur) {
long now = System.currentTimeMillis();
resumePatrol(now, pos, dur, state);
String epKey = dmCurrentKey() + "|" + currentEpPos();
if (!epKey.equals(autoSwitchEpisodeKey)) {
autoSwitchEpisodeKey = epKey;
autoSwitchAttempts = 0;
autoSwitchTried.clear();
stallSince = 0;
lastPosSeen = -1;
lastPosAdvanceAt = 0;
}
// v2.87: position jump either way = seek (ours or
// base/external): restart stall tracking + grace.
if (lastPosSeen >= 0 && (pos < lastPosSeen - 1000
|| pos > lastPosSeen + 8000)) {
lastSeekAt = now;
stallSince = 0;
lastPosSeen = pos;
lastPosAdvanceAt = now;
} else if (pos > lastPosSeen + 500) {
lastPosSeen = pos;
lastPosAdvanceAt = now;
}
if (!autoSwitchEnabled() ||!active || seeking
|| scrubbing || speedHold || isPopupOpen()
||!playing() || autoSwitchBusy
|| autoSwitchPromptShowing
|| now < autoSwitchGraceUntil
|| now - lastSeekAt < 15000) {
// v2.87: seek grace 15s; frozen clock restarts
// after grace, never during it.
stallSince = 0;
if (now - lastSeekAt < 15000) {
lastPosSeen = pos;
lastPosAdvanceAt = now;
}
return;
}
boolean buffering = state == 2 || state == 1; // v3.22 parse hang = stall too
boolean frozen = dur > 0 && pos > 0
&& lastPosAdvanceAt > 0
&& now - lastPosAdvanceAt > 12000
&& state == 3; // READY only; buffering has own path
if (buffering) {
if (stallSince == 0) stallSince = now;
} else if (!frozen) {
stallSince = 0;
if (state == 3 && autoSwitchAttempts > 0
&& now - autoSwitchLastAt > 300000) {
autoSwitchAttempts = 0;
autoSwitchTried.clear();
}
return;
}
long need = lastPosAdvanceAt == 0? 12000: 6000;
boolean stalled = frozen
|| (stallSince > 0 && now - stallSince >= need);
if (!stalled || now < autoSwitchCooldownUntil) return;
stallSince = 0;
if (autoSwitchAttempts >= 2) {
autoSwitchCooldownUntil = now + 180000;
showHintLong("已换过两次源仍卡，先留在当前源");
return;
}
// v2.87 boss: 换源给选择权, 用户选换才换.
showAutoSwitchPrompt();
}

private void resumePatrol(long now, long pos, long dur,
int state) {
if (resumeUntil <= now || resumePosMs <= 0)
return;
int ep = currentEpPos();
if (resumeEpisode >= 0 && ep >= 0
&& ep!= resumeEpisode
&&!resumeEpisodeClicked
&& now - resumeStartAt > 4000) {
try {
List<String> eps = episodeSupplier.get();
if (eps!= null
&& eps.size() > resumeEpisode) {
episodeClick.accept(resumeEpisode);
resumeEpisodeClicked = true;
resumeUntil = now + 25000;
resumeSeeks = 0;
showHint("已回到第"
+ (resumeEpisode + 1) + "集");
return;
}
} catch (Throwable ignored) {}
}
if (dur > 0 && pos >= 0
&& pos < resumePosMs - 20000
&& resumePosMs < dur - 5000
&& resumeSeeks < 2 && state!= 1) {
seekTo(resumePosMs);
resumeSeeks++;
showHint("进度已接着播");
} else if (pos >= resumePosMs - 20000) {
resumeUntil = 0; // resumed
}
}

private static String normName(String s) {
if (s == null) return "";
return s.replaceAll("[\\s\\p{Punct}·：:，,。！!？?《》\\[\\]()（）-]",
"").toLowerCase(Locale.ROOT);
}

private void hideAutoSwitchPrompt() {
autoSwitchPromptShowing = false;
main.removeCallbacks(autoSwitchPromptTimeout);
if (autoSwitchPrompt != null)
autoSwitchPrompt.setVisibility(GONE);
}

private void showAutoSwitchPrompt() {
if (autoSwitchPromptShowing) return;
autoSwitchPromptShowing = true;
if (autoSwitchPrompt == null) {
autoSwitchPrompt = new LinearLayout(act);
autoSwitchPrompt.setOrientation(LinearLayout.VERTICAL);
autoSwitchPrompt.setGravity(Gravity.CENTER_HORIZONTAL);
autoSwitchPrompt.setBackground(glass(20));
autoSwitchPrompt.setElevation(dp(16));
autoSwitchPrompt.setPadding(dp(22), dp(16), dp(22), dp(16));
TextView t = text("当前源有点卡，要换个源接着播吗？",
15, Color.WHITE, true);
t.setGravity(Gravity.CENTER);
autoSwitchPrompt.addView(t);
LinearLayout row = new LinearLayout(act);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(Gravity.CENTER);
LinearLayout yes = iconPill(19, "换源", v -> {
hideAutoSwitchPrompt();
tryAutoSwitch(position(), currentEpPos());
});
GradientDrawable yg = new GradientDrawable(
GradientDrawable.Orientation.LEFT_RIGHT,
bigFileMode ? new int[]{0xFF000000, 0xFF000000}
: new int[]{accent, accent2});
yg.setCornerRadius(dp(999));
yes.setBackground(yg);
yes.setPadding(dp(28), dp(9), dp(28), dp(9));
row.addView(yes);
LinearLayout no = iconPill(26, "留在当前源", v -> {
hideAutoSwitchPrompt();
autoSwitchCooldownUntil =
System.currentTimeMillis() + 180000;
showHintLong("留在当前源");
});
no.setPadding(dp(22), dp(9), dp(22), dp(9));
LinearLayout.LayoutParams noLp =
new LinearLayout.LayoutParams(-2, -2);
noLp.leftMargin = dp(12);
row.addView(no, noLp);
LinearLayout.LayoutParams rowLp =
new LinearLayout.LayoutParams(-2, -2);
rowLp.topMargin = dp(14);
autoSwitchPrompt.addView(row, rowLp);
LayoutParams pp = new LayoutParams(-2, -2,
Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
pp.bottomMargin = dp(84);
addView(autoSwitchPrompt, pp);
}
autoSwitchPrompt.setVisibility(VISIBLE);
autoSwitchPrompt.setAlpha(0f);
autoSwitchPrompt.setTranslationY(dp(16));
autoSwitchPrompt.bringToFront();
autoSwitchPrompt.animate().alpha(1f).translationY(0)
.setDuration(280).start();
main.removeCallbacks(autoSwitchPromptTimeout);
main.postDelayed(autoSwitchPromptTimeout, 12000);
}

private void tryAutoSwitch(long pos, int epIdx) {
autoSwitchBusy = true;
showHintLong("正在为您测其他源…");
callSourceSearch(false);
final int gen = ++autoSwitchGen;
final long deadline =
System.currentTimeMillis() + 15000;
Runnable poll = new Runnable() {
@Override public void run() {
if (gen!= autoSwitchGen ||!active) {
autoSwitchBusy = false;
return;
}
java.util.List<String[]> cards =
callSourceCards();
int[] best = pickAutoCandidate(cards, epIdx);
if (best!= null) {
autoSwitchBusy = false;
doAutoPick(best[0], cards.get(best[0]),
pos, epIdx);
return;
}
if (cards.isEmpty()
&& System.currentTimeMillis()
< deadline) {
main.postDelayed(this, 800);
return;
}
autoSwitchBusy = false;
autoSwitchCooldownUntil =
System.currentTimeMillis() + 120000;
showHintLong("其他源暂不可用，先留在当前源");
}
};
main.postDelayed(poll, 600);
}

/** Returns {index} of best checked candidate or null.
* Check = not current, strict title match, episode
* count covers current episode when known, site not
* already tried this episode. Rank by line count. */
private int[] pickAutoCandidate(
java.util.List<String[]> cards, int epIdx) {
String title = normName(dmTitle());
if (title.isEmpty()) return null;
int bestIdx = -1, bestScore = -1;
for (int i = 0; i < cards.size(); i++) {
String[] c = cards.get(i);
if (c == null || c.length < 8) continue;
if ("1".equals(c[6])) continue; // current
String site = c[0] == null? "": c[0];
if (autoSwitchTried.contains(site)) continue;
String name = normName(c[1]);
if (name.isEmpty()) continue;
boolean match = name.equals(title)
|| (name.length() >= 2
&& title.contains(name))
|| (title.length() >= 2
&& name.contains(title));
if (!match) continue;
String epText = parseEpisodes(
c[1] == null? "": c[1],
c[4] == null? "": c[4]);
int epCount = -1;
java.util.regex.Matcher m =
java.util.regex.Pattern.compile("(\\d+)")
.matcher(epText);
if (m.find()) {
try {
epCount = Integer.parseInt(m.group(1));
} catch (Throwable ignored) {}
}
if (epIdx >= 0 && epCount > 0
&& epCount <= epIdx) continue;
int lines = 0;
try {
lines = Integer.parseInt(
c[7] == null? "0": c[7].trim());
} catch (Throwable ignored) {}
int score = lines * 10 + (epCount > 0? 5: 0);
if (score > bestScore) {
bestScore = score;
bestIdx = i;
}
}
return bestIdx < 0? null: new int[]{bestIdx};
}

private void doAutoPick(int idx, String[] card,
long pos, int epIdx) {
String site = card!= null && card.length > 0
&& card[0]!= null? card[0]: "";
autoSwitchTried.add(site);
autoSwitchAttempts++;
autoSwitchLastAt = System.currentTimeMillis();
resumePosMs = Math.max(pos, position());
resumeEpisode = epIdx;
resumeSeeks = 0;
resumeEpisodeClicked = false;
resumeStartAt = System.currentTimeMillis();
resumeUntil = resumeStartAt + 30000;
boolean ok = callPickSource(idx);
if (!ok) {
resumeUntil = 0;
autoSwitchCooldownUntil =
System.currentTimeMillis() + 120000;
showHintLong("换源失败，先留在当前源");
return;
}
showHintLong(site.isEmpty()
? "已切换源，进度集数弹幕接着"
: "已切到 " + site + "，进度接着播");
}


    // ---------- v2.85 弹幕氛围灯 ----------
    // Edge glow intensity = danmaku count in the next
    // 15s window relative to THIS episode's peak window
    // (relative cap: the hottest moment of this episode
    // is the ceiling, quiet episodes never blow out).
    // Settings toggle danmu_ambient, default on.

    private void updateAmbient(long pos, long dur) {
        if (ambientView == null) return;
        float target = 0f;
        boolean on = !bigFileMode
                && act.getSharedPreferences("phone",
                Context.MODE_PRIVATE)
                .getBoolean("danmu_ambient", true);
        if (on && danmuOn() && danmuLayer != null
                && !danmuLayer.items.isEmpty()
                && dmLoadedKey.equals(dmCurrentKey())
                && dur > 0) {
            java.util.List<DmItem> items = danmuLayer.items;
            float t = pos / 1000f - danmuOffsetSec;
            int lo = lowerBoundDm(items, t - 5f);
            int hi = lowerBoundDm(items, t + 10f);
            int count = Math.max(0, hi - lo);
            float baseline = items.size() * 15f
                    / Math.max(60f, dur / 1000f);
            float peakPer15 = 0f;
            for (float[] pk : dmPeaks)
                peakPer15 = Math.max(peakPer15, pk[1] / 4f);
            float denom = Math.max(10f, Math.max(peakPer15,
                    baseline * 2.2f));
            target = Math.min(1f, count / denom);
            if (target < 0.18f) target = 0f; // quiet = dark
        }
        ambientHeat += (target - ambientHeat) * 0.3f;
        if (ambientHeat < 0.01f) ambientHeat = 0f;
        if (Math.abs(ambientHeat - ambientView.heat) > 0.015f) {
            ambientView.heat = ambientHeat;
            ambientView.invalidate();
        }
    }

    private static int lowerBoundDm(
            java.util.List<DmItem> items, float time) {
        int lo = 0, hi = items.size();
        while (lo < hi) {
            int mid = (lo + hi) / 2;
            if (items.get(mid).time < time) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    final class AmbientView extends View {
        float heat = 0f;
        AmbientView() { super(act); }
        @Override protected void onDraw(
                android.graphics.Canvas c) {
            if (heat <= 0.01f) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float a = Math.min(0.5f, heat * 0.5f); // cap
            int col = accent;
            android.graphics.Paint pt =
                    new android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG);
            // layered inset strokes = soft edge glow,
            // no blur filter (hardware-safe), cheap.
            for (int i = 0; i < 5; i++) {
                float inset = dp(2 + i * 5);
                float alpha = a * (1f - i / 5f);
                pt.setStyle(
                        android.graphics.Paint.Style.STROKE);
                pt.setStrokeWidth(dp(6));
                pt.setColor(alpha(col,
                        Math.round(alpha * 255)));
                android.graphics.RectF r =
                        new android.graphics.RectF(inset, inset,
                                w - inset, h - inset);
                c.drawRoundRect(r, dp(18), dp(18), pt);
            }
        }
    }

 private void openDanmuDrawer() {
        openDrawer("弹幕设置");
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout sw = iconPill(danmuOn() ? 0 : 1,
                danmuLabel() + "（点按切换）", null);
        sw.setOnClickListener(v -> {
            toggleDanmu();
            ((IconView) sw.getChildAt(0)).kind =
                    danmuOn() ? 0 : 1;
            sw.getChildAt(0).invalidate();
            ((TextView) sw.getChildAt(1)).setText(
                    danmuLabel() + "（点按切换）");
        });
        LinearLayout.LayoutParams swLp =
                new LinearLayout.LayoutParams(-1, -2);
        swLp.topMargin = dp(16);
        col.addView(sw, swLp);
        // v3.46 boss: 弹幕氛围灯放到弹幕设置里, 设置里
        // 删掉只留这里. Same pref danmu_ambient default
        // on, takes effect at once (updateAmbient reads
        // it every tick). 热词入口不动.
        boolean[] ambOn = {act.getSharedPreferences(
                "phone", Context.MODE_PRIVATE)
                .getBoolean("danmu_ambient", true)};
        LinearLayout ambRow = iconPill(28,
                "弹幕氛围灯" + (ambOn[0]
                        ? "（开，点按切换）"
                        : "（关，点按切换）"), null);
        ((IconView) ambRow.getChildAt(0)).on = ambOn[0];
        ambRow.setOnClickListener(v -> {
            ambOn[0] = !ambOn[0];
            act.getSharedPreferences("phone",
                    Context.MODE_PRIVATE).edit()
                    .putBoolean("danmu_ambient", ambOn[0])
                    .apply();
            ((IconView) ambRow.getChildAt(0)).on = ambOn[0];
            ambRow.getChildAt(0).invalidate();
            ((TextView) ambRow.getChildAt(1)).setText(
                    "弹幕氛围灯" + (ambOn[0]
                            ? "（开，点按切换）"
                            : "（关，点按切换）"));
            if (!ambOn[0] && ambientView != null) {
                ambientHeat = 0f;
                ambientView.heat = 0f;
                ambientView.invalidate();
            }
        });
        LinearLayout.LayoutParams ambLp =
                new LinearLayout.LayoutParams(-1, -2);
        ambLp.topMargin = dp(12);
        col.addView(ambRow, ambLp);
        // manual source
        LinearLayout srcLab = iconTitle(0,
                "弹幕源（手动选择）", 14);
        srcLab.setPadding(0, dp(18), 0, dp(8));
        col.addView(srcLab);
        // v2.53 boss: 当前弹幕放到搜索并选择弹幕源上方
        LinearLayout curDm = iconText(16,
                currentDanmuText(), 13, accent, true);
        curDm.setPadding(0, 0, 0, dp(8));
        col.addView(curDm);
        LinearLayout srcBox = new LinearLayout(act);
        srcBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout srcBtn = iconPill(25,
                "搜索并选择弹幕源", v ->
                openDmSourceList(srcBox));
        srcBtn.setBackground(plainGlass(999));
        col.addView(srcBtn,
                new LinearLayout.LayoutParams(-1, -2));
        col.addView(srcBox);
        // size slider
        TextView sizeLabel = text("弹幕大小  "
                + String.format(Locale.CHINA, "%.1f", danmuSize),
                14, Color.WHITE, true);
        sizeLabel.setPadding(0, dp(20), 0, dp(6));
        col.addView(sizeLabel);
        SliderView sizeBar = new SliderView();
        sizeBar.setValue((danmuSize - 0.8f) / 4.2f); // 0.8-5
        sizeBar.onChange = f -> {
            danmuSize = 0.8f + Math.round(f * 42) / 10f;
            sizeLabel.setText("弹幕大小  "
                    + String.format(Locale.CHINA, "%.1f", danmuSize));
            saveDanmuPrefs();
            applyDanmuSettings();
        };
        col.addView(sizeBar, new LinearLayout.LayoutParams(-1, dp(36)));
        col.addView(chipRow("弹幕颜色",
                new String[]{"彩色", "白色", "黄色", "青色"},
                danmuColor, i -> danmuColor = i));
        col.addView(chipRow("显示位置",
                new String[]{"顶部1/4", "上半屏", "全屏", "下半屏"},
                danmuArea, i -> danmuArea = i));
        col.addView(chipRow("弹幕数量",
                new String[]{"稀疏", "适中", "密集", "满屏"},
                danmuDensity, i -> danmuDensity = i));
        // alpha slider
        TextView alphaLabel = text("透明度  "
                + Math.round(danmuAlpha * 100) + "%",
                14, Color.WHITE, true);
        alphaLabel.setPadding(0, dp(20), 0, dp(6));
        col.addView(alphaLabel);
        SliderView alphaBar = new SliderView();
        alphaBar.setValue((danmuAlpha * 100 - 30) / 70f);
        alphaBar.onChange = f -> {
            danmuAlpha = (Math.round(f * 70) + 30) / 100f;
            alphaLabel.setText("透明度  "
                    + Math.round(danmuAlpha * 100) + "%");
            saveDanmuPrefs();
            applyDanmuSettings();
        };
        col.addView(alphaBar, new LinearLayout.LayoutParams(-1, dp(36)));
        // speed slider 0.6..2.0
        TextView speedLabel = text("弹幕速度  "
                + String.format(Locale.CHINA, "%.1f", danmuSpeed),
                14, Color.WHITE, true);
        speedLabel.setPadding(0, dp(20), 0, dp(6));
        col.addView(speedLabel);
        SliderView speedBar = new SliderView();
        speedBar.setValue((danmuSpeed - 0.6f) / 1.4f);
        speedBar.onChange = f -> {
            danmuSpeed = 0.6f + Math.round(f * 14) / 10f;
            speedLabel.setText("弹幕速度  "
                    + String.format(Locale.CHINA, "%.1f", danmuSpeed));
            saveDanmuPrefs();
            applyDanmuSettings();
        };
        col.addView(speedBar, new LinearLayout.LayoutParams(-1, dp(36)));
        // v2.51 boss: 弹幕时间偏移 +-120s step 1s, per show
        refreshDanmuOffset();
        TextView offLabel = text(danmuOffsetLabel(),
                14, Color.WHITE, true);
        offLabel.setPadding(0, dp(20), 0, dp(6));
        col.addView(offLabel);
        SliderView offBar = new SliderView();
        offBar.setValue((danmuOffsetSec + 120) / 240f);
        offBar.onChange = f -> {
            int sec = Math.round(f * 240) - 120;
            setDanmuOffset(sec);
            offLabel.setText(danmuOffsetLabel());
        };
        col.addView(offBar, new LinearLayout.LayoutParams(-1, dp(36)));
        LinearLayout offRow = new LinearLayout(act);
        offRow.setOrientation(LinearLayout.HORIZONTAL);
        // v2.53 boss: 说明显示不全,不要写无删减版
        TextView offHint = text("弹幕对不上时拖动对齐，按剧记住",
                12, 0xFFA7A5B3, false);
        offHint.setSingleLine(false);
        offHint.setLineSpacing(dp(3), 1f);
        offRow.addView(offHint,
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout offReset = iconPill(24, "重置", v -> {
            setDanmuOffset(0);
            offBar.setValue(0.5f);
            offLabel.setText(danmuOffsetLabel());
        });
        offRow.addView(offReset,
                new LinearLayout.LayoutParams(dp(76), -2));
        LinearLayout.LayoutParams offRowLp =
                new LinearLayout.LayoutParams(-1, -2);
        offRowLp.topMargin = dp(6);
        col.addView(offRow, offRowLp);
        sv.addView(col);
        drawerBox.addView(sv,
                new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    /** v2.33 boss: 系统 SeekBar 在此主题不绘制 (进度条/弹幕
     *  滑杆消失、图标挤左). 自绘滑杆保证可见可拖. */
    private class SliderView extends View {
        float value;
        java.util.function.Consumer<Float> onChange, onStop;
        Runnable onStart;
        // v2.85 高能时刻标记 (seek bar only): gold dots
        // sized by heat, tap near one snaps to it.
        float[] markFrac, markHeat;
        boolean snapMarks = false;
        boolean frameSlider = false; // seek bar
        void setMarks(float[] frac, float[] heat) {
            markFrac = frac;
            markHeat = heat;
            invalidate();
        }
        SliderView() { super(act); setMinimumHeight(dp(30)); }
        void setValue(float v) {
            value = Math.max(0f, Math.min(1f, v));
            invalidate();
        }
        @Override protected void onMeasure(int w, int h) {
            // v2.34 boss: 控制条整块大玻璃盖住播放框. Root:
            // getSize(h) under AT_MOST is the full available
            // height, so slider (and bottom bar) expanded to
            // fill the whole player frame. Wrap = dp(30) only.
            int hh = MeasureSpec.getMode(h)
                    == MeasureSpec.EXACTLY
                    ? MeasureSpec.getSize(h) : dp(30);
            setMeasuredDimension(MeasureSpec.getSize(w), hh);
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float cy = getHeight() / 2f;
            float x0 = dp(10), x1 = getWidth() - dp(10);
            float tx = x0 + (x1 - x0) * value;
            android.graphics.Paint pt = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pt.setStrokeWidth(dp(4));
            boolean black = bigFileMode; // v3.06 popup sliders too
            pt.setColor(black ? 0x44FFFFFF : 0x55FFFFFF);
            c.drawLine(x0, cy, x1, cy, pt);
            pt.setColor(black ? Color.WHITE : accent);
            c.drawLine(x0, cy, tx, cy, pt);
            if (markFrac != null) { // v2.85 高能金点
                for (int i = 0; i < markFrac.length; i++) {
                    float mx = x0 + (x1 - x0) * markFrac[i];
                    float heat = markHeat != null
                            && i < markHeat.length
                            ? markHeat[i] : 0.5f;
                    pt.setStyle(
                            android.graphics.Paint.Style.FILL);
                    pt.setColor(black ? 0x40FFFFFF
                            : 0x40FFB02E);
                    c.drawCircle(mx, cy,
                            dp(5f + 4f * heat), pt);
                    pt.setColor(black ? Color.WHITE
                            : 0xFFFFB02E);
                    c.drawCircle(mx, cy,
                            dp(2.2f + 1.8f * heat), pt);
                }
            }
            pt.setStyle(android.graphics.Paint.Style.FILL);
            pt.setColor(Color.WHITE);
            c.drawCircle(tx, cy, dp(8), pt);
            pt.setColor(black ? Color.BLACK : accent);
            c.drawCircle(tx, cy, dp(4), pt);
        }
        @Override public boolean onTouchEvent(
                android.view.MotionEvent e) {
            float x0 = dp(10), x1 = getWidth() - dp(10);
            float f = (e.getX() - x0) / Math.max(1f, x1 - x0);
            if (snapMarks && markFrac != null) {
                float tol = dp(16) / Math.max(1f, x1 - x0);
                for (float mf : markFrac)
                    if (Math.abs(f - mf) <= tol) { f = mf; break; }
            }
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    if (onStart != null) onStart.run();
                    setValue(f);
                    if (onChange != null) onChange.accept(value);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    setValue(f);
                    if (onChange != null) onChange.accept(value);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    setValue(f);
                    if (onStop != null) onStop.accept(value);
                    return true;
            }
            return super.onTouchEvent(e);
        }
    }

    /** v2.28 boss: 锁定图标真生效 -- 锁定时手势/控制条全禁,
     *  只剩锁定图标可点解锁. */
    public void clearLock() {
        if (locked) setLocked(false);
    }

    // v2.36 boss: 锁定后图标不要常驻, 点完一会消失,
    // 再点屏幕出现. Show lock icon briefly, auto-hide
    // after 3s; tap anywhere while locked shows it again.
    private final Runnable hideLockRunnable = () -> {
        if (!locked) return;
        if (lockBtn != null) {
            lockBtn.animate().alpha(0f).setDuration(300)
                    .withEndAction(() -> {
                        if (locked)
                            lockBtn.setVisibility(INVISIBLE);
                        lockBtn.setAlpha(1f);
                    }).start();
        }
    };

    private void showLockIcon() {
        // v2.62: lock sits right-centre; locked state
        // shows only it, briefly, then auto-hides.
        if (!locked) return;
        main.removeCallbacks(hideLockRunnable);
        // v3.06 boss: 锁定后角落信息随控制条消失 --
        // controlsOn must go false here, else the 1s
        // stats tick resurrects the corner pill while
        // locked (bars hidden, pill back every second).
        controlsOn = false;
        notifyControls();
        topBar.setVisibility(INVISIBLE);
        bottomBar.setVisibility(INVISIBLE);
        if (statsPill != null) {
            statsPill.animate().cancel();
            statsPill.setAlpha(0f);
            statsPill.setVisibility(INVISIBLE);
        }
        if (optHint != null) {
            optHint.animate().cancel();
            optHint.setAlpha(0f);
        }
        // v3.12: locked = status row gone with the bars
        if (statusBar != null) {
            statusBar.animate().cancel();
            statusBar.setVisibility(INVISIBLE);
            statusBar.setAlpha(0f);
        }
        if (lockBtn != null) {
            lockBtn.animate().cancel();
            lockBtn.setVisibility(VISIBLE);
            lockBtn.setAlpha(1f);
        }
        main.postDelayed(hideLockRunnable, 3000);
    }

    private void setLocked(boolean on) {
        locked = on;
        // v2.30 boss: 全屏点锁定方向也锁定; unlock returns
        // to sensor landscape (fullscreen follows phone).
        try {
            View decor = act.getWindow().getDecorView();
            boolean land = decor.getWidth() > decor.getHeight();
            if (on && land) {
                int rot = act.getWindowManager()
                        .getDefaultDisplay().getRotation();
                act.setRequestedOrientation(
                        rot == android.view.Surface.ROTATION_270
                        ? android.content.pm.ActivityInfo
                                .SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                        : android.content.pm.ActivityInfo
                                .SCREEN_ORIENTATION_LANDSCAPE);
            } else if (!on) {
                act.setRequestedOrientation(land
                        ? android.content.pm.ActivityInfo
                                .SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : android.content.pm.ActivityInfo
                                .SCREEN_ORIENTATION_PORTRAIT);
            }
        } catch (Throwable ignored) {}
        showHint(on ? "已锁定" : "已解锁");
        if (lockBtn != null) { lockBtn.kind = on ? 4 : 5; lockBtn.on = true; lockBtn.invalidate(); }
        if (on) {
            main.removeCallbacks(hideRunnable);
            showLockIcon(); // brief, then auto-hide (v2.36)
        } else {
            main.removeCallbacks(hideLockRunnable);
            if (lockBtn != null) {
                lockBtn.animate().cancel();
                lockBtn.setAlpha(1f);
            }
            // v2.62: 画面 stays landscape-only after unlock
            if (scaleBtn != null)
                scaleBtn.setVisibility(barLand
                        ? VISIBLE : GONE);
            setControls(true);
        }
    }

    public boolean isLocked() { return locked; }

    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.CHINA, "%d:%02d:%02d", h, m, sec)
                : String.format(Locale.CHINA, "%02d:%02d", m, sec);
    }

    /** v2.31 boss: 竖屏控制条同步变小、图标同步变小. */
    private void applyBarScale(boolean land) {
        int iw = land ? dp(38) : dp(30);
        int ih = land ? dp(34) : dp(26);
        View[] icons = {playBtn, danmuBtn, danmuSetBtn, episodeBtn, fsBtn,
                lockBtn, backBtn, prevBtn, nextBtn};
        for (View v : icons) {
            if (v == null) continue;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) { lp.width = iw; lp.height = ih; v.setLayoutParams(lp); }
        }
        if (speedBtn != null) {
            ViewGroup.LayoutParams lp = speedBtn.getLayoutParams();
            if (lp != null) {
                lp.width = land ? dp(64) : dp(56);
                lp.height = ih;
                speedBtn.setLayoutParams(lp);
            }
        }
        if (seek != null) {
            ViewGroup.LayoutParams slp = seek.getLayoutParams();
            if (slp != null) { slp.height = ih; seek.setLayoutParams(slp); }
        }
        bottomBar.setPadding(dp(land ? 10 : 7), dp(land ? 6 : 4),
                dp(land ? 10 : 8), dp(land ? 7 : 5));
        LayoutParams botLp = (LayoutParams) bottomBar.getLayoutParams();
        if (botLp != null) {
            botLp.height = dp(land ? 48 : 36); // v2.34 slim strip
            botLp.gravity = Gravity.BOTTOM;
            botLp.setMargins(dp(land ? 10 : 8), 0,
                    dp(land ? 10 : 8), dp(land ? 10 : 8));
            bottomBar.setLayoutParams(botLp);
        }
        // v3.12 boss: 热词那三个往下移一点, 时间/网络/
        // 电池放在上面 (right-top status row). The three
        // pills keep their top-bar slots (portrait layout
        // and the title-spacer logic untouched) and are
        // translated down one row in landscape only;
        // touch targets move with the translation.
        View[] topPills = {hotBtn, skipBtn, scaleBtn};
        for (View v : topPills) {
            if (v == null) continue;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                // portrait hot/skip height stays dp36
                // exactly as before; landscape one row
                // down at control-icon height
                lp.height = land ? ih : dp(36);
                v.setLayoutParams(lp);
            }
            // v3.14 boss: 热词三上移挨时间三图标 --
            // was dp38 (pills abs dp50..84, a dp16 gap
            // under the status row). dp26 puts them at
            // abs dp38..72, snug dp4 under the status
            // row (dp6..34), still clear of it and of
            // the back button on the left.
            v.setTranslationY(land ? dp(26) : 0);
        }
        // v3.13: landscape top bar must contain BOTH rows
        // (back/status row + translated 热词/跳过/画面 row,
        // dp38..72 abs since v3.14). Wrap height was
        // dp50, which
        // clipped the pills to a dp2 sliver and put them
        // outside the touch bounds. Grow to dp88 with
        // children top-aligned so back stays on row one;
        // the bar has no background and is not clickable,
        // so empty-area taps still fall through to the
        // gesture layer. Portrait: wrap + centred, as
        // before.
        if (topBar != null) {
            topBar.setGravity(land ? Gravity.TOP
                    : Gravity.CENTER_VERTICAL);
            if (topBar.getLayoutParams()
                    instanceof LayoutParams) {
                LayoutParams tlp = (LayoutParams)
                        topBar.getLayoutParams();
                tlp.height = land ? dp(88) : -2;
                topBar.setLayoutParams(tlp);
            }
        }
        // v3.15 boss: 剧名集数返回旁边. Landscape the
        // title sits in row one beside back, same height
        // as the back button and vertically centred with
        // it / the status row. Right padding reserves
        // the centre for the stats pill so a long title
        // ellipsises before it instead of running under
        // it; the weighted slot itself is unchanged, so
        // 热词/跳过/画面 keep their exact places.
        // Portrait exactly as before.
        if (titleView != null) {
            if (titleView.getLayoutParams()
                    instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams tlp =
                        (LinearLayout.LayoutParams)
                                titleView.getLayoutParams();
                tlp.height = land ? ih : -2;
                titleView.setLayoutParams(tlp);
            }
            titleView.setPadding(0, 0,
                    land ? dp(300) : 0, 0);
            titleView.setTextSize(
                    android.util.TypedValue.COMPLEX_UNIT_PX,
                    (land ? 15f : 14.5f) * u);
        }
        updateStatusBarVisibility();
        // v2.62: portrait play is first (no prev), so no
        // leading margin; landscape cluster spacing dp8.
        if (playBtn != null && playBtn.getLayoutParams()
                instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams)
                            playBtn.getLayoutParams();
            lp.leftMargin = land ? dp(8) : 0;
            playBtn.setLayoutParams(lp);
        }
        if (timeView != null) timeView.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_PX,
                (land ? 11f : 10f) * u);
        // v3.07 boss: 竖屏位置不变横屏中间上方.
        // v3.09 boss: 放到顶上呀,放在这算什么 --
        // landscape stats pill was centred but hung
        // dp52 below the top edge, under the top bar.
        // Now it hugs the top (dp6, same row as back /
        // 热词跳过画面, title spacer invisible there so
        // the centre is free), start hint one row
        // below it (dp36). Portrait: both exactly as
        // before (dp52 / dp54).
        if (statsPill != null
                && statsPill.getLayoutParams()
                        instanceof LayoutParams) {
            LayoutParams lp = (LayoutParams)
                    statsPill.getLayoutParams();
            lp.gravity = Gravity.TOP | (land
                    ? Gravity.CENTER_HORIZONTAL
                    : Gravity.START);
            lp.setMargins(dp(land ? 8 : 10),
                    dp(land ? 6 : 52),
                    dp(land ? 8 : 0), 0);
            // v3.12: landscape height dp28 = status row
            // height, same dp6 top -> the two pills align
            lp.height = land ? dp(28) : -2;
            statsPill.setLayoutParams(lp);
        }
        if (optHint != null
                && optHint.getLayoutParams()
                        instanceof LayoutParams) {
            LayoutParams lp = (LayoutParams)
                    optHint.getLayoutParams();
            lp.gravity = Gravity.TOP
                    | Gravity.CENTER_HORIZONTAL;
            lp.setMargins(0, dp(land ? 36 : 54), 0, 0);
            optHint.setLayoutParams(lp);
        }
    }

    /** Year of the playing show for strict episode-title
     *  matching: intent hgYear (set from the vod), else
     *  empty = year unknown, season/title still checked. */
    private String epTitleYear() {
        try {
            android.content.Intent it = act.getIntent();
            String y = it == null ? null
                    : it.getStringExtra("hgYear");
            return y == null ? "" : y.trim();
        } catch (Throwable t) { return ""; }
    }

    /** v3.39 boss: 真实集名严格匹配 (国内平台),
     *  剧名下面浅色显示;无则不显示,不编. */
    private void syncEpTitle() {
        try {
            String title = dmTitle();
            String ep = dmEpisodeNum();
            if (title.isEmpty() || ep.isEmpty()) {
                if (epTitleView != null)
                    epTitleView.setVisibility(GONE);
                return;
            }
            String keyWithYear = title + "|" + epTitleYear();
            if (!keyWithYear.equals(epTitlesKey)) {
                epTitlesKey = keyWithYear;
                epTitles = null;
                final String want = title;
                final String wantYear = epTitleYear();
                new Thread(() -> {
                    java.util.Map<Integer, String> out =
                            new java.util.HashMap<>();
                    for (String base : DM_BASES) {
                        try {
                            String url = base
                              + "/api/v2/search/episodes?anime="
                              + java.net.URLEncoder.encode(
                                      want, "UTF-8");
                            String body = httpGet(url, 35);
                            if (body == null) continue;
                            // v3.39 boss: strict title /
                            // year / season check, same
                            // as episode grid; mismatch
                            // -> nothing shown.
                            out = EpTitles.parse(body, want,
                                    wantYear);
                            if (!out.isEmpty()) break;
                        } catch (Throwable ignored) {}
                    }
                    final java.util.Map<Integer, String> done = out;
                    main.post(() -> {
                        if ((want + "|" + wantYear).equals(epTitlesKey))
                            epTitles = done;
                    });
                }).start();
            }
            String real = epTitles == null ? null
                    : epTitles.get(Integer.parseInt(ep));
            if (epTitleView != null) {
                if (real == null || real.isEmpty()) {
                    epTitleView.setVisibility(GONE);
                } else {
                    if (!real.contentEquals(
                            epTitleView.getText()))
                        epTitleView.setText(real);
                    epTitleView.setVisibility(VISIBLE);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void sync() {
        try {
            // v3.15 boss: 全屏剧名集数不显示 / 剧名集数
            // 返回旁边. Root: v3.04 hid this plain
            // title+episode in landscape (INVISIBLE) and
            // left only the bottom art title, whose own
            // show gate is a video-size guess -- in the
            // photo neither showed. Now the title+episode
            // is visible beside back in BOTH orientations
            // (supplier already appends 第N集); it stays
            // the weighted slot, so the pills keep their
            // right-hand places, and it follows the top
            // bar show/hide/lock/popup like back does.
            // Bottom art title remains as before.
            String t = titleSupplier.get();
            if (titleView != null) {
                if (titleView.getVisibility() != VISIBLE)
                    titleView.setVisibility(VISIBLE);
                if (t != null && !t.contentEquals(
                        titleView.getText()))
                    titleView.setText(t);
            }
            syncEpTitle();
            // v3.05 boss: 2G也开启了 -- hi-spec TEXT alone
            // (4K/3840 wide) must not turn black mode on;
            // boss standard is single-episode >=20GB.
            // updateStatsPill decides from declared size,
            // else measured bitrate x duration.
        } catch (Throwable ignored) {}
        int wantPlay = playing() ? 7 : 8;
        if (playBtn.kind != wantPlay) {
            playBtn.kind = wantPlay;
            playBtn.invalidate();
        }
        if (danmuBtn != null && danmuBtn.kind != (danmuOn() ? 0 : 1))
            applyDanmuVisibility();
        if (fsBtn != null) {
            // v2.31 boss: 竖屏弹幕设置图标还在根源 --
            // PhonePlayer sits in 16:9 frame, width>height
            // even in portrait. Judge by decor (screen).
            View decor = act.getWindow().getDecorView();
            boolean land = decor.getWidth() > decor.getHeight();
            if (!barScaled || land != barLand) { barScaled = true; barLand = land; applyBarScale(land); }
            // v2.62 boss layout:
            // portrait: play time seek(longer) danmu fs
            //   (倍速删, 弹幕补位, no danmu-set/lock/画面)
            // landscape: prev play next time seek danmu
            //   danmu-set episodes(A) speed (全屏删);
            //   lock right-centre, 画面 top-right补位.
            if (fsBtn.getVisibility()
                    != (land ? GONE : VISIBLE))
                fsBtn.setVisibility(land ? GONE : VISIBLE);
            if (speedBtn != null && speedBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                speedBtn.setVisibility(land ? VISIBLE : GONE);
            if (prevBtn != null && prevBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                prevBtn.setVisibility(land ? VISIBLE : GONE);
            if (nextBtn != null && nextBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                nextBtn.setVisibility(land ? VISIBLE : GONE);
            if (lockBtn != null && !locked
                    && lockBtn.getVisibility()
                    != (land && controlsOn
                            && !isPopupOpen()
                            ? VISIBLE : INVISIBLE))
                lockBtn.setVisibility(land && controlsOn
                        && !isPopupOpen()
                        ? VISIBLE : INVISIBLE);
            if (danmuSetBtn != null && danmuSetBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                danmuSetBtn.setVisibility(land ? VISIBLE : GONE);
            if (episodeBtn != null && episodeBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                episodeBtn.setVisibility(land ? VISIBLE : GONE);
            if (scaleBtn != null && !locked
                    && scaleBtn.getVisibility()
                    != (land ? VISIBLE : GONE))
                scaleBtn.setVisibility(land ? VISIBLE : GONE);
            if (!land && locked) clearLock();
            // dim prev/next at the ends (real state)
            if (land && prevBtn != null) {
                int pos = -1, count = 0;
                try {
                    Integer p = episodePosSupplier.get();
                    if (p != null) pos = p;
                    List<String> eps = episodeSupplier.get();
                    count = eps == null ? 0 : eps.size();
                } catch (Throwable ignored) {}
                boolean canPrev = pos > 0;
                boolean canNext = pos >= 0 && pos < count - 1;
                if (prevBtn.on != canPrev) {
                    prevBtn.on = canPrev;
                    prevBtn.invalidate();
                }
                if (nextBtn.on != canNext) {
                    nextBtn.on = canNext;
                    nextBtn.invalidate();
                }
            }
        }
        // v2.31: base may restore history speed on start;
        // re-apply chosen speed if it drifted (not long-press)
        if (!speedHold) {
            float actS = actualSpeed();
            if (actS > 0 && Math.abs(actS - speed) > 0.01f)
                setSpeed(speed);
        } else if (holdDir > 0) {
            // v2.49: keep 2x asserted for the whole hold;
            // if anything resets playback speed mid-hold,
            // put it back within one tick (500ms).
            float actS = actualSpeed();
            if (actS > 0 && Math.abs(actS - 2f) > 0.01f)
                applyHoldSpeed(2f);
            showHintHold("2x 快进中");
        }
        // v2.31: base may reset danmaku context on load;
        // re-apply color/position periodically
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastDmApply > 1500) { // base fallback patrol
            lastDmApply = nowMs;
            applyDanmuSettings();
        }
        // v2.32 loading animation our proportion: show
        // glass pill while buffering/idle with no picture
        int playState = -1;
        try {
            Object p = player();
            java.lang.reflect.Method psm = p == null ? null
                    : playerMethod(p, "getPlaybackState");
            int state = psm == null ? 0
                    : ((Number) psm.invoke(p)).intValue();
            playState = state;
            boolean loading = (state == 1 || state == 2)
                    && !speedHold && !scrubbing; // v2.49
            if (loadingPill != null && loadingPill
                    .getVisibility() != (loading
                            ? VISIBLE : GONE))
                loadingPill.setVisibility(loading
                        ? VISIBLE : GONE);
            // v3.25 boss: delete netdisk hint inside
            // player frame; keep 正在加载 as-is. Netdisk
            // prompt lives below player only. READY
            // records config proof for that prompt.
            if (state == 3) {
                loadingSince = 0;
                netdiskHintShown = false;
                if (loadingPill != null)
                    loadingPill.setClickable(false);
                if (loadingText != null && !bufferBoosting)
                    loadingText.setText("正在加载");
                markNetdiskProven();
            }
            guardBufferLoop(state);
        } catch (Throwable ignored) {}
        refreshDanmuOffset(); // v2.51 per-show offset
        maybeSmartSkip(); // v2.83 智能跳过片头片尾
        // v2.53: render watchdog -- if the draw chain
        // died while paused/buffering at switch time,
        // the 500ms tick revives it once playing.
        if (danmuLayer != null && danmuOn()
                && !danmuLayer.items.isEmpty()) {
            // v2.75: also when paused/buffering after a
            // seek -- the static frame at the new
            // position must show its danmaku, and the
            // draw chain must revive without play.
            // v2.74 boss: 有当前弹幕却不出. Watchdog now
            // also re-asserts visibility/alpha/z-order,
            // not just invalidate: a layer left GONE or
            // buried under the gesture view by an earlier
            // switch/seek revives within one tick, bars
            // stay above it.
            if (danmuLayer.getVisibility() != VISIBLE)
                danmuLayer.setVisibility(VISIBLE);
            if (danmuLayer.getAlpha() != 1f)
                danmuLayer.setAlpha(1f);
            // v3.04 stutter: bringToFront x4 every 500ms
            // relayouts the whole frame during playback.
            // Only re-front when a bar was actually buried
            // (visibility/alpha wrong), not every tick.
            if (drawer != null
                    && drawer.getVisibility() == VISIBLE)
                drawer.bringToFront();
            danmuLayer.invalidate();
        }
        maybeAutoLoadDm(false);
        long pos = position(), dur = duration();
        String timeText = fmt(pos) + "/" + fmt(dur);
        if (!timeText.contentEquals(timeView.getText()))
            timeView.setText(timeText);
        // seek redraw only when visible / value moved
        if (!seeking && dur > 0 && controlsOn) {
            float fv = (float) pos / dur;
            if (Math.abs(fv - seek.value) > 0.0004f)
                seek.setValue(fv);
        }
        dmStatsGuard(); // v2.85 切集未加载完不露旧集热词
        updatePeakMarks(dur);
        updateAmbient(pos, dur); // v2.85 氛围灯
        maybeAutoSwitch(playState, pos, dur); // v2.85
        updateStatsPill(playState, dur); // v3.02 corner stats
        if (barLand && controlsOn && !locked
                && !isPopupOpen())
            refreshStatusBar(false); // v3.12 clock/net/batt
    }

    /** v3.02/v3.03: realtime corner stats. Boss v3.03:
     *  开播提示角落大小帧率码率没显. Root: media3 Format
     *  frameRate/bitrate are very often -1 (unknown) for
     *  netdisk/MKV streams, buffered playback makes the
     *  measured downlink ~0, and episode names often carry
     *  no GB/MB -- all four values empty meant the whole
     *  pill hid itself, and the start hint (keyed only on
     *  format fps/resolution) never fired for e.g. a
     *  1080p60 file whose format fps is unknown.
     *  Fix: every value gets a real fallback chain and the
     *  pill always shows with the controls --
     *  speed: measured uid downlink (total-rx fallback),
     *    shown even when ~0 once sampled;
     *  fps: format, else the source's own spec text
     *    (60帧/60fps/HFR in title/episode name);
     *  bitrate: format, else derived size/duration (约);
     *  size: episode/title GB/MB text, else bitrate x
     *    duration estimate (约);
     *  resolution always shown when known, so the pill is
     *  never empty while a picture is up. */
    /** v3.04 boss: 播放一卡一卡/加载循环. High-bitrate
     *  streams whose bitrate exceeds the line speed loop
     *  READY->BUFFERING->READY every few seconds (loading
     *  pill flashing, picture stuttering). Break the loop:
     *  after 3 bufferings in 90s, pause once to build a
     *  real buffer (resume at >=25s buffered ahead or
     *  20s timeout), danmaku/ambient already off in
     *  black mode. User pause/seek resets the count. */
    private void guardBufferLoop(int state) {
        try {
            long now = System.currentTimeMillis();
            if (bufferBoosting) {
                long ahead = callLong("getBufferedPosition")
                        - position();
                if (ahead >= 25000 || now > bufferBoostUntil
                        || state == 4) {
                    bufferBoosting = false;
                    bufferLoopCount = 0;
                    Object p = player();
                    java.lang.reflect.Method mm = p == null
                            ? null : playerMethod(p,
                            "setPlayWhenReady", boolean.class);
                    if (mm != null) mm.invoke(p, true);
                    showHint("缓冲完成，继续播放");
                } else if (loadingText != null) {
                    loadingText.setText("高码率缓冲中 "
                            + Math.max(0, ahead / 1000)
                            + "s");
                }
                lastPlayState = state;
                return;
            }
            if (state == 2 && lastPlayState == 3
                    && playing() && !seeking && !scrubbing) {
                if (now - bufferLoopWindowAt > 90000) {
                    bufferLoopWindowAt = now;
                    bufferLoopCount = 0;
                }
                bufferLoopCount++;
                if (bufferLoopCount >= 3 && bigFileMode) {
                    bufferBoosting = true;
                    bufferBoostUntil = now + 20000;
                    Object p = player();
                    java.lang.reflect.Method mm = p == null
                            ? null : playerMethod(p,
                            "setPlayWhenReady", boolean.class);
                    if (mm != null) mm.invoke(p, false);
                    if (loadingText != null)
                        loadingText.setText("高码率缓冲中");
                    if (loadingPill != null)
                        loadingPill.setVisibility(VISIBLE);
                }
            }
            if (!playing() && !bufferBoosting)
                bufferLoopCount = 0;
            lastPlayState = state;
        } catch (Throwable ignored) {}
    }

    static boolean isHiSpecText(String s) {
        if (s == null) return false;
        String u = s.toUpperCase();
        return s.contains("臻彩") || s.contains("原盘")
                || u.contains("REMUX") || u.contains("BLU-RAY")
                || u.contains("BLURAY") || u.contains("4K")
                || u.contains("2160") || u.contains("HDR")
                || u.contains("DOLBY") || s.contains("杜比");
    }

    /** v3.05 download speed: Wi-Fi power-save can cap
     *  sustained throughput well under the line rate;
     *  a low-latency Wi-Fi lock during big-file
     *  playback keeps the radio at full rate. It
     *  cannot beat a slow source/line itself. */
    private void updateWifiLock(boolean want) {
        try {
            if (want && wifiLock == null) {
                android.net.wifi.WifiManager wm =
                        (android.net.wifi.WifiManager) act
                                .getApplicationContext()
                                .getSystemService(
                                        Context.WIFI_SERVICE);
                if (wm == null) return;
                int mode = android.os.Build.VERSION.SDK_INT
                        >= 29 ? android.net.wifi.WifiManager
                                .WIFI_MODE_FULL_LOW_LATENCY
                        : android.net.wifi.WifiManager
                                .WIFI_MODE_FULL_HIGH_PERF;
                wifiLock = wm.createWifiLock(mode,
                        "zero-bigfile");
                wifiLock.setReferenceCounted(false);
            }
            if (wifiLock == null) return;
            if (want && !wifiLock.isHeld())
                wifiLock.acquire();
            else if (!want && wifiLock.isHeld())
                wifiLock.release();
        } catch (Throwable ignored) {}
    }

    private void updateStatsPill(int playState, long dur) {
        if (statsPill == null) return;
        long now = System.currentTimeMillis();
        long elapsed = now - statsLastAt;
        if (elapsed < 1000) return;
        statsLastAt = now;
        try {
            if (isPopupOpen() || playState == 4) {
                statsPill.setVisibility(GONE);
                return;
            }
            long rx = android.net.TrafficStats.getUidRxBytes(
                    android.os.Process.myUid());
            if (rx <= 0)
                rx = android.net.TrafficStats.getTotalRxBytes();
            boolean speedKnown = false;
            if (rx > 0 && statsLastRx > 0 && rx >= statsLastRx
                    && elapsed > 0) {
                double inst = (rx - statsLastRx) * 1000.0
                        / elapsed;
                statsSpeedBps = statsSpeedBps < 0 ? inst
                        : statsSpeedBps * 0.5 + inst * 0.5;
                speedKnown = true;
            }
            if (rx > 0) statsLastRx = rx;
            // v3.08 boss: 为什么这也能开 (11.7Mbps/12.3GB
            // movie turned black). Root: latch + bitrate
            // estimate were keyed/reset by episode POSITION
            // only, and the estimate was never reset at
            // all -- switching from a big file to another
            // movie (both position 0) carried the latched
            // black mode and the old >=40Mbps estimate
            // into the new title. Identity is now
            // position+episode name (title fallback);
            // a new identity resets latch, hint and the
            // whole estimate before any sample is taken.
            String specText = "";
            String epName = "";
            int epPos = -1;
            try {
                String t = titleSupplier.get();
                if (t != null) specText = t;
            } catch (Throwable ignored) {}
            try {
                List<String> eps = episodeSupplier.get();
                try {
                    Integer pp = episodePosSupplier.get();
                    if (pp != null) epPos = pp;
                } catch (Throwable ignored) {}
                epName = eps != null && epPos >= 0
                        && epPos < eps.size()
                        ? eps.get(epPos) : "";
                if (epName != null) specText += " " + epName;
            } catch (Throwable ignored) {}
            // v3.11 boss: 8Mbps/8.4GB误开. Identity was
            // position+episode name only, so two movies
            // whose episode is both a generic name
            // (正片/HD) at position 0 shared one latch:
            // black mode from the previous big file
            // carried into the small one. Signature now
            // includes the full title text as well.
            String sig = epPos + "|" + specText.trim();
            if (latchSig == null) {
                latchSig = sig;
                latchEpisodePos = epPos;
            } else if (!sig.equals(latchSig)
                    && sig.length() > 2) {
                latchSig = sig;
                latchEpisodePos = epPos;
                optHintShown = false;
                bigFileLatched = false;
                estLastBuffered = -1;
                estLastRx2 = -1;
                estLastPos = -1;
                estSampleMs = 0;
                estBitrateBps = 0;
                estTotalBytes = 0;
                estTotalMediaSec = 0;
                estPendBytes = 0;
                estPendMediaSec = 0;
                estCrossTicks = 0;
                trueCrossTicks = 0;
                applyBigFileMode(false);
                updateWifiLock(false);
            }
            float fps = 0f;
            int bitrate = 0, vw = 0, vh = 0;
            // v3.11: peakBitrate is a peak, not the
            // average -- it must never count as a true
            // >=40Mbps crossing (8Mbps-average file
            // can carry a far higher peak).
            boolean bitratePeakOnly = false;
            try {
                Object p = player();
                java.lang.reflect.Method vfm = p == null
                        ? null : playerMethod(p, "getVideoFormat");
                Object fmt = vfm == null ? null : vfm.invoke(p);
                if (fmt != null) {
                    fps = fmt.getClass().getField("frameRate")
                            .getFloat(fmt);
                    // v3.04 root: only "bitrate" was read;
                    // MKV/REMUX formats carry averageBitrate
                    // / peakBitrate instead, bitrate=-1.
                    bitrate = fmt.getClass().getField("bitrate")
                            .getInt(fmt);
                    if (bitrate <= 0) bitrate = fmt.getClass()
                            .getField("averageBitrate")
                            .getInt(fmt);
                    if (bitrate <= 0) {
                        bitrate = fmt.getClass()
                                .getField("peakBitrate")
                                .getInt(fmt);
                        bitratePeakOnly = bitrate > 0;
                    }
                    vw = fmt.getClass().getField("width")
                            .getInt(fmt);
                    vh = fmt.getClass().getField("height")
                            .getInt(fmt);
                    // v3.04 boss: 分辨率2560不对修真值.
                    // Format width/height can be the scaled/
                    // cropped size; decodedWidth/Height is
                    // the true coded size. Take the larger.
                    try {
                        int dw = fmt.getClass().getField(
                                "decodedWidth").getInt(fmt);
                        int dh = fmt.getClass().getField(
                                "decodedHeight").getInt(fmt);
                        if (dw > vw) vw = dw;
                        if (dh > vh) vh = dh;
                    } catch (Throwable ignored2) {}
                }
                // v3.04: scan current tracks (video+audio)
                // for fps/bitrate the video format lacks.
                if (p != null) { // always: true resolution too
                    try {
                        java.lang.reflect.Method tm =
                                playerMethod(p,
                                        "getCurrentTracks");
                        Object tracks = tm == null ? null
                                : tm.invoke(p);
                        java.lang.reflect.Method gm = tracks
                                == null ? null : tracks
                                .getClass().getMethod("getGroups");
                        java.util.List<?> groups = gm == null
                                ? null : (java.util.List<?>)
                                gm.invoke(tracks);
                        if (groups != null) {
                            int audioBr = 0;
                            for (Object g : groups) {
                                int len = ((Number) g.getClass()
                                        .getMethod("length")
                                        .invoke(g)).intValue();
                                for (int i = 0; i < len; i++) {
                                    boolean sel = (Boolean) g
                                            .getClass().getMethod(
                                                    "isTrackSelected",
                                                    int.class)
                                            .invoke(g, i);
                                    if (!sel) continue;
                                    Object f2 = g.getClass()
                                            .getMethod(
                                                    "getTrackFormat",
                                                    int.class)
                                            .invoke(g, i);
                                    if (f2 == null) continue;
                                    int w2 = f2.getClass()
                                            .getField("width")
                                            .getInt(f2);
                                    float fps2 = f2.getClass()
                                            .getField("frameRate")
                                            .getFloat(f2);
                                    int br2 = f2.getClass()
                                            .getField("bitrate")
                                            .getInt(f2);
                                    if (br2 <= 0) br2 = f2
                                            .getClass().getField(
                                                    "averageBitrate")
                                            .getInt(f2);
                                    if (w2 > 0) {
                                        int h2 = f2.getClass()
                                                .getField("height")
                                                .getInt(f2);
                                        try {
                                            int dw2 = f2.getClass()
                                                    .getField(
                                                    "decodedWidth")
                                                    .getInt(f2);
                                            int dh2 = f2.getClass()
                                                    .getField(
                                                    "decodedHeight")
                                                    .getInt(f2);
                                            if (dw2 > w2) w2 = dw2;
                                            if (dh2 > h2) h2 = dh2;
                                        } catch (Throwable ig) {}
                                        if ((long) w2 * h2
                                                > (long) vw * vh) {
                                            vw = w2; vh = h2;
                                        }
                                        if (fps <= 0 && fps2 > 0)
                                            fps = fps2;
                                        if ((bitrate <= 0
                                                || bitratePeakOnly)
                                                && br2 > 0) {
                                            bitrate = br2;
                                            bitratePeakOnly
                                                    = false;
                                        }
                                    } else if (br2 > 0) {
                                        audioBr += br2;
                                    }
                                }
                            }
                            if (bitrate > 0 && audioBr > 0)
                                bitrate += audioBr;
                        }
                    } catch (Throwable ignored2) {}
                }
                // v3.04 measured fps: decoder rendered
                // frames delta / time (real, labelled 约).
                if (p != null && playState == 3) {
                    try {
                        java.lang.reflect.Method cm =
                                playerMethod(p,
                                        "getVideoDecoderCounters");
                        Object ctr = cm == null ? null
                                : cm.invoke(p);
                        if (ctr != null) {
                            long frames = ctr.getClass()
                                    .getField(
                                    "renderedOutputBufferCount")
                                    .getInt(ctr);
                            long now2 = System
                                    .currentTimeMillis();
                            if (estFramesLast >= 0
                                    && frames > estFramesLast
                                    && now2 > estFramesAt) {
                                float inst = (frames
                                        - estFramesLast)
                                        * 1000f
                                        / (now2 - estFramesAt);
                                if (inst >= 5f
                                        && inst <= 240f)
                                    estFps = estFps <= 0
                                            ? inst : estFps
                                            * 0.6f + inst * 0.4f;
                            }
                            estFramesLast = frames;
                            estFramesAt = now2;
                        }
                    } catch (Throwable ignored2) {}
                }
                // v3.04 measured bitrate: bytes downloaded
                // per media-second newly buffered. Buffer
                // advance + played advance = media seconds
                // fetched in the interval.
                if (p != null && rx > 0) {
                    try {
                        java.lang.reflect.Method bm =
                                playerMethod(p,
                                        "getBufferedPosition");
                        long buffered = bm == null ? -1
                                : ((Number) bm.invoke(p))
                                .longValue();
                        long curPos = position();
                        if (buffered >= 0
                                && estLastBuffered >= 0
                                && estLastPos >= 0
                                && estLastRx2 > 0
                                && rx > estLastRx2) {
                            // v3.05: media seconds fetched =
                            // buffered advance + PLAYED
                            // advance (position delta).
                            // Elapsed wall time overcounted
                            // while buffering/paused and
                            // inflated bitrate/size estimates
                            // (boss photo: ~17.7Mbps/约7.1GB
                            // for a ~2GB episode).
                            double playedSec = (curPos
                                    - estLastPos) / 1000.0;
                            // v3.08: a seek (position jump
                            // far from wall-clock advance)
                            // invalidates this interval --
                            // buffered leaps to the seek
                            // target and would poison the
                            // average. Skip + re-baseline.
                            boolean seekJump = playedSec < -2
                                    || playedSec > elapsed
                                            / 1000.0 + 5;
                            if (seekJump) {
                                estPendBytes = 0;
                                estPendMediaSec = 0;
                            } else {
                                if (playedSec < 0)
                                    playedSec = 0;
                                double mediaSec = (buffered
                                        - estLastBuffered)
                                        / 1000.0 + playedSec;
                                double bytes = rx
                                        - estLastRx2;
                                if (mediaSec > 0
                                        && bytes > 0) {
                                    // v3.08: accumulate
                                    // pending until >=2
                                    // media-seconds, then
                                    // fold into the
                                    // cumulative average.
                                    // Tiny early intervals
                                    // (poster/danmaku uid
                                    // traffic over a sliver
                                    // of media) no longer
                                    // mint a huge instant
                                    // bitrate that latches.
                                    estPendBytes += bytes;
                                    estPendMediaSec
                                            += mediaSec;
                                    if (estPendMediaSec
                                            >= 2.0) {
                                        double inst =
                                                estPendBytes
                                                * 8.0
                                                / estPendMediaSec;
                                        if (inst > 200_000
                                                && inst
                                                < 400_000_000) {
                                            estTotalBytes +=
                                                    estPendBytes;
                                            estTotalMediaSec
                                                    += estPendMediaSec;
                                            estBitrateBps =
                                                    estTotalBytes
                                                    * 8.0
                                                    / estTotalMediaSec;
                                            estSampleMs
                                                    += elapsed;
                                        }
                                        estPendBytes = 0;
                                        estPendMediaSec = 0;
                                    }
                                }
                            }
                        }
                        if (buffered >= 0) {
                            estLastBuffered = buffered;
                            estLastRx2 = rx;
                            estLastPos = curPos;
                        }
                    } catch (Throwable ignored2) {}
                }
                if (p != null) { // videoSize may be truer
                    java.lang.reflect.Method vsm =
                            playerMethod(p, "getVideoSize");
                    Object vs = vsm == null ? null
                            : vsm.invoke(p);
                    if (vs != null) {
                        int sw = vs.getClass().getField(
                                "width").getInt(vs);
                        int sh = vs.getClass().getField(
                                "height").getInt(vs);
                        if ((long) sw * sh > (long) vw * vh) {
                            vw = sw; vh = sh;
                        }
                    }
                }
            } catch (Throwable ignored) {}
            if (fps < 0) fps = 0;
            if (bitrate < 0) bitrate = 0;
            // specText/epName/epPos computed at the top
            // of this tick (v3.08 signature reset).
            float specFps = 0f;
            try {
                java.util.regex.Matcher fm = java.util.regex
                        .Pattern.compile(
                                "(?i)(\\d{2,3})\\s*(?:fps|帧)")
                        .matcher(specText);
                if (fm.find()) {
                    int v = Integer.parseInt(fm.group(1));
                    if (v >= 20 && v <= 240) specFps = v;
                }
            } catch (Throwable ignored) {}
            boolean specHfr = specFps >= 48f
                    || specText.toUpperCase().contains("HFR")
                    || specText.contains("高帧率");
            float showFps = fps > 0 ? fps : specFps > 0
                    ? specFps : estFps;
            boolean fpsApprox = fps <= 0 && specFps <= 0
                    && estFps > 0;
            // file size: declared GB/MB first (real)
            String sizeText = "";
            double sizeBytes = 0;
            boolean sizeDeclared = false;
            try {
                // v3.03 boss: 单集20GB以上判定 -- the
                // EPISODE's own size decides, so search
                // the episode name before the title.
                java.util.regex.Matcher m = java.util.regex
                        .Pattern.compile(
                                "(?i)(\\d+(?:\\.\\d+)?)\\s*(GB|MB)\\b")
                        .matcher(epName);
                boolean sizeFound = m.find();
                if (!sizeFound) {
                    m = java.util.regex.Pattern.compile(
                            "(?i)(\\d+(?:\\.\\d+)?)\\s*(GB|MB)\\b")
                            .matcher(specText);
                    sizeFound = m.find();
                }
                if (sizeFound) {
                    double v = Double.parseDouble(m.group(1));
                    boolean gb = m.group(2)
                            .equalsIgnoreCase("GB");
                    sizeDeclared = true;
                    sizeBytes = v * (gb ? 1e9 : 1e6);
                    sizeText = m.group(1)
                            + m.group(2).toUpperCase();
                }
            } catch (Throwable ignored) {}
            // bitrate fallback: derived from size/duration
            double showBitrate = bitrate;
            boolean bitrateApprox = bitratePeakOnly;
            if (showBitrate <= 0 && sizeBytes > 0 && dur > 0) {
                showBitrate = sizeBytes * 8.0 / (dur / 1000.0);
                bitrateApprox = true;
            }
            // v3.11: a measured estimate beats a peak
            // value for display and for detection.
            if ((showBitrate <= 0 || bitratePeakOnly)
                    && estBitrateBps > 0) {
                showBitrate = estBitrateBps;
                bitrateApprox = true;
            }
            if (sizeText.isEmpty() && showBitrate > 0
                    && dur > 0) {
                double gb = showBitrate / 8.0
                        * (dur / 1000.0) / 1e9;
                sizeBytes = gb * 1e9;
                sizeText = gb >= 0.1
                        ? "约" + String.format(
                                java.util.Locale.US,
                                "%.1fGB", gb)
                        : "约" + Math.round(gb * 1000) + "MB";
            }
            if (sizeText.isEmpty() && bitrate > 0 && dur > 0) {
                double gb = bitrate / 8.0 * (dur / 1000.0)
                        / 1e9;
                sizeBytes = gb * 1e9;
                sizeText = gb >= 0.1
                        ? "约" + String.format(
                                java.util.Locale.US,
                                "%.1fGB", gb)
                        : "约" + Math.round(gb * 1000) + "MB";
            }
            // v3.02/v3.03 boss: 开始播放自动小提示. Fires on
            // high-res, high-frame-rate (format OR declared
            // spec), or a genuinely big file; buffering
            // counts too, once per title+episode+format.
            // v3.05 boss: hint only for the >=20GB class
            // (2GB 4K episode must not fire it), wording
            // is his short version exactly.
            // v3.05 boss: 判定只看码率高或20G左右,
            // 不用名字 -- no title/spec-text trigger.
            // v3.08 boss: 估算稳再判定. Declared size and
            // format bitrate are true values -> immediate.
            // Estimated-only crossing must be STABLE:
            // >=15 cumulative media-seconds sampled and
            // >=3 consecutive 1s ticks over the line
            // before it may latch black mode / hint.
            // v3.11 boss: 8Mbps/8.4GB误开. Peak bitrate
            // no longer counts as true (above), and a
            // true-value crossing must now SUSTAIN for
            // 3 playing ticks before latching: right
            // after switching titles the player can
            // still report the PREVIOUS title's format
            // (>=40Mbps) for a tick or two while the
            // new one buffers, which latched black
            // mode onto the small file permanently
            // (迈线锁定). Declared-size titles now turn
            // black ~3s into playback instead of
            // instantly -- the price of not latching
            // on a stale format.
            boolean trueCross = (!bitratePeakOnly
                            && bitrate >= 40e6)
                    || (sizeDeclared && sizeBytes >= 18e9);
            boolean estCross = !trueCross
                    && (showBitrate >= 40e6
                    || (showBitrate > 0 && dur > 0
                            && showBitrate / 8.0
                                    * (dur / 1000.0)
                                    >= 18e9));
            boolean playingNow = playState == 3;
            trueCrossTicks = trueCross && playingNow
                    ? trueCrossTicks + 1 : 0;
            estCrossTicks = estCross && playingNow
                    ? estCrossTicks + 1 : 0;
            boolean estStable = estTotalMediaSec >= 15.0
                    && estCrossTicks >= 3;
            boolean bigFileHint = trueCrossTicks >= 3
                    || (estCross && estStable);
            try {
                // v3.06 boss: 提示一会开一会关, 只弹一次.
                // Root: measured bitrate/size estimates
                // cross the big-file threshold back and
                // forth while buffering; the old code
                // cleared its signature whenever detection
                // dipped false, so the next true tick
                // re-fired the hint. Latch by episode
                // position instead: detection, resolution
                // and title-text changes can never re-arm
                // it. Only moving to another episode can.
                // v3.08: identity reset (position+name)
                // already ran at the top of this tick;
                // position-only reset removed (it missed
                // movie->movie switches at position 0).
                // v3.06 boss: 迈线一次一直开锁定. Once
                // detection crosses the line this episode,
                // it stays on even if later estimates dip
                // below it -- no toggling black mode,
                // speed pill, wifi lock or hint.
                if (bigFileHint) bigFileLatched = true;
                bigFileHint = bigFileLatched;
                // v3.17 boss: 高规格玩家成就 -- first
                // real high-spec latch records the badge
                // (from this version on, no backfill).
                if (bigFileLatched && !achBigRecorded) {
                    achBigRecorded = true;
                    try {
                        act.getSharedPreferences("phone",
                                Context.MODE_PRIVATE).edit()
                                .putBoolean("ach_bigfile", true)
                                .apply();
                    } catch (Throwable ignored) {}
                }
                if (bigFileHint && !optHintShown
                        && (playState == 3 || playState == 2)
                        && vw > 0 && optHint != null) {
                    optHintShown = true;
                    optHint.setText(
                            "高规格影视 · 极致优化已开启");
                    optHint.setVisibility(VISIBLE);
                    optHint.bringToFront();
                    optHint.animate().cancel();
                    optHint.setAlpha(0f);
                    optHint.setTranslationY(-dp(8));
                    optHint.animate().alpha(1f)
                            .translationY(0)
                            .setStartDelay(0)
                            .setDuration(320)
                            .withEndAction(() ->
                                    optHint.animate()
                                            .alpha(0f)
                                            .setStartDelay(2600)
                                            .setDuration(420)
                                            .start())
                            .start();
                }
            } catch (Throwable ignored) {}
            // v3.03 boss: 普通播放不显网速, 只大文件显;
            // 大文件播放框全黑; 单集20GB以上判定.
            // Strictly single-episode size >= 20GB
            // (declared in the episode/title text, or
            // estimated bitrate x duration when the
            // format carries a real bitrate). Resolution/
            // fps alone no longer count as big-file.
            // v3.04: boss photo 猛攻（臻彩）2560x1440
            // REMUX-class never turned black: size was
            // unknown (no GB text, format bitrate -1) so
            // the strict 20GB test could never pass.
            // 20GB stays the size standard; when size is
            // still unknown, high-spec class (臻彩/REMUX/
            // 原盘/Blu-ray/4K text or >=2560 wide) is
            // treated as big-file. Once a real/estimated
            // size is known it decides alone.
            boolean hiSpec = isHiSpecText(specText)
                    || Math.max(vw, vh) >= 2560;
            hiSpecMode = hiSpec;
            // v3.05 boss: 单集20GB以上 is THE standard.
            // v3.04 let hi-spec text/width alone trigger,
            // so a ~2GB 3840-wide episode turned black +
            // showed speed (boss photo 风骚律师 约7.1GB
            // estimated, ~2GB real). Now: declared size
            // decides; undeclared, measured/declared
            // bitrate x duration decides (50GB+ 猛攻
            // est. ~34GB still triggers; 2GB ep. est.
            // well under 20GB does not). Hi-spec text is
            // only a provisional until the first bitrate
            // estimate lands (seconds), then size rules
            // and black mode switches back off if small.
            // v3.05 boss: 只看码率高或20G左右, 不用名字.
            // High bitrate >=40Mbps (猛攻 ~49.9Mbps) OR
            // single-episode size around 20GB+ (>=18GB
            // declared/estimated) triggers; title text
            // (臻彩/4K/REMUX) and width never trigger --
            // the ~2GB 3840-wide episode stays normal.
            // v3.08: same stable-estimate gate as hint.
            boolean bigFile = bigFileHint;
            // v3.06 boss: 迈线一次一直开锁定 (same latch
            // as the hint above; estimates dipping back
            // under the line never switch it off).
            if (bigFile) bigFileLatched = true;
            bigFile = bigFileLatched;
            if (vw > 0 || sizeBytes > 0 || showBitrate > 0
                    || bigFile)
                applyBigFileMode(bigFile);
            updateWifiLock(bigFile
                    && (playState == 2 || playState == 3));
            StringBuilder sb = new StringBuilder();
            if (bigFile && !speedKnown
                    && statsSpeedBps < 0) {
                sb.append("↓ 检测中");
            } else if (bigFile
                    && (speedKnown || statsSpeedBps >= 0)) {
                double bps = Math.max(0, statsSpeedBps);
                double mbps = bps / 1e6;
                sb.append("↓ ").append(mbps >= 1
                        ? String.format(java.util.Locale.US,
                                "%.1f MB/s", mbps)
                        : Math.round(bps / 1024) + " KB/s");
            }
            if (vw > 0 && vh > 0) {
                if (sb.length() > 0) sb.append(" · ");
                // v3.05 boss: 分辨率还是假的吗 (2560x1440
                // on a 4K-class title). Show decoded size
                // as-is; if the source DECLARES 4K/2160
                // but decodes smaller, say both instead
                // of passing either off as the truth.
                boolean declares4k = specText
                        .toUpperCase().contains("4K")
                        || specText.contains("2160")
                        || specText.contains("3840");
                if (declares4k && Math.max(vw, vh) < 3840)
                    sb.append("源标4K·实际");
                sb.append(vw).append("×").append(vh);
            }
            if (showFps > 0) {
                if (sb.length() > 0) sb.append(" · ");
                if (fpsApprox) sb.append("约");
                sb.append(Math.round(showFps)).append("fps");
            } else if (bigFile) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("帧率检测中");
            }
            if (showBitrate > 0) {
                if (sb.length() > 0) sb.append(" · ");
                if (bitrateApprox) sb.append("约");
                sb.append(String.format(java.util.Locale.US,
                        "%.1f Mbps", showBitrate / 1e6));
            }
            if (showBitrate <= 0 && bigFile) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("码率检测中");
            }
            if (!sizeText.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(sizeText);
            } else if (bigFile) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("大小检测中");
            }
            if (sb.length() == 0) {
                // nothing measurable yet (still preparing):
                // keep hidden rather than show an empty pill
                statsPill.setVisibility(GONE);
                return;
            }
            statsPill.setText(sb.toString());
            // v3.02 boss: 跟控制条显隐,控制条藏它就藏
            // v3.06: locked/popup count as controls-off.
            boolean showStats = controlsOn && !locked
                    && !isPopupOpen();
            statsPill.animate().cancel();
            statsPill.setAlpha(showStats ? 0.95f : 0f);
            statsPill.setVisibility(showStats
                    ? VISIBLE : INVISIBLE);
            statsPill.bringToFront();
        } catch (Throwable ignored) {}
    }

    // ---- drawers ----
    private void closeDrawer() {
        sourceGen++; // stop 换源 polling
        drawer.setVisibility(GONE);
        // v2.75: popup gone -> controls come back
        // (unless 换源 sheet is still open), then
        // normal 4s auto-hide resumes.
        restoreControlsAfterPopup();
    }

    private void openDrawer(String title) {
        sourceGen++; // any new drawer cancels 换源 polling
        removeSourceSheet(false);
        drawerBox.removeAllViews();
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        int headKind = title.contains("画面") ? 23
                : title.contains("倍速") ? 15
                : title.contains("选集") ? 20
                : title.contains("弹幕设置") ? 6
                : title.contains("弹幕") ? 0
                : title.contains("跳过") ? 22 : 0;
        head.addView(iconTitle(headKind, title, 18),
                new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(closePill(v -> closeDrawer()));
        drawerBox.addView(head);
        main.removeCallbacks(hideRunnable);
        drawer.setVisibility(VISIBLE);
        drawer.bringToFront();
        // v2.75 boss: 弹窗时控制条图标消失，不要压
        // 弹窗. Hide top/bottom bars + lock icon for
        // as long as the drawer is open; closeDrawer
        // restores them. (Reverts v2.74, which kept
        // them in front: 画面 over 关闭, lock over
        // the popup edge in boss photos.)
        if (!locked) hideControlsForPopup();
        drawerBox.setTranslationX(dp(360));
        drawerBox.animate().translationX(0).setDuration(380)
                .setInterpolator(new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)).start();
    }



    // ---------- v2.83 智能跳过片头片尾 ----------
    // Boss: 每剧标记一次自动跳. Mark intro end / outro
    // start once for a drama; every later episode of the
    // same drama auto-skips. Manual seek back into the
    // intro is respected (once per episode only).

    private android.content.SharedPreferences skipPrefs() {
        return act.getSharedPreferences("hg_skip",
                Context.MODE_PRIVATE);
    }

    private void refreshSkipMarks() {
        String title = dmTitle();
        if (title.equals(skipTitle)) return;
        skipTitle = title;
        skipOpeningMs = 0;
        skipEndingRemainMs = 0;
        if (!title.isEmpty()) {
            String raw = skipPrefs().getString(
                    "skip|" + title, "");
            try {
                String[] parts = raw.split(",");
                if (parts.length == 2) {
                    skipOpeningMs = Long.parseLong(parts[0]);
                    skipEndingRemainMs =
                            Long.parseLong(parts[1]);
                }
            } catch (Throwable ignored) {}
        }
        if (skipBtn != null)
            skipBtn.setTextColor(skipOpeningMs > 0
                    || skipEndingRemainMs > 0
                    ? (bigFileMode ? Color.WHITE : 0xFFFFB02E)
                    : Color.WHITE);
    }

    private void saveSkipMarks() {
        if (skipTitle == null || skipTitle.isEmpty()) return;
        if (skipOpeningMs <= 0 && skipEndingRemainMs <= 0)
            skipPrefs().edit()
                    .remove("skip|" + skipTitle).apply();
        else
            skipPrefs().edit().putString("skip|" + skipTitle,
                    skipOpeningMs + "," + skipEndingRemainMs)
                    .apply();
        if (skipBtn != null)
            skipBtn.setTextColor(skipOpeningMs > 0
                    || skipEndingRemainMs > 0
                    ? (bigFileMode ? Color.WHITE : 0xFFFFB02E)
                    : Color.WHITE);
    }

    private void maybeSmartSkip() {
        refreshSkipMarks();
        if (skipOpeningMs <= 0 && skipEndingRemainMs <= 0)
            return;
        if (!playing() || seeking || scrubbing || speedHold)
            return;
        long pos = position(), dur = duration();
        if (dur < 60000 || pos < 800) return;
        int ep = -1;
        try {
            Integer p = episodePosSupplier.get();
            if (p != null) ep = p;
        } catch (Throwable ignored) {}
        String key = skipTitle + "|" + ep + "|" + dur;
        if (!key.equals(skipEpisodeKey)) {
            skipEpisodeKey = key;
            skipIntroDone = false;
            skipOutroDone = false;
        }
        if (!skipIntroDone && skipOpeningMs > 0
                && skipOpeningMs < dur / 3
                && pos < skipOpeningMs) {
            skipIntroDone = true;
            seekTo(skipOpeningMs);
            showHint("已跳过片头");
            return;
        }
        if (pos >= skipOpeningMs) skipIntroDone = true;
        long remain = dur - pos;
        if (!skipOutroDone && skipEndingRemainMs > 0
                && skipEndingRemainMs < dur / 3
                && remain <= skipEndingRemainMs
                && remain > 800) {
            List<String> eps = null;
            try { eps = episodeSupplier.get(); }
            catch (Throwable ignored) {}
            int count = eps == null ? 0 : eps.size();
            if (ep >= 0 && ep < count - 1) {
                skipOutroDone = true;
                showHint("已跳过片尾");
                episodeClick.accept(ep + 1);
            }
        }
    }

    private void openSkipDrawer() {
        refreshSkipMarks();
        openDrawer("智能跳过");
        // v2.84 boss: 智能跳过弹窗底部被裁滑动不了 --
        // content was added straight to the fixed-height
        // drawerBox; in the short portrait player frame
        // the cards + clear button overflowed and clipped
        // with no way to scroll. Wrap in a ScrollView
        // (same as 弹幕设置/选集) so everything is
        // reachable, bottom padding included.
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(true);
        sv.setFillViewport(false);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(18));
        sv.addView(col);
        drawerBox.addView(sv,
                new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView intro = text("每部剧只标记一次，之后每一集"
                + "自动跳过片头片尾。拖到片头结束处点"
                + "「标记片头」，拖到片尾开始处点"
                + "「标记片尾」即可。", 13, 0xFFCFC9DE, false);
        intro.setLineSpacing(0, 1.35f);
        intro.setPadding(0, dp(14), 0, dp(4));
        col.addView(intro);
        col.addView(skipMarkRow(true));
        col.addView(skipMarkRow(false));
        LinearLayout clear = iconPill(14, "清除本剧标记", v -> {
            skipOpeningMs = 0;
            skipEndingRemainMs = 0;
            saveSkipMarks();
            showHint("已清除本剧跳过标记");
            openSkipDrawer();
        });
        LinearLayout.LayoutParams clearLp =
                new LinearLayout.LayoutParams(-1, dp(42));
        clearLp.topMargin = dp(18);
        col.addView(clear, clearLp);
    }

    private LinearLayout skipMarkRow(final boolean opening) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(plainGlass(18));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams cardLp =
                new LinearLayout.LayoutParams(-1, -2);
        cardLp.topMargin = dp(14);
        card.setLayoutParams(cardLp);
        long mark = opening ? skipOpeningMs
                : skipEndingRemainMs;
        LinearLayout head = iconTitle(22,
                (opening ? "片头" : "片尾")
                + (mark > 0 ? " · 已标记 " + fmt(mark)
                        + (opening ? "" : "（距结尾）")
                        : " · 未标记"), 15);
        card.addView(head);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        LinearLayout markBtn = iconPill(22,
                opening ? "标记片头" : "标记片尾", v -> {
            long pos = position(), dur = duration();
            if (dur < 60000) {
                showHint("还没加载好，稍后再标记");
                return;
            }
            if (opening) {
                if (pos < 3000 || pos > dur / 2) {
                    showHint("请先拖到片头结束处再标记");
                    return;
                }
                skipOpeningMs = pos;
                skipIntroDone = true;
            } else {
                long remain = dur - pos;
                if (remain < 3000 || remain > dur / 2) {
                    showHint("请先拖到片尾开始处再标记");
                    return;
                }
                skipEndingRemainMs = remain;
            }
            saveSkipMarks();
            showHint((opening ? "片头" : "片尾")
                    + "已标记，之后每集自动跳");
            openSkipDrawer();
        });
        row.addView(markBtn, new LinearLayout.LayoutParams(
                0, dp(40), 1f));
        for (final int delta : new int[]{-5, 5}) {
            TextView adj = pill((delta < 0 ? "-5秒" : "+5秒"),
                    v -> {
                        if (opening && skipOpeningMs > 0)
                            skipOpeningMs = Math.max(1000,
                                    skipOpeningMs
                                            + delta * 1000L);
                        if (!opening
                                && skipEndingRemainMs > 0)
                            skipEndingRemainMs = Math.max(1000,
                                    skipEndingRemainMs
                                            + delta * 1000L);
                        saveSkipMarks();
                        openSkipDrawer();
                    });
            LinearLayout.LayoutParams adjLp =
                    new LinearLayout.LayoutParams(dp(64), dp(40));
            adjLp.leftMargin = dp(8);
            row.addView(adj, adjLp);
        }
        card.addView(row);
        return card;
    }

    private void openSpeedDrawer() {
        openDrawer("倍速");
        float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f};
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, dp(16), 0, 0);
        for (int i = 0; i < speeds.length; i += 3) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = 0; j < 3 && i + j < speeds.length; j++) {
                final float s = speeds[i + j];
                TextView chip = pill(s + "x", v -> {
                    setSpeed(s);
                    showHint(s + "x 倍速");
                    closeDrawer();
                });
                if (Math.abs(s - speed) < 0.01f)
                    chip.setTextColor(bigFileMode ? Color.WHITE : accent);
                LinearLayout.LayoutParams cp =
                        new LinearLayout.LayoutParams(0, -2, 1f);
                if (j > 0) cp.leftMargin = dp(8);
                if (i > 0) cp.topMargin = dp(8);
                row.addView(chip, cp);
            }
            grid.addView(row);
        }
        drawerBox.addView(grid); // v2.31 boss: 倍速弹窗删弹幕
        // v3.46 boss: 倍速记忆放到播放界面倍速里, 设置
        // 里删掉. Same pref speed_memory default on;
        // turning on remembers current speed right away.
        boolean[] memOn = {act.getSharedPreferences(
                "phone", Context.MODE_PRIVATE)
                .getBoolean("speed_memory", true)};
        LinearLayout memRow = iconPill(15,
                "倍速记忆" + (memOn[0]
                        ? "（开，点按切换）"
                        : "（关，点按切换）"), null);
        ((IconView) memRow.getChildAt(0)).on = memOn[0];
        memRow.setOnClickListener(v -> {
            memOn[0] = !memOn[0];
            android.content.SharedPreferences.Editor ed =
                    act.getSharedPreferences("phone",
                            Context.MODE_PRIVATE).edit()
                            .putBoolean("speed_memory",
                                    memOn[0]);
            if (memOn[0]) ed.putFloat("last_speed", speed);
            ed.apply();
            ((IconView) memRow.getChildAt(0)).on = memOn[0];
            memRow.getChildAt(0).invalidate();
            ((TextView) memRow.getChildAt(1)).setText(
                    "倍速记忆" + (memOn[0]
                            ? "（开，点按切换）"
                            : "（关，点按切换）"));
        });
        LinearLayout.LayoutParams memLp =
                new LinearLayout.LayoutParams(-1, -2);
        memLp.topMargin = dp(16);
        drawerBox.addView(memRow, memLp);
    }

    private void openEpisodeDrawer() {
        syncEpTitle(); // v3.47 ensure 集名 fetch started
        openDrawer("选集");
        List<String> eps = null;
        int curPos = -1;
        try { eps = episodeSupplier.get(); } catch (Throwable ignored) {}
        try {
            Integer cp = episodePosSupplier.get();
            if (cp != null) curPos = cp;
        } catch (Throwable ignored) {}
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(0, dp(14), 0, dp(6));
        if (eps == null || eps.isEmpty()) {
            grid.addView(text("暂无选集信息", 14, 0xFFA7A5B3, false));
        } else {
            for (int i = 0; i < eps.size(); i += 4) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int j = 0; j < 4 && i + j < eps.size(); j++) {
                    final int pos = i + j;
                    String name = eps.get(pos);
                    if (name == null || name.isEmpty())
                        name = String.valueOf(pos + 1);
                    final String epName = name;
                    TextView chip = pill(name, v -> {
                        closeDrawer();
                        episodeClick.accept(pos);
                        showHint("切换到 " + epName);
                    });
                    // v3.47 集名同步: 选集抽屉也带真实
                    // 集名第二行 (已加载的严格匹配结果,
                    // 按真实集号取; 没加载到不显示不编).
                    String real = "";
                    try {
                        if (epTitles != null) {
                            int no = Integer.parseInt(
                                HgVideoActivity.drawerEpNumber(
                                        name, pos));
                            String rt = epTitles.get(no);
                            if (rt != null) real = rt;
                        }
                    } catch (Throwable ignored) {}
                    if (!real.isEmpty()
                            && !real.equals(name)) {
                        String shown = name + "\n" + real;
                        android.text.SpannableString sp =
                            new android.text.SpannableString(
                                    shown);
                        int from = name.length() + 1;
                        sp.setSpan(new android.text.style
                            .RelativeSizeSpan(0.85f),
                            from, shown.length(),
                            android.text.Spanned
                                .SPAN_EXCLUSIVE_EXCLUSIVE);
                        sp.setSpan(new android.text.style
                            .ForegroundColorSpan(0xE6FFFFFF),
                            from, shown.length(),
                            android.text.Spanned
                                .SPAN_EXCLUSIVE_EXCLUSIVE);
                        chip.setText(sp);
                        chip.setMaxLines(2);
                    } else {
                        chip.setSingleLine(true);
                    }
                    chip.setEllipsize(
                            android.text.TextUtils.TruncateAt.END);
                    if (pos == curPos)
                        chip.setTextColor(bigFileMode
                                ? Color.WHITE : accent);
                    LinearLayout.LayoutParams cp =
                            new LinearLayout.LayoutParams(0, -2, 1f);
                    if (j > 0) cp.leftMargin = dp(8);
                    if (i > 0) cp.topMargin = dp(8);
                    row.addView(chip, cp);
                }
                grid.addView(row);
            }
        }
        sv.addView(grid);
        drawerBox.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    // ---- gestures ----
    private final class GestureListener implements OnTouchListener {
        private float downX, downY, lastX, lastY;
        private long downAt, lastTapAt;
        private float lastTapX;
        private int mode; // 0 none 1 seek 2 bright 3 volume
        private long seekStartPos;
        private float brightStart, volStart;
        private boolean longPressing;
        private boolean holdWasPlaying;
        // v2.36 boss: 长按左半屏2倍快退, 右半屏2倍快进,
        // 松手恢复. Player has no negative speed, so
        // rewind = pause + step back 0.5s every 250ms
        // (net -2x); forward = real 2x playback speed.
        private long rewindTarget = 0;
        private final Runnable rewindTick = new Runnable() {
            @Override public void run() {
                if (!longPressing || holdDir >= 0) return;
                // own target clock: monotonic -2x even if
                // reported position lags while scrubbing
                rewindTarget = Math.max(0, rewindTarget - 500);
                seekTo(rewindTarget);
                showHintHold("2x 快退中");
                main.postDelayed(this, 250);
            }
        };
        private final Runnable longPress = () -> {
            longPressing = true;
            speedHold = true;
            holdDir = downX < getWidth() / 2f ? -1 : 1;
            holdWasPlaying = playing();
            if (holdDir > 0) {
                // v2.49: proven Players.setSpeed path
                // (see applyHoldSpeed), not raw reflection.
                applyHoldSpeed(2f);
                showHintHold("2x 快进中");
            } else {
                // v2.49 real-time rewind: scrubbing mode
                // suppresses playback and renders each
                // stepped frame live, no loading cover.
                setScrubbing(true);
                rewindTarget = position();
                showHintHold("2x 快退中");
                main.post(rewindTick);
            }
        };
        private void endLongPress() {
            main.removeCallbacks(rewindTick);
            longPressing = false;
            speedHold = false;
            if (holdDir < 0) {
                // v2.49 leave scrubbing; playback resumes
                // exactly as before the hold (playWhenReady
                // was never touched).
                setScrubbing(false);
            }
            holdDir = 0;
            // v2.74 boss: 快进不显示. Items that tried to
            // enter during 2x were dropped; re-decide at
            // normal speed when the hold ends.
            resetDanmuStates();
            if (danmuLayer != null) {
                danmuLayer.invalidate();
                danmuLayer.postInvalidateOnAnimation();
            }
            hideCenterKind(); // v2.69 hold icon down
            setSpeed(speed); // restore chosen speed
            showHint(speedLabel());
            sync();
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            if (locked) {
                // v2.36 boss: 再点屏幕, 锁定图标出现
                if (e.getActionMasked()
                        == MotionEvent.ACTION_DOWN)
                    showLockIcon();
                return true; // v2.28 锁定防误触
            }
            int w = getWidth(), h = getHeight();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // v2.49: portrait detail sits in a scroll
                    // column; without this the parent can
                    // intercept mid-hold and cancel the
                    // long-press before it fires.
                    if (v.getParent() != null)
                        v.getParent()
                            .requestDisallowInterceptTouchEvent(true);
                    downX = lastX = e.getX();
                    downY = lastY = e.getY();
                    downAt = System.currentTimeMillis();
                    mode = 0;
                    longPressing = false;
                    main.postDelayed(longPress, 550);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (longPressing) return true; // v2.36 hold wins
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    if (mode == 0 && Math.hypot(dx, dy) > dp(18)) {
                        main.removeCallbacks(longPress);
                        if (Math.abs(dx) > Math.abs(dy)) {
                            mode = 1;
                            seekStartPos = position();
                            setScrubbing(true); // v2.49 preview
                        } else if (downX < w / 2f) {
                            mode = 2;
                            WindowManager.LayoutParams lp =
                                    act.getWindow().getAttributes();
                            brightStart = lp.screenBrightness < 0
                                    ? 0.5f : lp.screenBrightness;
                        } else {
                            mode = 3;
                            AudioManager am = (AudioManager) act
                                    .getSystemService(Context.AUDIO_SERVICE);
                            volStart = am == null ? 0 : am.getStreamVolume(
                                    AudioManager.STREAM_MUSIC);
                        }
                    }
                    if (mode == 1) {
                        long dur = duration();
                        if (dur > 0) {
                            long target = seekStartPos
                                    + (long) (dx / w * dur * 0.5f);
                            target = Math.max(0, Math.min(target, dur));
                            showHint((dx >= 0 ? "快进 " : "快退 ")
                                    + fmt(target) + " / " + fmt(dur));
                            seek.setValue((float) target / dur);
                            // v2.49 small preview + live frame
                            scrubSeekTo(target);
                            showPreview(target, dur);
                        }
                    } else if (mode == 2) {
                        float b = Math.max(0.02f, Math.min(1f,
                                brightStart - dy / h));
                        WindowManager.LayoutParams lp =
                                act.getWindow().getAttributes();
                        lp.screenBrightness = b;
                        act.getWindow().setAttributes(lp);
                        showHint("亮度 " + Math.round(b * 100) + "%");
                    } else if (mode == 3) {
                        AudioManager am = (AudioManager) act
                                .getSystemService(Context.AUDIO_SERVICE);
                        if (am != null) {
                            int max = am.getStreamMaxVolume(
                                    AudioManager.STREAM_MUSIC);
                            int vol = Math.max(0, Math.min(max,
                                    Math.round(volStart - dy / h * max)));
                            am.setStreamVolume(AudioManager.STREAM_MUSIC,
                                    vol, 0);
                            showHint("音量 " + Math.round(
                                    vol * 100f / Math.max(1, max)) + "%");
                        }
                    }
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (v.getParent() != null)
                        v.getParent()
                            .requestDisallowInterceptTouchEvent(false);
                    main.removeCallbacks(longPress);
                    if (longPressing) {
                        endLongPress();
                        return true;
                    }
                    if (mode == 1) {
                        long dur = duration();
                        if (dur > 0) {
                            float dx = e.getX() - downX;
                            seekTo(seekStartPos
                                    + (long) (dx / w * dur * 0.5f));
                        }
                        setScrubbing(false);
                        hidePreview();
                        hideCenterKind(); // v2.69
                        mode = 0;
                        return true;
                    }
                    if (mode != 0) { mode = 0; return true; }
                    long now = System.currentTimeMillis();
                    if (now - downAt < 300) {
                        if (now - lastTapAt < 320
                                && Math.abs(e.getX() - lastTapX) < dp(80)) {
                            // double tap
                            lastTapAt = 0;
                            if (e.getX() < w * 0.35f) {
                                seekTo(position() - 10000);
                                showHint("-10秒");
                            } else if (e.getX() > w * 0.65f) {
                                seekTo(position() + 10000);
                                showHint("+10秒");
                            } else {
                                togglePlay();
                            }
                        } else {
                            lastTapAt = now;
                            lastTapX = e.getX();
                            main.postDelayed(() -> {
                                if (lastTapAt == now)
                                    setControls(!controlsOn);
                            }, 330);
                        }
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }
}

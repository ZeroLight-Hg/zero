package com.hg.tvmovie;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;


import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 极简影视 — TV VOD shell (same series as 极简直播).
 * Shell only: no built-in interfaces/content; user adds own 苹果CMS interfaces.
 */
public class HgHomeActivity extends Activity {
    /** Own functional interface: java.util.function needs API 24. */
    interface TextCallback { void onText(String text); }

    // v4.4: constants are fallback only; onCreate overwrites from
    // PackageManager (real installed version). v4.3 shipped package
    // vc34 with in-app 4.2/33, so after installing it still thought
    // itself old and downloaded the same update again.
    private static int VERSION_CODE = 62;
    private static String VERSION_NAME = "8.6";
    private static final int EP_COLS = 6;

    private enum Screen { HOME, SEARCH, SETTINGS }

    private Store store;
    private Store.Api overrideApi; // v8.0 transient site
    private PosterLoader posters;
    private ContentCache contentCache;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(2); // v3.8 upload audit: less parallel download = less ACK upload
    // v3.8 bounded TMDB pool: 2 wide + staggered prefetch. Alarm
    // 94KB/s upload was mostly TCP ACKs from parallel image/meta
    // downloads (20-title prefetch x ~4 requests each).
    private final ExecutorService tmdbPool = Executors.newFixedThreadPool(2);
    private void tmdbRun(Runnable r) {
        try {
            tmdbPool.execute(() -> {
                try { r.run(); } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    /** Background work guard: no Throwable (incl. OOM) kills the app. */
    private void bgRun(Runnable r) {
        try {
            bg.execute(() -> {
                try { r.run(); } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    private void showPrepBar() {
        if (prepBar != null) prepBar.setVisibility(View.VISIBLE);
    }
    private void hidePrepBar() {
        if (prepBar != null) prepBar.setVisibility(View.GONE);
    }

    private FrameLayout root;
    private ViewGroup homeView;
    private LinearLayout searchView, settingsView;
    private FrameLayout splashView, cardLayer;
    private TextView clockView, headerApiView, toastView, exitHintView;
    private Screen screen = Screen.HOME;

    // home state (v1.1 big-poster: slim rail + hero showcase + poster rows)
    private static final class Row {
        String title = "";
        String typeId = "";
        int page = 1, pageCount = 1;
        boolean hasMore = false;
        final List<Cms.Vod> vods = new ArrayList<>();
    }
    private final List<String> railNames = new ArrayList<>();
    private final List<String> railTypeIds = new ArrayList<>();
    private List<Cms.Category> categories = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private int railIdx = 0, rowIdx = 0, colIdx = 0;
    // v2.5 remembered poster index per category (default 0)
    private final java.util.Map<String, Integer> catColMemory = new java.util.HashMap<>();
    private int focusZone = 0; // 0 rail,2 poster,3 empty,5 接口 chip,6 top bar （搜索/历史/收藏/设置）
    private int topIdx = 0; // v8.4 top bar index
    private final List<View> topViews = new ArrayList<>();
    private static final String[][] TOP_ENTRIES = {
            {"搜索", "@search"}, {"历史", "@history"},
            {"收藏", "@fav"}, {"设置", "@settings"}};
    private boolean rowsLoading = false, homeLoaded = false;
    private boolean homeInFlight = false; // v3.3 no double home load
    private TextView prepBar;
    private int loadGen = 0, homeGen = 0, heroCycleIdx = 0;
    private LinearLayout railBox, rowsBox, railWrap;
    private TextView railAppName;
    private SplashLogoView railLogo;
    /** Spider home prefetched category pages, by typeId (v1.7). */
    private final java.util.Map<String, Cms.Page> prefetchedCat =
            new java.util.HashMap<>();
    private boolean railCollapsed = false;
    private ValueAnimator railAnim;
    private ScrollView rowsScroll, railScroll, cardScroll;
    private String resolvedBase = "";
    private Cms.Page initialPage;
    private String lastLoadError = "";
    private int emptyBtnIdx = 0;
    private String recordsMode = ""; // v3.5 "" | history | favorites (grid wall)
    private String recordsTitle = "";
    private final java.util.Deque<Row> folderStack = new java.util.ArrayDeque<>(); // v8.0 folder navigation
    private String tmdbStatus = ""; // v3.5 settings connectivity label
    private long tmdbProbedAt = 0;
    private final List<View> emptyBtnViews = new ArrayList<>();
    private TextView homeStatus, heroTitle, heroMeta, heroSynopsis, heroBadge;
    private android.graphics.Typeface artFont;
    private TextView heroRating; // v3.6 MOVIE DB / 豆瓣 teal badge
    private ImageView heroLogo; private String heroLogoUrl = "";
    private String heroCurKey = ""; // v3.6 single-hero clear-on-switch
    private BackdropView heroBackdrop;
    private Bitmap heroBackdropBmp;
    // v2.3 Douban backdrop cache: title|year -> art url ("" = miss)
    private final java.util.Map<String, String> doubanArtCache =
            new java.util.HashMap<>();
    private final java.util.Set<String> doubanArtInflight =
            new java.util.HashSet<>();
    private final java.util.Map<String, String> doubanRatingCache =
            new java.util.HashMap<>(); // v3.7 豆瓣评分 fallback
    private final java.util.Map<String, String> tmdbArtCache =
            new java.util.HashMap<>();
    private final java.util.Set<String> tmdbArtInflight =
            new java.util.HashSet<>();
    private final java.util.Map<String, TmdbArt.Meta> tmdbMetaCache =
            new java.util.LinkedHashMap<>(); // v3.6 persistent, ordered
    // v2.2 hero synopsis: async detail cache by api|id
    private final java.util.Map<String, Cms.Vod> heroDetailCache =
            new java.util.HashMap<>();
    private final java.util.Set<String> heroDetailInflight =
            new java.util.HashSet<>();
    private Runnable pendingHeroDetail;
    private long lastPosterKeyAt = 0; // v2.6 repeat guard
    private Runnable pendingRailLoad; // v2.5 rail settle debounce
    private String lastBackdropUrl = null;
    private String lastBackdropKey = ""; // v8.8 title owning backdrop
    private boolean backdropLandscapeShown = false; // v8.8 no downgrade
    private Runnable pendingBackdrop;
    private String backdropAppliedKey = ""; // v8.9 drama owning on-screen backdrop
    private Runnable backdropWatchdog;
    private Runnable pendingNeighbourPrefetch;
    private View backdropView;
    private View heroFadeL, heroFadeB;
    private TextView homeClockView, homeApiView;
    private final List<View> railViews = new ArrayList<>();
    private final List<List<View>> rowCardViews = new ArrayList<>();
    private final List<HorizontalScrollView> rowScrolls = new ArrayList<>();
    private final List<View> rowBoxes = new ArrayList<>();

    private Cms.Vod focusedVod() {
        if (rows.isEmpty()) return null;
        Row r = rows.get(Math.max(0, Math.min(rowIdx, rows.size() - 1)));
        if (r.vods.isEmpty()) return null;
        return r.vods.get(Math.max(0, Math.min(colIdx, r.vods.size() - 1)));
    }

    private Cms.Vod heroVod() {
        // v3.6 UP poster->play->interface keeps the selected title;
        // only the rail zone uses the rotating featured hero.
        if (UiLayout.heroUsesSelection(focusZone)) {
            Cms.Vod v = focusedVod();
            if (v != null) return v;
        }
        if (!rows.isEmpty() && !rows.get(0).vods.isEmpty()) {
            List<Cms.Vod> first = rows.get(0).vods;
            return first.get(Math.max(0, Math.min(heroCycleIdx, first.size() - 1)));
        }
        return focusedVod();
    }

    // detail state
    // idle fullscreen poster showcase (v2.0)
    private FrameLayout idleView;
    private BackdropView idleBlur, idleBlurNext; // v8.6 no CENTER_CROP // v3.5 crossfade layers
    private TextView idleTitle, idleMeta, idleRating; // v3.7 badge chip
    private ImageView idleLogo; private String idleLogoUrl = "";
    private String idleCurKey = ""; // v3.6 logo/backdrop sync guard
    private boolean idleShowing = false;
    private final Runnable idleShow = () -> showIdleShowcase();
    private long lastKeyAt = 0; // v3.5 idle = 10s after LAST KEYPRESS
    private int idleIdx = 0;
    private TextView idleSynopsis;
    private TextView idleClockView; // v8.6 frameless idle clock
    private final java.util.Map<String, String> doubanSummaryCache =
            new java.util.HashMap<>();
    private final java.util.Map<String, Long> tmdbMissAt =
            new java.util.HashMap<>();
    private final Runnable idleRotate = () -> rotateIdleShowcase();
    // v3.2 small backdrop bitmap cache: neighbour swaps are instant
    private final java.util.LinkedHashMap<String, Bitmap> backdropBmpCache =
            new java.util.LinkedHashMap<String, Bitmap>(8, 0.75f, true);

    // player state

    // search state
    private String searchText = "";
    private final List<Cms.Vod> searchResults = new ArrayList<>();
    private int kbIdx = 0, searchGridIdx = 0;
    private boolean searchFocusGrid = false;
    private LinearLayout searchBox;
    private static final String[] KB_ROWS = {
        "ABCDEFGHIJ", "KLMNOPQRST", "UVWXYZ0123", "456789"
    };

    // settings state
    private int setIdx = 0;
    private LinearLayout settingsBox;
    private ScrollView settingsScroll;
    private final List<View> setItemViews = new ArrayList<>();
    private final List<String> setItems = new ArrayList<>();

    // site picker overlay (all imported sites, D-pad list)
    private boolean sitePickerOpen = false;
    private int sitePickIdx = 0;
    private ScrollView sitePickScroll;
    private final List<View> sitePickViews = new ArrayList<>();
    private final List<Store.Api> sitePickApis = new ArrayList<>();

    // center card
    private boolean cardOpen = false;
    private int cardBtnIdx = 0;
    private final List<View> cardBtnViews = new ArrayList<>();
    private final List<Runnable> cardBtnActions = new ArrayList<>();
    private Runnable cardBackAction;
    private volatile int diagGen = 0; // v6.3 diagnosis cancel/progress

    // keyboard input overlay (manual interface / search handled in SEARCH)
    private boolean kbOpen = false;
    private String kbTitle = "", kbText = "";
    private int kbSel = 0;
    private TextCallback kbCallback;
    private LinearLayout kbBox;

    private ImportServer importServer;
    private String importMode = "api"; // api | search | tmdb
    private long lastBackAt = 0;
    // v8.3: when a BACK key DOWN was already handled in
    // dispatchKeyEvent, the matching onBackPressed/OnBackInvoked
    // callback for the same press must not count as a 2nd press.
    private long lastBackDownHandledAt = 0;
    private Object backInvokedCallback; // API33+ OnBackInvokedCallback
    private final Runnable hideExitHint =
            () -> { if (exitHintView != null)
                exitHintView.setVisibility(View.GONE); };
    private boolean updatePopupShown = false;
    private UpdateChecker.Info pendingUpdate;

    // ---------- lifecycle ----------
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v8.3 white-flash fix: Theme.App inherits a light
        // windowBackground, so paint window + decor dark navy
        // before anything else / before buildUi.
        paintWindowDark();
        super.onCreate(savedInstanceState);
        paintWindowDark();
        registerBackCallback();
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            if (pi != null) {
                VERSION_CODE = pi.versionCode;
                if (pi.versionName != null) VERSION_NAME = pi.versionName;
            }
        } catch (Throwable ignored) {}
        // v8.2 remove theme title/action bar (top black bar)
        try { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE); }
        catch (Throwable ignored) {}
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        HgStyle.immersive(this);
        store = new Store(this);
        // v3.6 restore persistent TMDB meta (backdrop/logo/rating)
        try {
            for (java.util.Map.Entry<String, TmdbArt.Meta> e
                    : TmdbArt.parseMetaCache(store.tmdbMetaCache()).entrySet())
                if (e.getValue() != null && !e.getValue().isEmpty())
                    tmdbMetaCache.put(e.getKey(), e.getValue());
            for (java.util.Map.Entry<String, TmdbArt.Meta> e
                    : tmdbMetaCache.entrySet())
                tmdbArtCache.put(e.getKey(), e.getValue().backdrop);
        } catch (Throwable ignored) {}
        posters = new PosterLoader(this);
        contentCache = new ContentCache(this);
        // v4.3 re-apply config doh/proxy from last imported aggregator
        try {
            java.util.Map<String, Object> ex = Json.asMap(
                    Json.parse(store.configExtras()));
            if (ex != null) Fetcher.setNetworkExtras(
                    Json.str(ex, "doh"), Json.str(ex, "proxy"));
        } catch (Throwable ignored) {}
        Glass.setOpacityPct(store.opacityPct());
        Glass.setTheme(store.bgTheme());
        installCrashGuard(); // v8.0 own guard (base App is Application)
        SpiderEngine.setActivity(this); // v4.2 spider dialogs （配置中心）
        buildUi();
        rebuildRail(); // v8.0 rail never empty (keys during loading)
        showSplash();
        main.postDelayed(this::afterSplashOnce, 1100); // v8.2 faster entry
        Gateway.ensureConfig(null); // v8.2 preload config during splash
    }

    /** v8.3: dark navy window/decor so entry never flashes white. */
    private void paintWindowDark() {
        try {
            android.view.Window w = getWindow();
            if (w == null) return;
            w.setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0xFF0B1626));
            View decor = w.getDecorView();
            if (decor != null) decor.setBackgroundColor(0xFF0B1626);
        } catch (Throwable ignored) {}
    }

    /**
     * v8.3 root cause of single-BACK exit on the real TV: the
     * manifest sets enableOnBackInvokedCallback=true, so on
     * Android 13+ (boss TV is Android 14) the system delivers
     * BACK via OnBackInvokedDispatcher, NOT as a KEYCODE_BACK
     * key event. HgHomeActivity never registered a callback and
     * never overrode onBackPressed, so the first press fell
     * through to the default finish() with no exit hint.
     * (Emulator is Android 30, key-event path, so double-BACK
     * appeared to work there.) Register the callback and route
     * it into the same double-press logic as the key path.
     */
    private void registerBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            android.window.OnBackInvokedCallback cb =
                    () -> handleBackPressed();
            backInvokedCallback = cb;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb);
        } catch (Throwable ignored) {}
    }

    /** BACK delivered outside dispatchKeyEvent (callback /
     *  onBackPressed): same logic, deduped against a DOWN that
     *  dispatchKeyEvent already handled for the same press. */
    private void handleBackPressed() {
        if (System.currentTimeMillis() - lastBackDownHandledAt < 700)
            return; // companion callback of an already-handled DOWN
        if (idleShowing) {
            hideIdleShowcase(); resetIdleTimer(); return;
        }
        if (splashView != null
                && splashView.getVisibility() == View.VISIBLE) {
            afterSplashOnce(); return;
        }
        resetIdleTimer();
        onKeyDown(KeyEvent.KEYCODE_BACK, 0);
    }

    @Override
    public void onBackPressed() {
        // v8.3: never default-finish on first press at home.
        handleBackPressed();
    }

    /**
     * v2.4 crash guard: persist the full stack to a file (settings
     * 关于 shows 最近崩溃 for diagnosis) and restart to home ONCE;
     * a second crash within 60s falls through to the system handler
     * so we never loop. The file survives even if prefs do not flush.
     */
    private void installCrashGuard() {
        Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                        Locale.CHINA).format(new java.util.Date()));
                sb.append("  v").append(VERSION_NAME).append("\n");
                if (e != null) {
                    sb.append(e.getClass().getName()).append(": ")
                      .append(e.getMessage()).append("\n");
                    StackTraceElement[] st = e.getStackTrace();
                    for (int i = 0; i < Math.min(st.length, 24); i++)
                        sb.append("  at ").append(st[i]).append("\n");
                }
                String log = sb.toString();
                try { android.util.Log.e("HgCrash", log, e); }
                catch (Throwable ignored) {}
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                        new File(getFilesDir(), "last_crash.txt"))) {
                    out.write(log.getBytes("UTF-8"));
                } catch (Throwable ignored) {}
                store.setCrashLog(log);
                // v4.2: spider dialog/window failures and background
                // thread exceptions must not kill the shell （配置中心）
                String en = e == null ? "" : e.getClass().getName();
                boolean dialogish = en.contains("BadToken")
                        || en.contains("WindowManager")
                        || (e instanceof ClassCastException
                            && String.valueOf(e.getMessage()).contains("Activity"));
                if (dialogish || t != Looper.getMainLooper().getThread()) {
                    try {
                        main.post(() -> toast("接口弹窗异常已拦截，未闪退"));
                    } catch (Throwable ignored) {}
                    return;
                }
                long now = System.currentTimeMillis();
                long last = store.lastCrashRestartAt();
                if (now - last > 60000) {
                    store.setLastCrashRestartAt(now);
                    Intent i = new Intent(this, HgHomeActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                    android.os.Process.killProcess(android.os.Process.myPid());
                    return;
                }
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private String readCrashFile() {
        try {
            File f = new File(getFilesDir(), "last_crash.txt");
            if (!f.exists()) return store.crashLog();
            byte[] buf = new byte[(int) Math.min(f.length(), 8192)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(buf);
                return n > 0 ? new String(buf, 0, n, "UTF-8") : "";
            }
        } catch (Throwable t) {
            return store.crashLog();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (posters != null) posters.trimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL) {
            heroDetailCache.clear();
            doubanArtCache.clear();
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        if (posters != null) posters.trimMemory(20);
        heroDetailCache.clear();
        doubanArtCache.clear();
    }

    @Override
    protected void onStop() {
        // v8.4: idle showcase must never fire while detail/play is
        // in front, nor the instant we come back (boss: detail back
        // jumped straight into the fullscreen carousel).
        main.removeCallbacks(idleShow);
        main.removeCallbacks(idleRotate);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // v8.4: returning from detail starts a FULL idle interval
        // from now and force-hides any stale showcase.
        if (idleShowing) {
            idleShowing = false;
            idlePendingKey = ""; idleCurKey = "";
            if (idleView != null) {
                idleView.animate().cancel();
                idleView.setAlpha(1f);
                idleView.setVisibility(View.GONE);
            }
        }
        resetIdleTimer();
        // v8.0 returning from base detail/play: refresh records wall
        if (splashDone && screen == Screen.HOME
                && !recordsMode.isEmpty())
            showRecords(recordsMode, recordsTitle);
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback != null) {
            try {
                getOnBackInvokedDispatcher()
                        .unregisterOnBackInvokedCallback(
                            (android.window.OnBackInvokedCallback)
                                backInvokedCallback);
            } catch (Throwable ignored) {}
            backInvokedCallback = null;
        }
        try { SpiderEngine.clearActivity(this); } catch (Throwable ignored) {}
        if (importServer != null) importServer.stop();
        super.onDestroy();
    }

    private void afterSplash() {
        if (splashView != null) splashView.setVisibility(View.GONE);
        String crash = readCrashFile();
        if (crash != null && !crash.isEmpty()
                && !crash.equals(store.crashSeen())) {
            store.setCrashSeen(crash);
            String first = crash.split("\n")[0];
            showCard("上次异常退出，已恢复",
                    first + "\n\n已自动恢复到主页。详情在设置→关于极简影视→最近崩溃。",
                    new String[]{"知道了"}, new Runnable[]{null});
        }
        checkUpdate(false);
        startClock();
        // v8.0 load saved base config first, then original home
        if (homeStatus != null)
            homeStatus.setText("正在加载接口配置…");
        Gateway.ensureConfig(() -> {
            resetApiState();
            loadHome();
            handleExternalIntent(getIntent());
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent);
    }

    /** v8.0 SEND/VIEW filters inherited from base launcher entry. */
    private void handleExternalIntent(Intent intent) {
        if (intent == null) return;
        try {
            String text = null;
            if (Intent.ACTION_SEND.equals(intent.getAction()))
                text = intent.getStringExtra(Intent.EXTRA_TEXT);
            else if (Intent.ACTION_VIEW.equals(intent.getAction())
                    && intent.getData() != null)
                text = intent.getData().toString();
            if (text == null) return;
            text = text.trim();
            int http = text.indexOf("http");
            if (http > 0) text = text.substring(http);
            if (text.startsWith("http://") || text.startsWith("https://")
                    || text.startsWith("magnet:") || text.startsWith("ed2k:"))
                HgVideoActivity.startUrl(this, text);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) HgStyle.immersive(this);
    }

    private void startClock() {
        main.postDelayed(new Runnable() {
            @Override public void run() {
                updateClock();
                main.postDelayed(this, 20000);
            }
        }, 0);
    }

    private void updateClock() {
        Calendar cal = Calendar.getInstance();
        String time = new SimpleDateFormat("HH:mm", Locale.CHINA).format(cal.getTime());
        // v8.6 boss order: 15:57 12月15日 星期二
        String text = time + "  "
                + (cal.get(Calendar.MONTH) + 1) + "月"
                + cal.get(Calendar.DAY_OF_MONTH) + "日  "
                + Lunar.weekdayText(cal);
        setClockText(clockView, text);
        setClockText(homeClockView, text);
        if (idleClockView != null) idleClockView.setText(time); // v8.7 carousel: HH:mm only, frameless
    }

    /** v8.6 clock pill: DIP text size (immune to TV font scale),
     *  width measured from the actual text + generous margin so
     *  it can never truncate on the real TV. */
    private void styleClockPill(TextView t) {
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
        t.setSingleLine(true);
        t.setEllipsize(null);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(0); // v8.7 fit text only, no long bar
        t.setPadding(dp(20), dp(8), dp(20), dp(8));
        t.setBackground(Glass.pill(this, 16));
    }

    private void setClockText(TextView t, String text) {
        if (t == null) return;
        t.setText(text);
        try {
            float measured = t.getPaint().measureText(text);
            int want = Math.round(measured) + dp(44); // fit text
            ViewGroup.LayoutParams lp = t.getLayoutParams();
            if (lp != null && lp.width != want) {
                lp.width = want;
                t.setLayoutParams(lp);
            }
            t.setMinWidth(want);
        } catch (Throwable ignored) {}
    }

    // ---------- UI construction ----------
    private int dp(float v) { return Glass.dp(this, v); }

    /** v4.1 embedded subset artistic font (Ma Shan Zheng, OFL). */
    private android.graphics.Typeface artFont() {
        if (artFont == null) {
            try { artFont = android.graphics.Typeface.createFromAsset(getAssets(), "artfont.ttf"); }
            catch (Throwable e) { artFont = android.graphics.Typeface.DEFAULT_BOLD; }
        }
        return artFont;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(3f, 0, 1f, 0xAA000000);
        return t;
    }

    private GradientDrawable bg(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B1626); // v8.3 no white flash
        // themed gradient backdrop (settings: 背景主题）
        backdropView = new View(this);
        root.addView(backdropView, match());
        applyBackdrop();

        homeView = buildHome();
        searchView = new LinearLayout(this);
        searchView.setOrientation(LinearLayout.VERTICAL);
        settingsView = new LinearLayout(this);
        settingsView.setOrientation(LinearLayout.VERTICAL);

        root.addView(homeView, match());
        root.addView(searchView, match());
        root.addView(settingsView, match());
        searchView.setVisibility(View.GONE);
        settingsView.setVisibility(View.GONE);

        toastView = tv("", 16, 0xFFFFFFFF, false);
        toastView.setGravity(Gravity.CENTER);
        toastView.setPadding(dp(22), dp(10), dp(22), dp(10));
        toastView.setBackground(Glass.pill(this, 24));
        toastView.setVisibility(View.GONE);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.bottomMargin = dp(56);
        root.addView(toastView, tp);

        exitHintView = tv("再按一次返回键退出", 14, 0xFFDCE9FA, false);
        exitHintView.setGravity(Gravity.CENTER);
        exitHintView.setPadding(dp(20), dp(8), dp(20), dp(8));
        exitHintView.setBackground(Glass.pill(this, 20));
        exitHintView.setVisibility(View.GONE);
        // v3.3 slim subtle prep bar (spider/proxy init), auto-hides
        prepBar = tv("正在准备接口…", 13, 0xFFE8F1FF, false);
        prepBar.setPadding(dp(18), dp(6), dp(18), dp(6));
        prepBar.setBackground(Glass.pill(this, 20));
        prepBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        pp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
        pp.topMargin = dp(14);
        root.addView(prepBar, pp);
        FrameLayout.LayoutParams ep = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        ep.bottomMargin = dp(28);
        root.addView(exitHintView, ep);

        buildIdleShowcase();
        root.addView(idleView, match());

        cardLayer = new FrameLayout(this);
        cardLayer.setVisibility(View.GONE);
        root.addView(cardLayer, match());

        setContentView(root);
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private void showSplash() {
        splashView = new FrameLayout(this);
        GradientDrawable grad = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Glass.shade(Glass.backdropColors()[0], 1.2f), Glass.baseColor()});
        splashView.setBackground(grad);
        splashView.addView(new SplashBackdropView(this), match());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        SplashLogoView logo = new SplashLogoView(this);
        col.addView(logo, new LinearLayout.LayoutParams(dp(132), dp(132)));
        TextView name = tv("极简影视", 40, 0xFFFFFFFF, true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(22);
        col.addView(name, np);
        TextView sub = tv("正在加载中…", 16, 0xFF9FB6D8, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp2.topMargin = dp(10);
        col.addView(sub, sp2);
        View barTrack = new View(this);
        barTrack.setBackground(Glass.pill(this, 3));
        LinearLayout.LayoutParams bt = new LinearLayout.LayoutParams(dp(220), dp(5));
        bt.topMargin = dp(22); bt.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(barTrack, bt);
        barTrack.setScaleX(0f);
        barTrack.animate().scaleX(1f).setStartDelay(350).setDuration(1300).start();
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.CENTER;
        splashView.addView(col, cp);
        logo.setAlpha(0f); logo.setScaleX(0.7f); logo.setScaleY(0.7f);
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700).start();
        name.setAlpha(0f); name.setTranslationY(dp(18));
        name.animate().alpha(1f).translationY(0).setStartDelay(250).setDuration(600).start();
        sub.setAlpha(0f);
        sub.animate().alpha(1f).setStartDelay(600).setDuration(500).start();
        splashView.setOnClickListener(v -> afterSplashOnce());
        root.addView(splashView, match());
    }

    private boolean splashDone = false;
    private void afterSplashOnce() {
        if (splashDone) return;
        splashDone = true;
        afterSplash();
    }

    private LinearLayout header(String title) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        int safeX = dp(UiLayout.safeXDp(960));
        h.setPadding(safeX, dp(20), safeX, dp(8));
        SplashLogoView logo = new SplashLogoView(this);
        h.addView(logo, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView t = tv(title, 26, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.leftMargin = dp(14);
        h.addView(t, tp);
        View spacer = new View(this);
        h.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        headerApiView = tv("", 14, 0xFF9FB6D8, false);
        h.addView(headerApiView);
        clockView = tv("", 15, 0xFFDCE9FA, false);
        styleClockPill(clockView);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = dp(16);
        h.addView(clockView, cp);
        return h;
    }

    /** Apply current Glass theme to backdrop + hero fades. */
    private void applyBackdrop() {
        int base = Glass.baseColor();
        if (root != null) root.setBackgroundColor(base);
        if (backdropView != null) backdropView.setBackground(
                new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        Glass.backdropColors()));
        // v2.1 fullscreen backdrop art: theme-tinted dark gradients keep
        // floating text readable while the poster fills the screen.
        if (heroFadeL != null) heroFadeL.setBackground(
                new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{Glass.withAlpha(base, 0x59),
                                Glass.withAlpha(base, 0x33),
                                Glass.withAlpha(base, 0x0D),
                                Glass.withAlpha(base, 0x00)}));
        if (heroFadeB != null) {
            // v3.6 strong bottom fade: near-opaque theme base at the
            // poster row, backdrop lettering gone behind the cards.
            int[] stops = new int[UiLayout.BOTTOM_FADE_ALPHAS.length];
            for (int i = 0; i < stops.length; i++)
                stops[i] = Glass.withAlpha(base,
                        UiLayout.BOTTOM_FADE_ALPHAS[i]);
            heroFadeB.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, stops));
        }
    }

    // ---------- HOME (v1.1 big-poster) ----------
    private FrameLayout buildHome() {
        // v2.1 big-poster home (our own take, left rail retained):
        // focused poster art fills the whole screen, minimal chrome,
        // text floats over theme gradients, pills + one poster row below.
        FrameLayout home = new FrameLayout(this);
        home.setClipChildren(false); home.setClipToPadding(false);
        // v2.2: source posters are small portraits — stretching one
        // full-bleed is blurry. Instead: blurred+darkened extension of
        // the same poster fills the screen, and a SHARP uncropped
        // full-height poster sits on the right. Still immersive.
        // v2.4: ONE backdrop bitmap (was double-buffer crossfade
        // holding two 1280x720 bitmaps + LRU copies). BackdropView
        // fills the screen exactly, aspect crop, focal center-upper.
        heroBackdrop = new BackdropView(this);
        home.addView(heroBackdrop, match());
        heroFadeL = new View(this);
        home.addView(heroFadeL, match());
        heroFadeB = new View(this);
        home.addView(heroFadeB, match());
        LinearLayout content = new LinearLayout(this);
        content.setClipChildren(false); content.setClipToPadding(false);
        content.setOrientation(LinearLayout.HORIZONTAL);
        home.addView(content, match());

        // slim nav rail (collapses to icon strip when focus is on content)
        railWrap = new LinearLayout(this);
        railWrap.setOrientation(LinearLayout.VERTICAL);
        railWrap.setPadding(dp(16), dp(20), dp(8), dp(16)); // v3.7 safe inset
        // v2.2: no rail frame/background at all — icons+text float
        // seamlessly over the backdrop (white frame looked abrupt).
        railWrap.setBackgroundColor(0x00000000);
        railLogo = new SplashLogoView(this);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        logoLp.gravity = Gravity.CENTER_HORIZONTAL;
        railWrap.addView(railLogo, logoLp);
        railAppName = tv("极简影视", 12, 0xFFDCE9FA, true);
        railAppName.setGravity(Gravity.CENTER);
        railAppName.setSingleLine(true);
        railAppName.setPadding(0, dp(4), 0, dp(10));
        railWrap.addView(railAppName);
        railScroll = new ScrollView(this);
        railScroll.setVerticalScrollBarEnabled(false);
        railBox = new LinearLayout(this);
        railBox.setOrientation(LinearLayout.VERTICAL);
        railScroll.addView(railBox);
        railWrap.addView(railScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(railWrap, new LinearLayout.LayoutParams(dp(UiLayout.NAV_RAIL_W_DP),
                ViewGroup.LayoutParams.MATCH_PARENT));

        // right: hero + rows
        LinearLayout right = new LinearLayout(this);
        right.setClipChildren(false); right.setClipToPadding(false);
        right.setOrientation(LinearLayout.VERTICAL);
        right.addView(buildHero(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(UiLayout.heroHeightDp(540))));
        homeStatus = tv("", 12, 0xFFC7D6EE, false);
        homeStatus.setShadowLayer(3f, 0, 1f, 0xCC000000);
        homeStatus.setPadding(dp(42), dp(2), dp(52), 0);
        homeStatus.setSingleLine(true);
        homeStatus.setEllipsize(TextUtils.TruncateAt.END);
        // v3.9 hint line under hero removed (user); field kept detached
        // so loading messages remain harmless no-ops visually.
        // v2.3: category pills row removed (user) — the left rail is
        // the one category switcher; freed height goes to the wave row.
        // v3.0 spacer pushes poster row to the BOTTOM (was floating
        // high with dead space below); rise space reserved in row.
        View spacer = new View(this);
        right.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rowsScroll = new ScrollView(this);
        rowsScroll.setClipChildren(false); rowsScroll.setClipToPadding(false);
        rowsScroll.setVerticalScrollBarEnabled(false);
        rowsBox = new LinearLayout(this);
        rowsBox.setClipChildren(false); rowsBox.setClipToPadding(false);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setPadding(0, 0, 0, dp(10));
        rowsScroll.addView(rowsBox);
        right.addView(rowsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(right, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // rotating featured hero when not browsing rows
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (screen == Screen.HOME && focusZone == 0 && !cardOpen && !idleShowing
                        && !rows.isEmpty() && rows.get(0).vods.size() > 1) {
                    heroCycleIdx = (heroCycleIdx + 1)
                            % Math.min(8, rows.get(0).vods.size());
                    updateHero();
                }
                main.postDelayed(this, 15000); // v3.8 calmer, less fetch churn
            }
        }, 15000);
        return home;
    }

    private FrameLayout buildHero() {
        FrameLayout hero = new FrameLayout(this);
        // transparent: fullscreen backdrop art lives behind the whole home
        applyBackdrop();

        // v8.4 top bar: 搜索/历史/收藏/设置 horizontal, level with
        // the clock (moved out of the left rail). Darker border
        // than the clock chip, per boss.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topViews.clear();
        for (String[] e : TOP_ENTRIES) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), dp(5), dp(14), dp(5));
            RailIconView icon = new RailIconView(this);
            icon.setIcon(RailIconView.kindFor(e[1], e[0]), 0xFFDCE9FA);
            chip.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView label = tv(e[0], 13, 0xFFDCE9FA, false);
            label.setSingleLine(true);
            label.setPadding(dp(7), 0, 0, 0);
            chip.addView(label);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = dp(10);
            topBar.addView(chip, chipLp);
            topViews.add(chip);
        }
        FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.gravity = Gravity.TOP | Gravity.START;
        tbLp.setMargins(dp(42), dp(10), 0, 0);
        hero.addView(topBar, tbLp);
        paintTopBar();

        // v8.4 top-right: clock pushed to the corner (minimal safe
        // margin), 接口 chip smaller BELOW the clock.
        LinearLayout topRight = new LinearLayout(this);
        topRight.setOrientation(LinearLayout.VERTICAL);
        topRight.setGravity(Gravity.END);
        homeClockView = tv("", 15, 0xFFDCE9FA, false);
        styleClockPill(homeClockView);
        topRight.addView(homeClockView, new LinearLayout.LayoutParams(
                dp(540), ViewGroup.LayoutParams.WRAP_CONTENT));
        homeApiView = tv("", 11, 0xFFDCE9FA, true);
        homeApiView.setPadding(dp(10), dp(3), dp(10), dp(3));
        homeApiView.setShadowLayer(3f, 0, 1f, 0xAA000000);
        LinearLayout.LayoutParams apiLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        apiLp.topMargin = dp(6);
        apiLp.gravity = Gravity.END;
        topRight.addView(homeApiView, apiLp);
        FrameLayout.LayoutParams trLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.gravity = Gravity.TOP | Gravity.END;
        trLp.setMargins(0, dp(10), dp(16), 0); // v8.4 toward edge
        hero.addView(topRight, trLp);

        // hero text block
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        // v3.6 whole hero block anchored DOWN (was crowded at top);
        // hero area is taller, clock chip stays at the top.
        text.setGravity(Gravity.BOTTOM | Gravity.START);
        // v4.0 今天看什么: artistic TEXT only, no glass box (ugly).
        // Large, wide letter-spacing, warm glow shadow over backdrop.
        heroBadge = tv("今天看什么", 30, 0xFFFFE9C4, true);
        heroBadge.setTypeface(artFont());
        heroBadge.getPaint().setFakeBoldText(true);
        heroBadge.setPadding(dp(2), dp(2), dp(2), dp(2));
        heroBadge.setBackground(null);
        heroBadge.setShadowLayer(10f, 0, 2f, 0xE6000000);
        heroBadge.setLetterSpacing(0.12f);
        heroBadge.setGravity(Gravity.CENTER_VERTICAL);
        // v8.8 boss: hero block moved DOWN, 正在浏览 must not
        // overlap the top nav (badge top was at y=0). Compress
        // badge/title slots + gaps, bottom margin 44->20:
        // badge top = 240-20-168 = 52dp, below top bar (~38dp),
        // synopsis still 20dp clear of the poster wave.
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        text.addView(heroBadge, badgeLp);
        heroTitle = tv("极简影视", 42, 0xFFFFE9C4, true);
        heroTitle.setTypeface(artFont()); // v8.6 art-font fallback // v3.5 hero shrunk together // poster carries title art
        heroTitle.getPaint().setFakeBoldText(true);
        heroTitle.setLetterSpacing(0.04f);
        heroTitle.setShadowLayer(6f, 0, 2f, 0xCC000000);
        heroTitle.setSingleLine(true);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroTitle.setGravity(Gravity.CENTER_VERTICAL);
        // v3.6 SINGLE title slot: text title and logo art share one
        // FrameLayout slot, exactly one visible at any time (never
        // stacked/overlapping double titles during switch).
        FrameLayout titleSlot = new FrameLayout(this);
        titleSlot.addView(heroTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        heroLogo = new ImageView(this);
        heroLogo.setScaleType(ImageView.ScaleType.FIT_START);
        heroLogo.setAdjustViewBounds(true);
        heroLogo.setVisibility(View.GONE);
        // v3.7 logo art enlarged: 420dp wide, height bounded by
        // the 64dp title slot (no overlap meta/synopsis/play/rail)
        heroLogo.setScaleType(ImageView.ScaleType.FIT_START);
        titleSlot.addView(heroLogo, new FrameLayout.LayoutParams(
                dp(420), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        titleLp.topMargin = dp(2);
        text.addView(titleSlot, titleLp);
        heroMeta = tv("", 14, 0xFFB9CBE4, false);
        heroMeta.setSingleLine(true);
        heroMeta.setEllipsize(TextUtils.TruncateAt.END);
        heroMeta.setGravity(Gravity.CENTER_VERTICAL);
        heroMeta.setShadowLayer(4f, 0, 1f, 0xCC000000);
        // v3.6 rating as teal MOVIE DB / 豆瓣 badge beside meta
        heroRating = tv("", 11, 0xFFFFFFFF, true);
        heroRating.setGravity(Gravity.CENTER);
        heroRating.setPadding(dp(8), dp(2), dp(8), dp(2));
        heroRating.setBackground(bg(0xE601B4E4, 5)); // TMDB teal
        heroRating.setVisibility(View.GONE);
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.addView(heroMeta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams rateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rateLp.leftMargin = dp(10);
        metaRow.addView(heroRating, rateLp);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(UiLayout.HERO_META_H_DP));
        metaLp.topMargin = dp(2);
        text.addView(metaRow, metaLp);
        heroSynopsis = tv("", 13, 0xFFDCE9FA, false);
        heroSynopsis.setMaxLines(2); // v8.7 two full lines, never half-cut by poster row
        heroSynopsis.setEllipsize(TextUtils.TruncateAt.END);
        heroSynopsis.setLineSpacing(dp(4), 1.08f);
        heroSynopsis.setIncludeFontPadding(true);
        heroSynopsis.setPadding(0, dp(2), dp(6), dp(4));
        // fixed 2-line box: synopsis can never squeeze the play button
        LinearLayout.LayoutParams synLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(UiLayout.HERO_SYNOPSIS_H_DP));
        synLp.topMargin = dp(4);
        text.addView(heroSynopsis, synLp);
        // v3.9 立即播放 button removed (user); OK on poster opens detail.
        FrameLayout.LayoutParams textLp = new FrameLayout.LayoutParams(
                dp(UiLayout.heroTextWidthDp(screenWidthDp())),
                ViewGroup.LayoutParams.MATCH_PARENT);
        textLp.gravity = Gravity.BOTTOM | Gravity.START;
        textLp.setMargins(dp(42), 0, dp(UiLayout.HERO_TEXT_RIGHT_MARGIN_DP), dp(20)); // v8.8 moved down clear of top nav
        hero.addView(text, textLp);
        return hero;
    }

    private void updateHero() {
        Cms.Vod v = heroVod();
        if (v == null) {
            heroTitle.setText("极简影视");
            applyHeroLogo("");
            heroMeta.setText(currentApi() == null
                    ? "还没有接口 · 到左侧「设置」添加你自己的接口" : "正在加载精彩内容…");
            heroSynopsis.setText("添加苹果CMS/采集站接口后，这里会展示大屏海报推荐。");
            heroBadge.setText("欢迎");
            if (heroRating != null) heroRating.setVisibility(View.GONE);
            setBackdrop("", "", "", "");
        } else {
            // v2.2: list items often lack synopsis/meta — merge async
            // detail (cached) so hero always shows 简介.
            Cms.Vod d = heroDetailCache.get(heroDetailKey(v));
            Cms.Vod show = d != null ? d : v;
            // v3.6 clear old hero BEFORE setting new on title switch:
            // no double title/meta/synopsis, instant swap, no fade.
            String newKey = show.name + "|" + show.year;
            if (!newKey.equals(heroCurKey)) {
                heroCurKey = newKey;
                heroLogoUrl = "";
                if (heroLogo != null) {
                    heroLogo.animate().cancel();
                    heroLogo.setVisibility(View.GONE);
                    heroLogo.setImageBitmap(null);
                    heroLogo.setAlpha(1f);
                }
                heroTitle.animate().cancel(); heroTitle.setAlpha(1f);
                heroTitle.setVisibility(View.VISIBLE);
                heroMeta.setText("");
                heroSynopsis.setText("");
                if (heroRating != null) {
                    heroRating.setText("");
                    heroRating.setVisibility(View.GONE);
                }
            }
            heroTitle.setText(DoubanArt.cleanTitle(show.name)); // v8.7 clean art-font fallback
            TmdbArt.Meta tm = tmdbMetaFor(show.name, show.year);
            boolean tmdbScore = show.score.isEmpty() || "0".equals(show.score);
            String tmdbRating = tm != null ? tm.rating : "";
            String doubanRating = doubanRatingCache.get(
                    show.name + "|" + show.year);
            // v3.7 TMDB missing rating -> 豆瓣评分 badge
            boolean useDouban = tmdbScore && tmdbRating.isEmpty()
                    && doubanRating != null && !doubanRating.isEmpty();
            String badge = TmdbArt.ratingBadge(
                    useDouban ? doubanRating
                            : tmdbScore ? tmdbRating : show.score,
                    tmdbScore && !useDouban);
            if (heroRating != null) {
                heroRating.setText(badge);
                heroRating.setBackground(bg(tmdbScore && !useDouban
                        ? 0xE601B4E4 : 0xE6007A3D, 5));
                heroRating.setVisibility(badge.isEmpty()
                        ? View.GONE : View.VISIBLE);
            }
            String meta = joinMeta(
                    show.year.isEmpty() && tm != null ? tm.year : show.year,
                    show.remarks,
                    show.typeName.isEmpty() && tm != null
                            ? tm.genres : show.typeName);
            heroMeta.setText(meta.isEmpty() ? v.remarks : meta);
            // v3.0 TMDB zh overview first (detail content often
            // empty/placeholder on spider sites -> 暂无简介)
            String syn = tm != null ? tm.overview : "";
            if (syn.isEmpty()) {
                String ds = doubanSummaryCache.get(show.name + "|" + show.year);
                if (ds != null) syn = ds;
            }
            if (syn.isEmpty()) syn = show.content;
            if (syn.isEmpty())
                syn = joinMeta(show.director.isEmpty() ? "" : "导演 " + show.director,
                        show.actor.isEmpty() ? "" : "主演 " + show.actor);
            heroSynopsis.setText(syn.isEmpty()
                    ? (d == null && !v.id.isEmpty() ? "正在加载简介…" : "暂无简介")
                    : syn);
            applyHeroLogo(tm != null ? tm.logo : "");
            heroBadge.setText(focusZone == 2
                    ? "正在浏览" : "今天看什么");
            setBackdrop(show.pic.isEmpty() ? v.pic : show.pic, show.name, show.year,
                    show.backdrop.isEmpty() ? v.backdrop : show.backdrop);
            if (d == null) scheduleHeroDetail(v);
        }
        if (homeApiView != null) {
            // v8.9 top bar repaint only on zone change (paintHome),
            // not on every poster move
            homeApiView.setBackground(focusZone == 5
                    ? Glass.rowFocused(this, 16) : Glass.rowIdle(this, 16));
            homeApiView.setScaleX(focusZone == 5 ? 1.08f : 1f);
            homeApiView.setScaleY(focusZone == 5 ? 1.08f : 1f);
        }
    }

    /** v3.0 title logo art follows selected poster; text fallback. */
    private void applyHeroLogo(String url) {
        if (heroLogo == null) return;
        if (url == null || url.isEmpty()) {
            heroLogoUrl = "";
            heroLogo.setVisibility(View.GONE);
            heroLogo.setImageBitmap(null);
            heroTitle.setVisibility(View.VISIBLE);
            return;
        }
        if (url.equals(heroLogoUrl)
                && heroLogo.getVisibility() == View.VISIBLE) return;
        heroLogoUrl = url;
        // v3.6 text title is instant; logo swaps in the moment its
        // bitmap lands (memory cache = same frame as backdrop/meta),
        // no 900/2600ms polling lag.
        Bitmap hit = posters.cachedBitmap(url, true);
        if (hit != null) {
            heroLogo.setImageBitmap(hit);
            heroLogo.setVisibility(View.VISIBLE);
            heroTitle.setVisibility(View.GONE);
            return;
        }
        heroTitle.setVisibility(View.VISIBLE); // until logo lands
        heroLogo.setVisibility(View.GONE);
        heroLogo.setImageBitmap(null); // no stale logo overlap/flicker
        posters.loadBitmap(url, true, bmp -> {
            if (!url.equals(heroLogoUrl)) return; // selection moved on
            heroLogo.setImageBitmap(bmp);
            heroLogo.setVisibility(View.VISIBLE);
            heroTitle.setVisibility(View.GONE);
        });
    }

    private String heroDetailKey(Cms.Vod v) {
        Store.Api api = currentApi();
        return (api == null ? "" : api.url) + "|" + v.id;
    }

    /** v8.9 clean-title equality (strip year/quality suffixes). */
    static boolean sameDrama(String a, String b) {
        if (a == null || b == null) return false;
        String ca = DoubanArt.cleanTitle(a).trim();
        String cb = DoubanArt.cleanTitle(b).trim();
        return !ca.isEmpty() && ca.equals(cb);
    }

    /** Debounced async detail fetch for hero synopsis. v2.5: 8s
     *  timeout, one retry, miss repaints to 暂无简介 (was stuck). */
    private void scheduleHeroDetail(Cms.Vod v) {
        Store.Api api = currentApi();
        if (api == null || v.id.isEmpty()) return;
        // v8.0 config-center / action items are not movies: fetching
        // detail would trigger spider dialogs unprompted.
        if ((v.action != null && !v.action.isEmpty())
                || SpiderEngine.isConfigSite(api.name)
                || SpiderEngine.isPlaceholderSite(api.name)) {
            heroDetailCache.put(heroDetailKey(v), v);
            return;
        }
        final String key = heroDetailKey(v);
        if (heroDetailInflight.contains(key)) return;
        if (pendingHeroDetail != null) main.removeCallbacks(pendingHeroDetail);
        final Cms.Vod target = v;
        pendingHeroDetail = () -> {
            Cms.Vod cur = heroVod();
            if (cur == null || !key.equals(heroDetailKey(cur))) return;
            if (!heroDetailInflight.add(key)) return;
            String pref = resolvedBase;
            bgRun(() -> {
                Cms.Page page = null;
                for (int attempt = 0; attempt < 2
                        && (page == null || page.list.isEmpty()); attempt++) {
                    try {
                        page = SpiderEngine.get(this).detail(api,
                                target.id, 6000).page;
                    } catch (Throwable ignored) {}
                }
                final Cms.Page fp = page;
                main.post(() -> {
                    heroDetailInflight.remove(key);
                    if (fp != null && !fp.list.isEmpty()
                            && sameDrama(target.name, fp.list.get(0).name)) {
                        // v8.9 spider sometimes returns another drama:
                        // its synopsis/poster must not replace ours
                        Cms.Vod full = fp.list.get(0);
                        if (full.pic.isEmpty()) full.pic = target.pic;
                        if (full.backdrop.isEmpty()) full.backdrop = target.backdrop;
                        if (full.name.isEmpty()) full.name = target.name;
                        if (full.id.isEmpty()) full.id = target.id;
                        heroDetailCache.put(key, full);
                    } else {
                        heroDetailCache.put(key, target);
                    }
                    Cms.Vod cur2 = heroVod();
                    if (cur2 != null && key.equals(heroDetailKey(cur2)))
                        updateHero();
                });
            });
        };
        main.postDelayed(pendingHeroDetail, 450);
        // v2.6 watchdog: if detail never lands, stop showing
        // 正在加载简介 after 9s and repaint with fallback.
        main.postDelayed(() -> {
            if (!heroDetailCache.containsKey(key)) {
                heroDetailCache.put(key, target);
                heroDetailInflight.remove(key);
                Cms.Vod cur3 = heroVod();
                if (cur3 != null && key.equals(heroDetailKey(cur3)))
                    updateHero();
            }
        }, 9000);
    }

    /**
     * v2.5 single seamless fullscreen backdrop: main poster (Douban
     * hi-res when matched, else interface poster large variant)
     * CENTER_CROP fills the whole screen, anchored upper-center so
     * title art shows. No side panel, no vertical seam — only soft
     * dark gradients for text. One bitmap, replaced one recycled.
     */
    private int lastBackdropCol = 0;
    /** Slide direction from poster movement (right = new from right). */
    private int backdropDir() {
        int d = colIdx > lastBackdropCol ? 1
                : colIdx < lastBackdropCol ? -1 : 0;
        lastBackdropCol = colIdx;
        return d;
    }

    private void setBackdrop(String url, String title, String year,
                             String slide) {
        if (url == null) url = "";
        final String key = (title == null ? "" : title) + "|" + (year == null ? "" : year);
        String art = doubanArtCache.get(key);
        String tmdb = tmdbArtCache.get(key);
        // v2.6 priority: interface landscape slide > TMDB backdrop
        // (user key) > Douban hi-res poster > interface poster.
        final String want = TmdbArt.shrinkBackdrop(
                slide != null && !slide.isEmpty() ? slide
                : tmdb != null && !tmdb.isEmpty() ? tmdb
                : art != null && !art.isEmpty() ? art : url);
        final boolean landscape = want.equals(slide)
                || want.contains("image.tmdb.org");
        if (want.equals(lastBackdropUrl)) {
            if (art == null) lookupDoubanArt(title, year, url, slide);
            lookupTmdbArt(title, year, url, slide);
            return;
        }
        // v8.8 boss: landscape hi-res first, then portrait blurry
        // poster replaced it (Douban art landing late / detail pic
        // merge). Same title: once landscape is shown, never
        // downgrade to a portrait want; keep looking for TMDB.
        if (key.equals(lastBackdropKey) && backdropLandscapeShown
                && !landscape && heroBackdropBmp != null
                && !heroBackdropBmp.isRecycled()) {
            lookupTmdbArt(title, year, url, slide);
            return;
        }
        if (!key.equals(lastBackdropKey)) {
            lastBackdropKey = key;
            backdropLandscapeShown = false;
            // v8.9 if the new backdrop has not landed in 700ms,
            // clear the previous drama's art (theme gradient shows)
            // instead of leaving a mismatched backdrop up.
            if (backdropWatchdog != null)
                main.removeCallbacks(backdropWatchdog);
            final String wk = key;
            backdropWatchdog = () -> {
                if (wk.equals(lastBackdropKey)
                        && !wk.equals(backdropAppliedKey)) {
                    heroBackdrop.setBitmap(null);
                    heroBackdropBmp = null;
                    backdropLandscapeShown = false;
                }
            };
            main.postDelayed(backdropWatchdog, 700);
        }
        lastBackdropUrl = want;
        if (pendingBackdrop != null) main.removeCallbacks(pendingBackdrop);
        final String u = want;
        final String fUrl = url;
        // v3.6 cached backdrop swaps THIS frame together with logo/
        // meta (atomic); uncached keeps old art until new lands.
        Bitmap hitBmp = u.isEmpty() ? null : backdropBmpCache.get(u);
        if (hitBmp != null && !hitBmp.isRecycled()
                && !(backdropLandscapeShown
                        && hitBmp.getWidth() <= hitBmp.getHeight()
                        && heroBackdropBmp != null)) {
            heroBackdropBmp = hitBmp;
            backdropAppliedKey = key;
            backdropLandscapeShown =
                    hitBmp.getWidth() > hitBmp.getHeight();
            heroBackdrop.setAlpha(1f);
            // v8.4 crossfade+slide switch animation
            heroBackdrop.setBitmapAnimated(hitBmp, backdropDir());
        } else {
            pendingBackdrop = () -> {
                if (!u.equals(lastBackdropUrl)) return;
                if (u.isEmpty()) {
                    heroBackdrop.setBitmap(null);
                    heroBackdropBmp = null;
                    return;
                }
                // preload fully, then one atomic swap (old art
                // stays on screen until the new bitmap lands)
                posters.loadHero(u, landscape, bmp -> {
                    if (bmp == null) {
                        // v8.9 load failed: fall back to the plain
                        // poster, else clear. Never keep old drama.
                        if (!u.equals(lastBackdropUrl)) return;
                        lastBackdropUrl = null;
                        if (fUrl != null && !fUrl.isEmpty()
                                && !fUrl.equals(u))
                            setBackdrop(fUrl, title, year, "");
                        else if (key.equals(lastBackdropKey)) {
                            heroBackdrop.setBitmap(null);
                            heroBackdropBmp = null;
                            backdropAppliedKey = key;
                        }
                        return;
                    }
                    cacheBackdropBmp(u, bmp);
                    if (!u.equals(lastBackdropUrl)) return;
                    if (bmp != null && backdropLandscapeShown
                            && bmp.getWidth() <= bmp.getHeight()
                            && heroBackdropBmp != null
                            && !heroBackdropBmp.isRecycled())
                        return; // never downgrade landscape->portrait
                    heroBackdropBmp = bmp;
                    backdropAppliedKey = key;
                    if (bmp != null) backdropLandscapeShown =
                            bmp.getWidth() > bmp.getHeight();
                    heroBackdrop.setAlpha(1f);
                    heroBackdrop.setBitmapAnimated(bmp, backdropDir());
                });
            };
            main.postDelayed(pendingBackdrop, UiLayout.BACKDROP_DEBOUNCE_MS);
        }
        // v8.9 debounce neighbour prefetch: rapid D-pad moves used
        // to fire 5 hero decodes + TMDB lookups per keypress.
        if (pendingNeighbourPrefetch != null)
            main.removeCallbacks(pendingNeighbourPrefetch);
        pendingNeighbourPrefetch = this::prefetchBackdropNeighbours;
        main.postDelayed(pendingNeighbourPrefetch, 300);
        if (art == null) lookupDoubanArt(title, year, url, slide);
        lookupTmdbArt(title, year, url, slide);
    }

    private void cacheBackdropBmp(String url, Bitmap bmp) {
        if (url == null || bmp == null) return;
        backdropBmpCache.put(url, bmp);
        while (backdropBmpCache.size() > 6) {
            java.util.Iterator<java.util.Map.Entry<String, Bitmap>> it =
                    backdropBmpCache.entrySet().iterator();
            java.util.Map.Entry<String, Bitmap> eldest = it.next();
            if (eldest.getValue() == heroBackdropBmp) break;
            it.remove();
            PosterLoader.recycleQuiet(eldest.getValue());
        }
    }

    /** v3.2 prefetch ±1/±2 neighbour backdrops so D-pad swaps lag-free. */
    private void prefetchBackdropNeighbours() {
        try {
            if (rows.isEmpty() || rowIdx >= rows.size()) return;
            java.util.List<Cms.Vod> vods = rows.get(rowIdx).vods;
            for (int d : new int[]{-2, -1, 1, 2}) { // v8.9 narrower: less pool contention
                int i = colIdx + d;
                if (i < 0 || i >= vods.size()) continue;
                Cms.Vod n = vods.get(i);
                lookupTmdbArt(n.name, n.year, n.pic, n.backdrop);
                String key = n.name + "|" + n.year;
                String tmdb = tmdbArtCache.get(key);
                String want = TmdbArt.shrinkBackdrop(
                        !n.backdrop.isEmpty() ? n.backdrop
                        : tmdb != null && !tmdb.isEmpty() ? tmdb : n.pic);
                if (want.isEmpty() || backdropBmpCache.containsKey(want))
                    continue;
                boolean land = want.equals(n.backdrop)
                        || want.contains("image.tmdb.org");
                final String wurl = want;
                posters.loadHero(want, land, bmp -> cacheBackdropBmp(wurl, bmp));
            }
        } catch (Throwable ignored) {}
    }

    /** v2.9 TMDB landscape backdrop + meta. Key is local-only (QR
     *  import / manual entry); no key -> no fetch, feathered poster
     *  fallback. Runs even with interface slide for meta fill, but
     *  slide still wins as backdrop. */
    /** v8.7 meta lookup tolerant of year-key drift; wrong-year
     *  cached meta (pre-strict EXAM-type match) is discarded. */
    private TmdbArt.Meta tmdbMetaFor(String name, String year) {
        // v8.9 exact key only: the old startsWith(name+"|") scan
        // could return another year's/season's meta -> synopsis
        // and backdrop of a different drama.
        TmdbArt.Meta m = tmdbMetaCache.get(name + "|" + year);
        if (m == null && (year == null || year.isEmpty()))
            m = tmdbMetaCache.get(name + "|");
        if (m != null && !TmdbArt.yearCompatible(year, m.year))
            return null;
        return m;
    }

    private void lookupTmdbArt(String title, String year,
                               String fallbackUrl, String slide) {
        lookupTmdbArt(title, year, fallbackUrl, slide, true);
    }

    /** v3.8 full=false is prefetch-lite: ONE search request only
     *  (backdrop/rating/overview), no images/detail follow-ups.
     *  Selecting the title upgrades to full (logo) on demand. */
    private void lookupTmdbArt(String title, String year,
                               String fallbackUrl, String slide,
                               boolean full) {
        String key2 = TmdbArt.effectiveKey(store.tmdbKey());
        if (key2.isEmpty() || title == null || title.trim().isEmpty())
            return;
        final String key = title + "|" + (year == null ? "" : year);
        TmdbArt.Meta cachedMeta = tmdbMetaCache.get(key);
        if (cachedMeta != null && !TmdbArt.yearCompatible(year,
                cachedMeta.year)) {
            tmdbMetaCache.remove(key); // v8.7 purge wrong-drama cache
            tmdbArtCache.remove(key);
            persistTmdbMeta();
            cachedMeta = null;
        }
        if (cachedMeta != null && cachedMeta.isEmpty()) {
            tmdbMetaCache.remove(key); // v8.6 un-poison old empty cache
            cachedMeta = null;
        }
        if (cachedMeta == null) {
            Long miss = tmdbMissAt.get(key);
            if (miss != null
                    && System.currentTimeMillis() - miss < 300000)
                return; // retry at most every 5 min, not never
        }
        if (cachedMeta != null) {
            final TmdbArt.Meta cachedFinal = cachedMeta;
            if (full && cachedMeta.id > 0 && cachedMeta.logo.isEmpty()
                    && tmdbArtInflight.add(key)) {
                // upgrade lite -> logo only, one request
                tmdbRun(() -> {
                    String logo = TmdbArt.fetchLogo(key2, cachedFinal);
                    main.post(() -> {
                        tmdbArtInflight.remove(key);
                        if (!logo.isEmpty()) {
                            cachedFinal.logo = logo;
                            persistTmdbMeta();
                            warmTmdbImages(key);
                            Cms.Vod cur = heroVod();
                            if (cur != null && key.equals(
                                    cur.name + "|" + cur.year)) updateHero();
                        }
                    });
                });
            } else {
                warmTmdbImages(key);
            }
            return;
        }
        if (!tmdbArtInflight.add(key)) return;
        tmdbRun(() -> {
            TmdbArt.Meta meta = full ? TmdbArt.fetchMeta(key2, title, year)
                    : TmdbArt.fetchMetaLite(key2, title, year);
            main.post(() -> {
                tmdbArtInflight.remove(key);
                if (meta.isEmpty()) {
                    tmdbMissAt.put(key, System.currentTimeMillis());
                } else {
                    tmdbMissAt.remove(key);
                    tmdbArtCache.put(key, meta.backdrop);
                    tmdbMetaCache.put(key, meta);
                    persistTmdbMeta();
                }
                warmTmdbImages(key);
                if (!meta.backdrop.isEmpty())
                    refreshCoverFor(key, meta.backdrop);
                Cms.Vod cur = heroVod();
                if (cur != null && key.equals(cur.name + "|" + cur.year)) {
                    if (!meta.backdrop.isEmpty()
                            && (slide == null || slide.isEmpty()))
                        lastBackdropUrl = null;
                    updateHero();
                }
                // v3.6 idle logo/meta sync when its meta lands late
                if (idleShowing && key.equals(idleCurKey)) {
                    Cms.Vod iv = idleCurrentVod();
                    if (iv != null) applyIdleText(iv);
                }
                // v3.8 Douban only when TMDB truly has nothing
                if (meta.backdrop.isEmpty() && meta.rating.isEmpty())
                    lookupDoubanArt(title, year, fallbackUrl, slide);
            });
        });
    }

    /** v3.6 persist TMDB meta cache (survives restart). */
    private void persistTmdbMeta() {
        try {
            while (tmdbMetaCache.size() > TmdbArt.META_CACHE_CAP) {
                java.util.Iterator<String> it =
                        tmdbMetaCache.keySet().iterator();
                String eldest = it.next();
                it.remove();
                tmdbArtCache.remove(eldest);
            }
            store.setTmdbMetaCache(
                    TmdbArt.serializeMetaCache(tmdbMetaCache));
        } catch (Throwable ignored) {}
    }

    /** v3.6 warm logo (memory+disk) and backdrop (disk, decoded into
     *  the small bitmap cache) so selection swaps are instant. */
    private void warmTmdbImages(String key) {
        TmdbArt.Meta m = tmdbMetaCache.get(key);
        if (m == null) return;
        if (!m.logo.isEmpty()) posters.prefetchLarge(m.logo);
        if (!m.backdrop.isEmpty()
                && !backdropBmpCache.containsKey(
                        TmdbArt.shrinkBackdrop(m.backdrop))) {
            final String u = TmdbArt.shrinkBackdrop(m.backdrop);
            posters.loadHero(u, true, bmp -> cacheBackdropBmp(u, bmp));
        }
    }

    /** v3.6 on category load: prefetch TMDB meta+logo+backdrop for
     *  the first 12 titles in parallel (bounded tmdbPool=4). Cached
     *  titles only warm images; no key -> nothing fetched. */
    private void prefetchTmdbFirst12(java.util.List<Cms.Vod> vods) {
        if (vods == null || vods.isEmpty()) return;
        if (TmdbArt.effectiveKey(store.tmdbKey()).isEmpty()) return;
        int n = Math.min(UiLayout.TMDB_PREFETCH_N, vods.size());
        for (int i = 0; i < n; i++) {
            Cms.Vod v = vods.get(i);
            if (v == null || v.name == null || v.name.trim().isEmpty())
                continue;
            if (tmdbMetaCache.containsKey(v.name + "|" + v.year)) {
                warmTmdbImages(v.name + "|" + v.year);
                continue;
            }
            // v3.8 stagger starts 500ms apart: no burst, no ACK spike
            final Cms.Vod fv = v;
            main.postDelayed(() -> lookupTmdbArt(fv.name, fv.year,
                    fv.pic, fv.backdrop, false),
                    (long) i * UiLayout.PREFETCH_STAGGER_MS);
        }
    }

    /** v8.9 card was bound before TMDB/Douban art existed and its
     *  source pic is dead: rebind placeholder covers when art lands. */
    private void refreshCoverFor(String key, String artUrl) {
        try {
            for (int ri = 0; ri < rows.size() && ri < rowCardViews.size(); ri++) {
                java.util.List<Cms.Vod> vods = rows.get(ri).vods;
                java.util.List<View> cards = rowCardViews.get(ri);
                for (int ci = 0; ci < vods.size() && ci < cards.size(); ci++) {
                    Cms.Vod v = vods.get(ci);
                    if (!key.equals(v.name + "|" + v.year)) continue;
                    Object tag = cards.get(ci).getTag();
                    if (tag instanceof View[]) {
                        ImageView iv = (ImageView) ((View[]) tag)[0];
                        if (iv.getDrawable() == null)
                            posters.load(iv, artUrl, "");
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    /** Async Douban art lookup; swaps backdrop in when it lands. */
    private void lookupDoubanArt(String title, String year, String fallbackUrl, String slide) {
        if (title == null || title.trim().isEmpty()) return;
        // v3.8 upload audit: Douban suggest + subject page (big HTML)
        // ran for EVERY hero title even when TMDB already had art.
        // Now only with no TMDB key, or TMDB meta cached AND empty.
        if (!TmdbArt.effectiveKey(store.tmdbKey()).isEmpty()) {
            TmdbArt.Meta tm = tmdbMetaCache.get(
                    title + "|" + (year == null ? "" : year));
            if (tm == null || !tm.backdrop.isEmpty()
                    || !tm.rating.isEmpty()) return;
        }
        final String key = title + "|" + (year == null ? "" : year);
        if (doubanArtCache.containsKey(key)
                || !doubanArtInflight.add(key)) return;
        bgRun(() -> {
            DoubanArt.Info info = DoubanArt.fetchInfo(title, year);
            main.post(() -> {
                doubanArtInflight.remove(key);
                doubanArtCache.put(key, info.poster);
                if (!info.poster.isEmpty())
                    refreshCoverFor(key, info.poster);
                if (!info.rating.isEmpty())
                    doubanRatingCache.put(key, info.rating);
                if (!info.summary.isEmpty())
                    doubanSummaryCache.put(key, info.summary);
                Cms.Vod cur = heroVod();
                if (cur != null && key.equals(cur.name + "|" + cur.year)) {
                    // v8.8: portrait Douban poster never replaces a
                    // landscape backdrop already on screen
                    if (!info.poster.isEmpty() && !backdropLandscapeShown
                            && (slide == null || slide.isEmpty())) {
                        lastBackdropUrl = null;
                        setBackdrop(fallbackUrl, title, year, slide);
                    }
                    updateHero(); // 豆瓣 badge when it lands
                }
                if (idleShowing && key.equals(idleCurKey)) {
                    Cms.Vod iv = idleCurrentVod();
                    if (iv != null) applyIdleText(iv);
                }
            });
        });
    }

    private Store.Api currentApi() {
        if (overrideApi != null) return overrideApi;
        List<Store.Api> apis = store.apis();
        if (apis.isEmpty()) return null;
        int idx = Math.max(0, Math.min(store.currentApiIdx(), apis.size() - 1));
        return apis.get(idx);
    }

    /** Rebuild rail from the interface's own classes (dynamic categories). */
    private void rebuildRail() {
        String keepType = railIdx < railTypeIds.size() ? railTypeIds.get(railIdx) : "";
        railNames.clear(); railTypeIds.clear();
        for (String[] e : Cms.railEntries(categories)) {
            // v8.4: 搜索/历史/收藏/设置 moved to the top bar
            if ("@search".equals(e[1]) || "@history".equals(e[1])
                    || "@fav".equals(e[1]) || "@settings".equals(e[1]))
                continue;
            railNames.add(e[0]);
            railTypeIds.add(e[1]);
        }
        int keep = railTypeIds.indexOf(keepType);
        railIdx = keep >= 0 ? keep
                : Math.max(0, Math.min(railIdx, railNames.size() - 1));
        renderRail();
    }

    private void loadHome() {
        Store.Api api = currentApi();
        if (homeApiView != null)
            homeApiView.setText(api == null ? "接口：未添加 ▾" : "接口：" + api.name + " ▾");
        rebuildRail();
        if (api == null) {
            rows.clear();
            renderRows();
            updateHero();
            homeStatus.setText("还没有接口。按左键到「设置」添加你自己的接口（扫码或手动输入），即可开始看片。");
            focusZone = 0;
            paintHome();
            return;
        }
        // v8.0 config-center / placeholder sites open normally through
        // the base spider host (action dialogs included), like v7.9.
        if (resolvedBase.isEmpty()) resolvedBase = api.resolved;
        if (homeLoaded) { loadRowsForRail(); return; }
        homeLoaded = true;
        // v2.0 stale-while-revalidate: cached home shows instantly;
        // fresh cache skips network, stale refreshes in background.
        // Working site is remembered (currentApiIdx), no re-probing.
        ContentCache.Cached cached =
                contentCache.get(ContentCache.homeKey(api.url));
        final boolean hadCache = cached != null;
        if (hadCache) {
            if (!cached.page.classes.isEmpty())
                categories = cached.page.classes;
            initialPage = cached.page.list.isEmpty() ? null : cached.page;
            rebuildRail();
            loadRowsForRail();
            if (cached.fresh(System.currentTimeMillis())) return;
        }
        if (homeInFlight) return; // v3.3: never load home twice
        homeInFlight = true;
        int gen = ++homeGen;
        {
            showPrepBar();
            if (!hadCache) homeStatus.setText("正在准备接口…");
            bgRun(() -> {
                SpiderEngine.Result r = SpiderEngine.get(this)
                        .home(api, SpiderEngine.CALL_TIMEOUT_MS);
                if (!r.page.classes.isEmpty() || !r.page.list.isEmpty())
                    contentCache.put(ContentCache.homeKey(api.url), r.page);
                for (SpiderEngine.CategoryPage cp : r.categoryPages)
                    contentCache.put(ContentCache.categoryKey(
                            api.url, cp.typeId, 1), cp.page);
                main.post(() -> {
                  try {
                    homeInFlight = false;
                    hidePrepBar();
                    if (gen != homeGen) return;
                    if (!r.page.classes.isEmpty()) categories = r.page.classes;
                    prefetchedCat.clear();
                    for (SpiderEngine.CategoryPage cp : r.categoryPages)
                        prefetchedCat.put(cp.typeId, cp.page);
                    lastLoadError = r.error;
                    rebuildRail();
                    if (hadCache) {
                        // content already on screen; refresh current row
                        // only if it was empty
                        if (rows.isEmpty()) {
                            initialPage = r.page.list.isEmpty()
                                    ? null : r.page;
                            loadRowsForRail();
                        }
                    } else {
                        initialPage = r.page.list.isEmpty() ? null : r.page;
                        loadRowsForRail();
                    }
                  } catch (Throwable ignored) {
                    homeInFlight = false; hidePrepBar();
                  }
                });
            });
            return;
        }
    }

    private boolean hasUpdate() {
        return store.knownNewVersion() > VERSION_CODE;
    }

    private void renderRail() {
        railBox.removeAllViews();
        railViews.clear();
        for (int i = 0; i < railNames.size(); i++) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            RailIconView icon = new RailIconView(this);
            icon.setIcon(RailIconView.kindFor(railTypeIds.get(i), railNames.get(i)),
                    0xFFB9CBE4);
            item.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView label = tv(railNames.get(i), 13, 0xFFDCE9FA, false);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setPadding(0, dp(3), 0, 0);
            item.addView(label);
            // collapsed-state indicator dot (kept INVISIBLE when unselected
            // so the vertical rhythm never jumps)
            View dot = new View(this);
            android.graphics.drawable.GradientDrawable dotBg =
                    new android.graphics.drawable.GradientDrawable();
            dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dotBg.setColor(0xFF4FC3F7);
            dot.setBackground(dotBg);
            LinearLayout.LayoutParams dotLp =
                    new LinearLayout.LayoutParams(dp(5), dp(5));
            dotLp.topMargin = dp(6);
            dotLp.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(dot, dotLp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            railBox.addView(item, lp);
            railViews.add(item);
        }
        applyRailDensity();
        paintRail();
    }

    /**
     * v1.5 collapsed rail: stays slim (48dp) but breathes — smaller
     * centered icons, generous vertical rhythm, no pill backgrounds,
     * labels hidden, rail background seamless/transparent, selection
     * shown by a soft glow + dot. Expanded: icon + text on glass.
     */
    private void applyRailDensity() {
        if (railWrap != null) {
            if (railCollapsed) {
                railWrap.setPadding(dp(8), dp(22), dp(4), dp(18));
                railWrap.setBackgroundColor(0x00000000);
            } else {
                railWrap.setPadding(dp(16), dp(20), dp(8), dp(16));
                railWrap.setBackgroundColor(0x00000000);
            }
        }
        if (railAppName != null)
            railAppName.setVisibility(railCollapsed ? View.GONE : View.VISIBLE);
        if (railLogo != null) {
            int ls = dp(railCollapsed ? 24 : 32);
            LinearLayout.LayoutParams llp =
                    new LinearLayout.LayoutParams(ls, ls);
            llp.gravity = Gravity.CENTER_HORIZONTAL;
            llp.bottomMargin = dp(railCollapsed ? 6 : 0);
            railLogo.setLayoutParams(llp);
        }
        for (View v : railViews) {
            LinearLayout item = (LinearLayout) v;
            if (railCollapsed) {
                item.setPadding(0, dp(12), 0, dp(12));
            } else {
                item.setPadding(dp(3), dp(8), dp(3), dp(8));
            }
            ViewGroup.LayoutParams lp = item.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams)
                ((LinearLayout.LayoutParams) lp).bottomMargin =
                        dp(railCollapsed ? 8 : 6);
            if (item.getChildCount() > 0) {
                View icon = item.getChildAt(0);
                int size = dp(railCollapsed ? 22 : 26);
                icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            }
            if (item.getChildCount() > 1)
                item.getChildAt(1).setVisibility(
                        railCollapsed ? View.GONE : View.VISIBLE);
            if (item.getChildCount() > 2)
                item.getChildAt(2).setVisibility(View.VISIBLE);
        }
    }

    /** Soft radial glow behind the selected collapsed icon (no pill). */
    private android.graphics.drawable.GradientDrawable railGlow() {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(30));
        g.setColors(new int[]{0x664FC3F7, 0x1A4FC3F7, 0x004FC3F7});
        return g;
    }

    private void paintRail() {
        for (int i = 0; i < railViews.size(); i++) {
            LinearLayout item = (LinearLayout) railViews.get(i);
            boolean sel = i == railIdx;
            // v2.2: seamless rail — no boxes; selected gets soft blue
            // glow (stronger when rail itself has focus), others bare.
            item.setBackground(!sel ? null
                    : railCollapsed ? railGlow() : Glass.railPill(this, 18));
            item.setScaleX(sel && focusZone == 0 && railCollapsed ? 1.08f : 1f);
            item.setScaleY(sel && focusZone == 0 && railCollapsed ? 1.08f : 1f);
            if (item.getChildCount() > 0
                    && item.getChildAt(0) instanceof RailIconView) {
                ((RailIconView) item.getChildAt(0)).setIcon(
                        RailIconView.kindFor(railTypeIds.get(i), railNames.get(i)),
                        sel ? 0xFFFFFFFF : 0xFF9FB6D4);
            }
            if (item.getChildCount() > 1
                    && item.getChildAt(1) instanceof TextView) {
                TextView t = (TextView) item.getChildAt(1);
                t.setTextColor(sel ? 0xFFFFFFFF : 0xFFB9CBE4);
                t.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
            if (item.getChildCount() > 2) {
                item.getChildAt(2).setVisibility(
                        sel ? View.VISIBLE : View.INVISIBLE);
            }
        }
        // rail scrolls with selection so 设置 etc. are always reachable/visible
        if (railScroll != null && railIdx < railViews.size()) {
            View sel = railViews.get(railIdx);
            railScroll.post(() -> {
                int top = sel.getTop();
                int bottom = sel.getBottom();
                int viewH = railScroll.getHeight();
                int cur = railScroll.getScrollY();
                if (top < cur) railScroll.smoothScrollTo(0, Math.max(0, top - dp(8)));
                else if (bottom > cur + viewH)
                    railScroll.smoothScrollTo(0, bottom - viewH + dp(8));
            });
        }
    }

    /**
     * Focus on right content -> rail slowly collapses to a slim icon
     * strip; focus back on rail -> expands with labels. 250ms width
     * animation; density/background switch with the state.
     */
    private void setRailCollapsed(boolean collapsed) {
        if (railWrap == null || collapsed == railCollapsed) return;
        railCollapsed = collapsed;
        if (railAnim != null) railAnim.cancel();
        int from = railWrap.getLayoutParams().width;
        int to = dp(collapsed ? UiLayout.NAV_RAIL_COLLAPSED_W_DP
                : UiLayout.NAV_RAIL_W_DP);
        applyRailDensity();
        paintRail();
        railAnim = ValueAnimator.ofInt(from, to);
        railAnim.setDuration(250);
        railAnim.addUpdateListener(a -> {
            railWrap.getLayoutParams().width = (Integer) a.getAnimatedValue();
            railWrap.requestLayout();
        });
        railAnim.start();
    }

    /**
     * v2.0: ONE category = ONE row (no down-to-next-row). Rail switch
     * changes the single row. Cached row shows instantly (SWR), adjacent
     * categories prefetch in parallel into cache.
     */
    private void loadRowsForRail() {
        recordsMode = ""; folderStack.clear(); // v3.5 leaving records grid
        Store.Api api = currentApi();
        if (api == null) return;
        posters.cancelPending(); // drop stale poster/prefetch work
        String type = railTypeIds.get(railIdx);
        String[] plan = Cms.singleRowPlan(categories, type,
                railNames.get(railIdx),
                initialPage != null && !initialPage.list.isEmpty());
        if (plan == null) return;
        if (type.isEmpty() && initialPage == null
                && contentCache.get(ContentCache.categoryKey(
                        api.url, "", 1)) != null)
            plan = new String[]{"热门推荐", ""};
        final String rowTitle = plan[0], typeId = plan[1];
        int gen = ++loadGen;
        final Cms.Page seed = initialPage;
        initialPage = null;
        // instant cached row
        ContentCache.Cached cached = typeId.isEmpty() && seed != null ? null
                : contentCache.get(ContentCache.categoryKey(api.url, typeId, 1));
        if (cached != null && !cached.page.list.isEmpty()) {
            rows.clear();
            rows.add(rowFrom(rowTitle, typeId, cached.page));
            clampRowFocus();
            renderRows();
            updateHero();
            paintHome();
            homeStatus.setText(rowTitle + " · 共 " + rows.get(0).vods.size()
                    + " 部 · 左右选剧，首张按左或返回键回分类栏，上键到播放/接口");
            prefetchAdjacentCategories();
            if (cached.fresh(System.currentTimeMillis())) {
                rowsLoading = false;
                return;
            }
            // stale: fall through to background refresh, keep showing
        } else if (seed != null && !seed.list.isEmpty() && typeId.isEmpty()) {
            contentCache.put(ContentCache.categoryKey(api.url, "", 1), seed);
            rows.clear();
            rows.add(rowFrom(rowTitle, typeId, seed));
            clampRowFocus();
            renderRows();
            updateHero();
            paintHome();
            homeStatus.setText(rowTitle + " · 共 " + rows.get(0).vods.size()
                    + " 部 · 左右选剧，首张按左或返回键回分类栏，上键到播放/接口");
            prefetchAdjacentCategories();
            rowsLoading = false;
            return;
        } else {
            homeStatus.setText("正在加载「" + railNames.get(railIdx) + "」…");
        }
        rowsLoading = true;
        final String[] prefBox = {resolvedBase};
        final boolean hadCachedRow = cached != null;
        bgRun(() -> {
            Cms.Page page;
            String err = "";
            if (prefetchedCat.containsKey(typeId)) {
                page = prefetchedCat.get(typeId);
            } else {
                SpiderEngine.Result sr = SpiderEngine.get(this).category(
                        api, typeId, 1, SpiderEngine.CALL_TIMEOUT_MS);
                page = sr.page;
                err = sr.error;
            }
            if (page != null && !page.list.isEmpty())
                contentCache.put(
                        ContentCache.categoryKey(api.url, typeId, 1), page);
            final Cms.Page finalPage = page;
            final String finalErr = err;
            main.post(() -> {
                if (gen != loadGen) return;
                rowsLoading = false;
                if (!finalErr.isEmpty()) lastLoadError = finalErr;
                // v4.0 stale refresh with identical list: keep the
                // already-rendered covers (no reload flicker/slowdown)
                if (hadCachedRow && cached != null && finalPage != null
                        && finalPage.list.size() == cached.page.list.size()
                        && !rows.isEmpty()) {
                    boolean same = true;
                    for (int i = 0; i < finalPage.list.size(); i++)
                        if (!finalPage.list.get(i).name.equals(
                                cached.page.list.get(i).name)) { same = false; break; }
                    if (same) { prefetchAdjacentCategories(); return; }
                }
                if (finalPage != null && !finalPage.list.isEmpty()) {
                    int keepCol = colIdx;
                    rows.clear();
                    rows.add(rowFrom(rowTitle, typeId, finalPage));
                    colIdx = Math.min(keepCol, rows.get(0).vods.size() - 1);
                    clampRowFocus();
                    renderRows();
                    updateHero();
                    homeStatus.setText(rowTitle + " · 共 "
                            + rows.get(0).vods.size() + " 部 · 左右选剧，首张按左或返回键回分类栏，上键到播放/接口");
                    if (focusZone == 3) focusZone = 2;
                    // v2.5: stay on rail after load; RIGHT enters posters
                    paintHome();
                    prefetchAdjacentCategories();
                } else if (!hadCachedRow) {
                    rows.clear();
                    homeStatus.setText("没有加载到内容"
                            + (lastLoadError.isEmpty() ? "" : "：" + lastLoadError)
                            + "。可点「刷新」重试，或到设置→接口诊断看详情。");
                    if (focusZone == 2) focusZone = 3;
                    emptyBtnIdx = 0;
                    renderRows();
                    updateHero();
                    paintHome();
                }
            });
        });
    }

    private Row rowFrom(String title, String typeId, Cms.Page page) {
        Row r = new Row();
        r.title = title;
        r.typeId = typeId;
        r.page = Math.max(1, page.page);
        r.pageCount = Math.max(r.page, page.pageCount);
        r.hasMore = r.page < r.pageCount || page.list.size() >= 10;
        r.vods.addAll(page.list);
        return r;
    }

    /** Prefetch prev/next rail categories into cache (parallel, silent). */
    private void prefetchAdjacentCategories() {
        // v2.5 idle prefetch: never compete with D-pad movement
        main.postDelayed(this::prefetchAdjacentNow, 1200); // v4.0 sooner: switch must feel instant
    }

    private void prefetchAdjacentNow() {
        Store.Api api = currentApi();
        if (api == null) return;
        for (int d : new int[]{-1, 1}) { // v4.0 both neighbours cached
            int idx = railIdx + d;
            if (idx < 0 || idx >= railTypeIds.size()) continue;
            String[] plan = Cms.singleRowPlan(categories,
                    railTypeIds.get(idx), railNames.get(idx), false);
            if (plan == null || plan[1].isEmpty()) continue;
            String key = ContentCache.categoryKey(api.url, plan[1], 1);
            ContentCache.Cached c = contentCache.get(key);
            if (c != null && c.fresh(System.currentTimeMillis())) continue;
            final String typeId = plan[1];
            final String pref = resolvedBase;
            bgRun(() -> {
                try {
                    Cms.Page page = SpiderEngine.get(this).category(
                            api, typeId, 1,
                            SpiderEngine.CALL_TIMEOUT_MS).page;
                    if (page != null && !page.list.isEmpty()) {
                        contentCache.put(key, page);
                        for (int i = 0; i < Math.min(8, page.list.size()); i++)
                            posters.prefetch(page.list.get(i).pic);
                    }
                } catch (Exception ignored) {}
            });
        }
    }

    /** v2.5 enter poster row at remembered index for this category
     *  (default 0) — never jumps to the last poster. */
    private void enterPosters() { enterPosters(false); }

    /** v3.6 DOWN play/interface -> posters returns to the SAME
     *  selected index (not remembered/first). */
    private void enterPosters(boolean preserve) {
        if (preserve && !rows.isEmpty() && !rows.get(0).vods.isEmpty()) {
            rowIdx = Math.min(rowIdx, rows.size() - 1);
            colIdx = Math.max(0, Math.min(colIdx,
                    rows.get(rowIdx).vods.size() - 1));
            heroCycleIdx = colIdx;
            focusZone = 2;
            rememberCol();
            paintHome();
            return;
        }
        if (rows.isEmpty() || rows.get(0).vods.isEmpty()) {
            focusZone = 3; emptyBtnIdx = 0; paintHome(); return;
        }
        String type = railIdx < railTypeIds.size()
                ? railTypeIds.get(railIdx) : "";
        Integer mem = catColMemory.get(type);
        rowIdx = 0;
        colIdx = UiLayout.posterEnterIndex(mem, rows.get(0).vods.size());
        focusZone = 2;
        paintHome();
    }

    private void rememberCol() {
        if (railIdx < railTypeIds.size())
            catColMemory.put(railTypeIds.get(railIdx), colIdx);
    }

    private void clampRowFocus() {
        rowIdx = Math.max(0, Math.min(rowIdx, Math.max(0, rows.size() - 1)));
        if (!rows.isEmpty()) {
            colIdx = Math.max(0, Math.min(colIdx,
                    Math.max(0, rows.get(rowIdx).vods.size() - 1)));
        } else colIdx = 0;
    }

    /** v2.5: rail focus moves INSTANTLY (paint only, no network,
     *  no row rebuild). Category loads after focus settles 300ms;
     *  rapid D-pad scrolling skips intermediate categories. Cached
     *  rows then render immediately; backdrop/synopsis stay async. */
    private void selectRail(int idx) {
        if (railNames.isEmpty() || railTypeIds.isEmpty()) return;
        railIdx = Math.max(0, Math.min(idx, railNames.size() - 1));
        rowIdx = 0; colIdx = 0; heroCycleIdx = 0;
        paintRail();
        if (pendingRailLoad != null) main.removeCallbacks(pendingRailLoad);
        String type = railTypeIds.get(railIdx);
        if (!type.startsWith("@") || type.startsWith("@bucket:")
                || type.startsWith("@type:")) {
            final int at = railIdx;
            pendingRailLoad = () -> {
                if (at == railIdx && screen == Screen.HOME)
                    loadRowsForRail();
            };
            main.postDelayed(pendingRailLoad, 300);
        } else updateHero();
    }

    private void openSpecial(String type) {
        switch (type) {
            case "@search": showSearch(); break;
            case "@history": showRecords("history", "观看历史"); break;
            case "@fav": showRecords("favorites", "我的收藏"); break;
            case "@settings": showSettings(); break;
        }
    }

    private void renderRows() {
        // v3.2 load does NOT reset idle: 5s counts from last keypress
        int keepScrollY = rowsScroll == null ? 0 : rowsScroll.getScrollY();
        rowsBox.removeAllViews();
        rowCardViews.clear();
        rowScrolls.clear();
        rowBoxes.clear();
        emptyBtnViews.clear();
        if (rows.isEmpty() && !recordsMode.isEmpty()) {
            // v3.5 nice records empty state (was empty hero + generic)
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyBox.setPadding(dp(30), dp(26), dp(30), dp(30));
            TextView icon = tv("favorites".equals(recordsMode) ? "♥" : "◷",
                    44, 0xFF7FA8D8, true);
            icon.setGravity(Gravity.CENTER);
            emptyBox.addView(icon);
            TextView empty = tv("favorites".equals(recordsMode)
                    ? "还没有收藏\n\n在详情页点「收藏」，喜欢的剧会出现在这里"
                    : "还没有观看历史\n\n看过的剧会出现在这里，下次接着看",
                    17, 0xFF9FB6D8, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            empty.setPadding(0, dp(12), 0, 0);
            emptyBox.addView(empty);
            TextView b = tv("回到推荐", 17, 0xFFFFFFFF, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(30), dp(12), dp(30), dp(12));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.topMargin = dp(22);
            emptyBox.addView(b, bp);
            emptyBtnViews.add(b);
            rowsBox.addView(emptyBox);
            paintEmptyButtons();
            return;
        }
        if (rows.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyBox.setPadding(dp(30), dp(34), dp(30), dp(30));
            TextView empty = tv(currentApi() == null
                    ? "暂无内容\n\n先到左侧「设置」添加接口\n支持苹果CMS/采集站接口（JSON/XML 均可），扫码即可导入"
                    : "这里暂时没有内容。\n接口可能暂时连不上，或这个分类是空的。\n"
                            + (lastLoadError.isEmpty() ? ""
                                    : "原因：" + lastLoadError + "\n")
                            + "可以刷新重试、看接口诊断，或换一个接口。",
                    17, 0xFF9FB6D8, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            emptyBox.addView(empty);
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            brp.topMargin = dp(22);
            String[] labels = currentApi() == null
                    ? new String[]{"去添加接口"}
                    : new String[]{"刷新", "接口诊断", "换接口"};
            for (String label : labels) {
                TextView b = tv(label, 17, 0xFFFFFFFF, true);
                b.setGravity(Gravity.CENTER);
                b.setPadding(dp(30), dp(12), dp(30), dp(12));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                bp.setMargins(dp(8), 0, dp(8), 0);
                btnRow.addView(b, bp);
                emptyBtnViews.add(b);
            }
            emptyBox.addView(btnRow, brp);
            rowsBox.addView(emptyBox);
            paintEmptyButtons();
            return;
        }
        if (!recordsMode.isEmpty()) { renderRecordsGrid(); return; }
        for (int ri = 0; ri < rows.size(); ri++) {
            Row r = rows.get(ri);
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            // reserve the full wave span: raised card never clips top,
            // sunk titles never clip bottom (v2.3)
            rowBox.setPadding(dp(UiLayout.ROW_PAD_L_DP),
                    dp(UiLayout.WAVE_UP_DP + 16),
                    dp(UiLayout.ROW_PAD_R_DP), dp(8));
            rowBox.setClipChildren(false); rowBox.setClipToPadding(false);
            hs.setClipChildren(false); hs.setClipToPadding(false);
            List<View> cards = new ArrayList<>();
            int renderN = Math.min(r.vods.size(), 28); // v2.5 cap initial cards
            for (int ci = 0; ci < renderN; ci++) {
                View card = posterCard(r.vods.get(ci), true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        dp(posterCardWidthDp()), ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                rowBox.addView(card, lp);
                cards.add(card);
            }
            hs.addView(rowBox);
            rowsBox.addView(hs);
            rowCardViews.add(cards);
            rowScrolls.add(hs);
            rowBoxes.add(rowBox);
        }
        rowsScroll.post(() -> rowsScroll.scrollTo(0, keepScrollY));
        paintRows();
        prefetchAround();
        if (!rows.isEmpty()) prefetchTmdbFirst12(rows.get(0).vods);
    }

    /** v3.5 favorites/history poster-wall grid (6 per row). */
    private void renderRecordsGrid() {
        int cardW = UiLayout.gridCardWidthDp(screenWidthDp());
        for (int ri = 0; ri < rows.size(); ri++) {
            Row r = rows.get(ri);
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            rowBox.setPadding(dp(UiLayout.ROW_PAD_L_DP), dp(10),
                    dp(UiLayout.ROW_PAD_R_DP), dp(6));
            rowBox.setClipChildren(false); rowBox.setClipToPadding(false);
            List<View> cards = new ArrayList<>();
            for (int ci = 0; ci < r.vods.size(); ci++) {
                View card = posterCard(r.vods.get(ci), true, cardW);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        dp(cardW), ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                rowBox.addView(card, lp);
                cards.add(card);
            }
            rowsBox.addView(rowBox);
            rowCardViews.add(cards);
            rowBoxes.add(rowBox);
        }
        paintRows();
    }

    private void paintEmptyButtons() {
        for (int i = 0; i < emptyBtnViews.size(); i++) {
            boolean sel = focusZone == 3 && i == emptyBtnIdx;
            emptyBtnViews.get(i).setBackground(sel
                    ? Glass.rowFocused(this, 24) : Glass.chipSelected(this, 24));
            emptyBtnViews.get(i).setScaleX(sel ? 1.06f : 1f);
            emptyBtnViews.get(i).setScaleY(sel ? 1.06f : 1f);
        }
    }

    private void emptyButtonAction() {
        if (!recordsMode.isEmpty()) {
            recordsMode = "";
            railIdx = 0;
            loadHome();
            return;
        }
        if (currentApi() == null) { showSettings(); return; }
        switch (emptyBtnIdx) {
            case 0: // 刷新
                homeLoaded = false;
                initialPage = null;
                toast("正在重新连接接口…");
                loadHome();
                break;
            case 1: // 接口诊断
                showSettings();
                diagnoseApis();
                break;
            default: { // 换接口
                List<Store.Api> apis = store.apis();
                if (apis.size() < 2) { toast("只有一个接口，可到设置里添加更多"); break; }
                int next = (store.currentApiIdx() + 1) % apis.size();
                for (int k = 0; k < apis.size()
                        && SpiderEngine.isPlaceholderSite(apis.get(next).name); k++)
                    next = (next + 1) % apis.size();
                if (SpiderEngine.isPlaceholderSite(apis.get(next).name)) {
                    toast("没有可切换的影视站点"); break;
                }
                overrideApi = null;
                store.setCurrentApiIdx(next);
                resetApiState();
                if (apis.get(next).isSpider())
                    SpiderEngine.get(this).prepareForSwitch(apis.get(next));
                toast("已切换到「" + apis.get(next).name + "」");
                loadHome();
                break;
            }
        }
    }

    private void resetApiState() {
        folderStack.clear();
        // v4.3: switching interface while a home load is in flight used
        // to stick forever (homeInFlight swallowed the new load and the
        // old callback applied the previous site). Invalidate it.
        homeGen++;
        loadGen++;
        homeInFlight = false;
        hidePrepBar();
        rows.clear();
        homeLoaded = false;
        categories = new ArrayList<>();
        resolvedBase = "";
        initialPage = null;
        prefetchedCat.clear();
        lastLoadError = "";
        railIdx = 0; rowIdx = 0; colIdx = 0;
    }

    private void prefetchAround() {
        Cms.Vod v = focusedVod();
        if (v != null) posters.prefetch(v.pic);
        if (rowIdx < rows.size()) {
            List<Cms.Vod> vods = rows.get(rowIdx).vods;
            for (int i = Math.max(0, colIdx - 2);
                    i < Math.min(vods.size(), colIdx + 6); i++)
                if (i != colIdx) posters.prefetch(vods.get(i).pic); // v8.11 wider neighbour prefetch
        }
        if (!rows.isEmpty() && !rows.get(0).vods.isEmpty())
            posters.prefetch(rows.get(0).vods.get(
                    Math.min(heroCycleIdx, rows.get(0).vods.size() - 1)).pic);
    }

    private void roundClip(View v, float radiusDp) {
        v.setClipToOutline(true);
        final int r = dp(radiusDp);
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
    }

    /** Screen width in dp (TV: 960 at both 1080p and 720p density). */
    private int screenWidthDp() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return Math.round(dm.widthPixels / dm.density);
    }

    private int posterCardWidthDp() {
        return UiLayout.posterCardWidthDp(screenWidthDp(), true);
    }

    private View posterCard(Cms.Vod v, boolean large) {
        return posterCard(v, large, posterCardWidthDp());
    }

    private View posterCard(Cms.Vod v, boolean large, int cardW) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(3), dp(3), dp(3), dp(4));
        FrameLayout posterWrap = new FrameLayout(this);
        posterWrap.setBackground(bg(0xFF1B2A44, 14));
        roundClip(posterWrap, 14);
        // v3.0 placeholder: title initial shows until cover lands
        String nm = v.name == null ? "" : v.name.trim();
        TextView initial = tv(nm.isEmpty() ? "影"
                : nm.substring(0, 1) + "\n" + nm, 20, 0xFF7FA8D8, true);
        initial.setGravity(Gravity.CENTER);
        initial.setPadding(dp(10), dp(10), dp(10), dp(10));
        posterWrap.addView(initial, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(large ? UiLayout.posterImageHeightDp(cardW) : 170)));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(null); // v8.6 placeholder must show through
        posterWrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(large ? UiLayout.posterImageHeightDp(cardW) : 170)));
        String coverFallback = doubanArtCache.get(v.name + "|" + v.year);
        if (coverFallback == null || coverFallback.isEmpty())
            coverFallback = tmdbArtCache.get(v.name + "|" + v.year);
        posters.load(iv, v.pic,
                coverFallback == null ? "" : coverFallback);
        // v3.6 light fade overlay for unselected posters (paintRows)
        View dimOverlay = new View(this);
        dimOverlay.setBackgroundColor(0xFFFFFFFF);
        dimOverlay.setAlpha(0f);
        posterWrap.addView(dimOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(large ? UiLayout.posterImageHeightDp(cardW) : 170)));
        if (!v.remarks.isEmpty()) {
            TextView badge = tv(v.remarks, 12, 0xFFFFFFFF, true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(bg(0xB3060D1A, 9));
            badge.setTextColor(0xFFFFC98A);
            badge.setSingleLine(true);
            badge.setEllipsize(TextUtils.TruncateAt.END);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.gravity = Gravity.BOTTOM | Gravity.END;
            bp.setMargins(dp(6), dp(6), dp(6), dp(6));
            posterWrap.addView(badge, bp);
        }
        if (!v.score.isEmpty() && !"0".equals(v.score) && !"0.0".equals(v.score)) {
            TextView score = tv(v.score, 13, 0xFFFFC98A, true);
            score.setPadding(dp(8), dp(3), dp(8), dp(3));
            score.setBackground(bg(0xB3060D1A, 8));
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.gravity = Gravity.TOP | Gravity.START;
            sp.setMargins(dp(6), dp(6), dp(6), dp(6));
            posterWrap.addView(score, sp);
        }
        card.addView(posterWrap);
        TextView name = tv(v.name, large ? 16 : 15, 0xFFFFFFFF, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setShadowLayer(3f, 0, 1f, 0xCC000000);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(8);
        card.addView(name, np);
        card.setTag(new View[]{iv, dimOverlay, name}); // v3.6 dim parts
        if (!large) {
            TextView metaTv = tv(joinMeta(v.year, v.area, v.typeName), 13, 0xFF9FB6D8, false);
            metaTv.setSingleLine(true);
            metaTv.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(metaTv);
        }
        return card;
    }

    private String joinMeta(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(p);
        }
        return sb.toString();
    }

    /** v8.4 top bar chips: idle border darker than clock chip
     *  (near-black blue stroke on dark glass); focused = blue. */
    private void paintTopBar() {
        for (int i = 0; i < topViews.size(); i++) {
            LinearLayout chip = (LinearLayout) topViews.get(i);
            boolean sel = focusZone == 6 && i == topIdx;
            if (sel) {
                chip.setBackground(Glass.rowFocused(this, 16));
            } else {
                GradientDrawable g = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{0x8C16283F, 0x8C0B1626});
                g.setCornerRadius(dp(16));
                g.setStroke(Math.max(2, dp(1.5f)), 0xE6040A14);
                chip.setBackground(g);
            }
            chip.setScaleX(sel ? 1.06f : 1f);
            chip.setScaleY(sel ? 1.06f : 1f);
            if (chip.getChildCount() > 0
                    && chip.getChildAt(0) instanceof RailIconView)
                ((RailIconView) chip.getChildAt(0)).setIcon(
                        RailIconView.kindFor(TOP_ENTRIES[i][1],
                                TOP_ENTRIES[i][0]),
                        sel ? 0xFFFFFFFF : 0xFFB9CBE4);
            if (chip.getChildCount() > 1
                    && chip.getChildAt(1) instanceof TextView) {
                TextView t = (TextView) chip.getChildAt(1);
                String label = TOP_ENTRIES[i][0];
                if ("@settings".equals(TOP_ENTRIES[i][1]) && hasUpdate())
                    label = "设置 ●";
                t.setText(label);
                t.setTextColor(sel ? 0xFFFFFFFF : 0xFFDCE9FA);
                t.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    /** v8.9 poster LEFT/RIGHT: rows + hero only. */
    private void paintHomeLight() {
        paintRows();
        updateHero();
    }

    private void paintHome() {
        paintTopBar();
        setRailCollapsed(focusZone != 0);
        paintRailFade();
        paintRail();
        paintRows();
        updateHero();
    }

    /** v3.7 posters ALWAYS full color (v3.6 fading reverted).
     *  Instead the rail fades light/translucent when focus is on
     *  content (poster row covers it), normal when rail focused. */
    private void paintCardDim(View card, boolean sel) {
        Object tag = card.getTag();
        if (!(tag instanceof View[])) return;
        View[] parts = (View[]) tag;
        ImageView iv = (ImageView) parts[0];
        iv.setColorFilter(null);
        iv.animate().cancel(); iv.setAlpha(UiLayout.POSTER_FULL_ALPHA);
        parts[1].animate().cancel(); parts[1].setAlpha(0f);
        parts[2].animate().cancel(); parts[2].setAlpha(1f);
    }

    private boolean railFaded = false;
    private void paintRailFade() {
        boolean fade = focusZone != 0;
        if (railWrap == null || fade == railFaded) return;
        railFaded = fade;
        railWrap.animate().alpha(fade ? UiLayout.RAIL_FADE_ALPHA : 1f)
                .setDuration(UiLayout.RAIL_FADE_MS).start();
    }

    private void paintRows() {
        paintEmptyButtons();
        if (!recordsMode.isEmpty()) {
            // v3.5 grid: gentle scale focus, no wave, vertical scroll
            for (int ri = 0; ri < rowCardViews.size(); ri++) {
                List<View> cards = rowCardViews.get(ri);
                for (int ci = 0; ci < cards.size(); ci++) {
                    View c = cards.get(ci);
                    boolean sel = ri == rowIdx && ci == colIdx;
                    c.setBackground(sel && focusZone == 2
                            ? Glass.posterFocus(this, 16) : null);
                    float ts = sel && focusZone == 2 ? 1.06f : 1f;
                    paintCardDim(c, sel);
                    c.animate().scaleX(ts).scaleY(ts)
                            .translationY(0f).setDuration(180).start();
                    c.setTranslationZ(sel && focusZone == 2 ? dp(14) : 0);
                }
            }
            if (focusZone == 2 && rowIdx < rowBoxes.size()) {
                View rowBox = rowBoxes.get(rowIdx);
                rowsScroll.post(() -> rowsScroll.smoothScrollTo(0,
                        Math.max(0, rowBox.getTop() - dp(16))));
            }
            return;
        }
        // v2.5 lazy-append next chunk before focus reaches rendered end
        if (!rows.isEmpty() && !rowCardViews.isEmpty()) {
            int rendered = rowCardViews.get(0).size();
            if (colIdx >= rendered - 6 && rendered < rows.get(0).vods.size())
                appendRowCards(rows.get(0), rendered);
        }
        for (int ri = 0; ri < rowCardViews.size(); ri++) {
            List<View> cards = rowCardViews.get(ri);
            // v8.9 only repaint the visible window per keypress
            // (was: every card in the row, animators + drawables)
            int lo = ri == rowIdx ? Math.max(0, colIdx - 9) : 0;
            int hi = ri == rowIdx
                    ? Math.min(cards.size(), colIdx + 10) : cards.size();
            for (int ci = lo; ci < hi; ci++) {
                View c = cards.get(ci);
                boolean sel = ri == rowIdx && ci == colIdx;
                paintCardDim(c, sel);
                c.setBackground(sel && focusZone == 2
                        ? Glass.posterFocus(this, 16) : null);
                // v2.6 proper wave: selected rises -36 fully visible,
                // neighbours -18/-8 by distance, rest 0. Nobody
                // shrinks or sinks. NEVER bringToFront() here: in a
                // LinearLayout it reorders children and the selected
                // card jumps to the END of the row (the v2.5 bug).
                // Z-order via translationZ only.
                int dist = focusZone == 2 ? ci - colIdx : 99;
                float targetY = dp(UiLayout.waveOffsetDp(dist));
                float targetS = sel && focusZone == 2
                        ? UiLayout.WAVE_SCALE : 1f;
                if (Math.abs(dist) > 6) {
                    c.animate().cancel();
                    c.setTranslationY(targetY);
                    c.setScaleX(targetS); c.setScaleY(targetS);
                } else {
                    c.animate().translationY(targetY)
                            .scaleX(targetS).scaleY(targetS)
                            .setDuration(UiLayout.WAVE_MS).start();
                }
                c.setTranslationZ(sel && focusZone == 2 ? dp(14) : 0);
            }
        }
        if (focusZone == 2 && rowIdx < rowCardViews.size()
                && colIdx < rowCardViews.get(rowIdx).size()) {
            View c = rowCardViews.get(rowIdx).get(colIdx);
            HorizontalScrollView hs = rowScrolls.get(rowIdx);
            hs.post(() -> {
                int margin = dp(40);
                int cur = hs.getScrollX(), vw = hs.getWidth();
                int left = c.getLeft(), right = c.getRight();
                int target = cur;
                if (left - margin < cur) target = left - margin;
                else if (right + margin > cur + vw)
                    target = right + margin - vw;
                int max = Math.max(0, rowBoxes.get(rowIdx).getWidth() - vw);
                hs.smoothScrollTo(Math.max(0, Math.min(max, target)), 0);
            });
            View rowBox = rowBoxes.get(rowIdx);
            rowsScroll.post(() -> {
                int top = ((View) rowBox.getParent()).getTop();
                rowsScroll.smoothScrollTo(0, Math.max(0, top - dp(46)));
            });
        }
    }

    /** Append newly loaded cards to the existing row (no rebuild/flicker). */
    private boolean appendRowCards(Row r, int from) {
        if (rowBoxes.isEmpty() || rowCardViews.isEmpty()) return false;
        LinearLayout rowBox = (LinearLayout) rowBoxes.get(0);
        List<View> cards = rowCardViews.get(0);
        for (int ci = from; ci < Math.min(r.vods.size(), from + 28); ci++) {
            View card = posterCard(r.vods.get(ci), true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(posterCardWidthDp()),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            rowBox.addView(card, lp);
            cards.add(card);
        }
        return true;
    }

    private void maybeLoadMoreRow() {
        if (rowIdx >= rows.size() || rowsLoading) return;
        Row r = rows.get(rowIdx);
        String type = railTypeIds.get(railIdx);
        if (type.startsWith("@") && !type.startsWith("@bucket:")
                && !type.startsWith("@type:")) return;
        if (!r.hasMore || colIdx < r.vods.size() - 4) return;
        Store.Api api = currentApi();
        if (api == null) return;
        rowsLoading = true;
        int gen = loadGen;
        int nextPage = r.page + 1;
        String pref = resolvedBase;
        homeStatus.setText("正在加载第 " + nextPage + " 页…");
        bgRun(() -> {
            Cms.Page p = SpiderEngine.get(this).category(
                    api, r.typeId, nextPage,
                    SpiderEngine.CALL_TIMEOUT_MS).page;
            final String usedBase = "";
            main.post(() -> {
                rowsLoading = false;
                if (gen != loadGen) return;
                if (!usedBase.isEmpty()) {
                    resolvedBase = usedBase;
                    store.rememberResolved(api.url, usedBase);
                }
                if (p.list.isEmpty()) {
                    r.hasMore = false;
                    homeStatus.setText("已经到底了 · 共 " + r.vods.size() + " 部");
                    return;
                }
                r.page = nextPage;
                r.pageCount = Math.max(nextPage, p.pageCount);
                r.hasMore = nextPage < r.pageCount || p.list.size() >= 10;
                int from = r.vods.size();
                r.vods.addAll(p.list);
                contentCache.put(ContentCache.categoryKey(
                        api.url, r.typeId, nextPage), p);
                homeStatus.setText(r.title + " · 已加载 " + r.vods.size() + " 部");
                if (!appendRowCards(r, from)) renderRows();
                paintHome();
            });
        });
    }

    private String friendly(Exception e) {
        String m = e == null ? "" : String.valueOf(e.getMessage());
        if (m.contains("HTTP")) return m;
        if (m.toLowerCase().contains("timeout")) return "连接超时";
        if (m.toLowerCase().contains("unable to resolve")) return "域名解析失败";
        return m.isEmpty() ? "网络错误" : m;
    }

    private void toast(String msg) {
        toastView.setText(msg);
        toastView.setVisibility(View.VISIBLE);
        main.removeCallbacksAndMessages("toast");
        main.postDelayed(() -> toastView.setVisibility(View.GONE), 2600);
    }

    // ---------- DETAIL ----------
    private void showScreen(Screen s) {
        screen = s;
        homeView.setVisibility(s == Screen.HOME ? View.VISIBLE : View.GONE);
        searchView.setVisibility(s == Screen.SEARCH ? View.VISIBLE : View.GONE);
        settingsView.setVisibility(s == Screen.SETTINGS ? View.VISIBLE : View.GONE);
    }



















    // v8.0 click poster -> base detail/play (VideoActivity), spider
    // action items （配置中心） -> base action, folders -> enter folder.
    private void openDetail(Cms.Vod v) { openDetail(v, false); }

    private void openDetail(Cms.Vod v, boolean autoPlay) {
        if (v == null) return;
        // v8.4: no idle showcase while detail is open / on return
        main.removeCallbacks(idleShow);
        main.removeCallbacks(idleRotate);
        Store.Api api = currentApi();
        String siteKey = v.siteKey == null || v.siteKey.isEmpty()
                ? (api == null ? "" : api.siteKey) : v.siteKey;
        if (v.action != null && !v.action.isEmpty()) {
            toast("正在打开「" + v.name + "」…");
            final Store.Api target = api;
            bgRun(() -> {
                String out = SpiderEngine.get(this).action(
                        target, v.action, SpiderEngine.CALL_TIMEOUT_MS);
                main.post(() -> {
                    if (out != null && !out.trim().isEmpty()
                            && out.length() < 120
                            && !out.trim().startsWith("{"))
                        toast(out.trim());
                });
            });
            return;
        }
        if ("folder".equals(v.tag)) {
            openFolder(v, api);
            return;
        }
        // v8.1 click drama -> playback page directly (no search/collect)
        if (v.id == null || v.id.isEmpty()) {
            toast("这部剧没有可打开的标识，换一部试试");
            return;
        }
        toast("正在打开「" + v.name + "」…");
        Gateway.openVod(this, v, siteKey);
    }

    /** v8.0 folder （网盘目录等）: load sub-category into the row. */
    private void openFolder(Cms.Vod folder, Store.Api api) {
        if (api == null) return;
        toast("正在打开「" + folder.name + "」…");
        int gen = ++loadGen;
        bgRun(() -> {
            SpiderEngine.Result r = SpiderEngine.get(this).category(
                    api, folder.id, 1, SpiderEngine.CALL_TIMEOUT_MS);
            main.post(() -> {
                if (gen != loadGen) return;
                if (r.page.list.isEmpty()) {
                    toast("这个文件夹是空的"
                            + (r.error.isEmpty() ? "" : "：" + r.error));
                    return;
                }
                if (!rows.isEmpty()) {
                    Row cur = rows.get(0);
                    Row saved = new Row();
                    saved.title = cur.title;
                    saved.typeId = cur.typeId;
                    saved.page = cur.page;
                    saved.pageCount = cur.pageCount;
                    saved.hasMore = cur.hasMore;
                    saved.vods.addAll(cur.vods);
                    folderStack.push(saved);
                }
                rows.clear();
                rows.add(rowFrom(folder.name, folder.id, r.page));
                rowIdx = 0; colIdx = 0; heroCycleIdx = 0;
                focusZone = 2;
                renderRows();
                updateHero();
                homeStatus.setText(folder.name + " · 共 "
                        + rows.get(0).vods.size()
                        + " 部 · 返回键回上一级");
                paintHome();
            });
        });
    }

    private boolean popFolder() {
        if (folderStack.isEmpty()) return false;
        Row saved = folderStack.pop();
        rows.clear();
        rows.add(saved);
        rowIdx = 0; colIdx = 0; heroCycleIdx = 0;
        focusZone = 2;
        renderRows();
        updateHero();
        paintHome();
        return true;
    }

    private void showRecords(String key, String title) {
        // v8.0 history/favorites from the base database
        recordsMode = key;
        recordsTitle = title;
        folderStack.clear();
        List<Cms.Vod> recs = "favorites".equals(key)
                ? Gateway.keepVods() : Gateway.historyVods();
        rows.clear();
        for (int i = 0; i < recs.size(); i += UiLayout.GRID_COLS) {
            Row r = new Row();
            r.title = title;
            for (int j = i; j < Math.min(recs.size(), i + UiLayout.GRID_COLS); j++)
                r.vods.add(recs.get(j));
            rows.add(r);
        }
        rowIdx = 0; colIdx = 0; heroCycleIdx = 0;
        focusZone = rows.isEmpty() ? 3 : 2;
        emptyBtnIdx = 0;
        homeStatus.setText(title + " · 共 " + recs.size()
                + " 部 · 上下左右选剧，长按确认键删除记录");
        renderRows();
        paintHome();
        showScreen(Screen.HOME);
    }

    // ---------- idle fullscreen poster showcase (v2.0) ----------
    private void buildIdleShowcase() {
        idleView = new FrameLayout(this);
        idleView.setBackgroundColor(0xFF05080F);
        // v8.6 BackdropView: landscape full-bleed, portrait =
        // blurred fill + centered COMPLETE poster (was CENTER_CROP
        // giant torso, complete-poster layer was always GONE).
        idleBlur = new BackdropView(this);
        idleBlur.setCenterPortrait(true);
        idleBlur.setAlpha(0.5f);
        idleView.addView(idleBlur, match());
        idleBlurNext = new BackdropView(this);
        idleBlurNext.setCenterPortrait(true);
        idleBlurNext.setAlpha(0f);
        idleView.addView(idleBlurNext, match());
        // v8.6 frameless clock top-right: text + shadow only
        idleClockView = tv("", 20, 0xFFFFFFFF, true);
        idleClockView.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
        idleClockView.setSingleLine(true);
        idleClockView.setEllipsize(null);
        idleClockView.setBackground(null);
        idleClockView.setShadowLayer(8f, 0, 2f, 0xE6000000);
        idleClockView.setPadding(dp(12), dp(6), dp(12), dp(6));
        FrameLayout.LayoutParams idleClockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        idleClockLp.gravity = Gravity.TOP | Gravity.END;
        idleClockLp.setMargins(0, dp(18), dp(28), 0);
        idleView.addView(idleClockView, idleClockLp);
        updateClock();
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        // v3.6 idle title logo art (same as hero), text fallback
        idleLogo = new ImageView(this);
        idleLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        idleLogo.setAdjustViewBounds(true);
        idleLogo.setVisibility(View.GONE);
        LinearLayout.LayoutParams idleLogoLp = new LinearLayout.LayoutParams(
                dp(460), dp(88)); // v3.7 idle logo enlarged
        idleLogoLp.gravity = Gravity.CENTER_HORIZONTAL;
        text.addView(idleLogo, idleLogoLp);
        idleTitle = tv("", 40, 0xFFFFE9C4, true);
        idleTitle.setTypeface(artFont()); // v8.6 art-font fallback
        idleTitle.getPaint().setFakeBoldText(true);
        idleTitle.setLetterSpacing(0.05f);
        idleTitle.setShadowLayer(7f, 0, 2f, 0xDD000000);
        idleTitle.setSingleLine(true);
        idleTitle.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(idleTitle);
        LinearLayout idleMetaRow = new LinearLayout(this);
        idleMetaRow.setOrientation(LinearLayout.HORIZONTAL);
        idleMetaRow.setGravity(Gravity.CENTER);
        idleMetaRow.setPadding(dp(60), dp(8), dp(60), 0);
        idleMeta = tv("", 16, 0xFFDCE9FA, false);
        idleMeta.setGravity(Gravity.CENTER);
        idleMeta.setSingleLine(true);
        idleMeta.setEllipsize(TextUtils.TruncateAt.END);
        idleMetaRow.addView(idleMeta);
        // v3.7 idle rating as MOVIE DB / 豆瓣 badge icon chip
        idleRating = tv("", 12, 0xFFFFFFFF, true);
        idleRating.setGravity(Gravity.CENTER);
        idleRating.setPadding(dp(9), dp(3), dp(9), dp(3));
        idleRating.setBackground(bg(0xE601B4E4, 5));
        idleRating.setVisibility(View.GONE);
        LinearLayout.LayoutParams idleRateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        idleRateLp.leftMargin = dp(10);
        idleMetaRow.addView(idleRating, idleRateLp);
        text.addView(idleMetaRow);
        idleSynopsis = tv("", 15, 0xFFDCE9FA, false); // v3.2 one line
        idleSynopsis.setGravity(Gravity.CENTER);
        idleSynopsis.setSingleLine(true);
        idleSynopsis.setEllipsize(TextUtils.TruncateAt.END);
        idleSynopsis.setShadowLayer(5f, 0, 1f, 0xDD000000);
        idleSynopsis.setPadding(dp(80), dp(6), dp(80), 0);
        text.addView(idleSynopsis);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.setMargins(dp(60), 0, dp(60), dp(30));
        idleView.addView(text, tp);
        idleView.setVisibility(View.GONE);
    }

    private void resetIdleTimer() {
        lastKeyAt = System.currentTimeMillis();
        main.removeCallbacks(idleShow);
        main.postDelayed(idleShow, UiLayout.IDLE_SHOWCASE_MS);
    }

    private void showIdleShowcase() {
        if (idleShowing || cardOpen || kbOpen || sitePickerOpen) return;
        long idleFor = System.currentTimeMillis() - lastKeyAt;
        if (lastKeyAt == 0 || idleFor < UiLayout.IDLE_SHOWCASE_MS) {
            // never early: re-arm for the remainder
            main.removeCallbacks(idleShow);
            main.postDelayed(idleShow,
                    Math.max(200, UiLayout.IDLE_SHOWCASE_MS - idleFor));
            return;
        }
        if (splashView != null
                && splashView.getVisibility() == View.VISIBLE) return;
        Cms.Vod v = null;
        if (screen == Screen.HOME && focusZone == 2) v = focusedVod();
        if (v == null || v.pic.isEmpty()) return;
        try {
        idleShowing = true;
        idleIdx = (screen == Screen.HOME)
                ? (!recordsMode.isEmpty()
                        ? rowIdx * UiLayout.GRID_COLS + colIdx : colIdx) : 0;
        applyIdleVod(v);
        main.removeCallbacks(idleRotate);
        main.postDelayed(idleRotate, UiLayout.IDLE_ROTATE_MS);
        idleView.setAlpha(0f);
        idleView.setVisibility(View.VISIBLE);
        idleView.animate().alpha(1f).setDuration(1400)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
        // v8.5 boss: no zoom/scale in idle carousel (scale jump
        // on layer promotion flashed). Smooth crossfade only.
        idleBlur.animate().cancel();
        idleBlur.setScaleX(1f); idleBlur.setScaleY(1f);
        idleBlurNext.animate().cancel();
        idleBlurNext.setScaleX(1f); idleBlurNext.setScaleY(1f);
        } catch (Throwable t) {
            idleShowing = false;
            idleView.setVisibility(View.GONE);
        }
    }

    /** v3.7 idle atomic: backdrop+logo/title+meta+synopsis are
     *  always the SAME title; swap together only when the next
     *  backdrop bitmap is ready. No portrait poster overlay. */
    private String idlePendingKey = "";
    private String idleWantUrl(Cms.Vod v) {
        String key = v.name + "|" + v.year;
        String tmdb = tmdbArtCache.get(key);
        String douban = doubanArtCache.get(key);
        return TmdbArt.shrinkBackdrop(!v.backdrop.isEmpty() ? v.backdrop
                : tmdb != null && !tmdb.isEmpty() ? tmdb
                : douban != null && !douban.isEmpty() ? douban : v.pic);
    }
    private void applyIdleVod(Cms.Vod v) {
        String want = idleWantUrl(v);
        Bitmap cached = want.isEmpty() ? null : backdropBmpCache.get(want);
        if (cached != null && !cached.isRecycled()) {
            idlePendingKey = "";
            if (idleShowing && !idleCurKey.isEmpty()
                    && !(v.name + "|" + v.year).equals(idleCurKey)) {
                crossfadeIdle(v, cached); // v8.2 animated swap
                return;
            }
            applyIdleText(v);
            idleBlur.setAlpha(1f);
            idleBlur.setBitmap(cached);
        } else if (!want.isEmpty()) {
            // keep showing previous title whole until next is ready;
            // first show (no previous) sets text now.
            boolean first = idleCurKey.isEmpty();
            if (first) applyIdleText(v);
            idlePendingKey = v.name + "|" + v.year;
            final String wurl = want;
            final String pkey = idlePendingKey;
            posters.loadHero(want, true, bmp -> {
                cacheBackdropBmp(wurl, bmp);
                if (!idleShowing || !pkey.equals(idlePendingKey)) return;
                idlePendingKey = "";
                crossfadeIdle(v, bmp); // text+art swap together
            });
        } else {
            applyIdleText(v);
        }
        // v3.8 idle rotation uses cached art only: no TMDB/Douban
        // network while the showcase is up (upload audit).
    }

    /** v3.5 idle rotates every 10s with a smooth crossfade:
     *  next backdrop fades in OVER the current one, never a dip
     *  to dark / flash. Text updates as the fade starts. */
    /** v4.6 manual idle switch (LEFT/RIGHT) alongside auto
     *  rotation: step through titles (wrap), swap atomically via
     *  applyIdleVod, and re-arm the auto-rotate timer so the next
     *  automatic switch is a full interval later. */
    private void stepIdleShowcase(int delta) {
        try {
            java.util.List<Cms.Vod> vods = idleVods();
            if (vods.size() > 1) {
                idleIdx = UiLayout.idleStepIndex(idleIdx, delta,
                        vods.size());
                applyIdleVod(vods.get(idleIdx));
            }
        } catch (Throwable ignored) {}
        main.removeCallbacks(idleRotate);
        main.postDelayed(idleRotate, UiLayout.IDLE_ROTATE_MS);
    }

    private void rotateIdleShowcase() {
        if (!idleShowing) return;
        try {
            java.util.List<Cms.Vod> vods = idleVods();
            if (vods.size() > 1) {
                // v3.8 cached-only rotation: advance to the next title
                // whose backdrop is already on disk/memory; if none,
                // stay on the current poster (zero network).
                for (int step = 1; step <= vods.size(); step++) {
                    int cand = (idleIdx + step) % vods.size();
                    String want = idleWantUrl(vods.get(cand));
                    if (!want.isEmpty()
                            && (backdropBmpCache.containsKey(want)
                                || posters.isDiskCached(want))) {
                        idleIdx = cand;
                        applyIdleVod(vods.get(idleIdx));
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        main.postDelayed(idleRotate, UiLayout.IDLE_ROTATE_MS);
    }

    private java.util.List<Cms.Vod> idleVods() {
        if (!recordsMode.isEmpty()) {
            java.util.List<Cms.Vod> all = new ArrayList<>();
            for (Row r : rows) all.addAll(r.vods);
            return all;
        }
        return rows.isEmpty() ? java.util.Collections.emptyList()
                : rows.get(Math.min(rowIdx, rows.size() - 1)).vods;
    }

    private Cms.Vod idleCurrentVod() {
        java.util.List<Cms.Vod> vods = idleVods();
        if (vods.isEmpty()) return null;
        return vods.get(Math.max(0, Math.min(idleIdx, vods.size() - 1)));
    }

    /** v3.6 idle logo syncs with backdrop rotation: logo bitmap
     *  (prefetched/cached) swaps in with the text, no plain-font
     *  lag mismatch; text title shows instantly until logo lands. */
    private void applyIdleLogo(String url, String key) {
        if (idleLogo == null) return;
        if (url == null || url.isEmpty()) {
            idleLogoUrl = "";
            idleLogo.setVisibility(View.GONE);
            idleLogo.setImageBitmap(null);
            idleTitle.setVisibility(View.VISIBLE);
            return;
        }
        if (url.equals(idleLogoUrl)
                && idleLogo.getVisibility() == View.VISIBLE) return;
        idleLogoUrl = url;
        Bitmap hit = posters.cachedBitmap(url, true);
        if (hit != null) {
            idleLogo.setImageBitmap(hit);
            idleLogo.setVisibility(View.VISIBLE);
            idleTitle.setVisibility(View.GONE);
            return;
        }
        idleTitle.setVisibility(View.VISIBLE);
        idleLogo.setVisibility(View.GONE);
        idleLogo.setImageBitmap(null);
        posters.loadBitmap(url, true, bmp -> {
            if (!idleShowing || !url.equals(idleLogoUrl)
                    || !key.equals(idleCurKey)) return;
            idleLogo.setImageBitmap(bmp);
            idleLogo.setVisibility(View.VISIBLE);
            idleTitle.setVisibility(View.GONE);
        });
    }

    private void applyIdleText(Cms.Vod v) {
        String k = v.name + "|" + v.year;
        if (!k.equals(idleCurKey)) { // clear old before new, instant
            idleLogoUrl = "";
            if (idleLogo != null) {
                idleLogo.animate().cancel();
                idleLogo.setVisibility(View.GONE);
                idleLogo.setImageBitmap(null);
                idleLogo.setAlpha(1f);
            }
            idleTitle.animate().cancel(); idleTitle.setAlpha(1f);
            idleTitle.setVisibility(View.VISIBLE);
            idleMeta.setText(""); idleSynopsis.setText("");
        }
        idleCurKey = k;
        idleTitle.setText(v.name);
        TmdbArt.Meta tm = tmdbMetaCache.get(idleCurKey);
        applyIdleLogo(tm != null ? tm.logo : "", idleCurKey);
        String tmdbRating = tm != null ? tm.rating : "";
        String doubanRating = doubanRatingCache.get(idleCurKey);
        boolean useDouban = tmdbRating.isEmpty()
                && doubanRating != null && !doubanRating.isEmpty();
        String badge = TmdbArt.ratingBadge(
                useDouban ? doubanRating : tmdbRating, !useDouban);
        if (idleRating != null) {
            idleRating.setText(badge);
            idleRating.setBackground(bg(useDouban ? 0xE6007A3D
                    : 0xE601B4E4, 5));
            idleRating.setVisibility(badge.isEmpty()
                    ? View.GONE : View.VISIBLE);
        }
        idleMeta.setText(joinMeta(v.year, v.area, v.typeName, v.remarks)
                + "   ·   左右切换 · 确认键播放 · 其他键返回");
        String syn = tm != null ? tm.overview : "";
        if (syn.isEmpty()) {
            String ds = doubanSummaryCache.get(idleCurKey);
            if (ds != null) syn = ds;
        }
        if (syn.isEmpty()) syn = v.content;
        idleSynopsis.setText(syn);
    }

    private void crossfadeIdle(Cms.Vod v, Bitmap bmp) {
        if (!idleShowing || bmp == null || bmp.isRecycled()) return;
        applyIdleText(v);
        // v8.2 title/meta fade+rise transition with backdrop
        idleTitle.animate().cancel();
        idleTitle.setTranslationY(0);
        idleTitle.setAlpha(0f);
        idleTitle.animate().alpha(1f)
                .setDuration(1100).setStartDelay(250).start();
        idleMeta.animate().cancel();
        idleMeta.setAlpha(0f);
        idleMeta.animate().alpha(1f).setDuration(1100)
                .setStartDelay(400).start();
        idleBlur.animate().cancel();
        idleBlur.setScaleX(1f); idleBlur.setScaleY(1f);
        idleBlur.setAlpha(1f);
        idleBlurNext.animate().cancel();
        idleBlurNext.setScaleX(1f); idleBlurNext.setScaleY(1f);
        idleBlurNext.setBitmap(bmp);
        idleBlurNext.setAlpha(0f);
        idleBlurNext.animate().alpha(1f).setDuration(1600)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> {
                    if (!idleShowing) return;
                    // promote next layer to front, reset the other
                    idleBlur.setBitmap(bmp);
                    idleBlur.setAlpha(1f);
                    idleBlurNext.setAlpha(0f);
                    idleBlurNext.setBitmap(null);
                }).start();
        // v3.8 no lookup during idle (cached only)
    }

    private void prefetchIdleNext(java.util.List<Cms.Vod> vods) {
        // v3.8 idle is cached-only: never fetch during showcase.
    }

    private void hideIdleShowcase() {
        idleShowing = false;
        idlePendingKey = ""; idleCurKey = "";
        main.removeCallbacks(idleRotate);
        try {
            idleView.animate().alpha(0f).setDuration(450)
                    .withEndAction(() -> {
                        idleView.setVisibility(View.GONE);
                        // release idle bitmaps; hero keeps its own
                        idleBlur.setBitmap(null); // shared bmp not recycled
                        idleBlurNext.animate().cancel();
                        idleBlurNext.setAlpha(0f);
                        idleBlurNext.setBitmap(null);
                    }).start();
            resetIdleTimer();
        } catch (Throwable ignored) {
            idleView.setVisibility(View.GONE);
        }
    }




















    // ---------- SEARCH ----------
    private void showSearch() {
        searchText = "";
        searchResults.clear();
        kbIdx = 0; searchGridIdx = 0; searchFocusGrid = false;
        renderSearch();
        showScreen(Screen.SEARCH);
    }

    private List<String> kbKeys() {
        List<String> keys = new ArrayList<>();
        for (String row : KB_ROWS) for (char c : row.toCharArray()) keys.add(String.valueOf(c));
        keys.add("空格"); keys.add("删除"); keys.add("清空"); keys.add("搜索");
        keys.add("扫码输入");
        return keys;
    }

    private void renderSearch() {
        searchView.removeAllViews();
        searchView.addView(header("搜索"));
        int safeX = dp(UiLayout.safeXDp(960));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(safeX, dp(6), safeX, dp(24));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(dp(18), dp(16), dp(18), dp(16));
        left.setBackground(Glass.panel(this, 20));
        TextView input = tv(searchText.isEmpty() ? "输入片名或拼音首字母…" : searchText,
                22, searchText.isEmpty() ? 0xFF7D93B5 : 0xFFFFFFFF, true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setBackground(bg(0xFF12203C, 14));
        left.addView(input);
        List<String> keys = kbKeys();
        int kbCols = 10;
        for (int row = 0; row * kbCols < keys.size(); row++) {
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            for (int col = 0; col < kbCols; col++) {
                int idx = row * kbCols + col;
                if (idx >= keys.size()) {
                    rowBox.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                TextView k = tv(keys.get(idx), keys.get(idx).length() > 1 ? 14 : 17,
                        0xFFFFFFFF, false);
                k.setGravity(Gravity.CENTER);
                k.setPadding(dp(4), dp(11), dp(4), dp(11));
                boolean sel = !searchFocusGrid && idx == kbIdx;
                k.setBackground(sel ? Glass.rowFocused(this, 12) : Glass.rowIdle(this, 12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(4), 0, dp(4), 0);
                rowBox.addView(k, lp);
            }
            left.addView(rowBox, rlp);
        }
        TextView hint = tv("确认键输入 · 搜索后按右键到结果 · 扫码输入可用手机打字",
                13, 0xFF9FB6D8, false);
        hint.setPadding(0, dp(14), 0, 0);
        left.addView(hint);
        body.addView(left, new LinearLayout.LayoutParams(dp(560),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rp.leftMargin = dp(18);
        TextView rt = tv(searchResults.isEmpty() ? "搜索结果" :
                "搜索结果 · 共 " + searchResults.size() + " 部", 17, 0xFFFFFFFF, true);
        rt.setPadding(dp(4), dp(2), dp(4), dp(8));
        right.addView(rt);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int cols = 3;
        for (int row = 0; row * cols < searchResults.size(); row++) {
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < cols; col++) {
                int idx = row * cols + col;
                if (idx >= searchResults.size()) {
                    rowBox.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                View card = posterCard(searchResults.get(idx), false);
                boolean sel = searchFocusGrid && idx == searchGridIdx;
                card.setBackground(sel ? Glass.rowFocused(this, 16) : Glass.rowIdle(this, 16));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                rowBox.addView(card, lp);
            }
            grid.addView(rowBox);
        }
        scroll.addView(grid);
        right.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(right, rp);
        searchView.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        updateClock();
    }

    private void doSearch() {
        Store.Api api = currentApi();
        if (api == null) { toast("请先添加接口"); return; }
        if (searchText.trim().isEmpty()) { toast("先输入片名"); return; }
        toast("正在搜索「" + searchText + "」…");
        int gen = ++loadGen;
        String kw = searchText.trim();
        String pref = resolvedBase;
        bgRun(() -> {
            List<Cms.Vod> found = SpiderEngine.get(this)
                    .search(api, kw, SpiderEngine.CALL_TIMEOUT_MS).page.list;
            // fallback: other sites, bounded 20 x 8s, first hit wins
            if (found.isEmpty()) {
                int tried = 0;
                for (Store.Api other : store.apis()) {
                    if (other.url.equals(api.url)) continue;
                    if (SpiderEngine.isPlaceholderSite(other.name)
                            || SpiderEngine.isConfigSite(other.name))
                        continue;
                    if (++tried > 20) break;
                    try {
                        List<Cms.Vod> f2 = SpiderEngine.get(this)
                                .search(other, kw, 8000).page.list;
                        if (!f2.isEmpty()) { found = f2; break; }
                    } catch (Throwable ignored) {}
                }
            }
            List<Cms.Vod> result = found;
            main.post(() -> {
                if (gen != loadGen) return;
                searchResults.clear();
                searchResults.addAll(result);
                searchGridIdx = 0;
                searchFocusGrid = !result.isEmpty();
                if (result.isEmpty()) toast("没搜到，换个关键词试试");
                renderSearch();
            });
        });
    }

    // ---------- SETTINGS / INTERFACES ----------
    private void showSettings() {
        setIdx = 0;
        renderSettings();
        showScreen(Screen.SETTINGS);
    }

    private void renderSettings() {
        settingsView.removeAllViews();
        settingsView.addView(header("设置"));
        int safeX = dp(UiLayout.safeXDp(960));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(safeX, dp(6), safeX, dp(24));

        Store.Api api = currentApi();
        List<Store.Api> apis = store.apis();
        setItems.clear();
        setItems.add("接口管理（当前：" + (api == null ? "无" : api.name)
                + "，共 " + apis.size() + " 个）");
        setItems.add("扫码添加接口（手机输入）");
        setItems.add("手动输入接口地址");
        setItems.add("接口诊断（测速/分类/报错，截图发我）");
        setItems.add("界面不透明度：" + store.opacityPct() + "%（确认键切换）");
        setItems.add("背景主题：" + Glass.themeName(store.bgTheme()) + "（确认键切换）");
        setItems.add("TMDB 横版海报（" + (store.tmdbKey().trim().isEmpty()
                ? "未设置，确认键扫码导入"
                : "已保存 " + TmdbArt.masked(store.tmdbKey())
                        + (tmdbStatus.isEmpty() ? " · 正在检测联网…" : " · " + tmdbStatus)
                        + "，确认键管理")
                + "）");
        probeTmdbStatus();
        setItems.add("播放设置（解码/倍速/弹幕/跳过片头）");
        setItems.add(hasUpdate() ? "检查更新 ● 有新版" : "检查更新（当前 v" + VERSION_NAME + "）");
        setItems.add("清除缓存（海报/记录保留收藏）");
        setItems.add("网络诊断（本软件上行/下行）");
        setItems.add("关于极简影视");

        settingsBox = new LinearLayout(this);
        settingsBox.setOrientation(LinearLayout.VERTICAL);
        settingsBox.setPadding(dp(14), dp(14), dp(14), dp(14));
        settingsBox.setBackground(Glass.panelLayer(this, 20, 1));
        setItemViews.clear();
        for (int i = 0; i < setItems.size(); i++) {
            TextView item = tv(setItems.get(i), 18, 0xFFFFFFFF, i == setIdx);
            item.setPadding(dp(20), dp(15), dp(20), dp(15));
            item.setSingleLine(true);
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setBackground(i == setIdx ? Glass.rowFocused(this, 16)
                    : Glass.rowIdle(this, 16));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            settingsBox.addView(item, lp);
            setItemViews.add(item);
        }
        // settings list scrolls: focus always visible, page never clipped
        settingsScroll = new ScrollView(this);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.addView(settingsBox);
        body.addView(settingsScroll, new LinearLayout.LayoutParams(dp(560),
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(22), dp(18), dp(22), dp(18));
        info.setBackground(Glass.panel(this, 20));
        TextView t = tv("接口说明", 20, 0xFFFFFFFF, true);
        info.addView(t);
        TextView d = tv("极简影视是播放壳子，本身不内置任何接口和内容。\n\n"
                + "添加你自己的接口后即可浏览分类、海报墙、搜索、选集播放。聚合配置地址（TVBox/CatVod 的 sites 配置）和苹果CMS/采集站接口都能直接添加，站点全部导入，接口管理里可切换。配置中心里扫码登录网盘后，网盘站点即可播放。爬虫站点兼容性因站而异，打不开就换一个。\n\n"
                + "接口地址形如：https://example.com/api.php/provide/vod/\n\n"
                + "扫码添加最方便：手机和电视连同一 Wi-Fi，扫码在手机上粘贴地址发送到电视。",
                15, 0xFFDCE9FA, false);
        d.setLineSpacing(dp(5), 1f);
        d.setPadding(0, dp(12), 0, 0);
        info.addView(d);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ip.leftMargin = dp(18);
        body.addView(info, ip);
        settingsView.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        updateClock();
    }



    private void settingsAction(int idx) {
switch (idx) {
case 0: showApiManager(); break;
case 1: showQrImport("api"); break;
case 2: showKeyboard("输入接口地址", "", text -> {
if (text.trim().isEmpty()) return;
addApi("我的接口", text.trim());
}); break;
case 3: diagnoseApis(); break;
case 4: {
int[] steps = {55, 70, 85, 100};
int cur = store.opacityPct(), next = steps[0];
for (int st: steps) if (st > cur) { next = st; break;}
store.setOpacityPct(next);
Glass.setOpacityPct(next);
renderSettings();
toast("界面不透明度 " + next + "%");
break;
}
case 5: {
int next = (store.bgTheme() + 1) % Glass.themeCount();
store.setBgTheme(next);
Glass.setTheme(next);
applyBackdrop();
renderSettings();
toast("背景主题：" + Glass.themeName(next));
break;
}
case 6: showTmdbKeyCard(); break;
case 7: HgSettingPlayerActivity.start(this); break;
case 8: checkUpdate(true); break;
case 9:
posters.clear();
contentCache.clear();
store.clearCachePrefs();
toast("缓存已清除");
break;
case 10: showNetworkDiag(); break;
case 11:
showCard("关于极简影视 v" + VERSION_NAME,
"极简影视是电视点播播放壳子，与极简直播同系列。\n\n"
+ "软件不内置任何接口和内容，频道与影片来自你添加的接口。\n"
+ "界面是我们自己的大海报界面，底层为成熟开源底座（GPL-3.0，许可证见 assets/GPL-NOTICE.txt）：聚合配置、爬虫站点、接口自带配置中心扫码、解析与播放都由底座负责，点海报直接进入播放页。\n\n"
+ "操作：方向键移动，确认键打开，返回键返回，首页连按两次返回键退出，长按确认键全站搜同名。"
+ crashAboutText(),
new String[]{"知道了"}, new Runnable[]{null});
break;
}
}

/** v8.0 open config-center site (transient, home unchanged). */
private void openConfigCenterSite() {
for (Store.Api a: store.apis()) {
if (SpiderEngine.isConfigSite(a.name)) {
overrideApi = a;
resetApiState();
toast("已打开「" + a.name + "」，选网盘扫码登录；"
+ "看片请到接口管理切回影视站点");
focusZone = 2;
showScreen(Screen.HOME);
loadHome();
return;
}
}
toast("当前接口没有配置中心站点，可到接口管理查看全部站点");
}

 /** v3.8 network diagnostics: this app's own uid traffic since
     *  boot (TrafficStats) + Fetcher request counters, so an upload
     *  alarm can be checked against the app itself. Upload during
     *  browsing is mostly TCP ACKs for image/meta downloads; the
     *  spider interface itself may also upload (网盘/P2P sites). */
    private void showNetworkDiag() {
        int uid = android.os.Process.myUid();
        long tx = TrafficStats.getUidTxBytes(uid);
        long rx = TrafficStats.getUidRxBytes(uid);
        String txS = tx < 0 ? "系统未提供" : UiLayout.formatBytes(tx);
        String rxS = rx < 0 ? "系统未提供" : UiLayout.formatBytes(rx);
        showCard("网络诊断",
                "本软件自开机累计：\n"
                + "上行（真上行）：" + txS + "\n"
                + "下行：" + rxS + "\n"
                + "本次打开请求数：" + Fetcher.requestCount()
                + " 次（下载约 " + UiLayout.formatBytes(Fetcher.rxBytes())
                + "）\n\n"
                + "说明：浏览时上行大多是下载海报/简介的确认包（ACK），"
                + "下载越快上行越高，属正常。v3.8 已减少预取、错峰请求、"
                + "静置全屏只用缓存。若静置不动上行仍持续几十 KB/s，"
                + "多半是接口爬虫站点自身在上传，换一个站点再看。",
                new String[]{"知道了"}, new Runnable[]{null});
    }

    private String crashAboutText() {
        String crash = readCrashFile();
        if (crash == null || crash.trim().isEmpty())
            return "\n\n最近崩溃：无";
        String[] lines = crash.trim().split("\n");
        StringBuilder sb = new StringBuilder("\n\n最近崩溃：\n");
        for (int i = 0; i < Math.min(lines.length, 8); i++)
            sb.append(lines[i]).append("\n");
        return sb.toString();
    }

    /** 接口管理 = site picker: every imported site selectable (D-pad list). */
    private void showApiManager() {
        List<Store.Api> apis = store.apis();
        if (apis.isEmpty()) {
            showCard("接口管理", "还没有接口。可以用扫码或手动输入添加你的接口。",
                    new String[]{"扫码添加", "手动输入", "取消"},
                    new Runnable[]{() -> showQrImport("api"),
                            () -> showKeyboard("输入接口地址", "",
                                    text -> addApi("我的接口", text.trim())), null});
            return;
        }
        sitePickApis.clear();
        sitePickApis.addAll(apis);
        sitePickIdx = Math.max(0, Math.min(store.currentApiIdx(),
                sitePickApis.size() - 1));

        cardLayer.removeAllViews();
        View scrim = new View(this);
        scrim.setBackgroundColor(0xD9050A14);
        cardLayer.addView(scrim, match());
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(30), dp(24), dp(30), dp(24));
        card.setBackground(Glass.opaqueCard(this, 24));
        card.addView(tv("接口管理 · 选择站点（共 " + apis.size() + " 个）",
                24, 0xFFFFFFFF, true));
        TextView hint = tv("上下键选择，确认键切换到该站点，返回键关闭",
                14, 0xFF9FB6D8, false);
        hint.setPadding(0, dp(6), 0, dp(10));
        card.addView(hint);
        sitePickScroll = new ScrollView(this);
        sitePickScroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sitePickViews.clear();
        for (int i = 0; i < sitePickApis.size(); i++) {
            Store.Api a = sitePickApis.get(i);
            String kind = a.type == 3 ? "爬虫" : a.type == 4 ? "远程" : "采集";
            TextView item = tv((i == store.currentApiIdx() ? "● " : "○ ")
                    + a.name + "  （" + kind + "）", 18, 0xFFFFFFFF, false);
            item.setPadding(dp(20), dp(13), dp(20), dp(13));
            item.setSingleLine(true);
            item.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            list.addView(item, lp);
            sitePickViews.add(item);
        }
        sitePickScroll.addView(list);
        card.addView(sitePickScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(720), dp(480));
        cp.gravity = Gravity.CENTER;
        cardLayer.addView(card, cp);
        cardLayer.setVisibility(View.VISIBLE);
        sitePickerOpen = true;
        paintSitePicker();
    }

    private void paintSitePicker() {
        for (int i = 0; i < sitePickViews.size(); i++) {
            TextView item = (TextView) sitePickViews.get(i);
            item.setBackground(i == sitePickIdx ? Glass.rowFocused(this, 16)
                    : Glass.rowIdle(this, 16));
            item.setTypeface(i == sitePickIdx
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (sitePickScroll != null && sitePickIdx < sitePickViews.size()) {
            View sel = sitePickViews.get(sitePickIdx);
            sitePickScroll.post(() -> {
                int top = sel.getTop();
                int bottom = sel.getBottom();
                int viewH = sitePickScroll.getHeight();
                int cur = sitePickScroll.getScrollY();
                if (top < cur + dp(8))
                    sitePickScroll.smoothScrollTo(0, Math.max(0, top - dp(10)));
                else if (bottom > cur + viewH - dp(8))
                    sitePickScroll.smoothScrollTo(0, bottom - viewH + dp(10));
            });
        }
    }

    private void closeSitePicker() {
        sitePickerOpen = false;
        cardLayer.setVisibility(View.GONE);
        cardLayer.removeAllViews();
    }





    private void sitePickerOk() {
if (sitePickIdx >= sitePickApis.size()) return;
Store.Api pick = sitePickApis.get(sitePickIdx);
overrideApi = null;
List<Store.Api> apis = store.apis();
for (int i = 0; i < apis.size(); i++) {
if (apis.get(i).url.equals(pick.url)) {
store.setCurrentApiIdx(i);
break;
}
}
closeSitePicker();
resetApiState();
toast("已切换到「" + pick.name + "」，正在加载…");
focusZone = 2;
showScreen(Screen.HOME);
loadHome();
}

private void sitePickerDelete() {
toast("站点来自接口配置，不能单独删除；换接口请扫码添加新配置");
}

















    /**
     * 接口诊断 v6.3: show last_player.txt IMMEDIATELY (that is what
     * the user screenshots), then probe sites async — current site
     * first, hard 5s per spider site (single homeContent), progress
     * x/N in the card, 取消诊断 button / BACK cancels. Pre-v6.3 this
     * probed every imported site with home() (multi-call, 15s each)
     * behind a toast, so with ~97 sites nothing appeared for ages.
     */
    private void addApi(String name, String url) {
String clean = url == null? "": url.trim();
if (clean.isEmpty() ||!clean.contains(".")) {
toast("接口地址看起来不对，请检查后重试");
return;
}
if (!clean.startsWith("http://") &&!clean.startsWith("https://")
&&!clean.startsWith("file:"))
clean = "https://" + clean;
toast("正在导入接口…");
Gateway.importConfig(clean,
new com.fongmi.android.tv.impl.Callback() {
@Override public void success() {
overrideApi = null;
resetApiState();
toast("接口导入成功，共 " + store.apis().size()
+ " 个站点，正在加载…");
showScreen(Screen.HOME);
loadHome();
}
@Override public void error(String msg) {
toast("接口导入失败"
+ (msg == null || msg.isEmpty()? "": "：" + msg)
+ "，请检查地址后重试");
}
});
}



    /** 接口诊断：current site first, 5s per site, progress + cancel. */
private void diagnoseApis() {
List<Store.Api> apis = store.apis();
if (apis.isEmpty()) { toast("还没有接口"); return; }
final int gen = ++diagGen;
Store.Api cur = currentApi();
List<Store.Api> ordered = new ArrayList<>();
if (cur != null) ordered.add(cur);
for (Store.Api a : apis) if (a != cur) ordered.add(a);
final int total = ordered.size();
final StringBuilder sb = new StringBuilder();
sb.append("当前接口：").append(Gateway.configUrl()).append("\n");
sb.append("共 ").append(total)
  .append(" 个站点，当前站点优先，每站最多 5 秒，可取消。\n");
sb.append("\n正在诊断接口 0/").append(total).append("…\n");
TextView body = tv(sb.toString(), 16, 0xFFDCE9FA, false);
body.setLineSpacing(dp(5), 1f);
showCardView("接口诊断", body,
        new String[]{"取消诊断", "知道了"},
        new Runnable[]{() -> { diagGen++; toast("已取消诊断"); },
                () -> { diagGen++; }});
Thread t = new Thread(() -> {
    int done = 0;
    for (Store.Api a : ordered) {
        if (gen != diagGen) return;
        StringBuilder line = new StringBuilder();
        try {
            SpiderEngine.Result sr = SpiderEngine.get(this)
                    .homeProbe(a, SpiderEngine.DIAG_TIMEOUT_MS);
            line.append("[").append(a.name).append("] ")
                .append(sr.hasContent() ? "可用" : "不可用")
                .append(" · 分类 ").append(sr.homeClasses)
                .append(" · 影片 ").append(sr.homeVideos);
            if (!sr.error.isEmpty())
                line.append(" · ").append(sr.error);
            line.append("\n");
        } catch (Throwable e) {
            line.append("[").append(a.name).append("] 失败 ")
                .append(e.getMessage() == null
                        ? e.getClass().getSimpleName()
                        : e.getMessage()).append("\n");
        }
        done++;
        final int d = done;
        final String text;
        synchronized (sb) {
            String curText = sb.toString();
            int pi = curText.lastIndexOf("\n正在诊断接口 ");
            if (pi >= 0) curText = curText.substring(0, pi + 1);
            sb.setLength(0);
            sb.append(curText).append(line);
            if (d < total)
                sb.append("正在诊断接口 ").append(d).append("/")
                  .append(total).append("…\n");
            else
                sb.append("\n诊断完成。把这一页截图发给我，就能判断是站点失效还是网络问题。");
            text = sb.toString();
        }
        main.post(() -> {
            if (gen == diagGen && cardOpen) body.setText(text);
        });
    }
}, "diag");
t.setDaemon(true);
t.start();
}

 // ---------- QR import / keyboard / cards ----------
    private void ensureImportServer() {
        if (importServer == null) {
            importServer = new ImportServer(new ImportServer.Callback() {
                @Override public void onImport(String name, String url, String note) {
                    main.post(() -> {
                        closeCard();
                        if ("search".equals(importMode)) {
                            searchText = url;
                            renderSearch();
                            doSearch();
                        } else {
                            addApi(name, url);
                        }
                    });
                }
                @Override public void onTmdbKey(String key) {
                    main.post(() -> { closeCard(); saveTmdbKey(key); });
                }
            });
        }
        importServer.start();
    }

    /** v3.5 settings shows whether TMDB is actually reachable. */
    private void probeTmdbStatus() {
        String key = TmdbArt.effectiveKey(store.tmdbKey());
        if (key.isEmpty()) { tmdbStatus = ""; return; }
        long now = System.currentTimeMillis();
        if (now - tmdbProbedAt < 60000) return;
        tmdbProbedAt = now;
        bgRun(() -> {
            int v = TmdbArt.probe(key);
            String label = v == 0 ? "联网正常"
                    : v == 1 ? "密钥无效" : "连不上 TMDB";
            main.post(() -> {
                if (!label.equals(tmdbStatus)) {
                    tmdbStatus = label;
                    if (screen == Screen.SETTINGS) renderSettings();
                }
            });
        });
    }

    /** v2.9 TMDB key management: QR import / manual / clear.
     *  Key stored only in TV local prefs, shown masked (last 4). */
    private void showTmdbKeyCard() {
        boolean has = !store.tmdbKey().trim().isEmpty();
        String body = has
                ? "当前 Key：" + TmdbArt.masked(store.tmdbKey())
                        + "\n\n横版大屏海报、评分和简介来自 TMDB。Key 只保存在电视本机。"
                : "还没设置 TMDB Key。\n\n设置后大屏海报换成横版剧照，评分简介自动补全；"
                        + "不设置则用主海报羽化背景。\nKey 只保存在电视本机，建议扫码导入，手机粘贴发送。";
        if (has) {
            showCard("TMDB 横版海报", body,
                    new String[]{"扫码重新导入", "手动输入", "清除 Key", "取消"},
                    new Runnable[]{() -> showQrImport("tmdb"),
                            this::showTmdbKeyboard,
                            () -> {
                                store.setTmdbKey("");
                                tmdbArtCache.clear();
                                tmdbMetaCache.clear();
                                lastBackdropUrl = null;
                                renderSettings();
                                toast("TMDB Key 已清除，恢复主海报背景");
                            }, null});
        } else {
            showCard("TMDB 横版海报", body,
                    new String[]{"扫码导入 Key", "手动输入", "取消"},
                    new Runnable[]{() -> showQrImport("tmdb"),
                            this::showTmdbKeyboard, null});
        }
    }

    private void showTmdbKeyboard() {
        showKeyboard("输入 TMDB API Key", "", text -> {
            if (!text.trim().isEmpty()) saveTmdbKey(text.trim());
        });
    }

    /** Validate then store locally; failure shows reason, not saved. */
    private void saveTmdbKey(String raw) {
        final String key = raw == null ? "" : raw.trim().replace(" ", "");
        if (key.isEmpty()) { toast("Key 为空，未保存"); return; }
        toast("正在验证 TMDB Key…");
        bgRun(() -> {
            String err = TmdbArt.validate(key);
            main.post(() -> {
                if (err.startsWith("INVALID|")) {
                    toast("TMDB Key 验证失败：" + err.substring(8));
                    return;
                }
                store.setTmdbKey(key);
                tmdbArtCache.clear();
                tmdbMetaCache.clear();
                tmdbStatus = ""; tmdbProbedAt = 0;
                lastBackdropUrl = null;
                renderSettings();
                // v3.2 network timeout no longer blocks saving
                toast(err.isEmpty()
                        ? "TMDB Key 验证成功，已保存（" + TmdbArt.masked(key) + "）"
                        : "验证未完成已保存（网络超时，联网后横版海报自动生效）");
            });
        });
    }












    private void showQrImport(String mode) {
        importMode = mode;
        ensureImportServer();
        String ip = ImportServer.lanIp();
        String url = ip == null ? null : "http://" + ip + ":" + ImportServer.PORT + "/"
                + ("tmdb".equals(mode) ? "?mode=tmdb" : "");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        if (url != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(qrBitmap(url, dp(300)));
            qr.setBackground(bg(0xFFFFFFFF, 16));
            qr.setPadding(dp(16), dp(16), dp(16), dp(16));
            col.addView(qr, new LinearLayout.LayoutParams(dp(332), dp(332)));
        }
        TextView tip = tv(url == null
                ? "没检测到局域网地址，请确认电视已连 Wi-Fi，或用手动输入。"
                : ("手机扫码" + ("search".equals(mode) ? "输入片名"
                        : "tmdb".equals(mode) ? "粘贴 TMDB Key" : "粘贴接口地址")
                        + "发送到电视\n" + url + "\n手机和电视要在同一个 Wi-Fi 下"
                        + ("tmdb".equals(mode) ? "\nKey 只保存在电视本机" : "")),
                16, 0xFFDCE9FA, false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(16), 0, 0);
        col.addView(tip);
        showCardView("search".equals(mode) ? "扫码输入片名"
                        : "tmdb".equals(mode) ? "扫码导入 TMDB Key" : "扫码添加接口", col,
                new String[]{"手动输入", "关闭"},
                new Runnable[]{() -> {
                    if ("search".equals(mode)) { closeCard(); }
                    else if ("tmdb".equals(mode)) showTmdbKeyboard();
                    else showKeyboard("输入接口地址", "",
                            text -> addApi("我的接口", text.trim()));
                }, null});
    }

    private Bitmap qrBitmap(String text, int sizePx) {
        QrCode qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setColor(0xFF0B1220);
        int border = 2;
        float cell = (float) sizePx / (qr.size + border * 2);
        for (int y = 0; y < qr.size; y++)
            for (int x = 0; x < qr.size; x++)
                if (qr.getModule(x, y))
                    canvas.drawRect((x + border) * cell, (y + border) * cell,
                            (x + border + 1) * cell, (y + border + 1) * cell, p);
        return bmp;
    }

    private void showKeyboard(String title, String initial,
                              TextCallback cb) {
        kbOpen = true;
        kbTitle = title;
        kbText = initial == null ? "" : initial;
        kbSel = 0;
        kbCallback = cb;
        renderKeyboard();
    }

    private List<String> kbAllKeys() {
        List<String> keys = new ArrayList<>();
        String rows = "abcdefghijklmnopqrstuvwxyz0123456789.:/-_?&=%";
        for (char c : rows.toCharArray()) keys.add(String.valueOf(c));
        keys.add("删除"); keys.add("清空"); keys.add("确定"); keys.add("取消");
        return keys;
    }

    private void renderKeyboard() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView input = tv(kbText.isEmpty() ? "用遥控器输入…" : kbText, 19,
                kbText.isEmpty() ? 0xFF7D93B5 : 0xFFFFFFFF, true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setBackground(bg(0xFF12203C, 14));
        input.setSingleLine(true);
        input.setEllipsize(TextUtils.TruncateAt.START);
        col.addView(input);
        List<String> keys = kbAllKeys();
        int cols = 12;
        for (int row = 0; row * cols < keys.size(); row++) {
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            for (int colI = 0; colI < cols; colI++) {
                int idx = row * cols + colI;
                if (idx >= keys.size()) {
                    rowBox.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                    continue;
                }
                TextView k = tv(keys.get(idx), keys.get(idx).length() > 1 ? 14 : 17,
                        0xFFFFFFFF, false);
                k.setGravity(Gravity.CENTER);
                k.setPadding(dp(4), dp(11), dp(4), dp(11));
                k.setBackground(idx == kbSel ? Glass.rowFocused(this, 12)
                        : Glass.rowIdle(this, 12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(4), 0, dp(4), 0);
                rowBox.addView(k, lp);
            }
            col.addView(rowBox, rlp);
        }
        showCardView(kbTitle, col, new String[0], new Runnable[0]);
        cardOpen = true; // keyboard handled before card buttons
    }

    private void kbPress() {
        List<String> keys = kbAllKeys();
        String k = keys.get(kbSel);
        switch (k) {
            case "删除":
                if (!kbText.isEmpty()) kbText = kbText.substring(0, kbText.length() - 1);
                break;
            case "清空": kbText = ""; break;
            case "确定": {
                String text = kbText;
                kbOpen = false;
                closeCard();
                if (kbCallback != null) kbCallback.onText(text);
                return;
            }
            case "取消":
                kbOpen = false;
                closeCard();
                return;
            default: kbText += k; break;
        }
        renderKeyboard();
    }

    private void showCard(String title, String body, String[] buttons, Runnable[] actions) {
        TextView tvBody = tv(body, 16, 0xFFDCE9FA, false);
        tvBody.setLineSpacing(dp(5), 1f);
        showCardView(title, tvBody, buttons, actions);
    }

    /** Center card: scrollable body, buttons pinned at bottom (never clipped). */
    private void showCardView(String title, View bodyView, String[] buttons, Runnable[] actions) {
        cardLayer.removeAllViews();
        View scrim = new View(this);
        scrim.setBackgroundColor(0xD9050A14);
        cardLayer.addView(scrim, match());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(30), dp(24), dp(30), dp(24));
        card.setBackground(Glass.opaqueCard(this, 24));
        TextView t = tv(title, 24, 0xFFFFFFFF, true);
        card.addView(t);
        ScrollView scroll = new ScrollView(this);
        cardScroll = scroll;
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(bodyView);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = dp(14);
        card.addView(scroll, slp);

        cardBtnViews.clear();
        cardBtnActions.clear();
        if (buttons.length > 0) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(18);
            for (int i = 0; i < buttons.length; i++) {
                TextView b = tv(buttons[i], 17, 0xFFFFFFFF, true);
                b.setGravity(Gravity.CENTER);
                b.setPadding(dp(26), dp(12), dp(26), dp(12));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bp.leftMargin = dp(12);
                row.addView(b, bp);
                cardBtnViews.add(b);
                cardBtnActions.add(actions != null && i < actions.length ? actions[i] : null);
            }
            card.addView(row, rlp);
        }
        cardBtnIdx = 0;
        paintCardButtons();
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(760), dp(470));
        cp.gravity = Gravity.CENTER;
        cardLayer.addView(card, cp);
        cardLayer.setVisibility(View.VISIBLE);
        cardOpen = true;
    }



    private void paintCardButtons() {
        for (int i = 0; i < cardBtnViews.size(); i++) {
            cardBtnViews.get(i).setBackground(i == cardBtnIdx
                    ? Glass.rowFocused(this, 24) : Glass.chipSelected(this, 24));
        }
    }

    private void closeCard() {
        cardOpen = false;
        kbOpen = false;
        cardLayer.setVisibility(View.GONE);
        cardLayer.removeAllViews();
    }

    // ---------- UPDATE ----------
    private boolean updateChecking = false;
    private void checkUpdate(boolean manual) {
        if (updateChecking) {
            if (manual) toast("正在检查更新，请稍候…");
            return;
        }
        long now = System.currentTimeMillis();
        if (!manual && now - store.lastUpdateCheck() < 6 * 3600_000L) {
            maybePopupUpdate();
            return;
        }
        store.setLastUpdateCheck(now);
        updateChecking = true;
        if (manual) toast("正在检查更新…");
        bgRun(() -> {
            try {
                UpdateChecker.Info info = UpdateChecker.fetchInfo();
                main.post(() -> {
                    updateChecking = false;
                    if (UpdateChecker.isNewer(info, VERSION_CODE)) {
                        pendingUpdate = info;
                        store.setKnownNewVersion(info.versionCode);
                        if (manual) showUpdateCard(info);
                        else maybePopupUpdate();
                        if (screen == Screen.HOME) loadHome();
                    } else {
                        store.setKnownNewVersion(0);
                        if (manual) toast("已是最新版 v" + VERSION_NAME);
                    }
                });
            } catch (Throwable e) {
                final String why = e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage();
                main.post(() -> {
                    updateChecking = false;
                    if (manual) toast("检查更新失败：" + why);
                });
            }
        });
    }

    private void maybePopupUpdate() {
        if (updatePopupShown || cardOpen) return;
        if (pendingUpdate != null && UpdateChecker.isNewer(pendingUpdate, VERSION_CODE)) {
            updatePopupShown = true;
            showUpdateCard(pendingUpdate);
        } else if (hasUpdate() && pendingUpdate == null) {
            // known from previous launch: fetch details then popup
            bgRun(() -> {
                try {
                    UpdateChecker.Info info = UpdateChecker.fetchInfo();
                    main.post(() -> {
                        pendingUpdate = info;
                        if (!updatePopupShown && !cardOpen
                                && UpdateChecker.isNewer(info, VERSION_CODE)) {
                            updatePopupShown = true;
                            showUpdateCard(info);
                        }
                    });
                } catch (Exception ignored) {}
            });
        }
    }

    private void showUpdateCard(UpdateChecker.Info info) {
        showCard("发现新版 v" + info.versionName,
                "当前 v" + VERSION_NAME + " → 新版 v" + info.versionName + "\n\n" + info.notes
                        + "\n\n下载后会校验文件，无误才打开系统安装器覆盖安装，接口和收藏都保留。",
                new String[]{"立即更新", "以后再说"},
                new Runnable[]{() -> downloadUpdate(info), null});
    }

    private boolean updateDownloading = false;
    /** v4.4 archive gate: package must be ours, vc from the APK. */
    private int archiveVersionCode(File apk) {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (pi == null || !getPackageName().equals(pi.packageName))
                return -1;
            return pi.versionCode;
        } catch (Throwable e) { return -1; }
    }

    private void downloadUpdate(UpdateChecker.Info info) {
        // v4.4 single download: ignore re-taps while one is running
        // (previously a second tap stacked another download).
        if (updateDownloading) { toast("正在下载更新，请稍候…"); return; }
        updateDownloading = true;
        // v2.3: visible progress — bar + percent + speed + sizes.
        // Download speed varies with the network; show progress.
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView sub = tv("正在下载更新，速度看网络，"
                + "慢的话稍等一会儿，进度条会一直走。",
                15, 0xFF9FB6D8, false);
        sub.setLineSpacing(dp(4), 1f);
        box.addView(sub);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14));
        barLp.topMargin = dp(20);
        box.addView(bar, barLp);
        TextView progress = tv("正在连接…", 17, 0xFFDCE9FA, true);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progLp.topMargin = dp(14);
        box.addView(progress, progLp);
        showCardView("下载更新 v" + info.versionName, box,
                new String[0], new Runnable[0]);
        bgRun(() -> {
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                // v4.4 clear any cached .b64/APK from earlier attempts
                UpdateChecker.clearUpdateCache(dir);
                File dest = new File(dir, ApkFileProvider.UPDATE_APK_NAME);
                // v4.4: SHA-256 + archive versionCode verified inside
                // the mirror loop; mismatch retries the other mirror
                // once with a unique cache-buster. Never install old.
                UpdateChecker.downloadVerified(info, dest,
                        info.sha256, info.versionCode, VERSION_CODE,
                        this::archiveVersionCode,
                        new UpdateChecker.ProgressListener() {
                            @Override public void onAttempt(int attempt,
                                    int totalSources) {
                                main.post(() -> {
                                    bar.setProgress(0);
                                    progress.setText(attempt == 0
                                            ? "正在连接…"
                                            : "换个来源重试中…");
                                });
                            }
                            @Override public void onProgress(int pct,
                                    long done, long total, long speed) {
                                main.post(() -> {
                                    if (pct >= 0) bar.setProgress(pct);
                                    progress.setText((pct < 0 ? "下载中… "
                                            : pct + "%  ·  ")
                                            + UpdateChecker.formatBytes(done)
                                            + (total > 0 ? " / "
                                                    + UpdateChecker.formatBytes(total)
                                                    : "")
                                            + "  ·  "
                                            + UpdateChecker.formatSpeed(speed));
                                });
                            }
                        });
                main.post(() -> {
                    updateDownloading = false;
                    closeCard();
                    installUpdate(info, dest);
                });
            } catch (Exception e) {
                updateDownloading = false;
                String m = String.valueOf(e.getMessage());
                if (m.contains("校验失败")) {
                    main.post(() -> showCard("下载文件校验失败",
                            "两个下载来源的文件都和服务器记录对不上，已取消安装，请稍后重新检查更新再试一次。",
                            new String[]{"知道了"}, new Runnable[]{null}));
                } else {
                    main.post(() -> showCard("更新下载失败",
                            friendly(e) + "，稍后再试。",
                            new String[]{"知道了"}, new Runnable[]{null}));
                }
            }
        });
    }

    private void installUpdate(UpdateChecker.Info info, File dest) {
        // v4.4 final gate right before the installer: exact expected
        // version, newer than installed — otherwise delete, no install.
        int archiveVc = archiveVersionCode(dest);
        if (!UpdateChecker.acceptArchive(archiveVc, info.versionCode,
                VERSION_CODE)) {
            if (dest.exists()) dest.delete();
            showCard("更新包版本不对",
                    "下载到的安装包不是 v" + info.versionName
                            + "，已取消安装，请稍后重新检查更新。",
                    new String[]{"知道了"}, new Runnable[]{null});
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            showCard("需要允许安装应用",
                    "请在系统设置里允许「极简影视」安装未知应用，然后回来重新点检查更新。",
                    new String[]{"去设置", "取消"},
                    new Runnable[]{() -> {
                        try {
                            startActivity(new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception ignored) {}
                    }, null});
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(ApkFileProvider.updateApkUri(),
                    "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("打开安装器失败：" + e.getMessage());
        }
    }

    // ---------- KEYS ----------
    private long okDownAt = 0;
    private boolean okLongHandled = false;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        // v8.3: some TV remotes send ESCAPE / BUTTON_B for "back"
        if (code == KeyEvent.KEYCODE_ESCAPE
                || code == KeyEvent.KEYCODE_BUTTON_B)
            code = KeyEvent.KEYCODE_BACK;
        if (code == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP)
            return true; // swallow UP: never let it re-trigger exit
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_BACK) {
                // held/bouncing remote repeats must not count as
                // the 2nd press and exit on a single press
                if (event.getRepeatCount() > 0) return true;
                lastBackDownHandledAt = System.currentTimeMillis();
            }
            if (idleShowing) {
                // v4.6 LEFT/RIGHT manually switch idle title (auto
                // rotation continues); v3.9 OK plays current title
                // directly; other keys return.
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    stepIdleShowcase(-1); return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    stepIdleShowcase(1); return true;
                }
                if (isOk(code)) {
                    Cms.Vod iv = idleCurrentVod();
                    hideIdleShowcase(); resetIdleTimer();
                    okLongHandled = true; // swallow ACTION_UP
                    if (iv != null) openDetail(iv, true);
                    return true;
                }
                hideIdleShowcase(); resetIdleTimer(); return true;
            }
            resetIdleTimer();
            if (splashView != null && splashView.getVisibility() == View.VISIBLE) {
                afterSplashOnce();
                return true;
            }
            if (isOk(code)) {
                if (event.getRepeatCount() == 0) { okDownAt = System.currentTimeMillis(); okLongHandled = false; }
                if (!okLongHandled && System.currentTimeMillis() - okDownAt > 650) {
                    okLongHandled = true;
                    onLongOk();
                }
                return true;
            }
            return onKeyDown(code, event.getRepeatCount());
        }
        if (event.getAction() == KeyEvent.ACTION_UP && isOk(code)) {
            if (!okLongHandled) onOk();
            okLongHandled = false;
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }



    private void onLongOk() {
        if (sitePickerOpen) { sitePickerDelete(); return; }
        if (cardOpen || kbOpen) return;
        if (screen == Screen.HOME && focusZone == 2
                && focusedVod() != null) {
            Cms.Vod v = focusedVod();
            if (!recordsMode.isEmpty()) {
                if ("history".equals(recordsMode)) Gateway.deleteHistory(v);
                else Gateway.deleteKeep(v);
                toast("已删除记录");
                showRecords(recordsMode, recordsTitle);
            } else if (v.action == null || v.action.isEmpty()) {
                // v8.0 long-press: search same title across sites
                com.fongmi.android.tv.ui.activity.CollectActivity
                        .start(this, v.name);
            }
        }
    }

    private boolean onKeyDown(int code, int repeat) {
        if (sitePickerOpen) {
            int step = repeat > 10 ? 5 : 1;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    sitePickIdx = sitePickIdx > 0
                            ? Math.max(0, sitePickIdx - step)
                            : sitePickApis.size() - 1;
                    paintSitePicker();
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    sitePickIdx = sitePickIdx < sitePickApis.size() - 1
                            ? Math.min(sitePickApis.size() - 1, sitePickIdx + step)
                            : 0;
                    paintSitePicker();
                    break;
                case KeyEvent.KEYCODE_BACK:
                    closeSitePicker();
                    break;
            }
            return true;
        }
        if (kbOpen) {
            int cols = 12;
            List<String> keys = kbAllKeys();
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: kbSel = Math.max(0, kbSel - 1); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: kbSel = Math.min(keys.size() - 1, kbSel + 1); break;
                case KeyEvent.KEYCODE_DPAD_UP: kbSel = Math.max(0, kbSel - cols); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: kbSel = Math.min(keys.size() - 1, kbSel + cols); break;
                case KeyEvent.KEYCODE_BACK: kbOpen = false; closeCard(); return true;
                default: return true;
            }
            renderKeyboard();
            return true;
        }
        if (cardOpen) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (cardScroll != null) cardScroll.smoothScrollBy(0, -dp(160));
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (cardScroll != null) cardScroll.smoothScrollBy(0, dp(160));
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    cardBtnIdx = Math.max(0, cardBtnIdx - 1); paintCardButtons(); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    cardBtnIdx = Math.min(Math.max(0, cardBtnViews.size() - 1), cardBtnIdx + 1);
                    paintCardButtons(); break;
                case KeyEvent.KEYCODE_BACK: diagGen++; closeCard(); break;
            }
            return true;
        }
        switch (screen) {
            case HOME: return homeKey(code, repeat);
            case SEARCH: return searchKey(code);
            case SETTINGS: return settingsKey(code);
        }
        return true;
    }

    private void onOk() {
        if (sitePickerOpen) { sitePickerOk(); return; }
        if (kbOpen) { kbPress(); return; }
        if (cardOpen) {
            Runnable action = cardBtnIdx < cardBtnActions.size()
                    ? cardBtnActions.get(cardBtnIdx) : null;
            closeCard();
            if (action != null) action.run();
            return;
        }
        switch (screen) {
            case HOME:
                if (focusZone == 6) {
                    openSpecial(TOP_ENTRIES[topIdx][1]);
                } else if (focusZone == 5) {
                    showApiManager();
                } else if (focusZone == 3) {
                    emptyButtonAction();
                } else if (focusZone == 0) {
                    String type = railTypeIds.get(railIdx);
                    if (type.startsWith("@") && !type.startsWith("@bucket:")
                            && !type.startsWith("@type:"))
                        openSpecial(type);
                    else if (!rows.isEmpty()) enterPosters();
                    else { focusZone = 3; emptyBtnIdx = 0; paintHome(); }
                } else {
                    Cms.Vod v = heroVod();
                    if (v != null) openDetail(v);
                    else if (currentApi() == null) showSettings();
                    else { homeLoaded = false; loadHome(); }
                }
                break;
            case SEARCH: searchOk(); break;
            case SETTINGS: settingsAction(setIdx); break;
        }
    }

    /** v2.6: held-key repeats arriving faster than the UI can paint
     *  used to queue up and fling selection across the row. Accept
     *  repeats at most every 140ms; single presses always pass. */
    private boolean posterKeyAccepted(int repeat) {
        long now = System.currentTimeMillis();
        if (repeat > 0 && now - lastPosterKeyAt < 140) return false;
        lastPosterKeyAt = now;
        return true;
    }

    private boolean homeKey(int code, int repeat) {
        // long-press direction = fast scroll (step grows with repeat count)
        int step = repeat > 14 ? 6 : (repeat > 6 ? 3 : 1);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (focusZone == 0) {
                    // v8.4 rail top UP -> top bar; else previous
                    if (railIdx > 0) selectRail(railIdx - 1);
                    else { focusZone = 6; paintHome(); }
                } else if (focusZone == 3) {
                    focusZone = 6; paintHome();
                } else if (focusZone == 2) {
                    if (!recordsMode.isEmpty() && rowIdx > 0) {
                        rowIdx--;
                        colIdx = Math.min(colIdx, rows.get(rowIdx).vods.size() - 1);
                        paintHome();
                    } else {
                        // v8.4 UP posters -> top bar （搜索/历史/收藏/设置）
                        rememberCol(); heroCycleIdx = colIdx;
                        focusZone = 6; paintHome();
                    }
                }
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (focusZone == 6) {
                    if (!rows.isEmpty()) enterPosters(true);
                    else { focusZone = 3; emptyBtnIdx = 0; paintHome(); }
                } else if (focusZone == 5) {
                    // v3.9 DOWN interface -> posters (or empty buttons)
                    if (!rows.isEmpty()) enterPosters(true);
                    else { focusZone = 3; emptyBtnIdx = 0; paintHome(); }
                } else if (focusZone == 0) {
                    selectRail(railIdx < railNames.size() - 1 ? railIdx + 1 : 0);
                } else if (focusZone == 2) {
                    if (!recordsMode.isEmpty() && rowIdx < rows.size() - 1) {
                        rowIdx++;
                        colIdx = Math.min(colIdx, rows.get(rowIdx).vods.size() - 1);
                        paintHome();
                    }
                }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (focusZone == 6) {
                    if (topIdx > 0) { topIdx--; paintHome(); }
                    else { focusZone = 0; paintHome(); }
                } else if (focusZone == 5) {
                    focusZone = 6; topIdx = TOP_ENTRIES.length - 1;
                    paintHome();
                }
                else if (focusZone == 3) {
                    if (emptyBtnIdx == 0) { focusZone = 0; paintHome(); }
                    else { emptyBtnIdx--; paintHome(); }
                } else if (focusZone == 2) {
                    if (!posterKeyAccepted(repeat)) break;
                    if (colIdx == 0) {
                        if (!recordsMode.isEmpty() && rowIdx > 0) {
                            rowIdx--;
                            colIdx = rows.get(rowIdx).vods.size() - 1;
                            paintHome();
                        } else { focusZone = 0; paintHome(); }
                    } else {
                        colIdx = UiLayout.posterMove(colIdx, -1,
                                rows.isEmpty() ? 0 : rows.get(rowIdx).vods.size());
                        rememberCol(); paintHomeLight();
                    }
                }
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (focusZone == 6) {
                    if (topIdx < TOP_ENTRIES.length - 1) {
                        topIdx++; paintHome();
                    } else { focusZone = 5; paintHome(); }
                } else if (focusZone == 3) {
                    emptyBtnIdx = Math.min(
                            Math.max(0, emptyBtnViews.size() - 1), emptyBtnIdx + 1);
                    paintHome();
                } else if (focusZone == 0) {
                    String type = railTypeIds.get(railIdx);
                    if (type.startsWith("@") && !type.startsWith("@bucket:")
                            && !type.startsWith("@type:"))
                        openSpecial(type);
                    else if (!rows.isEmpty()) enterPosters();
                    else { focusZone = 3; emptyBtnIdx = 0; paintHome(); }
                } else if (focusZone == 2 && rowIdx < rows.size()) {
                    if (!posterKeyAccepted(repeat)) break;
                    int size = rows.get(rowIdx).vods.size();
                    int next = UiLayout.posterMove(colIdx, 1, size);
                    if (next != colIdx) {
                        colIdx = next;
                        rememberCol();
                        paintHomeLight();
                        prefetchAround();
                    } else if (!recordsMode.isEmpty()
                            && rowIdx < rows.size() - 1) {
                        rowIdx++; colIdx = 0; paintHome();
                    }
                    if (recordsMode.isEmpty()) maybeLoadMoreRow();
                }
                break;
            case KeyEvent.KEYCODE_MENU:
                showSettings();
                break;
            case KeyEvent.KEYCODE_BACK:
                // v8.2 exactly two BACK presses exit from anywhere on
                // home top level: 1st returns to rail + shows hint,
                // 2nd within 2s exits. Folder stack still pops first.
                if (focusZone == 2 && folderStack != null
                        && !folderStack.isEmpty() && popFolder()) {
                    lastBackAt = 0;
                    break;
                }
                if (System.currentTimeMillis() - lastBackAt < 2000
                        && lastBackAt != 0) {
                    finish();
                    break;
                }
                if (focusZone == 2 || focusZone == 5 || focusZone == 6) {
                    rememberCol(); heroCycleIdx = colIdx;
                    focusZone = 0;
                    paintHome();
                }
                lastBackAt = System.currentTimeMillis();
                exitHintView.setVisibility(View.VISIBLE);
                exitHintView.bringToFront();
                main.removeCallbacks(hideExitHint);
                main.postDelayed(hideExitHint, 2000);
                break;
        }
        return true;
    }

    private void doubleBackExit() {
        long now = System.currentTimeMillis();
        if (now - lastBackAt < 2000) {
            finish();
        } else {
            lastBackAt = now;
            exitHintView.setVisibility(View.VISIBLE);
            main.postDelayed(() -> exitHintView.setVisibility(View.GONE), 2000);
        }
    }









    private boolean searchKey(int code) {
        int cols = 10;
        List<String> keys = kbKeys();
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                showScreen(Screen.HOME);
                loadHome();
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (searchFocusGrid) {
                    if (searchGridIdx % 3 == 0) searchFocusGrid = false;
                    else searchGridIdx--;
                } else kbIdx = Math.max(0, kbIdx - 1);
                renderSearch();
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (searchFocusGrid) {
                    if (searchGridIdx + 1 < searchResults.size()) searchGridIdx++;
                } else if ((kbIdx + 1) % cols == 0 && !searchResults.isEmpty()) {
                    searchFocusGrid = true;
                } else kbIdx = Math.min(keys.size() - 1, kbIdx + 1);
                renderSearch();
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (searchFocusGrid) searchGridIdx = Math.max(0, searchGridIdx - 3);
                else kbIdx = Math.max(0, kbIdx - cols);
                renderSearch();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (searchFocusGrid)
                    searchGridIdx = Math.min(searchResults.size() - 1, searchGridIdx + 3);
                else kbIdx = Math.min(keys.size() - 1, kbIdx + cols);
                renderSearch();
                break;
        }
        return true;
    }

    private void searchOk() {
        if (searchFocusGrid) {
            if (searchGridIdx < searchResults.size())
                openDetail(searchResults.get(searchGridIdx));
            return;
        }
        String k = kbKeys().get(kbIdx);
        switch (k) {
            case "空格": searchText += " "; break;
            case "删除":
                if (!searchText.isEmpty())
                    searchText = searchText.substring(0, searchText.length() - 1);
                break;
            case "清空": searchText = ""; break;
            case "搜索": doSearch(); return;
            case "扫码输入": showQrImport("search"); return;
            default: searchText += k; break;
        }
        renderSearch();
    }

    /** Repaint settings selection + scroll focused item into view. */
    private void paintSettings() {
        for (int i = 0; i < setItemViews.size(); i++) {
            TextView item = (TextView) setItemViews.get(i);
            item.setBackground(i == setIdx ? Glass.rowFocused(this, 16)
                    : Glass.rowIdle(this, 16));
            item.setTypeface(i == setIdx
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (settingsScroll != null && setIdx < setItemViews.size()) {
            View sel = setItemViews.get(setIdx);
            settingsScroll.post(() -> {
                int top = sel.getTop();
                int bottom = sel.getBottom();
                int viewH = settingsScroll.getHeight();
                int cur = settingsScroll.getScrollY();
                if (top < cur + dp(10))
                    settingsScroll.smoothScrollTo(0, Math.max(0, top - dp(14)));
                else if (bottom > cur + viewH - dp(10))
                    settingsScroll.smoothScrollTo(0, bottom - viewH + dp(14));
            });
        }
    }

    private boolean settingsKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                showScreen(Screen.HOME);
                loadHome();
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                setIdx = setIdx > 0 ? setIdx - 1 : setItems.size() - 1;
                paintSettings();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                setIdx = setIdx < setItems.size() - 1 ? setIdx + 1 : 0;
                paintSettings();
                break;
        }
        return true;
    }
}

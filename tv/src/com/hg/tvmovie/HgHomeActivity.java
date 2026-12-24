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
import android.view.ViewParent;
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
 * Zero TV — TV VOD shell (same series as 极简直播).
 * Shell only: no built-in interfaces/content; user adds own 苹果CMS interfaces.
 */
public class HgHomeActivity extends Activity {
    /** Own functional interface: java.util.function needs API 24. */
    interface TextCallback { void onText(String text); }

    // v4.4: constants are fallback only; onCreate overwrites from
    // PackageManager (real installed version). v4.3 shipped package
    // vc34 with in-app 4.2/33, so after installing it still thought
    // itself old and downloaded the same update again.
    private static int VERSION_CODE = 87;
    private static String VERSION_NAME = "8.20.12";
    private static final int EP_COLS = 6;

    private enum Screen { HOME, SEARCH, SETTINGS }

    private Store store;
    private Store.Api overrideApi; // v8.0 transient site
    private PosterLoader posters;
    private ContentCache contentCache;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newFixedThreadPool(4); // v8.21.05: home/category loads must not queue behind prefetch/douban (switch lag)
    // v3.8 bounded TMDB pool: 2 wide + staggered prefetch. Alarm
    // 94KB/s upload was mostly TCP ACKs from parallel image/meta
    // downloads (20-title prefetch x ~4 requests each).
    // v8.21.06 priority meta pool: SELECTED title lookup never
    // queues behind neighbour/first-12 prefetch (video: title
    // changed, backdrop lagged behind)
    private static final class PriTask implements Runnable,
            Comparable<PriTask> {
        final int pri; final long seq; final Runnable r;
        PriTask(int pri, long seq, Runnable r) {
            this.pri = pri; this.seq = seq; this.r = r;
        }
        public void run() { try { r.run(); } catch (Throwable ignored) {} }
        public int compareTo(PriTask o) {
            return pri != o.pri ? pri - o.pri : Long.compare(seq, o.seq);
        }
    }
    private final java.util.concurrent.atomic.AtomicLong priSeq =
            new java.util.concurrent.atomic.AtomicLong();
    private final ExecutorService tmdbPool =
            new java.util.concurrent.ThreadPoolExecutor(4, 4, 30, // v8.21.06 whole-row parallel
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.PriorityBlockingQueue<>(),
                    r -> { Thread t = new Thread(r, "meta");
                            t.setDaemon(true); return t; });
    // v8.21.09 batch chunks run ONE at a time in priority
    // order (selected TMDB chunk first): parallel chunks
    // saturated the relay + pool and the selected title
    // waited 28s behind its own row's prefetch.
    // v8.21.30 boss timing: TMDB batch 6.5-14.4s. Single thread
    // ran chunks serially (each waits its 4s deadline), and a
    // stale row chunk queued ahead of the newly selected chunk.
    // Two threads: selected chunk runs beside, not behind.
    private final ExecutorService batchExec =
            Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "batch");
                t.setDaemon(true); t.setPriority(4); return t;
            });
    private volatile int batchGen = 0;
    private volatile int batchRowId = 0;
    private void tmdbRun(Runnable r) { tmdbRunPri(r, 5); }
    private void tmdbRunPri(Runnable r, int pri) {
        try { tmdbPool.execute(new PriTask(pri, priSeq.incrementAndGet(), r)); }
        catch (Throwable ignored) {}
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
        // v8.22.15 filter: unfiltered backup + applied key
        List<Cms.Vod> allVods = null;
        String filterKey = "";
        // v8.22.17 interface filter: source extend + criteria
        // the source could not handle (local strict post-filter)
        java.util.Map<String, String> filterExtend = null;
        int[] filterLocalSel = null;
        List<Cms.Vod> origVods = null;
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
    private View homeSpacer; // v8.20.10 history viewport fix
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
    private TextView heroRating; // 豆瓣 badge (green)
    private TextView heroRating2; // MOVIE DB badge (teal), separate
    private ImageView heroLogo; private String heroLogoUrl = "";
    // v8.22.07 stable art title: first non-empty logo URL per
    // clean title wins for the session; later meta merges that
    // return a different logo variant never restyle the title.
    private final java.util.Map<String, String> stableLogoByTitle =
            new java.util.HashMap<>();
    private int iconPreviewIdx = -1; // v8.22.07 pending icon choice
    private String heroCurKey = ""; // v3.6 single-hero clear-on-switch
    private BackdropView heroBackdrop;
    private Bitmap heroBackdropBmp;
    // v2.3 Douban backdrop cache: title|year -> art url ("" = miss)
    private final java.util.Map<String, String> doubanArtCache =
            new java.util.HashMap<>();
    private final java.util.Set<String> doubanArtInflight =
            new java.util.HashSet<>();
    private final java.util.Map<String, Long> doubanMissAt =
            new java.util.concurrent.ConcurrentHashMap<>();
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
    // v8.22.15 home filter panel (boss mockup)
    private TextView moreBtn;
    private FrameLayout filterOverlay;
    private boolean filterOpen = false;
    private int filterGroup = 0; // 0..4 groups, 5 = buttons
    private int filterBtn = 1; // 0 reset, 1 confirm
    private int[] filterPending = new int[5];
    private final java.util.Map<String, int[]> filterApplied =
            new java.util.HashMap<>();
    private final List<List<TextView>> filterChips =
            new ArrayList<>();
    private final List<android.widget.HorizontalScrollView>
            filterScrolls = new ArrayList<>();
    private View filterPanelView;
    private boolean filterClosing = false;
    private TextView filterResetBtn, filterOkBtn;
    // v8.22.18 boss: interface filter defs replace ours when
    // present (groups+options exactly as interface defines),
    // only our panel UI stays; local groups only when the
    // interface defines none for this category.
    private java.util.List<String[]> filterSrcDefs = null;
    private android.widget.ScrollView filterGroupScroll;
    private final List<View> filterGroupViews = new ArrayList<>();
    private String filterFetchKey = "";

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
    private TextView idleTitle, idleMeta, idleRating, idleRating2;
    private LinearLayout idleTextBox; // v8.22.06 whole text block fades as one
    private int idleTransGen = 0; // v8.22.06 transition generation guard
    private String idleTransKey = "";
    private Bitmap idleTransBmp = null;
    private boolean idleTransDone = true;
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
    // v8.21.07 batch meta guards
    private final java.util.Set<String> batchInflight =
            new java.util.HashSet<>();
    private volatile long batchFailAt = 0;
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
    private final ExecutorService searchPool =
            Executors.newFixedThreadPool(8); // v8.20.12 explicit search parallel; early-stop below caps work
    private int searchLeftW = 430;
    private long searchRenderAt = 0;
    // v8.20.09 boss: search shows closest 9 first, scroll loads
    // next batch; full result set stays in searchResults (all
    // interfaces still searched), only rendering is windowed
    private int searchShown = 9;
    // v8.20.10 boss: only top-9 closest searched/kept first,
    // never fetch/render 120; scroll expands cap by 9 and
    // resumes searching for the next batch.
    private int searchCap = 9;
    private boolean searchExpanding = false;
    private String searchKw = "";
    private final java.util.Map<Cms.Vod,Integer> searchScores =
            java.util.Collections.synchronizedMap(
                    new java.util.IdentityHashMap<>());
    private ScrollView searchScroll;
    // v8.22.03 boss: search grid jumped/flashed. Root causes:
    // every site arrival re-sorted the WHOLE pool (shown cards
    // swapped places), trimmed shown items, and renderSearch
    // rebuilt every card (posters reload -> blank flash) with
    // scroll reset to 0; throttle queued many delayed renders.
    // Fix: searchResults is APPEND-ONLY once shown; arrivals
    // wait in searchPending and flush in one batch (first
    // flush = closest 9 after a short collect window, later
    // flushes append sorted newcomers, never insert/swap).
    // Card views are cached by name|site and reused, scroll
    // position is preserved across renders.
    private final List<Cms.Vod> searchPending = new ArrayList<>();
    private final java.util.Map<String,View> searchCardCache =
            new java.util.HashMap<>();
    private Runnable searchFlushRunnable;
    private long searchFirstPendingAt = 0;
    // v8.22.04 boss: search no longer jumps by itself, but
    // MOVING selection flashed. Root: every DPAD in search
    // called renderSearch() = removeAllViews + rebuild whole
    // keyboard/grid, cached cards detached/reattached (poster
    // redraw flash), scale snapped 1<->1.05, scroll corrected
    // in a post. Fix: renderSearch records view refs;
    // paintSearchFocus() only swaps prev/new border+scale.
    private final List<View> searchKbViews = new ArrayList<>();
    private final List<View> searchCardViews = new ArrayList<>();
    private LinearLayout searchGridBox;
    private int paintedKbIdx = -1, paintedGridIdx = -1;
    private boolean paintedFocusGrid = false;
    private final java.util.Map<String,String> pinyinCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private Runnable pendingSuggest;
    private static final String[] KB_ROWS = {
        "ABCDEFGHIJ", "KLMNOPQRST", "UVWXYZ0123", "456789"
    };

    // settings state
    private int setIdx = 0;
    private boolean personalMode = false; // v8.21.34 个性设置子页
    private String posterSpeedLabel = "";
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
        ToastFilter.install();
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
        // v8.21.06 restore persistent Douban hi-res portrait /
        // rating / summary cache (cold start hits, no re-query)
        try {
            Object parsed = Json.parse(store.doubanCache());
            java.util.List<Object> arr = Json.asList(parsed);
            if (arr != null) for (Object o : arr) {
                java.util.Map<String, Object> m = Json.asMap(o);
                if (m == null) continue;
                String k = Json.str(m, "k");
                if (k.isEmpty()) continue;
                doubanArtCache.put(k, Json.str(m, "p"));
                if (!Json.str(m, "r").isEmpty())
                    doubanRatingCache.put(k, Json.str(m, "r"));
                if (!Json.str(m, "s").isEmpty())
                    doubanSummaryCache.put(k, Json.str(m, "s"));
            }
        } catch (Throwable ignored) {}
        posters = new PosterLoader(this);
        posters.setDiskCapMb(store.posterCacheMb());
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
        syncIconChoice();
        installCrashGuard(); // v8.0 own guard (base App is Application)
        SpiderEngine.setActivity(this); // v4.2 spider dialogs （配置中心）
        buildUi();
        rebuildRail(); // v8.0 rail never empty (keys during loading)
        showSplash();
        // v8.20.16 boss: splash too fast. Lengthen slightly
        // (1.1s -> 1.9s) and preload home covers/backdrops
        // DURING splash so first screen is already warm.
        main.postDelayed(this::afterSplashOnce, 2800);
        if (homeStatus != null)
            homeStatus.setText("正在加载接口配置…");
        // v8.21.04: let splash animation get going first; heavy
        // config/home load starts mid-splash, still preloaded
        // before splash ends, without janking the first frames.
        main.postDelayed(() -> Gateway.ensureConfig(() -> {
            resetApiState();
            loadHome();
            handleExternalIntent(getIntent());
        }), 900);
    }

    /** v8.3: dark navy window/decor so entry never flashes white. */
    private void paintWindowDark() {
        try {
            android.view.Window w = getWindow();
            if (w == null) return;
            w.setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Glass.baseColor()));
            View decor = w.getDecorView();
            if (decor != null) decor.setBackgroundColor(Glass.baseColor());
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
                // v4.2: spider dialog/window failures and background
                // thread exceptions must not kill the shell （配置中心）
                String en = e == null ? "" : e.getClass().getName();
                boolean dialogish = en.contains("BadToken")
                        || en.contains("WindowManager")
                        || (e instanceof ClassCastException
                            && String.valueOf(e.getMessage()).contains("Activity"));
                if (dialogish || t != Looper.getMainLooper().getThread()) {
                    // v8.21.20 boss: every launch popped 上次崩溃
                    // though nothing crashed. Background/dialog
                    // exceptions are NOT crashes: never write the
                    // crash record for them (new timestamp each
                    // launch made the popup repeat forever).
                    try {
                        main.post(() -> toast("接口弹窗异常已拦截，未闪退"));
                    } catch (Throwable ignored) {}
                    return;
                }
                // only a real main-thread fatal crash is recorded
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                        new File(getFilesDir(), "last_crash.txt"))) {
                    out.write(log.getBytes("UTF-8"));
                } catch (Throwable ignored) {}
                store.setCrashLog(log);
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
        GlassToast.register(this);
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
        // v8.21.21 boss: updated app still popped the old
        // v8.21.14 crash record. Any record not from THIS
        // version is stale: purge silently, never pop.
        // Only a new true crash on the current version pops,
        // exactly once (record cleared below on show).
        if (crash != null && !crash.isEmpty()
                && !crash.split("\n")[0].contains("v" + VERSION_NAME)) {
            store.setCrashLog("");
            store.setCrashSeen("");
            try { new File(getFilesDir(), "last_crash.txt").delete(); }
            catch (Throwable ignored) {}
            crash = "";
        }
        if (crash != null && !crash.isEmpty()
                && !crash.equals(store.crashSeen())) {
            // v8.21.20: show ONCE, then clear the record so it
            // can never pop again on later launches.
            store.setCrashSeen(crash);
            store.setCrashLog("");
            try { new File(getFilesDir(), "last_crash.txt").delete(); }
            catch (Throwable ignored) {}
            String first = crash.split("\n")[0];
            showCard("上次异常退出，已恢复",
                    first + "\n\n已自动恢复到主页。详情在设置→关于Zero TV→最近崩溃。",
                    new String[]{"知道了"}, new Runnable[]{null});
        }
        if (crash != null && crash.equals(store.crashSeen())) {
            store.setCrashLog("");
            try { new File(getFilesDir(), "last_crash.txt").delete(); }
            catch (Throwable ignored) {}
        }
        checkUpdate(false);
        startClock();
        // v8.20.16 home load already started during splash
        // (covers/backdrops preloaded); nothing to restart.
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
        // v8.22.01 boss: "TV" follows the selected icon color
        t.setText(Glass.colorZeroTv(text,
                store == null ? 6 : store.iconIdx()));
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(3f, 0, 1f, Glass.themed(0xAA000000));
        return t;
    }

    private GradientDrawable bg(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Glass.themed(color)); // v8.21.14 theme-linked glass
        g.setCornerRadius(dp(radius));
        return g;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Glass.baseColor()); // v8.3 no white flash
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

        toastView = tv("", 16, Glass.themed(0xFFFFFFFF), false);
        toastView.setGravity(Gravity.CENTER);
        toastView.setPadding(dp(22), dp(10), dp(22), dp(10));
        toastView.setBackground(Glass.pill(this, 24));
        toastView.setVisibility(View.GONE);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.bottomMargin = dp(56);
        root.addView(toastView, tp);

        exitHintView = tv("再按一次返回键退出", 14, Glass.themed(0xFFDCE9FA), false);
        exitHintView.setGravity(Gravity.CENTER);
        exitHintView.setPadding(dp(20), dp(8), dp(20), dp(8));
        exitHintView.setBackground(Glass.pill(this, 20));
        exitHintView.setVisibility(View.GONE);
        // v3.3 slim subtle prep bar (spider/proxy init), auto-hides
        prepBar = tv("正在准备接口…", 13, Glass.themed(0xFFE8F1FF), false);
        prepBar.setPadding(dp(18), dp(6), dp(18), dp(6));
        prepBar.setBackground(Glass.pill(this, 20));
        prepBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        pp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
        pp.bottomMargin = dp(104);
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
        TextView name = tv("Zero TV", 40, Glass.themed(0xFFFFFFFF), true);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(22);
        col.addView(name, np);
        TextView slogan = tv("零 点 之 光 ， 影 随 心 动", 19, Glass.themed(0xFFFFE3A3), true);
        slogan.setTypeface(android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD));
        slogan.setGravity(Gravity.CENTER);
        slogan.setShadowLayer(dp(6), 0, dp(2), Glass.themed(0xAA1D4ED8));
        LinearLayout.LayoutParams sgp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sgp.topMargin = dp(10); sgp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(slogan, sgp);
        slogan.setAlpha(0f);
        slogan.animate().alpha(1f).setStartDelay(650).setDuration(900).start();
        View barTrack = new View(this);
        barTrack.setBackground(Glass.pill(this, 3));
        LinearLayout.LayoutParams bt = new LinearLayout.LayoutParams(dp(220), dp(5));
        bt.topMargin = dp(22); bt.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(barTrack, bt);
        barTrack.setScaleX(0f);
        barTrack.animate().scaleX(1f).setStartDelay(400).setDuration(2100).start();
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.CENTER;
        splashView.addView(col, cp);
        logo.setAlpha(0f); logo.setScaleX(0.7f); logo.setScaleY(0.7f);
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(1000).start();
        name.setAlpha(0f); name.setTranslationY(dp(18));
        name.animate().alpha(1f).translationY(0).setStartDelay(400).setDuration(850).start();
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
        TextView t = tv(title, 26, Glass.themed(0xFFFFFFFF), true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.leftMargin = dp(14);
        h.addView(t, tp);
        View spacer = new View(this);
        h.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        headerApiView = tv("", 14, Glass.themed(0xFF9FB6D8), false);
        h.addView(headerApiView);
        clockView = tv("", 15, Glass.themed(0xFFDCE9FA), false);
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
        heroBackdrop.setLandscapeOnly(true); // v8.20.05 boss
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
        railWrap.setBackgroundColor(Glass.themed(0x00000000));
        railLogo = new SplashLogoView(this);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        logoLp.gravity = Gravity.CENTER_HORIZONTAL;
        railWrap.addView(railLogo, logoLp);
        railAppName = tv("Zero TV", 12, Glass.themed(0xFFDCE9FA), true);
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
        homeStatus = tv("", 12, Glass.themed(0xFFC7D6EE), false);
        homeStatus.setShadowLayer(3f, 0, 1f, Glass.themed(0xCC000000));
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
        homeSpacer = spacer;
        right.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // v8.22.15 「更多 ›」 glass button at cover-row top-right
        LinearLayout moreRow = new LinearLayout(this);
        moreRow.setOrientation(LinearLayout.HORIZONTAL);
        moreRow.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        moreRow.setPadding(0, dp(2), dp(36), dp(2));
        moreBtn = tv("更多  ›", 14, Glass.themed(0xFFFFFFFF), true);
        moreBtn.setGravity(Gravity.CENTER);
        moreBtn.setPadding(dp(18), dp(7), dp(18), dp(7));
        moreBtn.setBackground(Glass.pill(this, 20));
        moreBtn.setOnClickListener(v -> {
            focusZone = 7; paintHome(); openFilterPanel();
        });
        moreRow.addView(moreBtn);
        right.addView(moreRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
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
            icon.setIcon(RailIconView.kindFor(e[1], e[0]), Glass.themed(0xFFDCE9FA));
            chip.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView label = tv(e[0], 13, Glass.themed(0xFFDCE9FA), false);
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
        homeClockView = tv("", 15, Glass.themed(0xFFDCE9FA), false);
        styleClockPill(homeClockView);
        topRight.addView(homeClockView, new LinearLayout.LayoutParams(
                dp(540), ViewGroup.LayoutParams.WRAP_CONTENT));
        homeApiView = tv("", 11, Glass.themed(0xFFDCE9FA), true);
        homeApiView.setPadding(dp(10), dp(3), dp(10), dp(3));
        homeApiView.setShadowLayer(3f, 0, 1f, Glass.themed(0xAA000000));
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
        heroBadge = tv("今天看什么", 30, Glass.themed(0xFFFFE9C4), true);
        heroBadge.setTypeface(artFont());
        heroBadge.getPaint().setFakeBoldText(true);
        heroBadge.setPadding(dp(2), dp(2), dp(2), dp(2));
        heroBadge.setBackground(null);
        heroBadge.setShadowLayer(10f, 0, 2f, Glass.themed(0xE6000000));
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
        heroTitle = tv("Zero TV", 42, Glass.themed(0xFFFFE9C4), true);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD); // v8.6 art-font fallback // v3.5 hero shrunk together // poster carries title art
        heroTitle.getPaint().setFakeBoldText(true);
        heroTitle.setLetterSpacing(0.04f);
        heroTitle.setShadowLayer(6f, 0, 2f, Glass.themed(0xCC000000));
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
        heroMeta = tv("", 14, Glass.themed(0xFFB9CBE4), false);
        heroMeta.setSingleLine(true);
        heroMeta.setEllipsize(TextUtils.TruncateAt.END);
        heroMeta.setGravity(Gravity.CENTER_VERTICAL);
        heroMeta.setShadowLayer(4f, 0, 1f, Glass.themed(0xCC000000));
        // v3.6 rating as teal MOVIE DB / 豆瓣 badge beside meta
        heroRating = tv("", 11, Glass.themed(0xFFFFFFFF), true);
        heroRating.setGravity(Gravity.CENTER);
        heroRating.setSingleLine(true);
        heroRating.setPadding(dp(8), dp(2), dp(8), dp(2));
        heroRating.setBackground(bg(Glass.themed(0xE601B4E4), 5)); // TMDB teal
        heroRating.setVisibility(View.GONE);
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        // v8.22.07 meta takes remaining width only: unbounded
        // WRAP_CONTENT pushed rating badges out of the 470dp
        // hero text block (clipped/overlapping meta text).
        // v8.22.08 boss: badges sit right beside the meta
        // text (weight=1 stretched meta and pushed badges to
        // the far right). Cap meta width so badges never clip.
        heroMeta.setMaxWidth(dp(238));
        metaRow.addView(heroMeta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        heroRating.setMinWidth(dp(76));
        LinearLayout.LayoutParams rateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rateLp.leftMargin = dp(10);
        metaRow.addView(heroRating, rateLp);
        heroRating2 = tv("", 11, Glass.themed(0xFFFFFFFF), true);
        heroRating2.setGravity(Gravity.CENTER);
        heroRating2.setSingleLine(true);
        heroRating2.setPadding(dp(8), dp(2), dp(8), dp(2));
        heroRating2.setBackground(bg(Glass.themed(0xE601B4E4), 5));
        heroRating2.setVisibility(View.GONE);
        heroRating2.setMinWidth(dp(96));
        LinearLayout.LayoutParams rateLp2 =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        rateLp2.leftMargin = dp(8);
        metaRow.addView(heroRating2, rateLp2);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(UiLayout.HERO_META_H_DP));
        metaLp.topMargin = dp(2);
        text.addView(metaRow, metaLp);
        heroSynopsis = tv("", 13, Glass.themed(0xFFDCE9FA), false);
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

    /** v8.20.16: rating cached under list/detail/clean keys. */
    private String doubanRatingFor(Cms.Vod show, Cms.Vod v) {
        String[] keys = {
            show.name + "|" + show.year,
            v.name + "|" + v.year,
            DoubanArt.cleanTitle(show.name) + "|" + show.year,
            DoubanArt.cleanTitle(v.name) + "|" + v.year,
            show.name + "|", v.name + "|"};
        for (String k : keys) {
            String r = doubanRatingCache.get(k);
            if (r != null && !r.isEmpty()) return r;
        }
        // any cached key with same clean title
        String clean = DoubanArt.cleanTitle(v.name);
        for (java.util.Map.Entry<String, String> e
                : doubanRatingCache.entrySet()) {
            String k = e.getKey();
            int bar = k.lastIndexOf('|');
            String t = bar > 0 ? k.substring(0, bar) : k;
            if (clean.equals(DoubanArt.cleanTitle(t))
                    && e.getValue() != null
                    && !e.getValue().isEmpty())
                return e.getValue();
        }
        return null;
    }

    private void updateHero() {
        Cms.Vod v = heroVod();
        if (v == null) {
            heroTitle.setText(Glass.colorZeroTv("Zero TV", store.iconIdx()));
            applyHeroLogo("");
            heroMeta.setText(currentApi() == null
                    ? "还没有接口 · 到左侧「设置」添加你自己的接口" : "正在加载精彩内容…");
            heroSynopsis.setText("添加苹果CMS/采集站接口后，这里会展示大屏海报推荐。");
            heroBadge.setText("欢迎");
            if (heroRating != null) heroRating.setVisibility(View.INVISIBLE);
            if (heroRating2 != null) heroRating2.setVisibility(View.INVISIBLE);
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
                    heroRating.setVisibility(View.INVISIBLE);
                }
                if (heroRating2 != null) {
                    heroRating2.setText("");
                    heroRating2.setVisibility(View.INVISIBLE);
                }
            }
            String cleanName = DoubanArt.cleanTitle(show.name);
            if (!cleanName.equals(String.valueOf(heroTitle.getText())))
                heroTitle.setText(cleanName);
            TmdbArt.Meta tm = tmdbMetaFor(show.name, show.year);
            boolean tmdbScore = show.score.isEmpty() || "0".equals(show.score);
            String tmdbRating = tm != null ? tm.rating : "";
            // v8.20.16 boss: 豆瓣 badge flickered appear/disappear.
            // Detail merge changed name/year -> cache key missed
            // and badge cleared. Try every key variant for this
            // drama; never clear a shown badge on redraw.
            String doubanRating = doubanRatingFor(show, v);
            // v8.20.10 boss: 豆瓣 and TMDB ratings are two
            // SEPARATE badges, never mixed in one chip.
            String tmdbBadge = TmdbArt.ratingBadge(
                    tmdbScore ? tmdbRating : show.score, tmdbScore);
            String doubanBadge = doubanRating != null
                    && !doubanRating.isEmpty()
                    ? "豆瓣 " + doubanRating : "";
            if (heroRating != null) {
                if (!doubanBadge.equals(
                        String.valueOf(heroRating.getText()))) {
                    heroRating.setText(doubanBadge);
                    heroRating.setBackground(bg(Glass.themed(0xE6007A3D), 5));
                }
                int vis = doubanBadge.isEmpty()
                        ? View.GONE : View.VISIBLE;
                if (heroRating.getVisibility() != vis)
                    heroRating.setVisibility(vis);
            }
            if (heroRating2 != null) {
                if (!tmdbBadge.equals(
                        String.valueOf(heroRating2.getText()))) {
                    heroRating2.setText(tmdbBadge);
                    heroRating2.setBackground(
                            bg(Glass.themed(0xE601B4E4), 5));
                }
                int vis2 = tmdbBadge.isEmpty()
                        ? View.GONE : View.VISIBLE;
                if (heroRating2.getVisibility() != vis2)
                    heroRating2.setVisibility(vis2);
            }
            String meta = joinMeta(
                    show.year.isEmpty() && tm != null ? tm.year : show.year,
                    show.remarks,
                    show.typeName.isEmpty() && tm != null
                            ? tm.genres : show.typeName);
            String metaText = meta.isEmpty() ? v.remarks : meta;
            if (!metaText.equals(String.valueOf(heroMeta.getText())))
                heroMeta.setText(metaText);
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
            applyHeroLogo(stableLogo(cleanName, tm != null ? tm.logo : ""));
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
    /** v8.22.07 first logo URL per title wins; empty never
     *  replaces a known logo (meta merge flicker). */
    private String stableLogo(String cleanTitle, String url) {
        if (cleanTitle == null || cleanTitle.isEmpty())
            return url == null ? "" : url;
        String known = stableLogoByTitle.get(cleanTitle);
        if (known != null && !known.isEmpty()) return known;
        if (url != null && !url.isEmpty())
            stableLogoByTitle.put(cleanTitle, url);
        return url == null ? "" : url;
    }

    private void applyHeroLogo(String url) {
        if (heroLogo == null) return;
        if (url == null || url.isEmpty()) {
            // v8.21.30 boss: art title kept changing. A redraw with
            // meta momentarily empty (batch/detail merge key drift)
            // cleared the shown logo, then it swapped back. Never
            // clear a shown logo here; title change clears it in
            // updateHero newKey branch.
            if (heroLogo.getVisibility() == View.VISIBLE
                    && !heroLogoUrl.isEmpty()) return;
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
        // v8.22.07 art known for this title: never flash plain
        // text then swap to art on each switch; title slot is
        // fixed-height, bitmap lands from disk/memory quickly.
        heroTitle.setVisibility(View.INVISIBLE);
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
        main.postDelayed(pendingHeroDetail, 200); // v8.21.06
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
    private int lastRowsScrollRow = -1;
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
        // v8.21.05 boss order: TMDB/interface landscape hi-res
        // first; no landscape -> Douban hi-res PORTRAIT sharp on
        // the right over theme gradient (never blurry upscale,
        // never stretched); neither -> gradient + art title.
        // Douban art is title+year matched (pickInfo veto), so
        // no wrong-drama poster.
        final String land = TmdbArt.shrinkBackdrop(
                slide != null && !slide.isEmpty() ? slide
                : tmdb != null && !tmdb.isEmpty() ? tmdb : "");
        final boolean landscape = !land.isEmpty();
        // v8.21.22 boss: 罗摩衍那横幅/竖屏/封面全空+暂无简介.
        // No TMDB/Douban art yet -> interface original pic as
        // portrait fallback NOW (never all-empty gradient);
        // TMDB landscape upgrades over it when it lands.
        // v8.21.23 boss: 竖屏都不显示. TMDB meta.poster (hi-res
        // portrait) was never used for backdrop: backdrop empty
        // + poster present -> interface pic/gradient only.
        TmdbArt.Meta tmeta = tmdbMetaCache.get(key);
        String tposter = tmeta != null ? tmeta.poster : "";
        final String want = landscape ? land
                : art != null && !art.isEmpty() ? art
                : tposter != null && !tposter.isEmpty() ? tposter
                : url != null ? url : "";
        if (want.equals(lastBackdropUrl) && key.equals(lastBackdropKey)) {
            if (art == null) lookupDoubanArt(title, year, url, slide);
            lookupTmdbArt(title, year, url, slide);
            return;
        }
        // v8.20.07 same image URL but DIFFERENT title (generic
        // interface slide reused): never keep previous drama's
        // backdrop credited to new title; fall through, cache hit
        // re-applies instantly under the new key, watchdog clears
        // if it does not land.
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
            // v8.22.05 no 700ms clear watchdog: fast D-pad moves
            // cleared the backdrop to gradient on every title
            // whose art took >700ms (boss: 加载出来又没了/跟不上).
            // Old art stays until new lands; load failure path
            // below still clears to gradient+art title.
            if (backdropWatchdog != null)
                main.removeCallbacks(backdropWatchdog);
        }
        lastBackdropUrl = want;
        if (pendingBackdrop != null) main.removeCallbacks(pendingBackdrop);
        final String u = want;
        final String fUrl = url;
        // v3.6 cached backdrop swaps THIS frame together with logo/
        // meta (atomic); uncached keeps old art until new lands.
        Bitmap hitBmp = u.isEmpty() ? null : backdropBmpCache.get(u);
        if ((hitBmp == null || hitBmp.isRecycled()) && !u.isEmpty())
            hitBmp = posters.cachedHero(u, landscape); // v8.22.05
        if (hitBmp != null && !hitBmp.isRecycled()
                && (BackdropView.isHiResLandscape(
                        hitBmp.getWidth(), hitBmp.getHeight())
                    || BackdropView.isHiResPortrait(
                        hitBmp.getWidth(), hitBmp.getHeight())
                    || u.equals(fUrl))) {
            heroBackdrop.setAlpha(1f);
            // v8.22.06 cache hit = same frame, NO animation:
            // 260ms crossfade restarted every keypress during
            // fast switching, old face never finished exiting
            // (boss: 来回切换仍不流畅/叠影). Rank guard inside.
            if (!heroBackdrop.setBitmapFor(key, hitBmp)) {
                lookupTmdbArt(title, year, url, slide);
                return;
            }
            heroBackdropBmp = hitBmp;
            backdropAppliedKey = key;
            backdropLandscapeShown = BackdropView.isHiResLandscape(
                    hitBmp.getWidth(), hitBmp.getHeight());
        } else if (u.isEmpty()) {
            // no landscape art known yet: gradient + art title
            // NOW (no previous drama, no portrait blur); TMDB
            // lookup below fills it in when it lands.
            if (heroBackdrop.setBitmapFor(key, null)) {
                heroBackdropBmp = null;
                backdropLandscapeShown = false;
            }
            backdropAppliedKey = key;
        } else {
            pendingBackdrop = () -> {
                if (!u.equals(lastBackdropUrl)) return;
                if (u.isEmpty()) {
                    if (heroBackdrop.setBitmapFor(key, null))
                        heroBackdropBmp = null;
                    return;
                }
                // preload fully, then one atomic swap (old art
                // stays on screen until the new bitmap lands)
                posters.loadHero(u, landscape, bmp -> {
                    if (bmp == null || !(BackdropView
                            .isHiResLandscape(bmp.getWidth(),
                                    bmp.getHeight())
                            || BackdropView.isHiResPortrait(
                                    bmp.getWidth(), bmp.getHeight())
                            || bmp.getWidth() >= 200)) { // v8.21.24 any real cover draws fit-right, never blank
                        if (!u.equals(lastBackdropUrl)) return;
                        // v8.21.08 fail fast + switch source:
                        // landscape download failed/timed out ->
                        // Douban hi-res portrait now, not 65s wait
                        String dart = doubanArtCache.get(key);
                        if (landscape && dart != null
                                && !dart.isEmpty()
                                && !dart.equals(u)
                                && key.equals(lastBackdropKey)) {
                            lastBackdropUrl = dart;
                            posters.loadHero(dart, false, pb -> {
                                if (!dart.equals(lastBackdropUrl)
                                        || pb == null
                                        || !BackdropView
                                                .isHiResPortrait(
                                                    pb.getWidth(),
                                                    pb.getHeight()))
                                    return;
                                cacheBackdropBmp(dart, pb);
                                heroBackdropBmp = pb;
                                backdropAppliedKey = key;
                                backdropLandscapeShown = false;
                                heroBackdrop.setAlpha(1f);
                                if (!heroBackdrop.setBitmapAnimatedFor(
                                        key, pb, backdropDir()))
                                    return;
                            }, 0);
                            return;
                        }
                        // failed / low-res: gradient + art title,
                        // never blurry upscale, never prev drama.
                        if (key.equals(lastBackdropKey)) {
                            // v8.21.28 never clear a shown landscape
                            // for same title on a later failure
                            if (heroBackdrop.setBitmapFor(key, null)) {
                                heroBackdropBmp = null;
                                backdropLandscapeShown = false;
                            }
                            backdropAppliedKey = key;
                        }
                        return;
                    }
                    cacheBackdropBmp(u, bmp);
                    if (!u.equals(lastBackdropUrl)) return;
                    heroBackdrop.setAlpha(1f);
                    if (!heroBackdrop.setBitmapAnimatedFor(
                            key, bmp, backdropDir()))
                        return; // downgrade refused, keep landscape
                    heroBackdropBmp = bmp;
                    backdropAppliedKey = key;
                    backdropLandscapeShown = BackdropView
                            .isHiResLandscape(bmp.getWidth(),
                                    bmp.getHeight());
                }, 0);
            };
            pendingBackdrop.run(); // v8.21.06 no debounce, load starts this frame
        }
        // v8.9 debounce neighbour prefetch: rapid D-pad moves used
        // to fire 5 hero decodes + TMDB lookups per keypress.
        prefetchBackdropNeighbours(); // v8.21.06 now, not +120ms
        if (art == null) lookupDoubanArt(title, year, url, slide);
        lookupTmdbArt(title, year, url, slide);
    }

    private void cacheBackdropBmp(String url, Bitmap bmp) {
        if (url == null || bmp == null) return;
        backdropBmpCache.put(url, bmp);
        // v8.22.05 NEVER recycle here: same bitmap lives in
        // PosterLoader.heroMem and may be the one on screen
        // (BackdropView draws nothing for a recycled bitmap =
        // boss "前脚加载出来后脚又没了"). LRU eviction in
        // heroMem bounds memory; dropping our ref is enough.
        while (backdropBmpCache.size() > 12) {
            java.util.Iterator<java.util.Map.Entry<String, Bitmap>> it =
                    backdropBmpCache.entrySet().iterator();
            java.util.Map.Entry<String, Bitmap> eldest = it.next();
            if (eldest.getValue() == heroBackdropBmp) break;
            it.remove();
        }
    }

    /** v3.2 prefetch ±1/±2 neighbour backdrops so D-pad swaps lag-free. */
    private void prefetchBackdropNeighbours() {
        try {
            if (rows.isEmpty() || rowIdx >= rows.size()) return;
            java.util.List<Cms.Vod> vods = rows.get(rowIdx).vods;
            // v8.21.08 boss timing 65s: only selected +-2
            // backdrop downloads; rest metadata only (batch),
            // download when focus nears. Wanted set cancels
            // queued stale prefetch in PosterLoader.
            java.util.List<String> wanted =
                    new java.util.ArrayList<>();
            if (lastBackdropUrl != null
                    && !lastBackdropUrl.isEmpty())
                wanted.add(lastBackdropUrl);
            for (int d : new int[]{0, 1, -1, 2, -2}) {
                int i = colIdx + d;
                if (i < 0 || i >= vods.size()) continue;
                Cms.Vod n = vods.get(i);
                String k2 = n.name + "|" + n.year;
                String t2 = tmdbArtCache.get(k2);
                String l2 = TmdbArt.shrinkBackdrop(
                        !n.backdrop.isEmpty() ? n.backdrop
                        : t2 != null && !t2.isEmpty() ? t2 : "");
                String d2 = doubanArtCache.get(k2);
                String w2 = !l2.isEmpty() ? l2
                        : d2 != null && !d2.isEmpty() ? d2 : "";
                if (!w2.isEmpty()) wanted.add(w2);
            }
            posters.setHeroWanted(wanted);
            for (int d : new int[]{1, -1, 2, -2}) {
                int i = colIdx + d;
                if (i < 0 || i >= vods.size()) continue;
                Cms.Vod n = vods.get(i);
                lookupTmdbArt(n.name, n.year, n.pic, n.backdrop,
                        false);
                String key = n.name + "|" + n.year;
                String tmdb = tmdbArtCache.get(key);
                String land = TmdbArt.shrinkBackdrop(
                        !n.backdrop.isEmpty() ? n.backdrop
                        : tmdb != null && !tmdb.isEmpty() ? tmdb : "");
                String dart = doubanArtCache.get(key);
                final boolean isLand = !land.isEmpty();
                // v8.22.05 same want chain as setBackdrop (was:
                // land/dart only, so tposter/pic titles never
                // prefetched and always downloaded on selection)
                TmdbArt.Meta nm = tmdbMetaCache.get(key);
                String want = isLand ? land
                        : dart != null && !dart.isEmpty() ? dart
                        : nm != null && nm.poster != null
                                && !nm.poster.isEmpty() ? nm.poster
                        : n.pic != null ? n.pic : "";
                if (nm != null && nm.logo != null && !nm.logo.isEmpty())
                    posters.prefetchLarge(nm.logo); // art title too
                if (want.isEmpty() || backdropBmpCache.containsKey(want)
                        || posters.cachedHero(want, isLand) != null)
                    continue;
                final String wurl = want;
                posters.loadHero(want, isLand, bmp -> {
                    if (bmp != null && (BackdropView
                            .isHiResLandscape(bmp.getWidth(),
                                    bmp.getHeight())
                            || BackdropView.isHiResPortrait(
                                    bmp.getWidth(), bmp.getHeight())))
                        cacheBackdropBmp(wurl, bmp);
                }, 2);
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
            // v8.20.09 cached TMDB path also needs the home
            // 豆瓣 score (once per title, guarded inside)
            if (!doubanRatingCache.containsKey(key))
                lookupDoubanArt(title, year, fallbackUrl, slide);
            return;
        }
        // v8.21.21 boss timing: 瞒天劫2 TMDB查询 x5 waiting
        // 21-31s. Every focus move re-entered here and marked
        // Perf again while batchInflight silently deduped the
        // real query. Already in flight = do nothing at all.
        // v8.21.31 boss timing TMDB waits 1.6-14s whole row queued:
        // selected (full) never waits in batch queue, single lookup
        // pri0 races even if a batch chunk also has it.
        if (!full && batchInflight.contains("t" + key)) return;
        if (tmdbArtInflight.contains(key)) return;
        // v8.21.07 whole-row batch first (one relay trip per
        // chunk, selected chunk first); single lookup only as
        // fallback when batch recently failed / title not in row
        if (!full && System.currentTimeMillis() - batchFailAt > 60000
                && batchRowFor(title)) {
            return;
        }
        if (!tmdbArtInflight.add(key)) return;
        tmdbRunPri(() -> { // v8.21.06 selected jumps prefetch queue
            // v8.21.06 ROOT CAUSE (boss: other shells also query
            // TMDB): ours waited search -> images(logo) ->
            // detail(zh) -> detail(en) SERIAL relay trips
            // (~1.1s each via pages->worker->TMDB) before the
            // backdrop could show. Search alone carries
            // backdrop/rating/overview: paint from it, logo
            // upgrades async after (cached path below).
            TmdbArt.Meta meta = TmdbArt.fetchMetaLite(key2, title, year);
            main.post(() -> {
                tmdbArtInflight.remove(key);
                if (meta.isEmpty()) {
                    tmdbMissAt.put(key, System.currentTimeMillis());
                } else {
                    tmdbMissAt.remove(key);
                    TmdbArt.Meta oldM2 = tmdbMetaCache.get(key);
                    if (oldM2 != null) {
                        if (meta.logo.isEmpty()) meta.logo = oldM2.logo;
                        if (meta.backdrop.isEmpty())
                            meta.backdrop = oldM2.backdrop;
                        if (meta.poster.isEmpty()) meta.poster = oldM2.poster;
                    }
                    tmdbArtCache.put(key, meta.backdrop);
                    tmdbMetaCache.put(key, meta);
                    persistTmdbMeta();
                }
                warmTmdbImages(key);
                if (!meta.backdrop.isEmpty())
                    refreshCoverFor(key, meta.backdrop);
                Cms.Vod cur = heroVod();
                if (cur != null && (key.equals(cur.name + "|" + cur.year)
                        || DoubanArt.cleanTitle(title).equals(
                                DoubanArt.cleanTitle(cur.name)))) {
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
                // v8.20.09 boss: 豆瓣评分 shows on HOME. Old gate
                // fetched Douban only when TMDB had no backdrop
                // AND no rating, so with a TMDB rating the home
                // badge never got a Douban score. Fetch once per
                // title (cached/inflight-guarded inside) always.
                lookupDoubanArt(title, year, fallbackUrl, slide);
                // logo upgrade in background, backdrop already up
                if (full && meta.id > 0 && meta.logo.isEmpty())
                    lookupTmdbArt(title, year, fallbackUrl, slide, true);
            });
        }, full ? 0 : 5);
    }

    /** v3.6 persist TMDB meta cache (survives restart). */
    private Runnable pendingPersistMeta;
    private void persistTmdbMeta() {
        // v8.21.06 coalesce: was serialize+write on EVERY lookup
        if (pendingPersistMeta != null)
            main.removeCallbacks(pendingPersistMeta);
        pendingPersistMeta = this::persistTmdbMetaNow;
        main.postDelayed(pendingPersistMeta, 3000);
    }
    private void persistTmdbMetaNow() {
        try { // v8.21.06 douban long-term cache alongside TMDB
            StringBuilder db = new StringBuilder("[");
            int dn = 0;
            java.util.Set<String> dbKeys =
                    new java.util.LinkedHashSet<>(doubanArtCache.keySet());
            dbKeys.addAll(doubanRatingCache.keySet());
            for (String dbk : dbKeys) {
                if (dn >= 800) break;
                if (dn++ > 0) db.append(',');
                db.append("{\"k\":\"").append(Json.escape(dbk))
                  .append("\",\"p\":\"").append(Json.escape(
                          doubanArtCache.getOrDefault(dbk, "")))
                  .append("\",\"r\":\"").append(Json.escape(
                          doubanRatingCache.getOrDefault(dbk, "")))
                  .append("\",\"s\":\"").append(Json.escape(
                          doubanSummaryCache.getOrDefault(dbk, "")))
                  .append("\"}");
            }
            store.setDoubanCache(db.append(']').toString());
        } catch (Throwable ignored) {}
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
        // v8.21.08 NO backdrop download here: batchRow called
        // this for all 30 titles -> 30 hero downloads queued
        // ahead of the selected one (65s wait). Metadata is
        // cached; backdrop image downloads only for
        // selected+-2 (setBackdrop/prefetchBackdropNeighbours).
        TmdbArt.Meta m = tmdbMetaCache.get(key);
        if (m == null) return;
        if (!m.logo.isEmpty()) posters.prefetchLarge(m.logo);
    }

    /** v3.6 on category load: prefetch TMDB meta+logo+backdrop for
     *  the first 12 titles in parallel (bounded tmdbPool=4). Cached
     *  titles only warm images; no key -> nothing fetched. */
    private void prefetchTmdbFirst12(java.util.List<Cms.Vod> vods) {
        batchRow(vods); // v8.21.07 whole row, chunked batch
    }

    /** v8.21.07 batch the current row if it contains title. */
    private boolean batchRowFor(String title) {
        try {
            if (rows.isEmpty()) return false;
            java.util.List<Cms.Vod> vods =
                    rows.get(Math.max(0, Math.min(rowIdx,
                            rows.size() - 1))).vods;
            for (Cms.Vod v : vods)
                if (v != null && title.equals(v.name)) {
                    batchRow(vods); return true;
                }
        } catch (Throwable ignored) {}
        return false;
    }

    /** v8.21.07 ROOT FIX for boss timing (TMDB 5596ms + Douban
     *  2378ms single title, rest queued): whole row in chunked
     *  batch relay trips. Selected+-2 TMDB chunk first (pri 0),
     *  remaining TMDB chunks next, Douban chunks last (slow leg
     *  server-side, must not block backdrop). Cached titles are
     *  skipped (long-term caches hit instantly). */
    private void batchRow(java.util.List<Cms.Vod> vods) {
        if (vods == null || vods.isEmpty()) return;
        int rid = System.identityHashCode(vods);
        if (rid != batchRowId) { batchRowId = rid; batchGen++; }
        if (TmdbArt.effectiveKey(store.tmdbKey()).isEmpty()) return;
        int n = Math.min(30, vods.size());
        int sel = Math.max(0, Math.min(colIdx, n - 1));
        java.util.List<Integer> order = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        order.sort((a, b) -> Integer.compare(
                Math.abs(a - sel), Math.abs(b - sel)));
        java.util.List<String[]> needT = new java.util.ArrayList<>();
        java.util.List<String[]> needD = new java.util.ArrayList<>();
        java.util.Set<String> seenKeys = new java.util.HashSet<>();
        for (int i : order) {
            if (Math.abs(i - sel) > 2) continue; // v8.21.31 selected+-2 only
            Cms.Vod v = vods.get(i);
            if (v == null || v.name == null
                    || v.name.trim().isEmpty()) continue;
            String key = v.name + "|" + v.year;
            if (!seenKeys.add(key)) continue; // dup title in row
            String[] item = {v.name, v.year == null ? "" : v.year};
            if (tmdbMetaCache.containsKey(key)) {
                warmTmdbImages(key);
            } else {
                Long miss = tmdbMissAt.get(key);
                boolean missRecent = miss != null
                        && System.currentTimeMillis() - miss < 300000;
                // v8.21.23 boss timing TMDB waits 3.6-14.5s: whole
                // 30-title row queued serial chunks ahead of the
                // selected title. Nearest 10 only; farther titles
                // batch when focus nears them.
                if (!missRecent && needT.size() < 4
                        && batchInflight.add("t" + key))
                    needT.add(item);
            }
            if (needD.size() < 4
                    && !doubanRatingCache.containsKey(key)
                    && !doubanArtInflight.contains(key)
                    && batchInflight.add("d" + key))
                needD.add(item);
        }
        // TMDB chunks: first 5 nearest, then 10s
        int idx = 0; boolean first = true;
        while (idx < needT.size()) {
            int sz = first ? Math.min(3, needT.size()) : 7; // v8.21.30 selected first, smaller chunk returns sooner
            java.util.List<String[]> chunk = new java.util.ArrayList<>(
                    needT.subList(idx, Math.min(needT.size(), idx + sz)));
            submitBatchChunk(chunk, true, first ? 0 : 3);
            idx += sz; first = false;
        }
        // v8.21.13 boss timing: Douban batch always failed
        // after 5004/5005ms then fell back to singles that
        // take 39-451ms. Batch is harmful for Douban: go
        // straight to parallel single lookups (bounded
        // meta pool, cache hits instant), nearest first.
        for (String[] it : needD) {
            batchInflight.remove("d" + it[0] + "|" + it[1]);
            lookupDoubanArt(it[0], it[1], "", "");
        }
    }

    private void submitBatchChunk(java.util.List<String[]> chunk,
                                  boolean tmdb, int pri) {
        final int gen = batchGen;
        try {
            batchExec.execute(() -> {
                if (gen != batchGen) {
                    // stale row chunk: skip, free inflight marks
                    for (String[] it : chunk)
                        batchInflight.remove((tmdb ? "t" : "d")
                                + it[0] + "|" + it[1]);
                    return;
                }
                TmdbArt.BatchResult br = TmdbArt.fetchBatch(
                        chunk, tmdb, !tmdb,
                        TmdbArt.effectiveKey(store.tmdbKey()));
                java.util.List<TmdbArt.BatchItem> res =
                        br == null ? null : br.items;
                main.post(() -> {
                    // v8.21.11 label travels with the result
                    // (global lastRelay mislabeled Douban chunks
                    // as TMDB direct wins in boss timing)
                    for (String[] it : chunk)
                        batchInflight.remove((tmdb ? "t" : "d")
                                + it[0] + "|" + it[1]);
                    java.util.Set<String> resolved =
                            new java.util.HashSet<>();
                    if (res != null)
                        for (TmdbArt.BatchItem b : res) {
                            applyBatchItem(b, tmdb);
                            resolved.add(b.title + "|" + b.year);
                        }
                    // partial success first; ONLY missing titles
                    // fall back, all submitted in parallel
                    // (lookup pools), never serial white-wait
                    java.util.List<String[]> missing =
                            new java.util.ArrayList<>();
                    for (String[] it : chunk)
                        if (!resolved.contains(it[0] + "|" + it[1]))
                            missing.add(it);
                    if (!missing.isEmpty()) {
                        batchFailAt = System.currentTimeMillis();
                        for (String[] it : missing) {
                            if (tmdb) lookupTmdbArt(it[0], it[1], "", "",
                                    false);
                            else lookupDoubanArt(it[0], it[1], "", "");
                        }
                        if (res == null || res.isEmpty()) return;
                    }
                    persistTmdbMeta();
                    Cms.Vod cur = heroVod();
                    if (cur != null) updateHero();
                });
            });
        } catch (Throwable ignored) {}
    }

    private void applyBatchItem(TmdbArt.BatchItem b, boolean tmdb) {
        String key = b.title + "|" + b.year;
        if (tmdb) {
            if (b.meta == null || b.meta.isEmpty()) {
                tmdbMissAt.put(key, System.currentTimeMillis());
            } else {
                tmdbMissAt.remove(key);
                // v8.21.30 art stability: batch result must not
                // wash out a settled logo/backdrop with empty.
                TmdbArt.Meta oldM = tmdbMetaCache.get(key);
                if (oldM != null) {
                    if (b.meta.logo.isEmpty()) b.meta.logo = oldM.logo;
                    if (b.meta.backdrop.isEmpty())
                        b.meta.backdrop = oldM.backdrop;
                    if (b.meta.poster.isEmpty()) b.meta.poster = oldM.poster;
                }
                tmdbArtCache.put(key, b.meta.backdrop);
                tmdbMetaCache.put(key, b.meta);
                warmTmdbImages(key);
                if (!b.meta.backdrop.isEmpty())
                    refreshCoverFor(key, b.meta.backdrop);
                else if (!b.meta.poster.isEmpty())
                    refreshCoverFor(key, b.meta.poster);
                Cms.Vod curB = heroVod();
                if (curB != null && key.equals(curB.name + "|" + curB.year)
                        && !backdropLandscapeShown)
                    lastBackdropUrl = null; // v8.21.23 portrait upgrade
            }
        } else {
            doubanArtCache.put(key, b.doubanPoster);
            if (!b.doubanPoster.isEmpty())
                refreshCoverFor(key, b.doubanPoster);
            if (!b.doubanRating.isEmpty()) {
                doubanRatingCache.put(key, b.doubanRating);
                doubanRatingCache.put(DoubanArt.cleanTitle(b.title)
                        + "|" + b.year, b.doubanRating);
            }
            if (!b.doubanSummary.isEmpty())
                doubanSummaryCache.put(key, b.doubanSummary);
            String tm = tmdbArtCache.get(key);
            Cms.Vod cur = heroVod();
            if (cur != null && key.equals(cur.name + "|" + cur.year)
                    && (tm == null || tm.isEmpty())
                    && !b.doubanPoster.isEmpty()
                    && !backdropLandscapeShown)
                lastBackdropUrl = null; // portrait fallback re-eval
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
            // v8.20.03 boss wants 豆瓣 rating too: fetch once per
            // title (cached) even when TMDB art exists
            String dk = title + "|" + (year == null ? "" : year);
            // v8.21.06 both rating AND hi-res portrait cached
            // (restored long-term cache) -> skip; rating alone
            // must not block the portrait fallback fill
            if (doubanRatingCache.containsKey(dk)
                    && doubanArtCache.containsKey(dk)) return;
        }
        final String key = title + "|" + (year == null ? "" : year);
        // v8.22.09 boss: 豆瓣评分没了. Art-cache hit (poster
        // may be empty string) returned early even when the
        // RATING was never fetched, so badge stayed gone.
        // Only skip when rating is actually cached; a miss
        // retries after 10 min instead of never.
        String cachedRating = doubanRatingCache.get(key);
        if (cachedRating != null && !cachedRating.isEmpty()
                && doubanArtCache.containsKey(key)) return;
        Long missAt = doubanMissAt.get(key);
        if (missAt != null
                && System.currentTimeMillis() - missAt < 600000
                && doubanArtCache.containsKey(key)) return;
        if (doubanArtInflight.contains(key)) return;
        // v8.21.13 Douban: direct parallel single lookup
        // (batch leg failed at 5s in boss timing, singles
        // are 39-451ms). No batch diversion.
        if (!doubanArtInflight.add(key)) return;
        tmdbRunPri(() -> { // v8.21.06 selected-title priority
            DoubanArt.Info info = DoubanArt.fetchInfo(title, year);
            main.post(() -> {
                doubanArtInflight.remove(key);
                doubanArtCache.put(key, info.poster);
                if (!info.poster.isEmpty())
                    refreshCoverFor(key, info.poster);
                if (info.rating.isEmpty())
                    doubanMissAt.put(key, System.currentTimeMillis());
                else doubanMissAt.remove(key);
                if (!info.rating.isEmpty()) {
                    doubanRatingCache.put(key, info.rating);
                    doubanRatingCache.put(DoubanArt.cleanTitle(title)
                            + "|" + (year == null ? "" : year),
                            info.rating);
                }
                if (!info.summary.isEmpty())
                    doubanSummaryCache.put(key, info.summary);
                persistTmdbMeta(); // v8.21.06 douban cache to disk (debounced)
                Cms.Vod cur = heroVod();
                if (cur != null && key.equals(cur.name + "|" + cur.year)) {
                    // v8.21.05 Douban hi-res portrait is the home
                    // backdrop fallback when no TMDB landscape.
                    String tm = tmdbArtCache.get(key);
                    if ((tm == null || tm.isEmpty())
                            && (cur.backdrop == null
                                || cur.backdrop.isEmpty())
                            && !info.poster.isEmpty()
                            && !backdropLandscapeShown)
                        lastBackdropUrl = null; // re-evaluate want
                    updateHero();
                }
                if (idleShowing && key.equals(idleCurKey)) {
                    Cms.Vod iv = idleCurrentVod();
                    if (iv != null) applyIdleText(iv);
                }
            });
        }, 1);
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
                    Glass.themed(0xFFB9CBE4));
            item.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView label = tv(railNames.get(i), 13, Glass.themed(0xFFDCE9FA), false);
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
            dotBg.setColor(Glass.accent1());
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
                railWrap.setBackgroundColor(Glass.themed(0x00000000));
            } else {
                railWrap.setPadding(dp(16), dp(20), dp(8), dp(16));
                railWrap.setBackgroundColor(Glass.themed(0x00000000));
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
        g.setColors(new int[]{Glass.withAlpha(Glass.accent1(),0x66), Glass.withAlpha(Glass.accent1(),0x1A), Glass.withAlpha(Glass.accent1(),0)});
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
                        sel ? Glass.themed(0xFFFFFFFF) : Glass.themed(0xFF9FB6D4));
            }
            if (item.getChildCount() > 1
                    && item.getChildAt(1) instanceof TextView) {
                TextView t = (TextView) item.getChildAt(1);
                t.setTextColor(sel ? Glass.themed(0xFFFFFFFF) : Glass.themed(0xFFB9CBE4));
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
        main.postDelayed(this::prefetchAdjacentNow, 250); // v8.21.06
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
            main.postDelayed(pendingRailLoad, 60); // v8.21.06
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

    /** v8.20.08 history/favorites viewport: bounded height
     *  under the hero + clipping, so grid cards can never
     *  paint over the hero/top bar (boss photo: rows cut at
     *  top, hero text overlapped). Home single row keeps
     *  wrap-content bottom anchoring. */
    private void applyRowsViewport() {
        if (rowsScroll == null) return;
        boolean records = !recordsMode.isEmpty();
        ViewGroup.LayoutParams lp = rowsScroll.getLayoutParams();
        if (lp == null) return;
        // v8.20.09 ROOT CAUSE history still topped out (boss
        // photo): v8.20.08 set height=302dp but the parent
        // LinearLayout has a weight-1 spacer above and rowsScroll
        // itself kept weight 0 / wrap semantics in a MATCH_PARENT
        // column whose hero+spacer+302 exceeded the screen, so
        // the column measured rowsScroll taller than 302 and the
        // grid painted over the hero. Also clip was only set on
        // rowsScroll/rowsBox while every ancestor (right column,
        // content, home root) has clipChildren=false for the
        // home wave, so scaled cards escaped upward.
        // Fix: records mode gives rowsScroll a real bounded
        // slot (height 0 + weight 1 = exactly the space under
        // the hero, layout preserved, focus row never tops
        // out) and clips at rowsScroll AND its parent chain
        // segment; home restores wrap + no clip for the wave.
        // v8.20.10 ROOT CAUSE history cut: spacer (weight 1)
        // and rowsScroll (weight 1) split the space under the
        // hero, so the grid slot was ~half a row and cards
        // were cut. Records: spacer gone, grid gets the full
        // remaining height = previous layout (one full row +
        // next row peek), scrolling keeps that layout.
        if (homeSpacer != null)
            homeSpacer.setVisibility(records
                    ? View.GONE : View.VISIBLE);
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams ll =
                    (LinearLayout.LayoutParams) lp;
            if (records) {
                ll.height = 0;
                ll.weight = 1f;
            } else {
                ll.height =
                        ViewGroup.LayoutParams.WRAP_CONTENT;
                ll.weight = 0f;
            }
            rowsScroll.setLayoutParams(ll);
        }
        rowsScroll.setClipChildren(records);
        rowsScroll.setClipToPadding(records);
        if (rowsBox != null) {
            rowsBox.setClipChildren(records);
            rowsBox.setClipToPadding(records);
            // top padding = one row's breathing room so the
            // focused row keeps its slot instead of the very top
            rowsBox.setPadding(0, records ? dp(6) : 0, 0, dp(10));
        }
        ViewParent par = rowsScroll.getParent();
        if (par instanceof ViewGroup)
            ((ViewGroup) par).setClipChildren(records);
        if (!records) rowsScroll.scrollTo(0, 0);
    }

    private void renderRows() {
        applyStoredFilter();
        paintMoreBtn();
        // v3.2 load does NOT reset idle: 5s counts from last keypress
        applyRowsViewport();
        int keepScrollY = rowsScroll == null ? 0
                : (!recordsMode.isEmpty()
                        ? rowsScroll.getScrollY() : 0);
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
                    44, Glass.themed(0xFF7FA8D8), true);
            icon.setGravity(Gravity.CENTER);
            emptyBox.addView(icon);
            TextView empty = tv("favorites".equals(recordsMode)
                    ? "还没有收藏\n\n在详情页点「收藏」，喜欢的剧会出现在这里"
                    : "还没有观看历史\n\n看过的剧会出现在这里，下次接着看",
                    17, Glass.themed(0xFF9FB6D8), false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            empty.setPadding(0, dp(12), 0, 0);
            emptyBox.addView(empty);
            TextView b = tv("回到推荐", 17, Glass.themed(0xFFFFFFFF), true);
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
                    17, Glass.themed(0xFF9FB6D8), false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            emptyBox.addView(empty);
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER);
        btnRow.setClipChildren(false);
        btnRow.setClipToPadding(false);
            LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            brp.topMargin = dp(22);
            String[] labels = currentApi() == null
                    ? new String[]{"去添加接口"}
                    : new String[]{"刷新", "接口诊断", "换接口"};
            for (String label : labels) {
                TextView b = tv(label, 17, Glass.themed(0xFFFFFFFF), true);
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
            int renderN = Math.min(r.vods.size(), 12); // v8.20.07 visible first, rest appended post-frame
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
        // v8.20.07 append remaining cards after first frame so
        // category switch paints instantly (was 28 cards sync)
        if (!rows.isEmpty() && !rowCardViews.isEmpty()
                && rowCardViews.get(0).size() < rows.get(0).vods.size()) {
            final Row fr = rows.get(0);
            main.postDelayed(() -> {
                if (!rows.isEmpty() && rows.get(0) == fr
                        && !rowCardViews.isEmpty()
                        && rowCardViews.get(0).size() < fr.vods.size())
                    appendRowCards(fr, rowCardViews.get(0).size());
            }, 450); // v8.21.06 visible covers first
        }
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
                toastCentered("已切换到「" + apis.get(next).name + "」");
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
            for (int i = Math.max(0, colIdx - 3);
                    i < Math.min(vods.size(), colIdx + 11); i++)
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

    /** v8.20.08 cover border: subtle thin frame on every
     *  cover (boss: 不明显), selected = bright blue thicker
     *  + glow so it is clearly distinguishable. Drawn as an
     *  overlay above the poster image (background border was
     *  hidden behind the ImageView). */
    private android.graphics.drawable.Drawable coverBorder(
            boolean sel) {
        // v8.20.09 boss: frame must hug the cover exactly.
        // Old selected frame was Glass.posterFocus: a LayerDrawable
        // whose body is inset 4dp inside a glow layer, so the blue
        // line sat INSIDE the poster edge (offset, corners cut).
        // Both states now: single stroke on the exact cover bounds,
        // same 14dp radius as the clipped poster. Unselected thin
        // subtle, selected bright blue thicker, clearly distinct.
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(Glass.themed(0x00000000));
        g.setCornerRadius(dp(14));
        if (sel) g.setStroke(Math.max(2, dp(2.5f)), Glass.accent1());
        else g.setStroke(Math.max(1, dp(1)), Glass.themed(0x40FFFFFF));
        return g;
    }

    private View posterCard(Cms.Vod v, boolean large, int cardW) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(3), dp(3), dp(3), dp(10)); // v8.18 title clear below frame
        FrameLayout posterWrap = new FrameLayout(this);
        posterWrap.setBackground(bg(Glass.themed(0x14FFFFFF), 14)); // v8.21.11 boss: transparent placeholder, no blue text box
        roundClip(posterWrap, 14);
        // v8.21.11 no placeholder text (boss): transparent frame only
        // v8.20.09 boss: search covers = home cover size/ratio
        // (portrait poster), never square/wide. large=false used
        // a fixed 170dp height while the card stretched to the
        // wide result column -> landscape/square covers.
        final int coverH = UiLayout.posterImageHeightDp(cardW);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(null); // v8.6 placeholder must show through
        posterWrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(coverH)));
        String coverFallback = doubanArtCache.get(v.name + "|" + v.year);
        if (coverFallback == null || coverFallback.isEmpty())
            coverFallback = tmdbArtCache.get(v.name + "|" + v.year);
        if ((coverFallback == null || coverFallback.isEmpty())
                && v.pic != null && !v.pic.isEmpty()) {
            String lv = PosterLoader.largerVariant(v.pic);
            coverFallback = lv != null && !lv.equals(v.pic) ? lv
                    : v.pic.startsWith("https://")
                    ? "http://" + v.pic.substring(8) : "";
        }
        posters.load(iv, v.pic,
                coverFallback == null ? "" : coverFallback);
        // v3.6 light fade overlay for unselected posters (paintRows)
        View dimOverlay = new View(this);
        dimOverlay.setBackgroundColor(Glass.themed(0xFFFFFFFF));
        dimOverlay.setAlpha(0f);
        posterWrap.addView(dimOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(coverH)));
        if (!v.remarks.isEmpty()) {
            TextView badge = tv(v.remarks, 12, Glass.themed(0xFFFFFFFF), true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(bg(Glass.themed(0xB3060D1A), 9));
            badge.setTextColor(Glass.themed(0xFFFFC98A));
            badge.setSingleLine(true);
            badge.setEllipsize(TextUtils.TruncateAt.END);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.gravity = Gravity.BOTTOM | Gravity.END;
            bp.setMargins(dp(6), dp(6), dp(6), dp(6));
            posterWrap.addView(badge, bp);
        }
        if (!v.score.isEmpty() && !"0".equals(v.score) && !"0.0".equals(v.score)) {
            TextView score = tv(v.score, 13, Glass.themed(0xFFFFC98A), true);
            score.setPadding(dp(8), dp(3), dp(8), dp(3));
            score.setBackground(bg(Glass.themed(0xB3060D1A), 8));
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.gravity = Gravity.TOP | Gravity.START;
            sp.setMargins(dp(6), dp(6), dp(6), dp(6));
            posterWrap.addView(score, sp);
        }
        View borderView = new View(this);
        borderView.setBackground(coverBorder(false));
        // exact cover bounds: fills posterWrap, whose height is
        // set by the cover image below (wrap_content of coverH)
        posterWrap.addView(borderView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        card.addView(posterWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(coverH)));
        TextView name = tv(v.name, large ? 15 : 14, Glass.themed(0xFFFFFFFF), true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setShadowLayer(3f, 0, 1f, Glass.themed(0xCC000000));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(12); // v8.18 fully below focus frame
        card.addView(name, np);
        card.setTag(new View[]{iv, dimOverlay, name, posterWrap, borderView}); // v3.6 dim parts + v8.20.08 border
        if (!large) {
            TextView metaTv = tv(joinMeta(v.year, v.area, v.typeName), 13, Glass.themed(0xFF9FB6D8), false);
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
                        new int[]{Glass.withAlpha(Glass.shade(Glass.baseColor(),1.4f),0x8C), Glass.withAlpha(Glass.baseColor(),0x8C)});
                g.setCornerRadius(dp(16));
                g.setStroke(Math.max(2, dp(1.5f)), Glass.themed(0xE6040A14));
                chip.setBackground(g);
            }
            chip.setScaleX(sel ? 1.06f : 1f);
            chip.setScaleY(sel ? 1.06f : 1f);
            if (chip.getChildCount() > 0
                    && chip.getChildAt(0) instanceof RailIconView)
                ((RailIconView) chip.getChildAt(0)).setIcon(
                        RailIconView.kindFor(TOP_ENTRIES[i][1],
                                TOP_ENTRIES[i][0]),
                        sel ? Glass.themed(0xFFFFFFFF) : Glass.themed(0xFFB9CBE4));
            if (chip.getChildCount() > 1
                    && chip.getChildAt(1) instanceof TextView) {
                TextView t = (TextView) chip.getChildAt(1);
                String label = TOP_ENTRIES[i][0];
                if ("@settings".equals(TOP_ENTRIES[i][1]) && hasUpdate())
                    label = "设置 ●";
                t.setText(label);
                t.setTextColor(sel ? Glass.themed(0xFFFFFFFF) : Glass.themed(0xFFDCE9FA));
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
        paintMoreBtn();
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
        // v8.20.06 no animator cancels / alpha sets when already
        // in final state (was 3 cancels x19 cards per keypress)
        if (iv.getAlpha() != UiLayout.POSTER_FULL_ALPHA)
            iv.setAlpha(UiLayout.POSTER_FULL_ALPHA);
        if (parts[1].getAlpha() != 0f) parts[1].setAlpha(0f);
        if (parts[2].getAlpha() != 1f) parts[2].setAlpha(1f);
    }

    private boolean railFaded = false;
    private void paintRailFade() {
        boolean fade = focusZone != 0;
        if (railWrap == null || fade == railFaded) return;
        railFaded = fade;
        railWrap.animate().alpha(fade ? UiLayout.RAIL_FADE_ALPHA : 1f)
                .setDuration(UiLayout.RAIL_FADE_MS).start();
    }

    private void setCardFocus(View c, boolean sel) {
        // v8.20.06 only swap background on state change: was
        // allocating a new GradientDrawable for ~19 cards on
        // EVERY keypress (alloc + invalidate storm)
        Object tag = c.getTag();
        if (tag instanceof View[] && ((View[]) tag).length > 3) {
            View wrap = ((View[]) tag)[3];
            if (Boolean.valueOf(sel).equals(wrap.getTag())) return;
            wrap.setTag(Boolean.valueOf(sel));
            wrap.setBackground(bg(Glass.themed(0x14FFFFFF), 14)); // v8.21.11 transparent placeholder
            if (((View[]) tag).length > 4)
                ((View[]) tag)[4].setBackground(coverBorder(sel));
            // v8.22.04 selected card title flows if truncated
            if (((View[]) tag)[2] instanceof TextView)
                Glass.marquee((TextView) ((View[]) tag)[2], sel);
        }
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
                    setCardFocus(c, sel && focusZone == 2);
                    float ts = sel && focusZone == 2 ? 1.06f : 1f;
                    paintCardDim(c, sel);
                    // v8.21.05 only animate cards whose scale
                    // actually changes (was: animator per card
                    // in the whole grid on every keypress)
                    if (Math.abs(c.getScaleX() - ts) > 0.001f)
                        c.animate().scaleX(ts).scaleY(ts)
                                .translationY(0f).setDuration(160).start();
                    c.setTranslationZ(sel && focusZone == 2 ? dp(14) : 0);
                }
            }
            if (focusZone == 2 && rowIdx < rowBoxes.size()) {
                // v8.20.07 history/favorites: keep layout, hero
                // stays; scroll MINIMALLY only to reveal focused
                // row, never push it to very top (was top-16)
                View rowBox = rowBoxes.get(rowIdx);
                rowsScroll.post(() -> {
                    int cur = rowsScroll.getScrollY();
                    int vh = rowsScroll.getHeight();
                    int top = rowBox.getTop(), bot = rowBox.getBottom();
                    int target = cur;
                    // focused row keeps its slot: scroll by
                    // exactly the overflow, row never tops out
                    // v8.20.09: keep a full inset above the
                    // focused row (never flush to screen top);
                    // scroll only by the overflow amount
                    if (bot + dp(12) > cur + vh)
                        target = bot + dp(12) - vh;
                    else if (top - dp(28) < cur)
                        target = Math.max(0, top - dp(28));
                    if (target != cur)
                        rowsScroll.smoothScrollTo(0, target);
                });
            }
            return;
        }
        // v2.5 lazy-append next chunk before focus reaches rendered end
        if (!rows.isEmpty() && !rowCardViews.isEmpty()) {
            int rendered = rowCardViews.get(0).size();
            // v8.22.06 append earlier: fast key repeat outran
            // the -6 trigger, focus entered unrendered/blank cards
            if (colIdx >= rendered - 10 && rendered < rows.get(0).vods.size())
                appendRowCards(rows.get(0), rendered);
        }
        for (int ri = 0; ri < rowCardViews.size(); ri++) {
            List<View> cards = rowCardViews.get(ri);
            // v8.9 only repaint the visible window per keypress
            // (was: every card in the row, animators + drawables)
            // v8.21.11 boss: BACK to rail -> whole row glides
            // back to origin layout; wave reset must cover
            // every rendered card, not just the focus window
            // (cards outside it kept their wave offset = jump).
            int lo = focusZone == 2 && ri == rowIdx
                    ? Math.max(0, colIdx - 6) : 0;
            int hi = focusZone == 2 && ri == rowIdx
                    ? Math.min(cards.size(), colIdx + 7) : cards.size();
            for (int ci = lo; ci < hi; ci++) {
                View c = cards.get(ci);
                boolean sel = ri == rowIdx && ci == colIdx;
                paintCardDim(c, sel);
                setCardFocus(c, sel && focusZone == 2);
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
                if (focusZone != 2) {
                    // silky origin reset, only cards actually
                    // displaced animate (rail browsing after
                    // reset does not restart animators)
                    if (Math.abs(c.getTranslationY() - targetY) > 0.5f
                            || Math.abs(c.getScaleX() - targetS) > 0.001f)
                        c.animate().translationY(targetY)
                                .scaleX(targetS).scaleY(targetS)
                                .setDuration(320).start();
                } else if (Math.abs(dist) > 3) {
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
        // v8.22.06 boost on-screen covers ahead of queued
        // offscreen appended cards (whole-row blank fix)
        if (focusZone == 2 && rowIdx < rowCardViews.size()) {
            List<View> cards = rowCardViews.get(rowIdx);
            for (int ci = Math.max(0, colIdx - 2);
                    ci < Math.min(cards.size(), colIdx + 7); ci++) {
                Object tag = cards.get(ci).getTag();
                if (tag instanceof View[]
                        && ((View[]) tag).length > 0)
                    posters.boostCover(((View[]) tag)[0].getTag());
            }
        }
        if (focusZone != 2) {
            // v8.21.11 row scroll glides back to origin with
            // the wave reset (was: stayed scrolled / snapped)
            for (HorizontalScrollView hs : rowScrolls)
                if (hs.getScrollX() != 0) hs.smoothScrollTo(0, 0);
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
            // v8.20.06 vertical smooth-scroll only on row change,
            // not on every LEFT/RIGHT keypress
            if (rowIdx != lastRowsScrollRow) {
                lastRowsScrollRow = rowIdx;
                View rowBox = rowBoxes.get(rowIdx);
                rowsScroll.post(() -> {
                    int top = ((View) rowBox.getParent()).getTop();
                    rowsScroll.smoothScrollTo(0,
                            Math.max(0, top - dp(46)));
                });
            }
        }
    }

    /** Append newly loaded cards to the existing row (no rebuild/flicker). */
    private boolean appendRowCards(Row r, int from) {
        if (rowBoxes.isEmpty() || rowCardViews.isEmpty()) return false;
        LinearLayout rowBox = (LinearLayout) rowBoxes.get(0);
        List<View> cards = rowCardViews.get(0);
        for (int ci = from; ci < Math.min(r.vods.size(), from + 18); ci++) { // v8.22.06 wider chunk
            View card = posterCard(r.vods.get(ci), true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    dp(posterCardWidthDp()),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            rowBox.addView(card, lp);
            cards.add(card);
        }
        if (cards.size() < r.vods.size()) { // v8.21.06 chunked append
            final Row fr = r;
            main.postDelayed(() -> {
                if (!rows.isEmpty() && rows.get(0) == fr
                        && !rowCardViews.isEmpty()
                        && colIdx < rowCardViews.get(0).size() + 6)
                    appendRowCards(fr, rowCardViews.get(0).size());
            }, 450);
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
            Cms.Page p = (r.filterExtend != null
                    ? SpiderEngine.get(this).categoryFiltered(
                            api, r.typeId, nextPage, r.filterExtend,
                            SpiderEngine.CALL_TIMEOUT_MS)
                    : SpiderEngine.get(this).category(
                            api, r.typeId, nextPage,
                            SpiderEngine.CALL_TIMEOUT_MS)).page;
            if (r.filterExtend != null && r.filterLocalSel != null
                    && r.filterLocalSel.length == 5 && p != null)
                enrichMeta(p.list);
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
                if (r.allVods != null) {
                    r.allVods.addAll(p.list);
                    int[] sel = r.filterLocalSel != null
                            ? r.filterLocalSel
                            : filterApplied.get(
                                    railTypeIds.get(railIdx));
                    if (sel != null && sel.length == 5)
                        for (Cms.Vod v : p.list)
                            if (filterMatch(v, sel)) r.vods.add(v);
                    else if (sel != null) r.vods.addAll(p.list);
                    else r.vods.addAll(p.list);
                } else r.vods.addAll(p.list);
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

    /** v8.21.04 boss: ALL small tips bottom-center, always.
     *  toast() itself enforces position so no call site can
     *  drift to a corner again. */
    private void toastCentered(String msg) { toast(msg); }

    private void toast(String msg) {
        if (toastView.getLayoutParams()
                instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams tp =
                    (FrameLayout.LayoutParams)
                            toastView.getLayoutParams();
            tp.gravity = Gravity.BOTTOM
                    | Gravity.CENTER_HORIZONTAL;
            tp.bottomMargin = dp(56);
            tp.leftMargin = 0; tp.rightMargin = 0;
            toastView.setLayoutParams(tp);
        }
        toastView.setBackground(Glass.pill(this, 24));
        toastView.bringToFront();
        toastView.setText(Glass.colorZeroTv(msg,
                store == null ? 6 : store.iconIdx()));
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
        Gateway.openVod(this, v, siteKey);
    }

    /** v8.0 folder （网盘目录等）: load sub-category into the row. */
    private void openFolder(Cms.Vod folder, Store.Api api) {
        if (api == null) return;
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
        if (rowsScroll != null) rowsScroll.scrollTo(0, 0);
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
        idleView.setBackgroundColor(Glass.themed(0xFF05080F));
        // v8.6 BackdropView: landscape full-bleed, portrait =
        // blurred fill + centered COMPLETE poster (was CENTER_CROP
        // giant torso, complete-poster layer was always GONE).
        idleBlur = new BackdropView(this);
        idleBlur.setCenterPortrait(true);
        idleBlur.setAlpha(1f); // v8.22.06 no half-alpha ghost layer
        idleView.addView(idleBlur, match());
        idleBlurNext = new BackdropView(this);
        idleBlurNext.setCenterPortrait(true);
        idleBlurNext.setAlpha(0f);
        idleView.addView(idleBlurNext, match());
        // v8.6 frameless clock top-right: text + shadow only
        idleClockView = tv("", 20, Glass.themed(0xFFFFFFFF), true);
        idleClockView.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
        idleClockView.setSingleLine(true);
        idleClockView.setEllipsize(null);
        idleClockView.setBackground(null);
        idleClockView.setShadowLayer(8f, 0, 2f, Glass.themed(0xE6000000));
        idleClockView.setPadding(dp(12), dp(6), dp(12), dp(6));
        FrameLayout.LayoutParams idleClockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        idleClockLp.gravity = Gravity.TOP | Gravity.END;
        idleClockLp.setMargins(0, dp(18), dp(28), 0);
        idleView.addView(idleClockView, idleClockLp);
        updateClock();
        LinearLayout text = new LinearLayout(this);
        idleTextBox = text; // v8.22.07 was wrongly the HOME hero text
        text.setOrientation(LinearLayout.VERTICAL);
        text.setGravity(Gravity.CENTER_HORIZONTAL); // v8.20.08 boss: centered
        // v3.6 idle title logo art (same as hero), text fallback
        idleLogo = new ImageView(this);
        idleLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        idleLogo.setAdjustViewBounds(true);
        idleLogo.setVisibility(View.GONE);
        LinearLayout.LayoutParams idleLogoLp = new LinearLayout.LayoutParams(
                dp(460), dp(88)); // v3.7 idle logo enlarged
        idleLogoLp.gravity = Gravity.CENTER_HORIZONTAL;
        text.addView(idleLogo, idleLogoLp);
        idleTitle = tv("", 40, Glass.themed(0xFFFFE9C4), true);
        idleTitle.setTypeface(Typeface.DEFAULT_BOLD); // v8.6 art-font fallback
        idleTitle.getPaint().setFakeBoldText(true);
        idleTitle.setLetterSpacing(0f); idleTitle.setGravity(Gravity.CENTER);
        idleTitle.setShadowLayer(7f, 0, 2f, Glass.themed(0xDD000000));
        idleTitle.setSingleLine(true);
        idleTitle.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(idleTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout idleMetaRow = new LinearLayout(this);
        idleMetaRow.setOrientation(LinearLayout.HORIZONTAL);
        idleMetaRow.setGravity(Gravity.CENTER);
        idleMetaRow.setPadding(0, dp(2), 0, 0); // tight vertical
        idleMeta = tv("", 16, Glass.themed(0xFFDCE9FA), false);
        idleMeta.setGravity(Gravity.CENTER); idleMeta.setLetterSpacing(0f);
        idleMeta.setSingleLine(true);
        idleMeta.setEllipsize(TextUtils.TruncateAt.END);
        // v8.22.07 meta weight=1 + fixed badge slots. v8.22.06
        // fixed 640+104+104+margins=866dp exceeded the safe
        // width (960-128) -> MOVIE DB badge clipped at right
        // edge, meta clipped at left (boss photo).
        // v8.22.08 badges beside meta text, group centered.
        idleMeta.setMaxWidth(dp(560));
        idleMetaRow.addView(idleMeta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        // v3.7 idle rating as MOVIE DB / 豆瓣 badge icon chip
        idleRating = tv("", 12, Glass.themed(0xFFFFFFFF), true);
        idleRating.setGravity(Gravity.CENTER);
        idleRating.setSingleLine(true);
        idleRating.setPadding(dp(9), dp(3), dp(9), dp(3));
        idleRating.setBackground(bg(Glass.themed(0xE601B4E4), 5));
        idleRating.setVisibility(View.GONE);
        idleRating.setMinWidth(dp(84));
        LinearLayout.LayoutParams idleRateLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        idleRateLp.leftMargin = dp(10);
        idleMetaRow.addView(idleRating, idleRateLp);
        idleRating2 = tv("", 12, Glass.themed(0xFFFFFFFF), true);
        idleRating2.setGravity(Gravity.CENTER);
        idleRating2.setSingleLine(true);
        idleRating2.setPadding(dp(9), dp(3), dp(9), dp(3));
        idleRating2.setBackground(bg(Glass.themed(0xE601B4E4), 5));
        idleRating2.setVisibility(View.GONE);
        idleRating2.setMinWidth(dp(104));
        LinearLayout.LayoutParams idleRateLp2 =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        idleRateLp2.leftMargin = dp(8);
        idleMetaRow.addView(idleRating2, idleRateLp2);
        text.addView(idleMetaRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        idleSynopsis = tv("", 15, Glass.themed(0xFFDCE9FA), false); // v3.2 one line
        idleSynopsis.setGravity(Gravity.CENTER); idleSynopsis.setLetterSpacing(0f);
        idleSynopsis.setSingleLine(true);
        idleSynopsis.setEllipsize(TextUtils.TruncateAt.END);
        idleSynopsis.setShadowLayer(5f, 0, 1f, Glass.themed(0xDD000000));
        idleSynopsis.setPadding(0, dp(2), 0, 0); // tight vertical
        text.addView(idleSynopsis, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.setMargins(dp(64), 0, dp(64), dp(28)); // symmetric, centered
        idleView.addView(text, tp);
        idleView.setVisibility(View.GONE);
    }

    private long idleShowMs() { return store.idleShowSec() * 1000L; }
    private long idleRotateMs() {
        return Math.max(3, store.idleRotateSec()) * 1000L;
    }
    private void resetIdleTimer() {
        lastKeyAt = System.currentTimeMillis();
        main.removeCallbacks(idleShow);
        if (idleShowMs() > 0)
            main.postDelayed(idleShow, idleShowMs());
    }

    private void showIdleShowcase() {
        if (idleShowing || cardOpen || kbOpen || sitePickerOpen) return;
        if (idleShowMs() <= 0) return;
        long idleFor = System.currentTimeMillis() - lastKeyAt;
        if (lastKeyAt == 0 || idleFor < idleShowMs()) {
            main.removeCallbacks(idleShow);
            main.postDelayed(idleShow,
                    Math.max(200, idleShowMs() - idleFor));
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
        if (idleTextBox != null) {
            idleTextBox.animate().cancel();
            idleTextBox.setAlpha(1f); idleTextBox.setTranslationY(0f);
        }
        applyIdleVod(v);
        main.removeCallbacks(idleRotate);
        main.postDelayed(idleRotate, idleRotateMs());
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
        TmdbArt.Meta tm = tmdbMetaCache.get(key);
        String tposter = tm != null ? tm.poster : "";
        // v8.21.31 idle hi-res portrait: TMDB poster w1280 before
        // douban/interface small pic.
        return TmdbArt.shrinkBackdrop(!v.backdrop.isEmpty() ? v.backdrop
                : tmdb != null && !tmdb.isEmpty() ? tmdb
                : tposter != null && !tposter.isEmpty() ? tposter
                : douban != null && !douban.isEmpty() ? douban : v.pic);
    }
    private boolean idleIsLandscape(Cms.Vod v, String want) {
        String key = v.name + "|" + v.year;
        String tmdb = tmdbArtCache.get(key);
        return want != null && !want.isEmpty()
                && (want.equals(TmdbArt.shrinkBackdrop(v.backdrop))
                    || (tmdb != null && want.equals(
                            TmdbArt.shrinkBackdrop(tmdb))));
    }
    private void applyIdleVod(Cms.Vod v) {
        String want = idleWantUrl(v);
        Bitmap cached = want.isEmpty() ? null : backdropBmpCache.get(want);
        // v8.21.31 old banner-mode decode shrank portrait to ~320px;
        // ignore tiny cached portrait, re-decode hi-res (disk bytes).
        if (cached != null && cached.getHeight() > cached.getWidth()
                && cached.getWidth() < 640) cached = null;
        if (cached != null && !cached.isRecycled()) {
            idlePendingKey = "";
            if (idleShowing && !idleCurKey.isEmpty()
                    && !(v.name + "|" + v.year).equals(idleCurKey)) {
                crossfadeIdle(v, cached); // v8.2 animated swap
                return;
            }
            applyIdleText(v);
            idleBlur.setAlpha(1f);
            idleBlur.setBitmapFor(v.name + "|" + v.year, cached);
        } else if (!want.isEmpty()) {
            // keep showing previous title whole until next is ready;
            // first show (no previous) sets text now.
            boolean first = idleCurKey.isEmpty();
            if (first) applyIdleText(v);
            idlePendingKey = v.name + "|" + v.year;
            final String wurl = want;
            final String pkey = idlePendingKey;
            posters.loadHero(want, idleIsLandscape(v, want), bmp -> { // v8.21.31 portrait hi-res decode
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
        main.postDelayed(idleRotate, idleRotateMs());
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
                                || posters.isDiskCached(want)
                                || posters.isDiskCached(
                                        PosterLoader.largerVariant(want)))) {
                        idleIdx = cand;
                        applyIdleVod(vods.get(idleIdx));
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        main.postDelayed(idleRotate, idleRotateMs());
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
            if (idleLogo.getVisibility() == View.VISIBLE
                    && !idleLogoUrl.isEmpty()) return; // v8.21.30 stable art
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
        idleTitle.setVisibility(View.INVISIBLE); // v8.22.07 no plain flash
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
        idleTitle.setText(DoubanArt.cleanTitle(v.name));
        TmdbArt.Meta tm = tmdbMetaCache.get(idleCurKey);
        applyIdleLogo(stableLogo(DoubanArt.cleanTitle(v.name),
                tm != null ? tm.logo : ""), idleCurKey);
        String tmdbRating = tm != null ? tm.rating : "";
        String doubanRating = doubanRatingFor(v, v);
        if (doubanRating == null || doubanRating.isEmpty())
            lookupDoubanArt(v.name, v.year, "", "");
        String tmdbBadge = TmdbArt.ratingBadge(tmdbRating, true);
        String doubanBadge = doubanRating != null
                && !doubanRating.isEmpty()
                ? "豆瓣 " + doubanRating : "";
        // v8.22.06 badge slots fixed (INVISIBLE, never GONE) so
        // nothing jumps; a late-arriving rating fades in gently
        // in its own slot instead of popping / shifting layout.
        if (idleRating != null) {
            boolean was = idleRating.getVisibility() == View.VISIBLE;
            idleRating.setText(doubanBadge);
            idleRating.setBackground(bg(Glass.themed(0xE6007A3D), 5));
            idleRating.setVisibility(doubanBadge.isEmpty()
                    ? View.GONE : View.VISIBLE);
            if (!doubanBadge.isEmpty() && !was) {
                idleRating.setAlpha(0f);
                idleRating.animate().alpha(1f).setDuration(450).start();
            } else if (doubanBadge.isEmpty()) idleRating.setAlpha(1f);
        }
        if (idleRating2 != null) {
            boolean was = idleRating2.getVisibility() == View.VISIBLE;
            idleRating2.setText(tmdbBadge);
            idleRating2.setBackground(bg(Glass.themed(0xE601B4E4), 5));
            idleRating2.setVisibility(tmdbBadge.isEmpty()
                    ? View.GONE : View.VISIBLE);
            if (!tmdbBadge.isEmpty() && !was) {
                idleRating2.setAlpha(0f);
                idleRating2.animate().alpha(1f).setDuration(450).start();
            } else if (tmdbBadge.isEmpty()) idleRating2.setAlpha(1f);
        }
        // v8.20.07 clean filename-ish remarks ([1.1GB]01.mp4)
        String rem = v.remarks == null ? "" : v.remarks.trim();
        if (rem.matches(".*(\\[.*\\]|\\.mp4|\\.mkv|GB\\]|S\\d+E\\d+).*"))
            rem = "";
        idleMeta.setText(joinMeta(v.year, v.area, v.typeName, rem)
                + "  ·  左右切换 · 确认键播放 · 其他键返回");
        String syn = tm != null ? tm.overview : "";
        if (syn.isEmpty()) {
            String ds = doubanSummaryCache.get(idleCurKey);
            if (ds != null) syn = ds;
        }
        if (syn.isEmpty()) syn = v.content;
        idleSynopsis.setText(syn);
    }

    /** v8.22.06 elegant but clean idle transition (boss: keep
     *  the animation, no ghosting, no hard cut):
     *  1) text block fades out over the OLD backdrop (still the
     *     same title, so nothing mismatches);
     *  2) while invisible, title/art-logo/meta/ratings swap
     *     atomically to the next title;
     *  3) old backdrop fades OUT while the next fades IN at the
     *     same time (750ms accel-decel) -- the old face exits
     *     instead of lingering under a 1600ms decelerate tail
     *     (portrait next has transparent sides, so the old
     *     landscape showed through = double exposure);
     *  4) text rises/fades back in over the new backdrop.
     *  Old layer alpha reaches 0 and is then cleared/promoted. */
    private void crossfadeIdle(Cms.Vod v, Bitmap bmp) {
        if (!idleShowing || bmp == null || bmp.isRecycled()) return;
        final String key = v.name + "|" + v.year;
        // rapid re-step mid-transition: promote the in-flight
        // next layer first so the layer under the new fade is
        // the title the text currently belongs to.
        if (!idleTransDone && idleTransBmp != null
                && !idleTransBmp.isRecycled()
                && idleBlurNext.getAlpha() > 0f) {
            idleBlur.animate().cancel();
            idleBlur.resetShown();
            idleBlur.setBitmapFor(idleTransKey, idleTransBmp);
            idleBlur.setAlpha(1f);
            idleBlurNext.animate().cancel();
            idleBlurNext.setAlpha(0f);
            idleBlurNext.setBitmap(null);
        }
        final int gen = ++idleTransGen;
        idleTransKey = key; idleTransBmp = bmp; idleTransDone = false;
        idleBlur.animate().cancel();
        idleBlur.setScaleX(1f); idleBlur.setScaleY(1f);
        idleBlur.setAlpha(1f);
        idleBlurNext.animate().cancel();
        idleBlurNext.setScaleX(1f); idleBlurNext.setScaleY(1f);
        idleBlurNext.resetShown();
        idleBlurNext.setBitmapFor(key, bmp);
        idleBlurNext.setAlpha(0f);
        if (idleTextBox != null) {
            idleTextBox.animate().cancel();
            idleTextBox.animate().alpha(0f).setDuration(280)
                    .setInterpolator(
                        new android.view.animation.AccelerateInterpolator())
                    .start();
        }
        main.postDelayed(() -> {
            if (!idleShowing || gen != idleTransGen) return;
            applyIdleText(v); // atomic: title/logo/meta/ratings
            android.view.animation.Interpolator ease =
                    new android.view.animation
                            .AccelerateDecelerateInterpolator();
            idleBlurNext.animate().cancel();
            idleBlurNext.animate().alpha(1f).setDuration(750)
                    .setInterpolator(ease).start();
            idleBlur.animate().cancel();
            idleBlur.animate().alpha(0f).setDuration(750)
                    .setInterpolator(ease)
                    .withEndAction(() -> {
                        if (gen != idleTransGen) return;
                        idleTransDone = true;
                        // promote next to base layer, clear top
                        idleBlur.resetShown();
                        idleBlur.setBitmapFor(key, bmp);
                        idleBlur.setAlpha(1f);
                        idleBlurNext.animate().cancel();
                        idleBlurNext.setAlpha(0f);
                        idleBlurNext.setBitmap(null);
                    }).start();
            if (idleTextBox != null) {
                idleTextBox.animate().cancel();
                idleTextBox.setTranslationY(dp(10));
                idleTextBox.animate().alpha(1f).translationY(0f)
                        .setDuration(550).setStartDelay(180)
                        .setInterpolator(new android.view.animation
                                .DecelerateInterpolator())
                        .start();
            }
        }, 300);
    }

    private void prefetchIdleNext(java.util.List<Cms.Vod> vods) {
        // v3.8 idle is cached-only: never fetch during showcase.
    }

    private void hideIdleShowcase() {
        idleShowing = false;
        idleTransGen++; idleTransDone = true; idleTransBmp = null;
        if (idleTextBox != null) {
            idleTextBox.animate().cancel();
            idleTextBox.setAlpha(1f); idleTextBox.setTranslationY(0f);
        }
        if (idleBlur != null) {
            idleBlur.animate().cancel(); idleBlur.setAlpha(1f);
        }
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
        searchPending.clear();
        searchCardCache.clear();
        searchShown = 9; searchCap = 9; searchKw = "";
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
        final int keepScrollY = searchScroll == null ? 0
                : searchScroll.getScrollY();
        searchView.removeAllViews();
        searchView.addView(header("搜索"));
        int safeX = dp(24);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(safeX, dp(6), safeX, dp(24));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(dp(18), dp(16), dp(18), dp(16));
        left.setBackground(Glass.panel(this, 20));
        TextView input = tv(searchText.isEmpty() ? "输入片名或拼音首字母…" : searchText,
                22, searchText.isEmpty() ? Glass.themed(0xFF7D93B5) : Glass.themed(0xFFFFFFFF), true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setBackground(bg(Glass.themed(0xFF12203C), 14));
        left.addView(input);
        List<String> keys = kbKeys();
        searchKbViews.clear();
        searchCardViews.clear();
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
                        Glass.themed(0xFFFFFFFF), false);
                k.setGravity(Gravity.CENTER);
                k.setPadding(dp(4), dp(11), dp(4), dp(11));
                boolean sel = !searchFocusGrid && idx == kbIdx;
                k.setBackground(sel ? Glass.rowFocused(this, 12) : Glass.rowIdle(this, 12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(4), 0, dp(4), 0);
                rowBox.addView(k, lp);
                searchKbViews.add(k);
            }
            left.addView(rowBox, rlp);
        }
        TextView hint = tv("确认键输入 · 搜索后按右键到结果 · 扫码输入可用手机打字",
                13, Glass.themed(0xFF9FB6D8), false);
        hint.setPadding(0, dp(14), 0, 0);
        left.addView(hint);
        // v8.20.07 focus on covers -> left keyboard collapses
        // like category rail; focus back -> expands.
        // v8.20.09 boss: left/right switch must not stutter.
        // Old: 250ms width animation relaid out the whole
        // 120-card grid every frame. Now only 9 cards render
        // and the animation is shorter (160ms).
        // keyboard 430 (was 560) so 3 home-size covers fit
        // beside it without squeezing; collapsed 200 as before
        // v8.20.10 boss: no left/right switch animation,
        // fixed layout both sides.
        searchLeftW = 430;
        final LinearLayout.LayoutParams leftLp =
                new LinearLayout.LayoutParams(dp(searchLeftW),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        body.addView(left, leftLp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rp.leftMargin = dp(18);
        int shownN = Math.min(searchShown, searchResults.size());
        TextView rt = tv(searchResults.isEmpty()
                ? (searchText.trim().isEmpty() ? "搜索结果"
                        : "候选没有结果，可以试试点搜索哦") :
                "搜索结果 · 已显示 " + shownN + " 部，下翻加载更多",
                17, Glass.themed(0xFFFFFFFF), true);
        rt.setPadding(dp(4), dp(2), dp(4), dp(8));
        right.addView(rt);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        searchScroll = scroll;
        LinearLayout grid = new LinearLayout(this);
        searchGridBox = grid;
        grid.setOrientation(LinearLayout.VERTICAL);
        // v8.20.09 boss item1+2: only the closest 9 render
        // first (3x3), sorted by closeness; scrolling down
        // reveals the next batch of 9. Cards use the HOME
        // cover width/ratio (posterCardWidthDp, portrait),
        // fixed width instead of stretching to the column
        // (that stretch made square/wide covers). No card
        // background plate behind the cover: the cover's own
        // exact border is the frame (item3).
        int cols = 3;
        int cardW = posterCardWidthDp();
        for (int row = 0; row * cols < shownN; row++) {
            LinearLayout rowBox = new LinearLayout(this);
            rowBox.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < cols; col++) {
                int idx = row * cols + col;
                if (idx >= shownN) {
                    rowBox.addView(new View(this),
                            new LinearLayout.LayoutParams(
                                    dp(cardW), 1));
                    continue;
                }
                Cms.Vod sv = searchResults.get(idx);
                String ck = sv.name + "|" + (sv.siteKey == null
                        ? "" : sv.siteKey);
                View card = searchCardCache.get(ck);
                if (card == null) {
                    card = posterCard(sv, false, cardW);
                    searchCardCache.put(ck, card);
                } else if (card.getParent() instanceof ViewGroup) {
                    ((ViewGroup) card.getParent()).removeView(card);
                }
                boolean sel = searchFocusGrid
                        && idx == searchGridIdx;
                setCardFocus(card, sel);
                card.setScaleX(sel ? 1.05f : 1f);
                card.setScaleY(sel ? 1.05f : 1f);
                card.setTranslationZ(sel ? dp(12) : 0);
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(dp(cardW),
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(dp(6), dp(6), dp(6), dp(6));
                rowBox.addView(card, lp);
                searchCardViews.add(card);
            }
            grid.addView(rowBox);
        }
        scroll.addView(grid);
        // keep the focused row visible without topping out:
        // minimal scroll after layout (rebuild loses scrollY)
        if (searchFocusGrid && shownN > 0) {
            final int fRow = searchGridIdx / cols;
            scroll.post(() -> {
                if (fRow < grid.getChildCount()) {
                    View rb = grid.getChildAt(fRow);
                    int cur = scroll.getScrollY();
                    int vh = scroll.getHeight();
                    int top = rb.getTop(), bot = rb.getBottom();
                    int target = cur;
                    if (bot + dp(12) > cur + vh)
                        target = bot + dp(12) - vh;
                    else if (top - dp(16) < cur)
                        target = Math.max(0, top - dp(16));
                    if (target != cur)
                        scroll.scrollTo(0, target);
                }
            });
        }
        if (!searchFocusGrid && keepScrollY > 0)
            scroll.post(() -> scroll.scrollTo(0, keepScrollY));
        right.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(right, rp);
        searchView.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        paintedKbIdx = kbIdx;
        paintedGridIdx = searchGridIdx;
        paintedFocusGrid = searchFocusGrid;
        updateClock();
    }

    /** v8.22.04 lightweight focus repaint for DPAD moves in
     *  search: no view rebuild, no poster rebind/reload, only
     *  prev/new keyboard chip background and card border +
     *  smooth scale; minimal scroll to reveal focused row. */
    private void paintSearchFocus() {
        if (searchKbViews.isEmpty() && searchCardViews.isEmpty()) {
            renderSearch();
            return;
        }
        // keyboard chips: only indices whose sel state changed
        int[] kbTouch = {paintedKbIdx, kbIdx};
        for (int i : kbTouch) {
            if (i < 0 || i >= searchKbViews.size()) continue;
            boolean sel = !searchFocusGrid && i == kbIdx;
            searchKbViews.get(i).setBackground(sel
                    ? Glass.rowFocused(this, 12)
                    : Glass.rowIdle(this, 12));
        }
        // result cards: prev + new only
        int[] cardTouch = {paintedGridIdx, searchGridIdx};
        for (int i : cardTouch) {
            if (i < 0 || i >= searchCardViews.size()) continue;
            View c = searchCardViews.get(i);
            boolean sel = searchFocusGrid && i == searchGridIdx;
            setCardFocus(c, sel);
            float ts = sel ? 1.05f : 1f;
            if (Math.abs(c.getScaleX() - ts) > 0.001f)
                c.animate().scaleX(ts).scaleY(ts)
                        .setDuration(140).start();
            c.setTranslationZ(sel ? dp(12) : 0);
        }
        paintedKbIdx = kbIdx;
        paintedGridIdx = searchGridIdx;
        paintedFocusGrid = searchFocusGrid;
        if (searchFocusGrid && searchScroll != null
                && searchGridBox != null) {
            int fRow = searchGridIdx / 3;
            if (fRow < searchGridBox.getChildCount()) {
                View rb = searchGridBox.getChildAt(fRow);
                int cur = searchScroll.getScrollY();
                int vh = searchScroll.getHeight();
                int top = rb.getTop(), bot = rb.getBottom();
                int target = cur;
                if (vh > 0 && bot + dp(12) > cur + vh)
                    target = bot + dp(12) - vh;
                else if (top - dp(16) < cur)
                    target = Math.max(0, top - dp(16));
                if (target != cur)
                    searchScroll.smoothScrollTo(0, target);
            }
        }
    }

    private void doSearch() { doSearch(false); }

    /** v8.20.07 ALL interfaces in parallel (8 threads), results
     *  stream in incrementally as each site answers (dedupe by
     *  name|site), render throttled. auto=suggestion search. */
    private void doSearch(boolean auto) { doSearch(auto, false); }

    private void doSearch(boolean auto, boolean expand) {
        if (currentApi() == null) { if (!auto) toast("请先添加接口"); return; }
        if (searchText.trim().isEmpty()) {
            if (!auto) toast("先输入片名");
            return;
        }
        if (!auto) toastCentered("正在搜索「" + searchText + "」…");
        final int gen = ++loadGen;
        final String kw = searchText.trim();
        searchKw = kw;
        if (!expand) {
            searchResults.clear();
            searchPending.clear();
            searchCardCache.clear();
            searchScores.clear();
            searchFirstPendingAt = 0;
            searchShown = 9;
            searchCap = 9;
            searchGridIdx = 0;
        }
        if (!auto && !expand) searchFocusGrid = false;
        renderSearch();
        java.util.Set<String> seen =
                java.util.Collections.synchronizedSet(
                        new java.util.HashSet<>());
        if (expand) {
            for (Cms.Vod v : searchResults)
                seen.add(v.name + "|" + (v.siteKey == null
                        ? "" : v.siteKey));
            for (Cms.Vod v : searchPending)
                seen.add(v.name + "|" + (v.siteKey == null
                        ? "" : v.siteKey));
            // reveal already-collected pending before new search
            flushSearchPending(gen);
        }
        // v8.20.12 explicit search speed: current interface
        // first (most likely hits), 8-way parallel, slow
        // sites time out at 3s, queued sites are skipped
        // once we already have 2x the shown cap to rank,
        // first results render immediately.
        java.util.List<Store.Api> sites =
                new java.util.ArrayList<>(store.apis());
        Store.Api curApi = currentApi();
        if (curApi != null) {
            sites.remove(curApi);
            sites.add(0, curApi);
        }
        final java.util.concurrent.atomic.AtomicInteger foundCount =
                new java.util.concurrent.atomic.AtomicInteger();
        final long searchStartAt = System.currentTimeMillis();
        for (Store.Api site : sites) {
            if (SpiderEngine.isPlaceholderSite(site.name)
                    || SpiderEngine.isConfigSite(site.name)) continue;
            final Store.Api fsite = site;
            try {
                searchPool.execute(() -> {
                    // v8.20.11 stale keyword tasks must not
                    // run at all (queued old searches were a
                    // main lag source)
                    if (gen != loadGen) return;
                    if (foundCount.get() >= searchCap * 2) return;
                    if (!auto && System.currentTimeMillis()
                            - searchStartAt > 6000
                            && foundCount.get() >= searchCap)
                        return; // slow tail cut off
                    List<Cms.Vod> found;
                    try {
                        found = SpiderEngine.get(this)
                                .search(fsite, kw, auto ? 5000 : 3000).page.list;
                    } catch (Throwable t) { return; }
                    if (found == null || found.isEmpty()) return;
                    // v8.20.11 score+sort HERE (bg thread).
                    // Was: main thread sorted with ICU
                    // transliterator inside comparator,
                    // per site arrival -> UI freeze.
                    final java.util.Map<Cms.Vod,Integer> scores =
                            new java.util.IdentityHashMap<>();
                    for (Cms.Vod v : found) {
                        int sc = searchScore(v, kw);
                        scores.put(v, sc);
                        searchScores.put(v, sc);
                    }
                    java.util.Collections.sort(found,
                            (a, b) -> Integer.compare(
                                    scores.get(b), scores.get(a)));
                    final java.util.List<Cms.Vod> top =
                            new java.util.ArrayList<>(
                            found.subList(0, Math.min(3,
                                    found.size())));
                    main.post(() -> {
                        if (gen != loadGen || screen != Screen.SEARCH)
                            return;
                        boolean added = false;
                        int perSite = 0;
                        for (Cms.Vod v : top) {
                            if (perSite >= 3) break;
                            String k = v.name + "|"
                                    + (v.siteKey == null
                                            ? fsite.name : v.siteKey);
                            if (seen.add(k)) {
                                searchPending.add(v);
                                foundCount.incrementAndGet();
                                added = true;
                                perSite++;
                            }
                        }
                        if (!added) return;
                        scheduleSearchFlush(gen);
                    });
                });
            } catch (Throwable ignored) {}
        }
    }

    /** v8.22.03 single coalesced flush: first batch waits a
     *  short collect window so the closest 9 can rank, then
     *  appends only. Later arrivals batch-append, shown cards
     *  never move. */
    private void scheduleSearchFlush(int gen) {
        if (searchFirstPendingAt == 0)
            searchFirstPendingAt = System.currentTimeMillis();
        if (searchFlushRunnable != null)
            main.removeCallbacks(searchFlushRunnable);
        long delay;
        if (searchResults.isEmpty()) {
            long waited = System.currentTimeMillis()
                    - searchFirstPendingAt;
            delay = searchPending.size() >= 9 ? 150
                    : Math.max(150, 750 - waited);
        } else {
            delay = 900;
        }
        searchFlushRunnable = () -> {
            searchFlushRunnable = null;
            if (gen == loadGen && screen == Screen.SEARCH)
                flushSearchPending(gen);
        };
        main.postDelayed(searchFlushRunnable, delay);
    }

    private void flushSearchPending(int gen) {
        if (searchPending.isEmpty()) return;
        java.util.Collections.sort(searchPending,
                (a, b) -> Integer.compare(
                        searchScores.getOrDefault(b, 0),
                        searchScores.getOrDefault(a, 0)));
        int room = searchCap - searchResults.size();
        if (room <= 0) return; // held until expand
        int move = Math.min(room, searchPending.size());
        for (int i = 0; i < move; i++)
            searchResults.add(searchPending.get(i));
        searchPending.subList(0, move).clear();
        searchFirstPendingAt = searchPending.isEmpty() ? 0
                : System.currentTimeMillis();
        renderSearch();
    }

    /** Scroll past shown batch: expand cap +9, resume search. */
    private void expandSearch() {
        if (searchExpanding) return;
        searchExpanding = true;
        searchCap += 9;
        searchShown = searchCap;
        doSearch(true, true);
        main.postDelayed(() -> searchExpanding = false, 3000);
    }

    /** v8.20.09 closeness score for search ordering: exact /
     *  prefix / contains on title, then pinyin-initials exact /
     *  prefix / contains, then subsequence, then first-letter.
     *  Higher = closer. Pure apart from the initials cache. */
    private int searchScore(Cms.Vod v, String kwRaw) {
        String kw = DoubanArt.normalizeTitle(kwRaw == null
                ? "" : kwRaw);
        if (kw.isEmpty() || v == null || v.name == null) return 0;
        String title = DoubanArt.normalizeTitle(
                DoubanArt.cleanTitle(v.name));
        String raw = DoubanArt.normalizeTitle(v.name);
        int best = 0;
        if (title.equals(kw) || raw.equals(kw)) best = 1000;
        else if (title.startsWith(kw) || raw.startsWith(kw))
            best = Math.max(best, 900 - Math.min(60,
                    title.length() - kw.length()));
        else if (title.contains(kw))
            best = Math.max(best, 820 - title.indexOf(kw) * 8);
        else if (raw.contains(kw))
            best = Math.max(best, 800 - raw.indexOf(kw) * 8);
        String init = pinyinInitials(v.name);
        if (!init.isEmpty()) {
            if (init.equals(kw)) best = Math.max(best, 880);
            else if (init.startsWith(kw))
                best = Math.max(best, 840 - Math.min(50,
                        init.length() - kw.length()));
            else if (init.contains(kw))
                best = Math.max(best, 760 - init.indexOf(kw) * 8);
        }
        if (best == 0 && isSubseq(kw, title)) best = 520;
        if (best == 0 && isSubseq(kw, init)) best = 500;
        if (best == 0 && !title.isEmpty()
                && title.charAt(0) == kw.charAt(0)) best = 320;
        if (best == 0 && !init.isEmpty()
                && init.charAt(0) == kw.charAt(0)) best = 300;
        if (best == 0) best = Math.max(1, 120 - title.length());
        return best;
    }

    private boolean isSubseq(String kw, String s) {
        if (kw.isEmpty() || s == null || s.isEmpty()) return false;
        int i = 0;
        for (int j = 0; j < s.length() && i < kw.length(); j++)
            if (s.charAt(j) == kw.charAt(i)) i++;
        return i == kw.length();
    }

    /** Pinyin initials of a title (ICU Han-Latin), cached.
     *  ASCII letters/digits pass through lowercased. */
    private String pinyinInitials(String name) {
        if (name == null) return "";
        String cached = pinyinCache.get(name);
        if (cached != null) return cached;
        String out = "";
        try {
            android.icu.text.Transliterator tr =
                    android.icu.text.Transliterator
                            .getInstance("Han-Latin; Latin-ASCII");
            String latin = tr.transliterate(
                    DoubanArt.cleanTitle(name)).toLowerCase(
                    java.util.Locale.US);
            StringBuilder sb = new StringBuilder();
            for (String part : latin.split("[^a-z0-9]+"))
                if (!part.isEmpty()) sb.append(part.charAt(0));
            out = sb.toString();
        } catch (Throwable ignored) {}
        if (pinyinCache.size() > 400) pinyinCache.clear();
        pinyinCache.put(name, out);
        return out;
    }

    /** v8.20.07 suggestions after 1 char (debounced auto-search). */
    private void scheduleSuggest() {
        if (pendingSuggest != null)
            main.removeCallbacks(pendingSuggest);
        if (searchText.trim().isEmpty()) {
            searchResults.clear();
            return;
        }
        pendingSuggest = () -> {
            if (screen == Screen.SEARCH && !searchFocusGrid)
                doSearch(true);
        };
        main.postDelayed(pendingSuggest, 800); // v8.20.11 debounce: was re-searching all sites per keystroke
    }

    // ---------- SETTINGS / INTERFACES ----------
    private void showSettings() {
        setIdx = 0;
        renderSettings();
        showScreen(Screen.SETTINGS);
    }

    /** v8.22.07 boss: switching icon/theme rebuilt the whole
     *  settings list and reset scroll (list jumped). Rebuild
     *  keeping scroll position + focus index. */
    private void renderSettingsKeepScroll() {
        int y = settingsScroll != null
                ? settingsScroll.getScrollY() : 0;
        renderSettings();
        if (y > 0 && settingsScroll != null)
            settingsScroll.post(() -> settingsScroll.scrollTo(0, y));
    }

    /** v8.22.07 replace only the preview row in place (icon
     *  preview): no list rebuild, no scroll/focus jump. */
    private void refreshPreviewRow(boolean iconRow) {
        if (settingsBox == null || setIdx >= settingsBox.getChildCount()) {
            renderSettingsKeepScroll(); return;
        }
        View row = previewRow(iconRow, true);
        row.setBackground(Glass.rowFocused(this, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        settingsBox.removeViewAt(setIdx);
        settingsBox.addView(row, setIdx, lp);
        if (setIdx < setItemViews.size()) setItemViews.set(setIdx, row);
    }

    private void renderSettings() {
        settingsView.removeAllViews();
        settingsView.addView(header(personalMode ? "个性设置" : "设置"));
        int safeX = dp(UiLayout.safeXDp(960));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(safeX, dp(6), safeX, dp(24));

        Store.Api api = currentApi();
        List<Store.Api> apis = store.apis();
        setItems.clear();
        if (personalMode) {
            setItems.add("海报下载测速"
                    + (posterSpeedLabel.isEmpty() ? "（确认开始）"
                            : "：" + posterSpeedLabel));
            setItems.add("TMDB（已内置直连）");
            probeTmdbStatus();
            int cap = store.posterCacheMb();
            setItems.add("海报缓存上限：" + (cap <= 0 ? "不限" : cap + " MB")
                    + "（已用 " + UiLayout.formatBytes(posters.diskBytes()) + "）");
            setItems.add("清理海报数据");
            int idleShow = store.idleShowSec();
            setItems.add("待机轮播触发："
                    + (idleShow <= 0 ? "关闭" : idleShow + " 秒"));
            setItems.add("待机轮播间隔：" + store.idleRotateSec() + " 秒");
            setItems.add("按键音效：" + (store.keySound() ? "开" : "关"));
            setItems.add("界面不透明度：" + store.opacityPct() + "%（确认键切换）");
            setItems.add("软件图标：" + Glass.themeName(store.iconIdx())
                    + "（左右键选择，确认键切换）");
            setItems.add("背景主题：" + Glass.themeName(store.bgTheme())
                    + "（左右键选择）");
            setItems.add("返回设置");
        } else {
        setItems.add("接口管理（当前：" + (api == null ? "无" : api.name)
                + "，共 " + apis.size() + " 个）");
        setItems.add("扫码添加接口（手机输入）");
        setItems.add("手动输入接口地址");
        setItems.add("接口诊断（测速/分类/报错）");
        setItems.add("个性设置");
        setItems.add("播放设置（解码/倍速/弹幕/跳过片头）");
        setItems.add(hasUpdate() ? "检查更新 ● 有新版" : "检查更新（当前 v" + VERSION_NAME + "）");
        setItems.add("清除缓存（海报/记录保留收藏）");
        setItems.add("网络诊断（本软件上行/下行）");
        setItems.add("关于Zero TV");
        }

        settingsBox = new LinearLayout(this);
        settingsBox.setOrientation(LinearLayout.VERTICAL);
        settingsBox.setPadding(dp(14), dp(14), dp(14), dp(14));
        settingsBox.setBackground(Glass.panelLayer(this, 20, 1));
        setItemViews.clear();
        for (int i = 0; i < setItems.size(); i++) {
            View item;
            if (personalMode && (i == 8 || i == 9)) {
                item = previewRow(i == 8, i == setIdx);
            } else {
                TextView t = tv(setItems.get(i), 18, Glass.themed(0xFFFFFFFF), i == setIdx);
                t.setPadding(dp(20), dp(15), dp(20), dp(15));
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                item = t;
            }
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
        TextView t = tv(personalMode ? "个性设置说明" : "接口说明", 20, Glass.themed(0xFFFFFFFF), true);
        info.addView(t);
        // v8.21.05 boss: formats only, no examples, fits one page
        TextView d = tv(personalMode
                ? "· 海报测速：实测多线路速度与响应\n\n"
                + "· TMDB：已内置直连，开箱即用\n\n"
                + "· 海报缓存：默认 300 MB，可调\n\n"
                + "· 清理海报：删缓存，收藏/历史保留\n\n"
                + "· 待机轮播：触发与间隔均可调\n\n"
                + "· 按键音效：方向/确认/返回提示音\n\n"
                + "· 界面不透明度：确认键切换玻璃界面浓度\n\n"
                + "· 软件图标：左右键选预览小图，确认键切换，桌面图标与软件内 logo 同步\n\n"
                + "· 背景主题：左右键选预览色块，界面主题同步"
                : "Zero TV不内置任何接口与内容，添加您自己的接口后即可浏览、搜索与播放。支持以下格式，地址粘贴完整即可，软件自动识别：\n\n"
                + "· 聚合配置（单仓）：.json 配置，含多个站点，添加后全部导入\n"
                + "· 聚合配置（多仓）：.json 配置，含多份仓库，可逐份选用\n"
                + "· 苹果 CMS / 采集站接口：单站点采集地址，JSON 与 XML 均可",
                15, Glass.themed(0xFFDCE9FA), false);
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



    /** v8.22.02 boss: 软件图标/背景主题 preview picker.
     *  Seven thumbnails in a row; LEFT/RIGHT moves the
     *  choice and applies at once (no OK-key cycling).
     *  Icon row shows the real logo artwork; theme row
     *  shows each theme gradient with its accent dot. */
    private View previewRow(boolean iconRow, boolean focused) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(20), dp(12), dp(20), dp(14));
        int cur = iconRow
                ? (iconPreviewIdx >= 0 ? iconPreviewIdx
                        : store.iconIdx())
                : store.bgTheme();
        TextView lab = tv((iconRow ? "软件图标：" : "背景主题：")
                + Glass.themeName(cur)
                + (iconRow ? "（左右键选择，确认键切换）"
                        : "（左右键选择）"),
                18, Glass.themed(0xFFFFFFFF), focused);
        row.addView(lab);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0, dp(10), 0, 0);
        for (int i = 0; i < 7; i++) {
            android.widget.FrameLayout cell =
                    new android.widget.FrameLayout(this);
            if (iconRow) {
                android.widget.ImageView iv =
                        new android.widget.ImageView(this);
                try (java.io.InputStream in = getAssets().open(
                        "zero_logo_" + (i + 1) + ".png")) {
                    iv.setImageBitmap(android.graphics.BitmapFactory
                            .decodeStream(in));
                } catch (Throwable ignored) {}
                // v8.22.07 boss: square logo in rounded frame
                // showed white corners/rough edges. Fill the
                // cell and clip to the rounded outline.
                iv.setScaleType(android.widget.ImageView
                        .ScaleType.CENTER_CROP);
                iv.setOutlineProvider(
                        new android.view.ViewOutlineProvider() {
                    @Override public void getOutline(
                            View v, android.graphics.Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(),
                                v.getHeight(), dp(12));
                    }
                });
                iv.setClipToOutline(true);
                cell.addView(iv, new android.widget.FrameLayout
                        .LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            } else {
                int[] tc = Glass.themeColors(i);
                View sw = new View(this);
                GradientDrawable g = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{tc[0], tc[1], tc[2]});
                g.setCornerRadius(dp(10));
                g.setCornerRadius(dp(12));
                sw.setBackground(g);
                cell.addView(sw, new android.widget.FrameLayout
                        .LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                View dot = new View(this);
                GradientDrawable dg = new GradientDrawable();
                dg.setShape(GradientDrawable.OVAL);
                dg.setColor(tc[3]);
                dot.setBackground(dg);
                android.widget.FrameLayout.LayoutParams dlp =
                        new android.widget.FrameLayout.LayoutParams(
                                dp(14), dp(14),
                                android.view.Gravity.CENTER);
                cell.addView(dot, dlp);
            }
            // v8.22.08 frame as top overlay: as cell background
            // it was covered by the filled thumbnail (boss:
            // selected frame gone). Stroke drawn above artwork.
            GradientDrawable frame = new GradientDrawable();
            frame.setColor(0x00000000);
            frame.setCornerRadius(dp(12));
            frame.setStroke(dp(i == cur ? 3 : 1),
                    i == cur ? 0xFFFFFFFF : 0x59FFFFFF);
            View frameView = new View(this);
            frameView.setBackground(frame);
            cell.addView(frameView, new android.widget.FrameLayout
                    .LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            cell.setPadding(0, 0, 0, 0); // v8.22.07 fill, no white edge
            // v8.22.08 no scale: frame fits thumbnail exactly,
            // even stroke, no offset/clipping (boss).
            LinearLayout.LayoutParams clp = new LinearLayout
                    .LayoutParams(dp(54), dp(54));
            clp.rightMargin = dp(10);
            strip.addView(cell, clp);
        }
        row.addView(strip);
        return row;
    }

    /** Zero TV icon colorways: index 6 (orange) is the main
     *  launcher entry; 0..5 are activity-alias entries
     *  .IconAlias1..6 with their own launcher icons. */
    private static final String[] ICON_COMPONENTS = {
            "com.hg.tvmovie.IconAlias1", "com.hg.tvmovie.IconAlias2",
            "com.hg.tvmovie.IconAlias3", "com.hg.tvmovie.IconAlias4",
            "com.hg.tvmovie.IconAlias5", "com.hg.tvmovie.IconAlias6",
            "com.hg.tvmovie.HgHomeActivity"};

    private void applyIconChoice(int idx) {
        store.setIconIdx(idx);
        android.content.pm.PackageManager pm = getPackageManager();
        for (int i = 0; i < ICON_COMPONENTS.length; i++) {
            try {
                pm.setComponentEnabledSetting(
                        new android.content.ComponentName(
                                getPackageName(), ICON_COMPONENTS[i]),
                        i == idx
                                ? android.content.pm.PackageManager
                                        .COMPONENT_ENABLED_STATE_ENABLED
                                : android.content.pm.PackageManager
                                        .COMPONENT_ENABLED_STATE_DISABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP);
            } catch (Throwable ignored) {}
        }
        SplashLogoView.reload(this);
        importServer = null; // QR page logo follows the choice
        // "TV" letters recolor immediately with the icon
        if (railAppName != null) railAppName.setText(
                Glass.colorZeroTv("Zero TV", idx));
        if (heroTitle != null && "Zero TV".contentEquals(
                heroTitle.getText()))
            heroTitle.setText(Glass.colorZeroTv("Zero TV", idx));
    }

    /** After an update the manifest defaults (orange main
     *  entry) may not match a saved icon choice; re-apply
     *  only when the enabled entry differs. */
    private void syncIconChoice() {
        int idx = store.iconIdx();
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            int state = pm.getComponentEnabledSetting(
                    new android.content.ComponentName(
                            getPackageName(), ICON_COMPONENTS[idx]));
            boolean enabled = state == android.content.pm.PackageManager
                    .COMPONENT_ENABLED_STATE_ENABLED
                    || (state == android.content.pm.PackageManager
                            .COMPONENT_ENABLED_STATE_DEFAULT && idx == 6);
            if (!enabled) applyIconChoice(idx);
        } catch (Throwable ignored) {}
    }

    private void personalAction(int idx) {
        switch (idx) {
            case 0: runPosterSpeedTest(); break;
            case 1: showTmdbKeyCard(); break;
            case 2: {
                int[] steps = {100, 200, 300, 500, 1000, 0};
                int cur = store.posterCacheMb(), next = steps[0];
                for (int i = 0; i < steps.length; i++)
                    if (steps[i] == cur) { next = steps[(i + 1) % steps.length]; break; }
                store.setPosterCacheMb(next);
                posters.setDiskCapMb(next);
                renderSettings();
                toast("海报缓存上限：" + (next <= 0 ? "不限" : next + " MB"));
                break;
            }
            case 3: {
                showCard("清理海报数据",
                        "将删除已缓存的海报图片（当前 "
                        + UiLayout.formatBytes(posters.diskBytes()) + " · "
                        + posters.diskCount() + " 张）与海报匹配记录。"
                        + "\n收藏、历史和接口不受影响，下次打开重新加载海报。",
                        new String[]{"清理", "取消"},
                        new Runnable[]{() -> bgRun(() -> {
                            long freed = posters.clearPosterData();
                            tmdbArtCache.clear(); tmdbMetaCache.clear();
                            stableLogoByTitle.clear();
                            tmdbMissAt.clear();
                            store.setTmdbMetaCache("");
                            store.setDoubanCache("");
                            main.post(() -> {
                                renderSettings();
                                toast("海报数据已清理，释放 "
                                        + UiLayout.formatBytes(freed));
                            });
                        }), null});
                break;
            }
            case 4: {
                int[] steps = {10, 20, 30, 60, 120, 0};
                int cur = store.idleShowSec(), next = steps[0];
                for (int i = 0; i < steps.length; i++)
                    if (steps[i] == cur) { next = steps[(i + 1) % steps.length]; break; }
                store.setIdleShowSec(next);
                resetIdleTimer();
                renderSettings();
                toast("待机轮播触发时间：" + (next <= 0 ? "关闭" : next + " 秒"));
                break;
            }
            case 5: {
                int[] steps = {5, 10, 15, 20, 30, 60};
                int cur = store.idleRotateSec(), next = steps[0];
                for (int i = 0; i < steps.length; i++)
                    if (steps[i] == cur) { next = steps[(i + 1) % steps.length]; break; }
                store.setIdleRotateSec(next);
                renderSettings();
                toast("待机轮播切换间隔：" + next + " 秒");
                break;
            }
            case 6: {
                boolean next = !store.keySound();
                store.setKeySound(next);
                renderSettings();
                toast("按键音效：" + (next ? "开" : "关"));
                if (next) KeySound.play(this, KeyEvent.KEYCODE_DPAD_CENTER);
                break;
            }
            case 7: {
                int[] steps = {55, 70, 85, 100};
                int cur = store.opacityPct(), next = steps[0];
                for (int st : steps) if (st > cur) { next = st; break; }
                store.setOpacityPct(next);
                Glass.setOpacityPct(next);
                renderSettingsKeepScroll();
                toast("界面不透明度 " + next + "%");
                break;
            }
            case 8: {
                // v8.22.07 boss: LEFT/RIGHT only previews,
                // OK confirms the icon switch.
                int target = iconPreviewIdx >= 0
                        ? iconPreviewIdx : store.iconIdx();
                if (target != store.iconIdx()) {
                    applyIconChoice(target);
                    iconPreviewIdx = -1;
                    renderSettingsKeepScroll();
                    toast("软件图标已切换：" + Glass.themeName(target)
                            + "，需要重启电视桌面刷新");
                } else {
                    toast("左右键选择软件图标，确认键切换");
                }
                break;
            }
            case 9:
                toast("左右键选择背景主题预览色块");
                break;
            default:
                personalMode = false; setIdx = 4; renderSettings();
                break;
        }
    }

    /** Real poster speed test: TMDB search (response) + backdrop
     *  image download (throughput), direct lines. */
    private void runPosterSpeedTest() {
        posterSpeedLabel = "测速中…";
        renderSettings();
        bgRun(() -> {
            String label;
            try {
                String key = TmdbArt.effectiveKey(store.tmdbKey());
                long t0 = System.currentTimeMillis();
                TmdbArt.Meta meta = TmdbArt.fetchMetaLite(key, "繁花", "2023"); // v8.21.37 year avoids ambiguous reject
                long respMs = System.currentTimeMillis() - t0;
                String img = meta != null ? meta.backdrop : "";
                if (img.isEmpty()) {
                    label = "中转无响应（" + respMs + "ms），请检查网络";
                } else {
                    long t1 = System.currentTimeMillis();
                    String[] pu = PosterLoader.proxyUrls(img);
                    // v8.21.41 speed test mirrors real hero load:
                    // whole-image race first (Singapore first);
                    // CF segmented only if the race fails.
                    // v8.21.40 segmented-first (Singapore) made
                    // this read a few KB/s on boss TV.
                    Fetcher.BytesResult br = pu.length > 0
                            ? Fetcher.raceGetBytesImage(pu, 8 * 1024 * 1024, 15, null)
                            : null;
                    byte[] seg = null;
                    if (br == null) {
                        for (String[] set
                                : PosterLoader.segmentedSets(img)) {
                            seg = Fetcher.segmentedGetBytesImage(
                                    set, 8 * 1024 * 1024, 15);
                            if (seg != null) break;
                        }
                    }
                    byte[] bytes = br != null ? br.body
                            : seg != null ? seg
                            : Fetcher.getBytesImage(img, 8 * 1024 * 1024, 15);
                    long dt = Math.max(1, System.currentTimeMillis() - t1);
                    if (bytes == null || bytes.length == 0) {
                        label = "图片下载失败（响应 " + respMs + "ms）";
                    } else {
                        double kbps = bytes.length * 1000.0 / dt / 1024;
                        String speed = kbps >= 1024
                                ? String.format(java.util.Locale.US,
                                        "%.2f MB/s", kbps / 1024)
                                : String.format(java.util.Locale.US,
                                        "%.0f KB/s", kbps);
                        String route = br != null
                                ? PosterLoader.proxyLabel(br.url)
                                        .replace("竞速胜", "")
                                        .replace("新加坡中转", "中转")
                                        .replace("新加坡", "")
                                : seg != null ? "分段并行" : "直连";
                        label = speed + " · 响应 " + respMs + "ms · "
                                + UiLayout.formatBytes(bytes.length)
                                + " · " + route;
                    }
                }
            } catch (Throwable t) {
                label = "测速失败：" + t.getClass().getSimpleName();
            }
            final String out = label;
            main.post(() -> {
                posterSpeedLabel = out;
                if (screen == Screen.SETTINGS) renderSettings();
                toast("海报下载测速：" + out);
            });
        });
    }

    private void settingsAction(int idx) {
if (personalMode) { personalAction(idx); return; }
switch (idx) {
case 0: showApiManager(); break;
case 1: showQrImport("api"); break;
case 2: showKeyboard("输入接口地址", "", text -> {
if (text.trim().isEmpty()) return;
addApi("我的接口", text.trim());
}); break;
case 3: diagnoseApis(); break;
case 4: personalMode = true; setIdx = 0; iconPreviewIdx = -1; renderSettings(); break;
case 5: HgSettingPlayerActivity.start(this); break;
case 6: checkUpdate(true); break;
case 7:
posters.clear();
contentCache.clear();
store.clearCachePrefs();
toast("缓存已清除");
break;
case 8: showNetworkDiag(); break;
case 9:
showCard("关于Zero TV v" + VERSION_NAME,
"Zero TV · 零点之光，影随心动\n\n"
+ "Zero TV是一款为电视大屏设计的影视播放软件，以高清大屏海报、艺术字标题与流畅的遥控器操作，为您带来沉浸式的家庭观影体验。\n\n"
+ "【功能特点】\n· 大屏海报墙与横版剧照背景，选中剧目信息实时跟随\n· 分类浏览、全站搜索、选集播放与多线路切换\n· 收藏、观看历史与断点续播\n· 豆瓣与 TMDB 双评分参考\n· 弹幕、倍速、跳过片头片尾等播放设置\n· 手机扫码添加接口、推送安装包到电视\n\n"
+ "【接口说明】\nZero TV不内置任何接口与影视内容。您可自行添加聚合配置（单仓/多仓）或苹果 CMS 采集接口，添加方法见设置页「接口说明」。\n\n"
+ "【免责声明】\n本软件仅为播放工具，不提供、不存储、不传播任何影视内容；所有内容均来自用户自行添加的第三方接口，其合法性与可用性由接口提供方负责。如内容涉及侵权，请联系相应接口提供方处理。\n\n"
+ "【版本信息】\n当前版本：v" + VERSION_NAME + "（电视版）\n操作方式：方向键移动，确认键打开，返回键返回，首页连按两次返回键退出。"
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
        if ((crash == null || crash.trim().isEmpty())
                && store.crashSeen() != null
                && store.crashSeen().contains("v" + VERSION_NAME))
            crash = store.crashSeen();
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
        scrim.setBackgroundColor(Glass.withAlpha(Glass.shade(Glass.baseColor(), 0.5f), 0xD9));
        cardLayer.addView(scrim, match());
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(30), dp(24), dp(30), dp(24));
        card.setBackground(Glass.opaqueCard(this, 24));
        card.addView(tv("接口管理 · 选择站点（共 " + apis.size() + " 个）",
                24, Glass.themed(0xFFFFFFFF), true));
        TextView hint = tv("上下键选择，确认键切换到该站点，返回键关闭",
                14, Glass.themed(0xFF9FB6D8), false);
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
                    + a.name + "  （" + kind + "）", 18, Glass.themed(0xFFFFFFFF), false);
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
            Glass.marquee(item, i == sitePickIdx);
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
toastCentered("已切换到「" + pick.name + "」，正在加载…");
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
TextView body = tv(sb.toString(), 16, Glass.themed(0xFFDCE9FA), false);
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
            try (java.io.InputStream lin = getAssets()
                    .open("zero_logo_" + (store.iconIdx() + 1) + ".png")) {
                java.io.ByteArrayOutputStream lb =
                        new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = lin.read(buf)) > 0) lb.write(buf, 0, n);
                ImportServer.logoBytes = lb.toByteArray();
                ImportServer.iconIdx = store.iconIdx();
            } catch (Throwable ignored) {}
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
                @Override public void onApkProgress(
                        String name, long received, long total) {
                    main.post(() -> showReceiveProgress(
                            name, received, total));
                }
                @Override public void onApk(java.io.File file,
                        String name) {
                    main.post(() -> {
                        showReceiveProgress(name, 1, 1);
                        main.postDelayed(() -> {
                            closeCard();
                            installPushedApk(file, name);
                        }, 600);
                    });
                }
            });
        }
        ImportServer.apkDir = new java.io.File(
                getCacheDir(), "updates");
        importServer.start();
    }

    // v8.20.13 boss: TV shows 接收中 progress while phone
    // uploads; bar full -> install.
    private android.widget.ProgressBar receiveBar;
    private TextView receiveText;
    private void showReceiveProgress(String name,
            long received, long total) {
        int pct = total > 0 ? (int) Math.min(100,
                received * 100 / total) : 0;
        if (receiveBar == null || pushDialog == null
                || !pushDialog.isShowing()) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            receiveText = tv("", 17, Glass.themed(0xFFDCE9FA), true);
            box.addView(receiveText);
            receiveBar = new android.widget.ProgressBar(this,
                    null, android.R.attr
                            .progressBarStyleHorizontal);
            receiveBar.setMax(100);
            try {
                android.graphics.drawable.GradientDrawable track =
                        new android.graphics.drawable
                                .GradientDrawable();
                track.setColor(Glass.themed(0xFF22354F));
                track.setCornerRadius(dp(7));
                android.graphics.drawable.GradientDrawable fill =
                        new android.graphics.drawable
                                .GradientDrawable(
                                android.graphics.drawable
                                        .GradientDrawable
                                        .Orientation.LEFT_RIGHT,
                                new int[]{Glass.accent1(), Glass.accent2()});
                fill.setCornerRadius(dp(7));
                android.graphics.drawable.ClipDrawable clip =
                        new android.graphics.drawable.ClipDrawable(
                                fill, Gravity.START,
                                android.graphics.drawable
                                        .ClipDrawable.HORIZONTAL);
                android.graphics.drawable.LayerDrawable ld =
                        new android.graphics.drawable.LayerDrawable(
                                new android.graphics.drawable
                                        .Drawable[]{track, clip});
                ld.setId(0, android.R.id.background);
                ld.setId(1, android.R.id.progress);
                receiveBar.setProgressDrawable(ld);
            } catch (Throwable ignored) {}
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp(16));
            blp.topMargin = dp(20);
            box.addView(receiveBar, blp);
            showStandaloneDialog("手机推送安装软件", box,
                    new String[0], new Runnable[0]);
        }
        receiveBar.setProgress(pct);
        receiveText.setText(pct >= 100
                ? "接收完成，正在打开安装…"
                : "正在接收「" + name + "」… " + pct + "%  ·  "
                        + UpdateChecker.formatBytes(received)
                        + (total > 0 ? " / " + UpdateChecker
                                .formatBytes(total) : ""));
        if (pct >= 100) receiveBar = null;
    }

    /** v8.20.11 phone-pushed APK -> system installer. */
    private void installPushedApk(java.io.File file, String name) {
        try {
            if (file == null || !file.isFile()
                    || file.length() < 1024) {
                toast("推送的软件文件不完整");
                return;
            }
            toastCentered("收到「" + name + "」，正在打开安装…"); // v8.20.14 bottom-center
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_VIEW);
            i.setDataAndType(android.net.Uri.parse(
                    "content://" + ApkFileProvider.AUTHORITY
                            + "/updates/" + file.getName()),
                    "application/vnd.android.package-archive");
            i.addFlags(android.content.Intent
                    .FLAG_GRANT_READ_URI_PERMISSION
                    | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("打开安装失败：" + t.getMessage());
        }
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
                    : v == 1 ? "TMDB 拒绝访问" : "连不上 TMDB";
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
                ? "TMDB 已内置直连，横版海报免扫码直接用。"
                        + "\n当前备用 Key：" + TmdbArt.masked(store.tmdbKey())
                        + "\n\n填了备用 Key 时优先用备用 Key 直连。"
                        + "备用 Key 只保存在电视本机。"
                : "TMDB 已内置直连，免扫码：横版大屏海报、评分和简介开箱即用。"
                        + "\n\n也可以填你自己的 TMDB Key 作备用，填了优先用你的。"
                        + "备用 Key 只保存在电视本机。";
        if (has) {
            showCard("TMDB 横版海报", body,
                    new String[]{"扫码换备用 Key", "手动输入", "清除备用 Key", "取消"},
                    new Runnable[]{() -> showQrImport("tmdb"),
                            this::showTmdbKeyboard,
                            () -> {
                                // v8.12 relay stays primary: clearing
                                // the backup key keeps art/meta cache
                                store.setTmdbKey("");
                                tmdbStatus = ""; tmdbProbedAt = 0;
                                renderSettings();
                                toast("备用 Key 已清除，继续用内置直连");
                            }, null});
        } else {
            showCard("TMDB 横版海报", body,
                    new String[]{"扫码填备用 Key", "手动输入", "取消"},
                    new Runnable[]{() -> showQrImport("tmdb"),
                            this::showTmdbKeyboard, null});
        }
    }

    private void showTmdbKeyboard() {
        showKeyboard("输入 TMDB API Key（备用）", "", text -> {
            if (!text.trim().isEmpty()) saveTmdbKey(text.trim());
        });
    }

    /** Validate then store locally; failure shows reason, not saved. */
    private void saveTmdbKey(String raw) {
        final String key = raw == null ? "" : raw.trim().replace(" ", "");
        if (key.isEmpty()) { toast("Key 为空，未保存"); return; }
        toast("正在验证备用 Key…");
        bgRun(() -> {
            String err = TmdbArt.validate(key);
            main.post(() -> {
                if (err.startsWith("INVALID|")) {
                    toast("备用 Key 验证失败：" + err.substring(8));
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
                        ? "备用 Key 验证成功，已保存（" + TmdbArt.masked(key) + "）"
                        : "验证未完成已保存（联网后自动生效）");
            });
        });
    }












    // v8.20.15 boss: QR push is a standalone popup dialog
    // (own window), not an inline card overlapping settings.
    private android.app.Dialog pushDialog;
    private android.app.Dialog showStandaloneDialog(String title,
            View bodyView, String[] buttons, Runnable[] actions) {
        if (pushDialog != null && pushDialog.isShowing())
            pushDialog.dismiss();
        android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(30), dp(24), dp(30), dp(24));
        card.setBackground(Glass.opaqueCard(this, 24));
        card.addView(tv(title, 24, Glass.themed(0xFFFFFFFF), true));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(14);
        card.addView(bodyView, blp);
        TextView firstBtn = null;
        if (buttons.length > 0) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            LinearLayout.LayoutParams rlp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(18);
            for (int i = 0; i < buttons.length; i++) {
                final int idx = i;
                TextView b = tv(buttons[i], 17, Glass.themed(0xFFFFFFFF), true);
                b.setGravity(Gravity.CENTER);
                b.setSingleLine(true);
                b.setIncludeFontPadding(false);
                b.setMinWidth(dp(140));
                b.setMinHeight(dp(52));
                b.setPadding(dp(26), dp(12), dp(26), dp(12));
                b.setFocusable(true);
                b.setClickable(true);
                b.setBackground(Glass.chipSelected(this, 24));
                b.setOnFocusChangeListener((v, has) ->
                        v.setBackground(has
                                ? Glass.rowFocused(this, 24)
                                : Glass.chipSelected(this, 24)));
                b.setOnClickListener(v -> {
                    dlg.dismiss();
                    if (actions != null && idx < actions.length
                            && actions[idx] != null)
                        actions[idx].run();
                });
                LinearLayout.LayoutParams bp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, dp(52));
                bp.leftMargin = dp(12);
                row.addView(b, bp);
                if (firstBtn == null) firstBtn = b;
            }
            card.addView(row, rlp);
        }
        dlg.setContentView(card, new ViewGroup.LayoutParams(
                dp(760), ViewGroup.LayoutParams.WRAP_CONTENT));
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0));
            dlg.getWindow().setDimAmount(0.75f);
            dlg.getWindow().addFlags(android.view.WindowManager
                    .LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.setCanceledOnTouchOutside(true);
        pushDialog = dlg;
        dlg.show();
        if (firstBtn != null) firstBtn.requestFocus();
        return dlg;
    }

    private void showQrImport(String mode) {
        importMode = mode;
        ensureImportServer();
        String ip = ImportServer.lanIp();
        String url = ip == null ? null : "http://" + ip + ":" + ImportServer.PORT + "/"
                + ("tmdb".equals(mode) ? "?mode=tmdb"
                        : "apk".equals(mode) ? "?mode=apk" : "");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        if (url != null) {
            ImageView qr = new ImageView(this);
            qr.setImageBitmap(qrBitmap(url, dp(240)));
            qr.setBackground(bg(Glass.themed(0xFFFFFFFF), 16));
            qr.setPadding(dp(16), dp(16), dp(16), dp(16));
            col.addView(qr, new LinearLayout.LayoutParams(dp(272), dp(272)));
        }
        TextView tip = tv(url == null
                ? "没检测到局域网地址，请确认电视已连 Wi-Fi，或用手动输入。"
                : ("手机扫码" + ("search".equals(mode) ? "输入片名"
                        : "apk".equals(mode) ? "上传 APK 软件推送到电视安装"
                        : "tmdb".equals(mode) ? "粘贴备用 TMDB Key" : "粘贴接口地址")
                        + "发送到电视\n" + url + "\n手机和电视要在同一个 Wi-Fi 下"
                        + ("tmdb".equals(mode) ? "\nKey 只保存在电视本机" : "")),
                16, Glass.themed(0xFFDCE9FA), false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(16), 0, 0);
        col.addView(tip);
        if ("apk".equals(mode)) {
            showStandaloneDialog("手机推送安装软件", col,
                    new String[]{"关闭"}, new Runnable[]{null});
            return;
        }
        showCardView("search".equals(mode) ? "扫码输入片名"
                        : "tmdb".equals(mode) ? "扫码填备用 TMDB Key" : "扫码添加接口", col,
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
        p.setColor(Glass.baseColor());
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
                kbText.isEmpty() ? Glass.themed(0xFF7D93B5) : Glass.themed(0xFFFFFFFF), true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setBackground(bg(Glass.themed(0xFF12203C), 14));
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
                        Glass.themed(0xFFFFFFFF), false);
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
        TextView tvBody = tv(body, 16, Glass.themed(0xFFDCE9FA), false);
        tvBody.setLineSpacing(dp(5), 1f);
        showCardView(title, tvBody, buttons, actions);
    }

    /** Center card: scrollable body, buttons pinned at bottom (never clipped). */
    private void showCardView(String title, View bodyView, String[] buttons, Runnable[] actions) {
        cardLayer.removeAllViews();
        View scrim = new View(this);
        scrim.setBackgroundColor(Glass.withAlpha(Glass.shade(Glass.baseColor(), 0.5f), 0xD9));
        cardLayer.addView(scrim, match());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(30), dp(24), dp(30), dp(24));
        card.setBackground(Glass.opaqueCard(this, 24));
        TextView t = tv(title, 24, Glass.themed(0xFFFFFFFF), true);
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
                TextView b = tv(buttons[i], 17, Glass.themed(0xFFFFFFFF), true);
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
        // v8.21.09 boss: manual check needed several taps and
        // no popup on launch. Auto-check every launch in bg
        // (after splash, never blocks home); lastCheck only
        // stamped on success below.
        if (!manual && now - store.lastUpdateCheck() < 10 * 60_000L
                && pendingUpdate == null && !hasUpdate()) {
            return;
        }
        updateChecking = true;
        if (manual) {
            // v8.20.08 boss: toast vanished too fast, unknown
            // if still checking. Persistent card with spinner
            // until the result lands.
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            android.widget.ProgressBar spin =
                    new android.widget.ProgressBar(this);
            spin.setIndeterminate(true);
            box.addView(spin, new LinearLayout.LayoutParams(
                    dp(54), dp(54)));
            TextView t = tv("正在检查更新，请稍候…", 17,
                    Glass.themed(0xFFDCE9FA), true);
            LinearLayout.LayoutParams tp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.topMargin = dp(18);
            box.addView(t, tp);
            // boss: phone-push entry lives inside 检查更新
            showCardView("检查更新", box,
                    new String[]{"手机推送安装软件（扫码上传 APK）"},
                    new Runnable[]{() -> showQrImport("apk")});
        }
        bgRun(() -> {
            try {
                UpdateChecker.Info info = UpdateChecker.fetchInfo(VERSION_CODE);
                main.post(() -> {
                    updateChecking = false;
                    store.setLastUpdateCheck(
                            System.currentTimeMillis());
                    if (UpdateChecker.isNewer(info, VERSION_CODE)) {
                        pendingUpdate = info;
                        store.setKnownNewVersion(info.versionCode);
                        if (manual) showUpdateCard(info);
                        else maybePopupUpdate();
                        if (screen == Screen.HOME) loadHome();
                    } else {
                        store.setKnownNewVersion(0);
                        if (manual) {
                            closeCard();
                            toastCentered("已是最新版 v"
                                    + VERSION_NAME);
                        }
                    }
                });
            } catch (Throwable e) {
                final String why = e.getMessage() == null
                        ? e.getClass().getSimpleName() : e.getMessage();
                main.post(() -> {
                    updateChecking = false;
                    if (manual) showCard("检查更新失败",
                            why + "\n\n当前 v" + VERSION_NAME
                            + "。这不是已是最新，是通道没连通；"
                            + "稍后重试，或手动下载新版安装。",
                            new String[]{"手机推送安装软件（扫码上传 APK）", "知道了"},
                            new Runnable[]{() -> showQrImport("apk"), null});
                });
            }
        });
    }

    private void maybePopupUpdate() {
        if (updatePopupShown) return;
        if (cardOpen) {
            // retry once the current card closes (was: popup
            // silently dropped for the whole session)
            main.postDelayed(this::maybePopupUpdate, 3000);
            return;
        }
        if (pendingUpdate != null && UpdateChecker.isNewer(pendingUpdate, VERSION_CODE)) {
            updatePopupShown = true;
            showUpdateCard(pendingUpdate);
        } else if (hasUpdate() && pendingUpdate == null) {
            // known from previous launch: fetch details then popup
            bgRun(() -> {
                try {
                    UpdateChecker.Info info = UpdateChecker.fetchInfo(VERSION_CODE);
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
                new String[]{"立即更新", "手机推送安装软件", "以后再说"},
                new Runnable[]{() -> downloadUpdate(info),
                        () -> showQrImport("apk"), null});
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
                15, Glass.themed(0xFF9FB6D8), false);
        sub.setLineSpacing(dp(4), 1f);
        box.addView(sub);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        // v8.20.08 visible bar: default tint was invisible on
        // the dark card (boss: 进度条不显示)
        try {
            android.graphics.drawable.GradientDrawable track =
                    new android.graphics.drawable.GradientDrawable();
            track.setColor(Glass.themed(0xFF22354F));
            track.setCornerRadius(dp(7));
            android.graphics.drawable.GradientDrawable fill =
                    new android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                    .Orientation.LEFT_RIGHT,
                            new int[]{Glass.accent1(), Glass.accent2()});
            fill.setCornerRadius(dp(7));
            android.graphics.drawable.ClipDrawable clip =
                    new android.graphics.drawable.ClipDrawable(
                            fill, Gravity.START,
                            android.graphics.drawable.ClipDrawable
                                    .HORIZONTAL);
            android.graphics.drawable.LayerDrawable ld =
                    new android.graphics.drawable.LayerDrawable(
                            new android.graphics.drawable.Drawable[]{
                                    track, clip});
            ld.setId(0, android.R.id.background);
            ld.setId(1, android.R.id.progress);
            bar.setProgressDrawable(ld);
        } catch (Throwable ignored) {}
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(16));
        barLp.topMargin = dp(20);
        box.addView(bar, barLp);
        TextView progress = tv("正在连接…", 17, Glass.themed(0xFFDCE9FA), true);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        progLp.topMargin = dp(14);
        box.addView(progress, progLp);
        // v8.21.13 boss: under the progress bar, point slow
        // downloads at phone QR push + the public web page
        TextView hint = tv("如果下载太慢，可以试试手机扫码推送哦～\n"
                + "下载地址：https://zero-tv-aco.pages.dev/"
                + "（拍照识别浏览器打开）",
                14, Glass.themed(0xFF8FB8E8), false);
        hint.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(16);
        box.addView(hint, hintLp);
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
                            @Override public void onStage(
                                    String stage) {
                                main.post(() -> {
                                    sub.setText(stage);
                                    if (stage.contains("校验")
                                            || stage.contains("安装"))
                                        bar.setProgress(100);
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
                        }, new File(getApplicationInfo().sourceDir));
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
                    "请在系统设置里允许「Zero TV」安装未知应用，然后回来重新点检查更新。",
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
            if (event.getRepeatCount() == 0) KeySound.play(this, code);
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
        if (filterOpen) return filterKey(code);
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
        if (filterOpen) { filterOk(); return; }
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
                if (focusZone == 7) {
                    openFilterPanel();
                } else if (focusZone == 6) {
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

    /** v8.22.19 boss: 历史/收藏按返回/左键切分类栏却仍停
     *  在历史/收藏 -- focus moved to rail but recordsMode
     *  and record rows stayed. Exit records and load the
     *  rail category row. */
    private void exitRecordsToRail() {
        recordsMode = "";
        focusZone = 0;
        loadRowsForRail();
        paintHome();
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
                } else if (focusZone == 7) {
                    focusZone = 6; paintHome();
                } else if (focusZone == 3) {
                    focusZone = 6; paintHome();
                } else if (focusZone == 2) {
                    if (!recordsMode.isEmpty() && rowIdx > 0) {
                        rowIdx--;
                        colIdx = Math.min(colIdx, rows.get(rowIdx).vods.size() - 1);
                        paintHome();
                    } else if (moreVisible()) {
                        // v8.22.15 UP posters -> 更多 filter button
                        rememberCol(); heroCycleIdx = colIdx;
                        focusZone = 7; paintHome();
                    } else {
                        rememberCol(); heroCycleIdx = colIdx;
                        focusZone = 6; paintHome();
                    }
                }
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (focusZone == 7) {
                    if (!rows.isEmpty()) enterPosters(true);
                    else { focusZone = 3; emptyBtnIdx = 0; paintHome(); }
                } else if (focusZone == 6) {
                    if (moreVisible()) { focusZone = 7; paintHome(); }
                    else if (!rows.isEmpty()) enterPosters(true);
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
                if (focusZone == 7) {
                    if (!rows.isEmpty()) enterPosters(true);
                    else { focusZone = 0; paintHome(); }
                } else if (focusZone == 6) {
                    if (topIdx > 0) { topIdx--; paintHome(); }
                    else if (!recordsMode.isEmpty())
                        exitRecordsToRail();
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
                        } else if (!recordsMode.isEmpty()) {
                            exitRecordsToRail();
                        } else { focusZone = 0; paintHome(); }
                    } else {
                        colIdx = UiLayout.posterMove(colIdx, -1,
                                rows.isEmpty() ? 0 : rows.get(rowIdx).vods.size());
                        rememberCol(); paintHomeLight(); prefetchAround();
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
                if (!recordsMode.isEmpty()) {
                    exitRecordsToRail();
                    lastBackAt = 0;
                    break;
                }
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










    // ---------- v8.22.15 home filter panel ----------
    private boolean moreVisible() {
        if (railIdx < railNames.size()
                && "推荐".equals(railNames.get(railIdx)))
            return false; // boss: 推荐不用筛选
        return recordsMode.isEmpty() && !rows.isEmpty()
                && !rows.get(0).vods.isEmpty();
    }

    private void paintMoreBtn() {
        if (moreBtn == null) return;
        boolean vis = moreVisible();
        moreBtn.setVisibility(vis ? View.VISIBLE : View.INVISIBLE);
        if (!vis) return;
        int[] sel = railIdx < railTypeIds.size()
                ? filterApplied.get(railTypeIds.get(railIdx)) : null;
        boolean active = false;
        if (sel != null) for (int v : sel) if (v > 0) active = true;
        moreBtn.setText(active ? "筛选 · 已选  ›" : "更多  ›");
        moreBtn.setBackground(focusZone == 7
                ? Glass.rowFocused(this, 20)
                : Glass.pill(this, 20));
        moreBtn.setTextColor(focusZone == 7
                ? Glass.focusTextColor() : 0xFFFFFFFF);
        moreBtn.setScaleX(focusZone == 7 ? 1.06f : 1f);
        moreBtn.setScaleY(focusZone == 7 ? 1.06f : 1f);
    }

    private String filterBucket() {
        String name = railIdx < railNames.size()
                ? railNames.get(railIdx) : "";
        return Cms.bucketOf(name);
    }

    /** {groupTitle, options...} per category (boss: 电视剧=电影，
     *  综艺/动漫/纪录片各一套). */
    private java.util.List<String[]> sourceFilterDefs() {
        try {
            Store.Api api = currentApi();
            if (api == null || rows.isEmpty()) return null;
            String tid = rows.get(0).typeId;
            if (tid == null || tid.isEmpty() || tid.startsWith("@"))
                return null;
            java.util.List<String[]> out = new ArrayList<>();
            java.util.List<String[]> defs = SpiderEngine.get(this)
                    .filtersFor(api, tid);
            if (defs.isEmpty()) {
                // bucket row id may be parent; filters may be
                // keyed by serving child category ids
                for (Cms.Category c : Cms.categoriesForBucket(
                        categories, filterBucket())) {
                    defs = SpiderEngine.get(this)
                            .filtersFor(api, c.id);
                    if (!defs.isEmpty()) break;
                }
            }
            for (String[] f : defs) {
                if (f.length < 4 || f[0].isEmpty()) continue;
                java.util.List<String> row = new ArrayList<>();
                row.add(f[0]); row.add(f[1].isEmpty() ? f[0] : f[1]);
                if (!"全部".equals(f[2])) { row.add("全部"); row.add(""); }
                for (int i = 2; i + 1 < f.length; i += 2) {
                    if (f[i].isEmpty()) continue;
                    row.add(f[i]); row.add(f[i + 1]);
                }
                if (row.size() >= 6) out.add(row.toArray(new String[0]));
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable t) { return null; }
    }

    private String[][] filterGroups() {
        if (filterSrcDefs != null) {
            String[][] g = new String[filterSrcDefs.size()][];
            for (int i = 0; i < g.length; i++) {
                String[] f = filterSrcDefs.get(i);
                java.util.List<String> opts = new ArrayList<>();
                opts.add(f[1]);
                for (int oi = 2; oi + 1 < f.length; oi += 2)
                    opts.add(f[oi]);
                g[i] = opts.toArray(new String[0]);
            }
            return g;
        }
        return localFilterGroups();
    }

    private String[][] localFilterGroups() {
        String[] years = {"年份", "全部", "2026", "2025", "2024",
                "2023", "2022", "2021", "2020-2016", "2015-2011",
                "2010-2006", "2005-2001", "2000及更早"};
        String[] rating = {"评分", "全部", "9分以上", "8分以上",
                "7分以上", "6分以上"};
        String[] clarity = {"清晰度", "全部", "4K", "1080P",
                "720P", "HD"};
        String b = filterBucket();
        if ("综艺".equals(b)) return new String[][]{years,
                {"类型", "全部", "真人秀", "脱口秀", "选秀",
                        "访谈", "竞技", "美食", "旅行"},
                {"地区", "全部", "内地", "港台", "欧美", "日韩"},
                rating, clarity};
        if ("动漫".equals(b)) return new String[][]{years,
                {"类型", "全部", "热血", "治愈", "搞笑", "冒险",
                        "恋爱", "机甲", "悬疑"},
                {"地区", "全部", "国漫", "日漫", "美漫", "韩漫"},
                rating, clarity};
        if ("纪录片".equals(b)) return new String[][]{years,
                {"类型", "全部", "自然", "历史", "人文", "科技",
                        "美食", "探险"},
                {"地区", "全部", "内地", "港台", "欧美", "日韩"},
                rating, clarity};
        return new String[][]{years,
                {"类型", "全部", "剧情", "喜剧", "动作", "科幻",
                        "悬疑", "爱情", "犯罪", "战争"},
                {"地区", "全部", "内地", "港台", "欧美", "日韩",
                        "泰国"},
                rating, clarity};
    }

    private boolean filterMatch(Cms.Vod v, int[] sel) {
        // v8.22.17 boss: 筛选完全不准 (2022/动作/内地 came back
        // wrong). Root: v8.22.16 let UNKNOWN fields pass, so
        // most rows (name/pic/remarks only) matched anything.
        // Now 宁可少不可错: every selected criterion needs
        // POSITIVE evidence -- vod fields or identity-checked
        // TMDB meta (exact title + year gate in pickMeta).
        // Unknown = excluded. Confirm first batch-enriches
        // missing meta (filterEnrichThenApply) so strictness
        // does not collapse to near-zero.
        String[][] g = localFilterGroups();
        TmdbArt.Meta meta = tmdbMetaFor(v.name, v.year);
        if (meta == null && (v.year == null || v.year.isEmpty()))
            meta = tmdbMetaFor(v.name, "");
        if (sel[0] > 0) {  // year: vod_year or meta year only
            int y = parseYear(v.year);
            if (y == 0 && meta != null) y = parseYear(meta.year);
            if (y == 0) return false;
            boolean ok;
            if (sel[0] <= 6) ok = y == 2027 - sel[0];
            else if (sel[0] == 7) ok = y >= 2016 && y <= 2020;
            else if (sel[0] == 8) ok = y >= 2011 && y <= 2015;
            else if (sel[0] == 9) ok = y >= 2006 && y <= 2010;
            else if (sel[0] == 10) ok = y >= 2001 && y <= 2005;
            else ok = y <= 2000;
            if (!ok) return false;
        }
        if (sel[1] > 0) {  // genre: meta genres / typeName only,
            // never title or synopsis keywords
            String hay = (meta == null ? "" : meta.genres) + " "
                    + (isGenreText(v.typeName) ? v.typeName : "");
            if (hay.trim().isEmpty()) return false;
            if (!genreHit(hay, g[1][sel[1]])) return false;
        }
        if (sel[2] > 0) {  // area: vod area/lang/typeName or
            // TMDB origin_country codes
            String a = (v.area == null ? "" : v.area) + " "
                    + (v.lang == null ? "" : v.lang) + " "
                    + (v.typeName == null ? "" : v.typeName) + " "
                    + originText(meta == null ? "" : meta.origin);
            Boolean ok = areaHit(a, g[2][sel[2]]);
            if (ok == null || !ok) return false;
        }
        if (sel[3] > 0) {  // rating: known score required
            double sc = parseScore(v.score);
            if (meta != null)
                sc = Math.max(sc, parseScore(meta.rating));
            String db = doubanRatingFor(v, v);
            if (db != null) sc = Math.max(sc, parseScore(db));
            if (sc <= 0 || sc < 10 - sel[3]) return false;
        }
        if (sel[4] > 0) {  // clarity: explicit tag required
            String hay = ((v.remarks == null ? "" : v.remarks)
                    + " " + (v.name == null ? "" : v.name))
                    .toUpperCase(Locale.US);
            boolean has4k = hay.contains("4K")
                    || hay.contains("2160");
            boolean has1080 = has4k || hay.contains("1080");
            boolean has720 = hay.contains("720");
            boolean hasHd = has1080 || has720
                    || hay.contains("HD") || hay.contains("高清");
            boolean ok;
            switch (g[4][sel[4]]) {
                case "4K": ok = has4k; break;
                case "1080P": ok = has1080; break;
                case "720P": ok = has720 || has1080; break;
                default: ok = hasHd;
            }
            if (!ok) return false;
        }
        return true;
    }

    /** TMDB origin codes -> area words areaHit understands. */
    private static String originText(String codes) {
        if (codes == null || codes.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String c : codes.split(" ")) {
            switch (c) {
                case "CN": b.append("内地 "); break;
                case "HK": b.append("香港 "); break;
                case "TW": b.append("台湾 "); break;
                case "JP": b.append("日本 "); break;
                case "KR": b.append("韩国 "); break;
                case "TH": b.append("泰国 "); break;
                case "US": b.append("美国 "); break;
                case "GB": b.append("英国 "); break;
                case "FR": b.append("法国 "); break;
                case "DE": b.append("德国 "); break;
                case "CA": b.append("加拿大 "); break;
                case "ES": b.append("西班牙 "); break;
                case "RU": b.append("俄罗斯 "); break;
                case "IN": b.append("印度 "); break;
                default: break;
            }
        }
        return b.toString();
    }

    private static int parseYear(String ys) {
        try {
            if (ys == null) return 0;
            ys = ys.trim();
            if (ys.length() >= 4)
                return Integer.parseInt(ys.substring(0, 4));
        } catch (Throwable ignored) {}
        return 0;
    }

    private static int yearInText(String t) {
        if (t == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(19|20)\\d{2}").matcher(t);
        return m.find() ? Integer.parseInt(m.group()) : 0;
    }

    private static double parseScore(String s) {
        try { return Double.parseDouble(s.trim()); }
        catch (Throwable ignored) { return 0; }
    }

    private static boolean isGenreText(String t) {
        if (t == null) return false;
        String[] gs = {"剧情","喜剧","动作","科幻","悬疑","爱情",
                "犯罪","战争","冒险","动画","惊悚","恐怖","奇幻",
                "真人秀","脱口秀","选秀","访谈","竞技","美食",
                "旅行","热血","治愈","搞笑","恋爱","机甲","自然",
                "历史","人文","科技","探险","纪录"};
        for (String x : gs) if (t.contains(x)) return true;
        return false;
    }

    private static boolean genreHit(String hay, String want) {
        if (hay.contains(want)) return true;
        // only true equivalences, no loose neighbours
        // （悬疑≠犯罪， 科幻≠奇幻， 自然≠纪录 removed v8.22.17)
        switch (want) {
            case "搞笑": return hay.contains("喜剧");
            case "恋爱": return hay.contains("爱情");
            case "热血": return hay.contains("动作");
            default: return false;
        }
    }

    /** null = area unknown in list data (do not exclude). */
    private static Boolean areaHit(String a, String want) {
        String[] known = {"内地","大陆","中国","香港","台湾","港台",
                "美国","英国","法国","德国","欧美","加拿大","西班牙",
                "日本","韩国","日韩","泰国","印度","俄罗斯"};
        boolean any = false;
        for (String k : known) if (a.contains(k)) any = true;
        if (!any) return null;
        switch (want) {
            case "内地": case "国漫":
                if (a.contains("内地") || a.contains("大陆"))
                    return true;
                return a.contains("中国")
                        && !a.contains("香港")
                        && !a.contains("台湾");
            case "港台":
                return a.contains("香港") || a.contains("台湾")
                        || a.contains("港台");
            case "欧美": case "美漫":
                return a.contains("美国") || a.contains("英国")
                        || a.contains("法国") || a.contains("德国")
                        || a.contains("欧美") || a.contains("加拿大")
                        || a.contains("西班牙") || a.contains("俄罗斯");
            case "日韩":
                return a.contains("日本") || a.contains("韩国")
                        || a.contains("日韩");
            case "日漫": return a.contains("日本");
            case "韩漫": return a.contains("韩国");
            case "泰国": return a.contains("泰国");
            default: return a.contains(want);
        }
    }

    private void applyStoredFilter() {
        if (rows.isEmpty() || railIdx >= railTypeIds.size()) return;
        int[] sel = filterApplied.get(railTypeIds.get(railIdx));
        Row r = rows.get(0);
        String key = sel == null ? ""
                : java.util.Arrays.toString(sel);
        if (r.filterExtend != null && key.equals(r.filterKey))
            return; // already source-filtered page
        if (key.equals(r.filterKey)) return;
        if (sel != null && sel.length != 5) return;
        if (r.allVods == null)
            r.allVods = new ArrayList<>(r.vods);
        r.vods.clear();
        if (sel == null) r.vods.addAll(r.allVods);
        else for (Cms.Vod v : r.allVods)
            if (filterMatch(v, sel)) r.vods.add(v);
        r.filterKey = key;
        colIdx = Math.max(0, Math.min(colIdx,
                Math.max(0, r.vods.size() - 1)));
    }

    /** Frosted glass: blurred backdrop crop + tint + top
     *  highlight + bright edge. Static bitmap, no per-frame
     *  blur cost on TV. Uniform 24dp corners, fully on-screen. */
    private android.graphics.drawable.Drawable frostBg() {
        java.util.List<android.graphics.drawable.Drawable> layers =
                new ArrayList<>();
        if (heroBackdropBmp != null
                && !heroBackdropBmp.isRecycled()) {
            try {
                int w = heroBackdropBmp.getWidth();
                int h = heroBackdropBmp.getHeight();
                Bitmap crop = Bitmap.createBitmap(heroBackdropBmp,
                        w * 2 / 3, 0, w / 3, h);
                Bitmap small = Bitmap.createScaledBitmap(crop,
                        36, 64, true);
                Bitmap blur = Bitmap.createScaledBitmap(small,
                        180, 320, true);
                android.graphics.drawable.BitmapDrawable bd =
                        new android.graphics.drawable.BitmapDrawable(
                                getResources(), blur);
                bd.setAlpha(210);
                layers.add(bd);
            } catch (Throwable ignored) {}
        }
        GradientDrawable tint = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Glass.withAlpha(
                        Glass.shade(Glass.backdropColors()[0], 0.8f),
                        0xB8),
                        Glass.withAlpha(Glass.baseColor(), 0xC8),
                        Glass.withAlpha(
                                Glass.backdropColors()[2], 0xD8)});
        tint.setCornerRadius(dp(24));
        tint.setStroke(Math.max(1, dp(1.2f)), 0x99FFFFFF);
        layers.add(tint);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x40FFFFFF, 0x12FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(dp(24));
        layers.add(sheen);
        GradientDrawable edge = new GradientDrawable();
        edge.setColor(0x00000000);
        edge.setCornerRadius(dp(24));
        edge.setStroke(Math.max(1, dp(1f)), 0x66FFFFFF);
        layers.add(edge);
        return new android.graphics.drawable.LayerDrawable(
                layers.toArray(
                        new android.graphics.drawable.Drawable[0]));
    }

    private void openFilterPanel() {
        if (!moreVisible()) return;
        String type = railTypeIds.get(railIdx);
        filterSrcDefs = sourceFilterDefs();
        int ng = filterGroups().length;
        int[] cur = filterApplied.get(type);
        filterPending = cur != null && cur.length == ng
                ? cur.clone() : new int[ng];
        filterGroup = 0; filterBtn = 1;
        closeFilterPanel(false, null, false);
        filterOverlay = new FrameLayout(this);
        View scrim = new View(this);
        scrim.setBackgroundColor(0x33000000);
        filterOverlay.addView(scrim, match());
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(26), dp(16), dp(26), dp(14));
        panel.setBackground(frostBg());
        panel.setClipToOutline(true);
        panel.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view,
                    android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), dp(24));
            }
        });
        panel.setElevation(dp(18));
        String catName = railIdx < railNames.size()
                ? railNames.get(railIdx) : "";
        TextView title = tv("筛选 · " + catName, 20,
                Glass.themed(0xFFFFFFFF), true);
        panel.addView(title);
        TextView sub = tv("上下换组 · 左右选择 · 确定应用",
                12, Glass.themed(0xCCFFFFFF), false);
        sub.setPadding(0, dp(2), 0, dp(4));
        panel.addView(sub);
        filterChips.clear();
        filterScrolls.clear();
        String[][] groups = filterGroups();
        // interface may define many groups: scroll, buttons fixed
        android.widget.ScrollView groupScroll =
                new android.widget.ScrollView(this);
        filterGroupScroll = groupScroll;
        filterGroupViews.clear();
        groupScroll.setVerticalScrollBarEnabled(false);
        LinearLayout groupsBox = new LinearLayout(this);
        groupsBox.setOrientation(LinearLayout.VERTICAL);
        groupScroll.addView(groupsBox);
        panel.addView(groupScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        for (int gi = 0; gi < groups.length; gi++) {
            // v8.22.20 boss: interface genre group is named
            // 剧情; display 类型 only, filter key unchanged
            String gName = "剧情".equals(groups[gi][0])
                    ? "类型" : groups[gi][0];
            TextView gt = tv(gName, 14,
                    Glass.themed(0xE6FFFFFF), true);
            gt.setPadding(dp(2), dp(5), 0, dp(3));
            filterGroupViews.add(gt);
            groupsBox.addView(gt);
            LinearLayout chipRow = new LinearLayout(this);
            chipRow.setOrientation(LinearLayout.HORIZONTAL);
            List<TextView> row = new ArrayList<>();
            for (int oi = 1; oi < groups[gi].length; oi++) {
                TextView chip = tv(groups[gi][oi], 13,
                        Glass.themed(0xFFFFFFFF), false);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setPadding(dp(13), dp(5), dp(13), dp(5));
                LinearLayout.LayoutParams clp =
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.setMargins(0, 0, dp(8), 0);
                chipRow.addView(chip, clp);
                row.add(chip);
            }
            android.widget.HorizontalScrollView hsv =
                    new android.widget.HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setClipToPadding(false);
            chipRow.setPadding(dp(2), dp(2), dp(10), dp(2));
            hsv.addView(chipRow);
            groupsBox.addView(hsv);
            filterScrolls.add(hsv);
            filterChips.add(row);
        }
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setClipChildren(false);
        btnRow.setClipToPadding(false);
        filterResetBtn = tv("重置", 15,
                Glass.themed(0xFFFFFFFF), true);
        filterOkBtn = tv("确定", 15,
                Glass.themed(0xFFFFFFFF), true);
        for (TextView b : new TextView[]{filterResetBtn,
                filterOkBtn}) {
            // v8.22.17 boss photo: button text gone -- row was
            // squeezed flat by the tall panel (text clipped)
            // and white-on-yellow focus washed out. Fixed
            // height + no font padding + contrast text color.
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setIncludeFontPadding(false);
            // v8.22.18 boss photo: sides clipped square --
            // fixed capsule size inside panel, no big padding
            b.setPadding(0, 0, 0, 0);
            b.setClipToOutline(true);
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(dp(148), dp(48));
            blp.setMargins(dp(8), 0, dp(8), 0);
            btnRow.addView(b, blp);
        }
        LinearLayout.LayoutParams brlp =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(10);
        panel.addView(btnRow, brlp);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                dp(452), ViewGroup.LayoutParams.MATCH_PARENT);
        plp.gravity = Gravity.RIGHT;
        plp.setMargins(0, dp(28), dp(28), dp(28));
        filterPanelView = panel;
        filterClosing = false;
        filterOverlay.addView(panel, plp);
        root.addView(filterOverlay, match());
        filterOpen = true;
        panel.setTranslationX(dp(480));
        panel.animate().translationX(0).setDuration(260).start();
        paintFilterPanel();
        if (filterSrcDefs == null) fetchSourceFilters();
    }

    /** v8.22.19: fresh home cache skips Gateway.home, so
     *  interface filter defs were never harvested this
     *  session and panel fell back to local groups. Fetch
     *  home once on panel open; rebuild with interface
     *  groups when they arrive. */
    private void fetchSourceFilters() {
        Store.Api api = currentApi();
        if (api == null || rows.isEmpty()) return;
        String key = api.url + "|" + rows.get(0).typeId;
        if (key.equals(filterFetchKey)) return;
        filterFetchKey = key;
        bgRun(() -> {
            SpiderEngine.get(this).home(api,
                    SpiderEngine.CALL_TIMEOUT_MS);
            main.post(() -> {
                if (!filterOpen) return;
                java.util.List<String[]> defs =
                        sourceFilterDefs();
                if (defs != null) {
                    toast("已读取接口筛选分类");
                    closeFilterPanel(false, null, false);
                    openFilterPanel();
                }
            });
        });
    }

    private void paintFilterPanel() {
        for (int gi = 0; gi < filterChips.size(); gi++) {
            List<TextView> row = filterChips.get(gi);
            for (int oi = 0; oi < row.size(); oi++) {
                boolean sel = filterPending[gi] == oi;
                boolean foc = filterGroup == gi && sel;
                TextView chip = row.get(oi);
                String label = filterGroups()[gi][oi + 1];
                chip.setText(sel && oi > 0 ? "✓ " + label : label);
                chip.setBackground(foc
                        ? Glass.rowFocused(this, 18)
                        : sel ? Glass.chipSelected(this, 18)
                        : Glass.pill(this, 18));
                chip.setTextColor(foc
                        ? Glass.focusTextColor()
                        : 0xFFFFFFFF);
                chip.setScaleX(foc ? 1.07f : 1f);
                chip.setScaleY(foc ? 1.07f : 1f);
            }
        }
        // v8.22.19 boss: 清晰度行被裁且不滚动 -- vertical
        // scroll must follow focused group too
        if (filterGroupScroll != null
                && filterGroup < filterGroupViews.size()) {
            final View gv = filterGroupViews.get(filterGroup);
            filterGroupScroll.post(() -> {
                int top = gv.getTop() - dp(4);
                int bottom = top + dp(84);
                int y = filterGroupScroll.getScrollY();
                int vh = filterGroupScroll.getHeight();
                if (top < y) filterGroupScroll.smoothScrollTo(0, top);
                else if (bottom > y + vh)
                    filterGroupScroll.smoothScrollTo(0,
                            bottom - vh);
            });
        }
        // keep focused chip fully visible (row scrolls)
        if (filterGroup < filterScrolls.size()
                && filterGroup < filterChips.size()) {
            final android.widget.HorizontalScrollView hsv =
                    filterScrolls.get(filterGroup);
            final TextView chip = filterChips.get(filterGroup)
                    .get(Math.min(filterPending[filterGroup],
                            filterChips.get(filterGroup).size() - 1));
            hsv.post(() -> {
                int left = chip.getLeft() - dp(6);
                int right = chip.getRight() + dp(6);
                int x = hsv.getScrollX(), w = hsv.getWidth();
                if (left < x) hsv.smoothScrollTo(left, 0);
                else if (right > x + w)
                    hsv.smoothScrollTo(right - w, 0);
            });
        }
        if (filterResetBtn != null) {
            boolean rf = filterGroup == filterChips.size() && filterBtn == 0;
            boolean of = filterGroup == filterChips.size() && filterBtn == 1;
            filterResetBtn.setText("重置");
            filterOkBtn.setText("确定");
            filterResetBtn.setBackground(rf
                    ? Glass.rowFocused(this, 24)
                    : Glass.pill(this, 24));
            filterOkBtn.setBackground(of
                    ? Glass.rowFocused(this, 24)
                    : Glass.chipSelected(this, 24));
            filterResetBtn.setTextColor(rf
                    ? Glass.focusTextColor() : 0xFFFFFFFF);
            filterOkBtn.setTextColor(of
                    ? Glass.focusTextColor() : 0xFFFFFFFF);
        }
    }

    private void closeFilterPanel(boolean refocus) {
        closeFilterPanel(refocus, null, true);
    }

    /** Slide-out symmetric with slide-in (boss). */
    private void closeFilterPanel(boolean refocus,
                                  Runnable after, boolean animate) {
        if (filterOverlay == null) {
            filterOpen = false;
            if (after != null) after.run();
            return;
        }
        if (filterClosing) return;
        final FrameLayout ov = filterOverlay;
        final View panel = filterPanelView;
        filterOpen = false;
        if (!animate || panel == null) {
            root.removeView(ov);
            if (filterOverlay == ov) filterOverlay = null;
            filterPanelView = null;
            if (refocus) { focusZone = 7; paintHome(); }
            if (after != null) after.run();
            return;
        }
        filterClosing = true;
        panel.animate().translationX(dp(480)).setDuration(240)
                .withEndAction(() -> {
                    root.removeView(ov);
                    if (filterOverlay == ov) filterOverlay = null;
                    filterPanelView = null;
                    filterClosing = false;
                    if (refocus) { focusZone = 7; paintHome(); }
                    if (after != null) after.run();
                }).start();
    }

    private boolean filterKey(int code) {
        String[][] groups = filterGroups();
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                closeFilterPanel(true);
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                filterGroup = Math.max(0, filterGroup - 1);
                paintFilterPanel();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                filterGroup = Math.min(groups.length, filterGroup + 1);
                paintFilterPanel();
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (filterGroup < groups.length) {
                    int n = groups[filterGroup].length - 1;
                    filterPending[filterGroup] =
                            (filterPending[filterGroup] + n - 1) % n;
                } else filterBtn = 0;
                paintFilterPanel();
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (filterGroup < groups.length) {
                    int n = groups[filterGroup].length - 1;
                    filterPending[filterGroup] =
                            (filterPending[filterGroup] + 1) % n;
                } else filterBtn = 1;
                paintFilterPanel();
                break;
        }
        return true;
    }

    private void filterOk() {
        // v8.22.19 boss: 筛选没作用 -- OK on a group only
        // jumped to confirm row, needing a second OK.
        // OK anywhere (except reset focus) applies now.
        if (filterGroup < filterGroups().length)
            filterBtn = 1;
        String type = railTypeIds.get(railIdx);
        if (filterBtn == 0) {
            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                if (!rows.isEmpty()
                        && rows.get(0).filterExtend != null) {
                    rows.get(0).filterExtend = null;
                    rows.get(0).filterLocalSel = null;
                    rows.get(0).filterKey = "";
                    loadRowsForRail();
                } else renderRows();
                enterPosters(true);
                toast("筛选已重置");
            }, true);
            return;
        }
        boolean any = false;
        for (int v : filterPending) if (v > 0) any = true;
        if (!any) {
            closeFilterPanel(false, () -> {
                filterApplied.remove(type);
                colIdx = 0;
                if (!rows.isEmpty()
                        && rows.get(0).filterExtend != null) {
                    rows.get(0).filterExtend = null;
                    rows.get(0).filterLocalSel = null;
                    rows.get(0).filterKey = "";
                    loadRowsForRail();
                } else renderRows();
                enterPosters(true);
            }, true);
            return;
        }
        // v8.22.17 strict filter needs evidence: batch-enrich
        // missing TMDB meta for the whole row first, then
        // count/apply. Never apply an empty result silently.
        final int[] applied = filterPending.clone();
        toast("正在核对筛选条件…");
        filterEnrichThenApply(type, applied);
    }

    private void filterEnrichThenApply(String type, int[] applied) {
        if (filterSrcDefs != null) { // interface groups: direct
            Store.Api api = currentApi();
            Row row0 = rows.get(0);
            java.util.Map<String, String> extend =
                    new java.util.HashMap<>();
            for (int gi = 0; gi < filterSrcDefs.size()
                    && gi < applied.length; gi++) {
                if (applied[gi] <= 0) continue;
                String[] f = filterSrcDefs.get(gi);
                int oi = 2 + (applied[gi] - 1) * 2;
                // applied index counts 全部 as 0; defs include it
                oi = 2 + applied[gi] * 2;
                if (oi + 1 < f.length && !f[oi + 1].isEmpty())
                    extend.put(f[0], f[oi + 1]);
            }
            if (extend.isEmpty()) { filterLocalApply(type, applied); return; }
            final java.util.Map<String, String> extF = extend;
            bg.execute(() -> {
                Cms.Page p = SpiderEngine.get(this)
                        .categoryFiltered(api, row0.typeId, 1, extF,
                                SpiderEngine.CALL_TIMEOUT_MS).page;
                main.post(() -> {
                    if (p == null || p.list.isEmpty()) {
                        toast("接口没有符合的，换个条件试试");
                        return;
                    }
                    Row r = rows.get(0);
                    if (r.origVods == null && r.allVods != null)
                        r.origVods = r.allVods;
                    r.allVods = new ArrayList<>(p.list);
                    r.vods.clear(); r.vods.addAll(p.list);
                    r.page = 1;
                    r.pageCount = Math.max(1, p.pageCount);
                    r.hasMore = r.pageCount > 1 || p.list.size() >= 10;
                    r.filterExtend = extF;
                    r.filterLocalSel = new int[0]; // interface-trusted
                    r.filterKey = java.util.Arrays.toString(applied);
                    filterApplied.put(type, applied);
                    colIdx = 0;
                    closeFilterPanel(false, () -> {
                        renderRows(); enterPosters(true);
                        toast("已筛选出 " + r.vods.size() + " 部");
                    }, true);
                });
            });
            return;
        }
        // v8.22.17 boss: interface category filter first --
        // source returns a full filtered page (pageable via
        // extend on load-more); unsupported criteria stay as
        // local strict post-filter; no source support at all
        // or empty source page -> local strict path below.
        Store.Api api = currentApi();
        Row row0 = rows.get(0);
        if (api != null && row0.typeId != null
                && !row0.typeId.isEmpty()
                && !row0.typeId.startsWith("@")) {
            java.util.Map<String, String> extend =
                    new java.util.HashMap<>();
            // v8.22.18 boss: still many mismatches -- root was
            // mapped groups zeroed in localSel, blindly trusting
            // source (many ignore extend / return unfiltered).
            // NEVER zero: full criteria re-verified locally
            // with positive evidence on every returned item.
            int[] localSel = applied.clone();
            buildSourceExtend(api, row0.typeId, applied,
                    extend, localSel);
            if (!extend.isEmpty()) {
                final java.util.Map<String, String> extF = extend;
                final int[] localF = localSel;
                bg.execute(() -> {
                    Cms.Page p = SpiderEngine.get(this)
                            .categoryFiltered(api, row0.typeId, 1,
                                    extF,
                                    SpiderEngine.CALL_TIMEOUT_MS)
                            .page;
                    if (p != null) enrichMeta(p.list);
                    main.post(() -> {
                        if (p == null || p.list.isEmpty()) {
                            filterLocalApply(type, applied);
                            return;
                        }
                        Row r = rows.get(0);
                        if (r.origVods == null && r.allVods != null)
                            r.origVods = r.allVods;
                        r.allVods = new ArrayList<>(p.list);
                        r.vods.clear();
                        for (Cms.Vod v : p.list)
                            if (filterMatch(v, localF))
                                r.vods.add(v);
                        if (r.vods.isEmpty()) {
                            filterLocalApply(type, applied);
                            return;
                        }
                        r.page = 1;
                        r.pageCount = Math.max(1, p.pageCount);
                        r.hasMore = r.pageCount > 1
                                || p.list.size() >= 10;
                        r.filterExtend = extF;
                        r.filterLocalSel = localF;
                        r.filterKey =
                                java.util.Arrays.toString(applied);
                        filterApplied.put(type, applied);
                        colIdx = 0;
                        closeFilterPanel(false, () -> {
                            renderRows();
                            enterPosters(true);
                            toast("已筛选出 " + r.vods.size()
                                    + " 部");
                        }, true);
                    });
                });
                return;
            }
        }
        filterLocalApply(type, applied);
    }

    /** Map panel selections to source filter options by
     *  group name/key + option name/value. Handled groups are
     *  zeroed in localSel; the rest stay local-strict. */
    private void buildSourceExtend(Store.Api api, String tid,
            int[] applied, java.util.Map<String, String> extend,
            int[] localSel) {
        String[][] g = localFilterGroups();
        String[][] groupKeys = {
            {"年份", "year"}, {"类型", "class", "genre", "type"},
            {"地区", "area", "region"}, {"评分", "score"},
            {"清晰度", "clarity", "quality"}};
        for (String[] f : SpiderEngine.get(this)
                .filtersFor(api, tid)) {
            if (f.length < 4) continue;
            String key = f[0], name = f[1];
            for (int gi = 0; gi < 5; gi++) {
                if (applied[gi] <= 0 || localSel[gi] <= 0)
                    continue;
                boolean groupHit = name.equals(g[gi][0]);
                for (String k : groupKeys[gi])
                    if (key.equalsIgnoreCase(k)) groupHit = true;
                if (!groupHit) continue;
                String want = g[gi][applied[gi]];
                for (int oi = 2; oi + 1 < f.length; oi += 2) {
                    if (f[oi].equals(want)) {
                        extend.put(key, f[oi + 1]);
                        break; // localSel NOT zeroed (see above)
                    }
                }
            }
        }
    }

    /** Batch TMDB meta for strict evidence (bg thread). */
    private void enrichMeta(List<Cms.Vod> base) {
        List<String[]> need = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Cms.Vod v : base) {
            String key = v.name + "|" + v.year;
            if (tmdbMetaFor(v.name, v.year) == null
                    && seen.add(key))
                need.add(new String[]{v.name,
                        v.year == null ? "" : v.year});
        }
        for (int i = 0; i < need.size(); i += 12) {
            List<String[]> chunk = need.subList(i,
                    Math.min(need.size(), i + 12));
            try {
                TmdbArt.BatchResult br = TmdbArt.fetchBatch(
                        new ArrayList<>(chunk), true, false,
                        TmdbArt.effectiveKey(store.tmdbKey()));
                if (br != null && br.items != null)
                    for (TmdbArt.BatchItem b : br.items)
                        if (b.meta != null && !b.meta.isEmpty())
                            tmdbMetaCache.put(
                                    b.title + "|" + b.year, b.meta);
            } catch (Throwable ignored) {}
        }
    }

    private void filterLocalApply(String type, int[] applied) {
        Row r = rows.get(0);
        if (r.filterExtend != null) {
            r.filterExtend = null; r.filterLocalSel = null;
            r.filterKey = "";
            if (r.origVods != null) {
                r.allVods = r.origVods; r.origVods = null;
                r.vods.clear(); r.vods.addAll(r.allVods);
            }
        }
        List<Cms.Vod> base = new ArrayList<>(
                r.allVods != null ? r.allVods : r.vods);
        List<String[]> need = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Cms.Vod v : base) {
            String key = v.name + "|" + v.year;
            if (tmdbMetaFor(v.name, v.year) == null
                    && seen.add(key))
                need.add(new String[]{v.name,
                        v.year == null ? "" : v.year});
        }
        Runnable apply = () -> {
            int hit = 0;
            for (Cms.Vod v : base)
                if (filterMatch(v, applied)) hit++;
            if (hit == 0) {
                toast("没有完全符合的，换个条件试试");
                return;
            }
            final int hitF = hit;
            closeFilterPanel(false, () -> {
                Row rr = rows.get(0);
                if (rr.allVods == null)
                    rr.allVods = new ArrayList<>(base);
                rr.vods.clear();
                for (Cms.Vod v : base)
                    if (filterMatch(v, applied)) rr.vods.add(v);
                rr.filterKey =
                        java.util.Arrays.toString(applied);
                filterApplied.put(type, applied);
                colIdx = 0;
                renderRows();
                enterPosters(true);
                toast("已筛选出 " + hitF + " 部");
            }, true);
        };
        if (need.isEmpty()) { apply.run(); return; }
        bg.execute(() -> {
            for (int i = 0; i < need.size(); i += 12) {
                List<String[]> chunk = need.subList(i,
                        Math.min(need.size(), i + 12));
                try {
                    TmdbArt.BatchResult br = TmdbArt.fetchBatch(
                            new ArrayList<>(chunk), true, false,
                            TmdbArt.effectiveKey(store.tmdbKey()));
                    if (br != null && br.items != null)
                        for (TmdbArt.BatchItem b : br.items)
                            if (b.meta != null && !b.meta.isEmpty())
                                tmdbMetaCache.put(
                                        b.title + "|" + b.year,
                                        b.meta);
                } catch (Throwable ignored) {}
            }
            main.post(apply);
        });
    }

    private boolean searchKey(int code) {
        int cols = 10;
        List<String> keys = kbKeys();
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                if (personalMode) {
                    personalMode = false; setIdx = 4;
                    renderSettings();
                } else {
                    showScreen(Screen.HOME);
                    loadHome();
                }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (searchFocusGrid) {
                    if (searchGridIdx % 3 == 0) searchFocusGrid = false;
                    else searchGridIdx--;
                } else kbIdx = Math.max(0, kbIdx - 1);
                paintSearchFocus();
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (searchFocusGrid) {
                    if (searchGridIdx + 1 < searchResults.size()) {
                        searchGridIdx++;
                        if (searchGridIdx >= searchShown) {
                            searchShown = Math.min(
                                    searchResults.size(),
                                    searchShown + 9);
                            if (searchResults.size() >= searchCap)
                                expandSearch();
                        }
                    }
                } else if ((kbIdx + 1) % cols == 0 && !searchResults.isEmpty()) {
                    searchFocusGrid = true;
                } else kbIdx = Math.min(keys.size() - 1, kbIdx + 1);
                // full render only when a new batch was revealed
                if (searchCardViews.size()
                        < Math.min(searchShown, searchResults.size()))
                    renderSearch();
                else paintSearchFocus();
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (searchFocusGrid) searchGridIdx = Math.max(0, searchGridIdx - 3);
                else kbIdx = Math.max(0, kbIdx - cols);
                paintSearchFocus();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (searchFocusGrid) {
                    // v8.20.09 scroll down = next batch of 9
                    int next = Math.min(searchResults.size() - 1,
                            searchGridIdx + 3);
                    if (searchGridIdx + 3 >= searchShown
                            && searchResults.size() >= searchCap)
                        expandSearch();
                    if (next >= searchShown
                            && searchShown < searchResults.size())
                        searchShown = Math.min(
                                searchResults.size(),
                                searchShown + 9);
                    searchGridIdx = next;
                } else kbIdx = Math.min(keys.size() - 1, kbIdx + cols);
                if (searchCardViews.size()
                        < Math.min(searchShown, searchResults.size()))
                    renderSearch();
                else paintSearchFocus();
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
        scheduleSuggest(); // v8.20.07 1-char suggestions
    }

    /** Repaint settings selection + scroll focused item into view. */
    private void paintSettings() {
        for (int i = 0; i < setItemViews.size(); i++) {
            View item = (View) setItemViews.get(i);
            item.setBackground(i == setIdx ? Glass.rowFocused(this, 16)
                    : Glass.rowIdle(this, 16));
            if (item instanceof TextView) {
                ((TextView) item).setTypeface(i == setIdx
                        ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                Glass.marquee((TextView) item, i == setIdx);
            }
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
                if (personalMode) {
                    personalMode = false; setIdx = 4;
                    renderSettings();
                } else {
                    showScreen(Screen.HOME);
                    loadHome();
                }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (personalMode && (setIdx == 8 || setIdx == 9)) {
                    int dir = code == KeyEvent.KEYCODE_DPAD_RIGHT
                            ? 1 : 6;
                    if (setIdx == 8) {
                        // v8.22.07 preview only; OK confirms.
                        int base = iconPreviewIdx >= 0
                                ? iconPreviewIdx : store.iconIdx();
                        iconPreviewIdx = (base + dir) % 7;
                        refreshPreviewRow(true);
                    } else {
                        int next = (store.bgTheme() + dir)
                                % Glass.themeCount();
                        store.setBgTheme(next);
                        Glass.setTheme(next);
                        applyBackdrop();
                        renderSettingsKeepScroll();
                        toast("背景主题：" + Glass.themeName(next));
                    }
                }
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

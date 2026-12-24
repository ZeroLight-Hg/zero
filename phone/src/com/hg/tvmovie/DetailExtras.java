package com.hg.tvmovie;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.fongmi.android.tv.bean.Site;

import java.util.ArrayList;
import java.util.List;

/**
 * v2.81 detail extras shared by home detail sheet and
 * playback detail (boss: 首页详情与播放详情同步, mockup
 * detail-mockups-v2): 相似推荐款一 (选集上方横滑) / 系列作品 /
 * 剧照图集 (no trailer) / 短评气泡往上飘 + 全部抽屉 /
 * 演员导演作品页. One component + shared caches so both
 * surfaces show the same data. Only playable matches are
 * shown (title+year strict, unmatched skipped, never
 * invented); empty sections stay GONE. Background matching
 * is capped (2 concurrent jobs, few sites per title,
 * sequential candidates, match-one-show-one) so the phone
 * stays cool. Playback start chain untouched.
 */
public final class DetailExtras {

    public interface Host {
        void openVod(Cms.Vod vod);
        boolean active();
    }

    public interface CastListener {
        void onCast(List<TmdbArt.Cast> cast,
                    List<TmdbArt.Cast> directors);
    }

    static final int INK = 0xFFF5F3EF;
    static final int SUB = 0xFFA7A5B3;
    static final int FAINT = 0xFF6E6C7D;
    static final int LINE = 0x14FFFFFF;
    static final int GOLD = 0xFFFFB02E;

    private static final java.util.Map<String, TmdbArt.Extras>
            EXTRAS_CACHE = new java.util.concurrent
                    .ConcurrentHashMap<>();
    private static final java.util.Map<String, Long>
            EXTRAS_TIME = new java.util.concurrent
                    .ConcurrentHashMap<>();
    private static final java.util.Map<String,
            List<DoubanArt.Comment>> COMMENTS_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Cms.Vod>
            MATCH_CACHE = new java.util.concurrent
                    .ConcurrentHashMap<>();
    private static final java.util.Map<String, Long>
            MATCH_MISS = new java.util.concurrent
                    .ConcurrentHashMap<>();
    private static final java.util.concurrent.Semaphore
            MATCH_GATE = new java.util.concurrent
                    .Semaphore(2, true);
    // v2.86 boss: 演员作品还是加载不出. Person page is
    // foreground: it gets its own lane so similar/series
    // rows can never starve it (non-fair gate + two row
    // threads reacquiring per item starved it before).
    private static final java.util.concurrent.Semaphore
            PERSON_GATE = new java.util.concurrent
                    .Semaphore(3, true);
    // v3.34 boss: 只要看过就缓存. Extras （相似/系列/
    // 剧照/演员头像） + person pages （演员作品） persist
    // to a file; seen titles render at once next time,
    // background refresh never blocks the picture.
    private static final java.util.Map<String,
            TmdbArt.PersonPage> PERSON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean visitedLoaded = false;
    private static final Handler VISITED_MAIN =
            new Handler(Looper.getMainLooper());
    private static final Runnable VISITED_SAVE =
            () -> saveVisitedCache();
    private static volatile java.io.File visitedFile;

    private final Activity act;
    private final float u;
    private final PosterLoader posters;
    private final int accent, accent2;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.Random rand = new java.util.Random();

    public final LinearLayout stillsBox, seriesBox,
            similarBox, commentsBox;
    private CastListener castListener;
    private int gen = 0;
    private int bubbleGen = 0;
    private String title = "", year = "", siteKey = "";
    private List<DoubanArt.Comment> comments;
    private FrameLayout personOverlay, stillsOverlay,
            stillViewer, commentsOverlay;
    private View hintView;
    private int hintGen = 0;
    private int personGen = 0;
    private volatile boolean personForceRefresh = false;
    private List<String[]> stills;
    private int stillIdx = 0;
    private ImageView stillImage;
    private TextView stillCount;
    private float stillScale = 1f;

    public DetailExtras(Activity act, float u,
                        PosterLoader posters,
                        int accent, int accent2, Host host) {
        this.act = act;
        this.u = u;
        this.posters = posters;
        this.accent = accent;
        this.accent2 = accent2;
        this.host = host;
        stillsBox = box();
        seriesBox = box();
        similarBox = box();
        commentsBox = box();
        loadVisitedCacheAsync(act);
    }

    private static void scheduleVisitedSave() {
        VISITED_MAIN.removeCallbacks(VISITED_SAVE);
        VISITED_MAIN.postDelayed(VISITED_SAVE, 2000);
    }

    private static org.json.JSONObject titleJson(
            TmdbArt.TitleItem t) throws Exception {
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("name", t.name); o.put("year", t.year);
        o.put("poster", t.poster); o.put("rating", t.rating);
        o.put("mediaType", t.mediaType);
        o.put("label", t.label); o.put("origName", t.origName);
        o.put("id", t.id); o.put("current", t.current);
        return o;
    }

    private static TmdbArt.TitleItem titleFrom(
            org.json.JSONObject o) {
        TmdbArt.TitleItem t = new TmdbArt.TitleItem();
        t.name = o.optString("name");
        t.year = o.optString("year");
        t.poster = o.optString("poster");
        t.rating = o.optString("rating");
        t.mediaType = o.optString("mediaType");
        t.label = o.optString("label");
        t.origName = o.optString("origName");
        t.id = o.optInt("id");
        t.current = o.optBoolean("current");
        return t;
    }

    private static org.json.JSONArray titlesJson(
            List<TmdbArt.TitleItem> list) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray();
        if (list != null)
            for (TmdbArt.TitleItem t : list)
                a.put(titleJson(t));
        return a;
    }

    private static List<TmdbArt.TitleItem> titlesFrom(
            org.json.JSONArray a) {
        List<TmdbArt.TitleItem> out = new ArrayList<>();
        if (a != null)
            for (int i = 0; i < a.length(); i++)
                out.add(titleFrom(a.optJSONObject(i)));
        return out;
    }

    private static org.json.JSONArray castJson(
            List<TmdbArt.Cast> list) throws Exception {
        org.json.JSONArray a = new org.json.JSONArray();
        if (list != null)
            for (TmdbArt.Cast c : list) {
                org.json.JSONObject o =
                        new org.json.JSONObject();
                o.put("name", c.name);
                o.put("character", c.character);
                o.put("avatar", c.avatar);
                o.put("id", c.id); o.put("role", c.role);
                a.put(o);
            }
        return a;
    }

    private static List<TmdbArt.Cast> castFrom(
            org.json.JSONArray a) {
        List<TmdbArt.Cast> out = new ArrayList<>();
        if (a != null)
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                TmdbArt.Cast c = new TmdbArt.Cast();
                c.name = o.optString("name");
                c.character = o.optString("character");
                c.avatar = o.optString("avatar");
                c.id = o.optInt("id");
                c.role = o.optString("role");
                out.add(c);
            }
        return out;
    }

    private static void saveVisitedCache() {
        final java.io.File f = visitedFile;
        if (f == null) return;
        final java.util.Map<String, TmdbArt.Extras> exSnap =
                new java.util.HashMap<>(EXTRAS_CACHE);
        final java.util.Map<String, TmdbArt.PersonPage>
                perSnap = new java.util.HashMap<>(PERSON_CACHE);
        Thread t = new Thread(() -> {
            try {
                org.json.JSONObject root =
                        new org.json.JSONObject();
                org.json.JSONArray exArr =
                        new org.json.JSONArray();
                int n = 0;
                for (java.util.Map.Entry<String,
                        TmdbArt.Extras> e : exSnap.entrySet()) {
                    if (n++ >= 200) break;
                    TmdbArt.Extras ex = e.getValue();
                    if (ex == null || ex.meta.id <= 0) continue;
                    org.json.JSONObject o =
                            new org.json.JSONObject();
                    o.put("k", e.getKey());
                    o.put("metaId", ex.meta.id);
                    o.put("backdrop", ex.meta.backdrop);
                    o.put("poster", ex.meta.poster);
                    o.put("overview", ex.meta.overview);
                    o.put("rating", ex.meta.rating);
                    o.put("logo", ex.meta.logo);
                    o.put("similar", titlesJson(ex.similar));
                    o.put("series", titlesJson(ex.series));
                    org.json.JSONArray st =
                            new org.json.JSONArray();
                    if (ex.stills != null)
                        for (String[] pair : ex.stills) {
                            org.json.JSONArray pr =
                                    new org.json.JSONArray();
                            pr.put(pair.length > 0 ? pair[0] : "");
                            pr.put(pair.length > 1 ? pair[1] : "");
                            st.put(pr);
                        }
                    o.put("stills", st);
                    o.put("cast", castJson(ex.cast));
                    o.put("directors", castJson(ex.directors));
                    exArr.put(o);
                }
                root.put("extras", exArr);
                org.json.JSONArray perArr =
                        new org.json.JSONArray();
                n = 0;
                for (java.util.Map.Entry<String,
                        TmdbArt.PersonPage> e
                        : perSnap.entrySet()) {
                    if (n++ >= 200) break;
                    TmdbArt.PersonPage pg = e.getValue();
                    if (pg == null) continue;
                    org.json.JSONObject o =
                            new org.json.JSONObject();
                    o.put("k", e.getKey());
                    o.put("name", pg.name);
                    o.put("avatar", pg.avatar);
                    o.put("bio", pg.bio);
                    o.put("knownFor", pg.knownFor);
                    o.put("birthday", pg.birthday);
                    o.put("place", pg.place);
                    o.put("id", pg.id);
                    o.put("works", titlesJson(pg.works));
                    perArr.put(o);
                }
                root.put("persons", perArr);
                java.io.File tmp = new java.io.File(
                        f.getParentFile(), "visited_extras.tmp");
                java.io.FileOutputStream out =
                        new java.io.FileOutputStream(tmp);
                out.write(root.toString().getBytes("UTF-8"));
                out.close();
                tmp.renameTo(f);
            } catch (Throwable ignored) {}
        }, "zero-visited-save");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    private static void loadVisitedCacheAsync(Activity act) {
        if (visitedLoaded) return;
        visitedLoaded = true;
        visitedFile = new java.io.File(act.getFilesDir(),
                "visited_extras.json");
        Thread t = new Thread(() -> {
            try {
                java.io.File f = visitedFile;
                if (f == null || !f.exists()) return;
                byte[] buf = new byte[(int) f.length()];
                java.io.FileInputStream in =
                        new java.io.FileInputStream(f);
                int off = 0, r;
                while ((r = in.read(buf, off,
                        buf.length - off)) > 0) off += r;
                in.close();
                org.json.JSONObject root =
                        new org.json.JSONObject(new String(
                                buf, 0, off, "UTF-8"));
                org.json.JSONArray exArr =
                        root.optJSONArray("extras");
                if (exArr != null)
                    for (int i = 0; i < exArr.length(); i++) {
                        org.json.JSONObject o =
                                exArr.getJSONObject(i);
                        TmdbArt.Extras ex =
                                new TmdbArt.Extras();
                        ex.meta.id = o.optInt("metaId");
                        ex.meta.backdrop =
                                o.optString("backdrop");
                        ex.meta.poster = o.optString("poster");
                        ex.meta.overview =
                                o.optString("overview");
                        ex.meta.rating = o.optString("rating");
                        ex.meta.logo = o.optString("logo");
                        ex.similar = titlesFrom(
                                o.optJSONArray("similar"));
                        ex.series = titlesFrom(
                                o.optJSONArray("series"));
                        org.json.JSONArray st =
                                o.optJSONArray("stills");
                        if (st != null)
                            for (int j = 0; j < st.length();
                                    j++) {
                                org.json.JSONArray pr =
                                        st.optJSONArray(j);
                                ex.stills.add(new String[]{
                                        pr == null ? ""
                                                : pr.optString(0),
                                        pr == null ? ""
                                                : pr.optString(1)});
                            }
                        ex.cast = castFrom(
                                o.optJSONArray("cast"));
                        ex.directors = castFrom(
                                o.optJSONArray("directors"));
                        String k = o.optString("k");
                        if (!k.isEmpty() && ex.meta.id > 0) {
                            EXTRAS_CACHE.putIfAbsent(k, ex);
                            EXTRAS_TIME.putIfAbsent(k,
                                    System.currentTimeMillis());
                        }
                    }
                org.json.JSONArray perArr =
                        root.optJSONArray("persons");
                if (perArr != null)
                    for (int i = 0; i < perArr.length(); i++) {
                        org.json.JSONObject o =
                                perArr.getJSONObject(i);
                        TmdbArt.PersonPage pg =
                                new TmdbArt.PersonPage();
                        pg.name = o.optString("name");
                        pg.avatar = o.optString("avatar");
                        pg.bio = o.optString("bio");
                        pg.knownFor = o.optString("knownFor");
                        pg.birthday = o.optString("birthday");
                        pg.place = o.optString("place");
                        pg.id = o.optInt("id");
                        pg.fetched = true;
                        pg.works = titlesFrom(
                                o.optJSONArray("works"));
                        String k = o.optString("k");
                        if (!k.isEmpty())
                            PERSON_CACHE.putIfAbsent(k, pg);
                    }
            } catch (Throwable ignored) {}
        }, "zero-visited-load");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    public void setCastListener(CastListener l) {
        castListener = l;
    }

    private LinearLayout box() {
        LinearLayout b = col();
        b.setVisibility(View.GONE);
        return b;
    }

    public void stop() {
        gen++;
        bubbleGen++;
        personGen++;
        dismissCommentsHint();
    }

    public boolean handleBack() {
        if (visible(stillViewer)) { closeStillViewer(); return true; }
        if (visible(stillsOverlay)) { closeStills(); return true; }
        if (visible(commentsOverlay)) {
            closeCommentsSheet(); return true;
        }
        if (visible(personOverlay)) { closePerson(); return true; }
        return false;
    }

    private static boolean visible(View v) {
        return v != null && v.getVisibility() == View.VISIBLE;
    }

    // ---------- small view helpers (phone prototype units) ----

    private int dp(float v) { return Math.round(v * u); }

    private TextView text(String s, float sp, int color,
                          boolean bold) {
        TextView tv = new TextView(act);
        tv.setText(s == null ? "" : s);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                sp * u);
        tv.setIncludeFontPadding(false);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        return tv;
    }

    private LinearLayout col() {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private GradientDrawable roundStroke(int color, float radius,
                                         int stroke) {
        GradientDrawable g = round(color, radius);
        g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private GradientDrawable glass(float radius) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xE62A2438, 0xE61A1626, 0xF214101E});
        g.setCornerRadius(dp(radius));
        g.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
        return g;
    }

    private GradientDrawable accentGrad(float radius) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent, accent2});
        g.setCornerRadius(dp(radius));
        return g;
    }

    private void clipRound(View v, final float radius) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), dp(radius));
            }
        });
    }

    private void pressScale(final View v, final float scale) {
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN)
                view.animate().scaleX(scale).scaleY(scale)
                        .setDuration(90).start();
            else if (e.getAction() == MotionEvent.ACTION_UP
                    || e.getAction() == MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(160).start();
            return false;
        });
    }

    private static boolean notEmpty(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private FrameLayout overlayRoot() {
        FrameLayout root = (FrameLayout) act.getWindow()
                .getDecorView();
        FrameLayout o = new FrameLayout(act);
        o.setVisibility(View.GONE);
        o.setElevation(dp(60));
        root.addView(o, new FrameLayout.LayoutParams(-1, -1));
        return o;
    }

    // v2.92 unified icons (same IconView family as
    // PhoneActivity: white stroke + theme accent).
    private PhoneActivity.IconView icon(int kind, int color,
                                        float sizeDp) {
        PhoneActivity.IconView iv =
                new PhoneActivity.IconView(act, kind);
        iv.setColors(color, color);
        iv.setActive(true);
        iv.setLayoutParams(lp(dp(sizeDp), dp(sizeDp)));
        return iv;
    }

    private LinearLayout iconText(int kind, String label,
            float sp, int color, boolean bold,
            float iconDp, int iconColor) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(icon(kind, iconColor, iconDp));
        TextView t = text(label, sp, color, bold);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tp = lp(-2, -2);
        tp.leftMargin = dp(6);
        r.addView(t, tp);
        return r;
    }

    private LinearLayout iconTitle(int kind, String title,
                                   float sp) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        PhoneActivity.IconView iv =
                icon(kind, Color.WHITE, sp + 4);
        LinearLayout.LayoutParams ip = lp(dp(sp + 4),
                dp(sp + 4));
        ip.rightMargin = dp(8);
        r.addView(iv, ip);
        r.addView(text(title, sp, INK, true));
        return r;
    }

    private LinearLayout starScore(String score, float sp,
                                   int color) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(icon(PhoneActivity.IconView.STAR, GOLD,
                sp + 1));
        TextView t = text(score, sp, color, true);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tp = lp(-2, -2);
        tp.leftMargin = dp(4);
        r.addView(t, tp);
        return r;
    }

    private LinearLayout closePill(String label,
                                   Runnable onClick) {
        LinearLayout b = iconText(
                PhoneActivity.IconView.CLOSE, label, 13,
                INK, true, 15, Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setBackground(roundStroke(0x1AFFFFFF, 999, LINE));
        b.setOnClickListener(v -> onClick.run());
        pressScale(b, 0.95f);
        return b;
    }

    // ---------- load ----------

    public void load(String title, String year,
                     String subjectId, String siteKey) {
        this.title = trim(title);
        this.year = trim(year);
        this.siteKey = trim(siteKey);
        final int myGen = ++gen;
        bubbleGen++;
        dismissCommentsHint();
        comments = null;
        stills = null;
        for (LinearLayout b : new LinearLayout[]{stillsBox,
                seriesBox, similarBox, commentsBox}) {
            b.removeAllViews();
            b.setVisibility(View.GONE);
        }
        if (this.title.isEmpty()) return;
        final String key = this.title + "|" + this.year;
        // v3.10 boss: 详情多次打开演员/系列/相似逐次消失.
        // Threads read mutable this.title/this.year, so
        // reopening another title made the old thread
        // fetch the NEW title and cache it under the OLD
        // key -- cache poisoned a little more each open.
        final String loadTitle = this.title;
        final String loadYear = this.year;
        TmdbArt.Extras cached = EXTRAS_CACHE.get(key);
        // v3.10 boss: 重启全有,多次打开逐次消失 -- in-memory
        // pollution. Incomplete extras (missing stills /
        // cast / similar+series, e.g. one transient
        // request failed) expire after 60s so the next
        // open refetches instead of serving the hole
        // for the whole session. Complete extras stay.
        if (cached != null
                && (cached.stills.isEmpty()
                    || cached.cast.isEmpty()
                    || (cached.similar.isEmpty()
                        && cached.series.isEmpty()))) {
            Long t = EXTRAS_TIME.get(key);
            if (t == null || System.currentTimeMillis() - t
                    > 60 * 1000L) {
                EXTRAS_CACHE.remove(key);
                cached = null;
            }
        }
        if (cached != null) {
            // v3.34: seen -> direct show; silent refresh
            // below updates cache without blocking.
            renderExtras(cached, myGen);
            new Thread(() -> {
                try {
                    TmdbArt.Extras ex = TmdbArt.fetchExtras(
                            TmdbArt.effectiveKey(""),
                            loadTitle, loadYear);
                    if (ex != null && ex.meta.id > 0
                            && (!ex.similar.isEmpty()
                                || !ex.series.isEmpty()
                                || !ex.cast.isEmpty())) {
                        EXTRAS_CACHE.put(key, ex);
                        EXTRAS_TIME.put(key,
                                System.currentTimeMillis());
                        scheduleVisitedSave();
                    }
                } catch (Throwable ignored) {}
            }, "zero-extras-refresh").start();
        } else {
            new Thread(() -> {
                // v3.10 boss: 相似推荐/系列作品时有时无.
                // Root: a transient fetch failure was
                // cached as empty extras for the whole
                // session (any meta id>0 cached, even
                // when the detail request failed and
                // similar/series came back empty), so
                // the sections vanished until restart.
                // Retry up to 3x and cache only extras
                // that actually carry similar/series.
                TmdbArt.Extras ex = null;
                for (int attempt = 0; attempt < 3; attempt++) {
                    if (myGen != gen) return;
                    ex = TmdbArt.fetchExtras(
                            TmdbArt.effectiveKey(""), loadTitle,
                            loadYear);
                    // v3.48 boss: 主演导演加载太慢. Cast was
                    // held hostage by the similar/series
                    // retry loop: when similar came back
                    // empty, render waited for 3 full
                    // fetches + sleeps even though credits
                    // arrived in attempt 1. Show what we
                    // have at once; retries only top up
                    // similar/series in the background.
                    if (ex != null && ex.meta.id > 0
                            && (!ex.cast.isEmpty()
                                || !ex.directors.isEmpty()
                                || !ex.similar.isEmpty()
                                || !ex.series.isEmpty())) {
                        final TmdbArt.Extras early = ex;
                        main.post(() -> {
                            if (myGen == gen)
                                renderExtras(early, myGen);
                        });
                    }
                    if (ex != null && ex.meta.id > 0
                            && (!ex.similar.isEmpty()
                                || !ex.series.isEmpty()))
                        break;
                    try { Thread.sleep(800L * (attempt + 1)); }
                    catch (InterruptedException ie) { return; }
                }
                if (ex != null && ex.meta.id > 0
                        && (!ex.similar.isEmpty()
                            || !ex.series.isEmpty()
                            || !ex.cast.isEmpty()))
                    EXTRAS_CACHE.put(key, ex);
                    EXTRAS_TIME.put(key,
                            System.currentTimeMillis());
                    scheduleVisitedSave();
                final TmdbArt.Extras fex = ex;
                main.post(() -> {
                    if (myGen == gen && fex != null)
                        renderExtras(fex, myGen);
                });
            }, "zero-extras").start();
        }
        List<DoubanArt.Comment> cc = COMMENTS_CACHE.get(key);
        if (cc != null) {
            if (!cc.isEmpty()) renderComments(cc, myGen);
        } else {
            final String sid = trim(subjectId);
            new Thread(() -> {
                List<DoubanArt.Comment> list =
                        DoubanArt.fetchComments(sid, this.title,
                                this.year);
                // v2.82: never cache an empty result -- a
                // transient failure must retry next open,
                // not hide 短评 for the whole session.
                if (!list.isEmpty()) COMMENTS_CACHE.put(key, list);
                main.post(() -> {
                    if (myGen == gen && host.active()
                            && !list.isEmpty())
                        renderComments(list, myGen);
                });
            }, "zero-comments").start();
        }
    }

    private void renderExtras(TmdbArt.Extras ex, int myGen) {
        if (castListener != null
                && (!ex.cast.isEmpty()
                    || !ex.directors.isEmpty()))
            castListener.onCast(ex.cast, ex.directors);
        if (!ex.stills.isEmpty()) renderStillsEntry(ex.stills);
        if (!ex.series.isEmpty())
            renderTitleRow(seriesBox, "系列作品", ex.series,
                    myGen, true);
        if (!ex.similar.isEmpty())
            renderTitleRow(similarBox, "相似推荐",
                    ex.similar.size() > 12
                            ? ex.similar.subList(0, 12)
                            : ex.similar, myGen, false);
    }

    // ---------- title rows (相似推荐 / 系列作品) ----------

    private void renderTitleRow(LinearLayout box, String heading,
                                List<TmdbArt.TitleItem> items,
                                int myGen, boolean series) {
        box.removeAllViews();
        box.setVisibility(View.GONE);
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(series
                        ? PhoneActivity.IconView.SERIES
                        : PhoneActivity.IconView.SIMILAR,
                        heading, 16),
                new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(head);
        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout rowBox = row();
        rowBox.setGravity(Gravity.TOP);
        rowBox.setPadding(0, dp(12), 0, dp(2));
        hsv.addView(rowBox);
        box.addView(hsv, lp(-1, -2));
        final FrameLayout[] slots =
                new FrameLayout[items.size()];
        for (int i = 0; i < items.size(); i++) {
            FrameLayout slot = new FrameLayout(act);
            slot.setVisibility(View.GONE);
            LinearLayout.LayoutParams slp = lp(dp(96), -2);
            if (i > 0) slp.leftMargin = dp(10);
            rowBox.addView(slot, slp);
            slots[i] = slot;
            TmdbArt.TitleItem item = items.get(i);
            if (item.current) {
                slot.addView(titleCard(item, null));
                slot.setVisibility(View.VISIBLE);
            }
        }
        final int[] shown = {0};
        new Thread(() -> {
            // v3.10: two matching passes -- a transient
            // search failure / miss-cooldown on pass 1
            // must not make the whole row disappear.
            // Pass 2 clears miss marks for still-empty
            // slots and retries them once. Gen guard
            // only: host.active() flickering during
            // sheet animation used to kill the thread.
            for (int pass = 0; pass < 2; pass++) {
            try {
                for (int i = 0; i < items.size(); i++) {
                    if (myGen != gen) return;
                    if (slots[i].getVisibility()
                            == View.VISIBLE) continue;
                    TmdbArt.TitleItem item = items.get(i);
                    if (item.current) continue;
                    if (pass == 1)
                        MATCH_MISS.remove(
                                item.name + "|" + item.year);
                    Cms.Vod vod = matchGated(item, myGen);
                    if (vod == null) continue;
                    final int idx = i;
                    main.post(() -> {
                        if (myGen != gen) return;
                        if (slots[idx].getVisibility()
                                == View.VISIBLE) return;
                        slots[idx].removeAllViews();
                        slots[idx].addView(titleCard(item, vod));
                        slots[idx].setVisibility(View.VISIBLE);
                        shown[0]++;
                        // series needs a playable sibling;
                        // current alone is not a section
                        if (!series || shown[0] >= 1)
                            box.setVisibility(View.VISIBLE);
                    });
                    try { Thread.sleep(30); }
                    catch (InterruptedException ie) { return; }
                }
            } catch (InterruptedException ignored) { return; }
            if (shown[0] > 0) break;
            try { Thread.sleep(1200); }
            catch (InterruptedException ie) { return; }
            }
        }, "zero-match-row").start();
    }

    private View titleCard(TmdbArt.TitleItem item, Cms.Vod vod) {
        return titleCard(item, vod, 96);
    }

    private View titleCard(TmdbArt.TitleItem item, Cms.Vod vod,
                           float widthDp) {
        LinearLayout card = col();
        FrameLayout posterBox = new FrameLayout(act);
        posterBox.setBackground(round(0xFF1B1B27, 14));
        clipRound(posterBox, 14);
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterBox.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        String pic = vod != null && notEmpty(vod.pic)
                ? vod.pic : item.poster;
        if (notEmpty(pic)) posters.load(iv, pic, item.poster);
        if (item.current || notEmpty(item.label)) {
            TextView badge = text(item.current ? "正在看"
                    : item.label, 10, Color.WHITE, true);
            badge.setPadding(dp(7), dp(3), dp(7), dp(3));
            badge.setBackground(item.current
                    ? accentGrad(999)
                    : roundStroke(0x8C000000, 999, 0x40FFFFFF));
            FrameLayout.LayoutParams bp =
                    new FrameLayout.LayoutParams(-2, -2,
                            Gravity.TOP | Gravity.START);
            bp.setMargins(dp(6), dp(6), 0, 0);
            posterBox.addView(badge, bp);
        }
        card.addView(posterBox, lp(dp(widthDp),
                dp(widthDp * 136f / 96f)));
        TextView name = text(item.name, 12.5f, INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(1), dp(7), dp(1), 0);
        card.addView(name, lp(dp(widthDp), -2));
        LinearLayout subRow = row();
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(dp(1), dp(2), dp(1), 0);
        if (!trim(item.year).isEmpty())
            subRow.addView(text(trim(item.year)
                    + (notEmpty(item.rating) ? " · " : ""),
                    11, FAINT, false));
        if (notEmpty(item.rating))
            subRow.addView(starScore(item.rating, 11, GOLD));
        if (subRow.getChildCount() > 0)
            card.addView(subRow, lp(dp(widthDp), -2));
        if (vod != null) {
            card.setOnClickListener(v -> host.openVod(vod));
            pressScale(card, 0.96f);
        }
        return card;
    }

    // ---------- playable matching (strict, capped, cached) ----

    /** v2.82 actor-works fix (boss: 演员作品匹配一直出不来):
     *  the similar + series rows each held a MATCH_GATE permit
     *  for their WHOLE loop (up to 18 items x 5 sites x 5s),
     *  so the person page blocked on acquire() behind them
     *  and works never appeared. Gate is now per item: rows
     *  and person page interleave, total concurrency stays 2
     *  (no lag/heat), and cache hits never queue at all. */
    private Cms.Vod matchGated(TmdbArt.TitleItem item,
                               int myGen)
            throws InterruptedException {
        boolean[] resolved = {false};
        Cms.Vod hit = peekMatch(item, resolved);
        if (resolved[0]) return hit;
        // v3.10: stale opens must not queue on / hold
        // the gate -- each reopen added threads behind
        // the previous open's matching, so sections
        // appeared later and later, then never.
        if (myGen != gen) return null;
        MATCH_GATE.acquire();
        try {
            if (myGen != gen) return null;
            return matchOne(item, myGen);
        } finally {
            MATCH_GATE.release();
        }
    }

    /** Cache/persisted/miss-cooldown lookup only, no network.
     *  resolved[0] = answer is final (hit or known miss). */
    private Cms.Vod peekMatch(TmdbArt.TitleItem item,
                              boolean[] resolved) {
        String key = item.name + "|" + item.year;
        Cms.Vod hit = MATCH_CACHE.get(key);
        if (hit != null) { resolved[0] = true; return hit; }
        Long miss = MATCH_MISS.get(key);
        if (!personForceRefresh && miss != null
                && System.currentTimeMillis() - miss
                < 10 * 60 * 1000L) {
            resolved[0] = true;
            return null;
        }
        Cms.Vod persisted = loadPersistedMatch(key);
        if (persisted != null) {
            MATCH_CACHE.put(key, persisted);
            resolved[0] = true;
            return persisted;
        }
        return null;
    }

    private Cms.Vod matchOne(TmdbArt.TitleItem item) {
        return matchOne(item, gen);
    }

    private Cms.Vod matchOne(TmdbArt.TitleItem item,
                             int myGen) {
        String key = item.name + "|" + item.year;
        boolean[] resolved = {false};
        Cms.Vod hit = peekMatch(item, resolved);
        if (resolved[0]) return hit;
        boolean seasonItem = item.name.contains("季")
                && "tv".equals(item.mediaType);
        List<Site> sites = Gateway.searchableSites();
        sites.sort((a, b) -> {
            boolean ac = trim(a.getKey()).equals(siteKey);
            boolean bc = trim(b.getKey()).equals(siteKey);
            return ac == bc ? 0 : ac ? -1 : 1;
        });
        int tried = 0;
        Cms.Vod best = null;
        int bestScore = -1;
        // v2.86 root: yearCompatible() vetoes candidates
        // whose interface year is EMPTY (spider search
        // lists often carry no year), so even an exact
        // title match (score 100) was rejected and actor
        // works never appeared. Empty year is unknown,
        // not a mismatch: only a real far-year clash
        // vetoes; weak title scores still need exact year.
        java.util.List<String> keywords =
                new java.util.ArrayList<>();
        keywords.add(item.name);
        if (notEmpty(item.origName)
                && !item.origName.equals(item.name))
            keywords.add(item.origName);
        for (String keyword : keywords) {
        for (Site site : sites) {
            if (myGen != gen) return null;
            if (tried >= (keyword.equals(item.name) ? 5 : 7))
                break;
            tried++;
            try {
                Gateway.Outcome out = Gateway.search(
                        site, keyword, 4000);
                if (out == null || out.page == null) continue;
                for (Cms.Vod v : out.page.list) {
                    if (v == null || trim(v.name).isEmpty()
                            || trim(v.id).isEmpty()) continue;
                    int sc = Math.max(DoubanArt.titleScore(
                            item.name, v.name),
                            notEmpty(item.origName)
                                    ? DoubanArt.titleScore(
                                            item.origName,
                                            v.name)
                                    : 0);
                    if (seasonItem) {
                        int wantSeason = TmdbArt
                                .seasonInTitle(item.name);
                        int gotSeason = TmdbArt
                                .seasonInTitle(v.name);
                        if (wantSeason > 0 && gotSeason > 0
                                && wantSeason != gotSeason)
                            continue;
                        if (sc < 82) continue;
                    } else {
                        if (sc < 82) continue;
                        String wy = trim(item.year);
                        String cy = trim(v.year);
                        if (wy.length() > 4)
                            wy = wy.substring(0, 4);
                        if (cy.length() > 4)
                            cy = cy.substring(0, 4);
                        boolean bothYears =
                                wy.matches("\\d{4}")
                                        && cy.matches("\\d{4}");
                        if (bothYears && Math.abs(
                                Integer.parseInt(wy)
                                        - Integer.parseInt(cy)) > 1)
                            continue;
                        if (sc < 88 && !(bothYears
                                && wy.equals(cy)))
                            continue;
                    }
                    int total = sc + DoubanArt.yearScore(
                            item.year, v.year);
                    if (total > bestScore) {
                        bestScore = total;
                        if (trim(v.siteKey).isEmpty())
                            v.siteKey = trim(site.getKey());
                        if (trim(v.siteName).isEmpty())
                            v.siteName = site.getName() == null
                                    ? "" : site.getName();
                        best = v;
                    }
                }
            } catch (Throwable ignored) {}
            if (best != null && bestScore >= 100) break;
        }
        if (best != null) break;
        }
        if (best != null) {
            MATCH_CACHE.put(key, best);
            persistMatch(key, best);
        } else {
            MATCH_MISS.put(key, System.currentTimeMillis());
        }
        return best;
    }

    private Cms.Vod loadPersistedMatch(String key) {
        try {
            String raw = act.getSharedPreferences("phone",
                    Activity.MODE_PRIVATE)
                    .getString("dxmatch|" + key, "");
            if (raw == null || raw.isEmpty()) return null;
            String[] f = raw.split("\t", -1);
            if (f.length < 6 || f[1].isEmpty()) return null;
            if (Gateway.siteByKey(f[0]) == null) return null;
            Cms.Vod v = new Cms.Vod();
            v.siteKey = f[0];
            v.id = f[1];
            v.name = f[2];
            v.pic = f[3];
            v.year = f[4];
            v.remarks = f[5];
            return v;
        } catch (Throwable t) { return null; }
    }

    private void persistMatch(String key, Cms.Vod v) {
        try {
            String raw = trim(v.siteKey) + "\t" + trim(v.id)
                    + "\t" + trim(v.name) + "\t" + trim(v.pic)
                    + "\t" + trim(v.year) + "\t"
                    + trim(v.remarks);
            act.getSharedPreferences("phone",
                    Activity.MODE_PRIVATE).edit()
                    .putString("dxmatch|" + key, raw).apply();
        } catch (Throwable ignored) {}
    }

    // ---------- people row / person page ----------

    public View peopleRow(List<TmdbArt.Cast> people) {
        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout rowBox = row();
        rowBox.setGravity(Gravity.TOP);
        rowBox.setPadding(0, dp(12), 0, dp(2));
        for (TmdbArt.Cast person : people) {
            LinearLayout item = col();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout avatar = new FrameLayout(act);
            avatar.setBackground(glass(999));
            TextView initial = text(
                    person.name.substring(0, 1), 20,
                    Color.WHITE, true);
            initial.setGravity(Gravity.CENTER);
            avatar.addView(initial,
                    new FrameLayout.LayoutParams(-1, -1));
            if (notEmpty(person.avatar)) {
                ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                clipRound(iv, 999);
                avatar.addView(iv,
                        new FrameLayout.LayoutParams(-1, -1));
                posters.load(iv, person.avatar);
            }
            clipRound(avatar, 999);
            item.addView(avatar, lp(dp(56), dp(56)));
            TextView name = text(person.name, 11, 0xE6FFFFFF,
                    false);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nLp = lp(dp(64), -2);
            nLp.topMargin = dp(6);
            item.addView(name, nLp);
            if (notEmpty(person.character)) {
                TextView ch = text(person.character, 10,
                        FAINT, false);
                ch.setGravity(Gravity.CENTER);
                ch.setSingleLine(true);
                ch.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams chLp = lp(dp(64), -2);
                chLp.topMargin = dp(2);
                item.addView(ch, chLp);
            }
            final TmdbArt.Cast fp = person;
            item.setOnClickListener(v -> openPerson(fp.name,
                    fp.id, notEmpty(fp.role) ? fp.role : "演员",
                    fp.avatar));
            pressScale(item, 0.94f);
            LinearLayout.LayoutParams iLp = lp(dp(68), -2);
            iLp.rightMargin = dp(6);
            rowBox.addView(item, iLp);
        }
        hsv.addView(rowBox);
        return hsv;
    }

    public void openPerson(String name, int id, String role,
                           String avatar) {
        if (personOverlay == null) {
            personOverlay = overlayRoot();
            personOverlay.setElevation(dp(62));
        }
        final int myGen = ++personGen;
        personOverlay.removeAllViews();
        View scrim = new View(act);
        scrim.setBackgroundColor(0x66030606);
        scrim.setOnClickListener(v -> closePerson());
        personOverlay.addView(scrim,
                new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = col();
        panel.setOnClickListener(v -> {});
        panel.setBackground(glass(28));
        panel.setElevation(dp(20));
        panel.setPadding(dp(20), dp(16), dp(20), dp(20));
        // v3.11 boss: 刷新作品放到右侧封面的上面 --
        // not in this top head any more; the refresh
        // pill now sits right-aligned in the status
        // row directly above the works grid, over the
        // rightmost cover column (see below). Top head
        // back to title left + close right.
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(PhoneActivity.IconView.PERSON,
                        role + "作品", 18),
                new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(closePill("关闭", this::closePerson));
        panel.addView(head);
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout body = col();
        body.setPadding(0, dp(16), 0, dp(8));
        sv.addView(body);
        LinearLayout.LayoutParams svLp = lp(-1, 0);
        svLp.weight = 1;
        panel.addView(sv, svLp);
        int screenH = act.getResources()
                .getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams panelLp =
                new FrameLayout.LayoutParams(-1,
                        Math.round(screenH * 0.86f),
                        Gravity.BOTTOM);
        panelLp.setMargins(dp(8), 0, dp(8), dp(8));
        personOverlay.addView(panel, panelLp);
        personOverlay.setVisibility(View.VISIBLE);
        personOverlay.bringToFront();
        // header with known name/avatar first
        LinearLayout who = row();
        who.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout av = new FrameLayout(act);
        av.setBackground(glass(999));
        TextView initial = text(name.isEmpty() ? "?"
                : name.substring(0, 1), 30, Color.WHITE, true);
        initial.setGravity(Gravity.CENTER);
        av.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        final ImageView avIv = new ImageView(act);
        avIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        clipRound(avIv, 999);
        av.addView(avIv, new FrameLayout.LayoutParams(-1, -1));
        if (notEmpty(avatar)) posters.load(avIv, avatar);
        clipRound(av, 999);
        who.addView(av, lp(dp(76), dp(76)));
        LinearLayout whoText = col();
        TextView nameTv = text(name, 22, INK, true);
        whoText.addView(nameTv);
        TextView subTv = text(role, 12.5f, SUB, false);
        LinearLayout.LayoutParams subLp = lp(-1, -2);
        subLp.topMargin = dp(5);
        whoText.addView(subTv, subLp);
        LinearLayout.LayoutParams wtLp = lp(0, -2);
        wtLp.weight = 1;
        wtLp.leftMargin = dp(14);
        who.addView(whoText, wtLp);
        body.addView(who);
        final TextView bioTv = text("", 13.5f, 0xFFCFCCD9,
                false);
        bioTv.setLineSpacing(dp(5), 1f);
        bioTv.setMaxLines(5);
        bioTv.setEllipsize(TextUtils.TruncateAt.END);
        bioTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams bioLp = lp(-1, -2);
        bioLp.topMargin = dp(14);
        body.addView(bioTv, bioLp);
        bioTv.setOnClickListener(v -> bioTv.setMaxLines(
                bioTv.getMaxLines() == 5 ? 100 : 5));
        LinearLayout worksHead = iconTitle(
                PhoneActivity.IconView.FILM, "作品", 16);
        LinearLayout.LayoutParams whLp = lp(-1, -2);
        whLp.topMargin = dp(20);
        body.addView(worksHead, whLp);
        // v3.11 boss: 刷新作品放到右侧封面的上面 --
        // status text left (weight), refresh pill
        // right-aligned in the same row, directly
        // above the grid's rightmost cover column.
        // Pill width 108dp ~ one cover column, so it
        // lines up over the right cover. Refresh
        // refetches works and re-matches, bypassing
        // the miss cooldown (v3.10 behaviour kept).
        LinearLayout statusRow = row();
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView status = text("正在匹配可播放作品…",
                13, SUB, false);
        statusRow.addView(status,
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout refreshPill = iconText(
                PhoneActivity.IconView.REFRESH, "刷新作品", 13,
                INK, true, 15, Color.WHITE);
        refreshPill.setGravity(Gravity.CENTER);
        refreshPill.setPadding(dp(16), dp(8), dp(16), dp(8));
        refreshPill.setMinimumWidth(dp(108));
        refreshPill.setBackground(
                roundStroke(0x1AFFFFFF, 999, LINE));
        // v3.20: matching in progress -> icon rotates
        // in place, stops when matching finishes below.
        PhoneActivity.spinBusyIcon(refreshPill, true);
        refreshPill.setOnClickListener(v -> {
            PhoneActivity.spinBusyIcon(refreshPill, true);
            personForceRefresh = true;
            openPerson(name, id, role, avatar);
        });
        pressScale(refreshPill, 0.95f);
        LinearLayout.LayoutParams rpLp = lp(dp(108), -2);
        rpLp.leftMargin = dp(10);
        statusRow.addView(refreshPill, rpLp);
        LinearLayout.LayoutParams stLp = lp(-1, -2);
        stLp.topMargin = dp(10);
        body.addView(statusRow, stLp);
        final LinearLayout grid = col();
        LinearLayout.LayoutParams gridLp = lp(-1, -2);
        gridLp.topMargin = dp(12);
        body.addView(grid, gridLp);
        new Thread(() -> {
            String personKey = id + "|" + name;
            TmdbArt.PersonPage cachedPage = personForceRefresh
                    ? null : PERSON_CACHE.get(personKey);
            if (cachedPage == null) {
                cachedPage = TmdbArt.fetchPerson(
                        TmdbArt.effectiveKey(""), id, name, role);
                if (cachedPage != null && cachedPage.fetched) {
                    PERSON_CACHE.put(personKey, cachedPage);
                    scheduleVisitedSave();
                }
            }
            final TmdbArt.PersonPage page = cachedPage;
            main.post(() -> {
                if (myGen != personGen
                        || !visible(personOverlay)) return;
                if (notEmpty(page.name)) nameTv.setText(page.name);
                if (notEmpty(page.avatar))
                    posters.load(avIv, page.avatar);
                StringBuilder sub = new StringBuilder(role);
                if (notEmpty(page.birthday))
                    sub.append(" · ").append(page.birthday);
                if (notEmpty(page.place))
                    sub.append(" · ").append(page.place);
                subTv.setText(sub.toString());
                if (notEmpty(page.bio)) {
                    bioTv.setText(page.bio);
                    bioTv.setVisibility(View.VISIBLE);
                }
                if (page.works.isEmpty()) {
                    PhoneActivity.spinBusyIcon(refreshPill, false);
                    status.setText(page.fetched
                            ? "TMDB 暂无作品数据"
                            : "作品数据没取到，关掉再点一次重试");
                } else {
                    status.setText("正在匹配可播放作品 0/"
                            + page.works.size() + "…");
                }
            });
            if (page.works.isEmpty()) {
                personForceRefresh = false;
                return;
            }
            // v2.86: match in parallel on the person lane
            // (3 workers), show each hit as it lands and
            // report progress per candidate -- sequential
            // matching of 30 works x up to 5 sites looked
            // like it never loaded.
            java.util.concurrent.ExecutorService es =
                    java.util.concurrent.Executors
                            .newFixedThreadPool(3);
            java.util.concurrent.atomic.AtomicInteger done =
                    new java.util.concurrent.atomic
                            .AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger shown =
                    new java.util.concurrent.atomic
                            .AtomicInteger();
            java.util.List<java.util.concurrent.Future<?>>
                    futs = new java.util.ArrayList<>();
            for (TmdbArt.TitleItem item : page.works) {
                futs.add(es.submit(() -> {
                    try {
                        if (myGen != personGen
                                || !visible(personOverlay)
                                || shown.get() >= 12)
                            return null;
                        boolean[] resolved = {false};
                        Cms.Vod vod = peekMatch(item, resolved);
                        if (!resolved[0]) {
                            PERSON_GATE.acquire();
                            try {
                                vod = matchOne(item);
                            } finally {
                                PERSON_GATE.release();
                            }
                        }
                        int d = done.incrementAndGet();
                        if (vod != null
                                && shown.incrementAndGet() <= 12) {
                            final Cms.Vod fVod = vod;
                            final int shownNow = shown.get();
                            main.post(() -> {
                                if (myGen != personGen
                                        || !visible(personOverlay))
                                    return;
                                status.setText("已匹配 "
                                        + shownNow
                                        + " 部可播放作品");
                                addGridCard(grid, item, fVod);
                            });
                        } else {
                            main.post(() -> {
                                if (myGen == personGen
                                        && visible(personOverlay)
                                        && shown.get() == 0)
                                    status.setText(
                                            "正在匹配可播放作品 "
                                                    + d + "/"
                                                    + page.works
                                                            .size()
                                                    + "…");
                            });
                        }
                    } catch (Throwable ignored) {}
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> f : futs) {
                try {
                    f.get(90, java.util.concurrent
                            .TimeUnit.SECONDS);
                } catch (Throwable ignored) {}
                if (shown.get() >= 12) break;
                if (myGen != personGen
                        || !visible(personOverlay)) break;
            }
            es.shutdownNow();
            personForceRefresh = false;
            final int total = Math.min(12, shown.get());
            main.post(() -> {
                PhoneActivity.spinBusyIcon(refreshPill, false);
                if (myGen == personGen
                        && visible(personOverlay))
                    status.setText(total == 0
                            ? "接口里没匹配到可播放作品"
                            : "共 " + total + " 部可播放作品");
            });
        }, "zero-person").start();
    }

    private void addGridCard(LinearLayout grid,
                             TmdbArt.TitleItem item,
                             Cms.Vod vod) {
        int count = 0;
        for (int i = 0; i < grid.getChildCount(); i++)
            count += ((LinearLayout) grid.getChildAt(i))
                    .getChildCount();
        LinearLayout r;
        if (count % 3 == 0) {
            r = row();
            r.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams rp = lp(-1, -2);
            if (grid.getChildCount() > 0) rp.topMargin = dp(14);
            grid.addView(r, rp);
        } else {
            r = (LinearLayout) grid.getChildAt(
                    grid.getChildCount() - 1);
        }
        // v3.10 boss: 海报对称右边不留空 -- three cards
        // exactly fill the panel inner width (screen
        // minus panel margins/padding and two gaps),
        // instead of fixed 96dp leaving a right gap.
        float screenDp = act.getResources()
                .getDisplayMetrics().widthPixels / u;
        float cardW = (screenDp - 56 - 20) / 3f;
        View card = titleCard(item, vod, cardW);
        card.setOnClickListener(v -> {
            closePerson();
            host.openVod(vod);
        });
        LinearLayout.LayoutParams cp = lp(dp(cardW), -2);
        if (count % 3 > 0) cp.leftMargin = dp(10);
        r.addView(card, cp);
    }

    private void closePerson() {
        personGen++;
        if (personOverlay != null)
            personOverlay.setVisibility(View.GONE);
    }

    // ---------- stills ----------

    private void renderStillsEntry(List<String[]> list) {
        stills = list;
        stillsBox.removeAllViews();
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(PhoneActivity.IconView.STILLS,
                        "剧照", 16),
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout count = row();
        count.setGravity(Gravity.CENTER_VERTICAL);
        count.addView(text("共 " + list.size() + " 张",
                12.5f, SUB, false));
        PhoneActivity.IconView chev = icon(
                PhoneActivity.IconView.CHEVRON, FAINT, 14);
        LinearLayout.LayoutParams chevLp = lp(dp(14), dp(14));
        chevLp.leftMargin = dp(2);
        count.addView(chev, chevLp);
        count.setPadding(dp(10), dp(6), dp(2), dp(6));
        count.setOnClickListener(v -> openStills(0));
        pressScale(count, 0.94f);
        head.addView(count);
        head.setOnClickListener(v -> openStills(0));
        stillsBox.setOnClickListener(v -> openStills(0));
        stillsBox.addView(head);
        LinearLayout strip = row();
        LinearLayout.LayoutParams stripLp = lp(-1, -2);
        stripLp.topMargin = dp(12);
        int screenW = act.getResources()
                .getDisplayMetrics().widthPixels;
        int thumbW = (screenW - dp(40) - dp(16)) / 3;
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            final int idx = i;
            FrameLayout cell = new FrameLayout(act);
            cell.setBackground(round(0xFF1B1B27, 12));
            clipRound(cell, 12);
            ImageView iv = new ImageView(act);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setClickable(false);
            cell.addView(iv,
                    new FrameLayout.LayoutParams(-1, -1));
            posters.load(iv, list.get(i)[0]);
            cell.setClickable(true);
            cell.setOnClickListener(v -> openStills(0));
            pressScale(cell, 0.97f);
            LinearLayout.LayoutParams cp =
                    lp(thumbW, Math.round(thumbW * 0.62f));
            if (i > 0) cp.leftMargin = dp(8);
            strip.addView(cell, cp);
        }
        stillsBox.addView(strip, stripLp);
        stillsBox.setVisibility(View.VISIBLE);
    }

    private void openStills(int startIdx) {
        if (stills == null || stills.isEmpty()) return;
        if (stillsOverlay == null) {
            stillsOverlay = overlayRoot();
            stillsOverlay.setElevation(dp(63));
        }
        stillsOverlay.removeAllViews();
        View scrim = new View(act);
        scrim.setBackgroundColor(0x66030606);
        scrim.setOnClickListener(v -> closeStills());
        stillsOverlay.addView(scrim,
                new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = col();
        panel.setBackground(glass(28));
        panel.setElevation(dp(20));
        panel.setPadding(dp(18), dp(16), dp(18), dp(18));
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(PhoneActivity.IconView.STILLS,
                        "剧照图集", 18),
                new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(closePill("关闭", this::closeStills));
        panel.addView(head);
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout grid = col();
        grid.setPadding(0, dp(14), 0, dp(4));
        sv.addView(grid);
        LinearLayout.LayoutParams svLp = lp(-1, 0);
        svLp.weight = 1;
        panel.addView(sv, svLp);
        int screenW = act.getResources()
                .getDisplayMetrics().widthPixels;
        int cellW = (screenW - dp(52) - dp(10)) / 2;
        for (int i = 0; i < stills.size(); i += 2) {
            LinearLayout r = row();
            for (int j = 0; j < 2; j++) {
                int idx = i + j;
                LinearLayout.LayoutParams cp =
                        lp(cellW, Math.round(cellW * 0.62f));
                if (j > 0) cp.leftMargin = dp(10);
                if (idx >= stills.size()) {
                    r.addView(new View(act), cp);
                    continue;
                }
                final int fIdx = idx;
                FrameLayout cell = new FrameLayout(act);
                cell.setBackground(round(0xFF1B1B27, 12));
                clipRound(cell, 12);
                ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setClickable(false);
                cell.addView(iv,
                        new FrameLayout.LayoutParams(-1, -1));
                posters.load(iv, stills.get(idx)[0]);
                cell.setClickable(true);
                cell.setOnClickListener(
                        v -> openStillViewer(fIdx));
                pressScale(cell, 0.97f);
                r.addView(cell, cp);
            }
            LinearLayout.LayoutParams rp = lp(-1, -2);
            if (i > 0) rp.topMargin = dp(10);
            grid.addView(r, rp);
        }
        int screenH = act.getResources()
                .getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams panelLp =
                new FrameLayout.LayoutParams(-1,
                        Math.round(screenH * 0.86f),
                        Gravity.BOTTOM);
        panelLp.setMargins(dp(8), 0, dp(8), dp(8));
        stillsOverlay.addView(panel, panelLp);
        stillsOverlay.setVisibility(View.VISIBLE);
        stillsOverlay.bringToFront();
        stillsOverlay.requestLayout();
        panel.setAlpha(0f);
        panel.setTranslationY(dp(28));
        panel.animate().alpha(1f).translationY(0)
                .setDuration(320).start();
    }

    private void closeStills() {
        closeStillViewer();
        if (stillsOverlay != null)
            stillsOverlay.setVisibility(View.GONE);
    }

    private void openStillViewer(int idx) {
        if (stills == null || stills.isEmpty()) return;
        stillIdx = Math.max(0, Math.min(idx, stills.size() - 1));
        if (stillViewer == null) {
            stillViewer = overlayRoot();
            stillViewer.setElevation(dp(64));
        }
        stillViewer.removeAllViews();
        stillViewer.setBackgroundColor(0xF2000000);
        stillImage = new ImageView(act);
        stillImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        stillViewer.addView(stillImage,
                new FrameLayout.LayoutParams(-1, -1));
        final ScaleGestureDetector pinch =
                new ScaleGestureDetector(act,
                        new ScaleGestureDetector
                                .SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(
                            ScaleGestureDetector d) {
                        stillScale = Math.max(1f, Math.min(4f,
                                stillScale
                                        * d.getScaleFactor()));
                        stillImage.setScaleX(stillScale);
                        stillImage.setScaleY(stillScale);
                        clampStillPan();
                        return true;
                    }
                });
        // v3.10 boss: 剧照放大可拖动 -- pinch zoom
        // existed but the zoomed still could not be
        // panned. Single-finger drag pans when zoomed
        // (clamped to the scaled bounds), double-tap
        // toggles 1x/2.5x, swipe changes still only
        // at 1x as before.
        final float[] downX = new float[1];
        final float[] lastX = new float[1];
        final float[] lastY = new float[1];
        final long[] lastTap = new long[1];
        stillViewer.setOnTouchListener((v, e) -> {
            pinch.onTouchEvent(e);
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                downX[0] = e.getX();
                lastX[0] = e.getX();
                lastY[0] = e.getY();
            } else if (act == MotionEvent.ACTION_MOVE
                    && e.getPointerCount() == 1
                    && stillScale > 1.01f) {
                stillImage.setTranslationX(
                        stillImage.getTranslationX()
                                + e.getX() - lastX[0]);
                stillImage.setTranslationY(
                        stillImage.getTranslationY()
                                + e.getY() - lastY[0]);
                clampStillPan();
                lastX[0] = e.getX();
                lastY[0] = e.getY();
            } else if (act == MotionEvent.ACTION_POINTER_DOWN
                    || act == MotionEvent.ACTION_POINTER_UP) {
                lastX[0] = e.getX();
                lastY[0] = e.getY();
            } else if (act == MotionEvent.ACTION_UP) {
                long now = System.currentTimeMillis();
                float dx = e.getX() - downX[0];
                if (Math.abs(dx) < dp(12)
                        && now - lastTap[0] < 320) {
                    stillScale = stillScale > 1.01f
                            ? 1f : 2.5f;
                    stillImage.setScaleX(stillScale);
                    stillImage.setScaleY(stillScale);
                    if (stillScale <= 1.01f) {
                        stillImage.setTranslationX(0f);
                        stillImage.setTranslationY(0f);
                    }
                    lastTap[0] = 0;
                } else {
                    lastTap[0] = now;
                    if (stillScale <= 1.01f) {
                        if (dx < -dp(50))
                            showStill(stillIdx + 1);
                        else if (dx > dp(50))
                            showStill(stillIdx - 1);
                    }
                }
            }
            return true;
        });
        stillCount = text("", 13, Color.WHITE, true);
        stillCount.setGravity(Gravity.CENTER);
        stillCount.setPadding(dp(14), dp(7), dp(14), dp(7));
        stillCount.setBackground(
                roundStroke(0x66000000, 999, 0x40FFFFFF));
        FrameLayout.LayoutParams countLp =
                new FrameLayout.LayoutParams(-2, -2,
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        countLp.bottomMargin = dp(28);
        stillViewer.addView(stillCount, countLp);
        LinearLayout close = closePill("关闭",
                this::closeStillViewer);
        FrameLayout.LayoutParams closeLp =
                new FrameLayout.LayoutParams(-2, -2,
                        Gravity.TOP | Gravity.END);
        closeLp.setMargins(0, dp(36), dp(16), 0);
        stillViewer.addView(close, closeLp);
        stillViewer.setVisibility(View.VISIBLE);
        stillViewer.bringToFront();
        showStill(stillIdx);
    }

    private void showStill(int idx) {
        if (stills == null || stills.isEmpty()) return;
        stillIdx = (idx + stills.size()) % stills.size();
        stillScale = 1f;
        if (stillImage != null) {
            stillImage.setScaleX(1f);
            stillImage.setScaleY(1f);
            stillImage.setTranslationX(0f);
            stillImage.setTranslationY(0f);
            posters.loadLarge(stillImage,
                    stills.get(stillIdx)[1],
                    stills.get(stillIdx)[0]);
        }
        if (stillCount != null)
            stillCount.setText((stillIdx + 1) + " / "
                    + stills.size());
    }

    private void clampStillPan() {
        if (stillImage == null) return;
        if (stillScale <= 1.01f) {
            stillImage.setTranslationX(0f);
            stillImage.setTranslationY(0f);
            return;
        }
        float maxX = stillImage.getWidth()
                * (stillScale - 1f) / 2f;
        float maxY = stillImage.getHeight()
                * (stillScale - 1f) / 2f;
        stillImage.setTranslationX(Math.max(-maxX,
                Math.min(maxX,
                        stillImage.getTranslationX())));
        stillImage.setTranslationY(Math.max(-maxY,
                Math.min(maxY,
                        stillImage.getTranslationY())));
    }

    private void closeStillViewer() {
        if (stillViewer != null)
            stillViewer.setVisibility(View.GONE);
    }

    // ---------- comments: bubbles floating up + all drawer ----

    private void renderComments(List<DoubanArt.Comment> list,
                                int myGen) {
        comments = list;
        commentsBox.removeAllViews();
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(PhoneActivity.IconView.COMMENT,
                        "短评", 16),
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout all = row();
        all.setGravity(Gravity.CENTER_VERTICAL);
        all.addView(text("查看全部短评", 12.5f, SUB, false));
        PhoneActivity.IconView allChev = icon(
                PhoneActivity.IconView.CHEVRON, FAINT, 14);
        LinearLayout.LayoutParams allChevLp =
                lp(dp(14), dp(14));
        allChevLp.leftMargin = dp(2);
        all.addView(allChev, allChevLp);
        all.setPadding(dp(10), dp(6), dp(2), dp(6));
        all.setOnClickListener(v -> openCommentsSheet());
        pressScale(all, 0.95f);
        head.addView(all);
        commentsBox.addView(head);
        FrameLayout stage = new FrameLayout(act);
        stage.setBackground(roundStroke(0x14FFFFFF, 20, LINE));
        clipRound(stage, 20);
        LinearLayout.LayoutParams stageLp = lp(-1, dp(176));
        stageLp.topMargin = dp(12);
        commentsBox.addView(stage, stageLp);
        commentsBox.setVisibility(View.VISIBLE);
        startBubbles(stage, myGen);
        maybeShowCommentsHint(myGen);
    }

    // ---------- v2.83 boss: 打开详情右下角飘上短评提示气泡 --
    // Episodes can run to dozens/hundreds, burying 短评 at the
    // very bottom. When real comments land and the section is
    // still below the fold, a glass pill floats up at the
    // bottom-right, auto-fades, and tapping it smooth-scrolls
    // straight to the comments. Never shown without real
    // comments, in landscape, or when 短评 is already visible.

    private ScrollView scrollAncestor() {
        View v = commentsBox;
        while (v.getParent() instanceof View) {
            v = (View) v.getParent();
            if (v instanceof ScrollView) return (ScrollView) v;
        }
        return null;
    }

    private int commentsContentTop(ScrollView scroll) {
        int y = 0;
        View v = commentsBox;
        while (v != null && v.getParent() != scroll) {
            y += v.getTop();
            v = v.getParent() instanceof View
                    ? (View) v.getParent() : null;
        }
        if (v != null) y += v.getTop();
        return y;
    }

    private void maybeShowCommentsHint(final int myGen) {
        commentsBox.post(() -> {
            if (myGen != gen || !host.active()
                    || comments == null || comments.isEmpty()
                    || commentsBox.getVisibility() != View.VISIBLE)
                return;
            FrameLayout root = (FrameLayout) act.getWindow()
                    .getDecorView();
            if (root.getWidth() > root.getHeight()) return;
            ScrollView scroll = scrollAncestor();
            if (scroll != null && scroll.getHeight() > 0) {
                int top = commentsContentTop(scroll);
                int fold = scroll.getScrollY()
                        + scroll.getHeight();
                if (top < fold - dp(40)) return;
            }
            showCommentsHint(root, myGen);
        });
    }

    private void showCommentsHint(FrameLayout root,
                                  final int myGen) {
        dismissCommentsHint();
        final int myHint = ++hintGen;
        LinearLayout pill = row();
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(glass(999));
        pill.setElevation(dp(24));
        pill.setPadding(dp(14), dp(10), dp(14), dp(10));
        pill.setContentDescription("下面有观众短评，点我去看看");
        pill.addView(icon(PhoneActivity.IconView.COMMENT,
                Color.WHITE, 17), lp(dp(17), dp(17)));
        TextView label = text("下面有观众短评 · 点我去看看",
                13, INK, true);
        LinearLayout.LayoutParams labelLp = lp(-2, -2);
        labelLp.leftMargin = dp(8);
        pill.addView(label, labelLp);
        PhoneActivity.IconView chevron = icon(
                PhoneActivity.IconView.CHEVRON_DOWN, GOLD, 16);
        LinearLayout.LayoutParams chevLp = lp(dp(16), dp(16));
        chevLp.leftMargin = dp(6);
        pill.addView(chevron, chevLp);
        pill.setOnClickListener(v -> {
            dismissCommentsHint();
            scrollToComments();
        });
        pressScale(pill, 0.95f);
        FrameLayout.LayoutParams flp = new FrameLayout
                .LayoutParams(-2, -2,
                        Gravity.BOTTOM | Gravity.END);
        flp.rightMargin = dp(16);
        flp.bottomMargin = dp(30);
        pill.setAlpha(0f);
        pill.setTranslationY(dp(42));
        pill.setScaleX(0.92f);
        pill.setScaleY(0.92f);
        root.addView(pill, flp);
        hintView = pill;
        pill.animate().alpha(1f).translationY(0f)
                .scaleX(1f).scaleY(1f).setDuration(620)
                .setInterpolator(new android.view.animation
                        .OvershootInterpolator(1.15f)).start();
        main.postDelayed(() -> {
            if (myHint != hintGen || hintView != pill) return;
            pill.animate().alpha(0f)
                    .translationY(-dp(14)).setDuration(480)
                    .setInterpolator(new android.view.animation
                            .DecelerateInterpolator())
                    .withEndAction(() -> {
                        if (hintView == pill) hintView = null;
                        if (pill.getParent() instanceof ViewGroup)
                            ((ViewGroup) pill.getParent())
                                    .removeView(pill);
                    }).start();
        }, 4400);
    }

    private void dismissCommentsHint() {
        hintGen++;
        if (hintView != null) {
            hintView.animate().cancel();
            if (hintView.getParent() instanceof ViewGroup)
                ((ViewGroup) hintView.getParent())
                        .removeView(hintView);
            hintView = null;
        }
    }

    private void scrollToComments() {
        ScrollView scroll = scrollAncestor();
        if (scroll == null) { openCommentsSheet(); return; }
        int target = Math.max(0,
                commentsContentTop(scroll) - dp(12));
        int from = scroll.getScrollY();
        if (Math.abs(target - from) < dp(4)) return;
        long dur = Math.max(600, Math.min(1150,
                500 + Math.abs(target - from) / 3));
        android.animation.ObjectAnimator anim = android
                .animation.ObjectAnimator.ofInt(scroll,
                        "scrollY", from, target);
        anim.setDuration(dur);
        anim.setInterpolator(new android.view.animation
                .DecelerateInterpolator(1.4f));
        anim.start();
    }

    /** Boss: 短评改气泡往上飘感觉. Bubbles rise from the
     *  stage bottom with a gentle sway, fade in/out, loop
     *  through real comments; stops when detail closes. */
    private void startBubbles(final FrameLayout stage,
                              final int myGen) {
        final int myBubble = ++bubbleGen;
        final int[] next = {0};
        Runnable spawn = new Runnable() {
            @Override public void run() {
                if (myBubble != bubbleGen || myGen != gen
                        || !host.active()
                        || comments == null || comments.isEmpty()
                        || !stage.isAttachedToWindow()
                        || commentsBox.getVisibility()
                                != View.VISIBLE)
                    return;
                if (stage.getChildCount() < 4)
                    spawnBubble(stage,
                            comments.get(next[0]++ % comments
                                    .size()), myBubble, myGen);
                main.postDelayed(this, 1500);
            }
        };
        stage.post(spawn);
    }

    private void spawnBubble(final FrameLayout stage,
                             DoubanArt.Comment c,
                             final int myBubble,
                             final int myGen) {
        LinearLayout bubble = row();
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setBackground(roundStroke(0x33FFFFFF, 22,
                0x40FFFFFF));
        bubble.setPadding(dp(10), dp(8), dp(12), dp(8));
        FrameLayout av = new FrameLayout(act);
        av.setBackground(glass(999));
        TextView initial = text(c.author.isEmpty() ? "豆"
                : c.author.substring(0, 1), 13, Color.WHITE,
                true);
        initial.setGravity(Gravity.CENTER);
        av.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        if (notEmpty(c.avatar)) {
            ImageView iv = new ImageView(act);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            clipRound(iv, 999);
            av.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            posters.load(iv, c.avatar);
        }
        clipRound(av, 999);
        bubble.addView(av, lp(dp(32), dp(32)));
        LinearLayout texts = col();
        LinearLayout who = row();
        who.setGravity(Gravity.CENTER_VERTICAL);
        TextView whoName = text(c.author, 11, GOLD, true);
        whoName.setSingleLine(true);
        who.addView(whoName);
        if (notEmpty(c.rating)) {
            LinearLayout ss = starScore(c.rating, 11, GOLD);
            LinearLayout.LayoutParams ssLp = lp(-2, -2);
            ssLp.leftMargin = dp(6);
            who.addView(ss, ssLp);
        }
        texts.addView(who);
        TextView body = text(c.text, 12.5f, INK, false);
        body.setMaxLines(2);
        body.setEllipsize(TextUtils.TruncateAt.END);
        body.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams bodyLp = lp(-1, -2);
        bodyLp.topMargin = dp(3);
        texts.addView(body, bodyLp);
        LinearLayout.LayoutParams textsLp = lp(0, -2);
        textsLp.weight = 1;
        textsLp.leftMargin = dp(9);
        bubble.addView(texts, textsLp);
        bubble.setOnClickListener(v -> openCommentsSheet());
        int stageW = stage.getWidth();
        int bubbleW = dp(238 + rand.nextInt(52));
        if (stageW > 0) bubbleW = Math.min(bubbleW,
                stageW - dp(24));
        int maxLeft = Math.max(dp(8),
                stageW - bubbleW - dp(8));
        int left = dp(8) + (maxLeft > dp(8)
                ? rand.nextInt(maxLeft - dp(8)) : 0);
        FrameLayout.LayoutParams blp =
                new FrameLayout.LayoutParams(bubbleW, -2,
                        Gravity.TOP | Gravity.START);
        blp.leftMargin = left;
        bubble.setAlpha(0f);
        stage.addView(bubble, blp);
        final float swayAmp = dp(6 + rand.nextInt(8));
        final float swayPhase = rand.nextFloat() * 6.28f;
        bubble.post(() -> {
            int stageH = stage.getHeight();
            int bubbleH = bubble.getHeight();
            if (stageH <= 0 || bubbleH <= 0) {
                stage.removeView(bubble);
                return;
            }
            bubble.setTranslationY(stageH);
            android.animation.ValueAnimator anim =
                    android.animation.ValueAnimator
                            .ofFloat(0f, 1f);
            anim.setDuration(8200 + rand.nextInt(2600));
            anim.setInterpolator(
                    new android.view.animation
                            .LinearInterpolator());
            anim.addUpdateListener(a -> {
                if (myBubble != bubbleGen || myGen != gen
                        || !stage.isAttachedToWindow()) {
                    a.cancel();
                    return;
                }
                float f = (Float) a.getAnimatedValue();
                bubble.setTranslationY(stageH
                        - f * (stageH + bubbleH + dp(8)));
                bubble.setTranslationX((float) Math.sin(
                        swayPhase + f * 6.28f) * swayAmp);
                float alpha = f < 0.12f ? f / 0.12f
                        : f > 0.82f ? (1f - f) / 0.18f : 1f;
                bubble.setAlpha(Math.max(0f,
                        Math.min(1f, alpha)));
            });
            anim.addListener(new android.animation
                    .AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(
                        android.animation.Animator a) {
                    stage.removeView(bubble);
                }
                @Override public void onAnimationCancel(
                        android.animation.Animator a) {
                    stage.removeView(bubble);
                }
            });
            anim.start();
        });
    }

    private void openCommentsSheet() {
        if (comments == null || comments.isEmpty()) return;
        if (commentsOverlay == null) {
            commentsOverlay = overlayRoot();
            commentsOverlay.setElevation(dp(63));
        }
        commentsOverlay.removeAllViews();
        View scrim = new View(act);
        scrim.setBackgroundColor(0x66030606);
        scrim.setOnClickListener(v -> closeCommentsSheet());
        commentsOverlay.addView(scrim,
                new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = col();
        panel.setBackground(glass(28));
        panel.setElevation(dp(20));
        panel.setPadding(dp(18), dp(16), dp(18), dp(18));
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTitle(PhoneActivity.IconView.COMMENT,
                        "全部短评", 18),
                new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(closePill("关闭",
                this::closeCommentsSheet));
        panel.addView(head);
        ScrollView sv = new ScrollView(act);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = col();
        list.setPadding(0, dp(12), 0, dp(4));
        for (DoubanArt.Comment c : comments) {
            LinearLayout card = col();
            card.setBackground(roundStroke(0x14FFFFFF, 16,
                    LINE));
            card.setPadding(dp(14), dp(11), dp(14), dp(11));
            LinearLayout who = row();
            who.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout av = new FrameLayout(act);
            av.setBackground(glass(999));
            TextView initial = text(c.author.isEmpty() ? "豆"
                    : c.author.substring(0, 1), 13,
                    Color.WHITE, true);
            initial.setGravity(Gravity.CENTER);
            av.addView(initial,
                    new FrameLayout.LayoutParams(-1, -1));
            if (notEmpty(c.avatar)) {
                ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                clipRound(iv, 999);
                av.addView(iv,
                        new FrameLayout.LayoutParams(-1, -1));
                posters.load(iv, c.avatar);
            }
            clipRound(av, 999);
            who.addView(av, lp(dp(32), dp(32)));
            LinearLayout whoText = col();
            whoText.addView(text(c.author, 13, INK, true));
            LinearLayout metaRow = row();
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            if (notEmpty(c.rating))
                metaRow.addView(starScore(c.rating, 11, GOLD));
            String metaTail = (notEmpty(c.time)
                            ? c.time : "")
                    + (notEmpty(c.votes)
                            ? "  " + c.votes + " 有用" : "");
            if (!metaTail.trim().isEmpty()) {
                TextView mt = text(metaTail, 11, GOLD, false);
                LinearLayout.LayoutParams mtLp = lp(-2, -2);
                mtLp.leftMargin = dp(6);
                metaRow.addView(mt, mtLp);
            }
            if (metaRow.getChildCount() > 0)
                whoText.addView(metaRow);
            LinearLayout.LayoutParams wtLp = lp(0, -2);
            wtLp.weight = 1;
            wtLp.leftMargin = dp(10);
            who.addView(whoText, wtLp);
            card.addView(who);
            TextView body = text(c.text, 13.5f, 0xFFCFCCD9,
                    false);
            body.setLineSpacing(dp(5), 1f);
            LinearLayout.LayoutParams bodyLp = lp(-1, -2);
            bodyLp.topMargin = dp(9);
            card.addView(body, bodyLp);
            LinearLayout.LayoutParams cardLp = lp(-1, -2);
            cardLp.topMargin = dp(10);
            list.addView(card, cardLp);
        }
        sv.addView(list);
        LinearLayout.LayoutParams svLp = lp(-1, 0);
        svLp.weight = 1;
        panel.addView(sv, svLp);
        int screenH = act.getResources()
                .getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams panelLp =
                new FrameLayout.LayoutParams(-1,
                        Math.round(screenH * 0.82f),
                        Gravity.BOTTOM);
        panelLp.setMargins(dp(8), 0, dp(8), dp(8));
        commentsOverlay.addView(panel, panelLp);
        commentsOverlay.setVisibility(View.VISIBLE);
        commentsOverlay.bringToFront();
    }

    private void closeCommentsSheet() {
        if (commentsOverlay != null)
            commentsOverlay.setVisibility(View.GONE);
    }
}

package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Async poster loading: memory LRU + disk cache, downsampled.
 * v2.4 crash hardening (app died after a while on low-memory TV):
 * memory cache capped by heap fraction (max 32MB, was flat 48MB),
 * backdrop decoded at most 960x540 and NOT kept in the LRU (single
 * bitmap owned by the hero view, replaced one recycled), bounded
 * 3-thread pool with a small queue, generation cancel on category
 * switch, every task/decode catches Throwable incl. OOM and retries
 * downsampled instead of taking the process down.
 */
public final class PosterLoader {
    // v4.0 posters looked blurry: decode at/above display size
    // (card 140dp=280px@2x, backdrop full 1920px wide TV).
    public static final int BANNER_MAX_W = 1280;
    public static final int BANNER_MAX_H = 720;
    public static final int SHARP_MAX_W = 720;
    public static final int SHARP_MAX_H = 1080;
    public static final int LARGE_MAX_W = 1080;
    public static final int LARGE_MAX_H = 1620;
    public static final int SMALL_MAX_W = 384;
    public static final int SMALL_MAX_H = 576;
    static final int MEM_CAP_MAX_KB = 48 * 1024; // v8.22.06 was 32MB: row of covers evicted each other, revisit = disk decode queue
    static final int MEM_CAP_MIN_KB = 10 * 1024;

    /** Heap-fraction memory cap: maxMemory/8, clamped 10..32MB. Pure. */
    public static int memCapKb(long maxMemoryBytes) {
        long kb = maxMemoryBytes / 1024 / 6; // v8.22.06
        if (kb < MEM_CAP_MIN_KB) return MEM_CAP_MIN_KB;
        if (kb > MEM_CAP_MAX_KB) return MEM_CAP_MAX_KB;
        return (int) kb;
    }

    private final LruCache<String, Bitmap> mem;
    // v3.9 covers blank again: 2 threads + DiscardOldest dropped
    // visible card loads behind prefetch. 3 threads, deep queue;
    // prefetch still gated (queue>8) so visible loads go first.
    // v8.9: visible covers get their own pool. Before, backdrop
    // prefetch (1280px decodes) + TMDB warming shared one FIFO pool
    // with DiscardOldest: visible card loads were dropped/queued
    // behind prefetch -> blue placeholder covers + switching lag.
    // v8.21.07 priority queue: visible covers (pri 0) jump
    // retries (pri 1); prefetch stays on bgPool entirely
    private static final class PriTask implements Runnable,
            Comparable<PriTask> {
        volatile int pri; final long seq; final Runnable r; // v8.22.06 pri mutable: visible-cover boost
        PriTask(int pri, long seq, Runnable r) {
            this.pri = pri; this.seq = seq; this.r = r;
        }
        public void run() { r.run(); }
        public int compareTo(PriTask o) {
            return pri != o.pri ? pri - o.pri
                    : Long.compare(seq, o.seq);
        }
    }
    private final java.util.concurrent.atomic.AtomicLong priSeq =
            new java.util.concurrent.atomic.AtomicLong();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            8, 8, 30, TimeUnit.SECONDS,
            new java.util.concurrent.PriorityBlockingQueue<>(),
            r -> { Thread t = new Thread(r, "poster"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.AbortPolicy());
    // v8.21.06 hero backdrop/logo get their OWN pool: selected
    // backdrop never queues behind 12 cover decodes (video lag)
    // v8.21.08 boss timing: backdrop downloads waited 65s.
    // Root: 2-thread FIFO hero pool + whole-row warm + +-5
    // neighbour prefetch = selected backdrop queued behind
    // dozens of stale downloads. Priority queue now: selected
    // (pri 0) jumps all queued prefetch; stale queued tasks
    // whose url left the wanted set (selected+-2) are dropped
    // at run time instead of eating bandwidth.
    private final ThreadPoolExecutor heroPool = new ThreadPoolExecutor(
            3, 3, 30, TimeUnit.SECONDS, // v8.21.21 selected never queues behind 2 waiting neighbours
            new java.util.concurrent.PriorityBlockingQueue<>(),
            r -> { Thread t = new Thread(r, "hero"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.AbortPolicy());
    private static volatile String heroPrefRoute = "";
    private final java.util.concurrent.atomic.AtomicInteger
            heroSelectedPending =
            new java.util.concurrent.atomic.AtomicInteger();
    private volatile java.util.Set<String> heroWanted =
            java.util.Collections.emptySet();
    /** URLs still worth downloading (selected +-2). Queued
     *  prefetch outside this set is cancelled, not downloaded. */
    public void setHeroWanted(java.util.Collection<String> urls) {
        heroWanted = urls == null || urls.isEmpty()
                ? java.util.Collections.emptySet()
                : new java.util.HashSet<>(urls);
    }
    // v8.21.08 route of last fetch per url for perf diag:
    // 中转 (pages.dev /img edge cache) / 直连 / 缓存 (disk)
    // v8.21.09 hero bitmap memory cache: boss timing showed
    // "缓存" backdrop still 6-14s because every revisit
    // re-read disk + re-decoded 1280px behind queued work.
    // Recent backdrops stay decoded; hit = same frame.
    private final LruCache<String, Bitmap> heroMem =
            new LruCache<String, Bitmap>(40 * 1024) { // v8.22.05 was 12MB=~3 backdrops
                @Override protected int sizeOf(String k, Bitmap b) {
                    return Math.max(1, b.getByteCount() / 1024);
                }
            };
    // v8.22.05 art-title logos get their own LRU: sharing the
    // 32MB cover cache meant a row of covers evicted every logo
    private final LruCache<String, Bitmap> artMem =
            new LruCache<String, Bitmap>(20 * 1024) { // v8.22.07
                @Override protected int sizeOf(String k, Bitmap b) {
                    return Math.max(1, b.getByteCount() / 1024);
                }
            };
    private final java.util.Map<String, Long> heroQueueMs =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, String> lastRoute =
            new java.util.concurrent.ConcurrentHashMap<>();
    public String lastRoute(String url) {
        String r = lastRoute.get(normalizeUrl(url));
        return r == null ? "" : r;
    }
    /** TMDB/Douban art via pages.dev image relay (edge cache,
     *  TV-reachable line); other hosts stay direct. Pure. */
    public static String proxyUrl(String url) {
        String u = normalizeUrl(url);
        try {
            java.net.URL x = new java.net.URL(u);
            String h = x.getHost().toLowerCase(java.util.Locale.US);
            boolean tmdb = h.equals("image.tmdb.org")
                    && x.getPath().startsWith("/t/p/");
            boolean douban = h.matches("img\\d+\\.doubanio\\.com")
                    && x.getPath().startsWith("/view/photo/");
            if (!"https".equals(x.getProtocol()) || (!tmdb && !douban))
                return "";
            return "https://hg-movie.pages.dev/img?u="
                    + java.net.URLEncoder.encode(u, "UTF-8");
        } catch (Exception e) { return ""; }
    }
    /** v8.21.39 Singapore relay (Supabase Edge Function,
     *  ap-southeast-1 via x-region header in Fetcher). */
    public static final String SG_RELAY =
            "https://ozhxvoeshqyghyeqfcwb.supabase.co"
                    + "/functions/v1/xingmu-art";
    /** v8.21.38 three relay lines (smart placement, shared KV
     *  cache) for racing + segmented parallel download.
     *  v8.21.39 Singapore line first (TMDB images only; the
     *  function rejects other hosts), three lines keep as
     *  fallback. Speed test uses this same list. */
    public static String[] proxyUrls(String url) {
        String one = proxyUrl(url);
        if (one.isEmpty()) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String h = new java.net.URL(normalizeUrl(url)).getHost()
                    .toLowerCase(java.util.Locale.US);
            if (h.equals("image.tmdb.org")
                    || h.equals("images.tmdb.org")) {
                int q = one.indexOf("?u=");
                if (q >= 0) out.add(SG_RELAY + "/img?u="
                        + one.substring(q + 3));
            }
        } catch (Exception ignored) {}
        out.add(one);
        out.add(one.replace("https://hg-movie.pages.dev",
                "https://xingmu-art.pages.dev"));
        out.add(one.replace("https://hg-movie.pages.dev",
                "https://xingmu-img.pages.dev"));
        return out.toArray(new String[0]);
    }
    /** Segmented-download set: Cloudflare lines only.
     *  v8.21.41 boss TV speed test fell to a few KB/s
     *  after v8.21.40 put Singapore segmented first: the
     *  Supabase function has no shared cache, every Range
     *  segment re-downloads the WHOLE image from TMDB
     *  before slicing (4 segments = 4 whole-image origin
     *  fetches, first byte waits for all of it), then the
     *  serial fallback chain (CF segmented, then race)
     *  stacked the waits. Assistant-side same image:
     *  SG whole 1.0-1.4s vs SG segmented HEAD+4 seg
     *  2.6-4.0s. Singapore stays in the whole-image race
     *  (first line); segmented is CF-only fallback. */
    public static String[][] segmentedSets(String url) {
        java.util.List<String> cf = new java.util.ArrayList<>();
        for (String u : proxyUrls(url)) {
            if (!u.contains(".supabase.co")) cf.add(u);
        }
        if (cf.isEmpty()) return new String[0][];
        return new String[][]{cf.toArray(new String[0])};
    }
    /** Route label for a proxyUrls entry (race winner naming). */
    public static String proxyLabel(String proxyUrl) {
        if (proxyUrl.contains(".supabase.co")) return "新加坡中转竞速胜";
        if (proxyUrl.contains("xingmu-art")) return "art中转竞速胜";
        if (proxyUrl.contains("xingmu-img")) return "img中转竞速胜";
        return "pages中转竞速胜";
    }
    /** Free public image proxy line (TMDB only, HD unchanged). */
    public static String weservUrl(String url) {
        String u = normalizeUrl(url);
        try {
            java.net.URL x = new java.net.URL(u);
            if (!x.getHost().equalsIgnoreCase("image.tmdb.org")
                    || !x.getPath().startsWith("/t/p/"))
                return "";
            return "https://images.weserv.nl/?url="
                    + x.getHost() + x.getPath();
        } catch (Exception e) { return ""; }
    }
    private final ThreadPoolExecutor bgPool = new ThreadPoolExecutor(
            4, 4, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(96),
            r -> { Thread t = new Thread(r, "poster-bg"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.AbortPolicy());
    // v8.11 same cover requested by many cards/prefetch at once:
    // one network fetch, all waiters get the bitmap.
    private final java.util.Map<String, java.util.List<Object[]>> loadInflight =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, HeroEntry> heroInflight =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File dir;
    private final AtomicInteger generation = new AtomicInteger();
    // v3.8 negative cache: failed image URLs are not refetched for
    // 10 minutes (was: visible card retried every 1.8s forever).
    private final java.util.Map<String, Long> failAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Integer> retryCount =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Long> retryAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger fetchOkCount =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Pure: is a failure still inside the negative-cache window? */
    public static boolean negativeCached(long failAtMs, long nowMs) {
        return failAtMs > 0 && nowMs - failAtMs < UiLayout.NEGATIVE_CACHE_MS;
    }

    /** v3.8 disk-cache presence (idle cached-only rotation). */
    public boolean isDiskCached(String url) {
        if (url == null || url.isEmpty()) return false;
        File f = new File(dir, md5(url));
        return f.exists() && f.length() > 0;
    }

    private volatile long diskCapBytes = 300L * 1024 * 1024;
    public void setDiskCapMb(int mb) {
        diskCapBytes = mb <= 0 ? Long.MAX_VALUE
                : (long) mb * 1024 * 1024;
        submitBg(this::trimDisk);
    }
    public long diskBytes() {
        long total = 0;
        try {
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) total += f.length();
        } catch (Throwable ignored) {}
        return total;
    }
    public int diskCount() {
        try {
            File[] fs = dir.listFiles();
            return fs == null ? 0 : fs.length;
        } catch (Throwable t) { return 0; }
    }
    /** Clear poster data: memory + hero + disk, returns bytes freed. */
    public long clearPosterData() {
        long before = diskBytes();
        mem.evictAll(); heroMem.evictAll(); artMem.evictAll();
        failAt.clear(); retryCount.clear(); retryAt.clear();
        try {
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        } catch (Throwable ignored) {}
        return before;
    }

    public PosterLoader(Context c) {
        dir = new File(c.getFilesDir(), "posters");
        if (!dir.exists()) dir.mkdirs();
        mem = new LruCache<String, Bitmap>(
                memCapKb(Runtime.getRuntime().maxMemory())) {
            @Override protected int sizeOf(String k, Bitmap b) {
                return Math.max(1, b.getByteCount() / 1024);
            }
        };
    }

    /** Run a task guarded: no Throwable (incl. OOM) escapes the pool. */
    private boolean submit(Runnable r) { return submitPri(r, 0) != null; }
    private PriTask submitPri(Runnable r, int pri) {
        try {
            if (pool.getQueue().size() > 256) return null;
            PriTask t = new PriTask(pri, priSeq.incrementAndGet(),
                    () -> {
                        try { r.run(); } catch (Throwable ignored) {}
                    });
            pool.execute(t);
            return t;
        } catch (Throwable t) { return null; }
    }
    // v8.22.06 queued cover tasks by key, so paintRows can boost
    // the covers actually on screen ahead of appended offscreen
    // cards (FIFO queue = whole visible row blank for seconds
    // while slow offscreen pics ahead of it timed out).
    private final java.util.Map<String, PriTask> coverTasks =
            new java.util.concurrent.ConcurrentHashMap<>();
    public void boostCover(Object keyObj) {
        if (!(keyObj instanceof String)) return;
        PriTask t = coverTasks.get((String) keyObj);
        if (t == null || t.pri <= -1) return;
        if (pool.getQueue().remove(t)) {
            t.pri = -1;
            try { pool.execute(t); } catch (Throwable ignored) {}
        }
    }
    private void submitHero(Runnable r) { submitHeroPri(r, 1); }
    private void submitHeroPri(Runnable r, int pri) {
        try {
            // v8.22.05 do NOT purge queued prefetch: purged tasks
            // never called back and their heroInflight entry stayed
            // forever, so that neighbour could never prefetch again
            // (boss: cache seems absent, always downloading).
            // Priority queue already runs pri0 first; running
            // prefetch aborts via the race cancel check.
            if (heroPool.getQueue().size() > 64) return;
            heroPool.execute(new PriTask(pri,
                    priSeq.incrementAndGet(),
                    () -> {
                        try { r.run(); } catch (Throwable ignored) {}
                    }));
        } catch (Throwable ignored) {}
    }
    private void submitBg(Runnable r) {
        try {
            bgPool.execute(() -> {
                try { r.run(); } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    /** Cancel queued/in-flight poster work (category switch). */
    public void cancelPending() {
        // v3.0: do NOT clear queue — visible card loads were being
        // discarded on category switch, leaving blank covers.
        // Generation only gates prefetch/hero; card loads deliver
        // by view tag, so stale ones harmlessly no-op.
        generation.incrementAndGet();
        // v8.21.07 drop queued prefetch of the old category:
        // new row covers/prefetch must not queue behind it
        try { bgPool.getQueue().clear(); } catch (Throwable ignored) {}
    }

    /** v3.0 URL normalization: protocol-relative, whitespace. Pure. */
    public static String normalizeUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        // FongMi pic@Referer=..&User-Agent=.. / pic|headers forms:
        // strip the header suffix (Fetcher sends origin Referer).
        int at = u.indexOf('@');
        if (at > 8 && u.substring(at + 1).contains("="))
            u = u.substring(0, at);
        int bar = u.indexOf('|');
        if (bar > 8) u = u.substring(0, bar);
        u = u.replace(" ", "%20");
        if (u.startsWith("//")) u = "https:" + u;
        else if (u.startsWith("http:/") && !u.startsWith("http://"))
            u = "http://" + u.substring(6);
        else if (u.startsWith("https:/") && !u.startsWith("https://"))
            u = "https://" + u.substring(7);
        return u;
    }

    /** v3.0 fetch attempts: original, https upgrade, http fallback. Pure. */
    public static java.util.List<String> urlAttempts(String url) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String u = normalizeUrl(url);
        if (u.isEmpty()) return out;
        out.add(u);
        if (u.startsWith("http://")) out.add("https://" + u.substring(7));
        else if (u.startsWith("https://")) out.add("http://" + u.substring(8));
        return out;
    }

    /** Shed memory under pressure: level>=20 evict all, else half. */
    public void trimMemory(int level) {
        try {
            if (level >= 20) mem.evictAll();
            else mem.trimToSize(mem.maxSize() / 2);
        } catch (Throwable ignored) {}
    }

    public void load(ImageView iv, String url) { load(iv, url, false); }

    /** Cover with fallback art (Douban/TMDB) if the source pic
     *  fails: never a blank card. */
    public void load(ImageView iv, String url, String fallbackUrl) {
        if (url == null || url.trim().isEmpty()) {
            if (fallbackUrl != null && !fallbackUrl.trim().isEmpty())
                load(iv, fallbackUrl, false);
            return;
        }
        load(iv, url, false, fallbackUrl);
    }

    /** Large poster variant (detail/idle): decoded at display size. */
    public void loadLarge(ImageView iv, String url) { load(iv, url, true); }

    public interface BitmapCallback { void onBitmap(Bitmap bmp); }

    /**
     * Hero backdrop/sharp art, uncached: exactly one bitmap lives in
     * the hero view; the caller recycles the replaced one. Decoded
     * at most 960x540 (banner) / 480x720 (sharp).
     */
    public void loadHero(String url, boolean banner, BitmapCallback cb) {
        loadHero(url, banner, cb, 0);
    }
    /** pri: 0 selected, 2 neighbour +-2, 5 warm/prefetch. */
    public void loadHero(String url, boolean banner, BitmapCallback cb,
                         int pri) {
        if (cb == null) return;
        if (url == null || url.isEmpty()) { cb.onBitmap(null); return; }
        final String nurl = normalizeUrl(url);
        String memKey = nurl + (banner ? "#HB" : "#HP");
        Bitmap memHit = heroMem.get(memKey);
        if (memHit != null && !memHit.isRecycled()) {
            lastRoute.put(nurl, "内存缓存");
            cb.onBitmap(memHit);
            return;
        }
        final long submitAt = System.currentTimeMillis();
        // v8.22.05 inflight entry with once-delivery: before, a
        // stale prefetch task removed the shared entry and called
        // back null to ALL waiters incl. the selected title, whose
        // own pri0 fetch then found no entry and never delivered
        // (backdrop cleared / never landed); purged queued tasks
        // poisoned the entry so neighbours never prefetched again.
        final HeroEntry entry = heroInflight.computeIfAbsent(memKey,
                k -> new HeroEntry());
        boolean submit;
        synchronized (entry) {
            entry.waiters.add(cb);
            if (pri == 0) entry.hasSelected = true;
            submit = !entry.running || (pri == 0 && !entry.expedited);
            if (submit) {
                entry.running = true;
                if (pri == 0) entry.expedited = true;
            }
        }
        if (!submit) return;
        if (pri == 0) heroSelectedPending.incrementAndGet();
        submitHeroPri(() -> {
            // stale queued prefetch: focus left neighbourhood.
            // Only deliver null if no selected fetch owns delivery.
            java.util.Set<String> wanted = heroWanted;
            if (pri > 0 && !entry.hasSelected
                    && !wanted.isEmpty() && !wanted.contains(url)
                    && !wanted.contains(nurl)) {
                deliverHero(memKey, entry, null);
                return;
            }
            if (pri > 0) {
                long waitUntil = System.currentTimeMillis() + 2000;
                while (heroSelectedPending.get() > 0
                        && System.currentTimeMillis() < waitUntil) {
                    try { Thread.sleep(100); }
                    catch (InterruptedException ie) { break; }
                }
                java.util.Set<String> w2 = heroWanted;
                if (!entry.hasSelected
                        && (heroSelectedPending.get() > 0
                        || (!w2.isEmpty() && !w2.contains(url)
                            && !w2.contains(nurl)))) {
                    deliverHero(memKey, entry, null);
                    return;
                }
                if (entry.hasSelected && pri > 0) return; // pri0 owns it
            }
            heroQueueMs.put(nurl,
                    System.currentTimeMillis() - submitAt);
            Bitmap bmp;
            try {
                bmp = banner
                        ? fetchRaw(nurl, 1280, 720, true, pri)
                        : fetchRaw(largerVariant(nurl), LARGE_MAX_W,
                                LARGE_MAX_H, true, pri);
                if (bmp == null)
                    bmp = fetchRaw(nurl, LARGE_MAX_W, LARGE_MAX_H,
                            true, pri);
            } finally {
                if (pri == 0) heroSelectedPending.decrementAndGet();
            }
            if (bmp != null) heroMem.put(memKey, bmp);
            deliverHero(memKey, entry, bmp);
        }, pri);
    }

    private static final class HeroEntry {
        final java.util.List<BitmapCallback> waiters =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        boolean running, expedited, hasSelected, delivered;
    }

    /** Deliver exactly once; first finisher wins, losers only cache. */
    private void deliverHero(String memKey, HeroEntry entry, Bitmap bmp) {
        java.util.List<BitmapCallback> ws;
        synchronized (entry) {
            if (entry.delivered) return;
            entry.delivered = true;
            ws = new java.util.ArrayList<>(entry.waiters);
        }
        heroInflight.remove(memKey, entry);
        main.post(() -> {
            for (BitmapCallback w : ws) {
                try { w.onBitmap(bmp); } catch (Throwable ignored) {}
            }
        });
    }

    /** v8.22.05 synchronous hero memory hit (same-frame swap). */
    public Bitmap cachedHero(String url, boolean banner) {
        if (url == null || url.isEmpty()) return null;
        Bitmap b = heroMem.get(normalizeUrl(url)
                + (banner ? "#HB" : "#HP"));
        return b != null && !b.isRecycled() ? b : null;
    }

    /** v3.6 memory-cached bitmap or null (logo atomic swap). */
    public Bitmap cachedBitmap(String url, boolean large) {
        if (url == null || url.isEmpty()) return null;
        String k = large ? normalizeUrl(url) + "#L" : normalizeUrl(url);
        Bitmap b = artMem.get(k);
        if (b == null) b = mem.get(k);
        return b != null && !b.isRecycled() ? b : null;
    }

    /** v3.6 load bitmap with callback the moment it lands (no polling
     *  delay for title logos); memory/disk cache first. */
    public void loadBitmap(String url, boolean large, BitmapCallback cb) {
        if (url == null || url.isEmpty() || cb == null) return;
        Bitmap hit = cachedBitmap(url, large);
        if (hit != null) { cb.onBitmap(hit); return; }
        submitHero(() -> { // v8.21.06 logo on hero pool
            Bitmap bmp = fetch(url, large);
            if (bmp == null) return;
            artMem.put(large ? normalizeUrl(url) + "#L"
                    : normalizeUrl(url), bmp);
            main.post(() -> {
                try { cb.onBitmap(bmp); } catch (Throwable ignored) {}
            });
        });
    }

    /** v3.2 warm disk cache for a neighbour backdrop (no view). */
    public void prefetchHero(String url, boolean banner) {
        if (url == null || url.isEmpty()) return;
        if (bgPool.getQueue().size() > 20) return; // v3.8
        submitBg(() -> {
            Bitmap bmp = banner ? fetchSized(url, 1280, 720)
                    : fetch(url, true);
            recycleQuiet(bmp); // bytes now on disk; decode is cheap
        });
    }

    static void recycleQuiet(Bitmap b) {
        try { if (b != null && !b.isRecycled()) b.recycle(); }
        catch (Throwable ignored) {}
    }

    /**
     * v2.2: many poster CDNs serve a small thumbnail by default; when the
     * URL carries a known size pattern, ask for a larger variant so the
     * sharp hero poster is not a stretched thumbnail. Unknown patterns
     * return the URL unchanged. Pure logic, unit-tested.
     */
    public static String largerVariant(String url) {
        if (url == null || url.isEmpty()) return url;
        String u = url;
        u = u.replace("/s_ratio_poster/", "/l_ratio_poster/")
             .replace("/m_ratio_poster/", "/l_ratio_poster/");
        // TMDB style /t/p/w185/ or /t/p/w342/ -> original-ish w780
        u = u.replaceAll("/t/p/w\\d+/", "/t/p/w1280/");
        // query size params: w= / width= / h= / height= small values
        u = bumpParam(u, "w", 1080);
        u = bumpParam(u, "width", 1080);
        u = bumpParam(u, "h", 1620);
        u = bumpParam(u, "height", 1620);
        // path thumbnail markers
        u = u.replace("_small.", "_large.").replace("-small.", "-large.")
             .replace("/small/", "/large/").replace("_thumb.", ".")
             .replace("-thumb.", ".");
        // @200w style (alicdn) / @!200x300 style
        u = u.replaceAll("@\\d+w", "@1080w");
        u = u.replaceAll("!\\d+x\\d+", "!1080x1620");
        return u;
    }

    private static String bumpParam(String u, String name, int target) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([?&]" + name + "=)(\\d+)").matcher(u);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int cur = Integer.parseInt(m.group(2));
            m.appendReplacement(sb, m.group(1) + Math.max(cur, target));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Blurred backdrop fill: tiny decode, upscaled by ImageView = soft blur. */
    public void loadBlurred(ImageView iv, String url) {
        if (url == null || url.isEmpty()) { iv.setImageBitmap(null); iv.setTag(null); return; }
        String key = url + "#B";
        iv.setTag(key);
        Bitmap hit = mem.get(key);
        if (hit != null) { iv.setImageBitmap(hit); return; }
        final int gen = generation.get();
        submitBg(() -> {
            Bitmap src = fetch(url, false);
            if (src == null || gen != generation.get()) return;
            Bitmap tiny;
            try {
                tiny = Bitmap.createScaledBitmap(src, 28,
                        Math.max(16, 28 * src.getHeight()
                                / Math.max(1, src.getWidth())), true);
            } catch (Throwable t) { return; }
            mem.put(key, tiny);
            main.post(() -> { if (key.equals(iv.getTag())) iv.setImageBitmap(tiny); });
        });
    }

    public void prefetchLarge(String url) {
        if (url == null || url.isEmpty()
                || cachedBitmap(url, true) != null) return;
        final int gen = generation.get();
        submitBg(() -> {
            if (gen != generation.get()) return;
            Bitmap bmp = fetch(url, true);
            if (bmp != null && gen == generation.get())
                artMem.put(normalizeUrl(url) + "#L", bmp);
        });
    }

    private void load(ImageView iv, String url, boolean large) {
        load(iv, url, large, "");
    }

    private void load(ImageView iv, String url, boolean large,
                      String fallbackUrl) {
        url = normalizeUrl(url);
        if (url.isEmpty()) { iv.setImageBitmap(null); iv.setTag(null); return; }
        final String furl = url;
        final String fb = fallbackUrl == null ? "" : normalizeUrl(fallbackUrl);
        String key = large ? url + "#L" : url;
        Object prevTag = iv.getTag();
        iv.setTag(key);
        Bitmap hit = mem.get(key);
        if (hit != null && !hit.isRecycled()) { iv.setAlpha(1f); iv.setImageBitmap(hit); return; }
        // v8.22.05 rebind of same cover (mem evicted, disk decode
        // pending): keep shown bitmap instead of blanking it
        if (!large && !(key.equals(prevTag) && iv.getDrawable() != null))
            iv.setImageBitmap(null);
        java.util.List<Object[]> waiters = loadInflight.computeIfAbsent(key,
                k -> new java.util.concurrent.CopyOnWriteArrayList<>());
        boolean firstLoad = waiters.isEmpty();
        waiters.add(new Object[]{iv, key, fb}); // v8.22.06 fb per waiter (prefetch-joined loads)
        if (!firstLoad) return;
        // v8.20.07 primary known-dead (negative cache) + fallback
        // art known: go straight to fallback, no placeholder wait
        Long deadAt = failAt.get(furl);
        if (!fb.isEmpty() && !fb.equals(furl) && deadAt != null
                && negativeCached(deadAt, System.currentTimeMillis())
                && !isDiskCached(furl)) {
            loadInflight.remove(key);
            load(iv, fb, large);
            return;
        }
        // v8.22.06 disk-cached covers jump the queue: decode is
        // local/fast, they must not wait behind slow network pics
        int coverPri = isDiskCached(furl) ? -2 : 0;
        PriTask coverTask = submitPri(() -> {
            coverTasks.remove(key);
            // stale task (category switched, no waiter still wants
            // this key): skip fetch, free the thread for visible
            java.util.List<Object[]> cur = loadInflight.get(key);
            boolean wanted = false;
            if (cur != null) for (Object[] w : cur)
                if (w[0] == null
                        || key.equals(((ImageView) w[0]).getTag()))
                    { wanted = true; break; }
            if (!wanted) { loadInflight.remove(key); return; }
            Bitmap bmp = fetch(furl, large);
            if (bmp == null) {
                java.util.List<Object[]> ws0 = loadInflight.remove(key);
                // v8.20.07 EVERY waiter gets fallback/retry (was:
                // only first view; others placeholder forever)
                boolean anyFb = !fb.isEmpty() && !fb.equals(furl);
                if (ws0 != null) for (Object[] w : ws0)
                    if (w.length > 2 && w[2] != null
                            && !((String) w[2]).isEmpty()
                            && !w[2].equals(furl)) anyFb = true;
                if (anyFb) {
                    main.post(() -> {
                        if (ws0 != null) for (Object[] w : ws0) {
                            if (w[0] == null) continue;
                            ImageView v = (ImageView) w[0];
                            String wfb = w.length > 2 && w[2] != null
                                    ? (String) w[2] : fb;
                            if (key.equals(v.getTag())
                                    && !wfb.isEmpty()
                                    && !wfb.equals(furl))
                                load(v, wfb, large);
                        }
                        else if (key.equals(iv.getTag()))
                            load(iv, fb, large);
                    });
                    return;
                }
                // v8.6: retry budget resets after 90s (was permanent:
                // 3 early failures = blank cover for process life).
                long now = System.currentTimeMillis();
                Long last = retryAt.get(key);
                int tries = (last != null && now - last < 90000
                        && retryCount.containsKey(key))
                        ? retryCount.get(key) : 0;
                if (tries < 3) {
                    retryCount.put(key, tries + 1);
                    retryAt.put(key, now);
                    failAt.remove(furl);
                    main.postDelayed(() -> {
                        if (ws0 != null) for (Object[] w : ws0) {
                            if (w[0] == null) continue;
                            ImageView v = (ImageView) w[0];
                            if (key.equals(v.getTag()))
                                load(v, furl, large,
                                        w.length > 2 && w[2] != null
                                                ? (String) w[2] : fb);
                        }
                        else if (key.equals(iv.getTag()))
                            load(iv, furl, large, fb);
                    }, 600L * (tries + 1));
                } else if (!fb.isEmpty() && !fb.equals(furl)) {
                    main.post(() -> {
                        if (key.equals(iv.getTag())) load(iv, fb, large);
                    });
                }
                return;
            }
            retryCount.remove(key); retryAt.remove(key);
            mem.put(key, bmp);
            java.util.List<Object[]> ws = loadInflight.remove(key);
            main.post(() -> {
                if (bmp.isRecycled()) return;
                java.util.List<Object[]> targets = ws != null ? ws
                        : java.util.Collections.singletonList(
                                new Object[]{iv, key});
                for (Object[] w : targets) {
                    if (w[0] == null) continue;
                    ImageView v = (ImageView) w[0];
                    if (!key.equals(v.getTag())) continue;
                    // v8.21.11 boss: cover fades in over the
                    // transparent placeholder frame
                    // v8.22.06 instant on screen, no fade-in
                    // competing with focus movement frames
                    v.animate().cancel();
                    v.setAlpha(1f);
                    v.setImageBitmap(bmp);
                }
            });
        }, coverPri);
        if (coverTask != null) coverTasks.put(key, coverTask);
        if (coverTask == null) { // pool full: unpoison inflight, retry soon
            loadInflight.remove(key);
            main.postDelayed(() -> {
                if (key.equals(iv.getTag())) load(iv, furl, large, fb);
            }, 600);
        }
    }

    /** Warm the cache for upcoming posters without touching any view. */
    public void prefetch(String url) {
        url = normalizeUrl(url);
        if (url.isEmpty() || mem.get(url) != null) return;
        // v8.22.06 dedupe with visible loads: before, prefetch
        // fetched the same pic on bgPool while the card fetched
        // it again on pool -- double bandwidth on slow lines,
        // visible row stayed blank. Now one fetch, waiters join.
        if (loadInflight.containsKey(url)) return;
        if (bgPool.getQueue().size() > 20) return; // v3.8 visible loads first
        final int gen = generation.get();
        final String furl = url;
        java.util.List<Object[]> waiters = loadInflight
                .computeIfAbsent(furl,
                        k -> new java.util.concurrent.CopyOnWriteArrayList<>());
        if (!waiters.isEmpty()) return;
        waiters.add(new Object[]{null, furl, ""});
        submitBg(() -> {
            if (gen != generation.get()) {
                // only drop if nobody visible joined meanwhile
                java.util.List<Object[]> cur = loadInflight.get(furl);
                boolean joined = false;
                if (cur != null) for (Object[] w : cur)
                    if (w[0] != null) { joined = true; break; }
                if (!joined) { loadInflight.remove(furl); return; }
            }
            Bitmap bmp = fetch(furl, false);
            java.util.List<Object[]> ws = loadInflight.remove(furl);
            if (bmp == null) {
                // visible waiters fall back to their fallback art
                if (ws != null) main.post(() -> {
                    for (Object[] w : ws) {
                        if (w[0] == null) continue;
                        ImageView v = (ImageView) w[0];
                        String wfb = w.length > 2 && w[2] != null
                                ? (String) w[2] : "";
                        if (furl.equals(v.getTag()) && !wfb.isEmpty()
                                && !wfb.equals(furl))
                            load(v, wfb, false);
                        else if (furl.equals(v.getTag()))
                            load(v, furl, false, wfb);
                    }
                });
                return;
            }
            mem.put(furl, bmp);
            if (ws != null) main.post(() -> {
                if (bmp.isRecycled()) return;
                for (Object[] w : ws) {
                    if (w[0] == null) continue;
                    ImageView v = (ImageView) w[0];
                    if (!furl.equals(v.getTag())) continue;
                    // v8.22.06 instant on screen, no fade-in
                    // competing with focus movement frames
                    v.animate().cancel();
                    v.setAlpha(1f);
                    v.setImageBitmap(bmp);
                }
            });
        });
    }

    private Bitmap fetch(String url, boolean large) {
        if (large) {
            String big = largerVariant(url);
            if (big != null && !big.equals(url)) {
                Bitmap b = fetchRaw(big, LARGE_MAX_W, LARGE_MAX_H);
                if (b != null) return b;
            }
            return fetchRaw(url, LARGE_MAX_W, LARGE_MAX_H);
        }
        return fetchRaw(url, SMALL_MAX_W, SMALL_MAX_H);
    }

    private Bitmap fetchSized(String url, int w, int h) {
        return fetchRaw(url, w, h);
    }

    private Bitmap fetchRaw(String urlIn, int targetW, int targetH) {
        return fetchRaw(urlIn, targetW, targetH, false);
    }
    private Bitmap fetchRaw(String urlIn, int targetW, int targetH,
                            boolean hero) {
        return fetchRaw(urlIn, targetW, targetH, hero, 0);
    }
    private Bitmap fetchRaw(String urlIn, int targetW, int targetH,
                            boolean hero, int pri) {
        final String url = normalizeUrl(urlIn);
        if (url.isEmpty()) return null;
        Long failed = failAt.get(url);
        if (failed != null && negativeCached(failed,
                System.currentTimeMillis())) {
            // still allow a disk hit below; skip network only
            File df = new File(dir, md5(url));
            if (!df.exists() || df.length() == 0) return null;
        }
        File f = new File(dir, md5(url));
        try {
            if (f.exists() && f.length() > 0 && f.length() <= 8 * 1024 * 1024) {
                byte[] bytes = readFileCapped(f, 8 * 1024 * 1024);
                Bitmap b = decode(bytes, targetW, targetH);
                if (b != null) {
                    Long q = heroQueueMs.get(url);
                    lastRoute.put(url, "磁盘缓存"
                            + (q != null && q > 300
                                    ? " 排队" + q + "ms" : ""));
                    return b;
                }
            }
        } catch (Throwable ignored) {}
        try {
            Bitmap b = null; byte[] bytes = null;
            // v8.21.08 TMDB/Douban art: pages.dev relay first
            // (edge cache, TV-reachable; douban direct also gets
            // 418 anti-hotlink), direct as fallback. Hero call
            // timeout tight: never wait 65s again.
            java.util.List<String[]> attempts =
                    new java.util.ArrayList<>();
            String[] proxies = proxyUrls(url);
            boolean douban = url.contains(".doubanio.com/");
            // v8.21.11 TMDB direct first (boss timing: direct
            // 679ms, pages relay batch white-waited 7s; image
            // CDN direct is the same fast path), relay lines
            // join as hedged rescue at 400/800ms. Douban
            // direct gets 418 anti-hotlink: relay only.
            for (String p : proxies)
                attempts.add(new String[]{p, proxyLabel(p)});
            String weserv = weservUrl(url);
            if (!weserv.isEmpty())
                attempts.add(new String[]{weserv, "近线竞速胜"});
            if (!douban)
                attempts.add(new String[]{urlAttempts(url).get(0),
                        "直连竞速胜"});
            // v8.21.10 preferred line = last winner on this TV,
            // hedged race starts it first alone.
            String pref = heroPrefRoute;
            if (!pref.isEmpty())
                attempts.sort((x, y) -> Boolean.compare(
                        !x[1].startsWith(pref),
                        !y[1].startsWith(pref)));
            if (hero && attempts.size() > 1) {
                // v8.21.41 whole-image race first (Singapore
                // line first, v8.21.39 boss TV 60-150KB/s);
                // segmented-first in v8.21.40 collapsed to a
                // few KB/s (see segmentedSets). First image
                // wins, losers cancelled; stale prefetch aborts.
                String[] urls = new String[attempts.size()];
                for (int i = 0; i < urls.length; i++)
                    urls[i] = attempts.get(i)[0];
                Fetcher.BytesResult br = Fetcher.raceGetBytesImage(
                        urls, 8 * 1024 * 1024, 6,
                        () -> pri > 0 && ((!heroWanted.isEmpty()
                                && !heroWanted.contains(urlIn)
                                && heroWanted.stream().noneMatch(
                                    w -> normalizeUrl(w).equals(url)))
                                || heroSelectedPending.get() > 0));
                if (br != null) {
                    bytes = br.body;
                    b = decode(bytes, targetW, targetH);
                    if (b != null) {
                        heroPrefRoute = attempts.get(br.idx)[1]
                                .replace("竞速胜", "");
                        Long q = heroQueueMs.get(url);
                        lastRoute.put(url, attempts.get(br.idx)[1]
                                + (q != null && q > 300
                                        ? " 排队" + q + "ms" : ""));
                    }
                }
            }
            if (b == null && hero && proxies.length > 0 && pri == 0) {
                // Race failed: CF-only 4-segment parallel as
                // fallback (never Singapore segmented).
                try {
                    byte[] seg = null;
                    for (String[] set : segmentedSets(url)) {
                        seg = Fetcher.segmentedGetBytesImage(
                                set, 8 * 1024 * 1024, 6);
                        if (seg != null) break;
                    }
                    if (seg != null) {
                        Bitmap sb = decode(seg, targetW, targetH);
                        if (sb != null) {
                            bytes = seg; b = sb;
                            lastRoute.put(url, "分段并行");
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (b == null) {
                for (String[] att : attempts) {
                    long t0 = System.currentTimeMillis();
                    try {
                        bytes = Fetcher.getBytesImage(att[0],
                                8 * 1024 * 1024, hero ? 5 : 4); // v8.22.06 cover: fail to fallback sooner
                        b = decode(bytes, targetW, targetH);
                        if (b != null) lastRoute.put(url, att[1]);
                    } catch (Throwable ignored) { b = null; }
                    if (b != null) break;
                    if (System.currentTimeMillis() - t0 > 3000) break;
                }
            }
            if (b != null && bytes != null) {
                failAt.remove(url);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
                catch (Throwable ignored) {}
                if (fetchOkCount.incrementAndGet() % 20 == 0) trimDisk();
            } else if (b == null) {
                failAt.put(url, System.currentTimeMillis());
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readFileCapped(File f, int cap) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > cap) break;
            }
        }
        return bos.toByteArray();
    }

    /**
     * Downsampled decode; on OOM shed the memory cache and retry at
     * half resolution (up to 3 rounds) instead of crashing.
     */
    private Bitmap decode(byte[] bytes, int targetW, int targetH) {
        if (bytes == null || bytes.length == 0) return null;
        int tw = Math.max(32, targetW), th = Math.max(32, targetH);
        for (int round = 0; round < 3; round++) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                int sample = 1;
                while (o.outWidth / (sample * 2) >= tw
                        && o.outHeight / (sample * 2) >= th)
                    sample *= 2;
                // v8.20.06 hard cap 1.25x target (was 2x: a
                // 1920x1080 backdrop decoded full-size 8.3MB and
                // 720px posters for 280px cards; now <=~960x540
                // backdrop / 360x540 poster, ~4x fewer pixels)
                while (o.outWidth / sample > tw * 5 / 4
                        || o.outHeight / sample > th * 5 / 4)
                    sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap b = BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.length, o2);
                if (b != null) return b;
                return null;
            } catch (OutOfMemoryError oom) {
                trimMemory(20);
                tw = Math.max(32, tw / 2);
                th = Math.max(32, th / 2);
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private void trimDisk() {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File f : files) total += f.length();
            if (total <= diskCapBytes && files.length <= 4000) return;
            java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : files) {
                if (total <= diskCapBytes && diskCount() <= 4000) break;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Throwable ignored) {}
    }

    public void clear() {
        mem.evictAll();
        submit(() -> {
            try {
                File[] files = dir.listFiles();
                if (files != null) for (File f : files) f.delete();
            } catch (Throwable ignored) {}
        });
    }

    static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(s.hashCode());
        }
    }
}

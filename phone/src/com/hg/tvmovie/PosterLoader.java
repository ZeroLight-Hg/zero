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
    static final int MEM_CAP_MAX_KB = 32 * 1024;
    static final int MEM_CAP_MIN_KB = 10 * 1024;

    /** Heap-fraction memory cap: maxMemory/8, clamped 10..32MB. Pure. */
    public static int memCapKb(long maxMemoryBytes) {
        long kb = maxMemoryBytes / 1024 / 8;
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
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            8, 8, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(128), // v8.11 covers parallel
            r -> { Thread t = new Thread(r, "poster"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.DiscardOldestPolicy());
    // v2.15 boss海报慢根源之一: visible full-screen posters
    // (loadBitmap) shared this 3-thread FIFO bg pool with
    // neighbour prefetch, and DiscardOldest could silently
    // DROP a visible load (callback never fired). Now a
    // priority queue: visible first, prefetch last, nothing
    // visible is ever discarded.
    private static final class Prio implements Runnable,
            Comparable<Prio> {
        final int prio; final long seq; final Runnable body;
        Prio(int prio, long seq, Runnable body) {
            this.prio = prio; this.seq = seq; this.body = body;
        }
        public void run() { body.run(); }
        public int compareTo(Prio o) {
            int c = Integer.compare(prio, o.prio);
            return c != 0 ? c : Long.compare(seq, o.seq);
        }
    }
    private final java.util.concurrent.atomic.AtomicLong bgSeq =
            new java.util.concurrent.atomic.AtomicLong();
    private final ThreadPoolExecutor bgPool = new ThreadPoolExecutor(
            4, 4, 30, TimeUnit.SECONDS,
            new java.util.concurrent.PriorityBlockingQueue<>(),
            r -> { Thread t = new Thread(r, "poster-bg"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.AbortPolicy());
    // v8.11 same cover requested by many cards/prefetch at once:
    // one network fetch, all waiters get the bitmap.
    private final java.util.Map<String, java.util.List<Object[]>> loadInflight =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, java.util.List<BitmapCallback>> heroInflight =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    // v2.15 boss海报慢: decode target follows the real screen
    // (never below 1080 wide) so HD is not downsampled under
    // the panel, and variant URLs ask for that width instead
    // of TMDB original giants.
    private final int screenW;
    private final File dir;
    // v2.32 boss: 海报缓存上限可调, 达到数值自动清理
    // 旧海报 (LRU by lastModified, touched on hit).
    private volatile long diskCapBytes = 300L * 1024 * 1024;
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

    public PosterLoader(Context c) {
        int w = 1080;
        try {
            w = Math.max(1080, c.getResources()
                    .getDisplayMetrics().widthPixels);
        } catch (Throwable ignored) {}
        screenW = Math.min(w, 1440);
        dir = new File(c.getFilesDir(), "posters");
        if (!dir.exists()) dir.mkdirs();
        try {
            int mb = c.getSharedPreferences("phone",
                    Context.MODE_PRIVATE)
                    .getInt("poster_cache_mb", 300);
            diskCapBytes = Math.max(50, mb) * 1024L * 1024L;
        } catch (Throwable ignored) {}
        submitBg(2, this::trimDisk);
        mem = new LruCache<String, Bitmap>(
                memCapKb(Runtime.getRuntime().maxMemory())) {
            @Override protected int sizeOf(String k, Bitmap b) {
                return Math.max(1, b.getByteCount() / 1024);
            }
        };
    }

    /** Run a task guarded: no Throwable (incl. OOM) escapes the pool. */
    private void submit(Runnable r) {
        try {
            pool.execute(() -> {
                try { r.run(); } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }
    private void submitBg(Runnable r) { submitBg(1, r); }
    private void submitBg(int prio, Runnable r) {
        try {
            if (bgPool.getQueue().size() > 96 && prio >= 2) return;
            bgPool.execute(new Prio(prio, bgSeq.incrementAndGet(),
                    () -> {
                        try { r.run(); } catch (Throwable ignored) {}
                    }));
        } catch (Throwable ignored) {}
    }

    /** Cancel queued/in-flight poster work (category switch). */
    public void cancelPending() {
        // v3.0: do NOT clear queue — visible card loads were being
        // discarded on category switch, leaving blank covers.
        // Generation only gates prefetch/hero; card loads deliver
        // by view tag, so stale ones harmlessly no-op.
        generation.incrementAndGet();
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

    /** v2.52: large poster with fallback art if the HD
     *  URL itself fails (was: blank cover forever). */
    public void loadLarge(ImageView iv, String url,
                          String fallbackUrl) {
        if (url == null || url.trim().isEmpty()) {
            if (fallbackUrl != null
                    && !fallbackUrl.trim().isEmpty())
                load(iv, fallbackUrl, true);
            return;
        }
        load(iv, url, true, fallbackUrl);
    }

    public interface BitmapCallback { void onBitmap(Bitmap bmp); }

    /**
     * Hero backdrop/sharp art, uncached: exactly one bitmap lives in
     * the hero view; the caller recycles the replaced one. Decoded
     * at most 960x540 (banner) / 480x720 (sharp).
     */
    public void loadHero(String url, boolean banner, BitmapCallback cb) {
        if (cb == null) return;
        if (url == null || url.isEmpty()) { cb.onBitmap(null); return; }
        // v8.9 dedupe same-url hero loads (prefetch + selection)
        java.util.List<BitmapCallback> waiters =
                heroInflight.computeIfAbsent(url,
                        k -> new java.util.concurrent.CopyOnWriteArrayList<>());
        boolean first = waiters.isEmpty();
        waiters.add(cb);
        if (!first) return;
        submitBg(() -> {
            Bitmap bmp = banner
                    ? fetchSized(url, BANNER_MAX_W, BANNER_MAX_H)
                    : fetch(url, true);
            if (bmp == null && banner) bmp = fetch(url, true);
            // v8.9 ALWAYS call back, even on failure: before, a null
            // bitmap silently returned and the previous drama's
            // backdrop stayed on screen forever (lastBackdropUrl
            // already pointed at the new title, so no retry ever).
            final Bitmap out = bmp;
            java.util.List<BitmapCallback> ws = heroInflight.remove(url);
            main.post(() -> {
                if (ws == null) return;
                for (BitmapCallback w : ws) {
                    try { w.onBitmap(out); }
                    catch (Throwable ignored) {}
                }
            });
        });
    }

    /** v3.6 memory-cached bitmap or null (logo atomic swap). */
    public Bitmap cachedBitmap(String url, boolean large) {
        if (url == null || url.isEmpty()) return null;
        Bitmap b = mem.get(large ? url + "#L" : url);
        return b != null && !b.isRecycled() ? b : null;
    }

    /** v3.6 load bitmap with callback the moment it lands (no polling
     *  delay for title logos); memory/disk cache first. */
    private final java.util.Map<String, java.util.List<BitmapCallback>>
            bitmapInflight = new java.util.concurrent.ConcurrentHashMap<>();
    public void loadBitmap(String url, boolean large, BitmapCallback cb) {
        if (url == null || url.isEmpty() || cb == null) return;
        Bitmap hit = cachedBitmap(url, large);
        if (hit != null) { cb.onBitmap(hit); return; }
        String key = large ? url + "#L" : url;
        java.util.List<BitmapCallback> waiters = bitmapInflight
                .computeIfAbsent(key,
                        k -> new java.util.concurrent
                                .CopyOnWriteArrayList<>());
        boolean first = waiters.isEmpty();
        waiters.add(cb);
        if (!first) return;
        // visible poster: highest priority, ahead of prefetch
        submitBg(0, () -> {
            Bitmap bmp = fetch(url, large);
            if (bmp != null) mem.put(key, bmp);
            java.util.List<BitmapCallback> ws =
                    bitmapInflight.remove(key);
            final Bitmap out = bmp;
            main.post(() -> {
                if (ws == null) return;
                for (BitmapCallback w : ws) {
                    try { w.onBitmap(out); }
                    catch (Throwable ignored) {}
                }
            });
        });
    }

    /** v3.2 warm disk cache for a neighbour backdrop (no view). */
    public void prefetchHero(String url, boolean banner) {
        if (url == null || url.isEmpty()) return;
        if (bgPool.getQueue().size() > 8) return; // v3.8
        submitBg(2, () -> {
            Bitmap bmp = banner ? fetchSized(url, BANNER_MAX_W, BANNER_MAX_H)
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
        // Douban thumbnails -> large portrait (boss: blurry posters)
        u = u.replace("/s_ratio_poster/", "/l_ratio_poster/")
             .replace("/m_ratio_poster/", "/l_ratio_poster/")
             .replace("/view/photo/s/", "/view/photo/l/")
             .replace("/view/photo/m/", "/view/photo/l/");
        // TMDB: w1280 covers phone screens at full HD; original
        // measured 662KB vs w1280 457KB for the same poster
        // (assistant-side 2026-12-20) and decodes no sharper.
        u = u.replaceAll("/t/p/(w\\d+|original)/", "/t/p/w1280/");
        // query size params up to screen width (HD, not beyond)
        u = bumpParam(u, "w", 1280);
        u = bumpParam(u, "width", 1280);
        u = bumpParam(u, "h", 1920);
        u = bumpParam(u, "height", 1920);
        // path thumbnail markers
        u = u.replace("_small.", "_large.").replace("-small.", "-large.")
             .replace("/small/", "/large/").replace("_thumb.", ".")
             .replace("-thumb.", ".");
        // @200w style (alicdn) / @!200x300 style
        u = u.replaceAll("@\\d+w", "@1280w");
        u = u.replaceAll("!\\d+x\\d+", "!1280x1920");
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

    private final java.util.Set<String> prefetching =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    public void prefetchLarge(String url) {
        if (url == null || url.isEmpty() || mem.get(url + "#L") != null) return;
        if (bgPool.getQueue().size() > 10) return;
        if (!prefetching.add(url)) return;
        final int gen = generation.get();
        submitBg(2, () -> {
            try {
                if (gen != generation.get()) return;
                Bitmap bmp = fetch(url, true);
                if (bmp != null && gen == generation.get())
                    mem.put(url + "#L", bmp);
            } finally { prefetching.remove(url); }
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
        iv.setTag(key);
        Bitmap hit = mem.get(key);
        if (hit != null && !hit.isRecycled()) { iv.setImageBitmap(hit); return; }
        if (!large) iv.setImageBitmap(null);
        java.util.List<Object[]> waiters = loadInflight.computeIfAbsent(key,
                k -> new java.util.concurrent.CopyOnWriteArrayList<>());
        boolean firstLoad = waiters.isEmpty();
        waiters.add(new Object[]{iv, key});
        if (!firstLoad) return;
        submit(() -> {
            Bitmap bmp = fetch(furl, large);
            if (bmp == null) {
                loadInflight.remove(key);
                // v8.9: known fallback art (TMDB/Douban) right away,
                // not after ~10s of retries on a dead source pic.
                if (!fb.isEmpty() && !fb.equals(furl)) {
                    main.post(() -> {
                        if (key.equals(iv.getTag())) load(iv, fb, large);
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
                        if (key.equals(iv.getTag()))
                            load(iv, furl, large, fb);
                    }, 1800L * (tries + 1));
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
                    ImageView v = (ImageView) w[0];
                    if (!key.equals(v.getTag())) continue;
                    float target = v.getAlpha();
                    v.setAlpha(Math.min(0.35f, target));
                    v.setImageBitmap(bmp);
                    v.animate().alpha(target).setDuration(200).start();
                }
            });
        });
    }

    /** Warm the cache for upcoming posters without touching any view. */
    public void prefetch(String url) {
        if (url == null || url.isEmpty() || mem.get(url) != null) return;
        if (bgPool.getQueue().size() > 8) return; // v3.8 visible loads first
        final int gen = generation.get();
        submitBg(2, () -> {
            if (gen != generation.get()) return;
            Bitmap bmp = fetch(url, false);
            if (bmp != null && gen == generation.get()) mem.put(url, bmp);
        });
    }

    private Bitmap fetch(String url, boolean large) {
        if (large) {
            int tw = Math.max(LARGE_MAX_W, screenW);
            int th = tw * 3 / 2;
            String big = largerVariant(url);
            if (big != null && !big.equals(url)) {
                Bitmap b = fetchRaw(big, tw, th);
                if (b != null) return b;
            }
            return fetchRaw(url, tw, th);
        }
        return fetchRaw(url, SMALL_MAX_W, SMALL_MAX_H);
    }

    private Bitmap fetchSized(String url, int w, int h) {
        return fetchRaw(url, w, h);
    }

    private Bitmap fetchRaw(String urlIn, int targetW, int targetH) {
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
                f.setLastModified(System.currentTimeMillis());
                byte[] bytes = readFileCapped(f, 8 * 1024 * 1024);
                Bitmap b = decode(bytes, targetW, targetH);
                if (b != null) return b;
            }
        } catch (Throwable ignored) {}
        try {
            Bitmap b = null; byte[] bytes = null;
            for (String attempt : urlAttempts(url)) {
                try {
                    bytes = Fetcher.getBytes(attempt, 8 * 1024 * 1024);
                    b = decode(bytes, targetW, targetH);
                } catch (Throwable ignored) { b = null; }
                if (b != null) break;
            }
            if (b != null && bytes != null) {
                failAt.remove(url);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
                catch (Throwable ignored) {}
                if (fetchOkCount.incrementAndGet() % 5 == 0) trimDisk(); // v2.61 frequent check, clear at cap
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
                // hard cap: never decode wider/taller than 2x target
                while (o.outWidth / sample > tw * 2
                        || o.outHeight / sample > th * 2)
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

    /** v2.61 boss: 海报缓存达到设置的上限, 直接自动
     *  清零 (not LRU-trim to just under the cap). Below
     *  the cap only the file-count guard trims oldest. */
    public void trimDisk() {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File f : files) total += f.length();
            if (total >= diskCapBytes) {
                for (File f : files) f.delete();
                return;
            }
            if (files.length <= 2000) return;
            java.util.Arrays.sort(files, (a, b) ->
                    Long.compare(a.lastModified(),
                            b.lastModified()));
            int i = 0;
            while (i < files.length
                    && files.length - i > 2000) {
                total -= files[i].length();
                files[i].delete();
                i++;
            }
        } catch (Throwable ignored) {}
    }

    public void setDiskCapMb(int mb) {
        diskCapBytes = Math.max(50, mb) * 1024L * 1024L;
        submitBg(1, this::trimDisk);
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

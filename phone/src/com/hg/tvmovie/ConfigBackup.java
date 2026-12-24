package com.hg.tvmovie;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * v3.03 boss: 每次重装都要重新导入接口.
 * Root: the interface (config) address lived ONLY in the
 * base Room database inside app-private storage, and
 * allowBackup=false -- uninstalling deletes private data,
 * so every reinstall started with no interface at all.
 * Overlay installs keep the database, which is why it
 * only bites on a true reinstall.
 *
 * Fix: mirror the config address (+ current home site key)
 * to shared storage that survives uninstall --
 * Download/Zero/zero-config-backup.txt via MediaStore
 * (no permission needed for our own file on Android 10+),
 * legacy public paths when write access already exists,
 * plus a SharedPreferences copy for the overlay case.
 * Cold start with no config in the database reads the
 * backup back and re-imports automatically.
 */
public final class ConfigBackup {

    private ConfigBackup() {}

    private static final String FILE_NAME =
            "zero-config-backup.txt";
    private static final String REL_PATH = "Download/Zero";
    private static final String PREF = "phone";
    private static final String KEY_URL = "cfg_backup_url";
    private static final String KEY_HOME = "cfg_backup_home";
    private static final String KEY_TIME = "cfg_backup_time";

    public static final class Saved {
        public String url = "";
        public String home = "";
        public long time = 0;
        public boolean ok() {
            return url != null && url.contains(".")
                    && (url.startsWith("http://")
                        || url.startsWith("https://")
                        || url.startsWith("file:"));
        }
    }

    private static volatile String lastSaved = "";

    /** Fire-and-forget mirror; safe to call on every launch. */
    public static void saveAsync(final Context ctx,
                                 final String url,
                                 final String home) {
        if (ctx == null || url == null || url.trim().isEmpty())
            return;
        final String u = url.trim();
        final String h = home == null ? "" : home.trim();
        String sig = u + "|" + h;
        if (sig.equals(lastSaved)) return;
        lastSaved = sig;
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            try { ok = save(app, u, h); }
            catch (Throwable ignored) {}
            // v3.07: a failed write must not dedupe the
            // rest of the process away -- next launch /
            // onPause backup retries the same address.
            if (!ok && sig.equals(lastSaved)) lastSaved = "";
        }, "zero-cfg-backup").start();
    }

    /** v3.07 boss: 更新重装接口丢失. Root of the v3.03
     *  backup never restoring: after uninstall+reinstall
     *  Android attributes the Download/Zero file to the
     *  PREVIOUS install, so the new install cannot query
     *  or open it without READ_EXTERNAL_STORAGE -- which
     *  was declared in the manifest but never requested
     *  at runtime. PhoneActivity now requests it on the
     *  no-interface cold start before reading here. */
    public static boolean canReadShared(Context ctx) {
        try {
            return Build.VERSION.SDK_INT < 23
                    || ctx.checkSelfPermission(
                        "android.permission.READ_EXTERNAL_STORAGE")
                        == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Synchronous prefs mirror (overlay-update case:
     *  prefs survive even if base DB row is lost). */
    public static void savePrefs(Context ctx, String url,
                                 String home) {
        try {
            ctx.getSharedPreferences(PREF,
                    Context.MODE_PRIVATE).edit()
                    .putString(KEY_URL, url == null ? "" : url)
                    .putString(KEY_HOME, home == null ? "" : home)
                    .putLong(KEY_TIME,
                            System.currentTimeMillis())
                    .apply(); // v3.19: no sync disk on main at startup
        } catch (Throwable ignored) {}
    }

    /** Prefs-only backup, no permission needed. */
    public static Saved loadPrefs(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREF, Context.MODE_PRIVATE);
            Saved p = new Saved();
            p.url = sp.getString(KEY_URL, "");
            p.home = sp.getString(KEY_HOME, "");
            p.time = sp.getLong(KEY_TIME, 0);
            return p.ok() ? p : null;
        } catch (Throwable t) { return null; }
    }

    private static boolean save(Context ctx, String url,
                                String home) {
        long now = System.currentTimeMillis();
        // prefs copy first (overlay-install belt)
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREF, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_URL, url)
                    .putString(KEY_HOME, home)
                    .putLong(KEY_TIME, now).apply(); // v3.19: no sync disk on main at startup
        } catch (Throwable ignored) {}
        String body = "Zero interface backup v1\n"
                + "url=" + url + "\n"
                + "home=" + home + "\n"
                + "time=" + now + "\n";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        // v3.07: legacy public copy whenever WRITE is
        // granted (it never was before -- permission was
        // never requested, so this file never existed).
        boolean legacyOk = saveLegacy(ctx, bytes);
        // v3.10: mirror to BOTH Downloads/Zero and
        // Documents/Zero MediaStore collections --
        // one collection being invisible to the next
        // install must not lose the only copy.
        boolean mediaOk = false;
        if (Build.VERSION.SDK_INT >= 29) {
            mediaOk = saveMediaStore(ctx, bytes,
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    REL_PATH);
            boolean docsOk = saveMediaStore(ctx, bytes,
                    MediaStore.Files.getContentUri("external"),
                    "Documents/Zero");
            mediaOk = mediaOk || docsOk;
        }
        return legacyOk || mediaOk;
    }

    private static boolean saveMediaStore(Context ctx,
                                          byte[] bytes,
                                          Uri collection,
                                          String relPath) {
        Uri existing = findMediaStore(ctx, collection);
        if (existing != null) {
            try (OutputStream out = ctx.getContentResolver()
                    .openOutputStream(existing, "wt")) {
                if (out != null) {
                    out.write(bytes);
                    return true;
                }
            } catch (Throwable ignored) {
                // v3.07: previous install's file may be
                // readable (with permission) but not
                // writable -- fall through and insert a
                // fresh own file instead of giving up.
                // Load picks the newest copy either way.
            }
        }
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = ctx.getContentResolver()
                    .insert(collection, v);
            if (uri == null) return false;
            try (OutputStream out = ctx.getContentResolver()
                    .openOutputStream(uri)) {
                if (out == null) return false;
                out.write(bytes);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, done, null, null);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Uri findMediaStore(Context ctx,
                                      Uri collection) {
        java.util.List<Uri> all =
                findMediaStoreAll(ctx, collection);
        return all.isEmpty() ? null : all.get(0);
    }

    /** v3.07: every backup copy, newest first. A save
     *  that could not see/update the previous install's
     *  file inserts a same-name copy (MediaStore renames
     *  it "zero-config-backup (1).txt" etc.), so an
     *  exact-name query can miss the newest backup. */
    private static java.util.List<Uri> findMediaStoreAll(
            Context ctx, Uri collection) {
        java.util.List<Uri> out = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT < 29) return out;
        Cursor c = null;
        try {
            String[] proj = {
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.DISPLAY_NAME};
            c = ctx.getContentResolver().query(
                    collection,
                    proj,
                    MediaStore.MediaColumns.DISPLAY_NAME
                            + " LIKE ?",
                    new String[]{"zero-config-backup%"},
                    MediaStore.MediaColumns.DATE_MODIFIED
                            + " DESC");
            if (c == null) return out;
            while (c.moveToNext()) {
                String rel = c.getString(1);
                String name = c.getString(2);
                if (rel != null && rel.contains("Zero")
                        && name != null && name.startsWith(
                                "zero-config-backup")) {
                    out.add(ContentUris.withAppendedId(
                            collection, c.getLong(0)));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    private static File[] legacyFiles() {
        java.util.List<File> out = new java.util.ArrayList<>();
        try {
            File dl = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (dl != null) {
                out.add(new File(new File(dl, "Zero"), FILE_NAME));
                out.add(new File(dl, FILE_NAME));
            }
            File docs = Environment
                    .getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOCUMENTS);
            if (docs != null)
                out.add(new File(new File(docs, "Zero"),
                        FILE_NAME));
        } catch (Throwable ignored) {}
        try {
            File root = Environment.getExternalStorageDirectory();
            if (root != null)
                out.add(new File(new File(root, "Zero"), FILE_NAME));
        } catch (Throwable ignored) {}
        return out.toArray(new File[0]);
    }

    private static boolean saveLegacy(Context ctx,
                                      byte[] bytes) {
        boolean canWrite = Build.VERSION.SDK_INT < 29
                || ctx.checkSelfPermission(
                        "android.permission.WRITE_EXTERNAL_STORAGE")
                        == PackageManager.PERMISSION_GRANTED;
        if (!canWrite) return false;
        boolean ok = false;
        for (File f : legacyFiles()) {
            try {
                File dir = f.getParentFile();
                if (dir != null && !dir.exists()) dir.mkdirs();
                try (FileOutputStream out =
                             new FileOutputStream(f)) {
                    out.write(bytes);
                    ok = true;
                }
            } catch (Throwable ignored) {}
        }
        return ok;
    }

    /** Newest backup across shared storage + prefs, or null.
     *  Synchronous: call off the main thread. */
    public static Saved load(Context ctx) {
        Saved best = loadShared(ctx);
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREF, Context.MODE_PRIVATE);
            Saved p = new Saved();
            p.url = sp.getString(KEY_URL, "");
            p.home = sp.getString(KEY_HOME, "");
            p.time = sp.getLong(KEY_TIME, 0);
            if (p.ok() && (best == null || !best.ok()
                    || p.time > best.time)) best = p;
        } catch (Throwable ignored) {}
        return best != null && best.ok() ? best : null;
    }

    private static Saved loadShared(Context ctx) {
        Saved best = null;
        // MediaStore Downloads (survives uninstall;
        // readable after reinstall only with
        // READ_EXTERNAL_STORAGE -- see canReadShared)
        java.util.List<Uri> uris = new java.util.ArrayList<>();
        uris.addAll(findMediaStoreAll(ctx,
                MediaStore.Downloads.EXTERNAL_CONTENT_URI));
        if (Build.VERSION.SDK_INT >= 29)
            uris.addAll(findMediaStoreAll(ctx,
                    MediaStore.Files.getContentUri("external")));
        for (Uri uri : uris) {
            try (InputStream in = ctx.getContentResolver()
                    .openInputStream(uri)) {
                Saved s = parse(readAll(in));
                if (s != null && s.ok() && (best == null
                        || s.time > best.time)) best = s;
            } catch (Throwable ignored) {}
        }
        // legacy public paths
        for (File f : legacyFiles()) {
            try {
                if (!f.isFile() || f.length() == 0
                        || f.length() > 65536) continue;
                try (InputStream in = new FileInputStream(f)) {
                    Saved s = parse(readAll(in));
                    if (s != null && s.ok() && (best == null
                            || s.time > best.time)) best = s;
                }
            } catch (Throwable ignored) {}
        }
        return best;
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos =
                    new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 65536) break;
            }
            return new String(bos.toByteArray(),
                    StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    public static Saved parse(String body) {
        if (body == null || body.isEmpty()) return null;
        Saved s = new Saved();
        for (String line : body.split("\\r?\\n")) {
            String t = line.trim();
            if (t.startsWith("url=")) s.url = t.substring(4).trim();
            else if (t.startsWith("home="))
                s.home = t.substring(5).trim();
            else if (t.startsWith("time=")) {
                try {
                    s.time = Long.parseLong(t.substring(5).trim());
                } catch (Throwable ignored) {}
            } else if (s.url.isEmpty()
                    && (t.startsWith("http://")
                        || t.startsWith("https://"))) {
                s.url = t.split("\\s+")[0];
            }
        }
        return s;
    }
}

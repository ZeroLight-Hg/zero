package com.hg.tvmovie;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Minimal file provider (no AndroidX) so the system installer can read
 * the downloaded update APK from the app cache via a content:// URI
 * with a temporary read grant. Only serves files under cache/updates.
 * (Same pattern as 电视流量守卫 ApkFileProvider.)
 */
public class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.hg.tvmovie.phone.fileprovider";
    public static final String UPDATE_APK_NAME = "tvmovie-update.apk";

    public static Uri updateApkUri() {
        return Uri.parse("content://" + AUTHORITY + "/updates/" + UPDATE_APK_NAME);
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("bad name");
        }
        File dir = new File(getContext().getCacheDir(), "updates");
        File file = new File(dir, name);
        if (!file.isFile()) throw new FileNotFoundException(name);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}

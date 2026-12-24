package com.fongmi.android.tv;

import android.app.Activity;
import android.util.Base64InputStream;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.databinding.DialogUpdateBinding;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Response;

/**
 * 极简影视自有更新通道：Cloudflare KV 分片（免绑卡）。
 * 分片并行下载（单连接在电视上只有几十 KB/s，并行能把带宽吃满），
 * 拼接后 SHA-256 校验再调系统安装器。不再指向底座官方更新源。
 */
public class Updater {

    private static final String UPDATE_JSON = "https://tmdb-proxy.h1353244167.workers.dev/update/phone.json";
    private static final int PARALLEL = 6;

    private DialogUpdateBinding binding;
    private AlertDialog dialog;
    private JSONObject info;
    private final AtomicBoolean canceled = new AtomicBoolean(false);

    public static Updater create() {
        return new Updater();
    }

    public Updater force() {
        Notify.show(R.string.update_check);
        Setting.putUpdate(true);
        return this;
    }

    public void start(Activity activity) {
        if (!Setting.getUpdate()) return;
        App.execute(() -> doInBackground(activity));
    }

    private void doInBackground(Activity activity) {
        try {
            String json = OkHttp.string(UPDATE_JSON + "?v=" + System.currentTimeMillis());
            info = new JSONObject(json);
            int code = info.optInt("versionCode");
            if (code > currentVersionCode()) {
                String name = info.optString("versionName");
                String desc = info.optString("notes");
                App.post(() -> show(activity, name, desc));
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    private int currentVersionCode() {
        try {
            android.content.pm.PackageInfo pi = App.get().getPackageManager().getPackageInfo(App.get().getPackageName(), 0);
            return (int) (android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Throwable e) { return BuildConfig.VERSION_CODE; }
    }

    private void show(Activity activity, String version, String desc) {
        if (activity == null || activity.isFinishing()) return;
        binding = DialogUpdateBinding.inflate(LayoutInflater.from(activity));
        binding.version.setText(ResUtil.getString(R.string.update_version, version));
        binding.desc.setText(desc);
        binding.confirm.setOnClickListener(this::confirm);
        binding.cancel.setOnClickListener(this::cancel);
        dismiss();
        dialog = new MaterialAlertDialogBuilder(activity).setView(binding.getRoot()).setCancelable(false).create();
        dialog.show();
    }

    private void cancel(View view) {
        canceled.set(true);
        Setting.putUpdate(false);
        dismiss();
    }

    private void confirm(View view) {
        view.setEnabled(false);
        canceled.set(false);
        App.execute(this::download);
    }

    private void dismiss() {
        try {
            if (dialog != null) dialog.dismiss();
        } catch (Throwable ignored) {
        }
    }

    private void progress(long done, long total, long startMs) {
        int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
        double seconds = Math.max(1, (System.currentTimeMillis() - startMs) / 1000.0);
        double mbps = done / 1048576.0 / seconds;
        App.post(() -> {
            if (binding != null) binding.confirm.setText(String.format(Locale.getDefault(), "%1$d%% · %2$.1f MB/s", percent, mbps));
        });
    }

    private void download() {
        File apk = Path.cache("update.apk");
        try {
            JSONArray array = info.optJSONArray("parts");
            List<String> parts = new ArrayList<>();
            if (array != null) for (int i = 0; i < array.length(); i++) parts.add(array.optString(i));
            if (parts.isEmpty()) throw new Exception("更新包地址为空");
            long totalSize = info.optLong("size", info.optLong("b64Size"));
            final long total = totalSize > 0 ? totalSize : (long) parts.size() * 2097152L;
            long startMs = System.currentTimeMillis();
            AtomicLong done = new AtomicLong(0);
            List<File> files = new ArrayList<>(Collections.nCopies(parts.size(), null));
            ExecutorService pool = Executors.newFixedThreadPool(PARALLEL);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    files.set(index, downloadPart(parts.get(index), index, done, total, startMs));
                    return null;
                }));
            }
            pool.shutdown();
            for (Future<?> future : futures) future.get();
            if (canceled.get()) return;
            decode(files, apk);
            String sha = info.optString("sha256");
            if (!sha.isEmpty() && !sha.equalsIgnoreCase(sha256(apk))) throw new Exception("更新包校验失败，请重试");
            App.post(() -> {
                dismiss();
                FileUtil.openFile(apk);
            });
        } catch (Throwable e) {
            e.printStackTrace();
            if (!canceled.get()) App.post(() -> {
                Notify.show(e.getMessage() == null ? "更新失败" : e.getMessage());
                dismiss();
            });
        }
    }

    private File downloadPart(String url, int index, AtomicLong done, long total, long startMs) throws Exception {
        File file = Path.cache("update-part" + index + ".b64");
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            long before = done.get();
            try (Response res = OkHttp.newCall(url + "?v=" + info.optInt("versionCode"), "updater").execute();
                 InputStream is = new BufferedInputStream(res.body().byteStream());
                 FileOutputStream os = new FileOutputStream(Path.create(file))) {
                if (!res.isSuccessful()) throw new Exception("下载失败 " + res.code());
                byte[] buffer = new byte[65536];
                int read;
                while ((read = is.read(buffer)) != -1) {
                    if (canceled.get()) throw new Exception("已取消");
                    os.write(buffer, 0, read);
                    progress(done.addAndGet(read), total, startMs);
                }
                return file;
            } catch (Exception e) {
                last = e;
                done.addAndGet(before - done.get());
                if (canceled.get()) throw e;
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    private void decode(List<File> files, File apk) throws Exception {
        List<InputStream> streams = new ArrayList<>();
        for (File file : files) streams.add(new FileInputStream(file));
        boolean b64enc = "base64".equals(info.optString("encoding"));
        try (InputStream seq = new SequenceInputStream(Collections.enumeration(streams));
             InputStream is = b64enc ? new Base64InputStream(seq, android.util.Base64.DEFAULT) : seq;
             FileOutputStream os = new FileOutputStream(Path.create(apk))) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = is.read(buffer)) != -1) os.write(buffer, 0, read);
        } finally {
            for (File file : files) Path.clear(file);
        }
    }

    private String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream is = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = is.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }
}

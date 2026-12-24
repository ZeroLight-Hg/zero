package com.hg.tvmovie;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * v3.21 boss: 账号登录系统, 全部同步收藏/历史/设置/接口.
 * Backend: https://zero-account.pages.dev (contract in
 * ~/workspace/projects/zero-account/README.md).
 *
 * Rules kept here:
 *  - Not logged in: the app works exactly as before.
 *  - Login/register: pull cloud first, merge, upload back.
 *    Favorites/history merge per item (newer wins, union,
 *    deletions travel as tombstones) so an empty side can
 *    never wipe the other. Settings/interface: newer
 *    updatedAt wins.
 *  - 409 version_conflict carries the cloud copy: merge
 *    again and re-upload (max 2 rounds).
 *  - Local changes upload debounced (>=30s), foreground
 *    pulls when stale, manual sync from the account card.
 *    Single background thread, failures stay quiet and
 *    only show in the account card status.
 *  - Token is KeyStore-encrypted at rest; the password is
 *    never stored. 30-day expiry -> status asks to log in
 *    again; logout invalidates server-side at once.
 */
public final class AccountSync {

    private AccountSync() {}

    public interface Listener {
        /** Login state / status text changed (main thread). */
        void onAccountChanged();
        /** Cloud favorites/history merged into local DB. */
        void onDataApplied();
        /** Cloud settings written to prefs; refresh UI. */
        void onSettingsApplied();
        /** Cloud interface won; import it (main thread). */
        void onInterfaceRestored(String url, String home);
    }

    public interface AuthCallback {
        void ok(String username);
        void fail(String message);
    }

    private static final String BASE =
            "https://zero-account.pages.dev";
    private static final String PREF = "zero_account";
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "zero-account");
                t.setDaemon(true);
                return t;
            });

    private static Context app;
    private static Listener listener;
    private static volatile boolean syncing = false;
    private static volatile boolean syncPending = false;
    private static volatile String status = "";
    private static Runnable debounceTask;
    private static Runnable checkTask;
    private static boolean foreground = false;
    // v3.22: never sync while the player page is up --
    // account work must not compete with stream start.
    public static volatile boolean playbackActive = false;

    // ---------------- setup / state ----------------

    public static void init(Context ctx, Listener l) {
        app = ctx.getApplicationContext();
        listener = l;
        if (loggedIn() && tokenExpired()) {
            clearSession();
            status = "登录已过期，请重新登录";
        } else if (loggedIn()) {
            status = lastSyncAt() > 0
                    ? "已同步 " + timeLabel(lastSyncAt())
                    : "已登录，等待同步";
        }
    }

    private static SharedPreferences sp() {
        return app.getSharedPreferences(PREF,
                Context.MODE_PRIVATE);
    }

    public static boolean loggedIn() {
        return app != null
                && !sp().getString("username", "").isEmpty()
                && !token().isEmpty();
    }

    public static String username() {
        return app == null ? ""
                : sp().getString("username", "");
    }

    // v3.40 boss: 账号名称/头像可修改 (内置 8 头像存编号).
    // Cached locally, server is the truth; old comments
    // resolve the current profile server-side.
    public static String displayName() {
        if (app == null) return "";
        String n = sp().getString("displayName", "");
        return n.isEmpty() ? username() : n;
    }

    public static int avatarIdx() {
        if (app == null) return 0;
        int a = sp().getInt("avatar", 0);
        return a < 0 || a > 7 ? 0 : a;
    }

    static String baseUrl() { return BASE; }
    static String bearerToken() { return token(); }

    private static void saveProfile(JSONObject profile) {
        if (profile == null) return;
        sp().edit()
                .putString("displayName",
                        profile.optString("displayName", ""))
                .putInt("avatar", profile.optInt("avatar", 0))
                .apply();
    }

    public interface ProfileCallback {
        void ok(String displayName, int avatar);
        void fail(String message);
    }

    public static void fetchProfile(ProfileCallback cb) {
        if (!loggedIn()) {
            if (cb != null) cb.fail("请先登录");
            return;
        }
        EXEC.execute(() -> {
            try {
                Resp r = http("GET", "/api/profile", null, true);
                if (r.code == 200 && r.json.optBoolean("ok")) {
                    saveProfile(r.json.optJSONObject("profile"));
                    notifyChanged();
                    if (cb != null) MAIN.post(() -> cb.ok(
                            displayName(), avatarIdx()));
                } else if (cb != null) {
                    String m = r.json.optString("message",
                            "资料加载失败");
                    MAIN.post(() -> cb.fail(m));
                }
            } catch (Throwable t) {
                if (cb != null) MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    public static void updateProfile(String name, int avatar,
                                     ProfileCallback cb) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.codePointCount(0, n.length()) > 16) {
            cb.fail("名称需 1–16 个字");
            return;
        }
        // v3.41 boss: 名称违禁词过滤 (server re-checks).
        if (Circle.hasBannedWord(n)) {
            cb.fail(Circle.BANNED_NAME_MSG);
            return;
        }
        if (avatar < 0 || avatar > 7) {
            cb.fail("头像不正确");
            return;
        }
        EXEC.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("displayName", n);
                body.put("avatar", avatar);
                Resp r = http("PUT", "/api/profile", body, true);
                if (r.code == 200 && r.json.optBoolean("ok")) {
                    saveProfile(r.json.optJSONObject("profile"));
                    notifyChanged();
                    MAIN.post(() -> cb.ok(displayName(),
                            avatarIdx()));
                } else {
                    String m = r.json.optString("message",
                            "保存失败，请稍后重试");
                    MAIN.post(() -> cb.fail(m));
                }
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    public static long lastSyncAt() {
        return app == null ? 0 : sp().getLong("lastSyncAt", 0);
    }

    public static boolean syncing() { return syncing; }

    public static String statusText() {
        if (!loggedIn())
            return status.isEmpty()
                    ? "登录后同步收藏 · 历史 · 设置 · 接口"
                    : status;
        if (syncing) return "同步中…";
        return status.isEmpty() ? "已登录" : status;
    }

    private static boolean tokenExpired() {
        long exp = sp().getLong("expiresAt", 0);
        return exp > 0 && System.currentTimeMillis() > exp;
    }

    private static void notifyChanged() {
        Listener l = listener;
        if (l != null) MAIN.post(l::onAccountChanged);
    }

    private static String timeLabel(long t) {
        long now = System.currentTimeMillis();
        SimpleDateFormat f = new SimpleDateFormat(
                now - t < 20 * 3600_000L ? "HH:mm" : "M月d日 HH:mm",
                Locale.CHINA);
        return f.format(new Date(t));
    }

    // ---------------- token at rest ----------------

    private static SecretKey keyStoreKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        String alias = "zero_account_token";
        if (ks.containsAlias(alias))
            return ((KeyStore.SecretKeyEntry)
                    ks.getEntry(alias, null)).getSecretKey();
        KeyGenerator gen = KeyGenerator.getInstance(
                "AES", "AndroidKeyStore");
        gen.init(new android.security.keystore
                .KeyGenParameterSpec.Builder(alias,
                        android.security.keystore.KeyProperties
                                .PURPOSE_ENCRYPT
                        | android.security.keystore.KeyProperties
                                .PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore
                        .KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security
                        .keystore.KeyProperties
                        .ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    private static void saveToken(String token) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, keyStoreKey());
            byte[] iv = c.getIV();
            byte[] enc = c.doFinal(
                    token.getBytes(StandardCharsets.UTF_8));
            String stored = Base64.encodeToString(iv,
                    Base64.NO_WRAP) + "."
                    + Base64.encodeToString(enc, Base64.NO_WRAP);
            sp().edit().putString("tokenEnc", stored)
                    .remove("tokenPlain").apply();
        } catch (Throwable t) {
            // KeyStore unavailable (rare): private prefs only.
            sp().edit().putString("tokenPlain", token)
                    .remove("tokenEnc").apply();
        }
    }

    private static String token() {
        if (app == null) return "";
        String enc = sp().getString("tokenEnc", "");
        if (!enc.isEmpty()) {
            try {
                int dot = enc.indexOf('.');
                byte[] iv = Base64.decode(
                        enc.substring(0, dot), Base64.NO_WRAP);
                byte[] data = Base64.decode(
                        enc.substring(dot + 1), Base64.NO_WRAP);
                Cipher c = Cipher.getInstance(
                        "AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, keyStoreKey(),
                        new GCMParameterSpec(128, iv));
                return new String(c.doFinal(data),
                        StandardCharsets.UTF_8);
            } catch (Throwable t) {
                return "";
            }
        }
        return sp().getString("tokenPlain", "");
    }

    private static void clearSession() {
        sp().edit().remove("username").remove("tokenEnc")
                .remove("tokenPlain").remove("expiresAt")
                .remove("displayName").remove("avatar")
                .remove("baseVersion").apply();
    }

    // ---------------- HTTP ----------------

    private static final class Resp {
        int code;
        JSONObject json;
    }

    private static Resp http(String method, String path,
                             JSONObject body, boolean auth)
            throws Exception {
        HttpURLConnection c = (HttpURLConnection)
                new URL(BASE + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent",
                "Zero/3.21 (Android)");
        c.setRequestProperty("Accept", "application/json");
        if (auth)
            c.setRequestProperty("Authorization",
                    "Bearer " + token());
        if (body != null) {
            byte[] bytes = body.toString()
                    .getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type",
                    "application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(bytes);
            }
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream is = r.code >= 400
                ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(is,
                            StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null)
                    sb.append(line);
            }
        }
        c.disconnect();
        try {
            r.json = sb.length() == 0 ? new JSONObject()
                    : new JSONObject(sb.toString());
        } catch (Throwable t) {
            r.json = new JSONObject();
        }
        return r;
    }

    private static String errCode(Resp r) {
        return r.json == null ? ""
                : r.json.optString("code", "");
    }

    // ---------------- auth ----------------

    public static String validate(String user, String pass) {
        String u = user == null ? "" : user.trim();
        if (u.codePointCount(0, u.length()) < 3
                || u.codePointCount(0, u.length()) > 24)
            return "用户名要 3–24 位";
        if (!u.matches("^[\\p{L}\\p{N}_.\\-]+$"))
            return "用户名只能用中文、字母、数字和 _ . -";
        if (pass == null || pass.length() < 6
                || pass.length() > 128)
            return "密码要 6–128 位";
        return null;
    }

    public static void register(String user, String pass,
                                AuthCallback cb) {
        auth("/api/register", user, pass, true, cb);
    }

    public static void login(String user, String pass,
                             AuthCallback cb) {
        auth("/api/login", user, pass, false, cb);
    }

    private static void auth(String path, String user,
                             String pass, boolean isRegister,
                             AuthCallback cb) {
        String bad = validate(user, pass);
        if (bad != null) { cb.fail(bad); return; }
        // v3.41 boss: 注册用户名违禁词过滤 (it becomes the
        // default display name); login of existing accounts
        // is never blocked by this.
        if (isRegister && Circle.hasBannedWord(user)) {
            cb.fail(Circle.BANNED_NAME_MSG);
            return;
        }
        EXEC.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("username", user.trim());
                body.put("password", pass);
                Resp r = http("POST", path, body, false);
                if ((r.code == 200 || r.code == 201)
                        && r.json.optBoolean("ok")) {
                    String name = r.json.optString(
                            "username", user.trim());
                    sp().edit().putString("username", name)
                            .putLong("expiresAt",
                                    r.json.optLong("expiresAt"))
                            .putLong("baseVersion", -1)
                            .apply();
                    saveToken(r.json.optString("token", ""));
                    saveProfile(r.json.optJSONObject(
                            "profile"));
                    status = "已登录，正在同步…";
                    notifyChanged();
                    MAIN.post(() -> cb.ok(name));
                    syncNow(false, null);
                    return;
                }
                String msg;
                String code = errCode(r);
                if ("username_taken".equals(code))
                    msg = "这个用户名已被注册，换一个试试";
                else if ("name_taken".equals(code))
                    // v3.41 boss: 名称唯一, 同名不行.
                    msg = "名称已被使用，换一个";
                else if ("banned_name".equals(code))
                    msg = Circle.BANNED_NAME_MSG;
                else if ("locked".equals(code))
                    msg = "连续输错太多次，15 分钟后再试";
                else if (r.code == 429)
                    msg = "操作太频繁，稍后再试";
                else if (r.code == 401)
                    msg = "用户名或密码不对";
                else if (r.code == 400)
                    msg = "用户名 3–24 位（可中文），密码 6–128 位";
                else
                    msg = (isRegister ? "注册" : "登录")
                            + "失败，请稍后重试";
                MAIN.post(() -> cb.fail(msg));
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    public static void logout() {
        String tk = token();
        clearSession();
        status = "";
        notifyChanged();
        if (!tk.isEmpty()) EXEC.execute(() -> {
            try {
                // token() is cleared; send the captured one
                HttpURLConnection c = (HttpURLConnection)
                        new URL(BASE + "/api/logout")
                                .openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent",
                        "Zero/3.21 (Android)");
                c.setRequestProperty("Authorization",
                        "Bearer " + tk);
                c.getResponseCode();
                c.disconnect();
            } catch (Throwable ignored) {}
        });
    }

    public static void deleteAccount(String pass,
                                     AuthCallback cb) {
        if (pass == null || pass.isEmpty()) {
            cb.fail("请输入密码确认注销");
            return;
        }
        EXEC.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("password", pass);
                Resp r = http("DELETE", "/api/account",
                        body, true);
                if (r.code == 200
                        && r.json.optBoolean("ok")) {
                    clearSession();
                    sp().edit().remove("lastKeysFav")
                            .remove("lastKeysHist")
                            .remove("tombFav")
                            .remove("tombHist").apply();
                    status = "";
                    notifyChanged();
                    MAIN.post(() -> cb.ok(""));
                } else if (r.code == 401) {
                    MAIN.post(() -> cb.fail(
                            "密码不对，账号未注销"));
                } else {
                    MAIN.post(() -> cb.fail(
                            "注销失败，请稍后重试"));
                }
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    // ---------------- local snapshots ----------------

    private static JSONArray localFavorites() {
        JSONArray arr = new JSONArray();
        try {
            for (Keep k : Keep.getVod()) {
                JSONObject o = new JSONObject();
                o.put("key", k.getKey());
                o.put("siteName", k.getSiteName());
                o.put("name", k.getVodName());
                o.put("pic", k.getVodPic());
                o.put("createTime", k.getCreateTime());
                o.put("type", k.getType());
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    private static JSONArray localHistory() {
        JSONArray arr = new JSONArray();
        try {
            for (History h : History.get()) {
                JSONObject o = new JSONObject();
                o.put("key", h.getKey());
                o.put("name", h.getVodName());
                o.put("pic", h.getVodPic());
                o.put("flag", h.getVodFlag());
                o.put("remarks", h.getVodRemarks());
                o.put("episodeUrl", h.getEpisodeUrl());
                o.put("position", h.getPosition());
                o.put("duration", h.getDuration());
                o.put("opening", h.getOpening());
                o.put("ending", h.getEnding());
                o.put("createTime", h.getCreateTime());
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    private static final String[] SETTING_PREFS =
            {"phone", "tvmovie", "hg_phone"};
    private static final Set<String> SETTING_KEYS =
            new HashSet<>(java.util.Arrays.asList(
                    // phone
                    "danmu_show", "danmu_auto_load",
                    "danmu_ambient", "auto_source_switch",
                    "speed_memory", "default_speed",
                    "last_speed", "poster_theme",
                    "glass_alpha", "glass_blur", "theme_idx",
                    "notify_update", "notify_follow",
                    "ach_toast", "poster_cache_mb",
                    // v3.32 boss: 观影成就跟随账号. Counters
                    // in "phone" prefs (ach_night bool,
                    // ach_day/ach_day_eps day pair,
                    // ach_day_best/ach_danmu_eps ints,
                    // ach_bigfile bool, ach_fest_titles +
                    // ach_lit_seen string sets) plus the
                    // real-watch ledger the other badges
                    // derive from (done/streak/total/maxEp/
                    // plays), so reinstall/new phone login
                    // restores badges, not just counters.
                    "ach_night", "ach_day", "ach_day_eps",
                    "ach_day_best", "ach_danmu_eps",
                    "ach_bigfile", "ach_fest_titles",
                    "ach_lit_seen", "real_total_ms",
                    "real_watch_v318",
                    "ep_card_style", "recent_search",
                    "danmu_size", "danmu_alpha",
                    "danmu_speed", "danmu_area",
                    "danmu_color", "danmu_density",
                    "skip_intro_outro",
                    // tvmovie
                    "opacity", "bgTheme",
                    // hg_phone
                    "resize_mode"));

    private static final String[] SYNC_PREFIXES =
            {"offset|", "ach_ep_done|", "plays|",
             "real_done|", "real_ep_half|",
             "real_title_ms|", "real_day_ms|",
             "real_cov|", "real_cycle_cov|"};

    private static boolean isSyncKey(String k) {
        if (SETTING_KEYS.contains(k)) return true;
        for (String pre : SYNC_PREFIXES)
            if (k.startsWith(pre)) return true;
        return false;
    }

    /** Achievement/ledger keys merge monotonically
     *  (max / OR / union), never newer-wins: a device
     *  with newer settings but fewer achievements must
     *  not wipe badges earned elsewhere. */
    private static boolean isAchKey(String k) {
        return k.startsWith("ach_") && !"ach_toast".equals(k)
                || k.startsWith("real_")
                || k.startsWith("plays|");
    }

    private static JSONObject mergeAchItem(String k,
            JSONObject a, JSONObject b) {
        if (a == null) return b;
        if (b == null) return a;
        try {
            String t = a.optString("t");
            JSONObject o = new JSONObject();
            o.put("t", t);
            switch (t) {
                case "b":
                    o.put("v", a.optBoolean("v")
                            || b.optBoolean("v"));
                    break;
                case "i":
                    o.put("v", Math.max(a.optInt("v"),
                            b.optInt("v")));
                    break;
                case "l":
                    o.put("v", Math.max(a.optLong("v"),
                            b.optLong("v")));
                    break;
                case "ss": {
                    java.util.TreeSet<String> set =
                            new java.util.TreeSet<>();
                    for (JSONObject src : new JSONObject[]{a, b}) {
                        JSONArray arr = src.optJSONArray("v");
                        if (arr != null)
                            for (int i = 0; i < arr.length(); i++)
                                set.add(arr.optString(i));
                    }
                    o.put("v", new JSONArray(set));
                    break;
                }
                case "s": {
                    // real_cov intervals: union of parts;
                    // ach_day handled by caller pairing.
                    java.util.TreeSet<String> set =
                            new java.util.TreeSet<>();
                    for (JSONObject src : new JSONObject[]{a, b}) {
                        String v = src.optString("v");
                        if (!v.isEmpty())
                            for (String part : v.split(","))
                                if (!part.isEmpty())
                                    set.add(part);
                    }
                    o.put("v", String.join(",", set));
                    break;
                }
                default:
                    return a;
            }
            return o;
        } catch (Throwable ignored) { return a; }
    }

    /** Merged achievement/ledger items from two settings
     *  values roots (phone pref only). ach_day/ach_day_eps
     *  move as a pair from the later date. */
    private static JSONObject mergedAchItems(
            JSONObject localRoot, JSONObject cloudRoot) {
        JSONObject out = new JSONObject();
        try {
            JSONObject lp = localRoot == null ? null
                    : localRoot.optJSONObject("phone");
            JSONObject cp = cloudRoot == null ? null
                    : cloudRoot.optJSONObject("phone");
            java.util.Set<String> keys =
                    new java.util.HashSet<>();
            if (lp != null) {
                Iterator<String> it = lp.keys();
                while (it.hasNext()) keys.add(it.next());
            }
            if (cp != null) {
                Iterator<String> it = cp.keys();
                while (it.hasNext()) keys.add(it.next());
            }
            for (String k : keys) {
                if (!isAchKey(k) || "ach_day".equals(k)
                        || "ach_day_eps".equals(k)) continue;
                JSONObject m = mergeAchItem(k,
                        lp == null ? null : lp.optJSONObject(k),
                        cp == null ? null : cp.optJSONObject(k));
                if (m != null) out.put(k, m);
            }
            JSONObject lDay = lp == null ? null
                    : lp.optJSONObject("ach_day");
            JSONObject cDay = cp == null ? null
                    : cp.optJSONObject("ach_day");
            String ld = lDay == null ? "" : lDay.optString("v");
            String cd = cDay == null ? "" : cDay.optString("v");
            if (!ld.isEmpty() || !cd.isEmpty()) {
                boolean cloudLater = cd.compareTo(ld) > 0;
                JSONObject day = cloudLater ? cDay : lDay;
                if (day != null) out.put("ach_day", day);
                JSONObject lEps = lp == null ? null
                        : lp.optJSONObject("ach_day_eps");
                JSONObject cEps = cp == null ? null
                        : cp.optJSONObject("ach_day_eps");
                JSONObject eps;
                if (ld.equals(cd))
                    eps = mergeAchItem("ach_day_eps", lEps, cEps);
                else
                    eps = cloudLater ? cEps : lEps;
                if (eps != null) out.put("ach_day_eps", eps);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void applyAchItems(JSONObject items) {
        if (items == null || items.length() == 0) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("phone", items);
            applySettings(wrap);
        } catch (Throwable ignored) {}
    }

    private static void injectAchItems(JSONObject values,
            JSONObject items) {
        try {
            if (values == null || items == null) return;
            JSONObject phone = values.optJSONObject("phone");
            if (phone == null) {
                phone = new JSONObject();
                values.put("phone", phone);
            }
            Iterator<String> it = items.keys();
            while (it.hasNext()) {
                String k = it.next();
                phone.put(k, items.optJSONObject(k));
            }
        } catch (Throwable ignored) {}
    }

    private static JSONObject localSettings() {
        JSONObject root = new JSONObject();
        try {
            for (String pref : SETTING_PREFS) {
                JSONObject one = new JSONObject();
                Map<String, ?> all = app
                        .getSharedPreferences(pref,
                                Context.MODE_PRIVATE)
                        .getAll();
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    String k = e.getKey();
                    if (!isSyncKey(k)) continue;
                    Object v = e.getValue();
                    JSONObject item = new JSONObject();
                    if (v instanceof Boolean) {
                        item.put("t", "b");
                        item.put("v", v);
                    } else if (v instanceof Integer) {
                        item.put("t", "i");
                        item.put("v", v);
                    } else if (v instanceof Long) {
                        item.put("t", "l");
                        item.put("v", v);
                    } else if (v instanceof Float) {
                        item.put("t", "f");
                        item.put("v", ((Float) v).doubleValue());
                    } else if (v instanceof String) {
                        item.put("t", "s");
                        item.put("v", v);
                    } else if (v instanceof Set) {
                        // ach_fest_titles / ach_lit_seen
                        java.util.TreeSet<String> set =
                                new java.util.TreeSet<>();
                        for (Object o : (Set<?>) v)
                            if (o != null)
                                set.add(String.valueOf(o));
                        item.put("t", "ss");
                        item.put("v", new JSONArray(set));
                    } else continue;
                    one.put(k, item);
                }
                root.put(pref, one);
            }
        } catch (Throwable ignored) {}
        return root;
    }

    private static void applySettings(JSONObject root) {
        if (root == null) return;
        try {
            for (String pref : SETTING_PREFS) {
                JSONObject one = root.optJSONObject(pref);
                if (one == null) continue;
                SharedPreferences.Editor ed = app
                        .getSharedPreferences(pref,
                                Context.MODE_PRIVATE).edit();
                Iterator<String> it = one.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (!isSyncKey(k)) continue;
                    JSONObject item = one.optJSONObject(k);
                    if (item == null) continue;
                    String t = item.optString("t");
                    switch (t) {
                        case "b":
                            ed.putBoolean(k,
                                    item.optBoolean("v"));
                            break;
                        case "i":
                            ed.putInt(k, item.optInt("v"));
                            break;
                        case "l":
                            ed.putLong(k, item.optLong("v"));
                            break;
                        case "f":
                            ed.putFloat(k, (float)
                                    item.optDouble("v"));
                            break;
                        case "s":
                            ed.putString(k,
                                    item.optString("v"));
                            break;
                        case "ss": {
                            java.util.HashSet<String> set =
                                    new java.util.HashSet<>();
                            JSONArray arr =
                                    item.optJSONArray("v");
                            if (arr != null)
                                for (int i = 0;
                                        i < arr.length(); i++)
                                    set.add(arr.optString(i));
                            ed.putStringSet(k, set);
                            break;
                        }
                    }
                }
                ed.apply();
            }
        } catch (Throwable ignored) {}
    }

    private static JSONObject localInterface() {
        JSONObject o = new JSONObject();
        try {
            String url = Gateway.configUrl();
            if (url == null || url.isEmpty()) {
                ConfigBackup.Saved s =
                        ConfigBackup.loadPrefs(app);
                url = s == null ? "" : s.url;
            }
            String home = "";
            try {
                com.fongmi.android.tv.bean.Site h =
                        Gateway.homeSite();
                if (h != null) home = h.getKey();
            } catch (Throwable ignored) {}
            if (home.isEmpty()) {
                ConfigBackup.Saved s =
                        ConfigBackup.loadPrefs(app);
                if (s != null) home = s.home;
            }
            o.put("url", url == null ? "" : url);
            o.put("home", home == null ? "" : home);
            JSONArray deleted = new JSONArray();
            String raw = app.getSharedPreferences("phone",
                    Context.MODE_PRIVATE).getString(
                    "deleted_sites_" + Integer.toHexString(
                            (url == null ? "" : url)
                                    .hashCode()), "");
            if (raw != null && !raw.isEmpty())
                for (String k : raw.split("\u0001"))
                    if (!k.isEmpty()) deleted.put(k);
            o.put("deletedSites", deleted);
        } catch (Throwable ignored) {}
        return o;
    }

    // ---------------- merge helpers ----------------

    private static Map<String, JSONObject> byKey(
            JSONArray arr) {
        Map<String, JSONObject> map = new HashMap<>();
        if (arr != null)
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("key");
                if (!k.isEmpty()) map.put(k, o);
            }
        return map;
    }

    private static Map<String, Long> tombMap(JSONArray arr) {
        Map<String, Long> map = new HashMap<>();
        if (arr != null)
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("key");
                long t = o.optLong("t");
                if (!k.isEmpty())
                    map.put(k, Math.max(t,
                            map.containsKey(k)
                                    ? map.get(k) : 0));
            }
        return map;
    }

    private static JSONArray tombArray(
            Map<String, Long> map) {
        JSONArray arr = new JSONArray();
        long cutoff = System.currentTimeMillis()
                - 180L * 24 * 3600_000L;
        List<Map.Entry<String, Long>> list =
                new ArrayList<>(map.entrySet());
        list.sort((a, b) -> Long.compare(
                b.getValue(), a.getValue()));
        int n = 0;
        for (Map.Entry<String, Long> e : list) {
            if (e.getValue() < cutoff || n >= 500) break;
            try {
                JSONObject o = new JSONObject();
                o.put("key", e.getKey());
                o.put("t", e.getValue());
                arr.put(o);
                n++;
            } catch (Throwable ignored) {}
        }
        return arr;
    }

    /** Union merge; newer createTime wins (history ties:
     *  larger position); tombstoned items drop out. */
    private static JSONArray mergeItems(JSONArray local,
            JSONArray cloud, Map<String, Long> tombs,
            boolean history) {
        Map<String, JSONObject> map = byKey(cloud);
        for (Map.Entry<String, JSONObject> e
                : byKey(local).entrySet()) {
            JSONObject cur = map.get(e.getKey());
            if (cur == null) {
                map.put(e.getKey(), e.getValue());
                continue;
            }
            long lt = e.getValue().optLong("createTime");
            long ct = cur.optLong("createTime");
            boolean localWins = lt > ct || (history
                    && lt == ct
                    && e.getValue().optLong("position")
                            > cur.optLong("position"));
            if (localWins) map.put(e.getKey(), e.getValue());
        }
        List<JSONObject> items =
                new ArrayList<>(map.values());
        items.removeIf(o -> {
            Long t = tombs.get(o.optString("key"));
            return t != null
                    && t >= o.optLong("createTime");
        });
        items.sort((a, b) -> Long.compare(
                b.optLong("createTime"),
                a.optLong("createTime")));
        int cap = history ? 300 : 1000;
        while (items.size() > cap)
            items.remove(items.size() - 1);
        JSONArray out = new JSONArray();
        for (JSONObject o : items) out.put(o);
        return out;
    }

    private static Set<String> keySet(JSONArray arr) {
        return byKey(arr).keySet();
    }

    private static JSONArray blockItems(JSONObject block) {
        if (block == null) return new JSONArray();
        JSONArray items = block.optJSONArray("items");
        return items == null ? new JSONArray() : items;
    }

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(
                            StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d)
                sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(s.hashCode());
        }
    }


    /** Canonical JSON (sorted keys) so hashes/equality do
     *  not depend on JSONObject key order. */
    private static String canonical(Object o) {
        StringBuilder sb = new StringBuilder();
        canonicalInto(o, sb);
        return sb.toString();
    }

    private static void canonicalInto(Object o,
                                      StringBuilder sb) {
        if (o == null || o == JSONObject.NULL) {
            sb.append("null");
        } else if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            List<String> keys = new ArrayList<>();
            Iterator<String> it = j.keys();
            while (it.hasNext()) keys.add(it.next());
            java.util.Collections.sort(keys);
            sb.append('{');
            boolean first = true;
            for (String k : keys) {
                if (!first) sb.append(',');
                first = false;
                sb.append(JSONObject.quote(k)).append(':');
                canonicalInto(j.opt(k), sb);
            }
            sb.append('}');
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            sb.append('[');
            for (int i = 0; i < a.length(); i++) {
                if (i > 0) sb.append(',');
                canonicalInto(a.opt(i), sb);
            }
            sb.append(']');
        } else if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            if (d == Math.rint(d)
                    && Math.abs(d) < 9.0e15)
                sb.append((long) d);
            else sb.append(d);
        } else if (o instanceof Boolean) {
            sb.append(o);
        } else {
            sb.append(JSONObject.quote(String.valueOf(o)));
        }
    }

    private static long prefsMtime(String pref) {
        try {
            File f = new File(app.getFilesDir().getParent(),
                    "shared_prefs/" + pref + ".xml");
            return f.exists() ? f.lastModified() : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------- sync core ----------------

    public static void syncNow(boolean manual,
            java.util.function.Consumer<String> done) {
        if (app == null || !loggedIn()) {
            if (done != null)
                MAIN.post(() -> done.accept("未登录"));
            return;
        }
        if (tokenExpired()) {
            clearSession();
            status = "登录已过期，请重新登录";
            notifyChanged();
            if (done != null)
                MAIN.post(() -> done.accept(status));
            return;
        }
        if (playbackActive && !manual) {
            syncPending = true;
            return;
        }
        if (syncing) {
            syncPending = true;
            if (done != null)
                MAIN.post(() -> done.accept("同步中…"));
            return;
        }
        syncing = true;
        notifyChanged();
        EXEC.execute(() -> {
            String result;
            try {
                result = syncOnce();
            } catch (Throwable t) {
                result = "同步失败，稍后自动重试";
                status = result;
            }
            syncing = false;
            notifyChanged();
            if (done != null) {
                String r = result;
                MAIN.post(() -> done.accept(r));
            }
            if (syncPending) {
                syncPending = false;
                syncNow(false, null);
            }
        });
    }

    private static Resp httpRetry(String method, String path,
                                  JSONObject body)
            throws Exception {
        Exception last = null;
        for (int i = 0; i < 3; i++) {
            try {
                return http(method, path, body, true);
            } catch (Exception e) {
                last = e;
                Thread.sleep(800L * (i + 1));
            }
        }
        throw last;
    }

    private static String syncOnce() throws Exception {
        Resp get = httpRetry("GET", "/api/sync", null);
        if (get.code == 401) {
            clearSession();
            status = "登录已过期，请重新登录";
            notifyChanged();
            return status;
        }
        if (get.code != 200 || !get.json.optBoolean("ok")) {
            status = "同步失败，稍后自动重试";
            return status;
        }
        JSONObject cloud = get.json.optJSONObject("data");
        if (cloud == null) cloud = new JSONObject();
        long cloudVersion = get.json.optLong("version");

        for (int round = 0; round < 3; round++) {
            JSONObject merged = mergeAll(cloud);
            if (canonical(merged).equals(canonical(cloud))) {
                finishSync(cloudVersion, merged);
                status = "已同步 " + timeLabel(lastSyncAt());
                return status;
            }
            JSONObject body = new JSONObject();
            body.put("baseVersion", cloudVersion);
            body.put("updatedAt",
                    System.currentTimeMillis());
            body.put("data", merged);
            Resp put = httpRetry("PUT", "/api/sync", body);
            if (put.code == 200
                    && put.json.optBoolean("ok")) {
                finishSync(put.json.optLong("version"),
                        merged);
                status = "已同步 " + timeLabel(lastSyncAt());
                return status;
            }
            if (put.code == 401) {
                clearSession();
                status = "登录已过期，请重新登录";
                notifyChanged();
                return status;
            }
            if (put.code == 409) {
                JSONObject c = put.json.optJSONObject("data");
                if (c != null) cloud = c;
                cloudVersion = put.json.optLong("version",
                        cloudVersion);
                continue; // merge with fresh cloud, re-upload
            }
            status = "同步失败，稍后自动重试";
            return status;
        }
        status = "同步失败，稍后自动重试";
        return status;
    }

    /** Merge cloud into local, apply winners locally,
     *  return the four-block data to upload. */
    private static JSONObject mergeAll(JSONObject cloud)
            throws Exception {
        long now = System.currentTimeMillis();
        SharedPreferences sp = sp();

        // ----- favorites / history -----
        JSONArray localFav = localFavorites();
        JSONArray localHist = localHistory();
        JSONObject cloudFav = cloud.optJSONObject("favorites");
        JSONObject cloudHist = cloud.optJSONObject("history");

        Map<String, Long> tombFav = tombMap(parseArr(
                sp.getString("tombFav", "")));
        Map<String, Long> tombHist = tombMap(parseArr(
                sp.getString("tombHist", "")));
        if (cloudFav != null)
            for (Map.Entry<String, Long> e : tombMap(
                    cloudFav.optJSONArray("deleted"))
                    .entrySet())
                tombFav.put(e.getKey(), Math.max(
                        e.getValue(),
                        tombFav.containsKey(e.getKey())
                                ? tombFav.get(e.getKey()) : 0));
        if (cloudHist != null)
            for (Map.Entry<String, Long> e : tombMap(
                    cloudHist.optJSONArray("deleted"))
                    .entrySet())
                tombHist.put(e.getKey(), Math.max(
                        e.getValue(),
                        tombHist.containsKey(e.getKey())
                                ? tombHist.get(e.getKey()) : 0));
        // deletions since last sync (few at a time only,
        // so history pruning can never mass-delete cloud)
        detectDeletions(sp.getString("lastKeysFav", ""),
                keySet(localFav), tombFav, now);
        detectDeletions(sp.getString("lastKeysHist", ""),
                keySet(localHist), tombHist, now);

        JSONArray mergedFav = mergeItems(localFav,
                blockItems(cloudFav), tombFav, false);
        JSONArray mergedHist = mergeItems(localHist,
                blockItems(cloudHist), tombHist, true);
        boolean dataChanged =
                applyMerged(mergedFav, localFav, false,
                        tombFav)
                | applyMerged(mergedHist, localHist, true,
                        tombHist);
        if (dataChanged && listener != null)
            MAIN.post(listener::onDataApplied);

        // ----- settings -----
        JSONObject localSet = localSettings();
        String localSetHash = hash(canonical(localSet));
        long localSetAt = sp.getLong("settingsUpdatedAt", 0);
        String knownSetHash = sp.getString("settingsHash", "");
        if (!localSetHash.equals(knownSetHash)) {
            // changed since last sync (or first sight: use
            // prefs mtime as the honest-ish change time)
            localSetAt = knownSetHash.isEmpty()
                    ? Math.max(prefsMtime("phone"),
                            prefsMtime("tvmovie"))
                    : now;
        }
        JSONObject cloudSet = cloud.optJSONObject("settings");
        long cloudSetAt = cloudSet == null ? 0
                : cloudSet.optLong("updatedAt");
        JSONObject finalSet;
        long finalSetAt;
        // v3.32: achievements/ledger merge max/union
        // across both sides regardless of which settings
        // copy is newer, then overlay onto the winner
        // and apply locally (reinstall restore + no
        // badge downgrade from another device).
        JSONObject achMerged = mergedAchItems(localSet,
                cloudSet == null ? null
                        : cloudSet.optJSONObject("values"));
        if (cloudSet != null && cloudSetAt > localSetAt
                && cloudSet.optJSONObject("values") != null) {
            applySettings(cloudSet.optJSONObject("values"));
            finalSet = new JSONObject(cloudSet.toString());
            finalSetAt = cloudSetAt;
            if (listener != null)
                MAIN.post(listener::onSettingsApplied);
        } else {
            finalSet = new JSONObject();
            finalSet.put("updatedAt",
                    Math.max(localSetAt, cloudSetAt));
            finalSet.put("values", localSet);
            finalSetAt = Math.max(localSetAt, cloudSetAt);
        }
        injectAchItems(finalSet.optJSONObject("values"),
                achMerged);
        applyAchItems(achMerged);

        // ----- interface -----
        JSONObject localIface = localInterface();
        String localIfaceHash = hash(canonical(localIface));
        long localIfaceAt = sp.getLong("interfaceUpdatedAt", 0);
        String knownIfaceHash =
                sp.getString("interfaceHash", "");
        if (!localIfaceHash.equals(knownIfaceHash)) {
            ConfigBackup.Saved s =
                    ConfigBackup.loadPrefs(app);
            localIfaceAt = knownIfaceHash.isEmpty()
                    ? (s == null ? 0 : s.time) : now;
        }
        JSONObject cloudIface =
                cloud.optJSONObject("interface");
        long cloudIfaceAt = cloudIface == null ? 0
                : cloudIface.optLong("updatedAt");
        String localUrl = localIface.optString("url");
        String cloudUrl = cloudIface == null ? ""
                : cloudIface.optString("url");
        JSONObject finalIface;
        long finalIfaceAt;
        // v3.22 isolation: a working local interface
        // (address + loaded sites) is NEVER replaced by
        // the cloud copy. Cloud restore only fills an
        // empty/broken local interface (reinstall).
        boolean localIfaceWorks = !localUrl.isEmpty()
                && Gateway.hasSites();
        boolean cloudIfaceWins = !cloudUrl.isEmpty()
                && !localIfaceWorks
                && (localUrl.isEmpty()
                        || cloudIfaceAt > localIfaceAt);
        if (cloudIfaceWins) {
            finalIface = cloudIface;
            finalIfaceAt = cloudIfaceAt;
            if (!cloudUrl.equals(localUrl)) {
                applyCloudInterface(cloudIface);
            } else {
                // same address: still honour home/deleted
                applyCloudInterfaceMeta(cloudIface);
            }
        } else {
            finalIface = new JSONObject(localIface.toString());
            finalIface.put("updatedAt",
                    Math.max(localIfaceAt, cloudIfaceAt));
            finalIfaceAt = Math.max(localIfaceAt, cloudIfaceAt);
        }

        // remember for next round / finishSync
        pendingFav = mergedFav;
        pendingHist = mergedHist;
        pendingTombFav = tombFav;
        pendingTombHist = tombHist;
        pendingSetHash = hash(canonical(finalSet
                .optJSONObject("values")));
        pendingSetAt = finalSetAt;
        pendingIfaceHash = hash(canonical(new JSONObject(stripUpdatedAt(finalIface))));
        pendingIfaceAt = finalIfaceAt;

        JSONObject data = new JSONObject();
        JSONObject favBlock = new JSONObject();
        favBlock.put("items", mergedFav);
        favBlock.put("deleted", tombArray(tombFav));
        data.put("favorites", favBlock);
        JSONObject histBlock = new JSONObject();
        histBlock.put("items", mergedHist);
        histBlock.put("deleted", tombArray(tombHist));
        data.put("history", histBlock);
        data.put("settings", finalSet);
        data.put("interface", finalIface);
        return data;
    }

    private static JSONArray pendingFav, pendingHist;
    private static Map<String, Long> pendingTombFav,
            pendingTombHist;
    private static String pendingSetHash = "",
            pendingIfaceHash = "";
    private static long pendingSetAt, pendingIfaceAt;

    private static String stripUpdatedAt(JSONObject o) {
        try {
            JSONObject c = new JSONObject(o.toString());
            c.remove("updatedAt");
            return c.toString();
        } catch (Throwable t) {
            return o.toString();
        }
    }

    private static JSONArray parseArr(String raw) {
        try {
            return raw == null || raw.isEmpty()
                    ? new JSONArray() : new JSONArray(raw);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private static void detectDeletions(String lastKeysJson,
            Set<String> current, Map<String, Long> tombs,
            long now) {
        JSONArray last = parseArr(lastKeysJson);
        if (last.length() == 0) return;
        List<String> gone = new ArrayList<>();
        for (int i = 0; i < last.length(); i++) {
            String k = last.optString(i);
            if (!k.isEmpty() && !current.contains(k))
                gone.add(k);
        }
        if (gone.isEmpty() || gone.size() > 10) return;
        for (String k : gone)
            if (!tombs.containsKey(k)) tombs.put(k, now);
    }

    /** Upsert merged items into the base DB; delete only
     *  tombstoned local rows. Returns true if changed. */
    private static boolean applyMerged(JSONArray merged,
            JSONArray local, boolean history,
            Map<String, Long> tombs) {
        Map<String, JSONObject> localMap = byKey(local);
        Set<String> mergedKeys = keySet(merged);
        boolean changed = false;
        try {
            for (int i = 0; i < merged.length(); i++) {
                JSONObject o = merged.optJSONObject(i);
                if (o == null) continue;
                JSONObject cur = localMap.get(
                        o.optString("key"));
                if (cur != null && canonical(cur)
                        .equals(canonical(o)))
                    continue;
                if (history) {
                    History h = new History();
                    h.setKey(o.optString("key"));
                    // History.get() filters by config id;
                    // without cid the restored row is
                    // invisible (same trap as restoreJson).
                    try {
                        h.cid(com.fongmi.android.tv.api
                                .config.VodConfig.getCid());
                    } catch (Throwable ignored) {}
                    h.setVodName(o.optString("name"));
                    h.setVodPic(o.optString("pic"));
                    h.setVodFlag(o.optString("flag"));
                    h.setVodRemarks(o.optString("remarks"));
                    h.setEpisodeUrl(
                            o.optString("episodeUrl"));
                    h.setPosition(o.optLong("position"));
                    h.setDuration(o.optLong("duration"));
                    h.setOpening(o.optLong("opening"));
                    h.setEnding(o.optLong("ending"));
                    h.setCreateTime(o.optLong("createTime"));
                    h.save();
                } else {
                    Keep k = new Keep();
                    k.setKey(o.optString("key"));
                    try {
                        k.setCid(com.fongmi.android.tv.api
                                .config.VodConfig.getCid());
                    } catch (Throwable ignored) {}
                    k.setSiteName(o.optString("siteName"));
                    k.setVodName(o.optString("name"));
                    k.setVodPic(o.optString("pic"));
                    k.setCreateTime(o.optLong("createTime"));
                    k.setType(o.optInt("type"));
                    k.save();
                }
                changed = true;
            }
            for (String k : localMap.keySet()) {
                if (mergedKeys.contains(k)) continue;
                // v3.22: delete ONLY tombstoned rows. Rows
                // missing from merged because of the
                // 300/1000 cap must stay on the device.
                if (tombs == null || !tombs.containsKey(k))
                    continue;
                if (history) {
                    History h = History.find(k);
                    if (h != null) h.delete();
                } else {
                    Keep keep = Keep.find(k);
                    if (keep != null) keep.delete();
                }
                changed = true;
            }
        } catch (Throwable ignored) {}
        return changed;
    }

    private static void applyCloudInterfaceMeta(
            JSONObject cloudIface) {
        try {
            String url = cloudIface.optString("url");
            String home = cloudIface.optString("home");
            JSONArray deleted =
                    cloudIface.optJSONArray("deletedSites");
            // v3.22: union with local deleted sites,
            // never replace (cloud copy may be stale).
            java.util.LinkedHashSet<String> set =
                    new java.util.LinkedHashSet<>();
            String rawLocal = app.getSharedPreferences(
                    "phone", Context.MODE_PRIVATE)
                    .getString("deleted_sites_"
                            + Integer.toHexString(
                                    url.hashCode()), "");
            if (rawLocal != null)
                for (String k : rawLocal.split("\u0001"))
                    if (!k.isEmpty()) set.add(k);
            if (deleted != null)
                for (int i = 0; i < deleted.length(); i++) {
                    String k = deleted.optString(i);
                    if (!k.isEmpty()) set.add(k);
                }
            List<String> list = new ArrayList<>(set);
            app.getSharedPreferences("phone",
                    Context.MODE_PRIVATE).edit().putString(
                    "deleted_sites_" + Integer.toHexString(
                            url.hashCode()),
                    String.join("\u0001", list)).apply();
            Gateway.setDeletedSiteKeys(list);
            // v3.22: only fill home when local has none;
            // never move a working home site by sync.
            if (!home.isEmpty()
                    && Gateway.homeSite() == null)
                Gateway.setHomeByKey(home);
            ConfigBackup.savePrefs(app, url, home);
            ConfigBackup.saveAsync(app, url, home);
        } catch (Throwable ignored) {}
    }

    private static void applyCloudInterface(
            JSONObject cloudIface) {
        String url = cloudIface.optString("url");
        String home = cloudIface.optString("home");
        applyCloudInterfaceMeta(cloudIface);
        if (listener != null)
            MAIN.post(() -> listener
                    .onInterfaceRestored(url, home));
    }

    private static void finishSync(long version,
                                   JSONObject merged) {
        SharedPreferences.Editor ed = sp().edit();
        ed.putLong("baseVersion", version);
        ed.putLong("lastSyncAt", System.currentTimeMillis());
        if (pendingFav != null) {
            JSONArray keys = new JSONArray();
            for (String k : keySet(pendingFav)) keys.put(k);
            ed.putString("lastKeysFav", keys.toString());
            ed.putString("tombFav",
                    tombArray(pendingTombFav).toString());
        }
        if (pendingHist != null) {
            JSONArray keys = new JSONArray();
            for (String k : keySet(pendingHist)) keys.put(k);
            ed.putString("lastKeysHist", keys.toString());
            ed.putString("tombHist",
                    tombArray(pendingTombHist).toString());
        }
        ed.putString("settingsHash", pendingSetHash);
        ed.putLong("settingsUpdatedAt", pendingSetAt);
        ed.putString("interfaceHash", pendingIfaceHash);
        ed.putLong("interfaceUpdatedAt", pendingIfaceAt);
        ed.putString("fingerprint", fingerprint());
        ed.apply();
    }

    // ---------------- change watching ----------------

    private static String fingerprint() {
        try {
            StringBuilder sb = new StringBuilder();
            for (Keep k : Keep.getVod())
                sb.append(k.getKey()).append(':')
                        .append(k.getCreateTime()).append(';');
            sb.append('|');
            for (History h : History.get())
                sb.append(h.getKey()).append(':')
                        .append(h.getCreateTime()).append(':')
                        .append(h.getPosition()).append(';');
            sb.append('|').append(canonical(localSettings()));
            sb.append('|').append(canonical(localInterface()));
            return hash(sb.toString());
        } catch (Throwable t) {
            return "";
        }
    }

    /** Foreground: pull if stale + watch for changes. */
    public static void onForeground() {
        if (app == null) return;
        foreground = true;
        if (!loggedIn()) return;
        if (System.currentTimeMillis() - lastSyncAt()
                > 5 * 60_000L)
            syncNow(false, null);
        scheduleCheck();
    }

    public static void onBackground() {
        foreground = false;
        if (checkTask != null)
            MAIN.removeCallbacks(checkTask);
        // one debounced upload on the way out
        scheduleDebounce();
    }

    private static void scheduleCheck() {
        if (checkTask != null)
            MAIN.removeCallbacks(checkTask);
        checkTask = () -> {
            if (!foreground || !loggedIn()) return;
            EXEC.execute(() -> {
                String fp = fingerprint();
                if (!fp.isEmpty() && !fp.equals(sp()
                        .getString("fingerprint", "")))
                    MAIN.post(AccountSync::scheduleDebounce);
            });
            scheduleCheck();
        };
        MAIN.postDelayed(checkTask, 45_000L);
    }

    /** Upload local changes after >=30s of quiet. */
    public static void scheduleDebounce() {
        if (app == null || !loggedIn()) return;
        if (debounceTask != null)
            MAIN.removeCallbacks(debounceTask);
        debounceTask = () -> EXEC.execute(() -> {
            String fp = fingerprint();
            if (!fp.isEmpty() && !fp.equals(sp()
                    .getString("fingerprint", "")))
                syncNow(false, null);
        });
        MAIN.postDelayed(debounceTask, 30_000L);
    }
}

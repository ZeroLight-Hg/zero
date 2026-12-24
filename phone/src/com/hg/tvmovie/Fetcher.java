package com.hg.tvmovie;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * HTTP fetch hardened for collection-site interfaces: browser UA + Referer,
 * redirects (incl. cross-protocol), gzip/deflate, charset detection
 * (BOM / Content-Type / XML declaration / meta / GB18030 heuristic).
 * Pure Java (no Android deps) so decode logic is unit-testable.
 */
public class Fetcher {
    public static final String UA =
            "Mozilla/5.0 (Linux; Android 9; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36";

    public static final class Result {
        public int code = 0;            // HTTP status, 0 = never reached server
        public byte[] body = new byte[0];
        public String text = "";
        public String finalUrl = "";
        public String contentType = "";
        public String charset = "";
        public String error = "";       // transport error message, "" if none
        public long ms = 0;
        public int bytes() { return body == null ? 0 : body.length; }
        public boolean ok() { return error.isEmpty() && code >= 200 && code < 300; }
    }

    /** TMDB hosts get IPv4-forced fetch (v3.1). Pure, tested. */
    public static boolean isTmdbHost(String url) {
        try {
            String h = new URL(url == null ? "" : url.trim()).getHost()
                    .toLowerCase(Locale.US);
            return h.equals("api.themoviedb.org")
                    || h.equals("image.tmdb.org")
                    || h.endsWith(".themoviedb.org")
                    || h.endsWith(".tmdb.org");
        } catch (Exception e) { return false; }
    }

    /** Keep only IPv4 addresses; if none, keep all. Pure, tested. */
    public static java.util.List<java.net.InetAddress> filterIpv4(
            java.util.List<java.net.InetAddress> all) {
        java.util.List<java.net.InetAddress> v4 =
                new java.util.ArrayList<java.net.InetAddress>();
        if (all != null) for (java.net.InetAddress a : all)
            if (a instanceof java.net.Inet4Address) v4.add(a);
        return v4.isEmpty() && all != null ? all : v4;
    }

    // v3.8 upload audit: ONE shared OkHttp client for every host
    // (was: HttpURLConnection + disconnect() per image = new TCP+TLS
    // handshake upload for every poster). Connection pool reuses
    // sockets; TMDB hosts still get IPv4-forced DNS (v3.1).
    private static final java.util.concurrent.atomic.AtomicLong REQ_COUNT =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong RX_BYTES =
            new java.util.concurrent.atomic.AtomicLong();
    public static long requestCount() { return REQ_COUNT.get(); }
    public static long rxBytes() { return RX_BYTES.get(); }

    private static volatile okhttp3.OkHttpClient sharedClient;

    // v4.3 aggregator config doh/proxy (影视仓-style compat)
    private static volatile String dohUrl = "";
    private static volatile String proxyUrl = "";

    /** Apply config doh (dns-json endpoint) + proxy (http/socks5 url). */
    public static void setNetworkExtras(String doh, String proxy) {
        String d = doh == null ? "" : doh.trim();
        String px = proxy == null ? "" : proxy.trim();
        if (d.equals(dohUrl) && px.equals(proxyUrl)) return;
        dohUrl = d; proxyUrl = px;
        synchronized (Fetcher.class) { sharedClient = null; }
    }

    /** Parse proxy url -> java.net.Proxy, null when unset/invalid. Pure. */
    public static java.net.Proxy parseProxy(String url) {
        try {
            if (url == null || url.trim().isEmpty()) return null;
            java.net.URI u = new java.net.URI(url.trim());
            String scheme = u.getScheme() == null ? ""
                    : u.getScheme().toLowerCase(Locale.US);
            java.net.Proxy.Type type = scheme.startsWith("socks")
                    ? java.net.Proxy.Type.SOCKS : java.net.Proxy.Type.HTTP;
            int port = u.getPort() > 0 ? u.getPort() : 80;
            if (u.getHost() == null) return null;
            return new java.net.Proxy(type,
                    new java.net.InetSocketAddress(u.getHost(), port));
        } catch (Exception e) { return null; }
    }

    /** DoH dns-json lookup; falls back to system DNS on any failure. */
    private static java.util.List<java.net.InetAddress> dohLookup(
            String hostname) throws java.net.UnknownHostException {
        String doh = dohUrl;
        if (doh.isEmpty()) return okhttp3.Dns.SYSTEM.lookup(hostname);
        try {
            String sep = doh.contains("?") ? "&" : "?";
            String url = doh + sep + "name=" + hostname + "&type=A";
            okhttp3.OkHttpClient raw = new okhttp3.OkHttpClient.Builder()
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .build();
            okhttp3.Request req = new okhttp3.Request.Builder().url(url)
                    .header("Accept", "application/dns-json").build();
            try (okhttp3.Response resp = raw.newCall(req).execute()) {
                String text = resp.body() == null ? "" : resp.body().string();
                java.util.List<java.net.InetAddress> out =
                        new java.util.ArrayList<>();
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\"data\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+\\.\\d+)\"")
                        .matcher(text);
                while (m.find())
                    out.add(java.net.InetAddress.getByName(m.group(1)));
                if (!out.isEmpty()) return out;
            }
        } catch (Throwable ignored) {}
        return okhttp3.Dns.SYSTEM.lookup(hostname);
    }

    private static okhttp3.OkHttpClient client() {
        okhttp3.OkHttpClient c = sharedClient;
        if (c == null) {
            synchronized (Fetcher.class) {
                c = sharedClient;
                if (c == null) {
                    okhttp3.OkHttpClient.Builder builder =
                            new okhttp3.OkHttpClient.Builder();
                    java.net.Proxy px = parseProxy(proxyUrl);
                    if (px != null) builder.proxy(px);
                    c = builder
                            .dns(new okhttp3.Dns() {
                                public java.util.List<java.net.InetAddress>
                                        lookup(String hostname)
                                        throws java.net.UnknownHostException {
                                    java.util.List<java.net.InetAddress> all =
                                            dohLookup(hostname);
                                    String h = hostname.toLowerCase(Locale.US);
                                    boolean tmdb = h.endsWith(".themoviedb.org")
                                            || h.endsWith(".tmdb.org")
                                            || h.equals("api.themoviedb.org")
                                            || h.equals("image.tmdb.org");
                                    return tmdb ? filterIpv4(all) : all;
                                }
                            })
                            .connectionPool(new okhttp3.ConnectionPool(
                                    12, 2, java.util.concurrent.TimeUnit.MINUTES))
                            .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                            .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                            .build();
                    sharedClient = c;
                }
            }
        }
        return c;
    }

    /** One OkHttp GET; redirects/gzip handled by OkHttp, sockets pooled. */
    private static Result getOk(String url) {
        Result r = new Result();
        long t0 = System.currentTimeMillis();
        r.finalUrl = url;
        REQ_COUNT.incrementAndGet();
        try {
            okhttp3.Request.Builder b = new okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", UA)
                    .header("Accept",
                            "image/webp,image/png,image/jpeg,image/gif,*/*;q=0.8,application/json,text/xml,text/html")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
            String referer = originOf(url);
            if (!referer.isEmpty()) b.header("Referer", referer);
            okhttp3.Response resp = client().newCall(b.build()).execute();
            try {
                r.code = resp.code();
                r.finalUrl = resp.request().url().toString();
                String ct = resp.header("Content-Type");
                r.contentType = ct == null ? "" : ct;
                if (resp.body() != null) {
                    InputStream in = resp.body().byteStream();
                    r.body = readCapped(in, 8 * 1024 * 1024);
                    in.close();
                }
            } finally { resp.close(); }
        } catch (Throwable e) {
            r.error = e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        RX_BYTES.addAndGet(r.body == null ? 0 : r.body.length);
        r.ms = System.currentTimeMillis() - t0;
        r.charset = detectCharset(r.body, r.contentType);
        r.text = decodeText(r.body, r.contentType);
        return r;
    }

    /** TMDB fetch: IPv4-forced, one retry on transport error. */
    private static Result getResultTmdb(String url) { return getResultTmdb(url, 2); }

    private static Result getResultTmdb(String url, int maxAttempts) {
        Result r = null;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            r = getOk(url);
            if (r.error.isEmpty()) return r; // HTTP errors: no retry
        }
        return r;
    }

    /** Single attempt (key validation: bounded 15s, no retry doubling). */
    public static Result getResultOnce(String url) {
        if (isTmdbHost(url)) return getResultTmdb(url.trim(), 1);
        return getResult(url);
    }

    /** Never throws: failures land in Result.error / Result.code for diagnostics. */
    public static Result getResult(String url) {
        String u = url == null ? "" : url.trim();
        if (isTmdbHost(u)) return getResultTmdb(u);
        return getOk(u);
    }


    private static volatile okhttp3.OkHttpClient fastClient;
    private static okhttp3.OkHttpClient fastClient() {
        okhttp3.OkHttpClient c = fastClient;
        if (c == null) {
            c = client().newBuilder()
                    .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .build();
            fastClient = c;
        }
        return c;
    }

    /** v2.5 fast bounded GET (TV v8.22.10 rating race leg). */
    public static Result getResultFast(String url) {
        String u = url == null ? "" : url.trim();
        Result r = new Result();
        long t0 = System.currentTimeMillis();
        r.finalUrl = u;
        REQ_COUNT.incrementAndGet();
        try {
            okhttp3.Request.Builder b = new okhttp3.Request.Builder()
                    .url(u)
                    .header("User-Agent", UA)
                    .header("Accept", "application/json,text/html,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
            String referer = originOf(u);
            if (!referer.isEmpty()) b.header("Referer", referer);
            okhttp3.Response resp = fastClient()
                    .newCall(b.build()).execute();
            try {
                r.code = resp.code();
                r.finalUrl = resp.request().url().toString();
                String ct = resp.header("Content-Type");
                r.contentType = ct == null ? "" : ct;
                if (resp.body() != null) {
                    InputStream in = resp.body().byteStream();
                    r.body = readCapped(in, 4 * 1024 * 1024);
                    in.close();
                }
            } finally { resp.close(); }
        } catch (Throwable e) {
            r.error = e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage());
        }
        RX_BYTES.addAndGet(r.body == null ? 0 : r.body.length);
        r.ms = System.currentTimeMillis() - t0;
        r.charset = detectCharset(r.body, r.contentType);
        r.text = decodeText(r.body, r.contentType);
        return r;
    }

    /** v2.5 POST JSON to first answering relay (race, bounded). */
    public static Result racePostJson(String[] urls, String payload,
                                      int deadlineMs) {
        final Result[] win = new Result[1];
        Thread[] ts = new Thread[urls.length];
        for (int i = 0; i < urls.length; i++) {
            final String url = urls[i];
            ts[i] = new Thread(() -> {
                Result r = new Result();
                r.finalUrl = url;
                try {
                    okhttp3.Request req = new okhttp3.Request.Builder()
                            .url(url)
                            .header("User-Agent", UA)
                            .post(okhttp3.RequestBody.create(payload,
                                    okhttp3.MediaType.parse(
                                            "application/json")))
                            .build();
                    okhttp3.Response resp = fastClient()
                            .newCall(req).execute();
                    try {
                        r.code = resp.code();
                        r.finalUrl = resp.request().url().toString();
                        if (resp.body() != null) {
                            InputStream in = resp.body().byteStream();
                            r.body = readCapped(in, 4 * 1024 * 1024);
                            in.close();
                        }
                    } finally { resp.close(); }
                } catch (Throwable e) {
                    r.error = e.getClass().getSimpleName();
                }
                r.text = decodeText(r.body, r.contentType);
                if (r.ok()) synchronized (win) {
                    if (win[0] == null) win[0] = r;
                }
            });
            ts[i].setDaemon(true);
            ts[i].start();
        }
        long deadline = System.currentTimeMillis() + deadlineMs;
        while (System.currentTimeMillis() < deadline) {
            synchronized (win) { if (win[0] != null) return win[0]; }
            boolean alive = false;
            for (Thread t : ts) if (t.isAlive()) alive = true;
            if (!alive) break;
            try { Thread.sleep(40); } catch (Throwable e) { break; }
        }
        synchronized (win) { return win[0]; }
    }

    public static String get(String url) throws Exception {
        Result r = getResult(url);
        if (!r.error.isEmpty()) throw new Exception(r.error);
        if (r.code < 200 || r.code >= 300) throw new Exception("HTTP " + r.code);
        return r.text;
    }

    public static byte[] getBytes(String url, int maxBytes) throws Exception {
        Result r = getResult(url);
        if (!r.error.isEmpty()) throw new Exception(r.error);
        if (r.code < 200 || r.code >= 300) throw new Exception("HTTP " + r.code);
        if (r.body.length <= maxBytes) return r.body;
        byte[] out = new byte[maxBytes];
        System.arraycopy(r.body, 0, out, 0, maxBytes);
        return out;
    }

    private static byte[] readCapped(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > maxBytes) break;
        }
        return bos.toByteArray();
    }

    static String originOf(String url) {
        try {
            URL u = new URL(url);
            StringBuilder sb = new StringBuilder();
            sb.append(u.getProtocol()).append("://").append(u.getHost());
            if (u.getPort() > 0) sb.append(':').append(u.getPort());
            sb.append('/');
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------- charset ----------
    /** Detect charset: BOM > Content-Type > XML/meta declaration > heuristic. */
    public static String detectCharset(byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) return "UTF-8";
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) return "UTF-8";
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xFE) return "UTF-16LE";
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE
                && (bytes[1] & 0xFF) == 0xFF) return "UTF-16BE";
        String fromHeader = charsetFrom(contentType);
        if (!fromHeader.isEmpty()) return normalizeCharset(fromHeader);
        // scan head as ASCII for encoding="..." / charset=...
        int headLen = Math.min(bytes.length, 2048);
        String head = new String(bytes, 0, headLen, StandardCharsets.US_ASCII)
                .toLowerCase(Locale.US);
        for (String key : new String[]{"encoding=", "charset="}) {
            int at = head.indexOf(key);
            if (at >= 0) {
                String rest = head.substring(at + key.length())
                        .replaceAll("^[\"'\\s]+", "");
                StringBuilder name = new StringBuilder();
                for (int i = 0; i < rest.length(); i++) {
                    char c = rest.charAt(i);
                    if (Character.isLetterOrDigit(c) || c == '-' || c == '_')
                        name.append(c);
                    else break;
                }
                if (name.length() > 0) return normalizeCharset(name.toString());
            }
        }
        // heuristic: replacement chars under UTF-8 -> GB18030 (covers GBK/GB2312)
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        int bad = 0;
        for (int i = 0; i < Math.min(utf8.length(), 8000); i++)
            if (utf8.charAt(i) == '\uFFFD') bad++;
        if (bad > 3) return "GB18030";
        return "UTF-8";
    }

    private static String charsetFrom(String contentType) {
        if (contentType == null) return "";
        String ct = contentType.toLowerCase(Locale.US);
        int at = ct.indexOf("charset=");
        if (at < 0) return "";
        String rest = ct.substring(at + "charset=".length())
                .replaceAll("^[\"'\\s]+", "");
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') name.append(c);
            else break;
        }
        return name.toString();
    }

    private static String normalizeCharset(String name) {
        String n = name.trim().toLowerCase(Locale.US);
        if (n.equals("gbk") || n.equals("gb2312") || n.equals("gb-2312")
                || n.equals("gb_2312") || n.equals("x-gbk")) return "GB18030";
        if (n.equals("utf8")) return "UTF-8";
        if (n.equals("iso-8859-1") || n.equals("latin1")) return "GB18030";
        try {
            return Charset.forName(name).name();
        } catch (Exception e) {
            return "UTF-8";
        }
    }

    public static String decodeText(byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) return "";
        String cs = detectCharset(bytes, contentType);
        try {
            String s = new String(bytes, Charset.forName(cs));
            return s.startsWith("\uFEFF") ? s.substring(1) : s;
        } catch (Exception e) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}

package com.hg.tvmovie;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

/** Tiny LAN HTTP server for phone-browser source import. Pure Java. */
public class ImportServer {
    public interface Callback {
        void onImport(String name, String url, String epgUrl);
        /** v2.9: phone-sent TMDB key; stored only on the TV. */
        default void onTmdbKey(String key) {}
        /** v8.20.11 phone-pushed APK saved under cache/updates. */
        default void onApk(java.io.File file, String name) {}
        /** v8.20.13 upload progress for TV 接收中 bar. */
        default void onApkProgress(String name,
                long received, long total) {}
    }

    public static final int PORT = 9528;
    private ServerSocket server;
    private Thread thread;
    private volatile boolean running;
    private final Callback callback;
    public static File apkDir; // set by activity (cache/updates)
    // v8.21.09 launcher-icon original served on QR page
    public static byte[] logoBytes;
    /** v8.22.01: selected icon colorway for "TV" letters. */
    public static volatile int iconIdx = 6;

    public ImportServer(Callback cb) { this.callback = cb; }

    public synchronized boolean start() {
        if (running) return true;
        try {
            server = new ServerSocket(PORT);
        } catch (IOException e) {
            return false;
        }
        running = true;
        thread = new Thread(() -> {
            while (running) {
                try {
                    Socket s = server.accept();
                    // v8.21.32: iOS Safari opens parallel
                    // connections; sequential handling let one
                    // idle socket block the APK upload.
                    Thread t = new Thread(() -> handle(s),
                            "import-conn");
                    t.setDaemon(true);
                    t.start();
                } catch (Throwable t) {
                    if (!running) break;
                }
            }
        }, "import-server");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        server = null;
    }

    public boolean isRunning() { return running; }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(120000);
            InputStream raw = s.getInputStream();
            // read headers byte-wise until CRLFCRLF
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int matched = 0;
            int b;
            while ((b = raw.read()) >= 0) {
                head.write(b);
                if ((matched == 0 || matched == 2) && b == '\r')
                    matched++;
                else if ((matched == 1 || matched == 3)
                        && b == '\n') {
                    matched++;
                    if (matched == 4) break;
                } else matched = b == '\r' ? 1 : 0;
                if (head.size() > 65536) break;
            }
            String headers = new String(head.toByteArray(),
                    StandardCharsets.UTF_8);
            String requestLine = headers.split("\r\n")[0];
            long contentLength = 0;
            String contentType = "";
            for (String line : headers.split("\r\n")) {
                String l = line.toLowerCase();
                if (l.startsWith("content-length:"))
                    try { contentLength = Long.parseLong(
                            l.substring(15).trim()); }
                    catch (NumberFormatException ignored) {}
                if (l.startsWith("content-type:"))
                    contentType = line.substring(13).trim();
            }
            if (requestLine.startsWith("GET /logo.png")
                    && logoBytes != null) {
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png"
                        + "\r\nContent-Length: " + logoBytes.length
                        + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.write(logoBytes); out.flush(); s.close();
                return;
            }
            // v8.21.32: iOS Safari sends Expect: 100-continue
            // for large uploads and waits for the interim
            // response; without it the APK upload never starts.
            if (headers.toLowerCase().contains("expect:")
                    && headers.toLowerCase()
                            .contains("100-continue")) {
                OutputStream o = s.getOutputStream();
                o.write("HTTP/1.1 100 Continue\r\n\r\n"
                        .getBytes(StandardCharsets.UTF_8));
                o.flush();
            }
            boolean tmdbMode = requestLine.contains("mode=tmdb");
            boolean apkMode = requestLine.contains("mode=apk");
            String response;
            if (requestLine.startsWith("POST")
                    && contentType.toLowerCase().contains(
                            "multipart/form-data")) {
                // v8.20.11 phone push APK: stream file part
                // to cache/updates/pushed.apk (never RAM)
                String boundary = "";
                for (String part : contentType.split(";"))
                    if (part.trim().startsWith("boundary="))
                        boundary = part.trim().substring(9)
                                .replace("\"", "");
                File dir = apkDir != null ? apkDir
                        : new File(System.getProperty(
                                "java.io.tmpdir"));
                dir.mkdirs();
                File dest = new File(dir, "pushed.apk");
                String[] nameOut = new String[1];
                boolean ok = saveMultipartFile(raw,
                        contentLength, boundary, dest, nameOut);
                if (ok && dest.length() > 1024) {
                    if (callback != null) callback.onApk(dest,
                            nameOut[0] == null ? "pushed.apk"
                                    : nameOut[0]);
                    response = page("已推送到电视，正在打开安装，"
                            + "请看电视画面确认。", true, false, true);
                } else {
                    response = page("上传失败或文件太小，"
                            + "请选择 APK 文件重试。", false,
                            false, true);
                }
                writeResponse(s, response);
                return;
            }
            String body = "";
            if (contentLength > 0) {
                byte[] buf = new byte[(int) Math.min(
                        contentLength, 65536)];
                int read = 0;
                while (read < buf.length) {
                    int n = raw.read(buf, read,
                            buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
                body = new String(buf, 0, read,
                        StandardCharsets.UTF_8);
            }
            if (requestLine.startsWith("POST")) {
                Map<String, String> form = parseForm(body);
                String tmdbKey = nz(form.get("tmdbkey"));
                if (tmdbMode || !tmdbKey.isEmpty()) {
                    if (tmdbKey.isEmpty()) {
                        response = page("没有填 TMDB Key，请返回重试。", false, true);
                    } else {
                        if (callback != null) callback.onTmdbKey(tmdbKey);
                        response = page("已发送到电视，正在验证 TMDB Key，请看电视画面。", true, true);
                    }
                    writeResponse(s, response);
                    return;
                }
                String url = nz(form.get("url"));
                String name = nz(form.get("name"));
                String epg = nz(form.get("epg"));
                if (url.isEmpty()) {
                    response = page("没有填接口地址，请返回重试。", false, false);
                } else {
                    if (name.isEmpty()) name = "我的接口";
                    if (callback != null) callback.onImport(name, url, epg);
                    response = page("已发送到电视，正在导入「" + escapeHtml(name) + "」，请看电视画面。", true, false);
                }
            } else {
                response = page(null, true, tmdbMode, apkMode);
            }
            writeResponse(s, response);
        } catch (Exception ignored) {
            try { s.close(); } catch (IOException ignored2) {}
        }
    }

    /** Stream the first file part of a multipart body to
     *  dest. Boundary scan with a rolling tail buffer. */
    private boolean saveMultipartFile(InputStream in, long total,
            String boundary, File dest, String[] nameOut) {
        try {
            byte[] marker = ("\r\n--" + boundary)
                    .getBytes(StandardCharsets.UTF_8);
            // read part headers (small) byte-wise
            ByteArrayOutputStream ph = new ByteArrayOutputStream();
            long consumed = 0;
            int matched = 0, b;
            // skip preamble until first blank line after a
            // Content-Disposition with filename=
            String partHead = "";
            while ((b = in.read()) >= 0) {
                consumed++;
                ph.write(b);
                if ((matched == 0 || matched == 2) && b == '\r')
                    matched++;
                else if ((matched == 1 || matched == 3)
                        && b == '\n') {
                    matched++;
                    if (matched == 4) {
                        partHead = new String(
                                ph.toByteArray(),
                                StandardCharsets.UTF_8);
                        if (partHead.contains("filename="))
                            break;
                        ph.reset(); matched = 0;
                    }
                } else matched = b == '\r' ? 1 : 0;
                if (consumed > 262144) return false;
            }
            int fi = partHead.indexOf("filename=\"");
            if (fi >= 0) {
                int ei = partHead.indexOf('"', fi + 10);
                if (ei > fi) nameOut[0] =
                        partHead.substring(fi + 10, ei);
            }
            if (callback != null) callback.onApkProgress(
                    nameOut[0] == null ? "软件" : nameOut[0],
                    consumed, total);
            FileOutputStream out = new FileOutputStream(dest);
            byte[] buf = new byte[65536];
            byte[] tail = new byte[0];
            long remaining = total - consumed;
            boolean done = false;
            long lastReport = 0;
            while (remaining > 0 && !done) {
                int want = (int) Math.min(buf.length, remaining);
                int n = in.read(buf, 0, want);
                if (n < 0) break;
                remaining -= n;
                long nowMs = System.currentTimeMillis();
                if (callback != null
                        && nowMs - lastReport > 200) {
                    lastReport = nowMs;
                    callback.onApkProgress(nameOut[0] == null
                            ? "软件" : nameOut[0],
                            total - remaining, total);
                }
                byte[] chunk = new byte[tail.length + n];
                System.arraycopy(tail, 0, chunk, 0, tail.length);
                System.arraycopy(buf, 0, chunk, tail.length, n);
                int idx = indexOf(chunk, marker);
                if (idx >= 0) {
                    out.write(chunk, 0, idx);
                    done = true;
                } else {
                    int keep = Math.min(marker.length - 1,
                            chunk.length);
                    out.write(chunk, 0, chunk.length - keep);
                    tail = new byte[keep];
                    System.arraycopy(chunk,
                            chunk.length - keep, tail, 0, keep);
                }
            }
            out.flush(); out.close();
            return done;
        } catch (Exception e) { return false; }
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++)
                if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    public static Map<String, String> parseForm(String body) {
        Map<String, String> m = new HashMap<>();
        if (body == null) return m;
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) continue;
            try {
                m.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                        URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            } catch (Exception ignored) {}
        }
        return m;
    }

    private static String nz(String s) { return s == null ? "" : s.trim(); }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void writeResponse(Socket s, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        OutputStream out = s.getOutputStream();
        String head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
        s.close();
    }

    private String page(String msg, boolean ok, boolean tmdb) {
        return page(msg, ok, tmdb, false);
    }

    private String page(String msg, boolean ok, boolean tmdb,
            boolean apk) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
          .append("<title>Zero <span style=\"color:").append(String.format("#%06X", Glass.iconTvColor(iconIdx) & 0xFFFFFF)).append("\">TV</span> · ").append(apk ? "推送安装软件" : tmdb ? "导入 TMDB Key" : "添加接口")
          .append("</title><style>")
          .append("body{font-family:sans-serif;background:#0b1220;color:#eef4ff;margin:0;padding:24px}")
          .append("h1{font-size:22px}label{display:block;margin:18px 0 6px;color:#9fb6d8}")
          .append("input{width:100%;box-sizing:border-box;padding:14px;font-size:16px;border-radius:10px;border:1px solid #33507e;background:#12203c;color:#fff}")
          .append("button{width:100%;margin-top:26px;padding:16px;font-size:18px;border:0;border-radius:12px;background:#1f7ac0;color:#fff}")
          .append(".msg{padding:14px;border-radius:10px;margin-bottom:8px;background:")
          .append(ok ? "#123d2a" : "#4a1f24").append("}</style></head><body>")
          .append("<h1><img src=\"/logo.png\" style=\"width:44px;height:44px;border-radius:10px;vertical-align:-12px;margin-right:10px\">Zero <span style=\"color:").append(String.format("#%06X", Glass.iconTvColor(iconIdx) & 0xFFFFFF)).append("\">TV</span> · ").append(apk ? "推送安装软件" : tmdb ? "导入 TMDB Key" : "添加接口")
          .append("</h1>");
        if (msg != null) sb.append("<div class=\"msg\">").append(msg).append("</div>");
        if (apk) {
            sb.append("<label>选择手机里的 APK 软件文件</label>")
              // v8.21.32: iOS Safari greys out .apk with an
              // accept filter (unknown type) -- no filter.
              .append("<input type=\"file\" id=\"f\">")
              .append("<div style=\"height:16px;background:#22354f;border-radius:8px;margin-top:20px;overflow:hidden\"><div id=\"bar\" style=\"height:100%;width:0;background:#35b6ff\"></div></div>")
              .append("<p id=\"st\" style=\"color:#9fb6d8\"></p>")
              .append("<button id=\"btn\">推送到电视安装</button>")
              .append("<script>document.getElementById('btn').onclick=function(){var f=document.getElementById('f').files[0];if(!f){alert('先选择 APK 文件');return;}var fd=new FormData();fd.append('apk',f);var x=new XMLHttpRequest();x.open('POST','/import?mode=apk');x.upload.onprogress=function(e){if(e.lengthComputable){var p=Math.round(e.loaded*100/e.total);document.getElementById('bar').style.width=p+'%';document.getElementById('st').textContent='正在上传 '+p+'%';}};x.onload=function(){document.getElementById('bar').style.width='100%';document.getElementById('st').textContent='已推送到电视，请看电视确认安装';};x.onerror=function(){document.getElementById('st').textContent='上传失败，请重试';};x.send(fd);};</script>")
              .append("<p style=\"color:#7d93b5\">手机和电视要在同一个 Wi-Fi 下。推送后电视会打开系统安装器，请在电视上确认安装。</p>")
              .append("</body></html>");
            return sb.toString();
        }
        if (tmdb) {
            sb.append("<form method=\"post\" action=\"/import?mode=tmdb\">")
              .append("<label>TMDB API Key（粘贴你申请的 v3 密钥）</label>")
              .append("<input name=\"tmdbkey\" autocomplete=\"off\" placeholder=\"粘贴 Key\">")
              .append("<button type=\"submit\">发送到电视</button></form>")
              .append("<p style=\"color:#7d93b5\">Key 只保存在电视本机，不会上传。手机和电视要在同一个 Wi-Fi 下。</p>")
              .append("</body></html>");
            return sb.toString();
        }
        sb.append("<form method=\"post\" action=\"/import\">")
          .append("<label>名称（随便起）</label><input name=\"name\" placeholder=\"我的接口\">")
          .append("<label>接口地址（苹果CMS/采集站 JSON 接口链接）</label><input name=\"url\" placeholder=\"https://...\">")
          .append("<label>备注（可不填）</label><input name=\"epg\" placeholder=\"https://...xml 或 .gz\">")
          .append("<button type=\"submit\">发送到电视</button></form>")
          .append("<p style=\"color:#7d93b5\">手机和电视要在同一个 Wi-Fi 下。</p>")
          .append("</body></html>");
        return sb.toString();
    }

    public static String lanIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))
                            return ip;
                        fallback = ip;
                    }
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }
}

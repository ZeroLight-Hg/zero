package com.hg.tvmovie;

import java.io.BufferedReader;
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
    }

    public static final int PORT = 9528;
    private ServerSocket server;
    private Thread thread;
    private volatile boolean running;
    private final Callback callback;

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
                    handle(s);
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
            s.setSoTimeout(8000);
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String requestLine = in.readLine();
            if (requestLine == null) { s.close(); return; }
            int contentLength = 0;
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                String l = line.toLowerCase();
                if (l.startsWith("content-length:")) {
                    try { contentLength = Integer.parseInt(l.substring(15).trim()); }
                    catch (NumberFormatException ignored) {}
                }
            }
            String body = "";
            if (contentLength > 0) {
                char[] buf = new char[Math.min(contentLength, 65536)];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) break;
                    read += n;
                }
                body = new String(buf, 0, read);
            }
            boolean tmdbMode = requestLine.contains("mode=tmdb");
            String response;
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
                response = page(null, true, tmdbMode);
            }
            writeResponse(s, response);
        } catch (Exception ignored) {
            try { s.close(); } catch (IOException ignored2) {}
        }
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
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
          .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
          .append("<title>Zero · ").append(tmdb ? "导入 TMDB Key" : "添加接口")
          .append("</title><style>")
          .append("body{font-family:sans-serif;background:#0b1220;color:#eef4ff;margin:0;padding:24px}")
          .append("h1{font-size:22px}label{display:block;margin:18px 0 6px;color:#9fb6d8}")
          .append("input{width:100%;box-sizing:border-box;padding:14px;font-size:16px;border-radius:10px;border:1px solid #33507e;background:#12203c;color:#fff}")
          .append("button{width:100%;margin-top:26px;padding:16px;font-size:18px;border:0;border-radius:12px;background:#1f7ac0;color:#fff}")
          .append(".msg{padding:14px;border-radius:10px;margin-bottom:8px;background:")
          .append(ok ? "#123d2a" : "#4a1f24").append("}</style></head><body>")
          .append("<h1>Zero · ").append(tmdb ? "导入 TMDB Key" : "添加接口")
          .append("</h1>");
        if (msg != null) sb.append("<div class=\"msg\">").append(msg).append("</div>");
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

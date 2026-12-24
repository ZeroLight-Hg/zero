package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v3.40 boss: 剧评小圈. Real comments on the zero-account
 * backend (same DO as account sync): public read, login to
 * post / like / reply. Comments group by normalized
 * title+year server-side, so the same drama from another
 * interface lands in the same circle. No blind retries:
 * like is a toggle and a retried post would duplicate.
 */
public final class Circle {

    private Circle() {}

    public static final String[] AVATAR_NAMES = {
            "橙星", "紫月", "青猫", "粉熊",
            "蓝鲸", "绿芽", "金阳", "红狐"};

    public static final class Comment {
        public String id = "";
        public String name = "";
        public int avatar = 0;
        public String text = "";
        public int ep = 0;
        public String parent = "";
        public int likes = 0;
        public boolean likedByMe = false;
        public boolean mine = false;
        public boolean deleted = false;
        public long createdAt = 0;
    }


    // v3.41 boss: 评论/名称违禁词过滤. Same list enforced
    // server-side (zero-account DO) -- client check only
    // gives instant feedback, server is authoritative.
    // Avatar is one of 8 built-ins (no user text), so the
    // name beside it is what gets filtered.
    private static final String[] BANNED = {
            "操你妈", "草你妈", "操你", "草泥马",
            "你妈逼", "妈逼", "妈的逼", "傻逼",
            "煞笔", "沙比", "傻比", "傻屌",
            "傻叉", "蠢货", "废物东西", "狗东西",
            "狗杂种", "狗娘养", "杂种", "贱人",
            "贱货", "婊子", "妓女", "王八蛋",
            "王八羔子", "滚蛋", "滚你妈", "去死吧",
            "死全家", "全家死光", "断子绝孙", "不得好死",
            "杀千刀", "天杀的", "畜生东西", "禽兽不如",
            "不要脸的东西", "臭不要脸", "老不死", "小兔崽子",
            "龟儿子", "龟孙子", "混蛋东西", "混账东西",
            "人渣", "败类", "垃圾人", "脑残",
            "智障儿童", "神经病啊", "有病吧你", "吃屎",
            "拉屎去", "放你娘的屁", "放屁吧你", "你大爷的",
            "他妈的", "她妈的", "尼玛", "泥马",
            "卧槽你", "我操你", "日你妈", "干你娘",
            "干你妈", "肏", "屌丝", "吊丝",
            "逼样", "装逼犯", "牛逼哄哄", "扯蛋",
            "扯淡吧你", "放狗屁", "狗屁不通", "屁话连篇",
            "caonima", "caoni", "shabi", "shab1",
            "nmsl", "cnm", "tmd", "wcnm",
            "mlgb", "mdzz", "fuck", "fucking",
            "fucker", "motherfucker", "shit", "bullshit",
            "bitch", "asshole", "bastard", "dickhead",
            "pussy", "cock", "whore", "slut",
            "nigger", "nigga", "faggot", "retard",
            "dumbass", "jackass", "色情", "黄色网站",
            "黄网站", "成人视频", "成人电影", "成人网站",
            "裸聊", "裸照", "裸体直播", "约炮",
            "约啪", "一夜情", "援交", "卖淫",
            "嫖娼", "嫖妓", "招嫖", "卖身",
            "包夜", "上门服务特殊", "特殊服务", "小姐上门",
            "学生妹上门", "少妇上门", "丝袜诱惑", "制服诱惑",
            "黄片", "毛片", "a片", "av女优",
            "av影片", "无码", "有码破解", "偷拍视频",
            "自慰视频", "性爱视频", "做爱视频", "床上视频",
            "激情视频", "激情聊天", "情色", "淫荡",
            "淫乱", "乱伦", "强奸视频", "迷奸",
            "春药", "催情药", "伟哥出售", "壮阳药出售",
            "增大增粗", "porn", "pornhub", "xvideos",
            "sexchat", "onlyfans", "hentai", "赌博",
            "博彩", "网赌", "网络赌博", "赌场",
            "赌球", "赌马", "六合彩", "时时彩",
            "快三", "北京赛车", "幸运飞艇", "老虎机",
            "百家乐", "龙虎斗", "牛牛赌博", "扎金花赌博",
            "德州扑克赌博", "棋牌赌博", "彩票预测", "彩票内幕",
            "中奖内幕", "稳赚不赔", "包赢", "必中",
            "下注", "投注平台", "博彩平台", "赌博平台",
            "赌博网站", "博彩网站", "澳门赌场", "澳门博彩",
            "金沙赌场", "威尼斯人赌场", "赌资", "casino",
            "betting", "gambling", "刷单", "刷单赚钱",
            "兼职赚钱", "日赚", "月赚", "躺赚",
            "赚钱项目", "投资赚钱", "理财赚钱", "炒股赚钱",
            "带你赚钱", "带单", "跟单赚钱", "虚拟货币赚钱",
            "比特币赚钱", "挖矿赚钱", "数字货币投资", "代充",
            "低价代充", "游戏代充", "代练", "上分代练",
            "代打上分", "办假证", "假证", "假学历",
            "假文凭", "发票代开", "代开发票", "贷款秒批",
            "无抵押贷款", "网贷秒批", "借钱秒到", "套现",
            "信用卡套现", "花呗套现", "白条套现", "刷流水",
            "洗钱", "地下钱庄", "高利贷", "招代理",
            "一件代发招", "微商代理", "加盟赚钱", "代理赚钱",
            "免费领取", "点击领取", "扫码领取", "领取红包点击",
            "红包雨点击", "中奖了点击", "恭喜中奖", "免费会员领取",
            "会员免费领", "破解版下载", "破解软件出售", "外挂出售",
            "游戏外挂", "透视外挂", "账号出售", "卖账号",
            "买账号", "账号交易", "实名账号出售", "加微信",
            "微信号", "加我微信", "微信联系", "加qq",
            "qq号", "qq联系", "加我好友赚钱", "私聊我",
            "私信我赚钱", "扫码进群", "二维码进群", "进群赚钱",
            "拉你进群", "群里有资源", "资源私聊", "私聊发资源",
            "电报群", "飞机群", "telegram群", "纸飞机群",
            "蝙蝠群", "联系方式私聊", "留个联系方式赚钱", "电话联系我赚钱",
            "毒品", "冰毒", "海洛因", "摇头丸",
            "麻古", "k粉", "氯胺酮", "大麻出售",
            "卖大麻", "吸毒", "贩毒", "制毒",
            "毒贩", "吗啡出售", "鸦片出售", "卖枪",
            "枪支弹药", "手枪出售", "步枪出售", "猎枪出售",
            "气枪出售", "仿真枪出售", "刀具出售管制", "管制刀具出售",
            "炸药制作", "炸弹制作", "自制炸弹", "爆炸物制作",
            "杀人方法", "雇凶", "买凶", "打手雇佣",
            "开锁服务上门无证", "偷车", "销赃", "赃物出售",
            "走私货出售", "黑客接单", "黑客服务", "盗号",
            "盗取账号", "木马病毒出售", "监听软件出售", "定位跟踪软件出售",
            "偷拍设备出售", "针孔摄像头出售", "法轮功", "法轮大法",
            "全能神", "东方闪电教", "邪教组织", "恐怖袭击",
            "恐怖组织", "圣战组织", "基地组织", "伊斯兰国组织",
            "isis", "alqaeda", "自杀式袭击", "人体炸弹",
            "制造恐慌袭击", "台独", "港独", "藏独",
            "疆独", "分裂国家", "颠覆国家政权", "推翻政府",
            "武装暴动", "游行示威组织", "罢工组织煽动", "六四事件",
            "天安门事件", "广场事件真相", "政治迫害真相", "反党",
            "反政府组织", "辱华", "支那", "东亚病夫",
            "中国人滚", "纳粹万岁", "希特勒万岁", "种族灭绝支持",
            "屠杀支持", "自杀方法", "自杀教程", "怎么自杀",
            "跳楼方法", "割腕方法", "一起自杀", "约死",
            "自残方法", "上吊方法", "服毒自杀方法", "官方客服",
            "客服微信", "管理员通知", "系统通知点击", "zero官方",
            "账号异常请", "账号冻结请", "点击链接领取", "点击链接验证",
            "身份验证点击", "银行卡验证点击", "密码验证点击", "中奖验证",
            "官方活动点击", "官方福利点击", "客服电话私聊", "身份证号出售",
            "手机号出售", "个人信息出售", "数据出售", "银行卡出售",
            "银行卡四件套", "实名信息出售", "开房记录查询", "定位查询出售",
            "通话记录查询", "户籍信息查询出售",
    };

    /** Normalized contains check: NFKC, lowercase, strip
     *  spaces/punctuation/symbols so "傻 逼" / "傻.逼" /
     *  full-width variants cannot slip through. */
    public static boolean hasBannedWord(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String nfkc = java.text.Normalizer.normalize(raw,
                java.text.Normalizer.Form.NFKC)
                .toLowerCase(java.util.Locale.ROOT);
        // Ads / phishing shapes: links and mobile numbers
        // have no place in a drama comment or a name.
        if (java.util.regex.Pattern.compile(
                "https?://|www\\.|[a-z0-9-]+\\."
                        + "(com|cn|net|xyz|top|vip|cc|io|"
                        + "club|site|online)\\b")
                .matcher(nfkc).find()) return true;
        String digits = nfkc.replaceAll("[^0-9]", "");
        if (java.util.regex.Pattern.compile(
                "1[3-9][0-9]{9}").matcher(digits).find()
                && digits.length() <= 13) return true;
        String n = nfkc.replaceAll(
                "[\\s\\p{P}\\p{S}]+", "");
        if (n.isEmpty()) return false;
        for (String w : BANNED) {
            boolean ascii = w.matches("[a-z0-9]+");
            if (ascii) {
                // Word-boundary for latin terms so e.g.
                // "crisis" / "peacock" never trip "isis" /
                // "cock".
                if (java.util.regex.Pattern.compile(
                        "\\b" + w + "\\b")
                        .matcher(nfkc).find()) return true;
            } else {
                String wn = w.replaceAll(
                        "[\\s\\p{P}\\p{S}]+", "");
                if (!wn.isEmpty() && n.contains(wn))
                    return true;
            }
        }
        return false;
    }

    public static final String BANNED_MSG =
            "含有违禁词，请修改后再发";
    public static final String BANNED_NAME_MSG =
            "名称含有违禁词，请换一个";

    public interface ListCallback {
        void ok(List<Comment> comments);
        void fail(String message);
    }

    public interface OneCallback {
        void ok(Comment comment);
        void fail(String message);
    }

    public interface SimpleCallback {
        void ok(JSONObject json);
        void fail(String message);
    }

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    // Own thread: comments must not queue behind account
    // sync (single-thread EXEC there) or playback work.
    private static final ExecutorService EXEC =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "zero-circle");
                t.setDaemon(true);
                return t;
            });

    private static final class Resp {
        int code;
        JSONObject json = new JSONObject();
    }

    private static Resp http(String method, String path,
                             JSONObject body, boolean auth)
            throws Exception {
        HttpURLConnection c = (HttpURLConnection)
                new URL(AccountSync.baseUrl() + path)
                        .openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Zero/3.41 (Android)");
        c.setRequestProperty("Accept", "application/json");
        if (auth) {
            String tk = AccountSync.bearerToken();
            if (!tk.isEmpty())
                c.setRequestProperty("Authorization",
                        "Bearer " + tk);
        }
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
            if (sb.length() > 0)
                r.json = new JSONObject(sb.toString());
        } catch (Throwable ignored) {}
        return r;
    }

    private static String message(Resp r, String fallback) {
        String m = r.json.optString("message", "");
        return m.isEmpty() ? fallback : m;
    }

    private static Comment parse(JSONObject o) {
        Comment c = new Comment();
        c.id = o.optString("id", "");
        c.name = o.optString("name", "");
        c.avatar = o.optInt("avatar", 0);
        c.text = o.optString("text", "");
        c.ep = o.optInt("ep", 0);
        c.parent = o.optString("parent", "");
        c.likes = o.optInt("likes", 0);
        c.likedByMe = o.optBoolean("likedByMe", false);
        c.mine = o.optBoolean("mine", false);
        c.deleted = o.optBoolean("deleted", false);
        c.createdAt = o.optLong("createdAt", 0);
        return c;
    }

    public static void fetch(String title, String year,
                             ListCallback cb) {
        EXEC.execute(() -> {
            try {
                String path = "/api/comments?title="
                        + URLEncoder.encode(title, "UTF-8")
                        + "&year=" + URLEncoder.encode(
                                year == null ? "" : year, "UTF-8");
                Resp r = http("GET", path, null, true);
                if (r.code == 200 && r.json.optBoolean("ok")) {
                    JSONArray arr = r.json.optJSONArray(
                            "comments");
                    List<Comment> out = new ArrayList<>();
                    if (arr != null)
                        for (int i = 0; i < arr.length(); i++)
                            out.add(parse(arr.optJSONObject(i)));
                    MAIN.post(() -> cb.ok(out));
                } else {
                    String m = message(r, "评论加载失败");
                    MAIN.post(() -> cb.fail(m));
                }
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    public static void post(String title, String year,
                            String text, int ep, String parent,
                            OneCallback cb) {
        EXEC.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("title", title);
                body.put("year", year == null ? "" : year);
                body.put("text", text);
                body.put("ep", ep);
                if (parent != null && !parent.isEmpty())
                    body.put("parent", parent);
                Resp r = http("POST", "/api/comments",
                        body, true);
                if ((r.code == 200 || r.code == 201)
                        && r.json.optBoolean("ok")) {
                    Comment c = parse(r.json.optJSONObject(
                            "comment"));
                    MAIN.post(() -> cb.ok(c));
                } else {
                    String m = message(r, "评论失败，请稍后重试");
                    MAIN.post(() -> cb.fail(m));
                }
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    public static void like(String title, String year,
                            String id, SimpleCallback cb) {
        simple("/api/comments/like", title, year, id, cb);
    }

    public static void delete(String title, String year,
                              String id, SimpleCallback cb) {
        simple("/api/comments/delete", title, year, id, cb);
    }

    private static void simple(String path, String title,
                               String year, String id,
                               SimpleCallback cb) {
        EXEC.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("title", title);
                body.put("year", year == null ? "" : year);
                body.put("id", id);
                Resp r = http("POST", path, body, true);
                if (r.code == 200 && r.json.optBoolean("ok")) {
                    JSONObject j = r.json;
                    MAIN.post(() -> cb.ok(j));
                } else {
                    String m = message(r, "操作失败，请稍后重试");
                    MAIN.post(() -> cb.fail(m));
                }
            } catch (Throwable t) {
                MAIN.post(() -> cb.fail(
                        "网络不通，检查网络后重试"));
            }
        });
    }

    /** v3.40 boss: 内置 8 个头像. Hand-drawn white line
     *  motif on its own gradient disc, same family as the
     *  app icons; only the index 0-7 is stored server-side. */
    public static final class AvatarView extends View {
        private static final int[][] GRAD = {
                {0xFFFF8A3D, 0xFFFF3D68}, // 橙星
                {0xFF7B5CFF, 0xFF3D2B8F}, // 紫月
                {0xFF2EC4B6, 0xFF147D73}, // 青猫
                {0xFFFF8FB1, 0xFFE5487C}, // 粉熊
                {0xFF4DA3FF, 0xFF2456C8}, // 蓝鲸
                {0xFF7BD88A, 0xFF2E9E57}, // 绿芽
                {0xFFFFC53D, 0xFFF08A1D}, // 金阳
                {0xFFFF6B4A, 0xFFC81E3A}, // 红狐
        };
        private int idx = 0;
        private final Paint fill = new Paint(
                Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(
                Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(
                Paint.ANTI_ALIAS_FLAG);

        public AvatarView(Context ctx, int index) {
            super(ctx);
            setIndex(index);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(Color.WHITE);
            dot.setColor(Color.WHITE);
        }

        public void setIndex(int index) {
            idx = Math.max(0, Math.min(7, index));
            setContentDescription(AVATAR_NAMES[idx]);
            invalidate();
        }

        public int index() { return idx; }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f;
            fill.setShader(new LinearGradient(0, 0, w, h,
                    GRAD[idx][0], GRAD[idx][1],
                    Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, fill);
            // soft top highlight, glass family
            dot.setColor(0x2EFFFFFF);
            c.drawCircle(cx - r * 0.34f, cy - r * 0.42f,
                    r * 0.42f, dot);
            dot.setColor(Color.WHITE);
            line.setStrokeWidth(Math.max(1.6f, r * 0.09f));
            float s = r; // motif unit
            switch (idx) {
                case 0: { // star
                    Path p = new Path();
                    for (int i = 0; i < 10; i++) {
                        double a = -Math.PI / 2
                                + i * Math.PI / 5;
                        float rr = i % 2 == 0
                                ? s * 0.52f : s * 0.23f;
                        float x = cx + (float) Math.cos(a) * rr;
                        float y = cy + (float) Math.sin(a) * rr;
                        if (i == 0) p.moveTo(x, y);
                        else p.lineTo(x, y);
                    }
                    p.close();
                    c.drawPath(p, line);
                    break;
                }
                case 1: { // crescent moon + dot star
                    Path p = new Path();
                    p.addArc(new RectF(cx - s * 0.5f,
                            cy - s * 0.52f, cx + s * 0.42f,
                            cy + s * 0.52f), 55, 250);
                    p.arcTo(new RectF(cx - s * 0.12f,
                            cy - s * 0.52f, cx + s * 0.62f,
                            cy + s * 0.52f), -115, -250);
                    p.close();
                    c.drawPath(p, line);
                    c.drawCircle(cx + s * 0.42f,
                            cy - s * 0.36f, s * 0.07f, dot);
                    break;
                }
                case 2: { // cat
                    Path ears = new Path();
                    ears.moveTo(cx - s * 0.42f, cy - s * 0.18f);
                    ears.lineTo(cx - s * 0.46f, cy - s * 0.52f);
                    ears.lineTo(cx - s * 0.14f, cy - s * 0.36f);
                    ears.moveTo(cx + s * 0.42f, cy - s * 0.18f);
                    ears.lineTo(cx + s * 0.46f, cy - s * 0.52f);
                    ears.lineTo(cx + s * 0.14f, cy - s * 0.36f);
                    c.drawPath(ears, line);
                    c.drawCircle(cx, cy + s * 0.06f,
                            s * 0.44f, line);
                    c.drawCircle(cx - s * 0.16f, cy,
                            s * 0.055f, dot);
                    c.drawCircle(cx + s * 0.16f, cy,
                            s * 0.055f, dot);
                    Path mouth = new Path();
                    mouth.moveTo(cx - s * 0.12f, cy + s * 0.2f);
                    mouth.quadTo(cx - s * 0.05f,
                            cy + s * 0.28f, cx, cy + s * 0.2f);
                    mouth.quadTo(cx + s * 0.05f,
                            cy + s * 0.28f, cx + s * 0.12f,
                            cy + s * 0.2f);
                    c.drawPath(mouth, line);
                    break;
                }
                case 3: { // bear
                    c.drawCircle(cx - s * 0.36f,
                            cy - s * 0.36f, s * 0.17f, line);
                    c.drawCircle(cx + s * 0.36f,
                            cy - s * 0.36f, s * 0.17f, line);
                    c.drawCircle(cx, cy + s * 0.08f,
                            s * 0.46f, line);
                    c.drawCircle(cx - s * 0.17f,
                            cy - s * 0.02f, s * 0.055f, dot);
                    c.drawCircle(cx + s * 0.17f,
                            cy - s * 0.02f, s * 0.055f, dot);
                    c.drawOval(new RectF(cx - s * 0.16f,
                            cy + s * 0.12f, cx + s * 0.16f,
                            cy + s * 0.38f), line);
                    c.drawCircle(cx, cy + s * 0.2f,
                            s * 0.05f, dot);
                    break;
                }
                case 4: { // whale + wave
                    Path body = new Path();
                    body.moveTo(cx - s * 0.52f, cy + s * 0.05f);
                    body.quadTo(cx - s * 0.3f, cy - s * 0.42f,
                            cx + s * 0.18f, cy - s * 0.34f);
                    body.quadTo(cx + s * 0.42f, cy - s * 0.5f,
                            cx + s * 0.54f, cy - s * 0.52f);
                    body.quadTo(cx + s * 0.48f, cy - s * 0.2f,
                            cx + s * 0.34f, cy - s * 0.08f);
                    body.quadTo(cx + s * 0.3f, cy + s * 0.22f,
                            cx - s * 0.1f, cy + s * 0.24f);
                    body.quadTo(cx - s * 0.42f, cy + s * 0.24f,
                            cx - s * 0.52f, cy + s * 0.05f);
                    c.drawPath(body, line);
                    c.drawCircle(cx - s * 0.28f,
                            cy - s * 0.08f, s * 0.055f, dot);
                    Path wave = new Path();
                    wave.moveTo(cx - s * 0.5f, cy + s * 0.44f);
                    wave.quadTo(cx - s * 0.25f, cy + s * 0.3f,
                            cx, cy + s * 0.44f);
                    wave.quadTo(cx + s * 0.25f, cy + s * 0.58f,
                            cx + s * 0.5f, cy + s * 0.44f);
                    c.drawPath(wave, line);
                    break;
                }
                case 5: { // sprout
                    Path stem = new Path();
                    stem.moveTo(cx, cy + s * 0.52f);
                    stem.quadTo(cx, cy + s * 0.1f,
                            cx, cy - s * 0.08f);
                    c.drawPath(stem, line);
                    Path leafL = new Path();
                    leafL.moveTo(cx, cy - s * 0.02f);
                    leafL.quadTo(cx - s * 0.5f, cy - s * 0.06f,
                            cx - s * 0.46f, cy - s * 0.46f);
                    leafL.quadTo(cx - s * 0.08f,
                            cy - s * 0.42f, cx, cy - s * 0.02f);
                    c.drawPath(leafL, line);
                    Path leafR = new Path();
                    leafR.moveTo(cx, cy - s * 0.14f);
                    leafR.quadTo(cx + s * 0.5f,
                            cy - s * 0.18f, cx + s * 0.46f,
                            cy - s * 0.58f);
                    leafR.quadTo(cx + s * 0.08f,
                            cy - s * 0.54f, cx, cy - s * 0.14f);
                    c.drawPath(leafR, line);
                    break;
                }
                case 6: { // sun
                    c.drawCircle(cx, cy, s * 0.3f, line);
                    for (int i = 0; i < 8; i++) {
                        double a = i * Math.PI / 4;
                        float x1 = cx + (float) Math.cos(a)
                                * s * 0.42f;
                        float y1 = cy + (float) Math.sin(a)
                                * s * 0.42f;
                        float x2 = cx + (float) Math.cos(a)
                                * s * 0.58f;
                        float y2 = cy + (float) Math.sin(a)
                                * s * 0.58f;
                        c.drawLine(x1, y1, x2, y2, line);
                    }
                    c.drawCircle(cx - s * 0.1f,
                            cy - s * 0.04f, s * 0.045f, dot);
                    c.drawCircle(cx + s * 0.1f,
                            cy - s * 0.04f, s * 0.045f, dot);
                    break;
                }
                default: { // fox
                    Path face = new Path();
                    face.moveTo(cx - s * 0.48f, cy - s * 0.52f);
                    face.lineTo(cx - s * 0.2f, cy - s * 0.24f);
                    face.lineTo(cx + s * 0.2f, cy - s * 0.24f);
                    face.lineTo(cx + s * 0.48f, cy - s * 0.52f);
                    face.lineTo(cx + s * 0.4f, cy + s * 0.12f);
                    face.lineTo(cx, cy + s * 0.54f);
                    face.lineTo(cx - s * 0.4f, cy + s * 0.12f);
                    face.close();
                    c.drawPath(face, line);
                    c.drawCircle(cx - s * 0.18f,
                            cy - s * 0.02f, s * 0.055f, dot);
                    c.drawCircle(cx + s * 0.18f,
                            cy - s * 0.02f, s * 0.055f, dot);
                    c.drawCircle(cx, cy + s * 0.34f,
                            s * 0.05f, dot);
                    break;
                }
            }
        }
    }
}

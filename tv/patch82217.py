import re
def sub(path, old, new, n=1):
    s=open(path,encoding='utf-8').read()
    assert old in s, (path, old[:80])
    open(path,'w',encoding='utf-8').write(s.replace(old,new,n))

H='src/com/hg/tvmovie/HgHomeActivity.java'
G='src/com/hg/tvmovie/Glass.java'
U='src/com/hg/tvmovie/UpdateChecker.java'
T='src/com/hg/tvmovie/TmdbArt.java'

# Glass focus text color
sub(G, "    public static int accent2() { return THEMES[themeIdx][4]; }",
"""    public static int accent2() { return THEMES[themeIdx][4]; }

    /** v8.22.17: text on rowFocused (accent gradient) must
     *  contrast -- white on yellow accent was invisible
     *  (filter 确定 button). Dark text on light accents. */
    public static int focusTextColor() {
        int c = accent1();
        double lum = 0.299 * ((c >> 16) & 0xFF)
                + 0.587 * ((c >> 8) & 0xFF) + 0.114 * (c & 0xFF);
        return lum > 140 ? 0xFF201408 : 0xFFFFFFFF;
    }""")

# TmdbArt Meta.origin
sub(T, 'rating = "", genres = "", logo = "", mediaType = "";',
    'rating = "", genres = "", logo = "", mediaType = "", origin = "";')
sub(T, "                out.genres = genreNames(m.get(\"genre_ids\"));",
"""                out.genres = genreNames(m.get(\"genre_ids\"));
                Object oc = m.get("origin_country");
                if (oc instanceof java.util.List) {
                    StringBuilder ob = new StringBuilder();
                    for (Object x : (java.util.List<?>) oc)
                        ob.append(x).append(' ');
                    out.origin = ob.toString().trim();
                }""")

# ---- strict filterMatch: replace whole method ----
s=open(H,encoding='utf-8').read()
start=s.index('    private boolean filterMatch(Cms.Vod v, int[] sel) {')
end=s.index('    private static int parseYear', start)
new_method='''    private boolean filterMatch(Cms.Vod v, int[] sel) {
        // v8.22.17 boss: 筛选完全不准 (2022/动作/内地 came back
        // wrong). Root: v8.22.16 let UNKNOWN fields pass, so
        // most rows (name/pic/remarks only) matched anything.
        // Now 宁可少不可错: every selected criterion needs
        // POSITIVE evidence -- vod fields or identity-checked
        // TMDB meta (exact title + year gate in pickMeta).
        // Unknown = excluded. Confirm first batch-enriches
        // missing meta (filterEnrichThenApply) so strictness
        // does not collapse to near-zero.
        String[][] g = filterGroups();
        TmdbArt.Meta meta = tmdbMetaFor(v.name, v.year);
        if (meta == null && (v.year == null || v.year.isEmpty()))
            meta = tmdbMetaFor(v.name, "");
        if (sel[0] > 0) {  // year: vod_year or meta year only
            int y = parseYear(v.year);
            if (y == 0 && meta != null) y = parseYear(meta.year);
            if (y == 0) return false;
            boolean ok;
            if (sel[0] <= 6) ok = y == 2027 - sel[0];
            else if (sel[0] == 7) ok = y >= 2016 && y <= 2020;
            else if (sel[0] == 8) ok = y >= 2011 && y <= 2015;
            else if (sel[0] == 9) ok = y >= 2006 && y <= 2010;
            else if (sel[0] == 10) ok = y >= 2001 && y <= 2005;
            else ok = y <= 2000;
            if (!ok) return false;
        }
        if (sel[1] > 0) {  // genre: meta genres / typeName only,
            // never title or synopsis keywords
            String hay = (meta == null ? "" : meta.genres) + " "
                    + (isGenreText(v.typeName) ? v.typeName : "");
            if (hay.trim().isEmpty()) return false;
            if (!genreHit(hay, g[1][sel[1]])) return false;
        }
        if (sel[2] > 0) {  // area: vod area/lang/typeName or
            // TMDB origin_country codes
            String a = (v.area == null ? "" : v.area) + " "
                    + (v.lang == null ? "" : v.lang) + " "
                    + (v.typeName == null ? "" : v.typeName) + " "
                    + originText(meta == null ? "" : meta.origin);
            Boolean ok = areaHit(a, g[2][sel[2]]);
            if (ok == null || !ok) return false;
        }
        if (sel[3] > 0) {  // rating: known score required
            double sc = parseScore(v.score);
            if (meta != null)
                sc = Math.max(sc, parseScore(meta.rating));
            String db = doubanRatingFor(v, v);
            if (db != null) sc = Math.max(sc, parseScore(db));
            if (sc <= 0 || sc < 10 - sel[3]) return false;
        }
        if (sel[4] > 0) {  // clarity: explicit tag required
            String hay = ((v.remarks == null ? "" : v.remarks)
                    + " " + (v.name == null ? "" : v.name))
                    .toUpperCase(Locale.US);
            boolean has4k = hay.contains("4K")
                    || hay.contains("2160");
            boolean has1080 = has4k || hay.contains("1080");
            boolean has720 = hay.contains("720");
            boolean hasHd = has1080 || has720
                    || hay.contains("HD") || hay.contains("高清");
            boolean ok;
            switch (g[4][sel[4]]) {
                case "4K": ok = has4k; break;
                case "1080P": ok = has1080; break;
                case "720P": ok = has720 || has1080; break;
                default: ok = hasHd;
            }
            if (!ok) return false;
        }
        return true;
    }

    /** TMDB origin codes -> area words areaHit understands. */
    private static String originText(String codes) {
        if (codes == null || codes.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String c : codes.split(" ")) {
            switch (c) {
                case "CN": b.append("内地 "); break;
                case "HK": b.append("香港 "); break;
                case "TW": b.append("台湾 "); break;
                case "JP": b.append("日本 "); break;
                case "KR": b.append("韩国 "); break;
                case "TH": b.append("泰国 "); break;
                case "US": b.append("美国 "); break;
                case "GB": b.append("英国 "); break;
                case "FR": b.append("法国 "); break;
                case "DE": b.append("德国 "); break;
                case "CA": b.append("加拿大 "); break;
                case "ES": b.append("西班牙 "); break;
                case "RU": b.append("俄罗斯 "); break;
                case "IN": b.append("印度 "); break;
                default: break;
            }
        }
        return b.toString();
    }

'''
s=s[:start]+new_method+s[end:]
open(H,'w',encoding='utf-8').write(s)

# narrow genre synonyms (strict)
s=open(H,encoding='utf-8').read()
start=s.index('    private static boolean genreHit')
end=s.index('    /** null = area unknown', start)
s=s[:start]+'''    private static boolean genreHit(String hay, String want) {
        if (hay.contains(want)) return true;
        // only true equivalences, no loose neighbours
        // （悬疑≠犯罪， 科幻≠奇幻， 自然≠纪录 removed v8.22.17)
        switch (want) {
            case "搞笑": return hay.contains("喜剧");
            case "恋爱": return hay.contains("爱情");
            case "热血": return hay.contains("动作");
            default: return false;
        }
    }

'''+s[end:]
# area: 内地 must not match 中国香港/中国台湾
s=s.replace('''            case "内地": case "国漫":
                return a.contains("内地") || a.contains("大陆")
                        || a.contains("中国");''',
'''            case "内地": case "国漫":
                if (a.contains("内地") || a.contains("大陆"))
                    return true;
                return a.contains("中国")
                        && !a.contains("香港")
                        && !a.contains("台湾");''')
open(H,'w',encoding='utf-8').write(s)

# ---- filter buttons: fixed height, visible text ----
sub(H, """        for (TextView b : new TextView[]{filterResetBtn,
                filterOkBtn}) {
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(44), dp(11), dp(44), dp(11));
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);""",
"""        for (TextView b : new TextView[]{filterResetBtn,
                filterOkBtn}) {
            // v8.22.17 boss photo: button text gone -- row was
            // squeezed flat by the tall panel (text clipped)
            // and white-on-yellow focus washed out. Fixed
            // height + no font padding + contrast text color.
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setIncludeFontPadding(false);
            b.setPadding(dp(44), 0, dp(44), 0);
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            dp(48));""")
sub(H, """            filterResetBtn.setBackground(rf
                    ? Glass.rowFocused(this, 22)
                    : Glass.pill(this, 22));
            filterOkBtn.setBackground(of
                    ? Glass.rowFocused(this, 22)
                    : Glass.chipSelected(this, 22));""",
"""            filterResetBtn.setText("重置");
            filterOkBtn.setText("确定");
            filterResetBtn.setBackground(rf
                    ? Glass.rowFocused(this, 22)
                    : Glass.pill(this, 22));
            filterOkBtn.setBackground(of
                    ? Glass.rowFocused(this, 22)
                    : Glass.chipSelected(this, 22));
            filterResetBtn.setTextColor(rf
                    ? Glass.focusTextColor() : 0xFFFFFFFF);
            filterOkBtn.setTextColor(of
                    ? Glass.focusTextColor() : 0xFFFFFFFF);""")
# focused chip text contrast too
sub(H, "                chip.setTextColor(Glass.themed(0xFFFFFFFF));",
    "                chip.setTextColor(foc\n                        ? Glass.focusTextColor()\n                        : 0xFFFFFFFF);")
# moreBtn focused text contrast (audit same class)
sub(H, """        moreBtn.setBackground(focusZone == 7
                ? Glass.rowFocused(this, 20)
                : Glass.pill(this, 20));""",
"""        moreBtn.setBackground(focusZone == 7
                ? Glass.rowFocused(this, 20)
                : Glass.pill(this, 20));
        moreBtn.setTextColor(focusZone == 7
                ? Glass.focusTextColor() : 0xFFFFFFFF);""")

# ---- enrich-then-apply on confirm ----
sub(H, """        // count first: never apply an empty result silently
        Row r = rows.get(0);
        List<Cms.Vod> base = r.allVods != null
                ? r.allVods : r.vods;
        int hit = 0;
        for (Cms.Vod v : base)
            if (filterMatch(v, filterPending)) hit++;
        if (hit == 0) {
            toast("当前已加载内容里没有符合的，换个条件试试");
            return;
        }
        final int[] applied = filterPending.clone();
        final int hitF = hit;
        closeFilterPanel(false, () -> {
            filterApplied.put(type, applied);
            colIdx = 0;
            renderRows();
            enterPosters(true);
            toast("已筛选出 " + hitF + " 部");
        }, true);""",
"""        // v8.22.17 strict filter needs evidence: batch-enrich
        // missing TMDB meta for the whole row first, then
        // count/apply. Never apply an empty result silently.
        final int[] applied = filterPending.clone();
        toast("正在核对筛选条件…");
        filterEnrichThenApply(type, applied);""")

# add enrich method before searchKey
sub(H, "    private boolean searchKey(int code) {",
"""    private void filterEnrichThenApply(String type, int[] applied) {
        Row r = rows.get(0);
        List<Cms.Vod> base = new ArrayList<>(
                r.allVods != null ? r.allVods : r.vods);
        List<String[]> need = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Cms.Vod v : base) {
            String key = v.name + "|" + v.year;
            if (tmdbMetaFor(v.name, v.year) == null
                    && seen.add(key))
                need.add(new String[]{v.name,
                        v.year == null ? "" : v.year});
        }
        Runnable apply = () -> {
            int hit = 0;
            for (Cms.Vod v : base)
                if (filterMatch(v, applied)) hit++;
            if (hit == 0) {
                toast("没有完全符合的，换个条件试试");
                return;
            }
            final int hitF = hit;
            closeFilterPanel(false, () -> {
                filterApplied.put(type, applied);
                colIdx = 0;
                renderRows();
                enterPosters(true);
                toast("已筛选出 " + hitF + " 部");
            }, true);
        };
        if (need.isEmpty()) { apply.run(); return; }
        bg.execute(() -> {
            for (int i = 0; i < need.size(); i += 12) {
                List<String[]> chunk = need.subList(i,
                        Math.min(need.size(), i + 12));
                try {
                    TmdbArt.BatchResult br = TmdbArt.fetchBatch(
                            new ArrayList<>(chunk), true, false,
                            TmdbArt.effectiveKey(store.tmdbKey()));
                    if (br != null && br.items != null)
                        for (TmdbArt.BatchItem b : br.items)
                            if (b.meta != null && !b.meta.isEmpty())
                                tmdbMetaCache.put(
                                        b.title + "|" + b.year,
                                        b.meta);
                } catch (Throwable ignored) {}
            }
            main.post(apply);
        });
    }

    private boolean searchKey(int code) {""")

# ---- UpdateChecker triple delta ----
sub(U, """        public String deltaBaseSha256 = "";
        public long b64Size;  // total base64 text bytes""",
"""        public String deltaBaseSha256 = "";
        // v8.22.17 triple delta (boss): universal/32/64 each
        // own patch; updater picks by installed-APK hash.
        // Legacy delta* fields duplicate the 32-bit patch so
        // v8.22.16-32 (boss TV) can still delta-upgrade.
        public String deltaAllUrl = "", delta32Url = "",
                delta64Url = "";
        public long deltaAllSize, delta32Size, delta64Size;
        public String deltaAllSha256 = "", delta32Sha256 = "",
                delta64Sha256 = "";
        public String deltaAllBaseSha256 = "",
                delta32BaseSha256 = "", delta64BaseSha256 = "";
        public String deltaAllTargetSha256 = "",
                delta32TargetSha256 = "",
                delta64TargetSha256 = "";
        public long b64Size;  // total base64 text bytes""")
sub(U, """        if (!info.deltaUrl.isEmpty()
                && !info.deltaUrl.startsWith("https://")) {
            info.deltaUrl = ""; // ignore bad delta, full fallback
        }""",
"""        if (!info.deltaUrl.isEmpty()
                && !info.deltaUrl.startsWith("https://")) {
            info.deltaUrl = ""; // ignore bad delta, full fallback
        }
        info.deltaAllUrl = extractString(json, "deltaAllUrl");
        info.delta32Url = extractString(json, "delta32Url");
        info.delta64Url = extractString(json, "delta64Url");
        info.deltaAllSize = extractLong(json, "deltaAllSize");
        info.delta32Size = extractLong(json, "delta32Size");
        info.delta64Size = extractLong(json, "delta64Size");
        info.deltaAllSha256 = extractString(json, "deltaAllSha256");
        info.delta32Sha256 = extractString(json, "delta32Sha256");
        info.delta64Sha256 = extractString(json, "delta64Sha256");
        info.deltaAllBaseSha256 =
                extractString(json, "deltaAllBaseSha256");
        info.delta32BaseSha256 =
                extractString(json, "delta32BaseSha256");
        info.delta64BaseSha256 =
                extractString(json, "delta64BaseSha256");
        info.deltaAllTargetSha256 =
                extractString(json, "deltaAllTargetSha256");
        info.delta32TargetSha256 =
                extractString(json, "delta32TargetSha256");
        info.delta64TargetSha256 =
                extractString(json, "delta64TargetSha256");""")

# select variant in downloadVerified
sub(U, """            File installedApk) throws IOException {
        if (canDelta(info, currentVc, installedApk)
                && verifySha256(installedApk, info.deltaBaseSha256)) {""",
"""            File installedApk) throws IOException {
        // v8.22.17: pick the delta whose base hash equals the
        // installed APK (universal/32/64). No match while a
        // delta is offered for this vc -> tell user to install
        // manually; NEVER fall through to unpublished parts
        // (that was the v8.22.16 404).
        String[] variant = pickDeltaVariant(info, currentVc,
                installedApk);
        if (variant != null) {
            info.deltaUrl = variant[0];
            info.deltaSize = Long.parseLong(variant[1]);
            info.deltaSha256 = variant[2];
            info.deltaBaseSha256 = variant[3];
            expectedSha256 = variant[4];
        } else if (info != null
                && info.deltaFromVc == currentVc
                && currentVc > 0
                && (!info.deltaAllUrl.isEmpty()
                    || !info.delta32Url.isEmpty()
                    || !info.delta64Url.isEmpty()
                    || !info.deltaUrl.isEmpty())) {
            throw new IOException("当前安装包没有对应的增量包，"
                    + "请到 zero-tv-aco.pages.dev 手动下载安装");
        }
        if (canDelta(info, currentVc, installedApk)
                && verifySha256(installedApk, info.deltaBaseSha256)) {""")

# add pickDeltaVariant after canDelta
sub(U, "    private static long readVarint(InputStream in) throws IOException {",
"""    /** {url,size,sha,baseSha,targetSha} of the variant whose
     *  base hash matches the installed APK, else null. */
    static String[] pickDeltaVariant(Info info, int currentVc,
            File installedApk) {
        if (info == null || info.deltaFromVc != currentVc
                || currentVc <= 0 || installedApk == null
                || !installedApk.isFile()) return null;
        String[][] vs = {
            {info.deltaAllUrl, "" + info.deltaAllSize,
             info.deltaAllSha256, info.deltaAllBaseSha256,
             info.deltaAllTargetSha256},
            {info.delta32Url, "" + info.delta32Size,
             info.delta32Sha256, info.delta32BaseSha256,
             info.delta32TargetSha256},
            {info.delta64Url, "" + info.delta64Size,
             info.delta64Sha256, info.delta64BaseSha256,
             info.delta64TargetSha256},
            {info.deltaUrl, "" + info.deltaSize,
             info.deltaSha256, info.deltaBaseSha256, info.sha256}};
        for (String[] v : vs) {
            if (v[0] != null && v[0].startsWith("https://")
                    && isSha256Hex(v[2]) && isSha256Hex(v[3])
                    && isSha256Hex(v[4])
                    && verifySha256(installedApk, v[3]))
                return v;
        }
        return null;
    }

    private static long readVarint(InputStream in) throws IOException {""")
print("patched")

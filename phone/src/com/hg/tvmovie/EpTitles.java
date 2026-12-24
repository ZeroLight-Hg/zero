package com.hg.tvmovie;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
* v3.39 boss: 真实集名匹配改严. Domestic platform results
* (danmaku cloud aggregate of 腾讯/爱奇艺/优酷/芒果/B站)
* are accepted ONLY when the returned show title, after
* normalisation, is exactly the current show title; year
* and season are cross-checked whenever either side states
* them. Anything doubtful yields no titles at all -- a
* missing episode name is fine, another show's episode
* name under this show is not (对不上宁可不显示).
*
* Returned animeTitle looks like
* 庆余年第二季(2024)【电视剧】from tencent
* 狂飙(2023)【电视剧】from iqiyi
* and episodeTitle like
* 【qq】 庆余年第二季 第1集 范闲死讯传遍全城
* 【qiyi】 狂飙第1集 指导组入驻京海调查
* 【qq】 第1集 (no real name -> skipped)
* Trailers/extras carry no 第N集 marker and are skipped.
*/
final class EpTitles {
private EpTitles() {}

private static final Pattern YEAR =
Pattern.compile("(19|20)\\d{2}");
private static final Pattern SEASON_CN = Pattern.compile(
"第\\s*([0-9一二三四五六七八九十]+)\\s*季");
private static final Pattern SEASON_EN = Pattern.compile(
"(?i)\\bseason\\s*(\\d{1,2})\\b|\\bs(\\d{1,2})\\s*e\\d+\\b");
private static final Pattern EP_MARK = Pattern.compile(
"第\\s*(\\d{1,4})\\s*[集话期]\\s*[：:·\\-—_]*\\s*(.*)$");

/** Parse one search/episodes response body. Returns
* episode number -> real episode title, or empty map
* when no candidate passes the strict checks. */
static Map<Integer, String> parse(String body,
String title, String year) {
Map<Integer, String> empty = new HashMap<>();
try {
if (body == null || title == null) return empty;
String wantYear = firstYear(year);
if (wantYear.isEmpty()) wantYear = firstYear(title);
int wantSeason = seasonOf(title);
String want = norm(stripSeasonYear(title));
if (want.isEmpty()) return empty;

Map<String, Object> root =
Json.asMap(Json.parse(body));
List<Object> animes = root == null? null
: Json.asList(root.get("animes"));
if (animes == null) return empty;

Map<Integer, String> best = null;
int bestScore = -1;
// Distinct known years among otherwise-exact
// candidates that carry real titles. When the
// current year is unknown and two different
// years both match the name, we cannot tell
// which show this is -> show nothing.
Set<String> exactYears = new HashSet<>();
boolean exactUnknownYear = false;

for (Object ao: animes) {
Map<String, Object> a = Json.asMap(ao);
if (a == null) continue;
String at = Json.str(a, "animeTitle");
if (at == null || at.trim().isEmpty()) continue;
String candYear = firstYear(at);
int candSeason = seasonOf(at);
String cand = norm(stripSeasonYear(
stripPlatform(at)));
if (!cand.equals(want)) continue;
// Season: stated on either side must agree.
// Current title silent + candidate season>=2
// is a different season of the show, reject;
// candidate 第一季 / silent is the base show.
if (wantSeason > 0) {
if (candSeason!= wantSeason) continue;
} else if (candSeason > 1) {
continue;
}
// Year: both stated must agree exactly.
if (!wantYear.isEmpty()
&&!candYear.isEmpty()
&&!wantYear.equals(candYear))
continue;

List<Object> eps =
Json.asList(a.get("episodes"));
if (eps == null) continue;
Map<Integer, String> titles = new HashMap<>();
for (Object eo: eps) {
Map<String, Object> e = Json.asMap(eo);
if (e == null) continue;
String et = Json.str(e, "episodeTitle");
if (et == null) continue;
Matcher m = EP_MARK.matcher(et.trim());
if (!m.find()) continue;
String real = m.group(2).trim();
if (!isRealTitle(real, want)) continue;
int no;
try {
no = Integer.parseInt(m.group(1));
} catch (Throwable t) { continue;}
if (no <= 0 || no > 2000) continue;
if (!titles.containsKey(no))
titles.put(no, real);
}
if (titles.isEmpty()) continue;

if (!candYear.isEmpty())
exactYears.add(candYear);
else
exactUnknownYear = true;

// Prefer a year-confirmed candidate, then
// the one carrying the most real titles.
// Single candidate only: never merge titles
// across platforms/shows.
int score = titles.size()
+ (!wantYear.isEmpty()
&& wantYear.equals(candYear)
? 100000: 0);
if (score > bestScore) {
bestScore = score;
best = titles;
}
}

if (best == null) return empty;
// Ambiguity guard: current year unknown but the
// exact name exists in 2+ different years (or a
// known year plus an unknown-year namesake that
// could be yet another year) -> cannot confirm
// which show, show nothing.
if (wantYear.isEmpty() && (exactYears.size() > 1 || (exactYears.size() == 1 && exactUnknownYear))) return empty;
return best;
} catch (Throwable t) {
return empty;
}
}

private static boolean isRealTitle(String real,
String wantNorm) {
if (real == null) return false;
String r = real.trim();
if (r.isEmpty() || r.length() > 80) return false;
if (r.contains("待解析")) return false;
if (r.matches("\\d+")) return false;
// Remainder that is just the show name again, or
// another 第N集 marker, is not a real title.
if (norm(stripSeasonYear(r)).equals(wantNorm))
return false;
if (EP_MARK.matcher(r).matches()) return false;
return true;
}

/** Drop "【电视剧】from tencent" style suffixes. */
private static String stripPlatform(String s) {
String t = s == null? "": s.trim();
t = t.replaceAll("(?i)\\s*from\\s*\\S+\\s*$", "");
t = t.replaceAll("【[^】]*】\\s*$", "");
return t.trim();
}

/** Remove season marker and parenthesised year so the
* bare show names can be compared exactly. Other
* qualifiers (特别版, 之xxx, 前传...) stay, so those
* candidates correctly fail the exact match. */
private static String stripSeasonYear(String s) {
String t = s == null? "": s;
t = SEASON_CN.matcher(t).replaceAll("");
t = SEASON_EN.matcher(t).replaceAll("");
t = t.replaceAll("[（(]\\s*(19|20)\\d{2}\\s*[)）]", "");
t = t.replaceAll("[（(]\\s*N/A\\s*[)）]", "");
return t.trim();
}

/** Normalise for exact comparison: lowercase, drop
* whitespace and punctuation, unify full-width. */
static String norm(String s) {
if (s == null) return "";
StringBuilder sb = new StringBuilder();
for (int i = 0; i < s.length(); i++) {
char c = s.charAt(i);
if (c >= '！' && c <= '～') c = (char) (c - 0xFEE0);
if (Character.isWhitespace(c)) continue;
if ("·:：-—_.,，。!！?？'\"“”‘’《》[]()（）/\\|&+~～"
.indexOf(c) >= 0) continue;
sb.append(Character.toLowerCase(c));
}
return sb.toString();
}

private static String firstYear(String s) {
if (s == null) return "";
Matcher m = YEAR.matcher(s);
return m.find()? m.group(): "";
}

/** Season number stated in a title, 0 when silent. */
static int seasonOf(String s) {
if (s == null) return 0;
Matcher m = SEASON_CN.matcher(s);
if (m.find()) return cnNum(m.group(1));
m = SEASON_EN.matcher(s);
if (m.find()) {
String g = m.group(1)!= null
? m.group(1): m.group(2);
try { return Integer.parseInt(g);}
catch (Throwable t) { return 0;}
}
return 0;
}

private static int cnNum(String s) {
if (s == null || s.isEmpty()) return 0;
try { return Integer.parseInt(s);}
catch (Throwable ignored) {}
String digits = "零一二三四五六七八九";
if (s.equals("十")) return 10;
int ten = s.indexOf('十');
if (ten >= 0) {
int hi = ten == 0? 1
: digits.indexOf(s.charAt(ten - 1));
int lo = ten == s.length() - 1? 0
: digits.indexOf(s.charAt(ten + 1));
if (hi < 0 || lo < 0) return 0;
return hi * 10 + lo;
}
if (s.length() == 1) {
int v = digits.indexOf(s.charAt(0));
return v < 0? 0: v;
}
return 0;
}
}

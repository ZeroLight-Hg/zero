import zipfile, struct, subprocess, os
# Zero phone v2.9: shell = TV v8.11 APK (same shell as phone v1.2). Binary manifest patch:
#  - package com.hg.tvmovie -> com.hg.tvmovie.phone (exact string;
#    activity/provider CLASS names keep com.hg.tvmovie.*)
#  - permission + provider authorities -> .phone variants
#    (cast/stop action strings kept: base code hardcodes them)
#  - launcher activity HgHomeActivity -> PhoneActivity, portrait
#  - versionName 8.11 -> 2.4, versionCode 67 -> 7 (phone v2.2 was 6/2.2)
#  - app label (resources.arsc) -> Zero; launcher/round/banner icons
#    -> TV-identical orange logo assets (logo/zero_7_*); in-app
#    7 colorways added as assets/zero_logo_1..7.png
#  - LEANBACK_LAUNCHER category -> DEFAULT
# design_width/height meta stay 960x540 on purpose: PhoneActivity
# sizes in px (width/360) so detail/player density is untouched.
src = "../../../goals/tv-movie-shell/files/TvMovie-v8.11.apk"
out = "unsigned.apk"

REPL = {
    "com.hg.tvmovie": "com.hg.tvmovie.phone",
    "8.11": "3.41",
    "com.hg.tvmovie.HgHomeActivity": "com.hg.tvmovie.VodActivity",
    "com.hg.tvmovie.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION":
        "com.hg.tvmovie.phone.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "com.hg.tvmovie.fileprovider": "com.hg.tvmovie.phone.fileprovider",
    "com.hg.tvmovie.provider": "com.hg.tvmovie.phone.provider",
    "com.hg.tvmovie.androidx-startup":
        "com.hg.tvmovie.phone.androidx-startup",
    "com.hg.tvmovie.customactivityoncrashinitprovider":
        "com.hg.tvmovie.phone.customactivityoncrashinitprovider",
    "com.hg.tvmovie.autosize-init-provider":
        "com.hg.tvmovie.phone.autosize-init-provider",
    "android.intent.category.LEANBACK_LAUNCHER":
        "android.intent.category.DEFAULT",
}

def patch_manifest(data):
    data = bytearray(data)
    typ, hdr, size = struct.unpack_from("<HHI", data, 8)
    assert typ == 0x1
    scount, stylecount, flags, sstart, stylesstart = \
        struct.unpack_from("<IIIII", data, 16)
    assert stylecount == 0 and not (flags & 0x100)
    offsets = [struct.unpack_from("<I", data, 8 + hdr + i * 4)[0]
               for i in range(scount)]
    def getstr(i):
        p = 8 + sstart + offsets[i]
        ln = struct.unpack_from("<H", data, p)[0]; p += 2
        if ln & 0x8000:
            ln = ((ln & 0x7fff) << 16) | \
                struct.unpack_from("<H", data, p)[0]; p += 2
        return bytes(data[p:p + ln * 2]).decode("utf-16-le")
    strings = [getstr(i) for i in range(scount)]
    for old in REPL:
        assert old in strings, "missing string " + old
    strings = [REPL.get(s, s) for s in strings]
    # v3.32 boss: icon kept running around. Alias
    # declarations removed entirely (were 7 disabled
    # PhoneAlias entries + LauncherFixReceiver): even
    # disabled aliases + runtime converge broadcasts
    # made OriginOS reshuffle the desktop icon. Only
    # the normal VodActivity MAIN/LAUNCHER entry with
    # the fixed orange-red icon remains.
    ALIAS_STRINGS = ["supportsPictureInPicture", "Zero"]
    for extra in ALIAS_STRINGS:
        if extra not in strings: strings.append(extra)
    body = bytearray()
    new_offsets = []
    for s in strings:
        new_offsets.append(len(body))
        enc = s.encode("utf-16-le")
        ln = len(s)
        if ln < 0x8000:
            body += struct.pack("<H", ln)
        else:
            body += struct.pack("<HH", 0x8000 | (ln >> 16), ln & 0xffff)
        body += enc + b"\x00\x00"
    while len(body) % 4:
        body += b"\x00"
    new_sstart = hdr + len(strings) * 4
    new_size = new_sstart + len(body)
    pool = bytearray()
    pool += struct.pack("<HHI", typ, hdr, new_size)
    pool += struct.pack("<IIIII", len(strings), 0, flags, new_sstart, 0)
    assert len(pool) == hdr
    for o in new_offsets:
        pool += struct.pack("<I", o)
    pool += body
    assert len(pool) == new_size
    rest = bytes(data[8 + size:])
    out_data = bytearray(data[:8]) + pool + rest
    struct.pack_into("<I", out_data, 4, len(out_data))

    idx = {s: i for i, s in enumerate(strings)}
    # v3.10 boss: 重装/覆盖更新丢接口 -- allowBackup
    # was false, so Android/Vivo backup never kept
    # prefs+DB. Flip the application attr to true.
    if "allowBackup" in idx:
        ab_i = idx["allowBackup"]
        pos = 8; ab_done = 0
        while pos + 8 <= len(out_data):
            ctype, chdr, csize = struct.unpack_from("<HHI", out_data, pos)
            if csize <= 0: break
            if ctype == 0x0102:
                astart, asize, acount = struct.unpack_from(
                    "<HHH", out_data, pos + 24)
                for a in range(acount):
                    ap = pos + 16 + astart + a * asize
                    ans, aname, araw = struct.unpack_from(
                        "<III", out_data, ap)
                    if aname == ab_i:
                        struct.pack_into("<I", out_data,
                                         ap + 16, 0xFFFFFFFF)
                        ab_done += 1
            pos += csize
        print("allowBackup patched", ab_done)
        assert ab_done == 1
    name_i = idx["name"]
    orient_i = idx["screenOrientation"]
    vc_i = idx["versionCode"]
    phone_i = idx["com.hg.tvmovie.VodActivity"]
    video_i = idx.get("com.hg.tvmovie.HgVideoActivity", -1)

    # walk AXML chunks; patch versionCode and PhoneActivity orientation
    vc_done = orient_done = 0
    pos = 8
    while pos + 8 <= len(out_data):
        ctype, chdr, csize = struct.unpack_from("<HHI", out_data, pos)
        if csize <= 0:
            break
        if ctype == 0x0102:  # start element
            # header: line(4) comment(4) ns(4) name(4) attrStart(2)
            # attrSize(2) attrCount(2) idIdx(2) classIdx(2) styleIdx(2)
            attr_start, attr_size, attr_count = struct.unpack_from(
                "<HHH", out_data, pos + 8 + 16)
            attrs = []
            for a in range(attr_count):
                ap = pos + 16 + attr_start + a * attr_size
                ans, aname, araw = struct.unpack_from(
                    "<III", out_data, ap)
                asz, res0, adt, aval = struct.unpack_from(
                    "<HBBI", out_data, ap + 12)
                attrs.append((ap, aname, araw, adt, aval))
            elem_name_val = None
            for ap, aname, araw, adt, aval in attrs:
                if aname == name_i and araw != 0xFFFFFFFF:
                    elem_name_val = araw
                if aname == vc_i and adt == 0x10 and aval == 67:
                    struct.pack_into("<I", out_data, ap + 16, 160)
                    vc_done += 1
            if elem_name_val in (phone_i, video_i):
                for ap, aname, araw, adt, aval in attrs:
                    if aname == orient_i:
                        struct.pack_into("<I", out_data, ap + 16, 1)
                        orient_done += 1
        pos += csize
    print("vc patched", vc_done, "orientation patched", orient_done)
    assert vc_done == 1 and orient_done >= 1
    # --- v2.13 launcher icon follows theme: 7 activity-aliases
    idx = {s: i for i, s in enumerate(strings)}
    # resource map: extend to string count, targetActivity id
    pos = 8
    while pos + 8 <= len(out_data):
        ctype, chdr, csize = struct.unpack_from("<HHI", out_data, pos)
        if ctype == 0x0180:
            old = [struct.unpack_from("<I", out_data, pos + 8 + i * 4)[0]
                   for i in range((csize - 8) // 4)]
            newmap = old + [0] * (len(strings) - len(old))
            # v2.14 ROOT CAUSE of 7 desktop icons + icon never
            # changing: appended alias attr names had resource
            # id 0 in the map, so Android ignored enabled/icon/
            # label/name on every alias -> all 7 enabled with
            # the default icon. Map every attr the aliases use
            # to its real android.R.attr id (verified against
            # the base manifest resource map).
            for aname, aid in (("label", 0x01010001),
                    ("icon", 0x01010002), ("name", 0x01010003),
                    ("enabled", 0x0101000e),
                    ("exported", 0x01010010),
                    ("roundIcon", 0x0101052c),
                    ("supportsPictureInPicture", 0x010104f7)):
                if aname in idx: newmap[idx[aname]] = aid
            chunk = struct.pack("<HHI", 0x0180, 8, 8 + len(newmap) * 4)
            chunk += b"".join(struct.pack("<I", x) for x in newmap)
            out_data[pos:pos + csize] = chunk
            break
        pos += csize
    # v3.32 boss: NO activity-alias, NO launcher-fix
    # receiver inserted. VodActivity (renamed from
    # HgHomeActivity above) is the single normal
    # MAIN/LAUNCHER entry; nothing at runtime touches
    # component-enabled states or pinned shortcuts,
    # so the desktop icon position stays put across
    # cover upgrades.
    NS = idx["http://schemas.android.com/apk/res/android"]
    # v2.29 boss: PiP small window. HgVideoActivity gets
    # android:supportsPictureInPicture=true (attr id
    # 0x010104f7 in resource map above; configChanges
    # 0xd80 already covers orientation/screenSize/
    # smallestScreenSize/screenLayout, app resizeable=true).
    pos = 8; pip_done = 0
    while pos + 8 <= len(out_data):
        ctype, chdr, csize = struct.unpack_from("<HHI", out_data, pos)
        if csize <= 0: break
        if ctype == 0x0102:
            astart, asize, acount = struct.unpack_from(
                "<HHH", out_data, pos + 24)
            is_video = False
            for a in range(acount):
                ap = pos + 16 + astart + a * asize
                ans, aname, araw = struct.unpack_from(
                    "<III", out_data, ap)
                if aname == name_i and araw == video_i:
                    is_video = True
            if is_video:
                new_attr = struct.pack(
                    "<IIIHBBI", NS,
                    idx["supportsPictureInPicture"],
                    0xFFFFFFFF, 8, 0, 0x12, 0xFFFFFFFF)
                at = pos + 16 + astart + acount * asize
                out_data[at:at] = new_attr
                struct.pack_into("<I", out_data, pos + 4,
                                 csize + 20)
                struct.pack_into("<H", out_data, pos + 28,
                                 acount + 1)
                pip_done += 1
                break
        pos += csize
    print("pip attr patched", pip_done)
    assert pip_done == 1
    struct.pack_into("<I", out_data, 4, len(out_data))
    return bytes(out_data)

def patch_arsc(data):
    # global value string pool (utf8): app_name -> Zero
    typ, hdr, size = struct.unpack_from("<HHI", data, 12)
    assert typ == 0x1
    scount, stylecount, flags, sstart, stylesstart = \
        struct.unpack_from("<IIIII", data, 20)
    assert flags & 0x100  # utf8 pool
    offsets = [struct.unpack_from("<I", data, 12 + hdr + i * 4)[0]
               for i in range(scount)]
    def getstr(i):
        p = 12 + sstart + offsets[i]
        cl = data[p]; p += 1
        if cl & 0x80:
            cl = ((cl & 0x7f) << 8) | data[p]; p += 1
        bl = data[p]; p += 1
        if bl & 0x80:
            bl = ((bl & 0x7f) << 8) | data[p]; p += 1
        return data[p:p + bl].decode("utf-8", "surrogatepass")
    strings = [getstr(i) for i in range(scount)]
    replaced = sum(1 for s in strings
                   if s in ("\u6781\u7b80\u5f71\u89c6",
                            "\u6975\u7c21\u5f71\u8996"))
    print("arsc label strings replaced", replaced)
    assert replaced >= 1
    strings = ["Zero" if s in ("\u6781\u7b80\u5f71\u89c6",
                               "\u6975\u7c21\u5f71\u8996") else s
               for s in strings]
    body = bytearray(); new_offsets = []
    for s in strings:
        new_offsets.append(len(body))
        enc = s.encode("utf-8", "surrogatepass")
        for ln in (len(s), len(enc)):
            if ln < 0x80:
                body.append(ln)
            else:
                body += bytes([0x80 | (ln >> 8), ln & 0xff])
        body += enc + b"\x00"
    while len(body) % 4:
        body += b"\x00"
    new_sstart = hdr + len(strings) * 4
    new_size = new_sstart + len(body)
    pool = bytearray(struct.pack("<HHI", typ, hdr, new_size))
    pool += struct.pack("<IIIII", len(strings), 0, flags, new_sstart, 0)
    for o in new_offsets:
        pool += struct.pack("<I", o)
    pool += body
    out = bytearray(data[:12]) + pool + bytearray(data[12 + size:])
    struct.pack_into("<I", out, 4, len(out))
    return bytes(out)

# TV-identical logo assets (boss #7 orange default), same
# replacement map as the TV build's package.py.
REPLACE = {
 "res/9w.png": "logo/zero_7_48.png", "res/yn.png": "logo/zero_7_72.png",
 "res/FS.png": "logo/zero_7_96.png", "res/RJ.png": "logo/zero_7_144.png",
 "res/o-.png": "logo/zero_7_192.png",
 "res/zR.png": "logo/zero_7_48.png", "res/8c.png": "logo/zero_7_72.png",
 "res/wb.png": "logo/zero_7_96.png", "res/fO.png": "logo/zero_7_144.png",
 "res/Gc.png": "logo/zero_7_192.png",
 "res/Jp.png": "logo/banner_640x360.png",
 "assets/favicon.ico": "logo/favicon.ico",
 "res/uX.png": "logo/zero_7_512.png",
}

zin = zipfile.ZipFile(src)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for item in zin.infolist():
        if item.filename.startswith("META-INF/") and \
                item.filename.rsplit(".", 1)[-1] in ("SF", "RSA", "MF", "EC"):
            continue
        if item.filename in ("classes.dex", "classes2.dex",
                             "classes3.dex", "classes4.dex"):
            continue
        data = zin.read(item.filename)
        if item.filename == "AndroidManifest.xml":
            data = patch_manifest(data)
        if item.filename == "resources.arsc":
            data = patch_arsc(data)
        if item.filename in REPLACE:
            data = open(REPLACE[item.filename], "rb").read()
        zi = zipfile.ZipInfo(item.filename, item.date_time)
        zi.compress_type = item.compress_type
        zi.external_attr = item.external_attr
        z.writestr(zi, data)
    for i in range(1, 8):
        z.write("logo/zero_%d_512.png" % i,
                "assets/zero_logo_%d.png" % i)
    # Playfair Display (SIL OFL 1.1) for Zero wordmark / English
    # art type; license shipped alongside the fonts.
    for f in ("PlayfairDisplay-Bold.ttf",
              "PlayfairDisplay-Medium.ttf", "OFL.txt",
              "MaShanZheng-subset.ttf"):
        z.write("assets/fonts/" + f, "assets/fonts/" + f)
    z.write("dex/classes.dex", "classes.dex")
    z.write("dex/classes2.dex", "classes2.dex")
    z.write("../.v80/l8/classes.dex", "classes3.dex")
print("unsigned done", os.path.getsize(out))

za = os.path.expanduser(
    "~/workspace/tools/sdk37/build-tools/36.0.0/zipalign")
r = subprocess.run([za, "-f", "-p", "4", out, "aligned.apk"],
                   capture_output=True, text=True)
print("zipalign", r.returncode, r.stderr[-500:])
assert r.returncode == 0
print("aligned", os.path.getsize("aligned.apk"))

"""Zero TV brand patch for the manual packaging pipeline.

Binary-edits AndroidManifest.xml (version, 6 activity-alias
launcher entries for the alternate logo colorways) and
resources.arsc (app_name -> Zero TV, 6 new mipmap entries
0x7f100002..7 for the alias icons). No redrawn assets:
icon files are added to the zip by package.py.
"""
import struct

ANDROID_NS = "http://schemas.android.com/apk/res/android"
ALIAS_COUNT = 6
FIRST_ALIAS_RES = 0x7F100002


# ---------- string pools ----------
def parse_pool(d, off):
    typ, hdr, size = struct.unpack_from("<HHI", d, off)
    assert typ == 0x1
    sc, stc, flags, sstart, styles = struct.unpack_from("<IIIII", d, off + 8)
    offsets = [struct.unpack_from("<I", d, off + hdr + i * 4)[0]
               for i in range(sc)]
    strings = []
    for i in range(sc):
        p = off + sstart + offsets[i]
        if flags & 0x100:  # utf8
            cl = d[p]; p += 1
            if cl & 0x80:
                cl = ((cl & 0x7F) << 8) | d[p]; p += 1
            bl = d[p]; p += 1
            if bl & 0x80:
                bl = ((bl & 0x7F) << 8) | d[p]; p += 1
            strings.append(d[p:p + bl].decode("utf-8", "surrogatepass"))
        else:  # utf16
            ln = struct.unpack_from("<H", d, p)[0]; p += 2
            if ln & 0x8000:
                ln = ((ln & 0x7FFF) << 16) | struct.unpack_from("<H", d, p)[0]
                p += 2
            strings.append(d[p:p + ln * 2].decode("utf-16-le"))
    assert stc == 0 and styles == 0
    return strings, flags, size


def build_pool(strings, flags):
    hdr = 28
    body = bytearray()
    offsets = []
    for s in strings:
        offsets.append(len(body))
        if flags & 0x100:
            enc = s.encode("utf-8", "surrogatepass")
            for ln in (len(s), len(enc)):
                if ln < 0x80:
                    body.append(ln)
                else:
                    body += bytes([0x80 | (ln >> 8), ln & 0xFF])
            body += enc + b"\x00"
        else:
            enc = s.encode("utf-16-le")
            ln = len(s)
            if ln < 0x8000:
                body += struct.pack("<H", ln)
            else:
                body += struct.pack("<HH", 0x8000 | (ln >> 16), ln & 0xFFFF)
            body += enc + b"\x00\x00"
    while len(body) % 4:
        body += b"\x00"
    sstart = hdr + len(strings) * 4
    size = sstart + len(body)
    out = bytearray(struct.pack("<HHI", 0x1, hdr, size))
    out += struct.pack("<IIIII", len(strings), 0, flags, sstart, 0)
    for o in offsets:
        out += struct.pack("<I", o)
    out += body
    assert len(out) == size
    return bytes(out)


# ---------- AndroidManifest.xml ----------
def _shift_ref(v, at):
    return v + 1 if v != 0xFFFFFFFF and v >= at else v


def patch_manifest(data, version_name, version_code,
                   old_version_name, old_version_code):
    strings, flags, pool_size = parse_pool(data, 8)
    assert strings.count(old_version_name) == 1
    strings = [version_name if s == old_version_name else s
               for s in strings]
    # insert targetActivity attr name after existing attr names
    # (index 45); resource map gets its id at the same index
    insert_at = 45
    assert strings[44] == "pageSizeCompat"
    strings.insert(insert_at, "targetActivity")
    for extra in (["activity-alias"]
                  + ["com.hg.tvmovie.IconAlias%d" % i
                     for i in range(1, ALIAS_COUNT + 1)]):
        if extra not in strings:
            strings.append(extra)
    idx = {s: i for i, s in enumerate(strings)}
    ns = idx[ANDROID_NS]

    rest = bytearray(data[8 + pool_size:])
    # walk chunks in rest; shift string refs >= insert_at,
    # patch versionCode, extend resource map
    chunks = []
    off = 0
    while off < len(rest):
        typ, hdr, size = struct.unpack_from("<HHI", rest, off)
        chunk = bytearray(rest[off:off + size])
        if typ == 0x180:  # resource map
            ids = list(struct.unpack_from(
                "<%dI" % ((size - 8) // 4), chunk, 8))
            ids.insert(insert_at, 0x01010202)  # targetActivity
            chunk = bytearray(struct.pack(
                "<HHI", typ, hdr, 8 + 4 * len(ids)))
            for i in ids:
                chunk += struct.pack("<I", i)
        elif typ in (0x100, 0x101):  # namespace start/end
            for p in (16, 20):
                v, = struct.unpack_from("<I", chunk, p)
                struct.pack_into("<I", chunk, p, _shift_ref(v, insert_at))
        elif typ == 0x102:  # start element
            for p in (16, 20):
                v, = struct.unpack_from("<I", chunk, p)
                struct.pack_into("<I", chunk, p, _shift_ref(v, insert_at))
            astart, asize, acount = struct.unpack_from("<HHH", chunk, 24)
            for a in range(acount):
                p = 16 + astart + a * asize
                for q in (p, p + 4, p + 8):
                    v, = struct.unpack_from("<I", chunk, q)
                    struct.pack_into("<I", chunk, q,
                                     _shift_ref(v, insert_at))
                vtype = chunk[p + 15]
                vdata, = struct.unpack_from("<I", chunk, p + 16)
                if vtype == 0x03:  # string typed value
                    struct.pack_into("<I", chunk, p + 16,
                                     _shift_ref(vdata, insert_at))
                # versionCode attr value
                aname, = struct.unpack_from("<I", chunk, p + 4)
                if strings[aname] == "versionCode" \
                        and vdata == old_version_code:
                    struct.pack_into("<I", chunk, p + 16, version_code)
        elif typ == 0x103:  # end element
            for p in (16, 20):
                v, = struct.unpack_from("<I", chunk, p)
                struct.pack_into("<I", chunk, p, _shift_ref(v, insert_at))
        chunks.append((typ, bytes(chunk)))
        off += size

    def start_elem(name, attrs):
        # attrs: (attr_name, raw_string_or_None, type, data)
        size = 36 + 20 * len(attrs)
        out = bytearray(struct.pack("<HHI", 0x102, 16, size))
        out += struct.pack("<II", 0, 0xFFFFFFFF)  # line, comment
        out += struct.pack("<II", 0xFFFFFFFF, idx[name])
        out += struct.pack("<HHHHHH", 20, 20, len(attrs), 0, 0, 0)
        for aname, raw, vtype, vdata in attrs:
            out += struct.pack(
                "<IIIHBBI", ns, idx[aname],
                idx[raw] if raw is not None else 0xFFFFFFFF,
                8, 0, vtype, vdata)
        assert len(out) == size
        return bytes(out)

    def end_elem(name):
        out = bytearray(struct.pack("<HHI", 0x103, 16, 24))
        out += struct.pack("<II", 0, 0xFFFFFFFF)
        out += struct.pack("<II", 0xFFFFFFFF, idx[name])
        return bytes(out)

    alias_chunks = []
    for i in range(1, ALIAS_COUNT + 1):
        alias_chunks.append(start_elem("activity-alias", [
            ("name", "com.hg.tvmovie.IconAlias%d" % i, 0x03,
             idx["com.hg.tvmovie.IconAlias%d" % i]),
            ("targetActivity", "com.hg.tvmovie.HgHomeActivity", 0x03,
             idx["com.hg.tvmovie.HgHomeActivity"]),
            ("enabled", None, 0x12, 0),
            ("exported", None, 0x12, 0xFFFFFFFF),
            ("icon", None, 0x01, FIRST_ALIAS_RES + i - 1),
            ("label", None, 0x01, 0x7F130022),
        ]))
        alias_chunks.append(start_elem("intent-filter", []))
        alias_chunks.append(start_elem("action", [
            ("name", "android.intent.action.MAIN", 0x03,
             idx["android.intent.action.MAIN"])]))
        alias_chunks.append(end_elem("action"))
        for cat in ("android.intent.category.LAUNCHER",
                    "android.intent.category.LEANBACK_LAUNCHER"):
            alias_chunks.append(start_elem("category", [
                ("name", cat, 0x03, idx[cat])]))
            alias_chunks.append(end_elem("category"))
        alias_chunks.append(end_elem("intent-filter"))
        alias_chunks.append(end_elem("activity-alias"))

    # insert before </application> (the end element whose
    # name is "application")
    out_chunks = []
    inserted = False
    for typ, chunk in chunks:
        if not inserted and typ == 0x103:
            name_idx, = struct.unpack_from("<I", chunk, 20)
            if strings[name_idx] == "application":
                out_chunks.extend(alias_chunks)
                inserted = True
        out_chunks.append(chunk)
    assert inserted

    pool = build_pool(strings, flags)
    body = pool + b"".join(out_chunks)
    return struct.pack("<HHI", 0x3, 8, 8 + len(body)) + body


# ---------- resources.arsc ----------
def patch_arsc(data):
    # global value pool: app name + alias icon file paths
    gstrings, gflags, gsize = parse_pool(data, 12)
    gstrings = ["Zero TV" if s in ("星幕TV", "星幕", "极简影视", "極簡影視")
                else s for s in gstrings]
    icon_paths = []
    for i in range(1, ALIAS_COUNT + 1):
        p = "res/zero%d.png" % i
        icon_paths.append(len(gstrings))
        gstrings.append(p)
    gpool = build_pool(gstrings, gflags)

    pkg_off = 12 + gsize
    typ, hdr, size = struct.unpack_from("<HHI", data, pkg_off)
    assert typ == 0x200
    pkg = bytearray(data[pkg_off:pkg_off + size])
    type_str_off, _, key_str_off, _, _ = struct.unpack_from(
        "<IIIII", pkg, 268)
    # key string pool: add entry names
    kstrings, kflags, ksize = parse_pool(bytes(pkg), key_str_off)
    key_idx = []
    for i in range(1, ALIAS_COUNT + 1):
        key_idx.append(len(kstrings))
        kstrings.append("ic_zero_%d" % i)
    kpool = build_pool(kstrings, kflags)

    # rebuild package: header, type pool, key pool, then
    # typeSpec/type chunks with mipmap (id 16) extended
    tstrings, tflags, tsize = parse_pool(bytes(pkg), type_str_off)
    tpool = build_pool(tstrings, tflags)
    assert len(tpool) == tsize  # unchanged content

    sub = []
    off = hdr
    while off < len(pkg):
        t, h, s = struct.unpack_from("<HHI", pkg, off)
        sub.append((off, t, h, s))
        off += s
    # first two sub-chunks are the pools; keep the rest
    body_chunks = []
    for o, t, h, s in sub[2:]:
        chunk = bytearray(pkg[o:o + s])
        if t == 0x202 and chunk[8] == 16:  # mipmap typeSpec
            count, = struct.unpack_from("<I", chunk, 12)
            assert count == 2
            spec_flags = struct.unpack_from("<II", chunk, 16)
            chunk = bytearray(chunk[:16])
            for f in list(spec_flags) + [spec_flags[0]] * ALIAS_COUNT:
                chunk += struct.pack("<I", f)
            struct.pack_into("<I", chunk, 4, len(chunk))
            struct.pack_into("<I", chunk, 12, count + ALIAS_COUNT)
        elif t == 0x201 and chunk[8] == 16:  # mipmap type (density)
            count, = struct.unpack_from("<I", chunk, 12)
            entries_start, = struct.unpack_from("<I", chunk, 16)
            assert count == 2
            offsets = list(struct.unpack_from("<II", chunk, h))
            entries = bytes(chunk[entries_start:])
            new_entries_start = entries_start + 4 * ALIAS_COUNT
            new_offsets = offsets + [
                len(entries) + 16 * i for i in range(ALIAS_COUNT)]
            head = bytearray(chunk[:h])
            struct.pack_into("<I", head, 12, count + ALIAS_COUNT)
            struct.pack_into("<I", head, 16, new_entries_start)
            chunk = head
            for o2 in new_offsets:
                chunk += struct.pack("<I", o2)
            chunk += entries
            for i in range(ALIAS_COUNT):
                # ResTable_entry(size=8, flags=0, key) + Res_value
                chunk += struct.pack("<HHI", 8, 0, key_idx[i])
                chunk += struct.pack("<HBBI", 8, 0, 0x03, icon_paths[i])
            struct.pack_into("<I", chunk, 4, len(chunk))
        body_chunks.append(bytes(chunk))

    new_pkg = bytearray(pkg[:hdr])
    new_pkg += tpool
    # key pool offset may shift if type pool size changed
    struct.pack_into("<I", new_pkg, 276, hdr + len(tpool))
    new_pkg += kpool
    for c in body_chunks:
        new_pkg += c
    struct.pack_into("<I", new_pkg, 4, len(new_pkg))

    total = 12 + len(gpool) + len(new_pkg)
    out = bytearray(data[:12])
    struct.pack_into("<I", out, 4, total)
    out += gpool
    out += new_pkg
    assert len(out) == total
    return bytes(out)

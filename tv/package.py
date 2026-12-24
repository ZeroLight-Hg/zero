import zipfile, struct
# v8.20: shell = v8.20 APK; versionName 8.20 -> 8.20
# (rebuild pool properly), vc 75 -> 76;
# swap in new dex (classes3 = l8 desugar).
import os
import os as _os
src = "old"+_os.environ.get("VARIANT","")+".apk"
VARIANT = os.environ.get("VARIANT","")
out = "unsigned"+VARIANT+".apk"

def patch_manifest(data):
    data = bytearray(data)
    # string pool chunk at offset 8
    typ, hdr, size = struct.unpack_from("<HHI", data, 8)
    assert typ == 0x1
    scount, stylecount, flags, sstart, stylesstart = \
        struct.unpack_from("<IIIII", data, 16)
    assert stylecount == 0 and not (flags & 0x100)  # utf16, no styles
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
    assert strings.count("8.21.34") == 1, strings.count("8.21.34")
    strings = ["8.21.41" if s == "8.21.34" else s for s in strings]
    # rebuild pool body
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
    new_hdr = hdr
    new_sstart = new_hdr + scount * 4
    new_size = new_sstart + len(body)
    pool = bytearray()
    pool += struct.pack("<HHI", typ, new_hdr, new_size)
    pool += struct.pack("<IIIII", scount, 0, flags, new_sstart, 0)
    assert len(pool) == new_hdr
    for o in new_offsets:
        pool += struct.pack("<I", o)
    pool += body
    assert len(pool) == new_size
    rest = bytes(data[8 + size:])
    out_data = bytearray(data[:8]) + pool + rest
    struct.pack_into("<I", out_data, 4, len(out_data))
    # versionCode 75 -> 76
    idx = {s: i for i, s in enumerate(strings)}
    vc = idx["versionCode"]; count = 0
    for p in range(0, len(out_data) - 20, 4):
        ns, name, raw = struct.unpack_from("<III", out_data, p)
        if name == vc:
            sz2, res0, dt, val = struct.unpack_from(
                "<HBBI", out_data, p + 12)
            if dt == 0x10 and val == 128:
                struct.pack_into("<I", out_data, p + 16, 135)
                count += 1
    print("vc patched", count); assert count == 1
    return bytes(out_data)


def patch_arsc(data):
    import struct as st
    typ,hdr,size=st.unpack_from("<HHI",data,12)
    assert typ==1
    scount,stylecount,flags,sstart,stylesstart=st.unpack_from("<IIIII",data,20)
    assert flags & 0x100
    offsets=[st.unpack_from("<I",data,12+hdr+i*4)[0] for i in range(scount)]
    def getstr(i):
        p=12+sstart+offsets[i]
        cl=data[p]; p+=1
        if cl & 0x80: cl=((cl&0x7f)<<8)|data[p]; p+=1
        bl=data[p]; p+=1
        if bl & 0x80:
            bl=((bl&0x7f)<<8)|data[p]; p+=1
        return data[p:p+bl].decode("utf-8","surrogatepass")
    strings=[getstr(i) for i in range(scount)]
    pass
    strings=["\u661f\u5e55TV" if s in ("\u6781\u7b80\u5f71\u89c6","\u661f\u5e55","\u6975\u7c21\u5f71\u8996") else s for s in strings]
    body=bytearray(); new_offsets=[]
    for s in strings:
        new_offsets.append(len(body))
        enc=s.encode("utf-8","surrogatepass")
        for ln in (len(s),len(enc)):
            if ln<0x80: body.append(ln)
            else: body += bytes([0x80|(ln>>8), ln&0xff])
        body+=enc+b"\x00"
    while len(body)%4: body+=b"\x00"
    new_sstart=hdr+scount*4; new_size=new_sstart+len(body)
    pool=bytearray(st.pack("<HHI",typ,hdr,new_size))
    pool+=st.pack("<IIIII",scount,0,flags,new_sstart,0)
    assert len(pool)==hdr
    for o in new_offsets: pool+=st.pack("<I",o)
    pool+=body
    out=bytearray(data[:12])+pool+bytearray(data[12+size:])
    st.pack_into("<I",out,4,len(out))
    return bytes(out)
# v8.22.01 Zero TV: default orange logo (boss #7) replaces
# launcher/round/banner/in-app assets; 6 alias icons added.
import brand_patch
REPLACE={
 "res/9w.png":"logo/zero_7_48.png","res/yn.png":"logo/zero_7_72.png",
 "res/FS.png":"logo/zero_7_96.png","res/RJ.png":"logo/zero_7_144.png",
 "res/o-.png":"logo/zero_7_192.png",
 "res/zR.png":"logo/zero_7_48.png","res/8c.png":"logo/zero_7_72.png",
 "res/wb.png":"logo/zero_7_96.png","res/fO.png":"logo/zero_7_144.png",
 "res/Gc.png":"logo/zero_7_192.png",
 "res/Jp.png":"logo/banner_640x360.png",
 "assets/xingmu_logo.png":"logo/zero_7_512.png",
 "assets/favicon.ico":"logo/favicon.ico",
 "res/uX.png":"logo/zero_7_512.png",
}

zin = zipfile.ZipFile(src)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for item in zin.infolist():
        if item.filename.startswith("META-INF/") and \
                item.filename.rsplit(".", 1)[-1] in ("SF", "RSA", "MF", "EC"):
            continue
        if VARIANT=="32" and item.filename.startswith("lib/arm64-v8a/"): continue
        if VARIANT=="64" and item.filename.startswith("lib/armeabi-v7a/"): continue
        if VARIANT=="32" and item.filename.startswith("assets/chaquopy/"): continue  # arm64-only Python, 32-bit TV cannot run it
        if item.filename in ("classes.dex", "classes2.dex",
                             "classes3.dex", "classes4.dex"):
            continue
        data = zin.read(item.filename)
        if item.filename == "AndroidManifest.xml":
            data = brand_patch.patch_manifest(
                data, "8.22.20", 155, "8.21.34", 128)
        if item.filename == "resources.arsc":
            data = brand_patch.patch_arsc(data)
        if item.filename in REPLACE:
            data = open(REPLACE[item.filename], "rb").read()
        zi = zipfile.ZipInfo(item.filename, item.date_time)
        zi.compress_type = item.compress_type
        zi.external_attr = item.external_attr
        z.writestr(zi, data)
    for i in range(1, 8):
        z.write("logo/zero_%d_512.png" % i,
                "assets/zero_logo_%d.png" % i)
    for i in range(1, 7):
        z.write("logo/zero_%d_192.png" % i, "res/zero%d.png" % i)
    z.write("dex/classes.dex", "classes.dex")
    z.write("dex/classes2.dex", "classes2.dex")
    z.write("../.v80/l8/classes.dex", "classes3.dex")
print("done")

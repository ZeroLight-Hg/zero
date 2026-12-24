"""v8.21.29: neutralise base Players.setDanmaku(List).

Evidence: Players.setMediaItem stores Result.getDanmaku()
into danmakus field, then setDanmaku(list) auto-loads the
FIRST interface danmaku on every play (incl. detail
preview). That URL is a spider local-proxy address, so
loading it runs the spider danmaku search in-process:
white 正在查找弹幕 Toast + heavy lag, even with danmaku
off. Our own load path uses RefreshEvent.danmaku(local)
-> Players.setDanmaku(Danmaku) single, unaffected.
Patch the private List overload to a plain return;
danmakus field is still stored for dmIfaceCands."""
import struct, zipfile, io, os, shutil

def patch_class(data):
    assert data[:4] == b'\xca\xfe\xba\xbe'
    pos = 8
    cp_count = struct.unpack_from('>H', data, pos)[0]; pos += 2
    cp = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[pos]; pos += 1
        if tag == 1:
            ln = struct.unpack_from('>H', data, pos)[0]; pos += 2
            cp[i] = data[pos:pos+ln].decode('utf-8', 'replace')
            pos += ln
        elif tag in (7, 8, 16, 19, 20):
            pos += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (3, 4):
            pos += 4
        elif tag in (5, 6):
            pos += 8; i += 1
        elif tag == 15:
            pos += 3
        else:
            raise ValueError('cp tag %d' % tag)
        i += 1
    pos += 6  # access, this, super
    ifaces = struct.unpack_from('>H', data, pos)[0]; pos += 2 + 2*ifaces
    def skip_members(pos):
        n = struct.unpack_from('>H', data, pos)[0]; pos += 2
        for _ in range(n):
            pos += 6
            ac = struct.unpack_from('>H', data, pos)[0]; pos += 2
            for _ in range(ac):
                pos += 2
                ln = struct.unpack_from('>I', data, pos)[0]
                pos += 4 + ln
        return pos
    pos = skip_members(pos)  # fields
    n = struct.unpack_from('>H', data, pos)[0]; pos += 2
    out = bytearray(data[:pos])
    patched = 0
    for _ in range(n):
        mstart = pos
        access, name_i, desc_i = struct.unpack_from('>HHH', data, pos)
        pos += 6
        name, desc = cp[name_i], cp[desc_i]
        ac = struct.unpack_from('>H', data, pos)[0]; pos += 2
        attrs = []
        for _ in range(ac):
            an_i = struct.unpack_from('>H', data, pos)[0]
            ln = struct.unpack_from('>I', data, pos+2)[0]
            attrs.append((cp[an_i], pos, 6+ln))
            pos += 6 + ln
        if name == 'setDanmaku' and desc == '(Ljava/util/List;)V':
            # rebuild method: access/name/desc + Code{return}
            out += struct.pack('>HHH', access, name_i, desc_i)
            code_attr = [a for a in attrs if a[0] == 'Code']
            assert code_attr
            an_i = struct.unpack_from('>H', data, code_attr[0][1])[0]
            body = struct.pack('>HHI', 0, 2, 1) + b'\xb1' \
                + struct.pack('>HH', 0, 0)
            out += struct.pack('>H', 1)
            out += struct.pack('>HI', an_i, len(body)) + body
            patched += 1
        else:
            out += data[mstart:pos]
    out += data[pos:]
    assert patched == 1, patched
    return bytes(out)

def patch_jar(path):
    zin = zipfile.ZipFile(path)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED) as z:
        for item in zin.infolist():
            data = zin.read(item.filename)
            if item.filename == \
                    'com/fongmi/android/tv/player/Players.class':
                data = patch_class(data)
                print('Players.setDanmaku(List) neutralised')
            zi = zipfile.ZipInfo(item.filename, item.date_time)
            zi.compress_type = item.compress_type
            zi.external_attr = item.external_attr
            z.writestr(zi, data)
    open(path, 'wb').write(buf.getvalue())

if __name__ == '__main__':
    patch_jar('program82129.jar')

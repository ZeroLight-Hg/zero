import os, subprocess, hashlib, base64, json, zlib, sys
os.chdir(os.path.dirname(os.path.abspath(__file__)))
BT=os.path.expanduser("~/workspace/tools/sdk37/build-tools/36.0.0/")
def run(cmd, env=None):
    r=subprocess.run(cmd,capture_output=True,text=True,env=env)
    print(cmd[0], r.returncode, (r.stdout+r.stderr)[-300:])
    assert r.returncode==0, cmd
    return r
def sha(p): return hashlib.sha256(open(p,'rb').read()).hexdigest()

variants=[("", "TvMovie-v8.22.20.apk","TvMovie-v8.22.19.apk","All","delta-v155-all"),
          ("32","TvMovie-v8.22.20-32.apk","TvMovie-v8.22.19-32.apk","32","delta-v155-32"),
          ("64","TvMovie-v8.22.20-64.apk","TvMovie-v8.22.19-64.apk","64","delta-v155-64")]
for var,out,old,tag,dname in variants:
    env=dict(os.environ); env["VARIANT"]=var
    run([sys.executable,"package.py"],env)
    run([BT+"zipalign","-f","-p","4",f"unsigned{var}.apk",f"aligned{var}.apk"])
    run([sys.executable,f"sign{var}.py"])
    r=run([BT+"aapt","dump","badging",out])
    assert "versionCode='155'" in r.stdout and "versionName='8.22.20'" in r.stdout, r.stdout[:200]
    run([BT+"zipalign","-c","-p","4",out])

def apply_delta(old, patch):
    assert patch[:6]==b'HGPD1\n'
    pos=6
    def varint():
        nonlocal pos
        v=0;sh=0
        while True:
            b=patch[pos];pos+=1;v|=(b&0x7f)<<sh
            if not b&0x80: return v
            sh+=7
    oldsz=varint(); newsz=varint()
    assert oldsz==len(old)
    ops=zlib.decompress(patch[pos:]); p=0; out=bytearray()
    def ovarint():
        nonlocal p
        v=0;sh=0
        while True:
            b=ops[p];p+=1;v|=(b&0x7f)<<sh
            if not b&0x80: return v
            sh+=7
    while p<len(ops):
        op=chr(ops[p]);p+=1
        if op=='C':
            off=ovarint(); ln=ovarint(); out+=old[off:off+ln]
        else:
            ln=ovarint(); out+=ops[p:p+ln]; p+=ln
    assert len(out)==newsz
    return bytes(out)

base="https://xingmu-1564421579.cos.ap-guangzhou.myqcloud.com/apk/movie/8.22.20/"
info={}
for var,out,old,tag,dname in variants:
    run([sys.executable,"../delta_make.py",old,out,dname+".patch"])
    patch=open(dname+".patch",'rb').read()
    rec=apply_delta(open(old,'rb').read(), patch)
    assert hashlib.sha256(rec).hexdigest()==sha(out), tag
    b64=base64.b64encode(patch)
    cut=(len(b64)//2//4)*4  # multiple of 4 chars = 3 bytes
    first,second=b64[:cut],b64[cut:]
    assert b'=' not in first
    assert base64.b64decode(first,validate=True)+base64.b64decode(second,validate=True)==patch
    open(dname+".b64",'wb').write(b64)
    info[tag]=dict(url=base+dname+".b64",size=len(patch),
        sha=hashlib.sha256(patch).hexdigest(),base=sha(old),
        target=sha(out),out=out,outsize=os.path.getsize(out),cut=cut)
    print(tag, info[tag])

parts=[base+f"part{i:02d}.bin" for i in range(1,36)]
m={"app":"movie","versionName":"8.22.20","versionCode":155,
 "size":info["32"]["outsize"],"sha256":info["32"]["target"],
 "encoding":"binary","parts":parts,
 "notes":"筛选接口剧情组名显示改类型",
 "deltaFromVc":154,
 "deltaUrl":info["32"]["url"],"deltaSize":info["32"]["size"],
 "deltaSha256":info["32"]["sha"],"deltaBaseSha256":info["32"]["base"]}
for tag in ("All","32","64"):
    m[f"delta{tag}Url"]=info[tag]["url"]
    m[f"delta{tag}Size"]=info[tag]["size"]
    m[f"delta{tag}Sha256"]=info[tag]["sha"]
    m[f"delta{tag}BaseSha256"]=info[tag]["base"]
    m[f"delta{tag}TargetSha256"]=info[tag]["target"]
json.dump(m,open("update-v82220.json","w"),ensure_ascii=False)
print(json.dumps(m,ensure_ascii=False)[:800])

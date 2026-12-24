import zipfile, os, subprocess, sys
# v8.22.01 build: compile hg sources, merge into program jar (base =
# v8.3 program), R8 8.10.9 from build-tools 36.0.0 (NOT the old
# cmdline-tools R8 8.2.33: incomplete desugar, see v8.3 report).
HOME = os.path.expanduser("~")
os.chdir(os.path.dirname(os.path.abspath(__file__)))

srcs = []
for root, _, files in os.walk("src"):
    for f in files:
        if f.endswith(".java"): srcs.append(os.path.join(root, f))
srcs.sort()
r = subprocess.run([HOME + "/workspace/tools/jdk21/bin/javac",
                    "-encoding", "UTF-8", "-source", "17", "-target", "17",
                    "-cp", "program-base.jar:" + HOME +
                    "/workspace/tools/sdk37/platforms/android-36/android.jar",
                    "-d", "classes"] + srcs,
                   capture_output=True, text=True)
print(r.stdout[-1000:], r.stderr[-2000:])
assert r.returncode == 0, "javac failed"

zin = zipfile.ZipFile("program-base.jar")
with zipfile.ZipFile("program82219.jar", "w", zipfile.ZIP_DEFLATED) as z:
    overridden = set()
    for root, _, files in os.walk("classes"):
        for f in files:
            overridden.add(os.path.relpath(
                os.path.join(root, f), "classes"))
    for item in zin.infolist():
        if item.filename.startswith("com/hg/"):
            continue
        if item.filename in overridden:
            continue  # patched base class (Notify)
        zi = zipfile.ZipInfo(item.filename, item.date_time)
        zi.compress_type = item.compress_type
        zi.external_attr = item.external_attr
        z.writestr(zi, zin.read(item.filename))
    for root, _, files in os.walk("classes"):
        for f in files:
            path = os.path.join(root, f)
            z.write(path, os.path.relpath(path, "classes"))
print("program82219.jar done")
import patch_players; patch_players.patch_jar("program82219.jar")

os.makedirs("dex", exist_ok=True)
for f in os.listdir("dex"):
    os.remove(os.path.join("dex", f))
cmd = [HOME + "/workspace/tools/jdk21/bin/java", "-Xmx3g",
       "-cp", HOME + "/workspace/tools/sdk37/build-tools/36.0.0/lib/d8.jar",
       "com.android.tools.r8.R8", "--release", "--min-api", "24",
       "--lib", HOME + "/workspace/tools/sdk37/platforms/android-36/android.jar",
       "--pg-conf", "rules813.pro",
       "--desugared-lib", "desugar-cfg/META-INF/desugar/d8/desugar.json",
       "--output", "dex", "program82219.jar"]
r = subprocess.run(cmd, capture_output=True, text=True)
open("r8.log", "w").write(r.stdout + r.stderr)
print("r8 rc", r.returncode)
print((r.stdout + r.stderr)[-1500:])
assert r.returncode == 0, "R8 failed"
for f in sorted(os.listdir("dex")):
    print(f, os.path.getsize(os.path.join("dex", f)))

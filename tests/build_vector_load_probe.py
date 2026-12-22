"""Build a zero-hook module to separate loader compatibility from callbacks."""
import os, pathlib, subprocess, zipfile
R = pathlib.Path(__file__).resolve().parents[1]
SDK = pathlib.Path(os.environ.get('ANDROID_HOME', str(pathlib.Path.home()/'scoop/apps/android-clt/current')))
BT = SDK/'build-tools/37.0.0'
ANDROID = SDK/'platforms/android-37.0/android.jar'
API = R/'vendor/xposed/api-82.jar'
OUT = R/'build/vector-load-probe'
for name in ('classes', 'dex'):
    (OUT/name).mkdir(parents=True, exist_ok=True)
def run(*args):
    subprocess.run(list(map(str, args)), check=True)
run('javac', '-encoding', 'UTF-8', '-source', '11', '-target', '11', '-cp', str(ANDROID)+os.pathsep+str(API), '-d', OUT/'classes', R/'tests/vector-load-probe/LoadProbe.java')
with zipfile.ZipFile(OUT/'classes.jar', 'w') as z:
    for f in (OUT/'classes').rglob('*.class'):
        z.write(f, f.relative_to(OUT/'classes').as_posix())
run(BT/'d8.bat', '--lib', ANDROID, '--classpath', API, '--min-api', '28', '--output', OUT/'dex', OUT/'classes.jar')
run(BT/'aapt2.exe', 'link', '-o', OUT/'base.apk', '--manifest', R/'tests/vector-load-probe/AndroidManifest.xml', '-I', ANDROID)
with zipfile.ZipFile(OUT/'base.apk') as source, zipfile.ZipFile(OUT/'packed.apk', 'w') as z:
    for f in source.infolist():
        z.writestr(f, source.read(f.filename))
    z.write(OUT/'dex/classes.dex', 'classes.dex')
    z.writestr('assets/xposed_init', 'dev.iqoosu.loadprobe.LoadProbe\n')
run(BT/'zipalign.exe', '-f', '4', OUT/'packed.apk', OUT/'aligned.apk')
run(BT/'apksigner.bat', 'sign', '--ks', R/'local-signing.p12', '--ks-key-alias', 'iqoosu', '--ks-pass', 'pass:android', '--key-pass', 'pass:android', '--out', OUT/'probe.apk', OUT/'aligned.apk')
print(OUT/'probe.apk')

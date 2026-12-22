"""Build an independent, debuggable probe app. Never packaged in IQOOSu."""
import argparse,os,pathlib,subprocess,zipfile
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--limited-visibility',action='store_true',help='Build a separate UID probe without QUERY_ALL_PACKAGES')
args=parser.parse_args()
R=pathlib.Path(__file__).resolve().parents[1]
SDK=pathlib.Path(os.environ.get('ANDROID_HOME',str(pathlib.Path.home()/'scoop/apps/android-clt/current')))
BT=SDK/'build-tools/37.0.0';ANDROID=SDK/'platforms/android-37.0/android.jar'
OUT=R/('build/privacy-probe-limited' if args.limited_visibility else 'build/privacy-probe');OUT.mkdir(parents=True,exist_ok=True)
for n in ('classes','dex'):(OUT/n).mkdir(exist_ok=True)
def run(*args):subprocess.run(list(map(str,args)),check=True)
run(SDK/'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang++.cmd',
    '-std=c++17','-O2','-Wall','-Wextra','-Werror','-fPIC','-shared','-static-libstdc++',
    R/'tests/privacy-probe/native_probe.cpp','-o',OUT/'libpropertyprobe.so')
run('javac','-encoding','UTF-8','-source','11','-target','11','-cp',ANDROID,'-d',OUT/'classes',*sorted((R/'tests/privacy-probe').glob('*.java')),R/'vendor/hma-oss/zygote/src/main/java/org/frknkrc44/hma_oss/zygote/util/SettingsCursor.java')
with zipfile.ZipFile(OUT/'classes.jar','w') as z:
    for f in (OUT/'classes').rglob('*.class'):z.write(f,f.relative_to(OUT/'classes').as_posix())
run(BT/'d8.bat','--lib',ANDROID,'--min-api','28','--output',OUT/'dex',OUT/'classes.jar')
manifest=R/'tests/privacy-probe/AndroidManifest.xml'
if args.limited_visibility:
    manifest=OUT/'AndroidManifest.xml'
    manifest.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.iqoosu.visibility">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="37" />
    <application android:label="IQOOSu UID visibility test" android:debuggable="true" android:theme="@android:style/Theme.Material.NoActionBar">
        <activity android:name="dev.iqoosu.probe.UidVisibilityActivity" android:exported="true" />
    </application>
</manifest>''',encoding='utf-8')
run(BT/'aapt2.exe','link','-o',OUT/'base.apk','--manifest',manifest,'-I',ANDROID)
with zipfile.ZipFile(OUT/'base.apk') as source,zipfile.ZipFile(OUT/'packed.apk','w') as z:
    for f in source.infolist():z.writestr(f,source.read(f.filename))
    z.write(OUT/'dex/classes.dex','classes.dex')
    z.write(OUT/'libpropertyprobe.so','lib/arm64-v8a/libpropertyprobe.so')
run(BT/'zipalign.exe','-f','4',OUT/'packed.apk',OUT/'aligned.apk')
run(BT/'apksigner.bat','sign','--ks',R/'local-signing.p12','--ks-key-alias','iqoosu','--ks-pass','pass:android','--key-pass','pass:android','--out',OUT/'probe.apk',OUT/'aligned.apk')
print(OUT/'probe.apk')

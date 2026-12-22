"""Build selected and unselected app-UID file readers, without touching user apps."""
import os,pathlib,subprocess,zipfile
R=pathlib.Path(__file__).resolve().parents[1]
SDK=pathlib.Path(os.environ.get('ANDROID_HOME',str(pathlib.Path.home()/'scoop/apps/android-clt/current')))
BT=SDK/'build-tools/37.0.0';ANDROID=SDK/'platforms/android-37.0/android.jar'
OUT=R/'build/file-overlay-probe';OUT.mkdir(parents=True,exist_ok=True)
for n in ('classes','dex'):(OUT/n).mkdir(exist_ok=True)
def run(*args):subprocess.run(list(map(str,args)),check=True)
run('javac','-encoding','UTF-8','-source','11','-target','11','-cp',ANDROID,'-d',OUT/'classes',R/'tests/file-overlay-probe/ProbeActivity.java')
with zipfile.ZipFile(OUT/'classes.jar','w') as z:
    for f in (OUT/'classes').rglob('*.class'):z.write(f,f.relative_to(OUT/'classes').as_posix())
run(BT/'d8.bat','--lib',ANDROID,'--min-api','28','--output',OUT/'dex',OUT/'classes.jar')
for package in ('dev.iqoosu.fileprobe','dev.iqoosu.filecontrol'):
    manifest=OUT/'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}">
    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="37" />
    <application android:label="File overlay test" android:debuggable="true" android:theme="@android:style/Theme.Material.NoActionBar">
    <activity android:name="dev.iqoosu.fileprobe.ProbeActivity" android:exported="true" /></application></manifest>''',encoding='utf-8')
    run(BT/'aapt2.exe','link','-o',OUT/'base.apk','--manifest',manifest,'-I',ANDROID)
    with zipfile.ZipFile(OUT/'base.apk') as src,zipfile.ZipFile(OUT/'packed.apk','w') as z:
        for f in src.infolist():z.writestr(f,src.read(f.filename))
        z.write(OUT/'dex/classes.dex','classes.dex')
    run(BT/'zipalign.exe','-f','4',OUT/'packed.apk',OUT/'aligned.apk')
    run(BT/'apksigner.bat','sign','--ks',R/'local-signing.p12','--ks-key-alias','iqoosu','--ks-pass','pass:android','--key-pass','pass:android','--out',OUT/(package+'.apk'),OUT/'aligned.apk')

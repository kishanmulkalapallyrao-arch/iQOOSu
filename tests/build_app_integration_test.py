from pathlib import Path
import sys
import subprocess,zipfile
R=Path(__file__).resolve().parents[1]
SDK=Path.home()/'scoop/apps/android-clt/current'
JAVA=Path.home()/'scoop/apps/openjdk21/current/bin'
BT=SDK/'build-tools/37.0.0';ANDROID=SDK/'platforms/android-37.0/android.jar'
feature='--features' in sys.argv
name='FeatureIntegrationTest' if feature else 'AppIntegrationTest'
OUT=R/('build/evidence/feature-integration' if feature else 'build/evidence/app-integration');OUT.mkdir(parents=True,exist_ok=True)
for directory in ['classes','dex']:(OUT/directory).mkdir(exist_ok=True)
def run(*args):subprocess.run(list(map(str,args)),check=True)
(OUT/'AndroidManifest.xml').write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.iqoosu.integrationtest"><uses-sdk android:minSdkVersion="28" android:targetSdkVersion="37"/><application android:label="IQOOSu read-only checks"/><instrumentation android:name="dev.iqoosu.manager.AppIntegrationTest" android:targetPackage="dev.iqoosu.manager"/></manifest>')
if feature:
    manifest=OUT/'AndroidManifest.xml'
    manifest.write_text(manifest.read_text().replace('AppIntegrationTest',name).replace('read-only checks','reversible feature checks'))
run(JAVA/'javac.exe','-encoding','UTF-8','-source','11','-target','11','-cp',str(ANDROID)+';'+str(R/'build/work/classes.jar'),'-d',OUT/'classes',R/('tests/'+name+'.java'))
with zipfile.ZipFile(OUT/'test.jar','w') as z:
    for p in (OUT/'classes').rglob('*.class'):z.write(p,p.relative_to(OUT/'classes').as_posix())
run(JAVA/'java.exe','-cp',BT/'lib/d8.jar','com.android.tools.r8.D8','--min-api','28','--lib',ANDROID,'--classpath',R/'build/work/classes.jar','--output',OUT/'dex',OUT/'test.jar')
run(BT/'aapt2.exe','link','-o',OUT/'base.apk','--manifest',OUT/'AndroidManifest.xml','-I',ANDROID)
with zipfile.ZipFile(OUT/'base.apk') as src,zipfile.ZipFile(OUT/'packed.apk','w') as z:
    for name in src.namelist():z.writestr(name,src.read(name))
    z.write(OUT/'dex/classes.dex','classes.dex')
run(BT/'zipalign.exe','-f','4',OUT/'packed.apk',OUT/'aligned.apk')
run(JAVA/'java.exe','-jar',BT/'lib/apksigner.jar','sign','--ks',R/'local-signing.p12','--ks-key-alias','iqoosu','--ks-pass','pass:android','--key-pass','pass:android','--out',OUT/'test.apk',OUT/'aligned.apk')
print(OUT/'test.apk')

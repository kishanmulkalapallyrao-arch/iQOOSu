"""Test real Android XML/transaction code on a private copy, never live writes."""
from pathlib import Path
import sys, subprocess, zipfile, time, shlex, io, tarfile, os

R=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb,root
SDK=Path.home()/'scoop/apps/android-clt/current'
JAVA=Path.home()/'scoop/apps/openjdk21/current/bin'
OUT=R/'build/evidence/package-studio-fixture'
OUT.mkdir(parents=True,exist_ok=True)
B='/data/local/tmp/iqoosu-studio-fixture-'+str(time.time_ns())
source=(R/'ports/package_studio/src/Studio.java').read_text(encoding='utf-8')
source=source.replace('new File("/data/adb/package_studio")','new File("'+B+'/state")').replace('new File("/data/system/packages.xml")','new File("'+B+'/packages.xml")')
assert '/data/adb/' not in source and '/data/system/' not in source
(OUT/'Studio.java').write_text(source,encoding='utf-8')
for directory in ['classes','dex']: (OUT/directory).mkdir(exist_ok=True)
subprocess.run([str(JAVA/'javac.exe'),'-encoding','UTF-8','-source','8','-target','8','-cp',str(SDK/'platforms/android-37.0/android.jar'),'-d',str(OUT/'classes'),str(OUT/'Studio.java'),str(R/'tests/PackageStudioFixtureTest.java')],check=True)
with zipfile.ZipFile(OUT/'code.jar','w') as z:
    for p in (OUT/'classes').rglob('*.class'):z.write(p,p.relative_to(OUT/'classes').as_posix())
subprocess.run([str(JAVA/'java.exe'),'-cp',str(SDK/'build-tools/37.0.0/lib/d8.jar'),'com.android.tools.r8.D8','--min-api','28','--lib',str(SDK/'platforms/android-37.0/android.jar'),'--output',str(OUT/'dex'),str(OUT/'code.jar')],check=True)
with zipfile.ZipFile(OUT/'fixture.jar','w') as z:z.write(OUT/'dex/classes.dex','classes.dex')
files={
'bin/getprop':'''#!/system/bin/sh
phase=$(cat "'''+B+'''/phase")
case "$1:$phase" in sys.boot_completed:online) echo 1;; init.svc.zygote_secondary:secondary) echo restarting;; *) echo 0;; esac
''',
'bin/pidof':'''#!/system/bin/sh
phase=$(cat "'''+B+'''/phase")
case "$1:$phase" in system_server:server|zygote64:process) echo 123; exit 0;; *) exit 1;; esac
'''}
with tarfile.open(OUT/'fixtures.tar','w') as tar:
    for name,text in files.items():
        data=text.encode();i=tarfile.TarInfo(name);i.size=len(data);i.mode=0o755;tar.addfile(i,io.BytesIO(data))
for p in ['fixture.jar','fixtures.tar']:
    result=adb('push',str(OUT/p),'/data/local/tmp/iqoosu-'+p);assert result.returncode==0,result.stderr
before=root('pidof system_server zygote64').stdout.strip()
command='mkdir -p '+B+'; chmod 700 '+B+'; cp /data/system/packages.xml '+B+'/packages.xml; tar xf /data/local/tmp/iqoosu-fixtures.tar -C '+B+'; cp /data/local/tmp/iqoosu-fixture.jar '+B+'/fixture.jar; . /data/adb/iqoosu/android-env.sh; export PATH='+B+'/bin:/system/bin:/vendor/bin CLASSPATH='+B+'/fixture.jar; /system/bin/app_process /system/bin local.lab.packagestudio.PackageStudioFixtureTest'
result=root(command,timeout=150)
(OUT/'result.txt').write_text(result.stdout+result.stderr,encoding='utf-8')
print(result.stdout);print(result.stderr)
assert result.returncode==0 and 'PASS:' in result.stdout,'Fixture tests failed'
assert root('pidof system_server zygote64').stdout.strip()==before,'Android runtime changed during fixture checks'
print('PASS: Android runtime processes unchanged; only the fixture DB was written.')

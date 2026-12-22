"""Capture the phone UI, optionally after a single input action."""
import sys,subprocess,pathlib,time
from app_root_phone import adb,ADB
from import_hma_config import rt
if len(sys.argv)>1:
    if sys.argv[1]=='launch':
        print(rt('. /data/adb/iqoosu/android-env.sh; (am force-stop com.eltavine.duckdetector </dev/null; monkey -p com.eltavine.duckdetector -c android.intent.category.LAUNCHER 1 </dev/null) 2>&1 | cat'))
        time.sleep(12)
    else:
        p=adb('shell','input',*sys.argv[1:]);assert p.returncode==0,p.stderr
        time.sleep(1)
p=subprocess.run(ADB+['exec-out','screencap','-p'],capture_output=True,check=True)
pathlib.Path('build/evidence/duck/current.png').write_bytes(p.stdout)

"""Build the integrated, locally adapted Package Studio helper and bundled WebUI."""
from pathlib import Path
import subprocess, zipfile, shutil

ROOT = Path(__file__).resolve().parent
SDK = Path.home() / 'scoop/apps/android-clt/current'
JAVA = Path.home() / 'scoop/apps/openjdk21/current/bin'
SRC = ROOT / 'ports/package_studio'
OUT = ROOT / 'build/package-studio'
ASSETS = ROOT / 'app/src/main/assets'
for name in ('classes', 'dex'):
    (OUT/name).mkdir(parents=True, exist_ok=True)
android = SDK/'platforms/android-37.0/android.jar'
subprocess.run([str(JAVA/'javac.exe'), '-source','8','-target','8','-encoding','UTF-8','-cp',str(android),'-d',str(OUT/'classes'),str(SRC/'src/Studio.java')],check=True)
with zipfile.ZipFile(OUT/'code.jar','w') as z:
    for f in (OUT/'classes').glob('**/*.class'):
        z.write(f,f.relative_to(OUT/'classes').as_posix())
subprocess.run([str(JAVA/'java.exe'),'-cp',str(SDK/'build-tools/37.0.0/lib/d8.jar'),'com.android.tools.r8.D8','--min-api','28','--lib',str(android),'--output',str(OUT/'dex'),str(OUT/'code.jar')],check=True)
target=ASSETS/'ports/package_studio';target.mkdir(parents=True,exist_ok=True)
with zipfile.ZipFile(target/'studio.jar','w',zipfile.ZIP_DEFLATED) as z:
    z.write(OUT/'dex/classes.dex','classes.dex')
shutil.copytree(SRC/'webroot',ASSETS/'package_studio_web',dirs_exist_ok=True)
print('Package Studio helper and WebUI built')

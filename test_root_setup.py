"""Run the APK's root setup twice using existing device root, without a new attempt."""
from pathlib import Path
import os
import shlex
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent
SDK = Path(os.environ.get('ANDROID_HOME', Path.home() / 'scoop/apps/android-clt/current'))
BT = SDK / 'build-tools/37.0.0'
ANDROID = SDK / 'platforms/android-37.0/android.jar'
WORK = ROOT / 'build/root-setup-test'
CLASSES = WORK / 'classes'
DEX = WORK / 'dex'
for folder in (CLASSES, DEX):
    folder.mkdir(parents=True, exist_ok=True)
ADB = ['adb']

def run(*args, **kwargs):
    return subprocess.run([str(a) for a in args], check=True, **kwargs)

run('javac', '-encoding', 'UTF-8', '-source', '11', '-target', '11', '-Xlint:-options',
    '-cp', str(ANDROID) + os.pathsep + str(ROOT / 'build/work/classes'),
    '-d', CLASSES, ROOT / 'tests/RootSetupTest.java')
run(BT / 'd8.bat', '--lib', ANDROID, '--classpath', ROOT / 'build/work/classes.jar',
    '--min-api', '30', '--output', DEX, CLASSES / 'RootSetupTest.class')
jar = WORK / 'root-setup-test.jar'
with zipfile.ZipFile(jar, 'w') as archive:
    archive.write(DEX / 'classes.dex', 'classes.dex')
apk = '/data/local/tmp/iqoosu-setup-test.apk'
remote_jar = '/data/local/tmp/iqoosu-root-setup-test.jar'
run(*ADB, 'push', ROOT / 'build/IQOOSu.apk', apk)
run(*ADB, 'push', jar, remote_jar)
before = run(*ADB, 'shell', 'getenforce', capture_output=True, text=True).stdout.strip()
result = subprocess.run(ADB + ['shell', 'CLASSPATH=' + shlex.quote(apk + ':' + remote_jar)
                        + ' app_process /system/bin RootSetupTest ' + shlex.quote(apk)], capture_output=True, text=True, timeout=150)
(WORK / 'result.txt').write_text(result.stdout + result.stderr, encoding='utf-8')
print(result.stdout, result.stderr)
assert result.returncode == 0 and 'ROOT_SETUP_TESTS_OK' in result.stdout
after = run(*ADB, 'shell', 'getenforce', capture_output=True, text=True).stdout.strip()
assert before == after, (before, after)
print('SELinux unchanged:', after)

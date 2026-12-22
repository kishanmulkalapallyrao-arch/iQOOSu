"""Build the isolated minimal Android edition without changing the original app."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
EDITION = ROOT / 'minimal-edition'
SHARED = ('AdbIdentity.java', 'RootSession.java', 'bootstrap/BridgeWire.java',
          'bootstrap/BridgeMain.java', 'bootstrap/RootService.java')
PAYLOADS = {'timer': 'root-setup/timer', 'su': 'root-setup/su',
            'magiskpolicy': 'root-setup/magiskpolicy', 'iqoosu-policy-guard': 'policy-guard',
            'iqoosu-busybox': 'busybox', 'iqoosu-repair-sux.sh': 'repair-sux.sh'}
KERNEL_HASHES = {
    'ksud': '2e816e0501114be580189568e1be6b935e7b31e7e23e72775fd58051bf9008bf',
    'kernelsu-android15-6.6.ko': '03c19b21a613b00befa972fe00d4bec723465c23dfb5631d18754ae6585fba0c',
}


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def checked_copy(source, target, expected):
    if digest(source) != expected:
        raise ValueError('Checksum mismatch: ' + str(source))
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)


def stage(work):
    source = work / 'src'
    assets = work / 'assets'
    original = ROOT / 'app/src/main'
    for name in SHARED:
        text = (original / 'java/dev/iqoosu/manager' / name).read_text(encoding='utf-8')
        text = text.replace('dev.iqoosu.manager', 'dev.iqoosu.minimal')
        if name == 'bootstrap/BridgeWire.java':
            if text.count('38766') != 1:
                raise ValueError('Bridge port changed; review the minimal isolation')
            text = text.replace('38766', '38767')
        target = source / 'dev/iqoosu/minimal' / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding='utf-8')
    shutil.copytree(EDITION / 'java', source, dirs_exist_ok=True)
    aidl = work / 'aidl/dev/iqoosu/minimal/bootstrap/IRootService.aidl'
    aidl.parent.mkdir(parents=True)
    aidl.write_text((original / 'aidl/dev/iqoosu/manager/bootstrap/IRootService.aidl')
                    .read_text().replace('dev.iqoosu.manager', 'dev.iqoosu.minimal'))
    hashes = dict(line.split('=', 1) for line in
                  (original / 'assets/root-setup/payloads.properties').read_text().splitlines()
                  if '=' in line)
    for name, relative in PAYLOADS.items():
        checked_copy(original / 'assets' / relative, assets / relative, hashes[name + '.sha256'])
    repair = assets / 'repair-sux.sh'
    repair.write_text(repair.read_text().replace('dev.iqoosu.manager', 'dev.iqoosu.minimal'),
                      encoding='utf-8', newline='\n')
    hashes['iqoosu-repair-sux.sh.sha256'] = digest(repair)
    (assets / 'root-setup/payloads.properties').write_text(
        ''.join(name + '.sha256=' + hashes[name + '.sha256'] + '\n' for name in PAYLOADS),
        encoding='utf-8', newline='\n')
    for name, expected in KERNEL_HASHES.items():
        checked_copy(original / 'assets/finasu' / name, assets / 'kernel' / name, expected)
    (assets / 'kernel/hashes.properties').write_text(
        ''.join(name + '=' + value + '\n' for name, value in KERNEL_HASHES.items()), encoding='utf-8')
    shutil.copytree(ROOT / 'vendor/adb/licenses', assets / 'licenses/adb')
    shutil.copy2(ROOT / 'vendor/adb/README.md', assets / 'licenses/adb/NOTICE.md')
    shutil.copy2(original / 'assets/licenses/FinaSU-GPL-3.0.txt', assets / 'licenses/FinaSU-GPL-3.0.txt')
    return source, assets, aidl


def build():
    sdk = Path(os.environ.get('ANDROID_HOME', str(Path.home() / 'scoop/apps/android-clt/current')))
    tools = sdk / 'build-tools/37.0.0'
    platform = sdk / 'platforms/android-37.0'
    android = platform / 'android.jar'
    output = ROOT / 'build/minimal'
    output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix='stage-', dir=output))
    source, assets, aidl = stage(work)

    def run(*args):
        print('>', ' '.join(map(str, args)), flush=True)
        subprocess.run([str(arg) for arg in args], cwd=ROOT, check=True)

    vendor = ROOT / 'vendor/adb'
    for item in json.loads((vendor / 'dependencies.json').read_text(encoding='utf-8')):
        if digest(vendor / item['file']) != item['sha256']:
            raise ValueError('ADB dependency checksum mismatch: ' + item['file'])
    shutil.copytree(vendor / 'libadb-src', source, dirs_exist_ok=True)
    generated, classes, dex = [work / name for name in ('gen', 'classes', 'dex')]
    for folder in (generated, classes, dex):
        folder.mkdir()
    libs, native = [], {}
    for name in ('spake2-2.2.1', 'conscrypt-2.5.3'):
        with zipfile.ZipFile(vendor / (name + '.aar')) as archive:
            jar = work / (name + '.jar')
            jar.write_bytes(archive.read('classes.jar'))
            libs.append(jar)
            for entry in archive.namelist():
                if entry.startswith('jni/arm64-v8a/') and entry.endswith('.so'):
                    native[entry.replace('jni/', 'lib/', 1)] = archive.read(entry)
    libs += [vendor / (name + '-1.81.jar') for name in ('bcprov', 'bcpkix', 'bcutil')]
    annotations = {'NonNull': '', 'Nullable': '', 'CallSuper': '', 'WorkerThread': '',
                   'VisibleForTesting': 'int otherwise() default 2;',
                   'RequiresApi': 'int value() default 1; int api() default 1;',
                   'GuardedBy': 'String value();',
                   'IntDef': 'long[] value() default {}; boolean flag() default false;',
                   'StringDef': 'String[] value() default {};'}
    stubs = source / 'androidx/annotation'
    stubs.mkdir(parents=True)
    for name, body in annotations.items():
        (stubs / (name + '.java')).write_text('package androidx.annotation; import java.lang.annotation.*; '
            '@Retention(RetentionPolicy.CLASS) public @interface ' + name + ' {' + body + '}')
    run(tools / 'aapt2.exe', 'compile', '--dir', EDITION / 'res', '-o', work / 'resources.zip')
    run(tools / 'aapt2.exe', 'link', '-o', work / 'base.apk', '--manifest', EDITION / 'AndroidManifest.xml',
        '-I', android, '--java', generated, '-A', assets, work / 'resources.zip')
    run(tools / 'aidl.exe', '-I' + str(work / 'aidl'), '-I' + str(platform),
        '-p' + str(platform / 'framework.aidl'), '-o' + str(generated), aidl)
    sources = work / 'sources.txt'
    sources.write_text('\n'.join('"' + path.as_posix() + '"' for folder in (source, generated)
                                 for path in folder.rglob('*.java')))
    run('javac', '-encoding', 'UTF-8', '-source', '11', '-target', '11', '-classpath',
        os.pathsep.join(map(str, [android] + libs)), '-d', classes, '@' + str(sources))
    with zipfile.ZipFile(work / 'classes.jar', 'w') as archive:
        for path in classes.rglob('*.class'):
            archive.write(path, path.relative_to(classes).as_posix())
    run(tools / 'd8.bat', '--lib', android, '--min-api', '28', '--output', dex, work / 'classes.jar', *libs)
    with zipfile.ZipFile(work / 'base.apk') as base, zipfile.ZipFile(work / 'packed.apk', 'w', zipfile.ZIP_DEFLATED) as archive:
        for entry in base.infolist():
            compression = zipfile.ZIP_STORED if entry.filename in ('AndroidManifest.xml', 'resources.arsc') else zipfile.ZIP_DEFLATED
            archive.writestr(entry.filename, base.read(entry.filename), compress_type=compression)
        for path in dex.glob('*.dex'):
            archive.write(path, path.name)
        for name, data in native.items():
            archive.writestr(name, data)
    run(tools / 'zipalign.exe', '-f', '4', work / 'packed.apk', work / 'aligned.apk')
    apk = output / 'IQOOSu-Minimal.apk'
    run(tools / 'apksigner.bat', 'sign', '--ks', ROOT / 'local-signing.p12', '--ks-key-alias', 'iqoosu',
        '--ks-pass', 'pass:android', '--key-pass', 'pass:android', '--out', apk, work / 'aligned.apk')
    run(tools / 'apksigner.bat', 'verify', '--verbose', apk)
    run(tools / 'zipalign.exe', '-c', '4', apk)
    with zipfile.ZipFile(apk) as archive:
        packaged = {name for name in archive.namelist() if name.startswith('assets/')}
        expected = {'assets/' + path.relative_to(assets).as_posix() for path in assets.rglob('*') if path.is_file()}
        if packaged != expected:
            raise ValueError('Unexpected assets in minimal APK')
        for path in assets.rglob('*'):
            if path.is_file() and hashlib.sha256(archive.read('assets/' + path.relative_to(assets).as_posix())).hexdigest() != digest(path):
                raise ValueError('Packaged asset mismatch: ' + str(path))
    apk.with_suffix('.apk.sha256').write_text(digest(apk) + '  ' + apk.name + '\n')
    print('Built', apk)


if __name__ == '__main__':
    build()

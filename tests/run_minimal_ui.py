"""Run UI assertions; physical devices require isolated UI-only opt-in."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]


def run(*arguments, **options):
    return subprocess.run([str(argument) for argument in arguments], check=True,
                          timeout=180, **options)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--physical-ui-only', action='store_true',
                        help='Isolate polling and skip retention/job changes on a physical phone.')
    options = parser.parse_args()
    if not options.physical_ui_only and not options.serial.startswith('emulator-'):
        parser.error('Only an isolated emulator is accepted; never a physical phone.')
    adb = ['adb', '-s', options.serial]
    emulator = run(*adb, 'shell', 'getprop', 'ro.kernel.qemu', capture_output=True, text=True)
    if not options.physical_ui_only and emulator.stdout.strip() != '1':
        parser.error('Selected device did not identify itself as an emulator.')
    output = options.output or Path(tempfile.mkdtemp(prefix='iqoosu-ui-checks-'))
    output.mkdir(parents=True, exist_ok=True)
    sdk = Path(os.environ.get('ANDROID_HOME', str(Path.home() / 'scoop/apps/android-clt/current')))
    tools = sdk / 'build-tools/37.0.0'
    android = sdk / 'platforms/android-37.0/android.jar'
    java = Path.home() / 'scoop/apps/openjdk21/current/bin'
    classes = output / 'classes'
    dex = output / 'dex'
    classes.mkdir(exist_ok=True)
    dex.mkdir(exist_ok=True)
    run(java / 'javac.exe', '-encoding', 'UTF-8', '-source', '11', '-target', '11',
        '-cp', android, '-d', classes, ROOT / 'tests/minimal-ui/UiChecks.java')
    with zipfile.ZipFile(output / 'test.jar', 'w') as archive:
        for source in classes.rglob('*.class'):
            archive.write(source, source.relative_to(classes).as_posix())
    run(java / 'java.exe', '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8',
        '--min-api', '28', '--lib', android, '--output', dex, output / 'test.jar')
    run(tools / 'aapt2.exe', 'link', '-o', output / 'base.apk', '--manifest',
        ROOT / 'tests/minimal-ui/AndroidManifest.xml', '-I', android)
    with zipfile.ZipFile(output / 'base.apk') as source, zipfile.ZipFile(output / 'packed.apk', 'w') as archive:
        for name in source.namelist():
            archive.writestr(name, source.read(name))
        archive.write(dex / 'classes.dex', 'classes.dex')
    run(tools / 'zipalign.exe', '-f', '4', output / 'packed.apk', output / 'aligned.apk')
    run(java / 'java.exe', '-jar', tools / 'lib/apksigner.jar', 'sign',
        '--ks', ROOT / 'local-signing.p12', '--ks-key-alias', 'iqoosu',
        '--ks-pass', 'pass:android', '--key-pass', 'pass:android',
        '--out', output / 'test.apk', output / 'aligned.apk')
    run(*adb, 'install', '-r', ROOT / 'build/minimal/IQOOSu-Minimal.apk')
    run(*adb, 'install', '-r', output / 'test.apk')
    extras = ['-e', 'uiOnly', 'true'] if options.physical_ui_only else []
    result = run(*adb, 'shell', 'am', 'instrument', '-w', '-r', *extras,
                 'dev.iqoosu.minimal.uitest/dev.iqoosu.minimal.UiChecks', capture_output=True, text=True)
    print(result.stdout)
    (output / 'instrumentation.txt').write_text(result.stdout, encoding='utf-8')
    if 'PASS:' not in result.stdout or 'INSTRUMENTATION_CODE: -1' not in result.stdout:
        raise SystemExit('UI checks failed. See ' + str(output / 'instrumentation.txt'))
    print('Evidence: ' + str(output))


if __name__ == '__main__':
    main()

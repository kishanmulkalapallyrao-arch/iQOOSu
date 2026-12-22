"""Build the NoMount detector-shield metamodule (whiteout markers for root/hook indicators)."""
import io
import pathlib
import tarfile

R = pathlib.Path(__file__).resolve().parent
ASSETS = R / 'app/src/main/assets'

# /system paths to hide from file-based detectors. sux and IQOOSu's own payload
# dirs are intentionally absent: they must stay visible for root to keep working.
TARGETS = [
    # su / root binaries (stock paths, not sux)
    'bin/su', 'xbin/su', 'xbin/daemonsu', 'sbin/su', 'bin/.ext/.su',
    # root managers
    'bin/magisk', 'xbin/magisk', 'bin/ksud', 'xbin/ksud', 'bin/apd', 'bin/ap',
    # hooking / instrumentation libraries
    'lib/libfrida-gadget.so', 'lib64/libfrida-gadget.so',
    'lib/libfrida-server.so', 'lib64/libfrida-server.so',
    'lib/libsubstrate.so', 'lib64/libsubstrate.so',
    'lib/libxposed_art.so', 'lib64/libxposed_art.so',
    # SuperSU app remnants
    'app/SuperSU', 'app/Superuser.apk', 'priv-app/Superuser',
]

files = {
    'module.prop': b'id=iqoosu_shield\nname=IQOOSu detector shield\nversion=0.1\nversionCode=1\nauthor=IQOOSu\ndescription=Hides common root and hooking indicators from file-based scanners\n',
}
for target in TARGETS:
    files[f'system/{target}/.remove'] = b''

with tarfile.open(ASSETS / 'iqoosu_shield.tar', 'w') as archive:
    for name, data in files.items():
        info = tarfile.TarInfo('iqoosu_shield/' + name)
        info.size = len(data)
        info.mode = 0o644
        archive.addfile(info, io.BytesIO(data))
print('Detector shield module built', flush=True)

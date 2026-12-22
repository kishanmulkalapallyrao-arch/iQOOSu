"""Read-only release audit; never installs APKs or restarts the framework."""
import hashlib
import json
import pathlib
import shlex
import sys
import xml.etree.ElementTree as ET

R = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(R / 'tools'))
from import_hma_config import rt, CONFIG

OUT = R / 'build/evidence/duck'
OUT.mkdir(parents=True, exist_ok=True)
manifest = ET.parse(R / 'app/src/main/AndroidManifest.xml').getroot()
android = '{http://schemas.android.com/apk/res/android}'
expected_version = manifest.attrib[android + 'versionName']
expected_code = manifest.attrib[android + 'versionCode']
def runtime_pids():
    # pidof enumeration order is not a process identity guarantee.
    return sorted(int(pid) for pid in rt('pidof zygote64 system_server vectord zygote_next').split())


before = runtime_pids()
boot = rt('cat /proc/sys/kernel/random/boot_id')
config = json.loads(rt('cat ' + CONFIG))
source = json.loads((pathlib.Path.home() / 'Downloads/AyuGram Desktop/HMA-OSS_config_2026-10-28_02.51.18.json').read_text(encoding='utf-8-sig'))
assert config == source
assert rt('test -f /data/adb/modules/iqoosu_property_overlay/disable && echo disabled') == 'disabled'
assert rt('test -f /data/adb/modules/nomount/disable && echo disabled') == 'disabled'
assert rt('test ! -e /data/adb/modules/iqoosu_root_view/disable && test ! -e /data/adb/modules/iqoosu_root_view/canary && echo ready') == 'ready'
assert rt('id -u') == '0'
status = rt('sh /data/adb/iqoosu/compat.sh status')
for value in ('HMA_RUNNING=1', 'HMA_LOADED=1', 'HMA_MODE=1'):
    assert value in status.splitlines(), status
package = rt('. /data/adb/iqoosu/android-env.sh; (dumpsys package dev.iqoosu.manager </dev/null) 2>&1 | cat')
version = '\n'.join(line.strip() for line in package.splitlines() if 'versionName=' in line or 'versionCode=' in line)
assert 'versionName=' + expected_version in version.splitlines(), version
assert any(line.startswith('versionCode=' + expected_code + ' ') for line in version.splitlines()), version
apk_path = rt('. /data/adb/iqoosu/android-env.sh; (pm path dev.iqoosu.manager </dev/null) 2>&1 | cat')
assert apk_path.startswith('package:') and '\n' not in apk_path, apk_path
local_hash = hashlib.sha256((R / 'build/IQOOSu.apk').read_bytes()).hexdigest()
assert rt('sha256sum ' + shlex.quote(apk_path.removeprefix('package:'))).split()[0] == local_hash
restart_hash = hashlib.sha256((R / 'app/src/main/assets/restart.sh').read_bytes()).hexdigest()
assert rt('sha256sum /data/adb/iqoosu/restart.sh').split()[0] == restart_hash
assert rt('test ! -e /data/adb/iqoosu/state/pending-zygote && echo ready') == 'ready'
assert rt('/data/adb/iqoosu/app-su -c ' + shlex.quote('id -u')) == '0'
after = runtime_pids()
assert after == before, {'before': before, 'after': after}
assert rt('cat /proc/sys/kernel/random/boot_id') == boot
assert json.loads(rt('cat ' + CONFIG)) == source
result = dict(pidsBefore=before, pidsAfter=after, bootID=boot, configMatchesBackup=True,
              scopes=len(config['scope']), rootUID=0, overlayDisabled=True, nomountDisabled=True,
              rootViewEnabled=True, status=status, installedVersion=version, apkSHA256=local_hash,
              restartScriptSHA256=restart_hash, readOnlyAudit=True)
(OUT / 'release-verification.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
print(json.dumps(result, indent=2), flush=True)

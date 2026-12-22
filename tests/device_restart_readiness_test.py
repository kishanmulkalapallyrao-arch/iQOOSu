"""Exercise production restart control flow with fake processes and setprop.

The real framework is never restarted. All mutations stay in a unique shell-
owned /data/local/tmp directory, and production absolute paths are rewritten.
"""
import io
import json
import pathlib
import shlex
import sys
import tarfile
import time

R = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(R / 'tools'))
from app_root_phone import adb
from import_hma_config import rt, CONFIG

B = '/data/local/tmp/iqoosu-restart-test-' + str(time.time_ns())
OUT = R / 'build/evidence/restart-readiness'
OUT.mkdir(parents=True, exist_ok=True)
before = rt('pidof zygote64 system_server vectord zygote_next')
config = rt('cat ' + CONFIG)
source = (R / 'app/src/main/assets/restart.sh').read_text(encoding='utf-8')
source = source.replace('/data/adb/iqoosu', B + '/base')
source = source.replace('export PATH=/system/bin:/vendor/bin', 'export PATH=' + B + '/bin:/system/bin')
source = source.replace('/system/bin/setprop', B + '/bin/setprop').replace('/proc/$p/root', B + '/proc/$p/root')
source = source.replace('/system/bin/timeout', B + '/bin/timeout')
assert '/system/bin/setprop' not in source and '/data/adb/' not in source

files = {
    'base/restart.sh': source,
    'bin/sleep': '#!/system/bin/sh\n[ "$1" != 2 ] || [ ! -f "$TEST_BASE/bridge-call" ] || touch "$TEST_BASE/settled"\nexit 0\n',
    'bin/setprop': '''#!/system/bin/sh
echo "$*" >> "$TEST_BASE/property-call"
[ "$MOCKCASE" != rejected ]
''',
    'bin/pidof': '''#!/system/bin/sh
n=$(cat "$TEST_BASE/pid-calls" 2>/dev/null || echo 0)
echo $((n+1)) > "$TEST_BASE/pid-calls"
c=$(cat "$TEST_BASE/bridge-count" 2>/dev/null || echo 0)
p=200; secondary=300
if [ "$MOCKCASE" = timeout ] || { [ ! -f "$TEST_BASE/property-call" ] && [ "${MOCKCASE#recover}" = "$MOCKCASE" ]; }; then p=100
elif [ "$MOCKCASE" = changed ] && [ "$c" -ge 1 ]; then p=201
elif [ "$MOCKCASE" = unstable ]; then p=$((200+c))
elif [ "$MOCKCASE" = vanished ] && [ "$c" -ge 1 ]; then exit 1
elif [ "$MOCKCASE" = transient_vanished ] && [ "$c" -eq 1 ]; then
    left=$(cat "$TEST_BASE/vanish-left")
    if [ "$left" -gt 0 ]; then echo $((left-1)) > "$TEST_BASE/vanish-left"; exit 1; fi
elif [ "$MOCKCASE" = secondary_changed ] && [ -f "$TEST_BASE/settled" ]; then secondary=301
fi
if [ "$#" -gt 1 ]; then
    if [ "$MOCKCASE" = reordered ] && [ "$((n%2))" = 0 ]; then echo "$secondary $p"; else echo "$p $secondary"; fi
else echo "$p"
fi
''',
    'base/app-root.sh': '''#!/system/bin/sh
echo "$*" >> "$TEST_BASE/bridge-call"
c=$(cat "$TEST_BASE/bridge-count" 2>/dev/null || echo 0); c=$((c+1))
echo "$c" > "$TEST_BASE/bridge-count"
[ "$MOCKCASE" != transient_vanished ] || [ "$c" != 1 ] || echo 2 > "$TEST_BASE/vanish-left"
[ "$MOCKCASE" != watchdog ] || /system/bin/sleep 5
[ "$MOCKCASE" != bridge_failed ] || exit 1
[ "$MOCKCASE" != transient_bridge ] || [ "$c" -gt 1 ] || exit 1
[ "$MOCKCASE" != recover_new_pending ] || echo 999 > "$TEST_BASE/base/state/pending-zygote"
if [ "$MOCKCASE" = transient_missing ]; then
    target="$TEST_BASE/proc/200/root/apex/com.android.virt/bin/su"
    if [ "$c" = 1 ]; then rm -f "$target"; else echo client > "$target"; chmod 755 "$target"; fi
fi
exit 0
''',
    'bin/timeout': '''#!/system/bin/sh
if [ "$MOCKCASE" = watchdog ] && [ "$3" = 120 ]; then
    shift 3
    exec /system/bin/timeout -k 1 1 "$@"
fi
exec /system/bin/timeout "$@"
''',
    'run.sh': '''#!/system/bin/sh
set -eu
export TEST_BASE="$(dirname "$0")" MOCKCASE="$1"
rm -f "$TEST_BASE/pid-calls" "$TEST_BASE/property-call" "$TEST_BASE/bridge-call" "$TEST_BASE/bridge-count" "$TEST_BASE/settled"
mkdir -p "$TEST_BASE/base/state"
echo pending > "$TEST_BASE/base/state/pending-zygote"
[ "$MOCKCASE" != recover_pending ] || echo 200 > "$TEST_BASE/base/state/pending-zygote"
echo stale > "$TEST_BASE/base/state/restart-error"
for p in 200 201 300 301; do
    d="$TEST_BASE/proc/$p/root/apex/com.android.virt/bin"
    mkdir -p "$d"
    for f in su sux; do echo client > "$d/$f"; chmod 755 "$d/$f"; done
done
case "$MOCKCASE" in
    missing_su) rm "$TEST_BASE/proc/200/root/apex/com.android.virt/bin/su";;
    missing_sux) rm "$TEST_BASE/proc/200/root/apex/com.android.virt/bin/sux";;
    missing_secondary) rm "$TEST_BASE/proc/300/root/apex/com.android.virt/bin/su";;
esac
mode=restart
case "$MOCKCASE" in recover*) mode=recover;; esac
if [ "$MOCKCASE" = duplicate ]; then
    "$TEST_BASE/base/busybox" flock "$TEST_BASE/base/restart.lock" /system/bin/sh -c 'touch "$TEST_BASE/held"; /system/bin/sleep 2' &
    while [ ! -f "$TEST_BASE/held" ]; do /system/bin/sleep 0.05; done
fi
set +e
/system/bin/sh "$TEST_BASE/base/restart.sh" "$mode" > "$TEST_BASE/log" 2>&1
rc=$?
echo RC=$rc
for item in pending-zygote restart-error; do
    if [ -f "$TEST_BASE/base/state/$item" ]; then echo "$item=present"; else echo "$item=absent"; fi
done
if [ -f "$TEST_BASE/bridge-call" ]; then echo BRIDGE=called; else echo BRIDGE=skipped; fi
echo ATTEMPTS="$(cat "$TEST_BASE/bridge-count" 2>/dev/null || echo 0)"
echo PROPERTIES="$(wc -l < "$TEST_BASE/property-call" 2>/dev/null || echo 0)"
wait
"$TEST_BASE/base/busybox" flock -n "$TEST_BASE/base/restart.lock" /system/bin/true
echo LOCK_RELEASED=$?
''',
}
buffer = io.BytesIO()
with tarfile.open(fileobj=buffer, mode='w') as archive:
    for name, value in files.items():
        content = value.encode()
        info = tarfile.TarInfo(name)
        info.size = len(content)
        info.mode = 0o755
        archive.addfile(info, io.BytesIO(content))
    content = (R / 'app/src/main/assets/busybox').read_bytes()
    info = tarfile.TarInfo('base/busybox'); info.size = len(content); info.mode = 0o755
    archive.addfile(info, io.BytesIO(content))
payload = OUT / 'sandbox.tar'
payload.write_bytes(buffer.getvalue())
checks = []

def check(name, value):
    checks.append(dict(name=name, passed=bool(value)))
    assert value, name

try:
    pushed = adb('push', str(payload), B + '.tar')
    assert pushed.returncode == 0, pushed.stderr
    setup = adb('shell', 'mkdir -p ' + B + ' && tar -xf ' + B + '.tar -C ' + B)
    assert setup.returncode == 0, setup.stderr
    for case in ('success', 'rejected', 'timeout', 'bridge_failed', 'changed', 'vanished', 'missing_su', 'missing_sux', 'missing_secondary', 'transient_bridge', 'transient_vanished', 'transient_missing', 'secondary_changed', 'reordered', 'unstable', 'recover', 'recover_pending', 'recover_new_pending', 'watchdog', 'duplicate'):
        result = adb('shell', '/system/bin/sh', B + '/run.sh', case)
        assert result.returncode == 0, result.stderr
        data = dict(line.split('=', 1) for line in result.stdout.splitlines() if '=' in line)
        success = case in ('success', 'changed', 'transient_bridge', 'transient_vanished', 'transient_missing', 'secondary_changed', 'reordered') or case.startswith('recover')
        log = adb('shell', 'cat', B + '/log').stdout
        (OUT / (case + '.log')).write_text(result.stdout + log, encoding='utf-8')
        check(case + ': exit status', data['RC'] == ('0' if success else '1'))
        pending = not success or case in ('recover_pending', 'recover_new_pending')
        check(case + ': pending retained until ready', data['pending-zygote'] == ('present' if pending else 'absent'))
        check(case + ': error cleared only on success', data['restart-error'] == ('absent' if success else 'present'))
        check(case + ': bridge stage', data['BRIDGE'] == ('skipped' if case in ('rejected', 'timeout', 'duplicate') else 'called'))
        check(case + ': at most one restart', int(data['PROPERTIES']) == (0 if case.startswith('recover') or case == 'duplicate' else 1))
        check(case + ': bounded restoration attempts', int(data['ATTEMPTS']) <= 8)
        check(case + ': recovery lock released', data['LOCK_RELEASED'] == '0')
        if case in ('changed', 'transient_bridge', 'transient_vanished', 'transient_missing', 'secondary_changed'):
            check(case + ': restoration retried', int(data['ATTEMPTS']) >= 2)
    check('real runtime PIDs unchanged', rt('pidof zygote64 system_server vectord zygote_next') == before)
    check('HMA configuration unchanged', rt('cat ' + CONFIG) == config)
    check('root retained', rt('id -u') == '0')
    (OUT / 'results.json').write_text(json.dumps(dict(assertions=len(checks), checks=checks, realFrameworkRestarted=False), indent=2), encoding='utf-8')
    print('RESTART_READINESS_ASSERTIONS=' + str(len(checks)))
finally:
    assert B.startswith('/data/local/tmp/iqoosu-restart-test-') and B.rsplit('-', 1)[-1].isdigit()
    adb('shell', 'rm -rf ' + shlex.quote(B) + ' ' + shlex.quote(B + '.tar'))

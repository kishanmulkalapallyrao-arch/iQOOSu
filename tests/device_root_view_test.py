"""Exercise loaded root-view module without changing the user's HMA config."""
import json
import pathlib
import shlex
import sys
import time

R = pathlib.Path(__file__).resolve().parents[1]
sys.path[:0] = [str(R / 'tools'), str(R / 'tests')]
from import_hma_config import rt, CONFIG
from device_property_overlay_test import probe

MOD = '/data/adb/modules/iqoosu_root_view'
APP = 'dev.iqoosu.probe'
OUT = R / 'build/evidence/duck/root-view'

def zygote_probe():
    rt('rm -f /data/user/0/' + APP + '/files/root-view.json')
    rt('. /data/adb/iqoosu/android-env.sh; (am force-stop ' + APP + ' </dev/null) 2>&1 | cat')
    # Android retains an idle app zygote briefly after force-stop. Each scope
    # case needs a fresh specialization, not the previous case's mount view.
    for _ in range(80):
        if not rt('pidof ' + APP + '_zygote || true'):
            break
        time.sleep(.25)
    else:
        raise RuntimeError('Test app zygote stayed alive after force-stop')
    rt('. /data/adb/iqoosu/android-env.sh; (am start -n ' + APP + '/.RootViewActivity </dev/null) 2>&1 | cat')
    for _ in range(60):
        raw = rt('cat /data/user/0/' + APP + '/files/root-view.json 2>/dev/null || true')
        if raw:
            data = json.loads(raw)
            assert 'error' not in data, data
            return data
        time.sleep(.25)
    raise RuntimeError('App-zygote carrier did not report')

def main():
    OUT.mkdir(parents=True, exist_ok=True)
    before = rt('pidof zygote64 system_server vectord zygote_next')
    config = rt('cat ' + CONFIG)
    uid = rt('stat -c %u /data/user/0/' + APP)
    assert rt('test ! -e ' + MOD + '/disable && test ! -e ' + MOD + '/remove && echo enabled') == 'enabled'
    grant = '/data/adb/iqoosu/app-root/' + uid + '.grant'
    assert rt('test ! -e ' + grant + ' && echo absent') == 'absent'
    apk = rt('. /data/adb/iqoosu/android-env.sh; (pm path ' + APP + ' </dev/null) 2>&1 | cat').removeprefix('package:')
    had_canary = rt('test -e ' + MOD + '/canary && echo yes || echo no') == 'yes'
    canary = rt('cat ' + MOD + '/canary') if had_canary else None
    checks = []
    stock_access = {}

    def run(name, hidden):
        rt('rm -f /data/user/0/' + APP + '/files/probe.json')
        data = probe()
        pid = str(data['pid'])
        mounts = rt('cat /proc/' + pid + '/mountinfo')
        visible = rt('test -f /proc/' + pid + '/root/apex/com.android.virt/bin/su && echo yes || echo no')
        assert (visible == 'no') == hidden, (name, visible)
        assert (' /apex/com.android.virt/bin ' not in mounts) == hidden, name
        assert rt('test -x /proc/' + pid + '/root/apex/com.android.virt/bin/virtualizationservice && echo yes') == 'yes'
        assert data['nativeProperties']['netlink_getlink']['send_errno'] == 13
        assert data['nativeProperties']['netlink_getneigh']['send_errno'] == 13
        checks.append(dict(name=name, hidden=hidden, pid=int(pid), assertions=5, passed=True))
        print(name, 'PASS', flush=True)

    def run_zygote(name, hidden):
        data = zygote_probe()
        (OUT / (name.replace(' ', '-') + '.json')).write_text(json.dumps(data, indent=2), encoding='utf-8')
        assert 'u:r:app_zygote:' in data['preload']['context'], data
        assert 'u:r:isolated_app:' in data['child']['context'], data
        assert data['preload']['pid'] != data['child']['pid'], data
        assert 'u:r:isolated_app:' in data['isolated']['context'], data
        assert data['isolated']['uid']%100000>=99000, data
        for stage in ('main', 'preload', 'child', 'isolated'):
            record = data[stage]
            assert 'error' not in record, (name, stage, record)
            assert record['su'] == (not hidden), (name, stage, record['pid'], 'su')
            assert record['sux'] == (not hidden), (name, stage, record['pid'], 'sux')
            # Stock SELinux may deny execution to these app domains. Compare
            # app access with the unscoped baseline and verify the file as root.
            stock_access.setdefault(stage, record['stockExecutable'])
            assert record['stockExecutable'] == stock_access[stage], (name, stage)
            assert rt('test -x /proc/' + str(record['pid']) + '/root/apex/com.android.virt/bin/virtualizationservice && echo yes') == 'yes'
            assert ('/adb/iqoosu/sux-bridge/' not in record['mountinfo']) == hidden, (name, stage)
            assert bool(record['visibleRootMounts']) == (not hidden), (name, stage, record['visibleRootMounts'])
        checks.append(dict(name=name, hidden=hidden, assertions=33, passed=True))
        print(name, 'PASS', flush=True)

    try:
        rt('printf %s ' + APP + ' > ' + MOD + '/canary')
        run('scoped app', True)
        rt('printf %s dev.iqoosu.other > ' + MOD + '/canary')
        run('unscoped app', False)
        rt('printf %s ' + APP + ' > ' + MOD + '/canary')
        rt('/data/adb/iqoosu/app-su --grant ' + uid + ' ' + APP + ' ' + shlex.quote(apk))
        run('authorized root app', False)
        rt('/data/adb/iqoosu/app-su --revoke ' + uid)
        run('revoked root app', True)
        rt(': > ' + MOD + '/canary')
        run('empty scope fails open', False)
        rt('printf %s ' + APP + ' > ' + MOD + '/canary; touch ' + MOD + '/disable')
        run('disabled module preserves root view', False)
        rt('rm -f ' + MOD + '/disable')
        run('re-enabled module hides root view', True)
        rt('printf %s dev.iqoosu.other > ' + MOD + '/canary')
        run_zygote('unscoped app zygote', False)
        rt('printf %s ' + APP + ' > ' + MOD + '/canary')
        run_zygote('scoped app zygote', True)
        rt('/data/adb/iqoosu/app-su --grant ' + uid + ' ' + APP + ' ' + shlex.quote(apk))
        run_zygote('authorized app zygote', False)
        rt('/data/adb/iqoosu/app-su --revoke ' + uid)
        run_zygote('revoked app zygote', True)
    finally:
        # An unscoped or granted fixture may leave isolated services exposing
        # the root mount to other isolated apps. Stop all fixture processes
        # before restoring production scope, including when a test fails.
        rt('. /data/adb/iqoosu/android-env.sh; (am force-stop ' + APP + ' </dev/null) 2>&1 | cat')
        rt('/data/adb/iqoosu/app-su --revoke ' + uid)
        rt('rm -f ' + MOD + '/disable')
        if had_canary:
            rt('printf %s ' + shlex.quote(canary) + ' > ' + MOD + '/canary')
        else:
            rt('rm -f ' + MOD + '/canary')
    for _ in range(80):
        processes = rt('ps -A -o NAME').splitlines()
        remaining = [p.strip() for p in processes if p.strip() == APP or
                     p.strip() == APP + '_zygote' or p.strip().startswith(APP + ':')]
        if not remaining:
            break
        time.sleep(.25)
    else:
        raise RuntimeError('Test fixture processes survived cleanup: ' + repr(remaining))
    assert rt('pidof zygote64 system_server vectord zygote_next') == before
    assert rt('cat ' + CONFIG) == config
    assert rt('id -u') == '0'
    count = sum(c['assertions'] for c in checks) + 3
    result = dict(checks=checks, assertions=count, configUnchanged=True, pidsUnchanged=True, rootUID=0)
    (OUT / 'device-tests.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    print('ROOT_VIEW_ASSERTIONS=' + str(count), flush=True)

if __name__ == '__main__':
    main()

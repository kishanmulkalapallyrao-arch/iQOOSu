"""Exercise controlled device settings and restore their exact prior values."""
from test_proxy_device import root

GROUPS = {
    'refresh': ('system', ['min_refresh_rate', 'peak_refresh_rate'], '60'),
    'split': ('global', ['force_resizable_activities', 'enable_non_resizable_multi_window'], '1'),
    'animations': ('global', ['window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'], '0.5'),
}
def run(*args, ok=True):
    out = root('/system/bin/sh /data/adb/iqoosu/tuning.sh '+' '.join(args)+'; echo TEST_RC=$?')
    assert ('TEST_RC=0' in out)==ok, out
    return out
def snapshot(ns,keys):
    return [root(f'runcon u:r:system_app:s0 cmd settings --user 0 get {ns} {key}') for key in keys]

if __name__=='__main__':
    status=run('status')
    for group in GROUPS:
        assert f'TUNE_{group.upper()}=Original' in status, 'Restore tuning before test'
    for group,(ns,keys,value) in GROUPS.items():
        before=snapshot(ns,keys)
        try:
            run('set',group,value)
            assert snapshot(ns,keys)==[value]*len(keys)
            assert f'TUNE_{group.upper()}={value}' in run('status')
        finally: run('restore',group)
        assert snapshot(ns,keys)==before, group+' baseline differs'
        print(group+': applied, verified and exact restoration PASS')
    run('set','animations','99',ok=False)
    run('set','refresh','999',ok=False)
    print('Invalid values rejected PASS')
    ns,keys,_=GROUPS['animations']; before=snapshot(ns,keys)
    try:
        run('set','animations','0.5')
        root('runcon u:r:system_app:s0 cmd settings put global window_animation_scale 1.5')
        run('restore','animations',ok=False)
        assert snapshot(ns,keys)[0]=='1.5'
        assert 'TUNE_ANIMATIONS=Changed externally' in run('status')
    finally:
        root('runcon u:r:system_app:s0 cmd settings put global window_animation_scale 0.5')
        run('restore','animations')
    assert snapshot(ns,keys)==before
    print('External setting conflict preserved and recovery PASS')

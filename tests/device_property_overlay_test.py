"""Canary-only Zygisk overlay test; preserves HMA config and framework PIDs."""
import json, pathlib, shlex, sys, time
R=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb
from import_hma_config import rt
MOD='/data/adb/modules/iqoosu_property_overlay'
ZN='/data/adb/modules/zygisksu/bin/zygiskd'
OUT=R/'build/evidence/duck/overlay';OUT.mkdir(parents=True,exist_ok=True)

def push(local,remote):
    stage='/data/local/tmp/iqoosu-overlay-stage'
    p=adb('push',str(local),stage)
    if p.returncode: raise RuntimeError(p.stdout+p.stderr)
    rt('cp '+stage+' '+shlex.quote(remote)+' && rm -f '+stage)

def probe():
    rt('. /data/adb/iqoosu/android-env.sh; (am force-stop dev.iqoosu.probe </dev/null; am start -n dev.iqoosu.probe/.ProbeActivity </dev/null) 2>&1 | cat')
    for _ in range(50):
        time.sleep(.25)
        raw=rt('cat /data/user/0/dev.iqoosu.probe/files/probe.json 2>/dev/null || true')
        if raw:
            data=json.loads(raw)
            if 'error' in data:raise RuntimeError(data['error'])
            if 'nativeProperties' in data:return data
    raise RuntimeError('Native probe did not report')

def main():
    before=rt('pidof zygote64 system_server; getprop persist.sys.usb.config; getprop sys.usb.config; getprop sys.usb.state; id -u')
    (OUT/'before.txt').write_text(before)
    push(R/'build/privacy-probe/probe.apk','/data/local/tmp/iqoosu-property-probe.apk')
    print(rt('. /data/adb/iqoosu/android-env.sh; (pm install -r /data/local/tmp/iqoosu-property-probe.apk </dev/null) 2>&1 | cat'),flush=True)
    rt('rm -f /data/user/0/dev.iqoosu.probe/files/probe.json')
    base=probe();(OUT/'baseline.json').write_text(json.dumps(base,indent=2));print('Baseline',base['nativeProperties'],flush=True)
    rt('mkdir -p '+MOD+'/zygisk; touch '+MOD+'/disable; printf %s dev.iqoosu.probe > '+MOD+'/canary')
    prop=OUT/'module.prop';prop.write_text('id=iqoosu_property_overlay\nname=IQOOSu USB property overlay (canary)\nversion=0.1\nversionCode=1\nauthor=IQOOSu\ndescription=Private USB property snapshots; experimental canary only\n')
    push(prop,MOD+'/module.prop');push(R/'build/property-overlay.so',MOD+'/zygisk/arm64-v8a.so')
    rt('chmod 755 '+MOD+' '+MOD+'/zygisk; chmod 644 '+MOD+'/module.prop '+MOD+'/zygisk/arm64-v8a.so; chcon -R u:object_r:magisk_file:s0 '+MOD)
    try:
        rt('rm -f '+MOD+'/disable; '+ZN+' znmod enable iqoosu_property_overlay; '+ZN+' znmod reload iqoosu_property_overlay')
        print(rt(ZN+' status'),flush=True)
        rt('rm -f /data/user/0/dev.iqoosu.probe/files/probe.json')
        data=probe();(OUT/'scoped.json').write_text(json.dumps(data,indent=2));print('Canary',data['nativeProperties'],flush=True)
        checks=[]
        def check(name,actual,expected):checks.append(dict(name=name,actual=actual,expected=expected,passed=actual==expected))
        for key in ('persist.sys.usb.config','sys.usb.config','sys.usb.state'):
            for mode in ('callback','getprop'):
                check(key+' '+mode,data['nativeProperties'][key][mode],'none')
            check(key+' cached concurrent reads',data['nativeProperties'][key]['cached_reads_stable'],True)
        check('unrelated model',data['nativeProperties']['ro.product.model'],base['nativeProperties']['ro.product.model'])
        check('parent properties and framework PIDs',rt('pidof zygote64 system_server; getprop persist.sys.usb.config; getprop sys.usb.config; getprop sys.usb.state; id -u'),before)
        (OUT/'results.json').write_text(json.dumps(checks,indent=2))
        print(f'{sum(c["passed"] for c in checks)}/{len(checks)} checks passed',flush=True)
    finally:
        # Experimental payload stays disabled regardless of result.
        print(rt('touch '+MOD+'/disable; '+ZN+' znmod disable iqoosu_property_overlay'),flush=True)
        rt('rm -f /data/user/0/dev.iqoosu.probe/files/probe.json')
        restored=probe();(OUT/'restored.json').write_text(json.dumps(restored,indent=2))
        rt('rm -f /data/local/tmp/iqoosu-property-probe.apk')
        (OUT/'log.txt').write_text(rt('logcat -d -s IQOOSuOverlay:*'),encoding='utf-8')
    assert all(c['passed'] for c in checks), 'Canary failed; production activation withheld'

if __name__=='__main__':main()

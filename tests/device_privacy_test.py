"""Independent-UID API/capture checks on the attached test phone; restores settings."""
import json, pathlib, subprocess, sys, time, io
from PIL import Image
R=pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0,str(R/'tools'))
from app_root_phone import adb,root,ADB
OUT=R/'build/evidence/privacy';OUT.mkdir(parents=True,exist_ok=True)
results=[]
def shell(*args):
    p=adb('shell',*args)
    if p.returncode: raise RuntimeError(p.stdout+p.stderr)
    return p.stdout.strip()
def privileged(cmd):
    p=root(cmd)
    if p.returncode: raise RuntimeError(p.stdout+p.stderr)
    return p.stdout.strip()
def mask(n): privileged(f'sh /data/adb/iqoosu/hooks.sh set {n}')
def check(name,actual,expected):
    results.append(dict(check=name,actual=actual,expected=expected,passed=actual==expected))
    if actual!=expected: print('FAIL',name,repr(actual),'expected',repr(expected),flush=True)
def probe(secure=False,direct=False):
    shell('run-as','dev.iqoosu.probe','rm','-f','files/probe.json')
    shell('am','start','-n','dev.iqoosu.probe/.ProbeActivity','-f','0x10008000','--ez','secure',str(secure).lower(),'--ez','direct',str(direct).lower())
    for _ in range(30):
        time.sleep(.15)
        p=adb('shell','run-as','dev.iqoosu.probe','cat','files/probe.json')
        if p.returncode==0:
            data=json.loads(p.stdout)
            if 'error' in data: raise RuntimeError(data['error'])
            return data
    raise RuntimeError('Probe did not report')
def capture(name):
    time.sleep(.4)
    p=subprocess.run(ADB+['exec-out','screencap','-p'],capture_output=True,check=True)
    (OUT/(name+'.png')).write_bytes(p.stdout)
    im=Image.open(io.BytesIO(p.stdout)).convert('RGB')
    pixel=im.getpixel((im.width//2,im.height//2))
    return pixel[1]>200 and pixel[0]<40 and pixel[2]<40
def main():
    original_mask=shell('getprop','persist.sys.iqoosu.hooks') or '0'
    keys=[('secure','accessibility_enabled'),('secure','enabled_accessibility_services'),('global','adb_wifi_enabled')]
    original={(ns,key):shell('settings','get',ns,key) for ns,key in keys}
    (OUT/'original-settings.json').write_text(json.dumps({'mask':original_mask,'settings':[[ns,k,v] for (ns,k),v in original.items()]},indent=2))
    try:
        services=original[('secure','enabled_accessibility_services')]
        test='dev.iqoosu.probe/dev.iqoosu.probe.ProbeAccessibility'
        services=':'.join(dict.fromkeys(([services] if services not in ('','null') else [])+[test]))
        shell('settings','put','secure','enabled_accessibility_services',services)
        shell('settings','put','secure','accessibility_enabled','1')
        shell('settings','put','global','adb_wifi_enabled','1')
        mask(0);time.sleep(2)
        baseline=probe();(OUT/'baseline.json').write_text(json.dumps(baseline,indent=2))
        for key in ('adb_enabled','adb_wifi_enabled','development_settings_enabled','accessibility_enabled'):
            check('positive baseline '+key,baseline[key],1)
        check('positive accessibility manager',baseline['accessibilityManager'],True)
        check('positive enabled service',baseline['enabledServices']>0,True)
        for n in (1,2,4,8,15,31,0):
            mask(n);d=probe();(OUT/f'mask-{n}.json').write_text(json.dumps(d,indent=2))
            for key,bit in [('adb_enabled',12),('adb_wifi_enabled',4),('development_settings_enabled',2)]:
                expected=0 if n&bit else baseline[key]
                for suffix in ('','_string','_direct','_cursor','_selected','_bundleQuery'):
                    check(f'{n} {key}{suffix}',d[key+suffix],expected if not suffix else str(expected))
            for key in ('accessibility_enabled','enabledServices','installedServices'):
                check(f'{n} {key}',d[key],0 if n&1 else baseline[key])
            check(f'{n} accessibilityManager',d['accessibilityManager'],False if n&1 else baseline['accessibilityManager'])
            check(f'{n} service names',d.get('enabled_accessibility_services',''),'' if n&1 else baseline.get('enabled_accessibility_services',''))
            for key in ('usbAdb','usbBundleAdb'):
                check(f'{n} {key}',d[key],False if n&12 else baseline[key])
            check(f'{n} usb property',d['usbProperty'],'none' if n&12 else baseline['usbProperty'])
            check(f'{n} adbd property',d['adbdProperty'],'stopped' if n&4 else baseline['adbdProperty'])
            for key in ('tcpPortInt','tcpPortLong'):
                check(f'{n} {key}',d[key],-1 if n&4 else baseline[key])
            for ns,key in [('global','adb_enabled'),('global','adb_wifi_enabled'),('global','development_settings_enabled'),('secure','accessibility_enabled')]:
                check(f'{n} actual {key}',shell('settings','get',ns,key),'1')
            check(f'{n} actual usb',shell('getprop','sys.usb.state'),'adb')
            check(f'{n} root intact',privileged('id -u'),'0')
            print('Tested mask',n,flush=True)
        mask(0);probe();check('unsecured screenshot visible',capture('unsecured-baseline'),True)
        if not results[-1]['passed']:raise RuntimeError('Unlock the phone before screenshot tests')
        for direct in (False,True):
            for n in (0,16,0):
                mask(n);d=probe(True,direct);name=f'capture-{direct}-{n}-{len(results)}'
                check(name,capture(name),n==16)
        # Remove only the probe from module scope. A successful capture now
        # proves the system-server hook works without app-side flag changes.
        cli='. /data/adb/iqoosu/android-env.sh; sh /data/adb/modules/zygisk_vector/cli '
        privileged(cli+'scope rm dev.iqoosu.manager dev.iqoosu.probe/0')
        try:
            for n in (0,16,0):
                mask(n);shell('am','force-stop','dev.iqoosu.probe');d=probe(True,True)
                check(f'global {n} flag stays secure',d['secureFlag'],True)
                check(f'global {n} screenshot',capture(f'global-{n}-{len(results)}'),n==16)
        finally: privileged(cli+'scope add dev.iqoosu.manager dev.iqoosu.probe/0')
    finally:
        mask(int(original_mask))
        for (ns,key),value in original.items():
            if value=='null':shell('settings','delete',ns,key)
            else:shell('settings','put',ns,key,value)
        (OUT/'results.json').write_text(json.dumps(results,indent=2))
        print(f'{sum(x["passed"] for x in results)}/{len(results)} checks passed',flush=True)
    return all(x['passed'] for x in results)
if __name__=='__main__':sys.exit(0 if main() else 1)

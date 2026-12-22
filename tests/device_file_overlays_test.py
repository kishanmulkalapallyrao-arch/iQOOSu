"""Real app reads, isolation, rollback and validation for the userspace component.
Requires the two test APKs and the file overlay component already installed.
Never loads a kernel module or restarts the phone/framework.
"""
import hashlib,json,pathlib,shlex,sys,time,zipfile
R=pathlib.Path(__file__).resolve().parents[1];sys.path.insert(0,str(R/'tools'))
from app_root_phone import root
OUT=R/'build/evidence/file-overlays';OUT.mkdir(parents=True,exist_ok=True)
CLI='/data/adb/iqoosu/file-overlays-cli';BASE='/data/adb/iqoosu/file-overlays'
APP='dev.iqoosu.fileprobe';CONTROL='dev.iqoosu.filecontrol';MOD='/data/adb/modules/iqoosu_file_overlays'
TARGETS=['/system/etc/hosts','/system/etc/event-log-tags'];checks=[];ids=[]
def rt(command):
    p=root('. /data/adb/iqoosu/android-env.sh; '+command,timeout=30)
    if p.returncode:raise RuntimeError(p.stdout+p.stderr)
    return p.stdout.strip()
def cli(*args,error=False):
    raw=rt(CLI+' '+' '.join(shlex.quote(str(a)) for a in args))
    value=json.loads(next(line for line in raw.splitlines() if line.startswith('{')))
    if not error and 'error' in value:raise RuntimeError(value['error'])
    if error:assert 'error' in value,value
    return value
def check(name,ok,detail=None):
    checks.append(dict(name=name,passed=bool(ok),detail=detail));print(name,ok,flush=True)
    (OUT/'results.json').write_text(json.dumps(checks,indent=2),encoding='utf-8')
    assert ok,name
def launch(package):
    rt(f'rm -f /data/user/0/{package}/files/result.json; (am force-stop {package} </dev/null; am start -n {package}/dev.iqoosu.fileprobe.ProbeActivity </dev/null) 2>&1 | cat')
    for _ in range(40):
        raw=rt(f'cat /data/user/0/{package}/files/result.json 2>/dev/null')
        if raw:
            data=json.loads(raw);assert 'error' not in data,data
            return data
        time.sleep(.25)
    raise RuntimeError('Test app did not report')
def main():
    check('Production executable is separate from settings',rt(f'[ -f {CLI} ] && [ -x {CLI} ] && [ -d {BASE} ] && echo OK')=='OK')
    with zipfile.ZipFile(R/'build/IQOOSu.apk') as apk:
        expected=hashlib.sha256(apk.read('assets/file-overlays-cli')).hexdigest()
    check('Installed production executable matches APK',rt('sha256sum '+CLI).split()[0]==expected)
    state=cli('status');assert not state['rules'] and not state['enabled'],'Existing user rules: do not overwrite'
    boot=rt('cat /proc/sys/kernel/random/boot_id');pids=rt('pidof zygote64 system_server')
    ns=rt('readlink /proc/1/ns/mnt');original=launch(APP);control=launch(CONTROL)
    (OUT/'baseline.json').write_text(json.dumps(original,indent=2),encoding='utf-8')
    check('Runtime loaded',cli('status')['runtimeSeen'])
    uid=original['uid'];source='/data/local/tmp/iqoosu-overlay-hosts'
    rt(f'cp /system/etc/hosts {source}; echo "# IQOOSu selected-app fixture" >> {source}')
    digest=rt('sha256sum '+source).split()[0]
    for label,args in [
      ('Reject non-app UID',('add','0',APP,source,TARGETS[0])),
      ('Reject wrong owner',('add',uid+1,APP,source,TARGETS[0])),
      ('Reject relative source',('add',uid,APP,'relative',TARGETS[0])),
      ('Reject target outside supported directories',('add',uid,APP,source,'/data/local/tmp/iqoosu-overlay-hosts')),
      ('Reject missing target',('add',uid,APP,source,'/system/etc/iqoosu-does-not-exist')),
      ('Reject non-regular source',('add',uid,APP,'/dev/null',TARGETS[0])),
      ('Reject invalid rule ID',('remove','../rules.json'))]:
        check(label,'error' in cli(*args,error=True))
    rt('/data/adb/iqoosu/busybox truncate -s 8388609 /data/local/tmp/iqoosu-overlay-large')
    check('Reject oversized source','error' in cli('add',uid,APP,'/data/local/tmp/iqoosu-overlay-large',TARGETS[0],error=True))
    rule=cli('add',uid,APP,source,TARGETS[0]);ids.append(rule['id'])
    check('Reject duplicate target','error' in cli('add',uid,APP,source,TARGETS[0],error=True))
    try:
        cli('enable');check('Disposable namespace probe',cli('probe',uid,APP)['passed'])
        selected=launch(APP);(OUT/'selected.json').write_text(json.dumps(selected,indent=2),encoding='utf-8')
        check('Selected app reads replacement',selected[TARGETS[0]]==digest,selected)
        check('Unrelated target remains original',selected[TARGETS[1]]==original[TARGETS[1]])
        control=launch(CONTROL);check('Unselected app reads original',control[TARGETS[0]]==original[TARGETS[0]])
        global_hash=rt('sha256sum '+TARGETS[0]).split()[0];check('Root still reads original',global_hash==original[TARGETS[0]])
        mounts=rt(f'cat /proc/{selected["pid"]}/mountinfo');(OUT/'selected-mountinfo.txt').write_text(mounts,encoding='utf-8')
        rows=[line.split() for line in mounts.splitlines() if line.split()[4]==TARGETS[0]]
        check('App mount is read-only',bool(rows) and 'ro' in rows[-1][5].split(','))
        status=cli('status');last=status['rules'][0]['lastRun'];check('Applied result references live app',last['result']=='applied' and last['live'] and last['pid']==selected['pid'])
        cli('rule-off',ids[0]);check('Per-rule disable restores next launch',launch(APP)[TARGETS[0]]==original[TARGETS[0]])
        cli('rule-on',ids[0]);cli('disable');check('Master disable restores next launch',launch(APP)[TARGETS[0]]==original[TARGETS[0]])
        cli('enable')
        second=cli('add',uid,APP,source,TARGETS[1]);ids.append(second['id'])
        payload=BASE+'/files/'+ids[1];rt('chcon u:object_r:magisk_file:s0 '+payload)
        failed=launch(APP);check('Second-rule failure discards first mount',all(failed[t]==original[t] for t in TARGETS))
        last=cli('status')['rules'][0]['lastRun'];check('Failure is reported for whole transaction',last['result']=='failed' and set(last['ids'])==set(ids),last)
        rt('chcon u:object_r:system_file:s0 '+payload)
        rt('mv '+payload+' '+payload+'.test-backup')
        try:
            check('Missing snapshot fails without applying other rules',launch(APP)[TARGETS[0]]==original[TARGETS[0]])
            check('Missing snapshot replaces stale success state',cli('status')['rules'][0]['lastRun']['result']=='failed')
        finally:rt('mv '+payload+'.test-backup '+payload)
        rt('touch '+MOD+'/disable')
        try:
            check('Disabled component is not reported loaded',not cli('status')['runtimeSeen'])
            check('Disabled component leaves app original',launch(APP)[TARGETS[0]]==original[TARGETS[0]])
        finally:rt('rm -f '+MOD+'/disable')
        for id in ids:cli('remove',id)
        ids.clear();check('Removed rules restore originals',all(launch(APP)[t]==original[t] for t in TARGETS))
        check('Kernel boot ID unchanged',rt('cat /proc/sys/kernel/random/boot_id')==boot)
        check('Framework PIDs unchanged during tests',rt('pidof zygote64 system_server')==pids)
        check('Init namespace unchanged',rt('readlink /proc/1/ns/mnt')==ns)
        check('Both global files unchanged',all(rt('sha256sum '+t).split()[0]==original[t] for t in TARGETS))
    finally:
        cli('disable')
        for id in ids:cli('remove',id)
        rt(f'(am force-stop {APP} </dev/null; am force-stop {CONTROL} </dev/null) 2>&1 | cat; rm -f /data/local/tmp/iqoosu-overlay-hosts /data/local/tmp/iqoosu-overlay-large')
    print(f'{len(checks)} checks passed',flush=True)
if __name__=='__main__':main()

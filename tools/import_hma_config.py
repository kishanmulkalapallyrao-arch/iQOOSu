"""Import an HMA v93 backup on the pinned test phone, retaining rollback evidence."""
import datetime
import hashlib
import json
import pathlib
import shlex
import sys
import time
from app_root_phone import adb, root

CONFIG = '/data/misc/hide_my_applist_xcgfmmcnguzujgia/config.json'
BASE = '/data/adb/iqoosu'

def rt(command):
    result = root('( ' + command + '; ); rc=$?; echo __HMA_RC=$rc', timeout=100)
    body, sep, status = result.stdout.rpartition('__HMA_RC=')
    if result.returncode or not sep or status.strip() != '0':
        raise RuntimeError(result.stdout + result.stderr)
    return body.strip()

def restart():
    old = rt('pidof system_server || true')
    rt(BASE+'/runner foreground /dev/null /system/bin/sh '+BASE+'/control.sh restart')
    for _ in range(90):
        time.sleep(1)
        current = rt('pidof system_server || true')
        if current and current != old and 'HMA_RUNNING=1' in rt('sh '+BASE+'/compat.sh status'):
            time.sleep(3)
            return
    raise RuntimeError('HMA did not initialize after restart')

def main():
    source = pathlib.Path(sys.argv[1])
    raw = source.read_bytes()
    config = json.loads(raw.decode('utf-8-sig'))
    if config.get('configVersion') != 93 or not isinstance(config.get('scope'), dict):
        raise ValueError('Expected HMA config v93 with a scope object')
    stamp = datetime.datetime.now().strftime('%Y%m%d-%H%M%S')
    evidence = pathlib.Path(__file__).resolve().parents[1]/'build/evidence/hma-config-import'/stamp
    evidence.mkdir(parents=True)
    original = rt('cat '+shlex.quote(CONFIG))
    json.loads(original)
    (evidence/'before.json').write_text(original, encoding='utf-8')
    normalized = evidence/'import.json'
    normalized.write_text(json.dumps(config, ensure_ascii=False, separators=(',', ':')), encoding='utf-8')
    remote = '/data/local/tmp/iqoosu-hma-import-'+stamp+'.json'
    pushed = adb('push', str(normalized), remote)
    if pushed.returncode: raise RuntimeError(pushed.stderr)
    backup = CONFIG+'.iqoosu-backup-'+stamp
    # cp -p retains owner, mode and SELinux context; publish on the same filesystem.
    rt('cp -p '+shlex.quote(CONFIG)+' '+shlex.quote(backup)+' && cp -p '+shlex.quote(CONFIG)+' '+shlex.quote(CONFIG+'.new')+
       ' && cat '+shlex.quote(remote)+' > '+shlex.quote(CONFIG+'.new')+' && mv '+shlex.quote(CONFIG+'.new')+' '+shlex.quote(CONFIG))
    try:
        assert json.loads(rt('cat '+shlex.quote(CONFIG))) == config
        print('Config imported; restarting HMA to load it.', flush=True)
        restart()
        assert json.loads(rt('cat '+shlex.quote(CONFIG))) == config
        report = dict(sourceSHA256=hashlib.sha256(raw).hexdigest(), configVersion=93,
                      scopeCount=len(config['scope']), deviceBackup=backup,
                      verifiedAfterRestart=True, status=rt('sh '+BASE+'/compat.sh status'))
        (evidence/'result.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
        print(json.dumps(report, indent=2), flush=True)
    except BaseException:
        rt('cp -p '+shlex.quote(backup)+' '+shlex.quote(CONFIG))
        restart()
        raise
    finally:
        rt('rm -f '+shlex.quote(remote))

if __name__ == '__main__': main()

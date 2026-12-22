import json
from pathlib import Path
import shlex
import subprocess

BASE = Path(__file__).resolve().parent
ADB = ['adb']

def root(cmd):
    r = subprocess.run(ADB + ['shell', 'sux -c ' + shlex.quote(cmd)], capture_output=True, text=True, timeout=15)
    print(r.stdout, r.stderr)
    return r.stdout

if __name__ == '__main__':
    assert 'uid=0(root)' in root('id; getenforce')
    subprocess.run(ADB + ['push', str(BASE / 'sux-test'), '/data/local/tmp/iqoosu-sux-test'], check=True)
    root('chmod 755 /data/local/tmp/iqoosu-sux-test; chcon u:object_r:system_file:s0 /data/local/tmp/iqoosu-sux-test; nohup /data/local/tmp/iqoosu-sux-test --daemon </dev/null >/data/local/tmp/iqoosu-sux-test.log 2>&1 &')
    out = subprocess.run(ADB + ['shell', '/data/local/tmp/iqoosu-sux-test -c ' + shlex.quote('id; id -Z; getenforce; echo CANDIDATE_OK')], capture_output=True, text=True, timeout=10)
    print(out.stdout, out.stderr)
    assert 'CANDIDATE_OK' in out.stdout and 'u:r:kernel:s0' in out.stdout
    info = root('echo INIT_NS; readlink /proc/1/ns/mnt; echo ROOT_NS; readlink /proc/$$/ns/mnt; echo MOUNTS; cat /proc/self/mountinfo | grep -E "virt/bin|sux|tempshell"; echo CANDIDATE; cat /data/local/tmp/iqoosu-sux-test.log')
    shell = subprocess.run(ADB + ['shell', 'echo SHELL_NS; readlink /proc/$$/ns/mnt; cat /proc/self/mountinfo | grep -E "virt/bin|sux|tempshell"'], capture_output=True, text=True, timeout=10)
    (BASE / 'mount-inspection.json').write_text(json.dumps({'root': info, 'shell': shell.stdout}, indent=2))
    print(shell.stdout)

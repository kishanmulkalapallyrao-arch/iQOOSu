"""Replace the runtime tmpfs sux atomically after separate-socket tests."""
import hashlib
import json
from pathlib import Path
import shlex
import subprocess
import time
from prepare_test import ADB, BASE, root

DEV = '/data/local/tmp/iqoosu-sux'
LIVE = '/apex/com.android.virt/bin/sux'
tests = json.loads((BASE / 'candidate-terminal-tests.json').read_text())
assert len(tests) == 5 and all(v['passed'] for v in tests.values())
assert 'u:r:kernel:s0' in root('id -Z; getenforce')
subprocess.run(ADB + ['push', str(BASE / 'sux-fixed'), '/data/local/tmp/iqoosu-sux-fixed'], check=True)
out = root(f'mkdir -p {DEV}; if [ ! -f {DEV}/original-sux ]; then cp {LIVE} {DEV}/original-sux; fi; '
           f'sha256sum {DEV}/original-sux; cp /data/local/tmp/iqoosu-sux-fixed {LIVE}.iqoosu-new && '
           f'chmod 755 {LIVE}.iqoosu-new && chcon u:object_r:system_file:s0 {LIVE}.iqoosu-new && '
           f'mv -f {LIVE}.iqoosu-new {LIVE} && echo REPLACED_OK')
assert 'REPLACED_OK' in out
# A fresh handler inherits kernel from the existing root daemon.
root(f'nohup {LIVE} --daemon </dev/null >{DEV}/daemon.log 2>&1 &')
time.sleep(.3)
out = root(f'id; id -Z; getenforce; echo DEPLOYED_OK; cat {DEV}/daemon.log; sha256sum {LIVE}')
expected = hashlib.sha256((BASE / 'sux-fixed').read_bytes()).hexdigest()
assert 'DEPLOYED_OK' in out and 'u:r:kernel:s0' in out and expected in out and 'Enforcing' in out
(BASE / 'deployment.json').write_text(json.dumps({'verification': out, 'sha256': expected, 'backup': DEV + '/original-sux'}, indent=2))

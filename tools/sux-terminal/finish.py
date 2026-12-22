import json
import shlex
import subprocess
from prepare_test import ADB, BASE, root

record = {}
# Only retire the daemon PIDs created during our domain/candidate experiments.
# Leave any daemon with a live child alone, as well as all original user daemons.
for pid, expected in [(18342, 'sux'), (19510, 'sux'), (20170, 'iqoosu-sux-test')]:
    cmd = f'if [ -d /proc/{pid} ]; then echo EXE; readlink /proc/{pid}/exe; echo ARGS; tr "\\000" " " </proc/{pid}/cmdline; echo; echo CHILDREN; ps -A -o PID,PPID,STAT,ARGS | awk \'$2 == {pid}\'; fi'
    out = root(cmd)
    record[str(pid)] = out
    if not out:
        continue
    parts = out.split('CHILDREN\n', 1)
    assert len(parts) == 2
    header = parts[0]
    children = parts[1].strip().splitlines()
    if '--daemon' in header and expected in header and all(line.split()[2].startswith('Z') for line in children):
        record[str(pid) + '_cleanup'] = root(f'kill -KILL {pid}; echo RETIRED_{pid}')
    else:
        record[str(pid) + '_cleanup'] = 'retained: identity or active-child check'

record['final'] = root('id; id -Z; getenforce; /data/local/tmp/iqoosu-audit-status; echo COMMAND_OK; '
                       'cat /proc/sys/kernel/random/boot_id; ps -A -o PID,PPID,ARGS | grep -E "[w]atchdog|[r]ollback|[s]et-enforce|[s]ux --daemon"')
assert 'uid=0(root)' in record['final'] and 'Enforcing' in record['final'] and 'COMMAND_OK' in record['final']
(BASE / 'final-state.json').write_text(json.dumps(record, indent=2))

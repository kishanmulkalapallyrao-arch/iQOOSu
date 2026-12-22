"""Run as root on Linux: python3 tests/test_runner.py.

Tests descendant cleanup, timeout, exit status and release of inherited locks.
All test files stay in a TemporaryDirectory; no Android services are involved.
"""
import pathlib
import subprocess
import tempfile
import time
import os
import fcntl

assert os.getuid() == 0
with tempfile.TemporaryDirectory(prefix='iqoosu-runner-') as directory:
    base = pathlib.Path(directory)
    runner = base / 'runner'
    subprocess.run(['gcc', '-O2', '-Wall', '-Wextra', '-Werror',
                    str(pathlib.Path(__file__).resolve().parents[1] / 'native/runner.c'),
                    '-o', str(runner)], check=True)
    def run(seconds, script):
        return subprocess.run([str(runner), 'supervise', str(seconds), '/bin/sh', '-c', script],
                              cwd=base, timeout=seconds + 6).returncode
    assert run(2, 'exit 23') == 23
    assert run(2, 'exit 0') == 0
    assert run(1, '(sleep 2; echo escaped > late) & wait') == 124
    assert run(2, '(sleep 2; echo escaped > orphan) & exit 0') == 0
    time.sleep(2.2)
    assert not (base / 'late').exists() and not (base / 'orphan').exists()
    assert run(1, 'exec 9>lock; flock 9; (sleep 20) & wait') == 124
    with open(base / 'lock', 'w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    assert run(2, 'kill -TERM $$') == 143
    locked = [str(runner), 'lock', '1', str(base / 'native-lock'), '/bin/sh', '-c']
    assert subprocess.run(locked + ['exit 29']).returncode == 29
    assert subprocess.run(locked + ['kill -TERM $$']).returncode == 143
    # Parent retains ownership even when a shell closes all inherited FDs.
    child = subprocess.Popen(locked + ['exec 3>&- 4>&- 5>&- 6>&- 7>&- 8>&- 9>&-; echo ready > ready; sleep 3'], cwd=base)
    deadline = time.monotonic() + 3
    while not (base / 'ready').exists() and time.monotonic() < deadline:
        time.sleep(.02)
    assert (base / 'ready').exists()
    blocked = subprocess.run(locked + ['echo bad > unexpected'], cwd=base, timeout=3)
    assert blocked.returncode == 75 and not (base / 'unexpected').exists()
    child.wait(timeout=4)
    assert subprocess.run(locked + ['true']).returncode == 0
    assert subprocess.run([str(runner), 'lock', '1', str(base / 'missing/lock'), '/bin/true']).returncode == 73
    (base / 'symlink').symlink_to(base / 'native-lock')
    assert subprocess.run([str(runner), 'lock', '1', str(base / 'symlink'), '/bin/true']).returncode == 73
    # A timed out writer and its parent lock are killed together.
    assert run(1, str(runner)+' lock 1 '+str(base / 'native-lock')+' /bin/sh -c "sleep 20"') == 124
    assert subprocess.run(locked + ['true']).returncode == 0
    print('PASS: native parent locks, contention deadline, shell FD closure, symlink rejection, supervised lock cleanup.')
    print('PASS: child exits, timeout, orphan cleanup, no delayed writes, lock release, signal exit.')

"""Real Android PTY regressions, with the outer shell checking termios."""
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import threading
import time

BASE = Path(__file__).resolve().parent
ADB = ['adb']
BINARY = sys.argv[1] if len(sys.argv) > 1 else '/data/local/tmp/iqoosu-sux-test'
TAG = sys.argv[2] if len(sys.argv) > 2 else 'candidate'
results = {}

def test(kind):
    chunks = []
    redirect = ' > /data/local/tmp/iqoosu-sux-redirect.txt' if kind == 'redirect' else ''
    wrapper = ('echo WRAPPER_PID=$$; before=$(stty -g); ' + shlex.quote(BINARY) + redirect + '; rc=$?; '
               'after=$(stty -g); [ "$before" = "$after" ] && echo TERM_RESTORED; echo CLIENT_RC=$rc')
    p = subprocess.Popen(ADB + ['shell', '-tt', wrapper], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    def reader():
        while True:
            b = os.read(p.stdout.fileno(), 4096)
            if not b:
                break
            chunks.append(b)
    t = threading.Thread(target=reader, daemon=True)
    t.start()
    def output():
        return b''.join(chunks).decode(errors='replace').replace('\r', '')
    def send(b):
        p.stdin.write(b)
        p.stdin.flush()
    def waitfor(pattern, timeout=5):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if re.search(pattern, output()):
                return
            time.sleep(.05)
        raise AssertionError((pattern, output()))
    try:
        if kind == 'redirect':
            time.sleep(1)
        else:
            waitfor(r' # ')
        send(b'id; id -Z; getenforce\n')
        if kind != 'redirect':
            waitfor(r'\nEnforcing\n')
            assert 'uid=0(root)' in output() and '\nu:r:kernel:s0\n' in output()
        if kind == 'ctrl_c':
            send(b'sleep 30\n')
            time.sleep(.5)
            send(b'\x03')
            time.sleep(.2)
            send(b'echo CTRL_C_OK\n')
            waitfor(r'\nCTRL_C_OK\n')
        if kind == 'signal':
            send(b'echo SHELL_PID=$$\n')
            waitfor(r'\nSHELL_PID=\d+\n')
            shell_pid = re.search(r'\nSHELL_PID=(\d+)\n', output()).group(1)
            # Locate just this test client by its child relationship to wrapper.
            q = subprocess.run(ADB + ['shell', 'sux -c ' + shlex.quote('ps -A -o PID,PPID,ARGS')], capture_output=True, text=True, timeout=10)
            wrapper_pid = re.search(r'WRAPPER_PID=(\d+)', output()).group(1)
            clients = [line.split()[0] for line in q.stdout.splitlines() if len(line.split()) >= 3 and line.split()[1] == wrapper_pid and line.split()[2] in (BINARY, BINARY.rsplit('/', 1)[-1])]
            assert len(clients) == 1, clients
            subprocess.run(ADB + ['shell', 'sux -c ' + shlex.quote('kill -TERM ' + clients[0])], capture_output=True, timeout=10)
        elif kind == 'ctrl_d':
            send(b'\x04')
        else:
            send(b'exit\n')
        p.wait(timeout=5)
        t.join(timeout=2)
        out = output()
        assert 'TERM_RESTORED' in out, out
        assert ('CLIENT_RC=143' if kind == 'signal' else 'CLIENT_RC=0') in out, out
        if kind == 'redirect':
            q = subprocess.run(ADB + ['shell', 'cat /data/local/tmp/iqoosu-sux-redirect.txt'], capture_output=True, text=True, timeout=5)
            assert 'uid=0(root)' in q.stdout and 'Enforcing' in q.stdout, q.stdout
            out += '\nREDIRECTED:\n' + q.stdout
        results[kind] = {'passed': True, 'output': out}
        print(kind, 'PASS', flush=True)
    finally:
        if p.poll() is None:
            p.terminate()
            p.wait(timeout=5)
        t.join(timeout=2)
        results.setdefault(kind, {'passed': False, 'output': output()})
        (BASE / (TAG + '-terminal-tests.json')).write_text(json.dumps(results, indent=2))

for kind in ['exit', 'ctrl_c', 'ctrl_d', 'redirect', 'signal']:
    test(kind)

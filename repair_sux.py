"""Expose the owner's existing sux mount to Zygote and IQOOSu after re-rooting.

Requires working ADB sux. Does not install root or restart Android.
"""
import pathlib
import shlex
import subprocess

ROOT = pathlib.Path(__file__).resolve().parent
REMOTE = '/data/local/tmp/iqoosu-repair-sux.sh'

subprocess.run(['adb', 'push', str(ROOT / 'app/src/main/assets/repair-sux.sh'), REMOTE], check=True)
result = subprocess.run(['adb', 'shell', 'sux -c ' + shlex.quote('/system/bin/sh ' + REMOTE)],
                        capture_output=True, text=True, timeout=60)
print(result.stdout, end='')
print(result.stderr, end='')
if 'IQOOSU_SUX_REPAIR=0' not in result.stdout.splitlines():
    raise SystemExit('sux visibility repair failed; see output above')

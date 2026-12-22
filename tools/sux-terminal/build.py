"""Build protocol-compatible sux plus a separate-socket test copy."""
from pathlib import Path
import subprocess

BASE = Path(__file__).resolve().parent
CLANG = Path.home() / 'scoop/apps/android-clt/current/ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64/bin/aarch64-linux-android28-clang.cmd'
for name, extra in [
    ('sux-fixed', []),
    ('sux-test', ['-DSOCK_PATH="/data/local/tmp/iqoosu-sux-test.sock"']),
]:
    subprocess.run([str(CLANG), '-O2', '-Wall', '-Wextra', '-Werror', '-static',
                    *extra, str(BASE / 'su.c'), '-o', str(BASE / name)], check=True)
    print('Built', name)

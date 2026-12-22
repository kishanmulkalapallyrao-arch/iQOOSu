"""Probe loader admission with invalid inputs; never submit a module image."""
import json
import pathlib
import shlex
import uuid

from app_root_phone import adb
from import_hma_config import rt

ROOT = pathlib.Path(__file__).resolve().parents[1]
STATE = ('cat /proc/sys/kernel/random/boot_id; '
         'pidof zygote64 system_server vectord zygiskd zygote_next; '
         "cut -d ' ' -f 1 /proc/modules | sort; "
         'sha256sum /data/misc/hide_my_applist_xcgfmmcnguzujgia/config.json')


def main():
    binary = ROOT / 'build/nomount-loader-probe'
    remote = '/data/local/tmp/iqoosu-loader-probe-' + uuid.uuid4().hex
    before = rt(STATE)
    try:
        pushed = adb('push', str(binary), remote)
        if pushed.returncode:
            raise RuntimeError(pushed.stderr)
        rt('chmod 755 ' + shlex.quote(remote))
        root_result = json.loads(rt(shlex.quote(remote)))
        shell = adb('shell', remote)
        if shell.returncode:
            raise RuntimeError(shell.stdout + shell.stderr)
        shell_result = json.loads(shell.stdout)
        environment = rt('id; cat /proc/self/attr/current; '
                         'cat /proc/sys/kernel/modules_disabled; '
                         'cat /sys/module/module/parameters/sig_enforce 2>/dev/null || true')
        after = rt(STATE)
        result = dict(root=root_result, shell=shell_result, environment=environment,
                      before=before, after=after, runtimePreserved=before == after,
                      validModuleSubmitted=False)
        dest = ROOT / 'build/evidence/duck/nomount-loader-admission.json'
        dest.write_text(json.dumps(result, indent=2), encoding='utf-8')
        assert root_result['uid'] == 0
        assert shell_result['uid'] == 2000
        for context in (root_result, shell_result):
            assert context['init_null']['result'] == -1
            assert context['finit_invalid_fd']['result'] == -1
        assert before == after, 'Runtime changed during admission diagnostics'
        print(json.dumps({key: value for key, value in result.items()
                          if key not in ('before', 'after')}, indent=2))
    finally:
        rt('rm -f ' + shlex.quote(remote))


if __name__ == '__main__':
    main()

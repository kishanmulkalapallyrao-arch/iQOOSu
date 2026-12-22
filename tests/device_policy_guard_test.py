"""Exercise the production policy guard with a fake loader (never loads policy)."""
import json
import pathlib
import shlex
import sys
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
from import_hma_config import rt
from app_root_phone import adb


def main():
    remote = '/data/adb/iqoosu/guard-test-' + uuid.uuid4().hex
    stage = '/data/local/tmp/iqoosu-guard-test.sh'
    fake = r'''#!/system/bin/sh
set -eu
case "${MODE:-ok}" in
  passthrough) printf '%s\n' "$@"; exit 0;;
  fail) exit 42;;
  diagnostic) echo 'Syntax error, exit status zero' >&2; exit 0;;
esac
[ "${MODE:-ok}" != repeat ] || echo 'Type existing_type already exists' >&2
if [ "$1" = --save ]; then
  target=$2; shift 2
  printf 'save\n' >> "$TESTDIR/events"
  printf '%s\n' "$@" > "$TESTDIR/args"
  [ "${MODE:-ok}" != slow ] || sleep 1
  case "${MODE:-ok}" in
    malformed) printf bad > "$target";;
    symlink) rm "$target"; ln -s "$TESTDIR/sentinel" "$target";;
    *) cp /odm/etc/selinux/precompiled_sepolicy "$target"
       printf '\001\000\000\000' | dd of="$target" bs=1 seek=20 conv=notrunc 2>/dev/null;;
  esac
elif [ "$1" = --load ]; then
  [ "$3" = --live ]
  flags=$(od -An -tx1 -j20 -N4 "$2" | tr -d ' \n')
  [ "$flags" = 010000c0 ] || exit 71
  printf 'load\n' >> "$TESTDIR/events"
  [ "${MODE:-ok}" != loadfail ] || exit 43
else
  exit 70
fi
'''
    script = r'''#!/system/bin/sh
set -eu
export TESTDIR=REMOTE
G=/data/local/tmp/iqoosu-policy-guard
T=$TESTDIR/fake
mkdir -m700 "$TESTDIR"
trap 'rm -f "$TESTDIR/fake" "$TESTDIR/events" "$TESTDIR/args" "$TESTDIR/sentinel" "$TESTDIR/out"; rmdir "$TESTDIR"' EXIT
cat > "$T" <<'FAKE_END'
FAKE
FAKE_END
chmod 700 "$T"
checks=0
check() { "$@"; checks=$((checks+1)); }
expect() {
  wanted=$1; shift
  set +e
  "$@" > "$TESTDIR/out" 2>&1
  result=$?
  set -e
  check test "$result" = "$wanted"
}
expect 2 "$G"
expect 127 "$G" /does/not/exist
expect 2 "$G" relative-tool --live
expect 2 "$G" "$T" --save /dev/null --live
expect 0 env MODE=passthrough "$G" "$T" 'argument with spaces' '' '--live-ish'
check test "$(cat "$TESTDIR/out")" = "$(printf 'argument with spaces\n\n--live-ish')"
expect 42 env MODE=fail "$G" "$T" --live
check test ! -e "$TESTDIR/events"
expect 5 env MODE=diagnostic "$G" "$T" --live
check test ! -e "$TESTDIR/events"
expect 4 env MODE=malformed "$G" "$T" --live
check test "$(cat "$TESTDIR/events")" = save
printf preserved > "$TESTDIR/sentinel"
expect 4 env MODE=symlink "$G" "$T" --live
check test "$(cat "$TESTDIR/sentinel")" = preserved
: > "$TESTDIR/events"
expect 0 "$G" "$T" --live --live 'allow a b c { read write }' 'literal;$HOME'
check test "$(cat "$TESTDIR/args")" = "$(printf 'allow a b c { read write }\nliteral;$HOME')"
check test "$(cat "$TESTDIR/events")" = "$(printf 'save\nload')"
expect 43 env MODE=loadfail "$G" "$T" --live
expect 0 env MODE=repeat "$G" "$T" --live
: > "$TESTDIR/events"
MODE=slow "$G" "$T" --live & one=$!
MODE=slow "$G" "$T" --live & two=$!
wait "$one"; wait "$two"
check test "$(cat "$TESTDIR/events")" = "$(printf 'save\nload\nsave\nload')"
for path in /data/adb/iqoosu/policy-??????; do check test ! -e "$path"; done
printf 'POLICY_GUARD_ASSERTIONS=%s\n' "$checks"
'''.replace('REMOTE', shlex.quote(remote)).replace('FAKE\n', fake + '\n')
    local = ROOT / 'build/policy-guard-integration.sh'
    local.write_text(script, encoding='utf-8', newline='\n')
    for source, target in [(ROOT / 'app/src/main/assets/policy-guard', '/data/local/tmp/iqoosu-policy-guard'), (local, stage)]:
        p = adb('push', str(source), target)
        if p.returncode:
            raise RuntimeError(p.stderr)
    output = rt('chmod 700 /data/local/tmp/iqoosu-policy-guard && sh ' + stage)
    print(output)
    dest = ROOT / 'build/evidence/duck/boundaries/policy-guard-tests.json'
    dest.write_text(json.dumps({'result': output, 'loadsRealPolicy': False}, indent=2), encoding='utf-8')


if __name__ == '__main__':
    main()

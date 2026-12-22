#!/system/bin/sh
set -eu
BASE=/data/adb/iqoosu
STATE=$BASE/state
PROPERTY=persist.sys.iqoosu.hooks
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'Root is required'
mkdir -p "$STATE"
case "${1:-status}" in
    status)
        echo "HOOKS_MASK=$(getprop "$PROPERTY")"
        configured=0; [ ! -f "$STATE/hooks-configured" ] || configured=1
        echo "HOOKS_CONFIGURED=$configured"
        loaded=0
        if [ -f /data/system/iqoosu-hooks-status ]; then
            cat /data/system/iqoosu-hooks-status
            if grep -qx "HOOKS_PID=$(pidof system_server)" /data/system/iqoosu-hooks-status && grep -qx 'HOOKS_VERSION=2' /data/system/iqoosu-hooks-status && grep -q '^HOOKS_WINDOW=[1-9]' /data/system/iqoosu-hooks-status && grep -q '^HOOKS_SURFACE=[1-9]' /data/system/iqoosu-hooks-status && grep -q '^HOOKS_LAYOUT=[1-9]' /data/system/iqoosu-hooks-status; then loaded=1; fi
        fi
        echo "HOOKS_LOADED=$loaded"
        ;;
    configure)
        shift
        pidof vectord >/dev/null || fail 'Enable Vector first'
        . "$BASE/android-env.sh"
        CLI=/data/adb/modules/zygisk_vector/cli
        sh "$CLI" modules enable dev.iqoosu.manager > "$BASE/logs/hooks-scope.log" 2>&1 || fail 'Cannot enable IQOOSu hooks in Vector'
        sh "$CLI" scope set dev.iqoosu.manager "$@" >> "$BASE/logs/hooks-scope.log" 2>&1 || fail 'Cannot update Vector app scope'
        echo 1 > "$STATE/hooks-configured"
        ;;
    set)
        case "${2:-}" in ''|*[!0-9]*) fail 'Invalid hook selection';; esac
        [ "$2" -le 31 ] || fail 'Invalid hook selection'
        [ "$2" = 0 ] || [ -f "$STATE/hooks-configured" ] || fail 'Set up app privacy first'
        setprop "$PROPERTY" "$2" || fail 'Cannot save hook selection'
        [ "$(getprop "$PROPERTY")" = "$2" ] || fail 'Hook selection was not saved'
        ;;
    *) fail 'Unknown hook operation';;
esac

#!/system/bin/sh
# Package Studio has no dependency on a KernelSU boot module. A root supervisor
# survives Android's controlled restart and restores the backup if startup fails.
export PATH=/system/bin:/vendor/bin
BASE=/data/adb/iqoosu
STATE=/data/adb/package_studio
BB=$BASE/busybox
SELF=$BASE/package-studio.sh
umask 077
mkdir -p "$STATE" "$BASE/logs" || exit 1
[ "$(id -u)" = 0 ] || exit 1
. "$BASE/android-env.sh"
export CLASSPATH=$BASE/ports/package_studio/studio.jar
studio() { /system/bin/app_process /system/bin local.lab.packagestudio.Studio "$@"; }
# Only fixed, internal phase/message strings are written here. Rename makes
# status readable while the worker owns the database lock.
restart_status() {
    owner=${RESTART_PID:-0}
    tick=0
    [ "$owner" = 0 ] || tick=$(cat "/proc/$owner/stat" | sed 's/.*) //' | awk '{print $20}')
    boot=$(cat /proc/sys/kernel/random/boot_id)
    uptime=$(cut -d. -f1 /proc/uptime)
    printf '{"phase":"%s","message":"%s","pid":%s,"startTicks":"%s","bootId":"%s","uptime":%s}\n' "$1" "$2" "$owner" "$tick" "$boot" "$uptime" > "$STATE/restart.json.$$" &&
        mv -f "$STATE/restart.json.$$" "$STATE/restart.json"
}
fail() { echo "$*" >&2; exit 1; }
worker_fail() { restart_status failed "$*"; fail "$*"; }
restore_root() {
    restart_status restoring-root 'Android is running. Restoring app root access.'
    IQOOSU_RECOVERY=1 "$BASE/runner" supervise 25 /system/bin/sh "$BASE/app-root.sh" start
}
stopped() {
    [ -z "$(pidof system_server zygote64 zygote32)" ] || return 1
    for svc in zygote zygote_secondary; do
        case "$(getprop init.svc.$svc)" in running|restarting) return 1;; esac
    done
}
stop_android() {
    /system/bin/stop || return 1
    n=0
    until stopped; do sleep 1; n=$((n+1)); [ "$n" -lt 20 ] || return 1; done
    setprop sys.boot_completed 0 || return 1
}
start_android() { /system/bin/start; }
wait_android() {
    n=0
    while [ "$(getprop sys.boot_completed)" != 1 ] || [ -z "$(pidof system_server)" ]; do
        sleep 2; n=$((n+1)); [ "$n" -lt 45 ] || return 1
    done
    # Binder shellCommand passes stdio to system_server. It cannot use this
    # root worker's private log descriptors; capture both outputs through a pipe.
    n=0
    while :; do
        ready=$(/system/bin/timeout --foreground -k 2 3 cmd package path android </dev/null 2>&1)
        result=$?
        if [ "$result" = 0 ] && printf '%s\n' "$ready" | grep -q '^package:'; then return 0; fi
        n=$((n+1)); [ "$n" -lt 5 ] || { printf '%s\n' "$ready"; return 1; }
        sleep 1
    done
}
case "$1" in
    worker)
        # Android mksh closes inherited numbered descriptors. Native parents
        # retain these locks; each acquisition has a bounded wait.
        if [ "$2" != locked ]; then
            RESTART_PID=$$
            export RESTART_PID
            restart_status waiting 'Waiting for Package Studio and root operations to finish.' || exit 1
            "$BASE/runner" lock 10 "$BASE/package-studio.lock" \
                "$BASE/runner" lock 1 "$BASE/restart.lock" \
                "$BASE/runner" lock 1 "$BASE/operation.lock" \
                /system/bin/sh "$SELF" worker locked "$2" "$3"
            result=$?
            case "$result" in
                73|75) worker_fail 'Another root operation is busy or its lock could not be opened. No restart was started. Try again when it finishes.';;
            esac
            # A failure without a terminal status must remain visible as well.
            if [ "$result" != 0 ] && ! grep -q '"phase":"failed"' "$STATE/restart.json"; then
                restart_status failed 'The restart worker stopped before completing. Check history and backup recovery before retrying.'
            fi
            exit "$result"
        fi
        mode=$3
        payload=$4
        restart_status checking 'Checking the queued edit and restart requirements.'
        if [ "$mode" = apply ]; then check=runtime-check; else check=recovery-check; fi
        "$BASE/runner" supervise 15 /system/bin/sh "$SELF" "$check" "$payload" ||
            worker_fail 'The transaction changed or restart checks failed. Refresh and review the queued edit.'
        sleep 2
        if [ "$mode" = apply ]; then
            "$BASE/runner" supervise 135 /system/bin/sh "$SELF" apply-offline
            result=$?
            if [ "$result" = 0 ]; then
                echo 'Package transaction confirmed.'
                if restore_root; then
                    restart_status completed 'Android restarted and the transaction was verified. Check history for the stored values.'
                else
                    restart_status warning 'Android restarted and the transaction was verified, but app root restoration needs attention. Open Root access to retry.'
                fi
                exit 0
            fi
            # A process stuck in uninterruptible I/O must never overlap recovery.
            [ "$result" != 125 ] || worker_fail 'Worker cleanup could not be confirmed. No competing recovery started. The private backup is retained; inspect the worker before retrying.'
            restart_status recovering 'Apply or startup failed. Restoring the verified backup.'
        fi
        "$BASE/runner" supervise 45 /system/bin/sh "$SELF" recover-offline
        recovered=$?
        [ "$recovered" != 125 ] || worker_fail 'Recovery cleanup could not be confirmed. Backup retained; inspect the worker before retrying.'
        start_android || worker_fail 'Android could not be started. The private backup is retained.'
        [ "$recovered" = 0 ] || worker_fail 'Rollback was not completed. The private backup and recovery marker are retained.'
        restart_status starting 'Waiting for Android to finish starting after recovery.'
        wait_android || worker_fail 'Android did not finish starting after recovery. The private backup is retained.'
        restore_root
        root_result=$?
        if [ "$mode" = apply ]; then
            worker_fail 'The edit could not be applied. Android was restarted after backup recovery. Check history before retrying.'
        elif [ "$root_result" != 0 ]; then
            restart_status warning 'Backup restored and Android restarted, but app root restoration needs attention.'
        else
            restart_status completed 'Backup restored and Android restarted successfully.'
        fi
        ;;
    apply-offline)
        restart_status stopping 'Restarting Android. Open apps will close briefly.'
        stop_android || exit 1
        restart_status applying 'Saving the backup and applying the queued edit.'
        studio boot || exit 1
        restart_status starting 'Starting Android and waiting for Package Manager.'
        start_android || exit 1
        wait_android || exit 1
        restart_status verifying 'Android is running. Verifying the stored package values.'
        studio confirm
        ;;
    recover-offline)
        [ -f "$STATE/unconfirmed.json" ] || exit 0
        stop_android || exit 1
        studio rollback-offline
        ;;
    apply|recover)
        check_result=$(studio restart-check) || { printf '%s\n' "$check_result"; exit 1; }
        if [ "$1" = apply ]; then check=runtime-check; else check=recovery-check; fi
        check_result=$(studio "$check" "$2") || { printf '%s\n' "$check_result"; exit 1; }
        [ -x /system/bin/stop ] && [ -x /system/bin/start ] || fail 'Android restart commands are unavailable'
        restart_status launching 'Starting the Android restart worker.' || exit 1
        "$BASE/runner" detach "$BASE/logs/package-studio.log" /system/bin/sh "$SELF" worker "$1" "$2" || {
            restart_status failed 'The restart worker could not be launched. No restart was started.'
            exit 1
        }
        studio restart-status
        ;;
    list|detail|dump|status|restart-status|runtime-check|recovery-check|preview|stage|discard|revert|selftest)
        studio "$@"
        ;;
    *) fail 'Unknown Package Studio action';;
esac

#!/system/bin/sh
export PATH=/system/bin:/vendor/bin
BASE=/data/adb/iqoosu
BB=$BASE/busybox
umask 077
mkdir -p "$BASE/state" || exit 1
mode=${1:-restart}
case "$mode" in restart|recover) ;; *) exit 2;; esac

# Hold locks in parent processes: Android mksh closes inherited descriptors.
# Duplicate launches cannot restart the framework while recovery is running.
if [ "$2" != locked ]; then
    exec "$BB" flock -n "$BASE/restart.lock" /system/bin/sh "$BASE/restart.sh" "$mode" locked
fi
if [ "$3" != bounded ]; then
    # Include time waiting for the controller to release its action lock.
    /system/bin/timeout -k 3 120 "$BB" flock "$BASE/operation.lock" /system/bin/sh "$BASE/restart.sh" "$mode" locked bounded
    rc=$?
    if [ "$rc" != 0 ]; then
        [ -s "$BASE/state/restart-error" ] || echo 'App root recovery timed out. Tap Retry recovery to try again.' > "$BASE/state/restart-error"
        cat "$BASE/state/restart-error"
        exit 1
    fi
    exit 0
fi

zygotes() { pidof zygote64 zygote32 | tr ' ' '\n' | sort -nu | tr '\n' ' '; }
bridge_ready() {
    [ -n "$1" ] || return 1
    for p in $1; do
        [ -x "/proc/$p/root/apex/com.android.virt/bin/su" ] &&
        [ -x "/proc/$p/root/apex/com.android.virt/bin/sux" ] || return 1
    done
}
rm -f "$BASE/state/restart-error"
pending_before=$(cat "$BASE/state/pending-zygote" 2>/dev/null)
old=$(zygotes)
old_primary=$(pidof zygote64 | awk '{print $1}')
if [ "$mode" = restart ]; then
    # Give the launching app time to receive the acknowledgement.
    sleep 2
    echo "Restart requested; old Zygote=$old at $(date)"
    if ! detail=$(/system/bin/setprop ctl.restart zygote 2>&1); then
        printf 'Framework restart property was rejected: %s\n' "$detail" > "$BASE/state/restart-error"
        exit 1
    fi
fi
n=0
attempts=0
reason='No fresh Zygote observed before the recovery deadline'
while [ "$n" -lt 60 ] && [ "$attempts" -lt 8 ]; do
    sleep 1
    n=$((n+1))
    new=$(zygotes)
    [ -n "$new" ] || continue
    primary=$(pidof zygote64 | awk '{print $1}')
    [ -n "$primary" ] || continue
    [ "$mode" = recover ] || [ "$primary" != "$old_primary" ] || continue
    attempts=$((attempts+1))
    echo "Restoring app root, attempt $attempts; Zygote=$new"
    reason='App root bridge restoration did not complete'
    # Keep nested helpers in the outer watchdog's process group for cleanup.
    if IQOOSU_RECOVERY=1 /system/bin/timeout --foreground -k 2 20 /system/bin/sh "$BASE/app-root.sh" start; then
        reason='Zygote is still changing or its app root bridge is incomplete'
        if [ "$(zygotes)" = "$new" ] && bridge_ready "$new"; then
            # Verify a stable process set twice, including secondary Zygotes.
            sleep 2
            if [ "$(zygotes)" = "$new" ] && bridge_ready "$new"; then
                rm -f "$BASE/state/restart-error"
                # Recovery alone cannot satisfy a restart still owed to this Zygote.
                if [ "$pending_before" != "$primary" ] &&
                   [ "$(cat "$BASE/state/pending-zygote" 2>/dev/null)" = "$pending_before" ]; then
                    rm -f "$BASE/state/pending-zygote"
                fi
                echo 'App root recovery verified'
                exit 0
            fi
        fi
    fi
    echo "$reason; retrying"
done
printf '%s after %s restoration attempts. Tap Retry recovery to try again.\n' "$reason" "$attempts" > "$BASE/state/restart-error"
exit 1

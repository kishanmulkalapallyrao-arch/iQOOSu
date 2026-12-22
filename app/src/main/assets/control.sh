#!/system/bin/sh
# IQOOSu runtime controller. Only fixed actions are accepted.
export PATH=/system/bin:/system/xbin:/vendor/bin
BASE=/data/adb/iqoosu
ZN=/data/adb/modules/zygisksu
VEC=/data/adb/modules/zygisk_vector
BB=$BASE/busybox
RUN=$BASE/runner
umask 077
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'sux did not grant UID 0'
mkdir -p "$BASE/state" "$BASE/logs" || exit 1
chmod 700 "$BASE" "$BASE/state" "$BASE/logs"

running() { pidof "$1" >/dev/null 2>&1; }
desired() {
    if [ -f "$BASE/state/$1" ]; then cat "$BASE/state/$1";
    elif running "$2"; then echo 1; else echo 0; fi
}
pending() { pidof zygote64 | awk '{print $1}' > "$BASE/state/pending-zygote"; }
recovering() { ! "$BB" flock -n "$BASE/restart.lock" /system/bin/true; }
launch_recovery() {
    "$RUN" detach "$BASE/logs/restart.log" /system/bin/sh "$BASE/restart.sh" "$1" || fail 'Cannot launch recovery worker'
    # Wait for the detached worker to claim its lock before returning status.
    wait_count=0
    until recovering; do
        wait_count=$((wait_count+1))
        [ "$wait_count" -lt 20 ] || fail 'Recovery worker did not start'
        sleep 0.1
    done
}
stop_pid() {
    name=$1
    for p in $(pidof "$name"); do kill -TERM "$p" 2>/dev/null; done
    n=0
    while running "$name" && [ "$n" -lt 3 ]; do sleep 1; n=$((n+1)); done
    for p in $(pidof "$name"); do kill -KILL "$p" 2>/dev/null; done
    sleep 1
    running "$name" && fail "Could not stop $name"
    return 0
}
stop_zn() {
    if running zn-daemon; then
        /system/bin/timeout 5 "$ZN/bin/zygiskd" stop >> "$BASE/logs/zygisk.log" 2>&1
        /system/bin/timeout 5 "$ZN/bin/zygiskd" exit >> "$BASE/logs/zygisk.log" 2>&1
        stop_pid zn-daemon
    fi
}
restore_dex() {
    if [ -f "$BASE/state/dex-original" ]; then
        original=$(cat "$BASE/state/dex-original")
        applied=$(cat "$BASE/state/dex-applied")
        current=$(getprop dalvik.vm.dex2oat-flags)
        if [ "$current" = "$applied" ]; then
            /system/bin/setprop dalvik.vm.dex2oat-flags "$original" || fail 'Cannot restore dex optimizer setting'
            [ "$(getprop dalvik.vm.dex2oat-flags)" = "$original" ] || fail 'Dex optimizer restore was rejected'
        fi
        rm -f "$BASE/state/dex-original" "$BASE/state/dex-applied"
    fi
}
unmount_vector_wrapper() {
    # Existing zygotes/apps retain private copies after init is cleaned.
    # Remove only Vector's exact wrapper mounts; keep the dex optimizer
    # fallback and all root/CA/other module mounts intact.
    wrapper_filter='$4 ~ /^\/adb\/modules\/zygisk_vector\/bin\/dex2oat(32|64)$/ && $5 ~ /^\/apex\/com\.android\.art\/bin\/dex2oat(32|64)$/'
    wrapper_seen=' '
    for info in $(awk "$wrapper_filter && !seen[FILENAME]++ {print FILENAME}" /proc/[0-9]*/mountinfo 2>/dev/null); do
        p=${info#/proc/}; p=${p%/mountinfo}
        ns=$(readlink "/proc/$p/ns/mnt") || continue
        case "$wrapper_seen" in *" $ns "*) continue;; esac
        wrapper_seen="$wrapper_seen$ns "
        for target in $(awk "$wrapper_filter {print \$5}" "$info" 2>/dev/null); do
            # Do not detach another owner's mount stacked over this wrapper.
            awk -v target="$target" '$5 == target {n++} END {exit n>1}' "$info" || fail 'Stacked dex wrapper needs manual review'
            if ! "$BB" nsenter -t "$p" -m /system/bin/umount "$target"; then
                # Exiting apps are normal; a surviving mount is a real failure.
                [ "$(readlink "/proc/$p/ns/mnt" 2>/dev/null)" = "$ns" ] || continue
                awk "$wrapper_filter {print \$5}" "$info" 2>/dev/null | grep -Fxq "$target" && fail 'Cannot detach Vector dex wrapper'
            fi
        done
    done
    return 0
}
stop_vector() {
    unmount_vector_wrapper
    stop_pid vectord
    [ -d "$VEC" ] && touch "$VEC/disable"
    restore_dex
    echo 0 > "$BASE/state/vector"
}
install_payloads() {
    [ -f "$BASE/state/payload-v1" ] && [ -x "$ZN/bin/zygiskd" ] && [ -f "$VEC/daemon.apk" ] && return 0
    [ "$(getprop ro.product.cpu.abilist)" = arm64-v8a ] || fail 'This build supports ARM64-only devices'
    (cd "$BASE" && "$BB" sha256sum -c payloads.sha256) || fail 'Bundled payload integrity check failed'
    stage="$BASE/stage-$$"
    mkdir -p "$stage" || fail 'Cannot stage modules'
    "$BB" tar -xf "$BASE/zygisksu.tar" -C "$stage" || fail 'Cannot unpack Zygisk Next'
    "$BB" tar -xf "$BASE/zygisk_vector.tar" -C "$stage" || fail 'Cannot unpack Vector'
    chmod -R u=rwX,go=rX "$stage"
    chmod 755 "$stage/zygisksu/bin/zygiskd64" "$stage/zygisk_vector/daemon" "$stage/zygisk_vector/cli" "$stage/zygisk_vector/bin/"*
    stop_vector
    stop_zn
    backup="$BASE/backups/$(date +%Y%m%d-%H%M%S)-$$"
    mkdir -p "$backup" /data/adb/modules || fail 'Cannot create backup'
    for mod in zygisksu zygisk_vector; do
        [ -d "/data/adb/modules/$mod" ] && mv "/data/adb/modules/$mod" "$backup/$mod"
        if ! mv "$stage/$mod" "/data/adb/modules/$mod"; then
            [ -d "$backup/$mod" ] && mv "$backup/$mod" "/data/adb/modules/$mod"
            fail "Cannot install $mod; previous directory restored"
        fi
        touch "/data/adb/modules/$mod/disable"
    done
    rmdir "$stage"
    echo 1 > "$BASE/state/payload-v1"
    echo 0 > "$BASE/state/zn"
    pending
}
start_zn() {
    /system/bin/sh "$BASE/runtime-policy.sh" || fail 'Cannot apply Zygisk/Vector policy'
    chcon -R u:object_r:magisk_file:s0 "$ZN" || fail 'Cannot label Zygisk payload'
    mkdir -p /data/adb/zygisksu
    chcon -R u:object_r:magisk_file:s0 /data/adb/zygisksu
    rm -f "$ZN/disable"
    if ! running zn-daemon; then
        "$RUN" detach "$BASE/logs/zygisk.log" /system/bin/sh -c "cd $ZN && exec ./bin/zygiskd daemon"
    fi
    n=0
    while ! running zn-daemon && [ "$n" -lt 8 ]; do sleep 1; n=$((n+1)); done
    running zn-daemon || fail 'Zygisk Next daemon failed; open diagnostics'
    /system/bin/timeout 8 "$ZN/bin/zygiskd" start >> "$BASE/logs/zygisk.log" 2>&1
    # The control socket appears before the monitor finishes initializing.
    n=0
    while [ "$n" -lt 8 ]; do
        /system/bin/timeout 3 "$ZN/bin/zygiskd" status > "$BASE/logs/zygisk-status.txt" 2>&1
        grep -q '^inject_state:1' "$BASE/logs/zygisk-status.txt" && break
        sleep 1
        n=$((n+1))
    done
    grep -q '^inject_state:1' "$BASE/logs/zygisk-status.txt" || fail 'Zygisk Next monitoring is not active'
    echo 1 > "$BASE/state/zn"
    # Optional, device-specific, best-effort: never allowed to fail this action.
    /system/bin/sh "$BASE/susfs.sh" load
    /system/bin/sh "$BASE/susfs.sh" pin
}
start_vector() {
    /system/bin/sh "$BASE/runtime-policy.sh" || fail 'Cannot apply Vector policy'
    # Safe, allowlisted environment captured before sux cleared it.
    [ -s "$BASE/android-env.sh" ] || fail 'Android Java environment is unavailable'
    grep -q '^export BOOTCLASSPATH=' "$BASE/android-env.sh" || fail 'BOOTCLASSPATH is unavailable'
    current=$(getprop dalvik.vm.dex2oat-flags)
    if [ ! -f "$BASE/state/dex-original" ]; then printf '%s' "$current" > "$BASE/state/dex-original"; fi
    case "$current" in
        *--inline-max-code-units=0*) applied=$current ;;
        *) applied="${current:+$current }--inline-max-code-units=0" ;;
    esac
    printf '%s' "$applied" > "$BASE/state/dex-applied"
    /system/bin/setprop dalvik.vm.dex2oat-flags "$applied" || fail 'Dex optimizer fallback was rejected'
    [ "$(getprop dalvik.vm.dex2oat-flags)" = "$applied" ] || fail 'Dex optimizer setting did not apply'
    rm -f "$VEC/disable"
    if ! running vectord; then
        unmount_vector_wrapper
        chcon -R u:object_r:system_file:s0 "$VEC" || fail 'Cannot label Vector payload'
        "$RUN" detach "$BASE/logs/vector.log" "$BB" unshare --propagation slave -m /system/bin/sh "$BASE/vector-run.sh"
        # A loaded library can still be bound to a dead daemon. Reconnect it
        # through a fresh framework even when its old mapping remains present.
        pending
    fi
    sleep 3
    running vectord || fail 'Vector daemon failed; open diagnostics'
    unmount_vector_wrapper
    # Vector's FileSystem initializes the parent with system_file. Its CLI and
    # database need a writable data label after initialization, under enforcing.
    chcon -R u:object_r:system_data_file:s0 /data/adb/lspd
    echo 1 > "$BASE/state/vector"
}
restore_runtime() {
    /system/bin/sh "$BASE/compat.sh" restore || fail 'Compatibility restore failed'
    zd=$(desired zn zn-daemon); vd=$(desired vector vectord)
    if [ "$vd" = 1 ]; then
        rm -f "$VEC/disable"
        start_vector
        start_zn
    elif [ "$zd" = 1 ]; then start_zn; fi
}
status() {
    echo ROOT=1
    echo "CONTEXT=$(cat /proc/self/attr/current)"
    echo "SELINUX=$(getenforce)"
    echo "ROOT_SECCOMP=$(awk '/^Seccomp:/ {print $2}' /proc/$$/status)"
    echo "KERNEL=$(uname -r)"
    kptr_restrict=$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null)
    kptr_dfd=$(cat /sys/kernel/bsp_security/kptr_dfd_on 2>/dev/null)
    def_on=$(cat /sys/kernel/bsp_security/def_on 2>/dev/null)
    echo "KPTR_RESTRICT=${kptr_restrict:-unavailable}"
    echo "KPTR_DFD_ON=${kptr_dfd:-unavailable}"
    echo "DEF_ON=${def_on:-unavailable}"
    origin_os=$(getprop ro.iqoo.os.build.display.id)
    [ -n "$origin_os" ] || origin_os=$(getprop ro.vivo.os.build.display.id)
    echo "ORIGIN_OS=$origin_os"
    echo "SUX=$(command -v /apex/com.android.virt/bin/sux)"
    z=$(pidof zygote64 | awk '{print $1}'); s=$(pidof system_server | awk '{print $1}')
    echo "ZYGOTE=$z"
    echo "ZYGOTE_SECCOMP=$(awk '/^Seccomp:/ {print $2}' /proc/$z/status 2>/dev/null)"
    zn=0; v=0; zl=0; vl=0
    running zn-daemon && zn=1
    running vectord && v=1
    [ -n "$z" ] && grep -q '/zygisksu/.*libzygisk' /proc/$z/maps && zl=1
    [ -n "$s" ] && grep -q '/zygisk_vector/zygisk/' /proc/$s/maps && vl=1
    zd=$(desired zn zn-daemon); vd=$(desired vector vectord)
    echo "ZN_RUNNING=$zn"; echo "VECTOR_RUNNING=$v"
    echo "ZN_LOADED=$zl"; echo "VECTOR_LOADED=$vl"
    echo "ZN_DESIRED=$zd"; echo "VECTOR_DESIRED=$vd"
    need=0
    [ "$zd" != "$zl" ] && need=1
    [ "$vd" != "$vl" ] && need=1
    recovery=0; recovering && recovery=1
    echo "RECOVERING=$recovery"
    if [ -f "$BASE/state/pending-zygote" ]; then
        if [ "$recovery" = 1 ] || [ -s "$BASE/state/restart-error" ] || [ -z "$z" ] || [ "$(cat "$BASE/state/pending-zygote")" = "$z" ]; then need=1;
        else rm -f "$BASE/state/pending-zygote"; fi
    fi
    compat_status=$(/system/bin/sh "$BASE/compat.sh" status)
    echo "$compat_status"
    echo "$compat_status" | grep -q "^COMPAT_PENDING=1$" && need=1
    echo "PENDING=$need"
    echo "DEX_FLAGS=$(getprop dalvik.vm.dex2oat-flags)"
    echo "PAYLOADS=$(cat "$BASE/state/payload-v1" 2>/dev/null)"
    echo "RESTART_ERROR=$(cat "$BASE/state/restart-error" 2>/dev/null)"
    /system/bin/sh "$BASE/ca.sh" status
    /system/bin/sh "$BASE/susfs.sh" status
    if [ "$zn" = 1 ]; then
        /system/bin/timeout 5 "$ZN/bin/zygiskd" status 2>/dev/null | sed 's/^/ZN_DETAIL=/'
    fi
}

action=$1
case "$action" in status) status; exit 0;; diagnostics)
    status
    for f in "$BASE/logs/zygisk.log" "$BASE/logs/vector.log" "$BASE/logs/restart.log" "$BASE/logs/nomount-loader.log" "$BASE/logs/nomount-restore.log" "$BASE/logs/hma-install.log"; do echo "--- $f"; tail -n 65 "$f" 2>/dev/null; done
    exit 0;; zn-on|zn-off|vector-on|vector-off|restart|recover|restore) ;; *) fail 'Unknown action';; esac
# Android mksh marks manually opened descriptors close-on-exec. Let flock own
# the lock and launch the shell itself instead of passing a numeric descriptor.
if [ "$2" != locked ]; then
    recovering && fail 'App root recovery is already running. Wait for it to finish.'
    "$BB" flock -n "$BASE/operation.lock" /system/bin/sh "$BASE/control.sh" "$action" locked
    exit $?
fi
case "$action" in
    zn-on)
        install_payloads
        start_zn
        pending;;
    zn-off)
        stop_vector
        stop_zn
        [ -d "$ZN" ] && touch "$ZN/disable"
        echo 0 > "$BASE/state/zn"
        pending;;
    vector-on)
        install_payloads
        rm -f "$VEC/disable"
        stop_zn
        start_vector
        start_zn
        pending;;
    vector-off)
        zd=$(desired zn zn-daemon)
        stop_vector
        if [ "$zd" = 1 ]; then stop_zn; start_zn; fi
        pending;;
    restart)
        # Vector's Zygisk companion caches system-module APKs. Recreate it
        # before the new zygote so newly enabled/updated hooks are included.
        stop_zn
        restore_runtime
        rm -f "$BASE/state/restart-error"
        launch_recovery restart;;
    recover)
        launch_recovery recover;;
    restore)
        restore_runtime
        boot=$(cat /proc/sys/kernel/random/boot_id)
        z=$(pidof zygote64); s=$(pidof system_server)
        need=0
        [ "$(desired zn zn-daemon)" != 1 ] || grep -q '/zygisksu/.*libzygisk' /proc/$z/maps || need=1
        [ "$(desired vector vectord)" != 1 ] || grep -q '/zygisk_vector/zygisk/' /proc/$s/maps || need=1
        [ "$(cat "$BASE/state/hma" 2>/dev/null)" != 1 ] || sh "$BASE/compat.sh" status | grep -q '^HMA_LOADED=1$' || need=1
        [ "$(cat "$BASE/state/pending-zygote" 2>/dev/null)" != "$z" ] || need=1
        if [ "$need" = 1 ] && [ "$(cat "$BASE/state/boot-runtime-restart" 2>/dev/null)" != "$boot" ]; then
            printf '%s' "$boot" > "$BASE/state/boot-runtime-restart"
            launch_recovery restart
        fi;;
esac
echo ACTION_OK=1
status

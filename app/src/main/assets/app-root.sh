#!/system/bin/sh
set -eu
BASE=/data/adb/iqoosu
ROOT=$BASE/app-root
SU=$BASE/app-su
BB=$BASE/busybox
[ "$(id -u)" = 0 ] || exit 1
if [ "${1:-status}" = start ] && [ "${2:-}" != locked ]; then
    timeout_scope=
    [ "${IQOOSU_RECOVERY:-}" != 1 ] || timeout_scope=--foreground
    exec /system/bin/timeout $timeout_scope -k 2 35 "$BB" flock "$BASE/app-root.lock" /system/bin/sh "$BASE/app-root.sh" start locked
fi
mkdir -p "$ROOT"
chmod 700 "$ROOT"
case "${1:-status}" in
 status)
    if "$SU" -c 'id -u' </dev/null 2>/dev/null | grep -qx 0; then echo APP_ROOT_RUNNING=1; else echo APP_ROOT_RUNNING=0; fi
    for f in "$ROOT"/*.grant; do
        [ -f "$f" ] || continue
        uid=${f##*/}; uid=${uid%.grant}
        echo "APP_ROOT_UID_$uid=$("$SU" --check "$uid")"
    done
    ;;
 start)
    # A separate socket label lets clients reach this authenticated service
    # without granting connectto on the legacy sux daemon's su/kernel labels.
    # Pipe stdio: this device's restored sux context cannot reliably reload
    # policy while the loader inherits the daemon's socket descriptors.
    # Avoid unnecessary live reloads: these need contiguous kernel memory.
    policy_check="$ROOT/policy-check.$$"
    trap 'rm -f "$policy_check"' EXIT
    policy_ready() {
        ("$BASE/root-setup/magiskpolicy" --print-rules) </dev/null > "$policy_check" 2>&1
        grep -Fxq 'type iqoosu_appsu_socket { domain mlstrustedsubject }' "$policy_check" &&
        grep -Fxq 'allow appdomain iqoosu_appsu_socket unix_stream_socket { connectto }' "$policy_check" &&
        grep -Fxq 'allow shell iqoosu_appsu_socket unix_stream_socket { connectto }' "$policy_check"
    }
    if ! policy_ready; then
        policy_output=$( ("$BASE/policy-guard" "$BASE/root-setup/magiskpolicy" --live \
            'type iqoosu_appsu_socket domain' \
            'typeattribute iqoosu_appsu_socket mlstrustedsubject' \
            'allow appdomain iqoosu_appsu_socket unix_stream_socket connectto' \
            'allow shell iqoosu_appsu_socket unix_stream_socket connectto') </dev/null 2>&1 | /system/bin/cat)
        unexpected=$(printf '%s\n' "$policy_output" | grep -v '^Type iqoosu_appsu_socket already exists$' || true)
        [ -z "$unexpected" ] || { printf 'ERROR=Policy update failed: %s\n' "$unexpected"; exit 1; }
        policy_ready || { echo 'ERROR=Required socket policy rules were not installed'; exit 1; }
    fi
    for dpid in $(pidof app-su); do
        case "$(readlink "/proc/$dpid/exe" 2>/dev/null)" in
            *"(deleted)"*) kill -TERM "$dpid" 2>/dev/null || true; sleep 0.1 ;;
        esac
    done
    if ! "$SU" -c 'id -u' </dev/null 2>/dev/null | grep -qx 0; then
        "$BASE/runner" detach "$ROOT/daemon.log" "$SU" --daemon
        tries=0
        until "$SU" -c 'id -u' </dev/null 2>/dev/null | grep -qx 0; do
            tries=$((tries+1)); [ "$tries" -lt 20 ] || { cat "$ROOT/daemon.log"; exit 1; }
            sleep 0.1
        done
    fi
    boot=$(cat /proc/sys/kernel/random/boot_id)
    target=/apex/com.android.virt/bin
    merged=$BASE/sux-bridge/$boot/bin
    # Reuse the existing visibility bridge, preserving its virtualization tools.
    [ -d "$merged" ] || /system/bin/sh "$BASE/repair-sux.sh"
    cp "$SU" "$merged/su.new"
    chmod 755 "$merged/su.new"
    chcon u:object_r:system_file:s0 "$merged/su.new"
    mv "$merged/su.new" "$merged/su"
    # Best-effort: if a susfs-style sus_path node is present, re-pin the hide rule to this
    # fresh binary. su gets a new inode on every refresh (this mv above), which silently
    # drops any earlier by-inode rule. The bind mount below is shared via mount propagation,
    # so this only needs to run once, in a namespace where $target is already bridged, for
    # every app namespace to pick it up; it is not re-run per-pid, since the existence check
    # in the loop below usually skips pids that already have the bridge and would never see it.
    anchor=$(pidof zygote64 zygote32 | awk '{print $1; exit}')
    if [ -n "$anchor" ] && [ -x "/proc/$anchor/root$target/su" ]; then
        "$BB" nsenter -t "$anchor" -m /system/bin/sh -c '
            [ -w /proc/susfs_path ] || exit 0
            echo "add $1/su" > /proc/susfs_path 2>/dev/null
            echo "add $1" > /proc/susfs_path 2>/dev/null
            exit 0
        ' sh "$target" 2>/dev/null
    fi
    # Existing and future app namespaces must see the same client.
    failures=0
    for p in $(pidof zygote64 zygote32 dev.iqoosu.manager com.termux); do
        ns=$(readlink "/proc/$p/ns/mnt" 2>/dev/null) || continue
        [ -x "/proc/$p/root$target/su" ] && [ -x "/proc/$p/root$target/sux" ] && continue
        if ! "$BB" nsenter -t "$p" -m /system/bin/sh -c '
            "$3" mount --bind "$1" "$2" || exit 1
            if ! "$3" mount -o remount,bind,ro "$1" "$2"; then "$3" umount "$2" 2>/dev/null; exit 1; fi
        ' sh "$merged" "$target" "$BB"; then
            # Apps and Zygotes may exit while Android is starting up.
            [ "$(readlink "/proc/$p/ns/mnt" 2>/dev/null)" != "$ns" ] || failures=$((failures+1))
        fi
    done
    [ "$failures" = 0 ] || { echo 'ERROR=Some app namespaces were not updated. Close and reopen those apps.'; exit 1; }
    echo APP_ROOT_RUNNING=1
    # A separate inode avoids SUSFS's global hidden bridge. Zygisk exposes
    # this directory only inside an authenticated app's private namespace.
    mkdir -p "$ROOT/compat-bin"
    for original in /system/xbin/*; do
        [ -e "$original" ] || continue
        cp -a --preserve=context "$original" "$ROOT/compat-bin/"
    done
    cp "$BASE/app-su-client" "$ROOT/compat-bin/su.new"
    chmod 755 "$ROOT/compat-bin" "$ROOT/compat-bin/su.new"
    chcon u:object_r:system_file:s0 "$ROOT/compat-bin" "$ROOT/compat-bin/su.new"
    mv "$ROOT/compat-bin/su.new" "$ROOT/compat-bin/su"
    ;;
 *) exit 2;;
esac

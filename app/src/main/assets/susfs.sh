#!/system/bin/sh
# Optional kernel-level hiding via a loadable SUSFS port (inforcqb/susfs4ksu-for-lkm).
# Separate from and additional to NoMount: this is loaded via a standalone insmod, not a
# kernel/boot image patch, and only one kernel build is vendored (this device's own).
# Every action here is best-effort and never fails the caller; a device without a matching
# .ko, or without susfs loaded, simply sees these as silent no-ops.
BASE=/data/adb/iqoosu
KO="$BASE/susfs_guard_lkm.ko"
LOADER="$BASE/susfs_insmod"
loaded() { [ -d /sys/module/susfs_guard_lkm ]; }
node() { [ -w /proc/susfs_path ]; }

load() {
    if loaded; then return 0; fi
    [ -x "$LOADER" ] && [ -f "$KO" ] || return 0
    # Only vendored for this device's exact kernel; any mismatch is a silent skip, not a probe.
    case "$(uname -r)" in
        6.6.*-android15-*) ;;
        *) return 0 ;;
    esac
    "$LOADER" "$KO" > "$BASE/logs/susfs.log" 2>&1
}

pin() {
    node || return 0
    grep -q '^path=/debug_ramdisk ' /proc/susfs_path || echo 'add /debug_ramdisk' > /proc/susfs_path 2>/dev/null
    for pair in \
        "/data/adb/modules/zygisk_vector/zygisk/arm64-v8a.so" \
        "/data/adb/modules/zygisksu/lib64/libzygisk.so"
    do
        [ -f "$pair" ] || continue
        echo "add $pair" > /proc/susfs_map 2>/dev/null
    done
    # su itself is re-pinned by app-root.sh right after every refresh (it churns inode on
    # each repair cycle); registering the stable parent directory here covers the gap
    # between that device existing and the first refresh ever running.
    echo 'add /apex/com.android.virt/bin' > /proc/susfs_path 2>/dev/null
}

status() {
    if loaded; then echo "SUSFS_LOADED=1"; else echo "SUSFS_LOADED=0"; fi
    if node; then
        echo "SUSFS_RULES=$(grep -c '^path=' /proc/susfs_path)"
        echo "SUSFS_LOG=$(cat /proc/susfs_enable_log 2>/dev/null)"
        echo "SUSFS_AVC=$(cut -d ' ' -f 1 /proc/susfs_avc_spoof 2>/dev/null)"
        # This optional mask needs the KernelSU su domain; sux devices may lack it.
        if grep -q 'su_sid=0 ' /proc/susfs_avc_spoof; then echo SUSFS_AVC_SUPPORTED=0; else echo SUSFS_AVC_SUPPORTED=1; fi
    fi
}

# Interactive actions fail visibly; only bootstrap load/pin remain best-effort.
configure() {
    [ "$(id -u)" = 0 ] && loaded && node || { echo 'SUSFS is not available on this kernel'; return 1; }
    case "$1" in
        log|avc)
            case "$2" in 0|1) ;; *) return 2;; esac
            target=/proc/susfs_enable_log; [ "$1" != avc ] || target=/proc/susfs_avc_spoof
            if [ "$1" = avc ] && [ "$2" = 1 ] && grep -q 'su_sid=0 ' "$target"; then
                echo 'AVC masking is unavailable: this kernel has no KernelSU su domain.'; return 1
            fi
            printf '%s\n' "$2" > "$target" || return 1
            [ "$(cut -d ' ' -f 1 "$target")" = "$2" ] || return 1
            ;;
        path-add|path-remove)
            case "$2" in /storage/*|/sdcard/*|/data/local/tmp/*) ;; *) echo 'Choose a path under /storage, /sdcard or /data/local/tmp'; return 2;; esac
            case "$2" in *'/../'*|*'/..'|*[!a-zA-Z0-9_./-]*) echo 'Unsupported path characters'; return 2;; esac
            operation=add; [ "$1" != path-remove ] || operation=del
            printf '%s %s\n' "$operation" "$2" > /proc/susfs_path || return 1
            ;;
        *) return 2;;
    esac
    status
}

case "$1" in
    load) load ;;
    pin) pin ;;
    status) status ;;
    details)
        for part in path map hide_mounts hide_modules kstat open_redirect; do
            echo "--- $part ---"; cat "/proc/susfs_$part" 2>/dev/null
        done
        ;;
    log|avc|path-add|path-remove) configure "$1" "${2:-}" || exit $? ;;
    *) exit 2 ;;
esac

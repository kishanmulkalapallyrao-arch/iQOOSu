#!/system/bin/sh
# FinaSU (KernelSU-based) integration for IQOOSu.
#
# Two separate, explicit actions:
#   load-finasu  install the FinaSU userspace daemon (ksud) and load the
#                 KernelSU kernel module, then run the late-load stages.
#   load-kernel  load only the KernelSU kernel module that matches this kernel.
#
# The kernel module is a loadable LKM for one specific KMI. A kernel mismatch is
# reported as a plain failure; nothing is ever flashed or patched.
#
# The FinaSU manager app is not bundled. It is a separate download; the app
# shows its official release link instead.
BASE=/data/adb/iqoosu
BUNDLE="$BASE/finasu"
KSUD="$BUNDLE/ksud"
LIVE=/data/adb/ksud
LOG="$BASE/logs/finasu.log"
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'Root access is required'
mkdir -p "$BASE/logs" "$BUNDLE" 2>/dev/null

# The bundle carries one kernel module, vendored for this device's exact kernel:
# 6.6.127-android15-8-... -> android15-6.6. Any other kernel reports a plain
# mismatch and nothing is changed.
kmi() {
    rel=$(uname -r)
    tag=$(echo "$rel" | tr '-' '\n' | sed -n '2p')
    ver=$(echo "$rel" | cut -d- -f1 | cut -d. -f1,2)
    case "$tag" in android[0-9]*) ;; *) tag=android15;; esac
    echo "${tag}-${ver}"
}

kernel_loaded() { grep -q '^kernelsu ' /proc/modules 2>/dev/null; }

# The manager app is a separate download. Its asset is named after the exact
# release and build code of the bundled daemon, so the card can point at the
# matching file instead of the generic releases page.
release_tag() {
    "$KSUD" --version 2>/dev/null | awk '{print $2}'
}
release_build() {
    "$KSUD" debug info 2>/dev/null | awk '/^version:/ {print $2; exit}'
}
manager_url() {
    tag=$(release_tag); build=$(release_build)
    [ -n "$tag" ] || return 0
    if [ -n "$build" ]; then
        echo "https://github.com/LyraVoid/FinaSU/releases/download/v${tag}/FinaSU_v${tag}_${build}-release.apk"
    else
        echo "https://github.com/LyraVoid/FinaSU/releases/latest"
    fi
}

status() {
    # Report the bundled daemon's version, so the download hint is right even
    # before the daemon is installed on the device.
    if [ -x "$KSUD" ]; then
        echo "FINASU_RELEASE=$(release_tag)"
        echo "FINASU_BUILD=$(release_build)"
        echo "FINASU_MANAGER_URL=$(manager_url)"
    fi
    if [ -x "$LIVE" ]; then
        echo "FINASU_KSUD=1"
        echo "FINASU_VERSION=$("$LIVE" --version 2>/dev/null | head -n 1)"
    else
        echo "FINASU_KSUD=0"
        echo "FINASU_VERSION=unavailable"
    fi
    if kernel_loaded; then echo "FINASU_KERNEL=1"; else echo "FINASU_KERNEL=0"; fi
    echo "FINASU_KMI=$(kmi)"
    if [ -f "$BUNDLE/kernelsu-$(kmi).ko" ]; then echo "FINASU_KO=available"; else echo "FINASU_KO=unavailable"; fi
    if [ -d /data/app ] && ls -d /data/app/*/me.yuki.fina* >/dev/null 2>&1; then echo "FINASU_MANAGER=1"; else echo "FINASU_MANAGER=0"; fi
}

install_userspace() {
    [ -f "$KSUD" ] || fail 'The bundled FinaSU userspace daemon is missing from this build.'
    cp "$KSUD" "$LIVE.new" || fail 'Cannot write the FinaSU userspace daemon.'
    chmod 755 "$LIVE.new" && mv "$LIVE.new" "$LIVE" || fail 'Cannot install the FinaSU userspace daemon.'
    "$LIVE" install >> "$LOG" 2>&1 || fail 'The FinaSU userspace install failed. Open diagnostics for the log.'
}

ensure_kernel() {
    kernel_loaded && { echo "FINASU_KERNEL_RESULT=already-loaded"; return 0; }
    ko="$BUNDLE/kernelsu-$(kmi).ko"
    [ -f "$ko" ] || fail 'This build carries no kernel module for this kernel. It only covers '"$(kmi)"'.'
    "$LIVE" insmod "$ko" >> "$LOG" 2>&1 || fail 'This kernel rejected the bundled KernelSU module. The log has the details.'
    kernel_loaded || fail 'The KernelSU module did not stay loaded on this kernel.'
    echo "FINASU_KERNEL_RESULT=loaded"
}

late_load() {
    "$LIVE" late-load >> "$LOG" 2>&1
    echo "FINASU_LATELOAD=done"
}

case "$1" in
    status) status; exit 0;;
    load-finasu)
        install_userspace
        ensure_kernel
        late_load
        status
        echo ACTION_OK=1;;
    load-kernel)
        install_userspace
        ensure_kernel
        status
        echo ACTION_OK=1;;
    *) fail 'Unknown action';;
esac

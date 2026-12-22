#!/system/bin/sh
# Run through ADB's existing sux after a hard reboot and re-root.
# An app that cannot see sux cannot perform this bootstrap itself.
set -eu
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exit 1
BASE=/data/adb/iqoosu
BB=$BASE/busybox
TARGET=/apex/com.android.virt/bin
SOURCE=/proc/1/root$TARGET/sux
[ -x "$SOURCE" ] || { echo 'ERROR=sux is not available in init mount namespace'; exit 1; }
[ -x "$BB" ] || { echo 'ERROR=IQOOSu busybox is not installed'; exit 1; }
# Permit system_server to use ordinary root command pipes and return Binder
# results. Do not grant access to sux's daemon socket or change global enforcing.
POLICY=/data/local/tmp/tempshell/magiskpolicy
[ -x "$POLICY" ] || POLICY=$BASE/root-setup/magiskpolicy
if [ -x "$POLICY" ]; then
    "$BASE/policy-guard" "$POLICY" --live 'allow system_server kernel fd use' \
        'allow system_server kernel fifo_file { read write getattr }' \
        'allow system_server kernel binder { call transfer }'
else
    echo 'ERROR=Policy helper missing; reinstall IQOOSu and prepare Root setup'
    exit 1
fi
z=$(pidof zygote64)
[ -n "$z" ] || exit 1
boot=$(cat /proc/sys/kernel/random/boot_id)
MERGED=$BASE/sux-bridge/$boot/bin
ORIGINAL=
# The versioned APEX still exposes the genuine files below sux's tmpfs layers.
# Match the active APEX device instead of guessing its version number.
active_device=$(stat -c %d /apex/com.android.virt)
for candidate in /apex/com.android.virt@*/bin; do
    [ -x "$candidate/virtualizationservice" ] || continue
    [ "$(stat -c %d "$candidate")" = "$active_device" ] || continue
    ORIGINAL=$candidate
    break
done
if [ ! -d "$MERGED" ]; then
    mkdir -p "$MERGED"
    # Keep all original virtualization binaries, even though init's sux
    # tmpfs currently hides them. Preserve their permissions and labels.
    cp -a --preserve=context "${ORIGINAL:-/proc/$z/root$TARGET}/." "$MERGED/"
    chcon u:object_r:system_file:s0 "$MERGED"
    chmod 755 "$MERGED"
fi
# Toybox cp -a preserves mode/owner/time, but not SELinux context. Repair older
# bridge copies too; these executables need their individual stock entry types.
if [ -n "$ORIGINAL" ]; then
    for original in "$ORIGINAL"/*; do
        [ -f "$original" ] && [ ! -L "$original" ] || continue
        name=${original##*/}
        [ -f "$MERGED/$name" ] || cp -a --preserve=context "$original" "$MERGED/$name"
        cmp -s "$original" "$MERGED/$name" || { echo "ERROR=Stock virtualization binary changed: $name"; exit 1; }
        chcon "$(stat -c %C "$original")" "$MERGED/$name"
    done
fi
cp "$SOURCE" "$MERGED/sux.new"
chmod 755 "$MERGED/sux.new"
chcon u:object_r:system_file:s0 "$MERGED/sux.new"
mv "$MERGED/sux.new" "$MERGED/sux"
for p in $(pidof zygote64 zygote32 zygote dev.iqoosu.manager); do
    if [ -x "/proc/$p/root$TARGET/sux" ]; then
        echo "VISIBLE pid=$p"
        continue
    fi
    "$BB" nsenter -t "$p" -m /system/bin/sh -c '
        "$3" mount --bind "$1" "$2" || exit 1
        if ! "$3" mount -o remount,bind,ro "$1" "$2"; then "$3" umount "$2"; exit 1; fi
        [ -x "$2/sux" ]
    ' sh "$MERGED" "$TARGET" "$BB"
    echo "REPAIRED pid=$p"
done
echo IQOOSU_SUX_REPAIR=0

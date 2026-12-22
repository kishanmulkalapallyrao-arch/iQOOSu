#!/system/bin/sh
# Restore validated exclusions under the same lock as rule updates.
MODDIR=${0%/*}
NM_BIN=$MODDIR/bin/nm
BASE=/data/adb/iqoosu
BB=$BASE/busybox
DATA=$(cat /data/adb/iqoosu/state/nomount-data 2>/dev/null || echo /data/adb/nomount)
[ ! -f "$DATA/disable" ] || exit 0
[ -x "$NM_BIN" ] || exit 1
mkdir -p "$DATA" || exit 1
if [ "$1" != locked ]; then
    exec "$BB" flock -n "$DATA/.inject.lock" "$BB" sh "$0" locked
fi
list="$DATA/uids-$$"
trap 'rm -f "$list"' EXIT
: > "$list" || exit 1
if [ -f "$DATA/.exclusion_list.json" ]; then
    "$BB" awk -f "$MODDIR/nomount-uids.awk" "$DATA/.exclusion_list.json" > "$list" || { echo 'Invalid saved UID exclusions'; exit 1; }
fi
"$NM_BIN" uid clear || exit 1
"$BB" xargs -r -n 200 "$NM_BIN" uid add < "$list" || exit 1
if [ -f "$DATA/.block_isolated_uids" ]; then
    "$NM_BIN" uid block_isolated on || exit 1
else
    "$NM_BIN" uid block_isolated off || exit 1
fi
exit 0

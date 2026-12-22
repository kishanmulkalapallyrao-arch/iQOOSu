#!/system/bin/sh
# Run with IQOOSu BusyBox ash. Intermediate files preserve producer failures.
MODDIR=${0%/*}
BASE=/data/adb/iqoosu
BB=$BASE/busybox
export PATH=$MODDIR/tools:/system/bin:/system/xbin:/vendor/bin
DATA=$(cat /data/adb/iqoosu/state/nomount-data 2>/dev/null || echo /data/adb/nomount)
NOM_MODULE=$(cat /data/adb/iqoosu/state/nomount-module 2>/dev/null || echo /data/adb/modules/nomount)
NOM_NAME=${NOM_MODULE##*/}
NM=$MODDIR/bin/nm
operation=${1:-all}
module=$2
if [ "$operation" != all ]; then
    case "$operation" in load|unload) ;; *) echo 'Unknown operation'; exit 1;; esac
    case "$module" in ''|.*|*[!A-Za-z0-9_.-]*) echo 'Invalid module ID'; exit 1;; esac
fi
[ ! -f "$DATA/disable" ] || { echo 'NoMount is disabled'; exit 1; }
mkdir -p "$DATA" || exit 1
if [ "$3" != locked ]; then
    exec "$BB" flock -n "$DATA/.inject.lock" "$BB" sh "$0" "$operation" "$module" locked
fi
version=$("$NM" version 2>/dev/null) || exit 1
case "$version" in 22|"22 ("*")") ;; *) echo 'NoMount API 22 required'; exit 1;; esac
# Validate a requested load before disturbing existing rules.
if [ "$operation" = load ]; then
    [ "$module" != "$NOM_NAME" ] && [ -d "/data/adb/modules/$module" ] && [ ! -f "/data/adb/modules/$module/remove" ] || { echo 'Module is missing or pending removal'; exit 1; }
fi
stage="$DATA/scan-$$"
mkdir -p "$stage" || exit 1
cleanup() {
    rc=$?
    if [ "$rc" != 0 ]; then
        # Never leave a partially rebuilt view active. Keep ledgers if the
        # kernel rejects cleanup so the next repair can retry every path.
        if "$NM" clear all; then rm -f "$DATA"/rules-*.nul; fi
        touch "$DATA/disable" "$MODDIR/disable"
        echo 0 > "$BASE/state/nomount"
        echo 'NoMount rebuild failed; disabled. Review logs before enabling again.'
    fi
    rm -f "$stage/paths" "$stage/rules" "$stage/ledger"
    rmdir "$stage"
    exit "$rc"
}
trap cleanup EXIT
partitions='system system_ext vendor odm product apex oem optics prism mi_ext my_bigball my_carrier my_company my_engineering my_heytap my_manifest my_preload my_product my_region my_reserve my_stock'
# Remove every old managed rule before rebuilding. This also drops orphan ledgers
# and restores lower-priority modules when a later module is unloaded.
active=' '
for old in "$DATA"/rules-*.nul; do
    [ -f "$old" ] || continue
    id=${old##*/rules-}; id=${id%.nul}
    case "$id" in ''|.*|*[!A-Za-z0-9_.-]*) echo 'Invalid rule ledger'; exit 1;; esac
    active="$active$id "
    "$BB" xargs -0 -r -n 200 "$NM" rule del < "$old" || exit 1
    rm -f "$old" || exit 1
done
set -- /data/adb/modules/*
for mod do
    id=${mod##*/}
    case "$id" in .*|*[!A-Za-z0-9_.-]*) continue;; esac
    ledger="$DATA/rules-$id.nul"
    if [ "$operation" != all ]; then
        if [ "$id" = "$module" ]; then
            [ "$operation" != unload ] || continue
        else
            case "$active" in *" $id "*) ;; *) continue;; esac
        fi
    fi
    [ -d "$mod" ] || continue
    [ "${mod##*/}" != "$NOM_NAME" ] || continue
    if [ "$operation" = all ]; then
        [ ! -f "$mod/disable" ] && [ ! -f "$mod/remove" ] && [ ! -f "$mod/skip_mount" ] || continue
    fi
    : > "$stage/ledger"
    for p in $partitions; do
        [ -d "$mod/$p" ] || continue
        [ -d "/$p" ] || [ -d "/system/$p" ] || continue
        for mode in path opaque pair; do
            case "$mode" in
                path) "$BB" find -L "$mod/$p" \( -type d -o -type c -o -name .replace -o -name .remove \) -print0 > "$stage/paths";;
                opaque) "$BB" find -L "$mod/$p" -name .replace -print0 > "$stage/paths";;
                pair) "$BB" find -L "$mod/$p" \( -type f -o -type l \) ! -name .replace ! -name .remove -print0 > "$stage/paths";;
            esac
            [ "$?" = 0 ] || exit 1
            "$BB" xargs -0 -r "$BB" sh "$MODDIR/rule-paths.sh" del "$mod" < "$stage/paths" >> "$stage/ledger" || exit 1
            # Publish the cleanup ledger before adding any rule, including partial failures.
            cp "$stage/ledger" "$ledger" || exit 1
            "$BB" xargs -0 -r "$BB" sh "$MODDIR/rule-paths.sh" "$mode" "$mod" < "$stage/paths" > "$stage/rules" || exit 1
            case "$mode" in
                path) "$BB" xargs -0 -r -n 200 "$NM" rule add --whiteout < "$stage/rules";;
                opaque) "$BB" xargs -0 -r -n 200 "$NM" rule add --opaque < "$stage/rules";;
                pair) "$BB" xargs -0 -r -n 200 "$NM" rule add < "$stage/rules";;
            esac
            [ "$?" = 0 ] || exit 1
        done
    done
done

exit 0

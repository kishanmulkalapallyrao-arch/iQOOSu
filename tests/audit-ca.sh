#!/system/bin/sh
set -eu
BASE=/data/adb/iqoosu
BB=$BASE/busybox
CA=$BASE/ca
if [ "${1:-}" = --baseline ]; then
    /system/bin/sh "$BASE/ca.sh" --one off
    for t in /system/etc/security/cacerts /apex/com.android.conscrypt/cacerts; do
        count=0
        for f in "$t"/*; do
            [ -f "$f" ] || continue
            count=$((count+1))
            name=${f##*/}
            cmp -s "$f" "/proc/1/root$t/$name" || { echo "STOCK_CHANGED=$t/$name"; exit 1; }
        done
        echo "STOCK_PRESERVED=$t count=$count"
    done
    exit 0
fi
mode=${1:-on}
case "$mode" in on|off) ;; *) echo 'Usage: audit-ca.sh [on|off]'; exit 1;; esac
"$BB" unshare -m --propagation private /system/bin/sh "$0" --baseline
seen=' '
checked=0
for proc in /proc/1 /proc/$(pidof zygote64) /proc/[0-9]*; do
    ns=$(readlink "$proc/ns/mnt" 2>/dev/null) || continue
    case "$seen" in *" $ns "*) continue;; esac
    seen="$seen$ns "
    for t in /system/etc/security/cacerts /apex/com.android.conscrypt/cacerts; do
        [ -d "$proc/root$t" ] || continue
        if [ "$mode" = off ]; then
            for cert in "$CA/certs"/*; do
                [ -f "$cert" ] || continue
                if [ -e "$proc/root$t/${cert##*/}" ]; then
                    echo "CA_STILL_PRESENT=$proc$t/${cert##*/}"; exit 1
                fi
            done
            if awk -v t="$t" '$5==t && /iqoosu-ca-/ {found=1} END {exit !found}' "$proc/mountinfo"; then
                echo "OVERLAY_STILL_PRESENT=$proc$t"; exit 1
            fi
            continue
        fi
        for cert in "$CA/certs"/*; do
            cmp -s "$cert" "$proc/root$t/${cert##*/}" || {
                [ -d "$proc" ] || continue
                echo "MISSING_CA=$proc$t"; exit 1;
            }
        done
        awk -v t="$t" '$5==t {found=($6 ~ /(^|,)ro(,|$)/); for(i=7;i<=NF;i++) if($i=="-") found=found && $(i+1)=="overlay"} END {exit !found}' "$proc/mountinfo" || { echo "NOT_READONLY_OVERLAY=$proc$t"; exit 1; }
    done
    checked=$((checked+1))
done
echo "ALL_STORES_VERIFIED=$checked namespaces mode=$mode"

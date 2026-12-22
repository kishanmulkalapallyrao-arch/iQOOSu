#!/system/bin/sh
# Owner-selected public CA certificates; runtime-only, read-only OverlayFS.
export PATH=/system/bin:/vendor/bin
BASE=/data/adb/iqoosu
CA=$BASE/ca
BB=$BASE/busybox
SELF=$BASE/ca.sh
umask 077
[ "$(id -u)" = 0 ] || { echo 'ERROR=sux did not grant UID 0'; exit 1; }
mkdir -p "$CA/certs" "$CA/gens"
fail() { echo "ERROR=$*"; exit 1; }
enabled_this_boot() {
    [ -f "$CA/enabled" ] || return 1
    marker=$(cat "$CA/enabled")
    # Accept the old empty marker until its first deactivation.
    [ -z "$marker" ] || [ "$marker" = "$(cat /proc/sys/kernel/random/boot_id)" ]
}
target() {
    case "$1" in system) echo /system/etc/security/cacerts;; conscrypt) echo /apex/com.android.conscrypt/cacerts;; esac
}
owned() {
    awk -v t="$1" -v source="iqoosu-ca-$2" '$5==t {ok=0; for(i=7;i<=NF;i++) if($i=="-" && $(i+1)=="overlay" && $(i+2)==source) ok=1} END{exit !ok}' /proc/self/mountinfo
}
verified() {
    t=$(target "$1")
    owned "$t" "$1" || return 1
    awk -v t="$t" '$5==t {ro=($6 ~ /(^|,)ro(,|$)/)} END{exit !ro}' /proc/self/mountinfo || return 1
    for c in "$CA/certs"/*; do
        [ -f "$c" ] || return 1
        cmp -s "$c" "$t/${c##*/}" || return 1
    done
}
one() {
    operation=$1
    if [ "$operation" = on ] && [ "$(stat -f -c %T "$2" 2>/dev/null)" != tmpfs ]; then
        # Most namespaces inherit /data mounts. For a private namespace,
        # first attach init's staged tmpfs locally: OverlayFS cannot clone
        # a lower path that belongs to a different mount namespace.
        mkdir -p "$2" || return 1
        "$BB" mount --bind "/proc/1/root$2" "$2" || return 1
        "$BB" mount -o remount,bind,ro "/proc/1/root$2" "$2" || return 1
    fi
    for store in system conscrypt; do
        t=$(target "$store")
        [ -d "$t" ] || continue
        if [ "$operation" = off ]; then
            while owned "$t" "$store"; do umount "$t" || return 1; done
        elif [ "$operation" = on ]; then
            if ! owned "$t" "$store"; then
                mount -t overlay "iqoosu-ca-$store" -o "ro,nosuid,nodev,noexec,lowerdir=$2:$t" "$t" || return 1
            fi
            verified "$store" || return 1
        fi
    done
}
case "$1" in
    --stage)
        # This device's casefold-capable F2FS cannot be an OverlayFS lower.
        # Stage immutable lower files on tmpfs in init's mount namespace.
        gen=$2
        case "$gen" in "$CA/gens/"*) ;; *) fail 'Invalid generation path';; esac
        mkdir -p "$gen" || fail 'Cannot create certificate generation'
        "$BB" mount -t tmpfs -o size=16m,mode=0755,nodev,nosuid,noexec iqoosu-ca-lower "$gen" || fail 'Cannot stage CA files in memory'
        cp "$CA/certs"/* "$gen/" || fail 'Cannot copy CA files into memory'
        chmod 644 "$gen"/*
        chcon u:object_r:system_security_cacerts_file:s0 "$gen" "$gen"/* || fail 'Cannot label overlay'
        "$BB" mount -o remount,ro "$gen" || fail 'Cannot make CA generation read-only'
        exit 0;;
    --one) one "$2" "${3:-}"; exit $?;;
    --check) verified "$2"; exit $?;;
    export-module)
        for c in /data/adb/modules/mitmproxy_ca/system/etc/security/cacerts/*; do
            [ -f "$c" ] && [ ! -L "$c" ] || continue
            echo "CA_PEM=$($BB base64 "$c" | tr -d '\n')"
        done
        exit 0;;
esac
status() {
    count=0
    for c in "$CA/certs"/*; do
        [ -f "$c" ] || continue
        count=$((count+1))
        echo "CA_PEM=$($BB base64 "$c" | tr -d '\n')"
    done
    echo "CA_COUNT=$count"
    desired=0
    enabled_this_boot && desired=1
    echo "CA_DESIRED=$desired"
    for store in system conscrypt; do
        value=1
        for p in 1 $(pidof zygote64); do
            "$BB" nsenter -t "$p" -m /system/bin/sh "$SELF" --check "$store" >/dev/null 2>&1 || value=0
        done
        echo "CA_$(echo "$store" | tr a-z A-Z)=$value"
    done
    echo "CA_DETAIL=$(cat "$CA/last-status" 2>/dev/null)"
}
case "$1" in status) status; exit 0;; esac
# All mutations share the app controller's lock.
if [ "$2" != locked ]; then
    "$BB" flock -n "$BASE/operation.lock" /system/bin/sh "$SELF" "$1" locked
    exit $?
fi
case "$1" in
    import)
        ! enabled_this_boot || fail 'Deactivate certificate mounts before importing'
        hash=$(cat "$CA/incoming-hash")
        case "$hash" in ????????) ;; *) fail 'Invalid subject hash';; esac
        case "$hash" in *[!0-9a-f]*) fail 'Invalid subject hash';; esac
        [ -s "$CA/incoming.pem" ] || fail 'No validated certificate staged'
        n=0
        while [ "$n" -lt 100 ]; do
            name=$hash.$n
            collision=0
            for d in "$CA/certs" /system/etc/security/cacerts /apex/com.android.conscrypt/cacerts; do
                if [ -e "$d/$name" ]; then
                    cmp -s "$CA/incoming.pem" "$d/$name" || collision=1
                fi
            done
            [ "$collision" = 0 ] && break
            n=$((n+1))
        done
        [ "$n" -lt 100 ] || fail 'Certificate subject hash collision limit reached'
        cp "$CA/incoming.pem" "$CA/certs/$name" || fail 'Cannot save certificate'
        chmod 644 "$CA/certs/$name"
        chcon u:object_r:system_security_cacerts_file:s0 "$CA/certs/$name" || fail 'Cannot label certificate'
        rm -f "$CA/incoming.pem" "$CA/incoming-hash";;
    clear)
        ! enabled_this_boot || fail 'Deactivate certificate mounts before clearing'
        for c in "$CA/certs"/*; do [ -f "$c" ] && rm -f "$c"; done;;
    on|off)
        mode=$1
        gen=
        if [ "$mode" = on ]; then
            grep -qw overlay /proc/filesystems || fail 'Kernel OverlayFS support is unavailable'
            [ -d /apex/com.android.conscrypt/cacerts ] || fail 'Conscrypt trust store is unavailable'
            set -- "$CA/certs"/*
            [ -f "$1" ] || fail 'Import a CA certificate first'
            gen="$CA/gens/$(cat /proc/sys/kernel/random/boot_id)-$(date +%s)-$$"
            "$BB" nsenter -t 1 -m /system/bin/sh "$SELF" --stage "$gen" || fail 'Cannot stage certificate overlay'
            # Mark before mounting so a partial failure remains removable in the UI.
            cat /proc/sys/kernel/random/boot_id > "$CA/enabled" || fail 'Cannot record certificate activation'
        fi
        seen=' '
        ok=0
        failures=0
        for proc in /proc/1 /proc/$(pidof zygote64) /proc/[0-9]*; do
            [ -d "$proc" ] || continue
            pid=${proc##*/}
            ns=$(readlink "$proc/ns/mnt" 2>/dev/null) || continue
            case "$seen" in *" $ns "*) continue;; esac
            seen="$seen$ns "
            if "$BB" timeout 8 "$BB" nsenter -t "$pid" -m /system/bin/sh "$SELF" --one "$mode" "$gen"; then
                ok=$((ok+1))
            elif [ "$(readlink "$proc/ns/mnt" 2>/dev/null)" = "$ns" ]; then
                failures=$((failures+1))
                [ "$pid" != 1 ] || fail 'Certificate mount failed in init namespace'
            fi
        done
        echo "$ok namespaces checked; $failures failures" > "$CA/last-status"
        [ "$failures" = 0 ] || fail "Certificate $mode incomplete; open diagnostics and retry"
        [ "$mode" = on ] || rm -f "$CA/enabled";;
    *) fail 'Unknown certificate action';;
esac
status

#!/system/bin/sh
# IQOOSu lifecycle for the pinned NoMount and HMA OSS releases.
export PATH=/system/bin:/system/xbin:/vendor/bin
BASE=/data/adb/iqoosu
BB=$BASE/busybox
NM=/data/adb/modules/nomount
HMA=/data/adb/modules/hma_oss_zygisk
RV=/data/adb/modules/iqoosu_root_view
DATA=/data/adb/nomount
umask 077
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'Root required'
mkdir -p "$BASE/state" "$BASE/logs" || exit 1
# NoMount module/data directories are relocated to unguessable names on first
# install so filename scanners can't flag them. Resolve from persisted state.
nm_dir() { [ -s "$BASE/state/nomount-module" ] && { cat "$BASE/state/nomount-module"; return 0; }; echo /data/adb/modules/nomount; }
nm_data() { [ -s "$BASE/state/nomount-data" ] && { cat "$BASE/state/nomount-data"; return 0; }; echo /data/adb/nomount; }
rand_hex() { cat /proc/sys/kernel/random/uuid | "$BB" tr -d '-' | "$BB" cut -c1-8; }
nm_relocate() {
    if [ ! -s "$BASE/state/nomount-module" ] && [ -d /data/adb/modules/nomount ]; then
        m="nm-$(rand_hex)"
        mv /data/adb/modules/nomount "/data/adb/modules/$m" || fail 'Cannot relocate NoMount module'
        "$BB" sed -i "s/^id=.*/id=$m/" "/data/adb/modules/$m/module.prop" 2>/dev/null || true
        printf '%s\n' "/data/adb/modules/$m" > "$BASE/state/nomount-module"
    fi
    if [ ! -s "$BASE/state/nomount-data" ] && [ -d /data/adb/nomount ]; then
        d="nmdata-$(rand_hex)"
        mv /data/adb/nomount "/data/adb/$d" || fail 'Cannot relocate NoMount data'
        printf '%s\n' "/data/adb/$d" > "$BASE/state/nomount-data"
    fi
    NM=$(nm_dir); DATA=$(nm_data)
    ln -sf "$NM/bin/nm" "$BASE/nm" 2>/dev/null || true
}
action=$1
case "$action" in status|nomount-install|nomount-on|nomount-off|hma-install|root-view-install|file-overlays-install|hma-on|hma-off|restore) ;; *) fail 'Unknown compatibility action';; esac
if [ "$action" != status ] && [ "$2" != locked ]; then
    "$BB" flock -n "$BASE/compat.lock" /system/bin/sh "$BASE/compat.sh" "$action" locked
    exit $?
fi
install_module() {
    mod=$1
    if [ "$mod" = nomount ] && [ -s "$BASE/state/nomount-module" ]; then
        dest=$(cat "$BASE/state/nomount-module")
    else
        dest=/data/adb/modules/$mod
    fi
    # Never silently replace an independently installed version.
    if [ -d "$dest" ]; then
        [ -f "$dest/.iqoosu-oss173-nm605" ] || fail "Existing $mod belongs to another installation; back it up before importing"
        if [ "$mod" = hma_oss_zygisk ] || [ "$mod" = iqoosu_root_view ] || [ "$mod" = iqoosu_file_overlays ]; then
            (cd "$BASE" && "$BB" sha256sum -c compat.sha256) || fail 'Compatibility payload checksum mismatch'
            wanted=$("$BB" sha256sum "$BASE/$mod.tar" | cut -d ' ' -f 1)
            [ "$(cat "$dest/.iqoosu-payload-sha256" 2>/dev/null)" != "$wanted" ] || return 0
            stage="$BASE/compat-hma-update-$$"
            mkdir -p "$stage" || fail 'Cannot create HMA update staging directory'
            "$BB" tar -xf "$BASE/$mod.tar" -C "$stage" || fail 'Cannot unpack HMA update'
            required='zygisk/arm64-v8a.so module.prop'
            [ "$mod" != hma_oss_zygisk ] || required="classes.dex manager.apk $required"
            for f in $required; do
                [ -s "$stage/$mod/$f" ] || fail "Incomplete HMA payload: $f"
            done
            for flag in disable remove canary; do
                [ ! -f "$dest/$flag" ] || cp -p "$dest/$flag" "$stage/$mod/$flag" || fail 'Cannot preserve module flags'
            done
            touch "$stage/$mod/.iqoosu-oss173-nm605" || fail 'Cannot mark HMA ownership'
            printf '%s\n' "$wanted" > "$stage/$mod/.iqoosu-payload-sha256" || fail 'Cannot mark HMA version'
            chmod -R u=rwX,go=rX "$stage/$mod" || fail 'Cannot set HMA permissions'
            chcon -R u:object_r:system_file:s0 "$stage/$mod" || fail 'Cannot label HMA update'
            # Keep the old payload outside module discovery for rollback. Config lives in /data/misc.
            mkdir -p "$BASE/backups" || fail 'Cannot create HMA rollback directory'
            prefix=$mod
            rollback="$BASE/backups/$prefix-before-$$-$(date +%s)"
            mv "$dest" "$rollback" || fail 'Cannot retain previous HMA payload'
            if ! mv "$stage/$mod" "$dest"; then
                mv "$rollback" "$dest" || fail "HMA rollback failed; saved at $rollback"
                fail 'Cannot publish HMA update; previous payload restored'
            fi
            rmdir "$stage"
            pidof zygote64 > "$BASE/state/pending-zygote"
            return 0
        fi
        # Reconcile NoMount adapters; preserve module configuration and flags.
        [ "$mod" = nomount ] || return 0
        (cd "$BASE" && "$BB" sha256sum -c compat.sha256) || fail 'Compatibility payload checksum mismatch'
        wanted=$("$BB" sha256sum "$BASE/nomount.tar" | cut -d ' ' -f 1)
        [ "$(cat "$dest/.iqoosu-adapter-sha256" 2>/dev/null)" != "$wanted" ] || return 0
        stage="$BASE/compat-update-$$"
        mkdir -p "$stage" "$DATA" || fail 'Cannot create update staging directory'
        "$BB" tar -xf "$BASE/nomount.tar" -C "$stage" || fail 'Cannot unpack adapter update'
        "$BB" flock -n "$DATA/.inject.lock" "$BB" sh -c '
            set -e
            for f in metamount.sh service.sh nomount-uids.awk; do
                cp "$1/nomount/$f" "$2/$f.new"
                chmod 644 "$2/$f.new"
                chcon u:object_r:system_file:s0 "$2/$f.new"
            done
            for f in metamount.sh service.sh nomount-uids.awk; do mv "$2/$f.new" "$2/$f"; done
            for f in "$1"/nomount/lkm/*.ko; do
                cp "$f" "$2/lkm/${f##*/}.new"
                chmod 755 "$2/lkm/${f##*/}.new"
                chcon u:object_r:system_file:s0 "$2/lkm/${f##*/}.new"
                mv "$2/lkm/${f##*/}.new" "$2/lkm/${f##*/}"
            done
            printf "%s\n" "$3" > "$2/.iqoosu-adapter-sha256"
        ' sh "$stage" "$dest" "$wanted" || fail 'Adapter update busy or failed; retry after rule operations finish'
        rm -rf "$stage"
        return 0
    fi
    (cd "$BASE" && "$BB" sha256sum -c compat.sha256) || fail 'Compatibility payload checksum mismatch'
    stage="$BASE/compat-stage-$$"
    mkdir -p "$stage" /data/adb/modules || fail 'Cannot create staging directory'
    "$BB" tar -xf "$BASE/$mod.tar" -C "$stage" || fail 'Cannot unpack compatibility payload'
    chmod -R u=rwX,go=rX "$stage/$mod" || fail 'Cannot set payload permissions'
    [ "$mod" != nomount ] || chmod 755 "$stage/$mod/bin/nm" "$stage/$mod/lkm/lkmloader"
    touch "$stage/$mod/disable" "$stage/$mod/.iqoosu-oss173-nm605" || fail 'Cannot stage module markers'
    if [ "$mod" = hma_oss_zygisk ] || [ "$mod" = iqoosu_root_view ] || [ "$mod" = iqoosu_file_overlays ]; then
        "$BB" sha256sum "$BASE/$mod.tar" | cut -d ' ' -f 1 > "$stage/$mod/.iqoosu-payload-sha256"
    fi
    chcon -R u:object_r:system_file:s0 "$stage/$mod" || fail 'Cannot label compatibility payload'
    mv "$stage/$mod" "$dest" || fail 'Cannot publish staged module'
    rmdir "$stage"
}
root_view_install() {
    install_module iqoosu_root_view
    if [ ! -e "$RV/remove" ]; then
        if [ -e "$RV/disable" ]; then
            rm -f "$RV/disable" || fail 'Cannot enable root mount view'
            pidof zygote64 > "$BASE/state/pending-zygote"
        fi
    fi
}
nm_ready() {
    version=$("$NM/bin/nm" version 2>/dev/null) || return 1
    case "$version" in 22|"22 ("*")") return 0;; *) return 1;; esac
}
nm_abort() {
    touch "$DATA/disable" "$NM/disable"
    echo 0 > "$BASE/state/nomount"
    rm -f "$DATA/.booting"
    fail "$*"
}
nm_enable() {
    NM=$(nm_dir); DATA=$(nm_data)
    install_module nomount
    mkdir -p "$DATA" || fail 'Cannot create NoMount data'
    nm_relocate
    boot=$(cat /proc/sys/kernel/random/boot_id)
    if [ -s "$DATA/.booting" ] && [ "$(cat "$DATA/.booting")" != "$boot" ]; then
        touch "$DATA/disable" "$NM/disable"
        echo 0 > "$BASE/state/nomount"
        rm -f "$DATA/.booting"
        fail 'NoMount recovery: previous boot did not complete; enable again after reviewing logs'
    fi
    printf '%s\n' "$boot" > "$DATA/.booting"
    if ! nm_ready; then
        if "$NM/bin/nm" version >/dev/null 2>&1; then nm_abort 'NoMount driver API mismatch; expected API 22'; fi
        case "$(uname -r)" in
            *android12-5.10*) family=android12-5.10;;
            *android13-5.15*) family=android13-5.15;;
            *android14-6.1*) family=android14-6.1;;
            6.6.*android15*|*android15-6.6*) family=android15-6.6;;
            6.12.*android16*|*android16-6.12*) family=android16-6.12;;
            *) nm_abort 'NoMount has no bundled driver for this kernel family';;
        esac
        if ! "$NM/lkm/lkmloader" "$NM/lkm/nomount-$family.ko" > "$BASE/logs/nomount-loader.log" 2>&1 || ! nm_ready; then
            touch "$DATA/disable" "$NM/disable"
            echo 0 > "$BASE/state/nomount"
            rm -f "$DATA/.booting"
            fail "NoMount kernel API unavailable: $(tail -n 2 "$BASE/logs/nomount-loader.log"). Kernel support is required."
        fi
    fi
    rm -f "$DATA/disable" "$NM/disable"
    # BusyBox ash preserves flock descriptors; Android mksh does not.
    if ! "$BB" sh "$NM/metamount.sh" || ! "$BB" sh "$NM/service.sh"; then
        "$BB" flock -n "$DATA/.inject.lock" "$NM/bin/nm" clear all
        touch "$DATA/disable" "$NM/disable"
        echo 0 > "$BASE/state/nomount"
        nm_abort 'NoMount rule application failed; disabled. Review cleanup results in the log.'
    fi
    data_shield
    echo 1 > "$BASE/state/nomount"
    # This is a late, post-unlock temporary-root restore, not early init.
    if [ "$(getprop sys.boot_completed)" = 1 ]; then rm -f "$DATA/.booting"; fi
}
data_shield() {
    NM=$(nm_dir)
    # DAC fallback in case the app's own 0700 is reset between sessions.
    chmod 700 /data/local/tmp/tempshell 2>/dev/null
    for p in \
        /data/adb/post-fs-data.d /data/adb/post-mount.d /data/adb/service.d \
        /data/adb/lspd /data/adb/rezygisk /data/adb/zygisksu /data/adb/mountify \
        /data/adb/selinuxmask /data/adb/duck-toolbox /data/adb/COPG /data/adb/.copgts \
        /data/adb/metamodule /data/adb/antimagica-backup-20261030 /data/adb/modules_update \
        /data/adb/mitmproxy-ca /data/adb/mitmproxy-ca-backups \
        /data/adb/mitmproxy-setup-backup-a3816979 /data/adb/mitmproxy-network \
        /data/adb/mitmproxy-ca-service.log /data/adb/mitmproxy-ca-service.log.1 \
        /data/local/tmp/gadget_out.txt /data/local/tmp/hook.js /data/local/tmp/rungadget.sh \
        /data/local/tmp/iqoosu-magiskpolicy-probe /data/local/tmp/paytmzygisk \
        /data/local/tmp/zygisknext-v1.5.2 /data/local/tmp/zygisknext.zip /data/local/tmp/zygisksu.bak \
        /data/local/tmp/iqoosu-final-hma_oss_zygisk.tar /data/local/tmp/iqoosu-hma_oss_zygisk.tar \
        /data/local/tmp/iqoosu-busybox /data/local/tmp/find_hooks_defend.sh \
        /data/local/tmp/tempshell; do
        "$NM/bin/nm" rule add --whiteout "$p" 2>/dev/null
    done
    # Root/system/shell must keep seeing the real paths above.
    for u in 0 1000 2000; do "$NM/bin/nm" uid add "$u" 2>/dev/null; done
}
hma_enable() {
    install_module hma_oss_zygisk
    install_module iqoosu_root_view
    pidof zn-daemon >/dev/null || fail 'Enable Zygisk Next before HMA OSS'
    # Package Manager needs filesystem stdio, never the sux control socket.
    (pm install -r --user 0 "$HMA/manager.apk" </dev/null; echo "HMA_PM_RC=$?") 2>&1 | cat > "$BASE/logs/hma-install.log"
    if ! grep -q '^HMA_PM_RC=0$' "$BASE/logs/hma-install.log" || ! grep -q '^Success' "$BASE/logs/hma-install.log"; then
        fail "HMA manager installation failed: $(tail -n 3 "$BASE/logs/hma-install.log")"
    fi
    rm -f "$HMA/disable" "$RV/disable"
    echo 1 > "$BASE/state/hma"
    pidof zygote64 > "$BASE/state/pending-zygote"
}
status() {
    NM=$(nm_dir); DATA=$(nm_data)
    nd=0; hd=0; nl=0; hl=0
    api=unavailable
    nm_ready && api=22
    [ "$(cat "$BASE/state/nomount" 2>/dev/null)" != 1 ] || nd=1
    [ "$(cat "$BASE/state/hma" 2>/dev/null)" != 1 ] || hd=1
    [ "$api" = 22 ] && [ "$nd" = 1 ] && [ ! -f "$DATA/disable" ] && [ ! -f "$NM/disable" ] && nl=1
    mode=unavailable
    s=$(pidof system_server)
    # HMA unloads its native mapping. Accept only status written after this
    # system_server started; a status file left by an earlier process is stale.
    if [ -n "$s" ] && [ -r "/proc/$s/stat" ]; then
        hz=$(getconf CLK_TCK) || hz=100
        started=$("$BB" awk -v hz="$hz" 'FNR==NR {if ($1=="btime") boot=$2; next} {print int(boot+$22/hz)}' /proc/stat "/proc/$s/stat")
        for f in /data/misc/hide_my_applist_*/status.json; do
            [ -f "$f" ] || continue
            written=$("$BB" stat -c %Y "$f") || continue
            [ "$written" -gt "$started" ] || continue
            candidate=$(sed -n 's/.*"workMode"[[:space:]]*:[[:space:]]*\([1-4]\)[[:space:]]*[,}].*/\1/p' "$f")
            case "$candidate" in 1|2|3|4) hl=1; mode=$candidate;; esac
        done
    fi
    echo "NOMOUNT_DESIRED=$nd"
    echo "NOMOUNT_RUNNING=$nl"
    echo "NOMOUNT_LOADED=$nl"
    echo "NOMOUNT_API=$api"
    if [ "$api" != 22 ]; then
        echo NOMOUNT_BLOCKED=1
        if grep -qi 'Operation not permitted' "$BASE/logs/nomount-loader.log" 2>/dev/null; then
            echo 'NOMOUNT_REASON=The kernel rejected the driver (EPERM). Restarting Android does not change kernel admission.'
        else
            echo 'NOMOUNT_REASON=No compatible kernel API detected. Full NoMount redirection requires API 22.'
        fi
    else echo NOMOUNT_BLOCKED=0; fi
    echo "HMA_DESIRED=$hd"
    echo "HMA_LOADED=$hl"
    hr=0; [ "$hl" != 1 ] || [ "$mode" != 1 ] || hr=1
    echo "HMA_RUNNING=$hr"
    echo "HMA_MODE=$mode"
    # NoMount applies rules live; a missing kernel API is not a framework restart.
    [ "$hd" = "$hl" ] || echo COMPAT_PENDING=1
}
case "$action" in
    file-overlays-install)
        install_module iqoosu_file_overlays
        if [ -f /data/adb/modules/iqoosu_file_overlays/disable ]; then
            rm -f /data/adb/modules/iqoosu_file_overlays/disable || fail 'Cannot enable app file overlays'
            pidof zygote64 > "$BASE/state/pending-zygote"
        fi;;
    hma-install) install_module hma_oss_zygisk; root_view_install;;
    root-view-install) root_view_install;;
    nomount-install) NM=$(nm_dir); DATA=$(nm_data); install_module nomount; install_module iqoosu_shield; mkdir -p "$DATA"; nm_relocate;;
    nomount-on) nm_enable;;
    nomount-off)
        NM=$(nm_dir); DATA=$(nm_data)
        [ ! -d "$NM" ] || [ -f "$NM/.iqoosu-oss173-nm605" ] || fail 'NoMount is not managed by IQOOSu'
        mkdir -p "$DATA"
        touch "$DATA/disable"
        [ ! -d "$NM" ] || touch "$NM/disable"
        echo 0 > "$BASE/state/nomount"
        if nm_ready; then "$BB" flock -n "$DATA/.inject.lock" "$NM/bin/nm" clear all || fail 'NoMount could not clear live rules'; fi
        rmmod vivo_io 2>/dev/null || true
        rmmod nomount 2>/dev/null || true
        rm -f "$DATA/.booting";;
    hma-on) hma_enable;;
    hma-off)
        [ ! -d "$HMA" ] || [ -f "$HMA/.iqoosu-oss173-nm605" ] || fail 'HMA is not managed by IQOOSu'
        [ ! -d "$HMA" ] || touch "$HMA/disable"
        # Keep the root-client compatibility module available for granted apps.
        # Its HMA scope reader independently respects HMA's disable marker.
        echo 0 > "$BASE/state/hma"
        pidof zygote64 > "$BASE/state/pending-zygote";;
    restore)
        if [ "$(cat "$BASE/state/nomount" 2>/dev/null)" = 1 ] && [ ! -f "$DATA/disable" ]; then
            (nm_enable) > "$BASE/logs/nomount-restore.log" 2>&1 || echo NOMOUNT_RESTORE_FAILED=1
        fi
        if [ "$(cat "$BASE/state/hma" 2>/dev/null)" = 1 ] && [ -f "$HMA/.iqoosu-oss173-nm605" ]; then
            rm -f "$HMA/disable"
            root_view_install
        fi;;
esac
status

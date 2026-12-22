#!/system/bin/sh
# Read one snapshot through one root transport. No policy or module installation.
BASE=/data/adb/iqoosu
BB=$BASE/busybox
[ "$(id -u)" = 0 ] || { echo 'ERROR=Status requires UID 0'; exit 1; }
"$BB" timeout -k 1 12 sh "$BASE/control.sh" status || exit $?
"$BB" timeout -k 1 3 sh "$BASE/hooks.sh" status || echo HOOKS_STATUS=unavailable
wifi=$("$BB" timeout -k 1 4 dumpsys wifi 2>/dev/null | "$BB" awk '/^Dump of WifiLockManager/{seen=1;next} seen && /^Current operation mode:/{print $NF;exit}')
echo "WIFI_MODE=${wifi:-unknown}"
"$BB" timeout -k 1 3 sh "$BASE/proxy.sh" status || echo PROXY_STATE=unavailable
"$BB" timeout -k 1 3 sh "$BASE/tuning.sh" status || { echo TUNE_REFRESH=Unavailable; echo TUNE_SPLIT=Unavailable; echo TUNE_ANIMATIONS=Unavailable; }
exit 0

#!/system/bin/sh
# Android HTTP proxy, with an exact saved-settings snapshot and conflict detection.
BASE=/data/adb/iqoosu
BB=$BASE/busybox
P=$BASE/proxy
umask 077
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'Root required'
mkdir -p "$P"
case "$1" in status) ;; *)
 if [ "$IQ_PROXY_LOCK" != 1 ]; then
  export IQ_PROXY_LOCK=1
  exec "$BB" flock -n "$P/lock" /system/bin/sh "$0" "$@"
 fi ;;
esac
setting() { runcon u:r:system_app:s0 /system/bin/cmd settings "$@"; }
keys='http_proxy global_http_proxy_host global_http_proxy_port global_http_proxy_exclusion_list global_proxy_pac_url'
snapshot() {
 mkdir -p "$1" || return 1
 for k in $keys; do setting get global "$k" > "$1/$k" || return 1; done
}
matches() {
 for k in $keys; do [ "$(setting get global "$k")" = "$(cat "$1/$k")" ] || return 1; done
}
restore() {
 for k in $keys; do
  v=$(cat "$P/before/$k") || return 1
  if [ "$v" = null ]; then setting delete global "$k" >/dev/null || return 1
  else setting put global "$k" "$v" || return 1; fi
 done
 matches "$P/before"
}
case "$1" in
 status)
  if [ -f "$P/active" ]; then echo PROXY_MANAGED=1; else echo PROXY_MANAGED=0; fi
  h=$(setting get global global_http_proxy_host) || exit 1
  p=$(setting get global global_http_proxy_port) || exit 1
  echo "PROXY_HOST=$h"; echo "PROXY_PORT=$p"
  if [ -f "$P/active" ]; then
   if matches "$P/applied"; then echo PROXY_STATE=active; else echo PROXY_STATE=changed; fi
   echo "PROXY_MODE=$(cat "$P/active")"
  elif [ "$h" != null ] && [ -n "$h" ]; then echo PROXY_STATE=external
  else echo PROXY_STATE=off; fi ;;
 on)
  mode=$2; host=$3; port=$4
  case "$mode" in usb) [ "$host" = 127.0.0.1 ] || fail 'USB requires loopback' ;; direct) ;; *) fail 'Invalid mode' ;; esac
  case "$host" in ''|*[!a-zA-Z0-9.-]*) fail 'Use an IPv4 address or hostname' ;; esac
  case "$port" in ''|*[!0-9]*) fail 'Invalid port' ;; esac
  [ "$port" -gt 0 ] && [ "$port" -le 65535 ] || fail 'Port must be 1-65535'
  [ ! -f "$P/active" ] || fail 'Disable current IQOOSu routing before changing it'
  # Fail before changing global settings if the configured endpoint is unreachable.
  "$BB" nc -w 3 -z "$host" "$port" || fail 'Proxy unreachable. Check listener, address, firewall or adb reverse.'
  snapshot "$P/before" || fail 'Cannot save proxy settings'
  trap 'restore >/dev/null 2>&1' HUP INT TERM
  if setting put global global_http_proxy_host "$host" &&
     setting put global global_http_proxy_port "$port" &&
     setting put global global_http_proxy_exclusion_list '' &&
     setting put global global_proxy_pac_url '' &&
     setting put global http_proxy "$host:$port" &&
     snapshot "$P/applied" &&
     [ "$(cat "$P/applied/global_http_proxy_host")" = "$host" ] &&
     [ "$(cat "$P/applied/global_http_proxy_port")" = "$port" ]; then
   echo "$mode" > "$P/active"
  else restore || fail 'Apply failed; proxy restore also failed'; fail 'Proxy apply failed; previous settings restored'; fi
  trap - HUP INT TERM ;;
 off)
  [ -f "$P/active" ] || exit 0
  matches "$P/applied" || fail 'Proxy settings changed outside IQOOSu. Restore them in Android settings before retrying; saved values have been kept.'
  restore || fail 'Could not restore previous proxy settings'
  rm -f "$P/active" ;;
 *) fail 'Unknown proxy action' ;;
esac

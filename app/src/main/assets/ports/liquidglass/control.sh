#!/system/bin/sh
MODDIR=${0%/*}
STATE=/data/adb/liquidglass
VECTOR=/data/adb/modules/zygisk_vector/cli
PACKAGE=dev.liquidglass.system
mkdir -p "$STATE"
chmod 700 "$STATE"
. "$MODDIR/runtime.sh"
glass_runtime || { echo 'Android runtime is not ready.' >&2; exit 1; }

stop_effects() {
  cmd settings put global liquidglass_enabled 0 || return 1
  failed=0
  for group in settings systemui plugin launcher; do
    if cmd overlay list --user 0 | grep -Fq "com.android.shell:liquidglass_$group"; then
      cmd overlay disable --user 0 "com.android.shell:liquidglass_$group" || failed=1
    fi
  done
  return "$failed"
}
configure() {
  [ -f "$VECTOR" ] && pidof vectord >/dev/null && grep -q '/zygisk_vector/zygisk/' /proc/$(pidof system_server)/maps || {
    echo 'Enable Vector before applying Liquid Glass.' >&2; return 1;
  }
  sh "$VECTOR" modules enable "$PACKAGE" || return 1
  sh "$VECTOR" scope set "$PACKAGE" com.android.systemui/0 com.android.launcher3/0 com.vivo.recents/0 com.vivo.systemuiplugin/0 || return 1
}
apply_effects() {
  configure || return 1
  if cmd overlay list --user 0 | grep -Fq 'com.android.shell:liquidglass_settings'; then
    cmd overlay disable --user 0 com.android.shell:liquidglass_settings || return 1
  fi
  stage=/data/local/tmp/liquidglass-overlays
  mkdir -p "$stage" || return 1
  chmod 755 "$stage"
  for group in systemui plugin launcher; do
    case "$group" in
      settings) target=com.android.settings ;;
      systemui) target=com.android.systemui ;;
      plugin) target=com.vivo.systemuiplugin ;;
      launcher) target=com.android.launcher3 ;;
    esac
    cp "$MODDIR/overlays/$group.xml" "$stage/$group.xml" || return 1
    chmod 644 "$stage/$group.xml"
    cmd overlay fabricate --target "$target" --name "liquidglass_$group" --file "$stage/$group.xml" || return 1
    cmd overlay enable --user 0 "com.android.shell:liquidglass_$group" || return 1
  done
  cmd settings put global liquidglass_enabled 1 || return 1
}
status() {
  active=$(cmd settings get global liquidglass_enabled)
  [ "$active" = 1 ] && active=true || active=false
  count=$(cmd overlay list --user 0 | grep -c '^\[x\] com.android.shell:liquidglass_')
  [ -n "$count" ] || count=0
  disabled=false
  if [ -e "$STATE/disabled" ] || [ -e "$STATE/removed" ]; then disabled=true; fi
  renderer=false
  cmd package path "$PACKAGE" | grep -q '^package:' && renderer=true
  guard=false
  [ -e "$STATE/recovered" ] && guard=true
  watch=false
  watchpid=$(cat "$STATE/service.pid" 2>/dev/null)
  case "$watchpid" in ''|*[!0-9]*) ;; *) kill -0 "$watchpid" 2>/dev/null && watch=true ;; esac
  printf '{"enabled":%s,"overlays":%s,"disabled":%s,"renderer":%s,"recovered":%s,"watchdog":%s}\n' "$active" "$count" "$disabled" "$renderer" "$guard" "$watch"
}
action=${1:-status}
case "$action" in status) status; exit ;; start|stop|boot|recover|configure) ;; *) echo 'Unknown action.' >&2; exit 2 ;; esac
# Serialize mutations; a stale lock from a killed shell must not block recovery.
if ! mkdir "$STATE/control.lock" 2>/dev/null; then
  owner=$(cat "$STATE/control.lock/pid" 2>/dev/null)
  case "$owner" in ''|*[!0-9]*) alive=false ;; *) kill -0 "$owner" 2>/dev/null && alive=true || alive=false ;; esac
  if [ "$alive" = false ]; then rm -f "$STATE/control.lock/pid"; rmdir "$STATE/control.lock" 2>/dev/null; fi
  mkdir "$STATE/control.lock" 2>/dev/null || { echo 'Another change is in progress.' >&2; exit 1; }
fi
echo $$ >"$STATE/control.lock/pid"
trap 'rm -f "$STATE/control.lock/pid"; rmdir "$STATE/control.lock" 2>/dev/null' EXIT
case "$action" in
  configure) configure ;;
  stop) echo 0 >"$STATE/enabled"; stop_effects ;;
  recover) echo 0 >"$STATE/enabled"; touch "$STATE/recovered"; stop_effects ;;
  boot)
    if [ "$(cat "$STATE/enabled" 2>/dev/null)" != 1 ]; then stop_effects; exit; fi
    if ! apply_effects; then stop_effects; echo 0 >"$STATE/enabled"; exit 1; fi ;;
  start)
    if apply_effects; then echo 1 >"$STATE/enabled"; rm -f "$STATE/recovered";
    else stop_effects; echo 0 >"$STATE/enabled"; exit 1; fi ;;
esac

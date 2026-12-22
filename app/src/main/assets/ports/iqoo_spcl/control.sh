#!/system/bin/sh
MODDIR=${0%/*}
STATE=/data/adb/iqoo-spcl
VECTOR=/data/adb/modules/zygisk_vector/cli
[ "$(id -u)" = 0 ] || { echo '{"ok":false,"error":"Root required"}'; exit 1; }
umask 077
mkdir -p "$STATE"
. "$MODDIR/runtime.sh"
glass_runtime || { echo '{"ok":false,"error":"Android runtime unavailable"}'; exit 1; }
action=${1:-status}
case "$action" in status|apps|stop|remove) ;;
 configure|start|add|feature|main|extras)
  pidof vectord >/dev/null && grep -q '/zygisk_vector/zygisk/' /proc/$(pidof system_server)/maps || { echo '{"ok":false,"error":"Enable Vector and restart Android first"}'; exit 1; }
  # Manual IQOOSu activation is independent of legacy module boot flags.
  ;;
 *) echo '{"ok":false,"error":"Unknown command"}'; exit 2 ;;
esac
if [ "$action" = configure ]; then
 [ -f "$VECTOR" ] && pidof vectord >/dev/null && grep -q '/zygisk_vector/zygisk/' /proc/$(pidof system_server)/maps || { echo '{"ok":false,"error":"Vector must be enabled"}'; exit 1; }
 sh "$VECTOR" modules enable dev.iqoo.spcl >"$STATE/vector.log" 2>&1 &&
 sh "$VECTOR" scope set dev.iqoo.spcl system/0 >>"$STATE/vector.log" 2>&1 || { echo '{"ok":false,"error":"Could not configure Vector"}'; exit 1; }
 echo '{"ok":true,"data":{"configured":true}}'
 exit
fi
# One writer; interrupted commands cannot leave a permanently stale lock.
case "$action" in status|apps) ;; *)
 if ! mkdir "$STATE/lock" 2>/dev/null; then
  owner=$(cat "$STATE/lock/pid" 2>/dev/null)
  case "$owner" in ''|*[!0-9]*) alive=0 ;; *) kill -0 "$owner" 2>/dev/null && alive=1 || alive=0 ;; esac
  if [ "$alive" = 0 ]; then rm -f "$STATE/lock/pid"; rmdir "$STATE/lock" 2>/dev/null; fi
  mkdir "$STATE/lock" 2>/dev/null || { echo '{"ok":false,"error":"Another change is running"}'; exit 1; }
 fi
 echo $$ >"$STATE/lock/pid"
 trap 'rm -f "$STATE/lock/pid"; rmdir "$STATE/lock" 2>/dev/null' EXIT
esac
CLASSPATH="$MODDIR/renderer.apk" app_process /system/bin dev.iqoo.spcl.Bridge "$@"

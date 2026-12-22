#!/system/bin/sh
# Independent, reversible settings controls. No KSU or Vector dependency.
BASE=/data/adb/iqoosu
BB=$BASE/busybox
STATE=$BASE/tuning
umask 077
fail() { echo "ERROR=$*"; exit 1; }
[ "$(id -u)" = 0 ] || fail 'Root required'
mkdir -p "$STATE" || exit 1
if [ "$1" != status ] && [ "$IQ_TUNING_LOCK" != 1 ]; then
 export IQ_TUNING_LOCK=1
 exec "$BB" flock -n "$STATE/lock" /system/bin/sh "$0" "$@"
fi
setting() { runcon u:r:system_app:s0 cmd settings --user 0 "$@"; }
select_group() {
 group=$1
 case "$group" in
  refresh) ns=system; keys='min_refresh_rate peak_refresh_rate' ;;
  split) ns=global; keys='force_resizable_activities enable_non_resizable_multi_window' ;;
  animations) ns=global; keys='window_animation_scale transition_animation_scale animator_duration_scale' ;;
  *) fail 'Unknown tuning group' ;;
 esac
 dir=$STATE/$group
}
snapshot() { mkdir -p "$1" || return 1; for key in $keys; do setting get "$ns" "$key" > "$1/$key" || return 1; done; }
matches() { for key in $keys; do [ "$(setting get "$ns" "$key")" = "$(cat "$1/$key")" ] || return 1; done; }
restore() {
 for key in $keys; do
  value=$(cat "$1/$key") || return 1
  if [ "$value" = null ]; then setting delete "$ns" "$key" >/dev/null || return 1
  else setting put "$ns" "$key" "$value" || return 1; fi
 done
 matches "$1"
}
case "$1" in
 status)
  for group in refresh split animations; do
   select_group "$group"
   upper=$(echo "$group" | "$BB" tr a-z A-Z)
   if [ -f "$dir/active" ]; then
    if matches "$dir/applied"; then echo "TUNE_${upper}=$(cat "$dir/active")"
    else echo "TUNE_${upper}=Changed externally"; fi
   else echo "TUNE_${upper}=Original"; fi
  done ;;
 set|restore)
  action=$1; select_group "$2"; requested=$3
  mkdir -p "$dir" || exit 1
  if [ -f "$dir/active" ]; then matches "$dir/applied" || fail 'Settings changed outside IQOOSu. Keep those changes or restore them before retrying.'; fi
  if [ "$action" = restore ]; then
   [ -f "$dir/active" ] || exit 0
   restore "$dir/before" || fail 'Restore failed; saved values retained'
   rm -f "$dir/active"; exit 0
  fi
  case "$group:$requested" in
   split:1|animations:0|animations:0.5|animations:1|animations:1.5|animations:2) ;;
   refresh:*) case "$requested" in ''|*[!0-9]*) fail 'Invalid refresh rate' ;; esac; [ "$requested" -ge 30 ] && [ "$requested" -le 240 ] || fail 'Unsupported refresh rate' ;;
   *) fail 'Invalid tuning value' ;;
  esac
  snapshot "$dir/previous" || fail 'Cannot save current settings'
  [ -f "$dir/active" ] || { snapshot "$dir/before" || fail 'Cannot save baseline'; }
  failed=0
  for key in $keys; do setting put "$ns" "$key" "$requested" || failed=1; done
  for key in $keys; do [ "$(setting get "$ns" "$key")" = "$requested" ] || failed=1; done
  if [ "$failed" = 1 ]; then restore "$dir/previous" || fail 'Apply and rollback failed'; fail 'Settings rejected; previous values restored'; fi
  snapshot "$dir/applied" || { restore "$dir/previous"; fail 'Could not record applied settings'; }
  echo "$requested" > "$dir/active" ;;
 *) fail 'Unknown tuning action' ;;
esac

#!/system/bin/sh
# Standalone Zygisk/Vector has no Magisk service to apply module policies.
set -e
BASE=/data/adb/iqoosu
ZN=/data/adb/modules/zygisksu
VEC=/data/adb/modules/zygisk_vector
boot=$(cat /proc/sys/kernel/random/boot_id)
stamp="runtime-policy-v1:$boot"
[ "$(cat "$BASE/state/runtime-policy" 2>/dev/null)" != "$stamp" ] || exit 0
# Recent Android kernels label namespace handles 'unlabeled', without an nsfs
# policy type. The upstream unlabeled rule already covers those handles.
sed '/allow zygote nsfs file/d' "$ZN/sepolicy.rule" > "$BASE/state/zygisk-policy.rule"
# The kernel needs order-4 contiguous pages to load policy; long uptimes fragment
# memory and fail with ENOMEM. Compact and retry before giving up.
apply_policy() {
"$BASE/policy-guard" "$BASE/root-setup/magiskpolicy" --live \
 --apply "$BASE/state/zygisk-policy.rule" --apply "$VEC/sepolicy.rule" \
 'allow zygote kernel fd use' \
 'allow zygote kernel unix_stream_socket { read write getattr getopt setopt connectto }' \
 'allow kernel system_server process transition' \
 'allow system_server zygote_exec file { entrypoint execute execute_no_trans open read getattr map }' \
 'allow system_server adb_data_file dir { search open read getattr }' \
 'allow system_server dex2oat_exec file { open read getattr map mounton relabelfrom relabelto }' \
 'allow system_server system_server capability { setuid setgid sys_admin sys_ptrace sys_chroot }' \
 'allow system_server init dir { search read open getattr }' \
 'allow system_server init lnk_file { read getattr }' \
 'allow system_server init file { read open getattr }' \
 'allow system_server init process ptrace' \
 'allow system_server unlabeled file { open read getattr }' \
 'allow system_server system_file file relabelfrom' \
 'allow system_server xposed_file file relabelto' \
 'allow system_server system_server process setsockcreate' \
 'allow system_server dex2oat unix_stream_socket { create read write bind listen accept getattr getopt setopt }' \
 'allow system_server installd unix_stream_socket { create read write bind listen accept getattr getopt setopt }' \
 'allow system_server system_server_tmpfs file execute' \
 'allow system_server labeledfs filesystem remount'
}
n=0
until apply_policy; do
 n=$((n+1))
 [ "$n" -lt 5 ] || exit 1
 sync
 echo 3 > /proc/sys/vm/drop_caches 2>/dev/null || true
 echo 1 > /proc/sys/vm/compact_memory 2>/dev/null || true
 sleep 1
done
printf '%s' "$stamp" > "$BASE/state/runtime-policy"

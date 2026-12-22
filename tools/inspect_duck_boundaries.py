"""Read-only namespace and policy evidence for the connected test device."""
import pathlib
from import_hma_config import rt
OUT=pathlib.Path(__file__).resolve().parents[1]/'build/evidence/duck/boundaries'
OUT.mkdir(parents=True,exist_ok=True)
cmd=r'''
for p in 1 $(pidof zygote64 zygote_next com.eltavine.duckdetector dev.iqoosu.manager); do
 echo PID=$p
 readlink /proc/$p/ns/mnt
 ls -laZ /proc/$p/root/apex/com.android.virt/bin
 awk '$5=="/apex/com.android.virt/bin" {print}' /proc/$p/mountinfo
done
cat /data/adb/modules/zygisksu/sepolicy.rule /data/adb/modules/zygisk_vector/sepolicy.rule
cat /sys/fs/selinux/policy_capabilities/extended_socket_class
cat /sys/fs/selinux/policy_capabilities/netlink_xperm 2>/dev/null || true
'''
data=rt(cmd.strip());(OUT/'namespaces.txt').write_text(data,encoding='utf-8');print(data)
rules=rt('(/data/adb/iqoosu/root-setup/magiskpolicy --print-rules </dev/null) 2>&1 | cat')
(OUT/'live-rules.txt').write_text(rules,encoding='utf-8')
print('\n'.join(l for l in rules.splitlines() if (l.startswith('permissive ') or ('netlink_route_socket' in l and any(t in l for t in ['untrusted_app','appdomain','domain','isolated_app'] )))))

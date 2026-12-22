import sys, pathlib, json
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from import_hma_config import rt
command = r'''
for p in 1 22417 2561 11659; do
 echo PID=$p
 readlink /proc/$p/ns/mnt
 awk '$5 ~ /dex2oat|virt\/bin/ {print}' /proc/$p/mountinfo
done
/data/adb/modules/zygisksu/bin/zygiskd status
ls -la /data/adb/modules/duck-toolbox /data/adb/zygisksu
sh /data/adb/iqoosu/compat.sh status
'''
print(rt(command.strip()))

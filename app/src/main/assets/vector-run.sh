#!/system/bin/sh
set -e
. /data/adb/iqoosu/android-env.sh
mkdir -p /data/adb/lspd/config /data/adb/lspd/log
chcon -R u:object_r:system_data_file:s0 /data/adb/lspd
chcon u:object_r:system_data_file:s0 /data/adb/iqoosu/logs/vector.log
# Vector writes its SQLite journal as system_server. Read-only system_file
# labels make pwrite() fail under enforcing SELinux even when Unix modes allow it.
for vector_dir in /data/adb/lspd/config /data/adb/lspd/log; do
    mkdir -p "$vector_dir"
    chcon u:object_r:system_data_file:s0 "$vector_dir"
    for vector_file in "$vector_dir"/*; do
        [ -f "$vector_file" ] || continue
        chcon u:object_r:system_data_file:s0 "$vector_file"
    done
done
for vector_db in /data/adb/lspd/config/modules_config.db*; do
    if [ -f "$vector_db" ]; then chmod 660 "$vector_db"; fi
done
cd /data/adb/modules/zygisk_vector
mount -t tmpfs tmpfs /data/resource-cache
exec /system/bin/runcon u:r:system_server:s0 /system/bin/app_process -Djava.class.path=/data/adb/modules/zygisk_vector/daemon.apk /system/bin --nice-name=vectord org.matrix.vector.daemon.VectorDaemon --system-server-max-retry=0

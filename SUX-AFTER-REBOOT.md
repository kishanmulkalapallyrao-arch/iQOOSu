# Restore app access after remounting sux

Once your existing procedure has restored working `sux` in ADB, append:

```sh
/system/bin/sh /data/adb/iqoosu/repair-sux.sh
```

Run that line in the **root shell** at the end of your remount procedure.
From a Windows terminal, the equivalent is:

```powershell
adb shell "sux -c '/system/bin/sh /data/adb/iqoosu/repair-sux.sh'"
```

Success ends with `IQOOSU_SUX_REPAIR=0`. Open IQOOSu or tap Refresh.
No Android framework restart is needed. This is required once after each
hard reboot and late sux remount; it is safe to run again.

The app installs the helper and BusyBox under `/data/adb/iqoosu` once it has
root access. If that helper has not been installed yet, use the project copy:

```powershell
cd IQOOSu
python repair_sux.py
```

## Why

On the tested boot, init and ADB saw sux in a new tmpfs mount, but Zygote and
IQOOSu retained older mount namespaces without that mount. A mount namespace
is a process's own view of mounted filesystems. The error was therefore
accurate for the app, even though ADB could execute sux.

The helper constructs a directory containing the existing virtualization
binaries and the owner's sux binary, then read-only bind mounts it at the
same path in Zygote and any running IQOOSu process. Future apps inherit the
Zygote mount. It preserves original binaries, does not enable a root manager,
and does not change global SELinux. It needs existing root and the same
permissive access used for this setup.

IQOOSu cannot automatically bootstrap root access while its sux executable
is invisible. Appending the helper to the remount procedure makes this step
automatic. A hard reboot clears the mounts; the helper does not persist root.

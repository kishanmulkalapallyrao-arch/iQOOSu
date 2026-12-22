# NoMount integration and device verification

Historical review: 2026-11-05, IQOOSu 0.8.6 (14). See the 2026-11-16 follow-up below for the established OEM rejection path and the working userspace alternative. The original NoMount adapter is implemented.
Live file redirection remains blocked on the tested phone: the kernel loader
returned `init_module failed: Operation not permitted`. NoMount is disabled;
its driver API is unavailable. Adapter tests do not establish kernel support.

## Pinned components

- NoMount: https://github.com/maxsteeel/nomount
- Source commit: `bf1847f98fed382369c43bfd652cd93774b9b8e3`.
- Release: v2.2.0 (605), API 22.
- Archive SHA-256: `d40277cb8f495b78711fb72e5f19a79ab2627eba2f0eb2aec60b5fc8019fae83`.
- Kernel license: GPL-2.0-only; other components: GPL-3.0-only.
- HMA OSS: oss-173, commit `1fe86ce2b4a6f21197e6e92d15e054d609b7d77c`.
- HMA archive SHA-256: `be364502b3d34510c856a742bbb67d91560ec033dcaef06e431991a1ba3a98ec`.

## Implemented integration

NoMount uses kernel VFS path redirection. UID exclusions select the original
filesystem view; they do not create arbitrary independent mount tables per app.
A compatible driver is required in addition to the userspace controller.

IQOOSu manages the pinned payload through `sux`, independently of KernelSU or
APatch boot scripts. `compat.sh` verifies payload checksums, installs disabled,
selects a kernel family, probes API 22, and records desired state and recovery
markers. An unsuccessful enable leaves NoMount disabled. A failed previous boot
requires an explicit enable after reviewing the failure.

Only IQOOSu-owned installations are upgraded. Adapter updates take the rule lock,
verify the bundled archive, and preserve configuration and disable/remove flags.
Foreign installations are rejected instead of overwritten. Preparation reconciles
owned adapter versions after an IQOOSu update.

The adapter handles NUL-delimited filenames, bounded controller argument batches,
whiteouts and opaque directories, overlapping rules, orphan cleanup, and stale UID
exclusions. Failed kernel clears retain rule ledgers for recovery. Exclusion JSON
is fully validated before mutation (1 MiB size limit, depth 32, integer UIDs from
0 to 2147483647). Isolated-process state is restored with exclusions.

The bundled WebUI uses an isolated origin with no external network/file/content
access. Reads and mutations check errors before persisting configuration; failed
metadata reads cannot silently overwrite saved exclusions. WebUI operations share
the compatibility lock with lifecycle operations.

## Device result

| Check | Final observation |
| --- | --- |
| Device | iQOO I2401, Android 17 / SDK 37, ARM64 |
| Kernel | `6.6.127-android15-8-g94150e51ff28-ab16242081-4k` |
| Root / SELinux | UID 0 through sux / Enforcing |
| NoMount installation | Owned payload installed; adapter hashes verified |
| NoMount activation | Disabled; API unavailable; loader rejected with EPERM |
| Zygisk Next / Vector | Loaded and running |
| HMA OSS | Enabled, loaded, mode 1 (running), through direct Zygisk |
| Vector privacy hook mask | 0 |
| Pending runtime restart | None |
| Owner user | Unlocked; Duck Detector and independent probe run successfully |

The `android15-6.6` module family is a candidate match, not proof of this device's
module ABI or load authorization. The observed EPERM is a real blocker; its exact
kernel/security cause has not been established. No live rule or per-app exclusion
success is claimed.

An unexpected reboot occurred during the work. Temporary root was subsequently
restored and bridge regression tests passed. Final boot ID:
`bbcfcb95-02e6-4867-b931-8a6e30b9b556`.

## Verification

- `tests/device_nomount_adapter_test.py`: **65 assertions passed**, running the
  production adapter on phone BusyBox with a **mock kernel controller**.
- `tests/device_compat_lifecycle_test.py`: **53 assertions passed**, using the
  production lifecycle script with sandbox paths, a synthetic process clock,
  and phone BusyBox. Includes status freshness/modes, lock contention, adapter
  upgrades, flags/config preservation, corrupt payload and foreign-owner rejection.
- `tests/test_nomount_web.js`: **29 assertions passed** against production WebUI
  excerpts, including invalid input, escaping, failed reads and mutation failures.
- Root bootstrap and authenticated bridge tests passed after recovery.
- Final deployed adapter files and archive marker match the APK assets.

Evidence: `build/evidence/nomount/results.json`,
`build/evidence/compat/results.json`, `build/evidence/final/adapter-integrity.json`,
and `build/evidence/final/runtime-status.txt`.

## HMA and ADB/developer settings

HMA runs alongside Vector through its own Zygisk module; it does not require
Vector privacy hooks. The official manager and existing configuration are retained.
HMA status must be newer than the current system_server start to count as loaded.

The original oss-173 passed 20 of 24 device privacy assertions. The deployed
HMA patch fixes selected-column and bundle-query Settings cursor handling;
the expanded device suite passed **81 of 81** assertions, including 31 cursor
cases and 64 concurrent queries. Evidence:
`build/evidence/hma-patched/scoped-tests/results.json`.
The supplied HMA v93 backup is imported and verified with all 891 scopes.

Filesystem mounts/overlays cannot rewrite SettingsProvider Binder responses.
Mount-only ADB concealment is not delivered: Duck still reads USB properties,
adbd state and sockets. HMA's tested Settings queries are concealed, but these
other surfaces remain visible. The experimental property overlay is disabled;
its live canary failed masking checks. Live NoMount redirection is unsupported.

## Remaining device checks

A kernel that accepts the compatible NoMount driver is needed to test real file
replacement, original views for excluded UIDs, disable restoration, and reboot
recovery. These kernel checks are not covered by mock tests. IQOOSu 0.8.6 is
installed. See [DUCK-RETEST.md](DUCK-RETEST.md) for the current scan, fixes,
verification scope, and remaining blockers.


## Kernel loader follow-up ? 2026-11-05

Read-only diagnostics found full root capability masks, no seccomp filter,
modules_disabled=0, and CONFIG_MODULES=y. MODULE_SIG, MODULE_SIG_ALL and
MODULE_SIG_PROTECT are enabled. MODULE_SIG_FORCE, MODULE_FORCE_LOAD,
SECURITY_LOADPIN and SECURITY_LOCKDOWN_LSM are not enabled. No fresh loader
attempt or kernel rejection trace was obtained in this pass. The exact EPERM
cause remains unproven; signature configuration alone does not prove it.

See `build/evidence/duck/nomount-kernel-readonly.txt` and [DUCK-RETEST.md](DUCK-RETEST.md)
for the latest Duck report and root-view results. NoMount is still disabled.

### Loader admission probe

The historical invalid-input diagnostic (removed from the public source cleanup)
submitted no valid module image. Under sux UID 0, empty init_module returns ENOEXEC (8), and
finit_module with fd -1 returns EBADF (9). Under shell UID 2000 both return
EPERM (1). Root reaches input validation, so the initial permission gate does
not explain the actual module rejection. Later policy or module validation
checks are still unresolved. The boot, runtime PIDs, module list and HMA config
were unchanged. Evidence: `build/evidence/duck/nomount-loader-admission.json`.

### Fresh pinned-driver retry: 2026-11-05 00:43:41 IST

The installed lkmloader and nomount-android15-6.6.ko were tested once. The loader
returned `init_module failed: Operation not permitted` with exit status 1.
Before/after boot, runtime PIDs, module names and HMA config matched.
Fresh dmesg contains hks-dfd/phlm messages tied to lkmloader; hooks_defend is
loaded as a permanent OEM module. This is a diagnostic lead, not proof of the
exact rejection check. No driver workaround was verified and no kernel patch
or OEM-module unload was attempted. Evidence: `build/evidence/duck/nomount-loader-retry/`.


## OEM rejection identified and userspace alternative: 2026-11-16

The saved actual-driver rejection is now correlated with the OEM binary analysis
in `../hooks-defend-research-20261102/`. The loader retry logged
`kh_in_ret=0, 161` followed by `phlm num--=1010,29845,lkmloader`; the loader
returned EPERM. The reconstructed `load_module` probe at `.text+0x1f00` calls
the module-hash authorization lookup at `.text+0x2090`. Lookup failure emits
that first message; the deny branch emits the second, returns `-EPERM`, and
skips the original loader. Root is not an unconditional exemption.

This identifies the OEM hash-authorization path as the source of the captured
NoMount rejection. It does not distinguish a missing permitted hash from an
invalid/unsorted table, and does not establish whether the module would pass
subsequent ABI, signature or initialization checks on a permissive kernel.

Read-only current-device confirmation found the same hooks_defend build ID
`9209e2649cb1eab88d364bdac1db0a6d39299f7a`, `insko_dfd_on=1`, and 442 hash
entries. Kernel module loading is compiled in and `modules_disabled=0`;
ordinary root admission reaches input validation. Those facts explain why
having root alone did not make NoMount load.

No new kernel-module load, OEM-policy change, or reboot was needed for this
correlation. Historical statements above that the exact cause was unproven
refer to the earlier investigation, before the log-to-binary correlation.

IQOOSu now provides **File overlays**, an independent Zygisk userspace component
for selected-app, read-only replacement of existing configuration files. It
uses private mount namespaces; it does not implement NoMount's kernel VFS hooks,
directory merging, whiteouts, new-file injection or mount concealment. Full
NoMount still requires a compatible kernel which authorizes its driver.

See [FILE-OVERLAYS-REPORT.md](FILE-OVERLAYS-REPORT.md) for the installed version,
production app verification, scope and evidence. Kernel diagnostics are in
`build/evidence/file-overlays/current-kernel-policy.txt`; original rejection
logs remain in `build/evidence/duck/nomount-loader-retry/`.

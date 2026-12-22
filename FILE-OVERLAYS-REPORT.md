# IQOOSu: userspace file overlays and NoMount diagnosis

Date: 2026-11-16. Device: iQOO I2401, Android 17.

## Delivered

IQOOSu 0.9.6 (version code 22) adds **Zygisk > App file overlays**. This is a
userspace alternative for a subset of NoMount's file replacement functions.
It uses an independent Zygisk component; it does not load a kernel module.

- A themed, compact page with a master switch and individual rule switches.
- Searchable application selection and file import through Android's picker
  or an absolute source path. Imported contents are copied into a snapshot.
- Existing target path selection, rule removal, and app reopening.
- Component status, a disposable private-mount probe, and per-app launch results.
- Read-only replacement mounts with `nosuid`, `nodev`, and `noexec`.
- Whole-transaction rollback: if one rule fails, no partial replacement
  namespace is handed to the app.
- Original global files and unselected apps retain their original contents.

Two integration issues were corrected during device testing:

1. The executable previously used the same path as the settings directory.
   It now installs as `/data/adb/iqoosu/file-overlays-cli`; settings remain in
   `/data/adb/iqoosu/file-overlays/`. The payload stamp also checks the executable.
   Migration only removes a legacy regular file if it matches the packaged CLI.
2. A cold page launch could query root before the asynchronous ADB connection
   was ready. The initial load now verifies direct access or establishes the
   authenticated app bridge before preparing helpers and reading status.

## How to use

1. Open **App file overlays** from the Zygisk tab. The component is already installed
   and loaded on the test phone.
2. Add a rule: choose an app, import a replacement file, and enter its existing
   target path. Enable the master switch and the rule.
3. Use **Test mounts** to check the disposable namespace. Reopen the selected
   app to apply its replacement view and inspect its last-launch result.
4. After disabling or removing a rule, reopen that app to restore its original
   view. A running process retains the namespace it started with.

## Supported scope and limits

| Item | Support |
| --- | --- |
| Targets | Existing regular files under `/system/etc/`, `/system_ext/etc/`, `/product/etc/`, `/vendor/etc/`, `/odm/etc/` |
| Size and count | 8 MiB per replacement, 16 rules per app, 64 rules total |
| Processes | Ordinary app UIDs; manager, system and isolated processes excluded |
| Runtime | Working root and a loaded compatible Zygisk runtime |
| Fresh component install | May require an Android framework soft restart to load into Zygisk |

This is not a full NoMount port. It does not provide kernel VFS hooks, directory
merging, new-file injection, whiteouts, mount concealment, or system_server
overlays. Mounts remain visible to the selected app. Apps can cache file data
before the specialization hook, so each intended target needs an app-level test.
Compatibility beyond this Android 17 device has not been established.

## Why the kernel rejects NoMount

The saved real-driver load attempt returned `init_module failed: Operation not
permitted`. Its kernel log contains:

```text
hks-dfd: kh_in_ret=0, 161
hks-dfd: phlm num--=1010,29845,lkmloader
```

These messages match the OEM `hooks_defend` binary's module-hash authorization
path. Its `load_module` probe calls a hash lookup; lookup failure emits those
messages, returns `-EPERM`, and skips the normal loader. UID 0 is not an
unconditional exemption.

Read-only checks matched the current OEM module build ID
`9209e2649cb1eab88d364bdac1db0a6d39299f7a`, with `insko_dfd_on=1` and 442 hash
entries. `CONFIG_MODULES` is enabled and `modules_disabled=0`; a global module
disable switch does not explain this captured rejection.

The evidence identifies this OEM authorization gate. It does not distinguish
an absent permitted hash from an invalid/unsorted table, or prove that NoMount
would pass subsequent ABI, signature and initialization checks. Full NoMount
still requires a compatible kernel that authorizes its driver. The new
userspace feature is the tested alternative for the limited scope above.

No OEM policy was patched and no fresh valid kernel-module load was attempted
for this diagnosis. See [NOMOUNT-REVIEW.md](NOMOUNT-REVIEW.md) and
`../hooks-defend-research-20261102/REPORT.md` for the evidence trail.

## Verification

- Built, APK-signature verified, aligned and installed **0.9.6 (22)** on the phone.
  The installed APK's SHA-256 matches the local release artifact:
  `95718ce2433906bb35de5b6cc592548ff4c152effd1c07a84e6820ffdeb6c256`.
- **32/32 production device checks passed** on the final build: validation,
  selected-app replacement, unselected-app isolation, read-only mounts, toggles,
  rule removal, failure rollback, and unchanged global files.
- The cold activity integration test passed without a cached root connection:
  authenticated app root, packaged helper preparation, production CLI status,
  and displayed rule state all worked.
- On the unlocked phone, visually checked the Zygisk entry, overlay page,
  back-button/header spacing, centered buttons, add-rule dialog and themed app
  picker. Exercised missing-app validation, app search and the master switch.
- Final state: component installed and loaded; overlays disabled; no test rules.
- Final installation and testing used **no kernel reboot or Android framework
  restart**. Boot ID remained `4ed21ad3-5496-47b5-90e8-97cbee09d82d`; zygote64
  and system_server remained PIDs 29561 and 29647. Init's mount namespace was
  unchanged during the 32-check suite.

Evidence, including screenshots and `final-verification.json`, is in
`build/evidence/file-overlays/`. These results establish the supported file
replacement behavior on this phone; they do not establish full NoMount parity
or compatibility with other devices.

## Source and artifacts

- APK: [build/IQOOSu.apk](build/IQOOSu.apk)
- APK checksum: [build/IQOOSu.apk.sha256](build/IQOOSu.apk.sha256)
- Build log: [build/file-overlays-final-build.log](build/file-overlays-final-build.log)
- Engine: `native/file_overlay.hpp`, `native/file_overlay_cli.cpp`,
  `native/file_overlay_module.cpp`
- App: `FileOverlaysActivity.java`, `RootBackend.java`, `compat.sh`
- Packaging: `build_file_overlays.py`
- Tests: `tests/device_file_overlays_test.py`, `tests/AppIntegrationTest.java`
- Device checks: [results.json](build/evidence/file-overlays/results.json)
- Kernel policy: [current-kernel-policy.txt](build/evidence/file-overlays/current-kernel-policy.txt)
- Captured driver rejection: `build/evidence/duck/nomount-loader-retry/`

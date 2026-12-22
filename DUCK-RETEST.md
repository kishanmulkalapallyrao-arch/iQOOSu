# Duck Detector retest ? 2026-11-05

**The all-green goal is not achieved.** IQOOSu **0.8.6 (14)** is installed,
with root-view **0.4** loaded. The latest 00:50:41 IST follow-up scan,
exported at 00:51:06, reports **1 Danger, 5 Warning, 20 Ready, 0 Pending**.
All 20 detector verdicts match the previous 0.8.5 scan. Version 0.8.6 adds restart
readiness checks and contains the same root-view payload byte for byte.

?20 Ready? means 20 completed detector sections: **1 danger, 5 warning,
7 informational and 7 clear**. It does not mean 20 hidden signals or 20 green cards.
SU reports ?No root indicators? with an informational label; Native Root has
reduced coverage with an informational label. Neither currently reports danger.

## Applied and verified

- Root status keeps a successful result and retries missing status at 15 seconds.
- Patched HMA Settings cursor/query handling is deployed. The supplied v93 backup
  matches the live configuration exactly, including all **891 scopes**.
- HMA desired/loaded/running are 1; mode is 1. HMA runs through its direct Zygisk
  integration, alongside Vector and Zygisk Next.
- Scoped mount restoration now covers ordinary apps, app zygotes, their children
  and ordinary isolated services. Authorized root apps retain the root view.
- The reported SU file was the namespace-visible root bridge. Duck now reports
  no SU indicators, and its root mount artifact checks are clean.
- Native netlink access follows the stock denial behavior after policy-guard
  corrections; Duck no longer reports the previous native root danger.
- Restart completion now requires successful app-root restoration, a stable
  new Zygote PID and executable su/sux clients in Zygote namespaces. Failures
  retain pending state and an error. This is readiness detection; processes that
  start before restoration can still require reopening.
- The 0.8.6 APK signature, alignment, installed APK hash and deployed restart
  script hash were verified. Root UID 0, boot ID and runtime PIDs stayed intact
  during this update. There was no framework restart for the 0.8.6 installation.

One earlier framework restart loaded root-view 0.4 at approximately 00:19 IST.
The kernel boot remained `bbcfcb95-02e6-4867-b931-8a6e30b9b556`.
PIDs: Zygote 28342, system_server 28523, vectord 10131, zygote_next 2561.

## All 20 detector results

| Detector | Result | Finding / coverage |
| --- | --- | --- |
| SELinux | Danger | Recognizes magisk_file/xposed_data/xposed_file; system_server execmem allowed. |
| ADB Runtime | Warning | adbd property, filesystem socket and abstract JDWP socket remain observable. |
| Dangerous Apps | Warning | Native getpriority and UID permission results differ from hidden package associations. |
| LSPosed | Warning | SELinux permission signal remains. |
| Mount | Warning | Root artifacts clean; one anonymous device-minor gap (0:36) remains a review warning. |
| System Properties | Warning | persist.sys.usb.config=adb remains visible through three sources. |
| Custom ROM | Info | Custom ROM scan has reduced coverage |
| Kernel Check | Info | CVE patch state is informational |
| Location Risk | Info | No local contract mismatch observed |
| Native Root | Info | Native root scan has reduced coverage |
| Network Risk | Info | Network context collected |
| SU | Info | No root indicators |
| Zygote heap residue | Info | No target trace observed |
| Bootloader | Clear | Locked and attested verified |
| Memory | Clear | No hook-like memory signals |
| Play Integrity Fix | Clear | No Play Integrity residue surfaced |
| Root Managers | Clear | No root manager apps |
| TEE | Clear | Local TEE attestation checks aligned |
| Virtualization | Clear | No direct virtualization signal |
| Zygisk | Clear | No Zygisk runtime signal |

The anonymous device-minor gap is not proof of root: Duck itself lists released
IDs, kernel-only allocations and other namespaces as possible explanations.
Changing mounts solely to fill that number would not establish concealment.

## Unresolved work and practical limits

### NoMount driver

The userspace adapter is implemented, but the kernel loader returns
`init_module failed: Operation not permitted` (EPERM). NoMount remains disabled;
its API is unavailable. Read-only diagnostics show full root capability masks,
Seccomp=0 and modules_disabled=0. CONFIG_MODULES, MODULE_SIG and MODULE_SIG_PROTECT
are enabled; MODULE_SIG_FORCE, MODULE_FORCE_LOAD, LOADPIN and LOCKDOWN_LSM are
not enabled. These observations do **not** establish which kernel check rejects
this module. No working driver bypass or live NoMount redirection is claimed.
Invalid-input loader probes further narrow this: root receives ENOEXEC (8) for
an empty `init_module` image and EBADF (9) for `finit_module` with fd -1. The
ordinary shell receives EPERM (1) for both. Root therefore reaches input
validation; this does not identify the later check rejecting the actual module.
That invalid-input probe submitted no valid module. A later fresh attempt at
00:43:41 IST used the installed pinned loader and android15-6.6 driver and again
returned EPERM. Kernel logs contain hks-dfd/phlm messages naming lkmloader.
Vivo hooks_defend is loaded; the messages do not prove the exact rejection branch.
Boot, runtime PIDs, loaded module names and HMA configuration remained unchanged.
Evidence: `build/evidence/duck/nomount-kernel-readonly.txt` and
`build/evidence/duck/nomount-loader-admission.json`.

### ADB and properties

The experimental mount-only property overlay remains disabled. The real values
occupy system_prop and usb_control_prop areas; the original prototype targeted
different areas. A static copy of system_prop would freeze unrelated dynamic
properties. A live replacement must preserve atomic values, dirty backups,
serial updates, wakeups and newly inserted property nodes; that is unfinished.
Mounts also do not intercept the abstract @jdwp-control socket. ADB Runtime and
System Properties therefore remain unresolved without turning off live ADB.
No Vector ADB hook was enabled.

### SELinux and hidden package UIDs

HMA's package/Settings hooks do not change native getpriority, kernel context
recognition, or SELinux access-query decisions. Global removal of runtime policy
permissions may break modules; blocking all app-zygote attr/current writes may
break isolated-service creation. No such global policy change was deployed.
Native UID concealment remains unfinished. Independent unscoped full-visibility
and limited-visibility apps reproduced all six UID permission/package mismatches
without changing HMA scope. Ordinary package visibility can produce this signal;
it does not alone establish an HMA permission-hook defect. Root grants are checked on new specializations; an already-running
scoped app may need reopening after a grant to see the root client.

## Verification and evidence

| Suite | Passed | Scope |
| --- | --- | --- |
| Root mount view | 170 assertions | Real device: 7 normal cases and 4 cases across main/preload/app-zygote child/ordinary isolated service; config/PIDs/root preserved |
| Root mount helpers | 113 assertions | Native fixtures, including isolated owner/package validation |
| Restart readiness | 48 assertions | Production script in phone sandbox; fake setprop/PIDs; no real framework restart |
| HMA Settings privacy | 81 assertions | Earlier patched-HMA device suite; not repeated in this pass |
| Root status cache | 22 assertions | Sticky success, concurrent checks, missing retry boundary |
| NoMount adapter | 65 assertions | Mock kernel controller on phone; not a working driver |
| Compatibility lifecycle | 53 assertions | Sandboxed production lifecycle |
| NoMount WebUI | 29 assertions | JavaScript tests |
| HMA scope | 44 assertions | Native fixtures |
| Vector mount cleanup | 10 cases | Sandboxed production cleanup |
| Policy guard | 45 native + 21 device assertions | Earlier netlink/policy checks |

Root-view count was audited and corrected to 170: 35 normal-case assertions,
132 assertions across four process-family cases, and 3 final integrity assertions.
The suite also checks visible cross-process root mounts in every process family.

Evidence:
- `build/evidence/duck/report-0.8.6.txt` ? exported Duck report.
- `build/evidence/duck/root-view/device-tests.json` and the four app-zygote JSONs.
- `build/evidence/restart-readiness/results.json` ? all 48 checks.
- `build/evidence/duck/release-verification.json` ? read-only final release audit.
- `build/build-0.8.6.log` ? build, APK signature and alignment verification.

The read-only release verifier no longer reinstalls APKs or hard-codes an old
version. It checks the manifest version and compares installed artifacts with
local files. Passing these tests does not establish that all third-party modules
or all apps work flawlessly.

## Follow-up investigation: 2026-11-05

Independent UID probes performed three rounds across invalid, root, system,
shell, self, six reported app UIDs, absent and cross-user UIDs. The limited app
had no QUERY_ALL_PACKAGES permission. Both probes were outside HMA scope.
The evidence audit passed 59/59 assertions, including stable repeated results,
self visibility, cross-user denial and unchanged grants when names are hidden.
UID 0 and 1000 grant even the nonexistent permission through the privileged
shortcut on this device; they must not be treated as ordinary app controls.

The 00:46:28 scan reported 2 danger / 4 warning while unscoped test processes
were still alive. An isolated fixture had a visible sux-bridge mount. Stopping
the test apps restored 1 danger / 5 warning at 00:48:20. This demonstrates a
cross-app coverage gap: scoped process-family tests do not establish isolation
from concurrently running unscoped isolated processes. The root-view test now
force-stops its fixtures and verifies they exit. This cleanup is not a production
fix for other unscoped apps exposing mounts through isolated services.

No production payload, HMA config or SELinux policy was changed in this follow-up.
No reboot, framework restart or exploit rerun was performed. NoMount remains
disabled. Loader evidence is under `build/evidence/duck/nomount-loader-retry/`;
UID evidence is `uid-visibility-unscoped-{all,limited}.json` with the 59-check
result in `uid-visibility-results.json`. The intermediate regression report is
`report-0.8.6-followup.txt`; cleanup state is in `probe-cleanup.json`.

Final follow-up export: `build/evidence/duck/report-final-followup.txt`, with
`followup-verdicts.json` and `final-followup.png`. All 20 verdicts match the
00:29:39 baseline after fixture cleanup. Root-view rerun passed 170 assertions
and confirmed test processes exited. The release audit passed with root UID 0,
891 scopes and unchanged boot/framework PIDs. The disposable limited-visibility
app was uninstalled. The original full probe remains installed and stopped.

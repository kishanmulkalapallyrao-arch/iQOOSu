# Current verification ? 2026-11-05

IQOOSu 0.8.6 (14) is installed, with root-view 0.4 loaded. Current sux root is
UID 0; global SELinux is enforcing. HMA is running with all 891 imported scopes.
Zygisk Next and Vector remain active. NoMount is disabled because the kernel
loader rejects it; the experimental property overlay is also disabled.

Final 0.8.6 Duck scan at 00:29:39 IST, exported at 00:32:15:
**1 Danger, 5 Warning, 20 Ready, 0 Pending**. Ready counts
completed sections. Remaining findings are SELinux, ADB Runtime, Dangerous Apps,
LSPosed, Mount (device-minor gap) and System Properties. See
[DUCK-RETEST.md](DUCK-RETEST.md) for the complete table and limitations.

New verification: **170 device root-view assertions**, **113 native root-view
assertions**, and **48 sandboxed restart-readiness assertions** passed. The
0.8.6 APK signature/alignment and installed hash match. Boot, runtime PIDs,
root access and the imported HMA configuration survived the update unchanged.
The restart-readiness test uses fake process/property commands; it did not
restart the phone framework. Live restart completion with this new script has
not been exercised. Earlier root-view 0.4 deployment did restart the framework.

Evidence: `build/evidence/duck/report-0.8.6.txt`,
`build/evidence/duck/release-verification.json`,
`build/evidence/duck/root-view/device-tests.json`, and
`build/evidence/restart-readiness/results.json`.

---

## Historical results (states below describe their original test dates)

# Device verification — 2026-11-03

Device: Vivo I2401, ARM64, Android 17/API 37. Existing sux root, UID 0,
permissive SELinux. APK rebuilt, signature verified, and installed with ADB.
Final app version: 0.2.0 (2).

## Seccomp, signing, terminal, and ports

| Check | Result |
| --- | --- |
| Home seccomp parsing | Root, Zygote and app show Disabled (0), matching `/proc` |
| Status codec regression tests | Modes 0/1/2, CRLF, missing/invalid values and signature hex decoding passed |
| Keystore Test signer in UI | EC/RSA native and ported signatures verified; modified messages rejected; temporary keys deleted |
| Signing encoding fix | Port returns hex; self-test now decodes hex rather than Base64 |
| Root terminal | UID 0 and kernel context; exit 7 retained; 100,000 output lines bounded with final exit 0 retained |
| Terminal Stop | Sleeping command cancelled and UI returned to Stopped |
| Terminal after final UI spacing change | UID 0 and exit 0 verified again |
| SELinux settings UI | Selecting current Permissive and Apply passed; Enforcing was not applied |
| Tuning script | Refresh 60, split compatibility 1, animations 0.5 applied and restored exactly |
| Tuning edge cases | Invalid values rejected; external change preserved and recovery passed |
| Tuning UI | Animation 0.5 applied and Original restored |
| USB/direct-host backend (loopback via ADB) | Synthetic HTTP traffic, endpoint checks, enable/disable and exact setting restoration passed |
| Proxy edge cases | Invalid host and unreachable endpoint rejected without changing settings |
| USB helper + proxy UI | PC port 8080 mapping created, UI enable/disable passed, original settings restored, mapping removed |
| Zygisk Next + Vector | Started through app, loaded after framework restart; Zygisk reports root manager None, one module, no module issue |
| IQOO SPCL | Configure/start/stop passed; main switches, Vector hook and requested refresh settings applied; stop restored captured baseline |
| Liquid Glass | Configure/start enabled 3 overlays; stop disabled them; no KSU service used |
| Port binary provenance | All 3 bundled APK/JAR hashes match installed source modules |

Hardware video processing quality and every third-party key were not tested.
The terminal is a command runner, not an interactive PTY. The proxy checks cover
synthetic HTTP transport and Android proxy settings, not all applications' TLS.
IQOO display and Liquid Glass were left disabled after their lifecycle tests;
saved per-app display choices were retained. Device tuning and proxy routing
were restored before delivery.

## CA activation and removal

Test CA: `O=mitmproxy,CN=mitmproxy`, filename `c8750f0d.0`.

SHA-256: `2AD4978CEC1141D874730A284F6D31AF451D4F36B3E8A396F9696B493D78ED1B`

| Check | Result |
| --- | --- |
| Deactivate using IQOOSu | Passed; both stores inactive, AndroidCAStore 0/1 |
| Independent absence audit | Passed in 152 mount namespaces |
| Activate using IQOOSu | Passed; 153 namespaces checked, 0 failures |
| Legacy system CA directory | Imported certificate present; read-only overlay |
| Conscrypt APEX CA directory | Imported certificate present; read-only overlay |
| Preserve legacy stock roots | All 145 original files match byte-for-byte |
| Preserve Conscrypt stock roots | All 120 original files match byte-for-byte |
| Framework restart via power confirmation | Passed; Zygote PID 2114 became 27456 |
| Kernel boot ID | Unchanged: `efd79650-1e14-4a07-885e-65f5196bc197` |
| Independent post-restart audit | Passed in 159 mount namespaces |
| Final restart after runtime tests | Zygote 25937 became 11909; kernel boot ID unchanged |
| Final independent CA audit | Both paths verified in 151 namespaces; stock roots unchanged |
| Fresh IQOOSu AndroidCAStore lookup | 1/1 recognized with a system alias |
| Final Zygisk Next / Vector | Inactive and unloaded |
| Final CA state | Active in both stores |

Namespace counts are snapshots; processes may start or exit during a scan.
These checks cover Android's legacy system directory, Conscrypt APEX directory,
and AndroidCAStore in a fresh app process. They do not test every app's private
trust store, certificate pinning, or an end-to-end proxied TLS connection.

## Parser and UI

`python tests/test_ca_parser.py` passed: equivalent PEM/DER input, rejection of
seven invalid inputs, display of an expired already-stored certificate, and
the input stream size limit.

Status cards remain below the header with a fixed 68dp height and 10dp bottom
margin. Final ready and restart-needed bounds were `[60,406][1380,661]`;
loading uses the same layout dimensions. Certificates heading bounds were
`[60,699][1380,842]`. Final screenshots are in `build/evidence/final-home.png`,
`final-zygisk.png`, `final-certificates.png`, `final-tools.png`,
`final-settings.png`, and `final-terminal.png`.

Additional evidence: `build/evidence/final-device-state.txt`,
`iqoo_spcl-lifecycle.json`, `liquidglass-lifecycle.json`, `signer-fixed.png`,
`tuning-tested.png`, `proxy-ui-active.png`, and `runtime-loaded-verified.png`.

The sux namespace repair was verified before this final test cycle. Root access
also worked after APK replacement and the framework restart. The Desktop guide
contains the command to append to the owner's sux remount procedure.

A hard reboot after the final CA implementation was not performed. CA mounts
are intentionally limited to the current kernel boot; imported certificates
remain saved for reactivation.


## 2026-11-03: Wi-Fi controls and immersive terminal

Verified on the connected I2401 with Android globally Enforcing and the existing
sux kernel domain permissive. No reboot or new native root attempt was used.

- Home: root verified through Shizuku; device row displays Android 17 and OOS 7.
- Tools: Liquid Glass and Device tuning entries removed.
- Both Wi-Fi modes: Enable and Disable accepted from the installed APK. Both
  were left disabled. This verifies command acceptance, not the hardware mode;
  this firmware marks the high-performance lock deprecated.
- Terminal: UID 0 and kernel context, Android Wi-Fi service command exit 0,
  explicit exit 7, Stop on a sleeping command, and a successful command afterward.
- A 10,000-line command preserved the final line and exit status with bounded
  beginning/end output; history selection restored a command without executing it.
- Keyboard screenshot: command entry and Run stay visible above the IME;
  immersive console uses Poppins labels and monospaced shell text.
- Setup/bridge regression checks passed earlier in this change set, including
  missing-helper errors, repeated repair, bounded output and timeout recovery.

Artifacts: build/terminal-keyboard.png, build/terminal-tested.png,
build/root-setup-test/result.txt. Build verifies APK signature and zip alignment.


## App-root and icon update ? 2026-11-03

Physical I2401, Android 17, globally Enforcing (existing kernel domain permissive):
- Termux default deny; allow and revoke through the installed app UI.
- Allowed command returned UID/GID 0, stdout/stderr, and exact exit status 7.
- Interactive root shell and return to Termux passed.
- Revoked connection denied with exit 127; final grant left revoked.
- Numeric UID status parsing corrected; UI displays grants correctly.
- Repeated Start exposed kernel order-4 allocation failure on unnecessary policy
  reload. Added live-rule inspection to avoid reloading installed rules.
- New blue icon padded; launcher assets visually inspected beside MITMy's icon.

Fresh-boot service startup and grant invalidation by actual APK reinstall were
not exercised in this run. No reboot was performed.

Final installed APK: repeated Start service passed through UI (Service ready / Running). Both APKs installed successfully.


## Android 17 CA / Vector check ? 2026-11-03

Both read-only OverlayFS CA mounts remain valid in init, Zygote and Play
Store: /system/etc/security/cacerts and /apex/com.android.conscrypt/cacerts.
Their MITMy certificate hashes match the imported original. Android 17's
SystemCertificateSource on this firmware does not introduce another CA store.
Play Store's rejection was Certificate Transparency, addressed by MITMy's
optional scoped Vector compatibility module, not another certificate mount.

Vector config SQLite writes failed with EACCES while files were system_file.
Relabeling config/log files system_data_file fixed saving module/scope state
under globally enforcing SELinux. vector-run.sh now applies those labels and
660 database modes before startup. Rebuilt APK and runtime script installed.


## 2026-11-04: NoMount/HMA integration and missing-only status cache (0.8.0)

This section supersedes earlier runtime-state snapshots above. Final APK:
`build/IQOOSu.apk`; build, APK signature and zip alignment passed
(`build/final-build.log`). The APK was installed successfully. Its latest
compatibility assets were also deployed directly while Android user 0 was locked;
asset bytes and live NoMount adapter hashes were checked against the APK.

| Test | Result | Scope / evidence |
| --- | --- | --- |
| NoMount adapter | 65/65 passed | Actual phone BusyBox; mock kernel CLI; `build/evidence/nomount/results.json` |
| Compatibility lifecycle | 32/32 passed | Sandboxed production script and synthetic process clock; `build/evidence/compat/results.json` |
| NoMount WebUI | 29/29 passed | Production JS excerpts, read/mutation errors, input validation and escaping |
| Status cache | 22/22 passed | 32 concurrent callers, 14999/15000 ms boundary, completion-relative retry, sticky success, defensive copies/listeners |
| Status codec | Passed | `python tests/test_status_codec.py` |
| Certificate parser | Passed | `python tests/test_ca_parser.py` |
| WebUI syntax | Passed | `node --check app/src/main/assets/nomount_web/index.js` |
| Root bootstrap | Passed | Existing-root repair, missing helpers, repeat repair, duplicate protection, timeout and bounded output; `build/root-setup-final.log` |
| Authenticated bridge | Passed | UID 0, Enforcing, app access, command timeout and concurrent ping; `build/bridge-final.log` |
| HMA device privacy | 20/24 passed | Prior unlocked boot; four known Settings leaks; `build/evidence/hma/results.json` |
| Live NoMount redirection | Blocked | Kernel loader EPERM; API unavailable |
| Final installed UI lifecycle | Blocked | Owner user RUNNING_LOCKED; first unlock required |

NoMount edge cases include unusual filenames and large batches, whiteout/opaque
rules, overlap/orphan handling, invalid/deep/oversized JSON, UID bounds, failed
kernel clears, stale exclusions, lock contention and failure recovery. Lifecycle
tests cover stale/equal/fresh timestamps, HMA modes 1-4 and invalid modes, owned
adapter upgrades, preserved config/disable/remove flags, repeat upgrades, corrupt
checksums and foreign installations. These passing tests do not demonstrate that
this kernel can perform NoMount redirection.

The four HMA failures were `adb_enabled_selected`, `adb_enabled_bundleQuery`,
`development_settings_enabled_selected`, and
`development_settings_enabled_bundleQuery`: real value "1", expected "0".
Integer/string/direct/key-URI cases passed. Wireless ADB was already zero, which
limits what its passing results prove. Original global settings were unchanged,
and the temporary probe scope was removed. No custom HMA hook patch was shipped.
Mounts/overlays cannot intercept SettingsProvider Binder responses.

An unexpected reboot occurred during testing. Temporary sux root was restored;
subsequent root/bridge regressions passed with SELinux Enforcing. Final boot ID:
`bbcfcb95-02e6-4867-b931-8a6e30b9b556`. Final runtime verification reports:

- ROOT=1; Zygisk Next and Vector loaded/running, both desired on.
- HMA desired/loaded/running=1, mode=1; no pending runtime restart.
- NoMount desired/loaded/running=0, API unavailable, disable flags present.
- Vector privacy hook mask=0.
- All three deployed NoMount adapters and the archive hash marker match the APK.
- Android user 0 remains RUNNING_LOCKED. UI launch testing cannot finish until
  the owner unlocks once; HMA isolation did not change that lock-state diagnosis.

Final evidence: `build/evidence/final/runtime-status.txt`, `runtime-checks.txt`,
`adapter-integrity.json`, and `restore.txt`. The HMA task-discovery Gradle run was
successful but was not a custom HMA APK/module build. No complete concealment or
flawless kernel compatibility claim is made.

## 2026-11-04: final Duck retest and installed 0.8.1

This supersedes the 0.8.0 snapshot above. Owner user is unlocked. Patched HMA
passed 81/81 real-device assertions and the supplied v93 backup with 891 scopes
is imported and verified. IQOOSu 0.8.1 is installed, with sticky root status and
15-second retries only when status is missing.

Vector wrapper cleanup is deployed across existing mount namespaces and in the
runtime controller. Its 10 simulated namespace assertions passed, including
stacked mounts, unrelated mounts, shared namespaces, process exit and failure
handling. Fresh NoMount adapter and compatibility tests passed 65/65 and 45/45;
their kernel/lifecycle operations are mocked or sandboxed. Property overlay ABI
fixtures passed 32/32, but the live masking canary failed 6/11; it stays disabled.
The corrected native probe was installed and confirms remaining property and
netlink exposure. APK build/signature/alignment and installation passed.

Post-install Duck scan: **4 danger, 4 warning, 20 ready, 0 pending**. Ready is
completion count, not 20 clear results. The 20 sections contain 7 clear and
5 informational results in addition to the failures. NoMount still returns
loader EPERM and its API is unavailable. Root, HMA config and framework/runtime
PIDs were preserved through this final pass, with no framework restart.

See [DUCK-RETEST.md](DUCK-RETEST.md) for every detector, test scope and blocker;
the post-install report is `build/evidence/duck/report-final.txt`.

## 2026-11-05: independent UID controls and fresh Duck follow-up

- Independent full/limited package-visibility probes: three rounds each, 16 UID
  targets per round, four permission checks per target. Both outside HMA scope.
  Saved evidence passed 59/59 assertions using
  `python tests/verify_uid_visibility_evidence.py`. Six permission/package-name
  mismatches reproduce under ordinary limited package visibility.
- Root-view fixture cleanup now force-stops the test app and verifies its
  processes exit. The real-device rerun passed 170 assertions. Unscoped isolated
  fixtures had elevated Mount to Danger in an intermediate Duck scan; cleanup
  restored its Warning result. Cross-app isolated-process exposure is still a
  production limitation, not resolved by this test cleanup.
- A raw PID-string audit comparison failed; subsequent inspection showed the
  original boot and framework PIDs. The verifier now compares sorted PID lists
  and reports actual before/after values. The corrected read-only audit passed,
  including installed APK hash, sux UID 0 and all 891 HMA scopes.
- Fresh pinned NoMount load at 00:43:41 IST returned EPERM. hks-dfd log entries
  identify the loader process but do not establish the exact rejection branch.
- Final Duck scan 00:50:41 IST, exported 00:51:06: 1 Danger, 5 Warning,
  7 Info, 7 Clear; 20 Ready means completed sections. SU: No root indicators.
  Evidence: `build/evidence/duck/report-final-followup.txt`.

No production payload changes, framework restart, reboot or exploit rerun in
this follow-up. NoMount and the experimental property overlay remain disabled.
Full concealment is not achieved. See DUCK-RETEST.md for every remaining check.

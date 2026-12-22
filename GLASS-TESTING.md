# IQOOSu 0.7.0 validation

## Installed changes

- Direct wireless ADB pairing and authenticated bridge; legacy TCP recovery at boot.
- Settings: Auto root on boot switch. Disabling cancels scheduled recovery;
  pairing preserves an explicit disabled choice. Successful boot recovery posts
  one root-ready notification, tracked persistently by Android boot count.
- QWEA0 Liquid Glass Android v2.0.11 renderer only for bottom navigation.
  Other controls use flat surfaces; custom dialogs default to solid dark with no blur.
- Centered, compact buttons with 16 dp corners and 44 dp minimum height.
- SVG-derived Lucide icons, including native vector SELinux E/P shields.
  Pinned originals and importer: `vendor/ui-icons/`, `tools/import_ui_icons.py`.
- Settings → Appearance: full 0–100% background darkness, card opacity,
  button/navigation opacity and dialog opacity. Defaults: 55/78/45/100.
- Custom dialogs/notices, terminal controls, stable status space, MITM spacing,
  icon-only repair and SELinux actions, Wi-Fi current mode and edit controls.
- Removed visible module compatibility option.
- Termux grants install the su shortcut, preserve an existing executable as
  `su.iqoosu-original`, and report backup conflicts. Broker startup repairs
  previously allowed installations and verifies app identity.

## Build

- `build/IQOOSu.apk`, version 0.7.0 / code 7, installed on Vivo I2401.
- SHA-256: `25E457F9C8D9CAC3764B837A1EEDA3808159374EB5B992281CB9FE622D9FB5D3`.
- Compile, APK signature verification and zip alignment passed.
- Status codec and CA parser host tests passed on the latest source.
- Earlier BridgeWire tests passed: framing, limits, truncation, authentication,
  wrong key and replay challenge.

## Device and visual checks — 2026-11-04

- Shizuku uninstalled; no Shizuku server in the preceding validation run.
- Earlier full reboot recovered root before opening the manager.
- Actual Termux `su -c id` and interactive `su` returned UID 0; revocation denied
  access. Final intended grant: allowed.
- Root terminal returned UID 0 and `u:r:kernel:s0` on the latest build.
- Wi-Fi high-performance and low-latency changes matched actual modes 3 and 4;
  restored disabled (mode 0).
- SELinux E → P → E succeeded; restored Enforcing.
- All four transparency sliders tested at 0% and 100%, then restored to the
  lighter defaults. Preferences survived navigation across activities.
- Captured and visually inspected Home, Zygisk, Certificates, Tools, Terminal,
  Appearance, preview dialog, app details, and MITM with the keyboard open.
  Long dialog actions stack without truncation; MITM actions remain reachable.
- Earlier screenshots also cover Settings, ADB setup, Keystore, display tools
  and the terminal keyboard.

Latest screenshots: `build/evidence/nav-only-home.png`, `nav-only-dialog.png`,
and `nav-only-terminal.png`. Checked flat controls, dark dialog, centered actions
and preserved liquid navigation after installing the latest APK. No IQOOSu
crashes found in the available crash log. Source inspection confirms only the
bottom navigation constructs a LiquidGlassView.
Earlier screenshots: `build/evidence/adjustable-*.png`.

## Final reboot verification

The preceding APK with the same recovery implementation rebooted successfully; boot ID:
`43ec405d-ad08-41d0-be6a-1ecd4ef0504d`.
After the first profile unlock, the authenticated bridge test passed before
opening IQOOSu: root UID 0, Enforcing, app access ready, timeout handling and
concurrent ping. Persistent ADB port was 5555, authentication enabled, Shizuku
server absent. Actual Termux `su -c id` also returned UID 0 before manager launch;
evidence: `build/evidence/final-boot-termux.png`.
The final UI-only revision was subsequently built, installed and visually checked.

## Auto-root setting and notification verification

The latest APK was built and installed, then fully rebooted. Boot count 224,
boot ID `16570f0a-a82a-4b22-9a60-160c18e8294d`. After profile unlock, before
opening IQOOSu, the authenticated bridge test passed: UID 0, Enforcing,
app access, command timeout and concurrent ping. ADB remained authenticated
on persistent port 5555; Shizuku server was absent.

- Settings switch checked both on and off. Off removed scheduled job 7401.
  Final preference is enabled. Screenshots: `build/evidence/boot-auto-off.png`
  and `build/evidence/boot-auto-on.png`.
- No boot notice appeared on the initial package update before reboot.
- After reboot, Android recorded exactly one IQOOSu notification with ID 7402
  on channel `boot_root_ready`; pending and sent boot markers both equaled 224.
- Reinstalled the same APK and forced the resulting recovery job. The job
  completed successfully; the cleared notification was not posted again.
  The sent marker remained 224. Root bridge checks still passed afterward.
- Notification evidence: `build/evidence/boot-notice-before.json` and
  `build/evidence/boot-notice-verified.json`. The shade screenshot was taken
  after reinstall and shows the notification already cleared, not its first post.
- No IQOOSu crash found in the available crash buffer.
- Notification delivery requires Android notification permission and its
  root-ready channel to be enabled. Recovery may wait for first unlock.

## Limits observed

- Keystore and IQOO display helper execution is blocked by this firmware's
  SELinux Enforcing policy (`runcon: exec app_process: Permission denied`).
- Status hiding applies to downloaded apps in the configured profile through
  Android APIs. Native code, direct Binder calls and external detection are
  outside this coverage. FLAG_SECURE capture does not bypass DRM-protected video.
- Certificate/proxy activation was not exercised during the latest UI pass.
- Visual validation is on this physical phone; other screen sizes/font scales
  have not been exhaustively tested.
- Graph review unavailable: the supplied project has neither `.git` nor a
  `.code-review-graph` directory; source inspection used as fallback.

Pre-change backup: `build/before-glass-20261104-175913.zip`.
Never kill native timer/root-owning bridge processes during validation.

## App privacy and Vector verification

- Settings → App privacy provides independent accessibility, developer options,
  ADB, USB-debugging and global secure-window capture switches. Real services
  stay enabled. New downloaded apps are added to Vector scope automatically;
  this was verified with a newly installed independent test APK.
- A separate-UID probe exercises Settings getters, direct provider calls,
  cursors with name/value and value-only projections, both query APIs,
  accessibility manager/service lists, USB broadcasts and string/numeric
  system properties. Individual and combined switches restore original results.
- `python -X utf8 tests/device_privacy_test.py`: **264/264 checks passed** on
  the final APK after framework restart. Real shell settings, authenticated ADB
  and root UID 0 stayed intact. Test-only accessibility/wireless settings were
  restored by the harness.
- Screenshots verify secure windows block → capture → block for normal flags
  and direct window attributes. Repeating with the probe removed from Vector's
  app scope proves capture works through system-server hooks globally.
- Evidence: `build/evidence/privacy/results.json`, probe JSON reports and
  screenshot pairs in that directory. The blank probe can display above the
  keyguard; it does not unlock Android or inspect lock-screen content.
- Soft reboot now uses the existing privileged context for `ctl.restart` and
  refreshes Vector's cached module companion before restarting zygote. Verified
  a new system-server PID with both WindowState and SurfaceControl hooks loaded.
  Standalone runtime startup applies bundled SELinux policies while Enforcing.
- `/data/adb` cleanup freed **1,251,876 KiB** from old logs and eight inactive
  bridge directories, preserving the current root process, modules and backups.
  Evidence: `build/adb-cleanup-result.txt`.

### Final full-boot check pending first unlock

The final APK has been fully rebooted. Android completed startup but currently
reports user 0 as `RUNNING_LOCKED`; IQOOSu has not been opened. The test mask 6
(ADB + developer hiding) persisted, authenticated ADB remains on port 5555,
and Shizuku is absent from user 0. After unlock, still verify automatic root,
Vector/system hooks, Enforcing policy and notification delivery before launching
the manager. Then rerun the privacy probe, visually inspect App privacy, restore
the original mask 0 and uninstall `dev.iqoosu.probe`. Full-boot validation is
not yet claimed; the passing 264-check run above was after a framework restart.

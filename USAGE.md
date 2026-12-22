# IQOOSu - Detailed Usage and Implementation Notes

For the project overview, current build prerequisites, and publication caveats,
start with [README.md](README.md). This guide preserves historical feature and
device-testing notes; it is not a compatibility guarantee for other phones.

For the separate stripped-down app (timer setup, Wireless ADB, and optional
KernelSU loading only), see [IQOOSu Minimal](minimal-edition/README.md).
Build it with `python build_minimal.py`; the original app remains separate.

Local Android manager for the owner's existing `sux` root on the tested ARM64
Vivo I2401. Uses the dark lavender theme, Poppins on the component pages, a
floating icon navigation bar, and fixed-height status cards below the header.

## Use

- **Home:** root access, device/kernel details, SELinux, seccomp, and component status.
- **Zygisk:** activate/deactivate bundled Zygisk Next and Vector through sux.
- **Certificates:** import a public CA file or the public certificate from the
  existing `mitmproxy_ca` module, activate/deactivate read-only overlays, and
  configure USB/current-PC or network HTTP proxy routing.
- **Tools:** root terminal, Keystore inventory/signing, IQOO display controls,
  Wi-Fi high-performance and low-latency Enable/Disable controls.
- **Settings (gear):** SELinux mode for this boot, diagnostics, terminal, restart.
- **Power:** confirms before restarting Android's framework. Running apps close;
  the kernel is not rebooted.

## Direct wireless ADB setup (0.6.0)

IQOOSu now pairs directly with Android Wireless debugging. Shizuku is not required.
Open **Home > Root setup > gear > Pair from notification**. Grant notifications
and, on Android 17+, nearby/local network access. Enable Wireless debugging in
Developer options, select **Pair device with pairing code**, leave that dialog
open, and enter its six-digit code in IQOOSu's notification. Manual pairing ports
are available for split-screen use; the pairing and connection ports differ.

The app creates its own private RSA identity and launches a detached shell service
through ADB. App/service requests use an authenticated loopback connection with
server challenge verification. Existing root is reused and repaired. The bundled
root setup keeps its kernel checks, per-boot attempt guard and process lifetime
requirements. Root commands continue through the service when direct app access
to sux is unavailable. A failed command is never replayed on another transport.

After root is verified, recovery configures authenticated legacy ADB TCP port 5555,
saves the persistent port property and verifies the app's key against adbd.
ADB authentication stays enabled. Port 5555 is Android's network ADB listener;
only previously authorized keys can connect. The boot switch controls automatic
recovery, not the system ADB listener. Disabling Wireless/USB debugging, revoking
this app's key, or firmware clearing the port can require setup again.

The shell service retains the existing root access repair and command handling.
Android remains globally Enforcing. See [ADB-TESTING.md](ADB-TESTING.md) for
validation of this replacement.

## Status and terminal

The top status card reserves 68dp during loading, success, and failure so the
content below does not jump. Long errors open on tapping the card. The UI uses
Poppins, compact cards, and four floating navigation icons with accessible labels.

Home shows one seccomp entry using IQOOSu's measured process state. Seccomp is
per-process; Android has no single global seccomp mode. The exact
`Seccomp:` field is parsed: 0 = disabled, 1 = strict, 2 = filter enabled. Missing
or invalid values show Unavailable, not a guessed security state.

Home displays the firmware's OriginOS display version beside Android (for
example, `Android 17 · OOS 7`), cached for the current build fingerprint.

The terminal uses an immersive console with a keyboard-aware command dock,
Run/Stop button, shell shortcuts, recent-command history, and copy/clear options.
Swipe from an edge to reveal system bars, or show them from Terminal options.
Poppins labels and monospaced commands preserve the app's dark lavender theme.
Each command starts a fresh sux shell at `/data/local/tmp`; output appears on
completion with the exit status and elapsed time. History stays in memory while
the terminal is open, and the transcript is bounded. Commands time out at 120
seconds. This is not an interactive PTY: `cd` and environment changes do not
carry over to the next command. Ctrl+Enter runs from a hardware keyboard.

## USB proxy using this PC

See [USB-PROXY.md](USB-PROXY.md). From this project:

```powershell
python usb_proxy.py
```

Then enable Certificates > MITM routing > USB, port 8080. The helper starts
mitmdump on this PC and creates an ADB reverse mapping. Disable routing in the
app before stopping the helper. This is Android's HTTP proxy configuration;
apps that ignore it are not transparently redirected.

## Module ports and signing

IQOO SPCL uses the existing renderer APK and requires Vector loaded in Android.
Keep `dev.iqoo.spcl` installed. Enable Vector and restart Android before enabling
these effects. Display controls are specific to the tested I2401 firmware.
Liquid Glass and Device tuning cards have been removed from Tools; their existing
files and settings are retained.

Wi-Fi buttons run `cmd wifi force-hi-perf-mode enabled|disabled` and
`cmd wifi force-low-latency-mode enabled|disabled` through sux. Each action checks
the command's exit marker and reports errors. The card shows the last accepted
request in this activity, not a measured hardware state. Android may prioritize
one mode or ignore deprecated high-performance behavior. No mode is automatically
enabled at startup. Both enable/disable pairs were accepted on the connected I2401
with SELinux Enforcing; testing left both force requests disabled.

Keystore supports inventory and explicit signing with a selected compatible
key. The returned signature is hexadecimal. Test signer creates temporary
app-owned EC/RSA keys, verifies native and ported signatures, rejects tampered
messages, and deletes those keys. Authentication, key purpose, algorithm,
owner permissions, and hardware policy can still prevent signing with other
entries. Non-signing keys do not get a Sign button.

The compatibility screen records the 13 installed modules reviewed. KSU fixes,
alternative Zygisk runtimes, verification patches, SELinux masking, and the
WireGuard configuration have not been ported. Existing module files are retained.

## After a hard reboot

Enable **Reconnect and restore root after reboot** and verify boot recovery in
Wireless ADB settings first. After Android sends BOOT_COMPLETED, a scheduled job
reconnects to legacy TCP 5555 (with saved wireless port/discovery fallback), prepares
the bundled payloads, and starts/reuses root. Retries are bounded to ten attempts.
Allow IQOOSu autostart in the phone's battery settings. Encrypted app credentials
are available after first unlock; OEM job restrictions can delay recovery.
Root remains temporary and device/kernel-specific. The existing guard allows only
one native root attempt per kernel boot. Check Home > Root setup > Logs if it fails.

Open IQOOSu and activate the components you want. Imported public certificates
remain saved; their mounts last only for the current kernel boot. The CA
activation marker records the boot ID so an old activation is not reported as
current after a hard reboot.

## Certificate implementation

The app validates one X.509 CA per import, computes its subject hash, and saves
the public certificate under `/data/adb/iqoosu/ca/certs`. It rejects private keys,
expired imports, non-CA certificates, and files larger than 1 MiB.

The tested device's casefold-capable F2FS cannot be used directly as an OverlayFS
lower filesystem. IQOOSu stages certificates in a read-only tmpfs generation and
overlays both `/system/etc/security/cacerts` and
`/apex/com.android.conscrypt/cacerts`, preserving the existing roots. It applies
the mounts to existing process mount namespaces, including init and Zygote.
Future processes normally inherit them. No background watchdog is installed.

The app checks both paths in init and Zygote, and looks up each imported CA via
AndroidCAStore as a system certificate in its own process. Restart apps after
changing trust because they may cache certificates. Apps with their own root
store or certificate pinning can behave differently.

The existing MITM module and its routing scripts are not changed. Deactivation
removes IQOOSu's overlays. Generation mounts are retained until reboot because
other namespaces may still reference them.

## Build and verify

Requires JDK, Android SDK/build-tools 37, NDK 28.2.13676358, and the local vendor
archives already included in this workspace.

```powershell
python build.py
adb install -r build/IQOOSu.apk
python tests/test_ca_parser.py
python tests/test_status_codec.py
```

Parser tests additionally require Python `cryptography`.

Device audit with the imported test CA active:

```powershell
adb push tests/audit-ca.sh /data/local/tmp/iqoosu-audit-ca.sh
adb shell "sux -c '/system/bin/sh /data/local/tmp/iqoosu-audit-ca.sh on'"
```

Use `off` after deactivation to check absence. The absence audit assumes the
imported test CA was not already a stock root. See [TEST-RESULTS.md](TEST-RESULTS.md)
for the recorded device results.

## Bundled components

- Zygisk Next 1.5.2 (864), from the Dr-TSNG/ZygiskNext GitHub release.
- Vector 2.2 (3080), from the JingMatrix/Vector GitHub release.
- BusyBox 1.36.1.1 from topjohnwu.
- Poppins Regular and SemiBold; font license included with the assets.

Original release archive hashes are recorded in `vendor/releases.json`.
Build preparation verifies the archives' per-file SHA-256 entries. Bundled
archive/BusyBox hashes are also checked when installing the runtime payloads.
Upstream license files are under `licenses`; this is a local development build.
The three ported binaries match the owner's existing module files byte-for-byte;
their versions, origins, and SHA-256 hashes are in `vendor/ports.json`. The
existing Liquid Glass license is copied into `licenses`. No license was supplied
in the inspected IQOO SPCL or Keystore module directories; this does not establish
redistribution rights for those local components.


## Selected-app root access (0.4.0)

Open Tools > App root access, start the service, and allow an installed app.
The authenticated broker checks the connecting UID; applications are denied by
 default. In Termux use `/apex/com.android.virt/bin/su` for an interactive shell
or `/apex/com.android.virt/bin/su -c 'id'`. The app details offer a Termux shortcut.
Apps that hard-code a different su path may need configuration.

Grants persist, but start this service again after restoring root following a
reboot. APK changes/reinstalls invalidate grants. Shared-UID packages share the
grant. Revocation blocks new connections; it does not kill an existing shell.
These grants govern IQOOSu's new service, not existing sux or Shizuku access.
The service checks required live SELinux rules before attempting a policy
reload. A failed first-time policy load is reported, not treated as success.


## Appearance (0.5.0)

Settings > Appearance supports a private background photo, adjustable dark tint,
card opacity, six accent presets and a custom hex color. Dark accent colors are
brightened for readable controls. Images are normalized locally to JPEG at a
maximum 1920-pixel edge; imports over 25 MiB are rejected. Remove and Restore
defaults are available. These settings need no root.

The launcher icon uses the supplied iQ lightning artwork, sized for Android
adaptive masks with the central mark inside the safe area.


## NoMount, HMA OSS and status caching (0.8.0)

The Zygisk page now manages NoMount 2.2.0 (605 / API 22) and HMA OSS oss-173
through IQOOSu's `sux` lifecycle. NoMount includes systemless replacement rule
processing and per-UID original-view exclusions. Its bundled controls require a
working kernel driver. On the tested I2401 the loader returns `Operation not
permitted`; NoMount is installed but disabled, with API unavailable.

Activate HMA from IQOOSu, restart Android when requested, then open its manager
to configure app-list or Settings templates and scopes. HMA uses direct Zygisk
alongside Vector. The final device state has both running and Vector privacy
hooks disabled. Existing HMA configuration is preserved. HMA's native payload
and manager are the pinned official release.

For ADB/developer options, HMA's Settings templates provide partial coverage:
oss-173 still exposes the real values through four tested query forms.
Filesystem overlays cannot alter SettingsProvider Binder responses, so this
build does not provide complete mount-only debugging-status hiding.

Successful root status is cached for the manager process. Navigation and activity
recreation reuse it; missing/unavailable results retry about 15 seconds after the
previous check finishes. Concurrent readers share one check. Explicit actions
invalidate status when needed. A cached success is not continuous monitoring of
the root service, and starting a new app process requires a fresh check.

Root remains temporary. After a reboot, restore it through Root setup and unlock
the owner user once so ordinary activities and credential-encrypted app data are
available. A framework restart and a kernel reboot have different recovery needs.

See [NOMOUNT-REVIEW.md](NOMOUNT-REVIEW.md) for architecture and kernel limitations,
and [TEST-RESULTS.md](TEST-RESULTS.md) for measured coverage.


## App file overlays (0.9.6)

Zygisk > **App file overlays** opens a userspace alternative for replacing
existing configuration files inside selected apps. It uses an independent
Zygisk component and read-only mounts in private namespaces; it loads no
kernel module. Rules support app selection, file import, enable/disable,
a disposable mount probe, launch results, app reopening, and removal.

This is a limited alternative to NoMount, not a full port of its kernel
features. See [FILE-OVERLAYS-REPORT.md](FILE-OVERLAYS-REPORT.md) for supported
paths, limits, device verification and the OEM module-loading diagnosis.

<div align="center">

<img src="artwork/iqoosu-source.png" alt="IQOOSu logo" width="128" />

# IQOOSu

**Root tools, modules, and a little more control over your iQOO.**

![Version](https://img.shields.io/badge/version-0.10.4-2563eb)
![Architecture](https://img.shields.io/badge/architecture-ARM64-334155)
![Status](https://img.shields.io/badge/status-experimental-f59e0b)

[Features](#features) | [Build](#build-from-source) | [Getting started](#getting-started) | [Docs](#documentation)

</div>

IQOOSu brings root setup, Zygisk, app controls, and OriginOS tweaks into one app.
Pair over wireless ADB, manage your modules, set up file overlays, or choose which
apps show up in Origin Island without jumping between a pile of separate tools.

It's built around `sux` on compatible iQOO / Vivo devices. Testing so far is on
the I2401, so don't assume every feature works on every phone or firmware.
This isn't a bootloader unlocker or a universal root method.

## Features

### Built-in modules

The module controls live in IQOOSu, alongside root setup and runtime status.

- **Zygisk Next 1.5.2 (864)**: activate or deactivate the runtime through `sux` and check its status. Restart Android when needed, and stick to one Zygisk runtime at a time.
- **Zygisk Vector 2.2 (3080)**: manage Vector alongside Zygisk Next for hook-based features. Check runtime status after a restart to confirm it's loaded.
- **HMA OSS**: an oss-173-based build with IQOOSu query fixes, app-list filtering, Settings templates, and configurable scopes. It uses direct Zygisk integration and keeps your existing configuration. Settings coverage is still partial.
- **NoMount 2.2.0 (605 / API 22)**: systemless file-replacement rules, with per-UID exclusions for apps that need the original files. It needs a compatible kernel driver; the recorded I2401 test hit a driver-loading permission error.
- **SUSFS LKM v2.3.0-r18.9-1**: an optional loader with status, active rules, custom paths, and kernel logging controls. AVC masking appears where the kernel supports it. The included module targets Android 15 / kernel 6.6, specifically the recorded `6.6.127-android15` test kernel.

NoMount and SUSFS are separate integrations. SUSFS doesn't patch your boot image,
but it still needs a matching kernel and module-loading support. Neither is a
promise that every app will accept root or pass hardware-backed attestation.

### App file overlays

Want a replacement file to be visible to one app without changing it for
everything else? Open **Zygisk > App file overlays**.

- Pick an app, import a replacement, and point it at an existing file.
- Toggle individual rules or switch the whole setup on and off.
- Test the mount namespace before reopening the app.
- Keep replacements read-only and scoped to that app; leave the global files alone.
- Roll back the transaction if any rule fails.

This works in userspace, without NoMount's kernel driver. Targets must be regular
files under `/system/etc/`, `/system_ext/etc/`, `/product/etc/`, `/vendor/etc/`,
or `/odm/etc/`. Reopen the app after changing a rule.

### System CA overlays and proxy

The **Certificates** page lets you add a public CA without rewriting the system
partition. Stock roots stay in place, with temporary read-only overlays for
Android's system and Conscrypt certificate stores.

Import a public X.509 CA, check the mount views and system trust store, and turn
the overlay off when you're done. Private keys, expired or non-CA certificates,
and files larger than 1 MiB are rejected.

For traffic inspection, choose USB/current-PC or network HTTP proxy routing.
The `usb_proxy.py` helper runs mitmproxy on your PC and sets up ADB reverse
forwarding. Restart apps after trust changes. Certificate pinning and apps that
use their own trust store or ignore the proxy still need separate handling.

### Package Studio

**Tools > Package Studio** gives you a closer look at Android's package records,
including current and historical signing certificates.

- Inspect records and validate replacement public certificates in PEM or DER hex.
- Review edits before queuing a transaction, or discard them.
- Apply changes through a supervised Android framework restart.
- Keep backups and transaction history, queue an undo, or recover an unfinished transaction.

It checks for stopped processes and stale snapshots before applying changes,
then verifies the result after startup.

**This edits cached package records; it doesn't re-sign an APK.** Mismatched
records can break installs or updates, and interrupted changes may need manual
recovery. Read the [Package Studio guide](ports/package_studio/README.md) first.

### OriginOS and iQOO extras

Open **Tools > OriginOS apps** to connect supported apps to features already
present in your firmware.

| Feature | What you can do |
| --- | --- |
| **Game Space** | Add apps to the native game environment and use the optimizations your device offers. |
| **Origin Player** | Choose music apps for the native player. They need compatible media controls and track metadata. |
| **Origin Island** | Choose audio apps for Island media controls separately from Player. Turn on **Show on Origin island** in Player settings, play something, then leave the music app. |
| **Monster Halo** | Choose apps for rear-light music sync and the native Applied apps list. Halo has its own selection and follows the phone's effects, schedule, volume, and power-saving settings. |
| **Display enhancements** | IQOO SPCL controls for MEMC, super resolution, and app support. Needs Vector, compatible hardware/firmware, and a separate renderer component. |

Setup may restart the relevant OEM app. Return from its settings to refresh
the connection. These controls use native firmware services: they don't add
OriginOS or Halo hardware to a phone that doesn't have them. Support across
other OriginOS releases, Funtouch OS, and other ROMs hasn't been verified.

### Everyday tools

- **Wireless ADB:** pair from the notification or manual port flow. Uses the app's own authenticated bridge; no Shizuku needed.
- **Root dashboard:** see device, kernel, SELinux, and process seccomp status, plus the firmware's OriginOS version.
- **Root controls:** reuse or repair `sux`, opt into recovery after boot/unlock, and restart Android's framework when needed. Root is temporary; reboot restoration is opt-in.
- **Per-app root:** choose which apps can use `su`, with a Termux shortcut and preservation of an existing executable.
- **Root terminal:** run and stop commands, browse history, and copy or clear output. Commands have a 120-second timeout and each starts in a fresh shell, rather than an interactive terminal session.
- **Keystore tools:** inspect entries and sign text with eligible keys when the optional component is available. Key authentication and hardware restrictions still apply; private keys aren't exported.
- **Wi-Fi controls:** request high-performance or low-latency modes and view the command results. The hardware decides how to handle those requests.
- **Privacy and diagnostics:** control status visibility and screen capture, inspect diagnostics, and manage SELinux controls for the current boot.
- **Make it yours:** wallpapers, accent colors, surface tint, opacity, configurable cards, swipe navigation, and reduced motion.

Keep backups before changing package records or system behavior. Root recovery
can open authenticated ADB on TCP port `5555`; use a trusted network and turn it
off when you no longer need it.

## Build from source

The main app is `dev.iqoosu.manager`, version **0.10.4** (code **33**).
The build uses Python to call SDK, NDK, and JDK tools directly, not a top-level
Gradle project. The scripts are set up for Windows.

### What you'll need

- Python 3 and a JDK with `java`, `javac`, and `keytool` on `PATH`.
- Android SDK, with `ANDROID_HOME` pointing to it. The fallback is `$HOME/scoop/apps/android-clt/current`.
- SDK platform at `platforms/android-37.0/android.jar` and Build Tools `37.0.0`.
- Android NDK `28.2.13676358`, including the Windows x86_64 toolchain.
- `adb` to install the app and work with a device.

The manifest uses minimum SDK 28 and target SDK 37. Root and OEM features have
their own device and kernel requirements.

```powershell
git clone https://github.com/xAmarnath/IQOOSu.git
cd IQOOSu

$env:ANDROID_HOME = "C:\Android\Sdk"
python build.py
```

Change the SDK path to yours. The build can generate a local development signing
key if one is missing; keep that key out of Git. Use your own release key for
distribution, and remember that changing keys prevents an in-place app update.

The APK goes to `build/IQOOSu.apk`. Set `IQOOSU_BUILD_DIR` to use another output
directory. Optional display and keystore integrations need separate components.

### Quick checks

```powershell
python tools/check_source_encoding.py
python tests/test_status_codec.py
python tests/test_ca_parser.py
```

The parser checks need a JDK, and the CA check also needs Python's `cryptography`
package. Don't run every test or repair script blindly against your phone:
some install software, change policy, mount filesystems, or restart services.

## Getting started

1. Build and install the app on a compatible device.
2. Enable **Developer options > Wireless debugging**.
3. In IQOOSu, open **Home > Root setup > gear > Pair from notification** and follow the pairing-code dialog.
4. Check the connection and root status before running root setup.
5. Enable the modules and device features you want, checking their status as you go.

For host tools, use `ANDROID_SERIAL` to pick a device. `usb_proxy.py` also accepts
`--serial`.

## What's in the repo

```text
app/                 Android app and packaged assets
native/              Root, policy, runner, and overlay helpers
ports/               Integrated tools
vendor/              Third-party source and dependencies
tools/               Build checks and device utilities
tests/               Offline checks and test harnesses
artwork/             Project artwork
```

The ADB source and other build dependencies in `vendor/` are used by the main
app, including wireless ADB, crypto, native overlay headers, and Liquid Glass.
They're not leftover tools. Component versions and checksums live in the
vendor manifests.

## Documentation

- [Usage notes](USAGE.md)
- [ADB testing](ADB-TESTING.md)
- [USB proxy setup](USB-PROXY.md)
- [Root after reboot](SUX-AFTER-REBOOT.md)
- [File overlay details](FILE-OVERLAYS-REPORT.md)
- [Security](SECURITY.md)

## Credits and license

IQOOSu uses work from ADB, Zygisk Next, Vector, HMA OSS, NoMount, SUSFS,
Liquid Glass, and other upstream projects. Their notices and source information
are kept with the corresponding components.

IQOOSu is licensed under the [MIT License](LICENSE). Third-party components
keep their own licenses.

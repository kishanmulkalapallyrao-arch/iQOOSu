<div align="center">

<img src="artwork/iqoosu-source.png" alt="IQOOSu logo" width="128" />

# IQOOSu

**An experimental root-control workspace for compatible IQOO / Vivo devices.**

Root setup, built-in module integrations, system CA overlays, Package Studio,
and OriginOS tools in one Android app.

![Version](https://img.shields.io/badge/version-0.10.4-2563eb)
![Architecture](https://img.shields.io/badge/architecture-ARM64-334155)
![Status](https://img.shields.io/badge/status-experimental-f59e0b)

[Features](#features) | [Build](#build-from-source) | [Getting started](#getting-started) | [Documentation](#documentation) | [Security](SECURITY.md)

</div>

> **Know your device.** IQOOSu is not a universal root solution or a bootloader unlocker. The recorded test device is an IQOO/Vivo I2401 with a compatible `sux` environment. Root payloads, kernel modules, and recovery behavior depend on the exact device, firmware, and kernel. Android API compatibility alone does not establish support.

## Features

| Area | What it provides |
| --- | --- |
| Root dashboard | Device, kernel, SELinux, and process seccomp status, plus root setup controls. |
| Wireless ADB | Direct pairing from Android's Wireless debugging flow; this path does not require Shizuku. |
| Modules | Integrations for Zygisk Next, Zygisk Vector, HMA OSS, and driver-dependent NoMount functionality. |
| File overlays | App-scoped file overlays using private mount namespaces without a kernel module. |
| Root terminal | One-shot command execution with a 120-second timeout. This is not an interactive PTY; working directory and environment do not persist between commands. |
| Certificates and proxy | Public CA import, temporary read-only trust overlays, and HTTP proxy tooling. Private-key inputs are rejected. |
| Device tools | App root grants, keystore tooling, IQOO display controls, and Wi-Fi modes, subject to compatible inputs and device support. |
| Appearance | Custom wallpapers, tint, accent colors, and configurable cards. |

### Built-in modules and runtime controls

IQOOSu includes the following integrations in its own root-management workflow.
**Bundled does not mean supported on every phone:** kernel-backed features need
a matching kernel, runtime hooks need a working Zygisk environment, and OEM
features need the corresponding firmware services.

| Component | Included functionality | Requirements and limits |
| --- | --- | --- |
| **Zygisk Next** | Bundled version 1.5.2 (864), with activation, deactivation and runtime status through `sux`. | Runtime changes can require restarting Android. Do not combine competing Zygisk runtimes. |
| **Zygisk Vector** | Bundled Vector 2.2 (3080), managed alongside Zygisk Next for integrated hook-based functionality. | Installation alone does not mean hooks are loaded; check runtime status after restart. |
| **HMA OSS** | Integrated oss-173-based build with IQOOSu query fixes, app-list filtering, Settings templates and configurable scopes through its manager. Existing configuration is preserved. | Uses direct Zygisk integration; Settings coverage is partial, not universal concealment of debugging or device state. |
| **NoMount** | Bundled 2.2.0 (605 / API 22), systemless file-replacement rules and per-UID original-view exclusions. | Requires its compatible kernel driver. Recorded I2401 tests returned a module-loading permission error; installed but disabled is not operational support. |
| **SUSFS LKM** | Integrated v2.3.0-r18.9-1 loader and kernel module, status, active-rule inspection, kernel logging controls and custom path rules. | The included module targets Android 15 kernel 6.6, with provenance recording the test kernel as 6.6.127-android15. Other builds are not established as compatible. AVC masking is exposed only when its required kernel support is available. |

SUSFS is a separate optional integration, not a replacement name for NoMount.
Its loader does not patch a boot image; it still needs kernel module-loading
support and a compatible binary. Neither integration guarantees that an app
will accept a modified device or that hardware-backed attestation will pass.

### App-scoped file overlays

**Zygisk > App file overlays** provides a userspace alternative for a subset of
NoMount's file-replacement use cases, without loading a kernel module.

- Select an application, import a replacement file, and choose an existing target.
- Manage a master switch and individual rules; inspect component and launch status.
- Test a disposable mount namespace before reopening the selected app.
- Apply read-only replacements in private namespaces, leaving global files and unselected apps unchanged.
- Roll back the whole replacement transaction if any rule fails, rather than exposing a partially modified view.

Supported targets are existing regular files under `/system/etc/`,
`/system_ext/etc/`, `/product/etc/`, `/vendor/etc/`, and `/odm/etc/`.
Reopen the affected app after changing rules. This is not a general writable
system partition or a full implementation of NoMount's kernel features.
See [the overlay report](FILE-OVERLAYS-REPORT.md) for the complete scope.

### System CA overlays and proxy routing

The **Certificates** page manages public trust certificates without rewriting
the system partition:

- Import one public X.509 CA certificate at a time, including the public CA from an existing `mitmproxy_ca` setup.
- Reject private-key inputs, expired certificates, non-CA certificates and imports over 1 MiB.
- Preserve stock roots while overlaying `/system/etc/security/cacerts` and `/apex/com.android.conscrypt/cacerts` with read-only certificate generations.
- Check init/Zygote mount views and the app's Android system certificate store; deactivate IQOOSu's overlays when no longer needed.
- Configure USB/current-PC or network HTTP proxy routing. The included `usb_proxy.py` helper runs a host-side mitmproxy listener with ADB reverse forwarding.

Trust mounts are temporary, and apps may cache their trust state. Restart them
after changes. Apps using independent trust stores, ignoring Android's proxy,
or enforcing certificate pinning are not automatically intercepted. Use these
tools only on devices and traffic you are authorized to inspect.

### Package Studio

Open **Tools > Package Studio** for the integrated package-record inspector and
editor. Its bundled interface uses an allowlisted native bridge, rather than
an unrestricted remote webpage or arbitrary shell bridge.

- Inspect package records and their current or historical signing certificates.
- Validate replacement public X.509 certificates supplied as DER hex or PEM.
- Review changes before queuing one transaction; discard pending changes or queue an undo from history.
- Apply a queued edit through a supervised Android framework restart, with stopped-process checks, stale-snapshot rejection and post-start verification.
- Retain private backups and transaction history, with a recovery action for unfinished transactions.

**Editing cached signing records does not re-sign an APK or create a valid
certificate-rotation proof.** Android may reject a package or its updates if
the cached record differs from the APK. Power loss or loss of temporary root
can require manual recovery; there is no early-boot recovery service.
Read [Package Studio's guide](ports/package_studio/README.md) before applying edits.

### iQOO and OriginOS-specific integrations

The **Tools > OriginOS apps** page connects supported apps to native firmware
features. These are integrations with existing OEM components, not ports that
install OriginOS features on other Android distributions.

| Feature | Controls and behavior |
| --- | --- |
| **Game Space** | Add selected apps to the native game environment; available optimizations depend on the app and device. |
| **Origin Player** | Select music/audio apps for the native player integration. Apps must provide compatible media controls and track metadata. |
| **Origin Island** | Maintain a separate audio-app selection for Island media controls. Enable **Show on Origin island** in Player settings, start playback, then leave the music app. |
| **Monster Halo** | Select audio apps for rear-light music syncing and the native Applied apps list. Halo selections are separate from Player/Island; behavior follows native effects, scheduling, volume and power-saving rules. |
| **Display enhancements** | IQOO SPCL controls for MEMC, super resolution and app support. Requires Vector, compatible display hardware/firmware and the separately supplied renderer APK. |

Setup can restart the relevant OEM app to load its integration; return from
its native settings to refresh the connection. Halo requires a device with
the corresponding hardware and services. The home dashboard also reads the
firmware's OriginOS display version beside Android.

**Compatibility:** recorded testing is on an iQOO/Vivo I2401. There is no
verified all-device support matrix for OriginOS, Funtouch OS or other ROMs.
An Android version, OEM brand, or visible feature card alone is not proof of
support. The Android OS version and the kernel's Android build target are
different compatibility checks.

### Root access, utilities and personalization

- **Direct wireless ADB:** pair from Android's pairing notification or manual port flow, using the app's own RSA identity and authenticated local bridge. Shizuku is not required.
- **Root lifecycle:** reuse or repair existing `sux` access, inspect kernel/SELinux/process seccomp status, opt into bounded root recovery after boot/unlock, and restart Android's framework when needed.
- **Per-app root access:** manage which apps may use `su`, with support for the Termux shortcut and preservation of an existing executable.
- **Root terminal:** command history, copy/clear, run/stop controls and a 120-second command timeout. Each command uses a fresh shell; this is not an interactive PTY.
- **Keystore:** inspect key entries and explicitly sign text with eligible keys. Authentication, ownership and hardware policy still apply; this does not export private keys. The optional port's binary is excluded from this public tree.
- **Wi-Fi controls:** request high-performance or low-latency modes and report command results. An accepted request is not proof of the hardware's actual operating mode.
- **Privacy and maintenance:** app privacy controls for status visibility and secure-window capture, diagnostics and current-boot SELinux controls. Review security consequences before changing policy.
- **Appearance:** custom wallpaper, accent and surface tint, opacity controls, configurable cards, swipe navigation and reduced motion.

### Important limits

- Root is temporary. Reboot restoration is opt-in and bounded.
- An installed module is not necessarily operational. The recorded I2401 NoMount tests encountered a kernel-driver loading permission error.
- The root bridge uses authentication and an on-device RSA identity. Failed root commands are not replayed through an alternate transport.
- Recovery can enable authenticated ADB over TCP port `5555`, which is a device-wide listener. Use trusted networks and disable it when no longer needed.
- CA trust changes and HTTP proxy configuration do not bypass certificate pinning or guarantee interception of every app. Optional policy changes can reduce device isolation.
- Some integrations depend on binary inputs that are not rebuilt from this source tree. Two device-extracted components are deliberately excluded from this public repository; see [Source and licensing](#source-and-licensing).

## Main application

This repository contains the main IQOOSu app: package ID `dev.iqoosu.manager`, version `0.10.4` (code `33`). Build with `python build.py`; the output is `build/IQOOSu.apk`.

## Build from source

The build scripts invoke Android SDK, NDK, and JDK tools directly. There is no top-level Gradle build. The supplied paths and tool invocations are **Windows-oriented**.

### Prerequisites

- Python 3 and a JDK with `java`, `javac`, and `keytool` available on `PATH`.
- An Android SDK selected by `ANDROID_HOME`. The fallback location is `$HOME/scoop/apps/android-clt/current`.
- SDK platform at `platforms/android-37.0/android.jar` and Build Tools `37.0.0`.
- Android NDK `28.2.13676358`, including its Windows x86_64 toolchain, for builds using native helpers.
- `adb` for installation and device interaction; it is not needed for the offline source tests below.

The app manifest's minimum SDK is 28 and target SDK is 37. These are packaging requirements, not a promise that the root payloads work across those Android versions.

### Clone and build

```powershell
git clone https://github.com/xAmarnath/IQOOSu.git
cd IQOOSu

# Set this to your own SDK location.
$env:ANDROID_HOME = "C:\Android\Sdk"

# Create a LOCAL development key. Never commit or share the resulting file.
keytool -genkeypair -keystore local-signing.p12 -storetype PKCS12 -storepass android -keypass android -alias iqoosu -dname "CN=IQOOSu Local Development" -keyalg RSA -keysize 3072 -validity 3650

python build.py
```

`android` is a public development-signing convention, not a private credential. The generated signing key must remain local; use a separate, secure release-signing process for distribution. The build can generate its development key if missing. APKs signed with different keys cannot update the same installed package in place.

The build supports an alternate output directory through `IQOOSU_BUILD_DIR`. Its two excluded device-extracted integrations are unavailable unless you supply authorized copies at the documented paths. This repository does not claim a feature-complete, independently reproducible build.

### Offline checks

```powershell
python tools/check_source_encoding.py
python tests/test_status_codec.py
python tests/test_ca_parser.py
```

The parser checks require a JDK; the CA parser check also requires Python's `cryptography` package. Other device-oriented test and repair scripts can install software, alter policy, mount filesystems, or restart services. Do not run every script or use broad test discovery against a connected phone without reviewing what it does.

## Getting started

1. Build and install IQOOSu only on a compatible device.
2. Enable Android Developer options and **Wireless debugging**.
3. Open **Home > Root setup > gear > Pair from notification**. Grant the requested permissions and use Android's pairing-code dialog.
4. Confirm the connection and review device/root status before invoking root setup or enabling any module.
5. Enable only features your exact device supports. Keep a recovery plan and backups before modifying system behavior.

For host-side tools, select a device with `ANDROID_SERIAL` when needed. `usb_proxy.py` also accepts `--serial`. Real device serials, pairing codes, and local addresses should stay out of commits.

## Repository layout

```text
app/                 Main Android application and packaged assets
native/              Native root, policy, runner, and overlay helpers
ports/               Source for integrated tooling
vendor/              Third-party source, dependencies, and provenance
tools/               Build checks and device-side utilities
tests/               Offline checks and test harnesses
artwork/             Project artwork
```

Dependency and payload checksums are recorded in `vendor/releases.json`, `vendor/ports.json`, and `app/src/main/assets/root-setup/payloads.properties`, among other component manifests. Preserve these records when updating bundled inputs.

`vendor/` is not a disposable cache. The main build compiles `vendor/adb/libadb-src` for wireless ADB, links its cryptographic dependencies and Liquid Glass renderer, and packages pinned module payloads. Native helpers use the vendored overlay headers. HMA and NoMount source and third-party license notices are retained alongside their integrations; removing these directories wholesale would break the build or discard component source and attribution.

## Documentation

| Guide | Contents |
| --- | --- |
| [Usage and implementation notes](USAGE.md) | Detailed feature behavior and existing project notes. |
| [ADB testing](ADB-TESTING.md) | Device interaction and verification workflows. |
| [USB proxy](USB-PROXY.md) | Host proxy and public CA setup. |
| [After reboot](SUX-AFTER-REBOOT.md) | Root availability and restoration notes. |
| [File overlays](FILE-OVERLAYS-REPORT.md) | Overlay implementation and recorded findings. |
| [Security](SECURITY.md) | Credential hygiene and responsible reporting. |

Historical reports describe particular local test runs, not a support matrix or guarantees for other devices.

## Source and licensing

This is a source publication with selected bundled dependencies, not a release archive. Private signing material, local configuration, tool databases, device evidence, and build outputs are excluded.

The following local, device-extracted artifacts are **not published** because no redistribution license was supplied:

- `app/src/main/assets/ports/iqoo_spcl/renderer.apk`
- `app/src/main/assets/ports/keystore_viewer/keytool.jar`

Their provenance metadata remains in `vendor/ports.json`. Obtain any required input only from a source you are authorized to use and redistribute; do not substitute an arbitrary download.

Third-party notices and provenance are stored with the components in `vendor/`, bundled archives, and packaged asset license directories. Credit belongs to their upstream authors, including the bundled ADB, Zygisk, HMA OSS, and Liquid Glass projects; consult each component's metadata for provenance and terms. Preserve applicable notices when redistributing components.

**No first-party license has been selected for IQOOSu.** Public repository visibility does not by itself grant an open-source license. Review the applicable terms before copying, modifying, or distributing code or binaries.

<div align="center">

<img src="artwork/iqoosu-source.png" alt="IQOOSu logo" width="128" />

# IQOOSu

**An experimental root-control workspace for compatible IQOO / Vivo devices.**

Root setup, module management, a command terminal, and device tools in one Android app.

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

### Important limits

- Root is temporary. Full-edition reboot restoration is opt-in and bounded; Minimal retention reconnects only and does not automatically run root setup or load KernelSU.
- An installed module is not necessarily operational. The recorded I2401 NoMount tests encountered a kernel-driver loading permission error.
- The root bridge uses authentication and an on-device RSA identity. Failed root commands are not replayed through an alternate transport.
- Full-edition recovery can enable authenticated ADB over TCP port `5555`, which is a device-wide listener. Use trusted networks and disable it when no longer needed.
- CA trust changes and HTTP proxy configuration do not bypass certificate pinning or guarantee interception of every app. Optional policy changes can reduce device isolation.
- Some integrations depend on binary inputs that are not rebuilt from this source tree. Two device-extracted components are deliberately excluded from this public repository; see [Source and licensing](#source-and-licensing).

## Editions

| Edition | Build command | Output | Focus |
| --- | --- | --- | --- |
| Full | `python build.py` | `build/IQOOSu.apk` | Main dashboard and integrated device/root tooling. |
| Minimal | `python build_minimal.py` | `build/minimal/IQOOSu-Minimal.apk` | Focused pairing, manual root setup, optional compatible KernelSU loading, and terminal. |
| Modules | `python manager-edition/build.py` | `build/manager-edition/IQOOSu-Modules.apk` | Standalone module library without the full edition's legacy services and assets. |

The full app uses package ID `dev.iqoosu.manager` and version `0.10.4` (code `33`). Minimal uses `dev.iqoosu.minimal`. See the [Minimal guide](minimal-edition/README.md) for its separate behavior and constraints.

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

# Choose an edition.
python build_minimal.py
# python manager-edition/build.py
# python build.py
```

`android` is a public development-signing convention, not a private credential. The generated signing key must remain local; use a separate, secure release-signing process for distribution. The full build can generate its development key if missing, while the other edition builds expect an existing key. APKs signed with different keys cannot update the same installed package in place.

The full build supports an alternate output directory through `IQOOSU_BUILD_DIR`. Its two excluded device-extracted integrations are unavailable unless you supply authorized copies at the documented paths. This repository does not claim a feature-complete, independently reproducible full build.

### Offline checks

```powershell
python tools/check_source_encoding.py
python -m unittest discover -s tests -p "test_minimal*.py" -v
```

Other device-oriented test and repair scripts can install software, alter policy, mount filesystems, or restart services. Do not run every script or use broad test discovery against a connected phone without reviewing what it does.

## Getting started

1. Build and install the edition appropriate for your device and intended use.
2. Enable Android Developer options and **Wireless debugging**.
3. In the full app, open **Home > Root setup > gear > Pair from notification**. Grant the requested permissions and use Android's pairing-code dialog.
4. Confirm the connection and review device/root status before invoking root setup or enabling any module.
5. Enable only features your exact device supports. Keep a recovery plan and backups before modifying system behavior.

For host-side tools, select a device with `ANDROID_SERIAL` when needed. `usb_proxy.py` also accepts `--serial`. Real device serials, pairing codes, and local addresses should stay out of commits.

## Repository layout

```text
app/                 Main Android application and packaged assets
native/              Native root, policy, runner, and overlay helpers
minimal-edition/     Focused standalone edition
manager-edition/     Standalone module-library edition
ports/               Source for integrated tooling
vendor/              Third-party source, dependencies, and provenance
licenses/            Third-party license texts
tools/               Build checks and device-side utilities
tests/               Offline checks and test harnesses
artwork/             Project artwork
```

Dependency and payload checksums are recorded in `vendor/releases.json`, `vendor/ports.json`, and `app/src/main/assets/root-setup/payloads.properties`, among other component manifests. Preserve these records when updating bundled inputs.

## Documentation

| Guide | Contents |
| --- | --- |
| [Usage and implementation notes](USAGE.md) | Detailed feature behavior and existing project notes. |
| [Minimal edition](minimal-edition/README.md) | Minimal architecture, workflow, and limitations. |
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

Third-party components retain their respective notices in `licenses/`, `vendor/`, and packaged asset license directories. Credit belongs to their upstream authors, including the bundled ADB, Zygisk, HMA OSS, and Liquid Glass projects; consult each component's metadata for provenance and terms.

**No first-party license has been selected for IQOOSu.** Public repository visibility does not by itself grant an open-source license. Review the applicable terms before copying, modifying, or distributing code or binaries.

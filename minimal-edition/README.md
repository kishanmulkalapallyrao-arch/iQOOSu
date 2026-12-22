# IQOOSu ? focused edition

A separate, stripped-down Android app with a rewritten native interface. It keeps
manual timer root setup, direct Wireless ADB pairing, and optional KernelSU kernel
module loading. It does not package the original manager UI, SUSFS, NoMount,
Zygisk, certificate tools, module managers, or boot recovery. A separate native
command terminal uses an already-active root session; it never activates root.

## Build

From the repository root:

```powershell
python build_minimal.py
python -m unittest discover -s tests -p "test_minimal*.py" -v
```

Requires Python, Java 11 or newer, Android SDK platform `android-37.0`, build-tools
`37.0.0`, and the existing vendor dependencies, payloads, and `local-signing.p12`.
Set `ANDROID_HOME` if the SDK is not at the build script's default location.
The script uses the repository's local development signing key, not a release key.

Output: `build/minimal/IQOOSu-Minimal.apk` and its `.apk.sha256` sidecar.
The build verifies source payload hashes, APK signature/alignment, and the exact
packaged asset allowlist. ARM64 only; Android 9+ installation, with Android
Wireless debugging required for the direct pairing flow.

## Setup

1. Enable Developer options and Wireless debugging on your own device.
2. Open **Config ADB**, select **Pair device**, and allow notifications and, where requested,
   local network access. Open **Pair device with pairing code** in Settings.
3. Keep that Settings dialog open. Enter its six-digit code through IQOOSu's
   notification. Pairing prepares the ADB bridge; it does not start timer.
4. If automatic discovery fails, use **Manual pairing** with Settings in split
   screen. Enter the pairing dialog's port and code. If notifications are blocked,
   enable them in app settings or use this manual flow.
5. For a later connection, choose **Connect ADB**. If needed, supply the port on
   the main Wireless debugging page. This is different from the pairing port.
6. Review status, slide **Slide to activate**, and confirm the warning. An unsupported
   kernel can only check/reuse existing root; it cannot start a new timer attempt.
7. Optionally choose **Load KernelSU** after root and app access are verified.
8. To keep ADB available after reboot, open **Config ADB > Keep ADB after reboot >
   Enable retention** while root is active. Accept the network exposure warning.
   Setup checks secure ADB, sets the persistent and runtime TCP ports to 5555,
   restarts adbd, then verifies authentication with the saved pairing identity.
   Keep USB debugging enabled. Pairing alone does not enable retention.

The home screen shows **Root Status**, with **Config ADB** only while disconnected.
The floating navigation switches between Root, ADB, KernelSU, and Terminal.
Each screen shows the ADB/root connection state; tap it to open ADB settings.
Settings offers System, Light, and Dark appearance, reduced motion, automatic
log following, and larger terminal text. Preferences survive relaunches.
The session log is collapsible, uses severity-colored lines on a dark console,
and follows new output automatically. Scroll up to pause, or use **Resume live**.
Polling runs independently of operations (750 ms while busy, 3 s while idle),
stops scheduling when the screen is not observed, and retains the last log on
disconnect. The console is bounded to 60,000 characters and can be copied.
App-owned confirmations, errors, and appearance choices use custom themed
dialogs; Android still owns system permission prompts. The inactive root control
is a slide-to-activate track; incomplete or cancelled gestures do nothing. A
completed slide opens the warning, never skips it. TalkBack and keyboard users
can open the same confirmation without dragging. Verified root has a
violet power icon without a glow and a centered label. The compact device card pairs
model with Android and kernel with SELinux, with firmware underneath. Tap a cell
to copy its full value, including visually truncated text. The details menu opens
the complete summary, including security patch, hardware, and architecture.
The fullscreen terminal uses a compact header and a pinned command editor that
stays above the keyboard. Live output follows without stealing editor focus;
multiline input and 48dp action targets remain clear of neighboring controls.
Unreadable SELinux status is shown as unavailable, never inferred. Below KernelSU,
the read-only Kernel defenses card shows `kptr_restrict`,
`dmesg_restrict`, `modules_disabled`, and SELinux values. It uses the existing
authenticated root session when root is ready and no operation is running,
with a bounded, fixed read-only command at most every ten seconds off the UI
thread. It never starts root to obtain status. App-readable values are the
fallback; cached privileged values are discarded when the root connection is lost.
Unreadable values remain **Unknown**. Vendor guards without a verified status
source are not displayed; the module flag
alone cannot prove that loading is allowed. Reading status changes no settings.
A separate SELinux control explicitly confirms Enforcing/Permissive changes,
requires idle root access, and checks both setenforce's exit status and getenforce.
Permissive reduces device security. Policy denial is reported, never bypassed;
no boot persistence is configured. Tests never change the phone's SELinux mode.
Session log export uses Android's document picker, with no storage permission.
Exports include device details and session logs, not terminal output/history or
the raw bridge status. Common addresses and credentials are masked on a
best-effort basis; review files before sharing. Terminal Copy copies raw output
only when requested, with the clipboard marked sensitive.

The Terminal tab opens a fullscreen layout with a pinned command bar, an explicit
back button, and an options menu for following, copying, and clearing output.
The floating navigation stays hidden there, and the command bar stays above the
keyboard. It streams output, supports Stop, in-memory command history,
copy/clear, Ctrl+Enter submission, and selectable colored output. Commands are
one-shot shells in /data/local/tmp: no interactive PTY, persistent cwd, or shared
environment between commands. Each command has a 120-second timeout. Stop
targets the tracked process group; deliberately detached processes may outlive
it. Transcript size is bounded to 48,000 characters, history to 20 commands.
Neither history nor output is written to disk, and neither survives process death.
The terminal requires the existing sux and bundled busybox; nothing is installed
or loaded automatically. Commands use a dedicated authenticated local ADB
connection with the saved pairing identity, rather than opening the legacy sux
socket from the app's SELinux domain. The connection closes after each command;
Stop uses the existing root bridge. No SELinux policy is relaxed and enforcing
mode is preserved. The original app's Magisk policy targets its separate app-su
daemon socket and is not required for this transport. Only run commands you trust.

The interface
supports scalable text and respects system-bar and keyboard insets.
Opening the app refreshes status and tries the saved ADB authorization once if
disconnected. Reconnect tries TCP 5555, the last connection port, then Wireless
ADB discovery. Failure never erases the saved pairing key. The app never pairs,
loads root, or loads KernelSU automatically.

Verified retention enables bounded reconnect attempts after boot/first unlock
and app upgrades. It only reconnects and prepares the bridge; it never runs timer
or loads a kernel module. OEM firmware may reset TCP properties or restrict boot
jobs; allow IQOOSu autostart or open the app after unlocking. Revoked/expired ADB
authorization still requires pairing again. Physical reboot persistence must be
verified on the target device; emulator UI tests cannot establish it.

TCP 5555 is device-wide and may be reachable from the network. Secure ADB must
remain enabled and only trusted networks should be used. **Disable retention**
requires root, sets both TCP properties to -1 and restarts adbd, affecting other
ADB clients too. Wireless pairing credentials remain stored.

## Compatibility and safety

The existing timer backend is reused unchanged apart from the staged package
namespace. Its supported kernel prefixes are:

```text
6.6.127-android15-8-ga8e7fdfdc746
6.6.127-android15-8-g94150e51ff28
6.6.127-android15-8-g9219fdbf541a
6.12.58-android16-6-g09eda8c8505a
6.6.127-android15-8-g24b70dd1cb81
```

The app uses the existing compiled `timer` payload; it does not rebuild `timer.c`.
Each timer attempt requires an explicit action. The backend preserves timer
processes required by the existing root setup. Do not kill them to retry.
KernelSU loads only the bundled `android15-6.6` module through `ksud insmod`,
checks its hash, and verifies its presence in `/proc/modules`. The KMI check is
not a guarantee that every matching device can safely load the module. No manager,
boot image installation, or persistent root is included.

**Root setup and kernel module loading can freeze/reboot the device or cause data
loss. Save your work first.** ADB retention is opt-in; root and module loading
remain manual. This is a temporary-root tool for compatible devices you
own or administer; APK build success does not prove device compatibility.

## Isolation

The original application sources and payloads remain unchanged. The minimal app
has package `dev.iqoosu.minimal`, a separate ADB identity, and bridge port `38767`.
`build_minimal.py` copies only five shared Java sources, the AIDL interface, and
explicitly allowed assets into a separate staging directory. Its staged repair
script targets the minimal package and receives an updated checksum.

Both editions still share the underlying root payload directory
`/data/local/tmp/tempshell`, its setup lock, and `/data/adb/iqoosu` helpers.
**Do not run root setup in both editions concurrently.** Package isolation does
not isolate kernel state or the device's existing root environment.

Run only the focused test command above for offline build checks. Existing
root-level device test scripts are not part of this suite and may execute
privileged operations on a connected device.

## Emulator UI checks

The interface uses rounded cards, a violet status panel, lavender action pills,
floating navigation, native vector icons, light/dark palettes, and
48dp minimum button targets. Navigation keeps each page in memory, with short,
interruptible transitions and native pressed feedback. Page and disclosure
transitions respect disabled system animations and skip keyboard navigation.

Build the APK first, then select a dedicated Android emulator explicitly:

```powershell
python tests/run_minimal_ui.py --serial emulator-5580
python tests/check_minimal_screens.py --serial emulator-5580
```

Both runners reject physical devices by default. The first installs the app and a native
instrumentation APK, then checks navigation, input validation, and simulated
connection/root/module states without running timer or loading a module.
The second exercises visible theme switching, keyboard handling, rotation,
large text, and back navigation; screenshots and XML evidence go to a printed
temporary directory. It restores the emulator's font and rotation settings.

These checks do not establish real Wireless ADB pairing, timer success, or
KernelSU compatibility. Those require separate testing on compatible hardware.

For explicitly authorized UI-only checks on a physical phone:

```powershell
python tests/run_minimal_ui.py --serial PHONE_SERIAL --physical-ui-only
```

This opt-in disables model polling and automatic reconnection inside the test
process, skips retention preference/job mutations, and tests simulated UI states,
custom dialogs, slider gestures, theme resources, defense-value formatting, and
log following. It updates the app with `install -r`, preserves pairing data, and
does not run timer, root, or module loading. It does not capture screenshots or
change system appearance settings.

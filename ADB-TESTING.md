# Direct ADB validation

Tested on the connected Vivo/IQOO I2401, Android 17 (API 37), with IQOOSu 0.6.0.

## Results

| Check | Result |
| --- | --- |
| Clean custom build, dependency digests, APK signature and alignment | Passed |
| Shizuku runtime removal | No Shizuku API/provider/permission in app source or runtime references in DEX |
| Six-digit notification pairing | Passed using an app-generated RSA key; no computer key imported |
| Android 17 local network and notification permissions | Granted through Android's permission UI; discovery and pairing passed |
| Detached ADB shell bridge | UID 2000, parent PID 1; survived app force-stop |
| Authenticated legacy TCP | App authenticated on port 5555; persistent port 5555 and `ro.adb.secure=1` |
| Root commands | `id -u; getenforce` returned `0` and `Enforcing`; app access ready |
| Terminal | Output shown; explicit `exit 7` displayed Exit 7; Stop ended the UI wait |
| RPC timeout and concurrency | Timed-out command reported error; next command worked; ping remained responsive during another command |
| Protocol rejection | Wrong token and oversized frames rejected; host framing/challenge tests passed |
| Actual kernel reboot | Boot receiver/job launched the bridge and restored root automatically after the first unlock, before opening IQOOSu |
| Shizuku independence | Stopped the separately autostarted Shizuku server; root, timeout, and concurrent RPC checks still passed |
| Final APK update | Installed successfully; UI and authenticated root checks passed |

The reboot changed the kernel boot ID from
`cdd93f56-647e-4ef8-bc3d-deabcdedb469` to
`14a6bb4b-4f26-4d8b-9991-3bec62ff87ec`.
Job 7401 launched `dev.iqoosu.manager.bootstrap.BridgeMain`, ran the existing
native root setup, and restored app access. Its logs reported UID 0, the su daemon
ready, SELinux re-enforced, and app access repaired. Shizuku independently
autostarted on this phone during reboot; it was then stopped for the independence
check. No Shizuku uninstall or reboot with its package disabled was performed.

## Repeatable checks

Build and host protocol checks from the project directory:

```powershell
python build.py
javac -d build/host-tests app/src/main/java/dev/iqoosu/manager/bootstrap/BridgeWire.java tests/BridgeWireTest.java
java -ea -cp build/host-tests BridgeWireTest
```

With an authorized USB device and IQOOSu already paired and ready:

```powershell
python tests/device_bridge_test.py --serial YOUR_DEVICE_SERIAL
```

The device test reads the bridge credential through the authorized shell into
memory, verifies the server challenge, tests root commands, and removes its own
temporary ADB forward. It does not print credentials or change system settings.

For boot recovery, enable **Reconnect and restore root after reboot**, verify
recovery in ADB settings, return Home, then reboot. Unlock once and observe job
7401 and the bridge process without opening IQOOSu first. Run the device checks
after the root setup finishes. Do not kill the native timer/bridge processes:
the existing payload requires them to remain alive until a kernel reboot.

## Scope and limitations

- Recovery was verified after the first unlock on this firmware. Pre-unlock
  recovery and other OEM firmware were not verified.
- ADB must remain enabled and the saved key authorized. OEM autostart/battery
  restrictions, revoked pairing keys, or firmware resetting ADB can require setup
  again. Jobs use bounded retries; a native root failure retains its per-boot guard.
- TCP 5555 is Android's authenticated network listener. Turning off IQOOSu's boot
  switch disables its recovery job; it does not disable that system listener.
- Terminal Stop stops waiting/displaying a command. It does not promise to undo
  side effects or immediately terminate every child; server execution has a timeout.
- No new native root exploit logic was introduced; existing device/kernel
  compatibility checks still apply.

Final APK SHA-256:
`e8384cae093828f0e6446e7dd808dbd553e94e51a4aab50cedb577991e43cf61`

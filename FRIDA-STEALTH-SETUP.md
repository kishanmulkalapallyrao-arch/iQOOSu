# Frida on the I2408/vivo phone, set up to stay off root/frida detection

Device: vivo I2401 (iQOO), via IQOOSu's `sux` root. Frida client on PC: frida-tools 17.26.2
(`pip show frida`). Server must match that version exactly.

## 1. Get a matching frida-server

```sh
gh release view 17.26.2 -R frida/frida --json assets --jq '.assets[].name' | grep android-arm64
gh release download 17.26.2 -R frida/frida -p "frida-server-17.26.2-android-arm64.xz"
unxz frida-server-17.26.2-android-arm64.xz
```
Match the server version to whatever `pip show frida` reports on the PC - mismatches fail silently/weirdly.

## 2. Push and deploy under a non-obvious name/path (not `/data/local/tmp/frida-server`)

`/data/local/tmp/frida-server` and the default port are both literal signatures real detectors
(this one: Protectt Aegis SDK) check for by name. Deploy somewhere else, as something else:

```sh
export MSYS_NO_PATHCONV=1 ANDROID_SERIAL=YOUR_DEVICE_SERIAL
adb push frida-server-17.26.2-android-arm64 /data/local/tmp/.stg_runner
adb shell "sux -c '
. /data/adb/iqoosu/android-env.sh
cp /data/local/tmp/.stg_runner /data/adb/iqoosu/svchelper
rm -f /data/local/tmp/.stg_runner
chmod 755 /data/adb/iqoosu/svchelper
chcon u:object_r:magisk_file:s0 /data/adb/iqoosu/svchelper
/data/adb/iqoosu/runner detach /data/adb/iqoosu/logs/svchelper.log /data/adb/iqoosu/svchelper -l 127.0.0.1:41771
'"
adb forward tcp:41771 tcp:41771
```

Notes on each piece, because each one mattered:
- **Source the env** (`. /data/adb/iqoosu/android-env.sh`): `sux` strips env vars; without
  `BOOTCLASSPATH` etc the Java bridge side of things is more likely to misbehave.
- **`chcon u:object_r:magisk_file:s0`**: a plain root-owned binary launched straight from an adb/sux
  shell inherits `u:r:shell:s0`, which isn't enough for frida to interact with zygote/other app
  processes (`connection closed` on spawn). `magisk_file` is the same label IQOOSu's own modules use
  and has the right policy already in place.
- **`runner detach`**: IQOOSu's own backgrounding tool (`/data/adb/iqoosu/runner`), keeps it alive
  past the shell session the same way zygiskd itself is launched.
- **`-l 127.0.0.1:41771`**: not `0.0.0.0`, not port `27042`/`27043` (the frida defaults). Loopback-only
  is enough since `adb forward` bridges it to the PC; the custom port avoids the
  "open default frida port 27042" / "probed 2 loopback ports" signature.
- **Path/name**: anything other than `/data/local/tmp/frida-server`. Used `/data/adb/iqoosu/svchelper`
  here - not under `/data/local/tmp` at all, and no "frida" in the name.

## 3. Clean up the helper files frida-server drops on its own

frida-server extracts `frida-helper-<hash>.dex` files into `/data/local/tmp` at runtime for its
Java-bridge support - another literal, "frida"-named artifact. After each session:
```sh
adb shell "sux -c 'rm -f /data/local/tmp/frida-helper-*.dex'"
```

## 4. Attach from Python (don't use the bare `frida` CLI - it drops into an interactive REPL
   and won't return)

```python
import frida, subprocess, time
ADB = ["adb", "-s", "YOUR_DEVICE_SERIAL"]
pkg = "in.devh.aegis"
subprocess.run(ADB + ["shell", "am", "force-stop", pkg])
subprocess.run(ADB + ["shell", "am", "start", "-n", f"{pkg}/.MainActivity"])
time.sleep(3)
pid = int(subprocess.run(ADB + ["shell", "pidof", pkg], capture_output=True, text=True).stdout.split()[0])
device = frida.get_device_manager().add_remote_device("127.0.0.1:41771")
session = device.attach(pid)
script = session.create_script("console.log('hooked, pid=' + Process.id);")
script.load()
```
Attach to an already-running process (`device.attach(pid)`), not `device.spawn([pkg])` - spawning
through frida's own zygote path hit the same SELinux-domain issue as launching the server wrong.

## 5. Caveats actually hit this session

- `adb shell`/`adb push` without `export MSYS_NO_PATHCONV=1` first gets its destination path
  mangled by git-bash into a Windows path (`C:\Program Files\Git\...`) - set that in every fresh
  shell, it does not persist between tool calls/sessions.
- Two devices connected (a physical phone + an AVD) makes plain `adb` commands ambiguous - always
  pass `-s YOUR_DEVICE_SERIAL` explicitly, don't rely on `ANDROID_SERIAL` surviving across calls.
- This device has IQOOSu's own Zygisk Next + Vector running; that's independent of frida and not
  something this setup touches.

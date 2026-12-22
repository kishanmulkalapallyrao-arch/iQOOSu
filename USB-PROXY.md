# IQOOSu: USB proxy through this PC

1. Connect the phone by USB and verify `adb devices` shows it as `device`.
2. Open PowerShell and run:

   ```powershell
   cd IQOOSu
   python usb_proxy.py
   ```

   Keep that terminal open. The helper starts the installed mitmdump on
   `127.0.0.1:8080` and forwards the phone's port 8080 to this PC.
3. Open IQOOSu > Certificates. Enable System CA if HTTPS inspection is needed.
4. Under MITM routing, tap Set up, choose USB, port 8080, and Enable.
5. When finished, disable MITM routing in IQOOSu first, then press Ctrl+C in
   PowerShell. The helper removes its forwarding and stops its own listener.

If a proxy is already listening locally, use `python usb_proxy.py --attach`.
Press Enter when finished. `--port 8081` uses a different port; enter the same
port in the app. The helper refuses to replace an existing reverse mapping.
Use `--serial DEVICE_SERIAL` to select an ADB device explicitly. Otherwise the
helper uses normal ADB selection, including `ANDROID_SERIAL` when set.

Verify that the phone's imported CA matches your PC's public certificate at
`$HOME/.mitmproxy/mitmproxy-ca-cert.pem`; compare its SHA-256 fingerprint locally.

If that PC CA changes, import the new public certificate. Do not import a
private-key file. Proxy routing does not require changing SELinux mode.

USB forwarding must be recreated after disconnect/reboot. Android's proxy
settings persist until disabled, so leaving them enabled without the PC listener
can interrupt connectivity. Disable restores the previous proxy settings and
reports conflicts if another tool changed them.

This configures Android's HTTP proxy. Apps can ignore it, use their own trust
store, or pin certificates. CA overlays cover the system and Conscrypt stores;
they do not disable certificate pinning. USB transport and settings restoration
were tested with synthetic HTTP traffic, not every application's HTTPS traffic.

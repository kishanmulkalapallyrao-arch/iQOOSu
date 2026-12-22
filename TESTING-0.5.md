# IQOOSu 0.5.0 validation

Tested on API 36 x86_64 emulator, 2026-11-03.

- APK build, signature, alignment and bundled root payload checks passed.
- APK update installs successfully.
- Imported a PNG using Android DocumentsUI; normalized private JPEG created.
- Blue preset, custom #80C0FF, invalid color validation, tint and opacity
  controls checked. Settings and background survived APK update.
- Background and accent visible in main UI; Home/Zygisk/Certificates/Tools
  navigation checked. Cancel image picker preserves image; Remove deletes it.
- Restore defaults clears appearance preferences and removes background.
- New supplied icon previewed in circular, rounded-square and square masks.

Phone disconnected. Root setup, SELinux, modules and system certificate overlays
were not rerun in this appearance release. Emulator has no sux; the app's
Needs attention state is expected.

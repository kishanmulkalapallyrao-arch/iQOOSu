# Embedded ADB dependencies

IQOOSu compiles libadb-android 3.1.1 sources from its JitPack source archive.
Artifact origins and SHA-256 digests are pinned in `dependencies.json` and checked
by `build.py`. The libadb AAR is retained for provenance, not linked into the APK.

- libadb-android: https://github.com/MuntashirAkon/libadb-android/tree/3.1.1
  (Apache-2.0 OR GPL-3.0-or-later; Apache-2.0 option used here).
- spake2-java 2.2.1: https://github.com/MuntashirAkon/spake2-java/tree/2.2.1
  (LGPL-3.0; unmodified shared native library and Java classes).
- Conscrypt 2.5.3: https://github.com/google/conscrypt/tree/2.5.3 (Apache-2.0).
- Bouncy Castle 1.81: https://github.com/bcgit/bc-java/tree/r1rv81 (MIT-style license).

License texts are in `licenses/`. The build packages them with the app.
The provided source/build workflow permits replacing and rebuilding these libraries.

Local libadb changes: bounded TCP connects and TLS reads; null-safe pairing
cleanup; no peer-identity logging; discovery lifecycle cancellation checks.
No Shizuku runtime, provider, permission, or API is linked into the app.

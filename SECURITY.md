# Security

IQOOSu is experimental software that can execute privileged commands and change device behavior. Use it only on devices you own or are authorized to administer. Device and kernel compatibility must be verified separately from Android API compatibility.

## Keep credentials local

- Never commit signing keys, ADB identities, private certificates, API tokens, passwords, pairing codes, or device backups.
- Do not publish raw device logs, screenshots, test reports, local tool databases, or machine-specific configuration without reviewing and sanitizing them.
- `local-signing.p12` and other common signing formats are ignored. The documented `android` development password is public; the generated private key is not.
- Runtime bridge identities are generated on the device. Do not copy them into source or test fixtures.
- Select devices locally through `ANDROID_SERIAL` or a supported `--serial` argument rather than hardcoding identifying values.

Ignore rules are not a secret scanner and do not protect already tracked files or files inside archives. Before publishing, review the staged diff and inspect embedded ZIP, JAR, APK, AAR, and TAR contents as well as ordinary source files.

## Operational precautions

Root setup, repair, and device test scripts may install packages, modify policy, mount filesystems, or restart services. Review scripts before running them. Keep backups and a recovery plan.

Use ADB listeners only on trusted networks, revoke unused authorizations, and disable listeners when no longer needed. An authenticated endpoint still needs careful handling when exposed beyond the device. CA overlays and proxy configuration do not bypass certificate pinning. Policy-relaxation options can weaken device isolation.

## Reporting a vulnerability

If GitHub private vulnerability reporting is enabled, use the repository's **Security > Report a vulnerability** action. Otherwise, request a private contact channel without posting sensitive details in a public issue. Never include live credentials, private keys, personal device data, or an unredacted diagnostic bundle.

If a credential is exposed, revoke or rotate it immediately. Removing a file or deleting a commit alone does not make an exposed credential safe again.

# Package Studio for IQOOSu

Adapted from the local Package Studio 1.1.1 KernelSU module. Open IQOOSu → Tools
→ Package Studio. The bundled page follows IQOOSu's theme and communicates through
an allowlisted native bridge. It cannot navigate to remote sites or run arbitrary
shell commands.

## Signing certificate editor

Open **IQOOSu → Tools → Package Studio**, select a package,
then choose **Signing**. Paste into the empty replacement box beside a current
or past signer. Accepts one X.509 certificate as DER hexadecimal text or PEM. Use **Review changes**
to validate and inspect the normalized DER, then **Queue edit**.

The XML `key` attribute is a public certificate, not a private signing key.
This changes cached Package Manager settings; it does not re-sign the APK.
Android can reject a package or its updates when its cached certificate differs
from the APK. Existing signer counts, scheme version, lineage flags, UIDs and
keyset references are preserved. Editing a historical certificate does not create
a valid cryptographic proof of rotation. Shared-UID and keyset consistency with
the APK is not established by the editor's certificate-format validation.

Shared certificate references are resolved before editing. The writer assigns
new indices and retains definitions needed by other records. Their resolved
certificates are preserved, including shared-user records. Identity IDs and
keyset references remain read-only.

## Staging and recovery

Only one transaction can be pending. Review does not queue or apply a change.
Use **Apply & restart Android** to apply a queued edit. A detached root supervisor
stops Android and verifies Package Manager and both zygotes are stopped before
writing. It starts Android, waits for the package service and verifies stored
values. No kernel module is needed for this workflow.
A stale package snapshot rejects the change. The module keeps private backups
and history in `/data/adb/package_studio/history`. Discard removes a queued edit;
Queue undo stages the old values from a completed transaction for another apply.

The supervisor restores the verified full database backup after an apply or
startup failure. It terminates the entire writer process group before recovery;
if cleanup cannot be proven, it retains the marker instead of starting another
writer. The UI offers **Restore backup** for an unfinished transaction.

This temporary-root integration has no early-boot recovery service. Power loss,
a kernel failure or loss of root can require restoring root and recovering the
backup manually. A full backup restore replaces later package-record changes.
Installing IQOOSu alone does not edit `/data/system/packages.xml`.

## Validation scope

The page's **Check** action exercises Android binary XML serialization, metadata
validation, replacement of defining and referencing certificates, PEM input,
invalid/duplicate certificate rejection, signing undo, stale referenced-certificate
checks, and preservation of the live database. It operates on in-memory copies.
These checks do not establish that Android accepts an edited certificate at boot.

`tests/device_package_studio_fixture.py` additionally exercises actual Android
file transactions on an isolated copy: apply, checksum rejection, rollback,
confirmation, undo, stale requests and boot/process guards. It never applies an
edit to the live database. `tests/test_runner.py` checks process-group cleanup on
Linux. `tests/AppIntegrationTest.java` checks the installed app, automatic status
recovery, Keystore scanning and read-only Package Studio flows.

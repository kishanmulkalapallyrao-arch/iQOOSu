# sux terminal fix and current SELinux setup

Verified on 2026-11-03 on the local I2401 test device.

## Current setup

- Android globally Enforcing.
- Root daemon and commands remain `u:r:kernel:s0`.
- The existing `kernel` domain is permissive. SELinux denials for that
  domain are logged but not enforced. This affects every process in that
  domain, not only sux. It does not disable seccomp, read-only mounts, or
  other non-SELinux restrictions.
- Previous diagnostic socket rules remain. The temporary permissive `su`
  domain experiment was removed.
- No automatic SELinux rollback watcher is running; audit rate is 5.
- These are runtime changes. Reboot removes the loaded policy changes and
  the replacement in the existing tmpfs mount. No boot installer was added.

## Terminal fix

Source copied from the local timerroot project's `poc/timer/su.c`;
the original project was not modified. Existing command/socket protocol
is preserved. The interactive relay now:

- Ends when the remote shell/PTY closes, fixing the exit hang.
- Writes client output to stdout, supporting output redirection.
- Uses raw mode locally so the remote terminal handles Ctrl-C and echo.
- Restores terminal settings on normal exit and handled termination signals.
- Returns through cleanup on relay errors and handles fork failure.

Build: `python build.py` using NDK 28.2.13676358, ARM64/API28, static,
`-O2 -Wall -Wextra -Werror`.

Deployed runtime binary: `/apex/com.android.virt/bin/sux`.
Original backup: `/data/local/tmp/iqoosu-sux/original-sux`.
Fixed binary SHA256:
`d468fb58efc92513040d06ec9ad51e560bcfd624188cb97e2eef29e55c3e4374`.

Both candidate and live-device tests passed prompt/UID0, exit, Ctrl-C,
Ctrl-D, redirected output, and termios restoration after SIGTERM.
Fresh `sux -c` also returned UID0, kernel context, Enforcing, and an output
marker. See `candidate-terminal-tests.json`, `live-terminal-tests.json`,
`deployment.json`, and `final-state.json` for evidence.

Existing limitations: command mode still does not propagate the remote
command's exit code, and this protocol does not forward window resizing.
These tests do not establish that every IQOOSu feature or client domain works.
The provider's existing client authorization was not changed.

## Policy evidence

`../../build/selinux-probe/enforcing-test/kernel-exemption-result.json`
records applying `permissive kernel` to the snapshot preceding the temporary
su-domain experiment. `interactive_kernel_exempt/` records the now-allowed
devpts accesses, which previously blocked interactive shell entry.

The superseded experimental daemons were retired after verifying they had
no live children. Original user daemons were left untouched. No reboot was
performed during this work.

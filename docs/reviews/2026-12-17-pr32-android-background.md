# Review: PR 32, Android mesh after a kill, a reboot or an update

Lead, 2026-12-17, head `a5f5b989`. **Verdict: merge.** The findings go into the next Android PR. Not device-verified.

Checked on a merge with main `008b04d9`: all Android host tests, `assembleDebug` and `checkNoKotlinRandom` pass, and so do the iOS
simulator tests of `core:database`, `core:data`, `feature:tab:chats`, `sharedLogic` and `sharedUI`. The service and
the receiver themselves have no test (Android classes); they were read.

The ten points of the lead hold: every start goes through `BitMessageApplication.start`; before the first unlock nothing
is touched; a wipe wins, also one that begins during the decision; a refused start is not repeated; `startForeground` always comes
first; the notification names nobody; `DefaultIdentityRepository` stays the only caller of `MeshRuntime.start()`.

## Findings
1. **Medium, older than this PR (read, not reproduced).** When a launch finishes an interrupted wipe, `launchApp` runs the wipe
   steps, and step 1 calls `MeshServiceHost.stopForWipe`. The launch is then `Ready` in the same process, but the host stays
   switched off: `observing` is a cancelled job, and now `stoppedForWipe` is true too. The user goes through onboarding, the
   mesh runs, and the foreground service never starts until the process ends, so Android may freeze the mesh in the background.
   Fix: arm the host again when the launch returned `Ready` after a resumed wipe. Test: resumed wipe, onboarding, service wanted.
2. **Minor.** `settings.meshOn` emits again on every write to the `setting` table (the announce sequence and the Live marks write
   there), so the collector in `DefaultIdentityRepository` calls `live.start()` and `runtime.start()` again and again. Both ignore
   it today. Add `distinctUntilChanged()` to the combined condition before `MeshRuntime.stop()` is used.

## For the device run
The list in ADR-054, and: after a wipe that was killed half-way, onboarding and then the background.

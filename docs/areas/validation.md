# validation area notes

## Decisions
- 2026-12-08 (V0): Android stats go to logcat in chunks `stats[<id>:<k>/<n>] <part>` (1000 chars each,
  `DebugTools.statsLogLines`); `dt.sh stats a` sends its own id and joins them (`report.py stats-join`). Chosen over
  an app file because the Android wiring of DebugTools lives in `app/` (not our area) and chunks need no wiring.
  iOS still writes `diagnostics.txt` in one piece.
- 2026-12-08 (V0): phases come from `report.py phases <stats>` (one phone's clock). Discovery = LinkDown ->
  the recovery link's AdvertisementSeen, 0 when that sighting is earlier than the LinkDown.

## Pitfalls
- Android cuts one log entry at about 4 KB (tag + message). Never put a growing list (Timeline) on one log line;
  a cut drops the newest entries, which are the recovery the runs measure.
- The Timeline is in time order, not record order: a link's AdvertisementSeen can sit before the LinkDown or
  even before the Mark. Find a link's steps by its `L<id>`, not by position after the drop.
- `logcat -d` still holds older stats requests: always join by the request id, never `tail -1`.
- A reinstall keeps runtime grants. A "no -g" run needs `dt.sh install a --no-grant` (revoke + clear user flags).
- Wait with `scripts/device-test/wait-for.sh` / `dt.sh await`, not fixed sleeps. `scripts/device-test/selfcheck.py`
  checks the scripts without phones; run it after every script change.

- An iPhone kill through `devicectl` lands 4-9 s after the command starts: with 100 texts at 100 ms the burst can
  be over before the kill (V1 K2). Kill the iPhone with 250 ms between texts (`INTERVAL=250 run.sh ...`).
- The iPhone often does not notice a Pixel drop (no LinkDown on its peripheral side), so `phases --from linkdown`
  on the iPhone measures nothing useful in D runs. Use the disrupted Pixel's Timeline from its Mark.
- For an iPhone-sender run, set `mark i` before the burst, or `phases` takes an older run's LinkDown.
- Ruslan may touch a phone during scripted runs (V1 B6: a back gesture crashed the Pixel app). Check logcat for
  `FATAL EXCEPTION` and a Timeline that restarts (small t0) before counting a run.
- zsh does not split `$r` in `for r in "A B C"`; run batches under `bash -c`.
- Manual steps go through `scripts/device-test/manual.sh`: it waits for trigger texts ("go1".."go5") typed in the
  iPhone's chat, so one relay to Ruslan covers all steps. Start it with nohup so it outlives the agent's turn.

- The iPhone's Timeline holds 300 entries; a long recovery fills it with Resend entries and drops the Mark (V2 D6).
  Read such a run from the Pixel's Timeline and logcat.
- `devicectl` got slower during V2 (kill 7-19 s after the command, relaunch 12-20 s, pull 1-2 min): iPhone-kill
  times from the Mark measure the harness. Report the relaunched app's own start → LinkReady as well.
- An iPhone-sender K run can kill the Pixel after the burst is done when the 20-text poll is slow (V2 K5): check
  the max latency and repeat the run.
- `run.sh` streams the Pixel logcat (BleRadio, LinkManager, BluetoothGattServer, AndroidRuntime) into
  `logcat-a.txt` for every run; the reviewers need it.

- A test that only checks that nothing happens (PR #3: `keepalivesAloneLeaveThePriorityAlone`) passes trivially
  when its feature is reverted. In a revert check it proves something only next to a positive test that fails.
- When a fix only shortens a wait, only the elapsed-time assertion catches its revert (PR #3: the result values
  and the hang-up existed before). Check that the time range has an upper bound, not only the result.
- In an isolated agent worktree the hook refuses combined commands (`git show ... | git apply -R`,
  `git diff && gradlew`, multi-line python heredocs that edit files). Run each git command alone; edit with the
  Edit tool.
- Forced D6 (`run.sh <tag> F i`, ADR-031 item 1): the Pixel's `stuck` toggle only acts while the iPhone sends
  mesh frames, is not persisted (a relaunch turns it off), and `run.sh` turns it off at the end. A run counts
  only when `report.py logs` says COUNTS: at least one "stuck reopen forced" and no "armed, but no mesh frame came
  first" BEFORE the first forced line of that arming. The idle line right after a forced loss is the neighbor's
  fresh connection (its normal HELLO comes before any mesh frame) and is part of a good run (review R6, finding 1;
  the first rule rejected every good run, and the fake test's own sequence showed it). The Pixel must be the
  peripheral; `run.sh` drops it up to 3 times to get that role, before arming.
- Connection priority: count BleRadio's own line `priority request <HIGH|BALANCED|LOW> [peer=…] call=<ok|threw>`.
  call=ok only means Blue Falcon's call returned (3.8.1 drops Android's answer), not that Android applied it; the
  interval change shows only in throughput. Never print or keep the `peer=` value (no device identifiers in our
  output); it is being removed from the line. Android's `BluetoothGatt` debug log is not captured any more.
- Match a log line with a number in it by pattern, not by today's number (the notify give-up went 8000 -> 10500 ms
  between two reviews of one PR).
- Long simulated-time tests on iosSimulatorArm64 can hit runTest's 1-minute real-time limit when the machine is
  loaded (3c4abe4: two LinkLivenessTest cases took 44-78 s and failed once at load average 12-19, passed on the
  rerun). An iOS failure that is `UncompletedCoroutinesError: After waiting for 1m` is a timing failure: rerun
  before reporting it as a regression, and report both runs.
- Release installs (`dt.sh install [a|i] --release`): the signing values come only from the shell environment
  (KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD = the local debug keystore, so it installs over the
  debug app and keeps the identity; TEAM_ID for iOS). The script refuses before building when one is missing and
  never prints them. A release build has no deep links: burst, mark, drop, stuck and stats do nothing there, so the
  release block uses typed texts (`throughput-texts.py`) and the databases only.
- Throughput (`report.py throughput <db> TPa|TPi`): one clock, the sender's. p95 is the nearest rank; over the 15
  messages of a direction it is the largest value, so one slow message sets it. A burst with any text undelivered
  gets no kB/s (n/a), not a partial rate.
- Recovery flags: SLOW>15s goes to the radio engineer even when the run passes the 30 s bar; OVER30s is an M2
  failure. REOPEN<2s marks reopens closer than ADR-031's damping window.
- Before anything goes into a tracked file (results doc, committed logs): `scrub-check.py <file>` must exit 0. It
  masks what it finds, so its own output is safe to paste. Set SCRUB_EXTRA to the phones' own names for the run.
  Our GATT profile UUIDs are allowed; commit hashes are not UUIDs and pass.
- A pattern's boundary is a test case of its own (review 2026-12-10). My first scrub regex refused any match right
  after `:` or `-`, so `device:42:...` and `uuid-<UUID>` slipped through, and the planted sample had only
  space- and `=`-prefixed forms. Plant each identifier after `:`, `-`, `=` and a space, and in lowercase.
- Measure a statistic over everything that was planned, not over what arrived: the p95 over the 14 delivered of 15
  looked better than the run. Measure each check from the start point of its scenario's pass rule (K and B: the
  Pixel's LinkDown, not its Mark), and keep the roles apart wherever the Timeline cannot tell two events apart.

- Before block D, check that both phones stay unlocked through an install. 2026-12-10 (e449c55): after the ~15 min
  debug install the iPhone launch failed with `BSErrorCodeDescription = Locked`. The Pixel's screen timeout is 60 s
  (`screen_off_timeout` 60000, `stay_on_while_plugged_in` 0), so it dozed into a PIN keyguard within a minute of
  the app start. A 100-text run takes minutes, so the Pixel needs Ruslan's "stay awake while charging" or a longer
  timeout. That is a system setting: ask Ruslan, and don't change it yourself.
- When you mask device ids in your own shell output, use the scrub-check patterns (the iOS UDID is the 8-16 form
  `XXXXXXXX-XXXXXXXXXXXXXXXX`, not an 8-4-4-4-12 UUID). Resolve the ids into shell variables at run time and never
  print `devicectl list devices` lines unmasked.
- The worktree hook refuses `source <file>` in a command that also runs other tools: run adb and devicectl
  directly, or put `source` first in a command that runs only dt.sh.

- Forced D6 (scenario F) on R7 (e449c55): the iPhone's burst must still be running when the Pixel drops. With the
  default 100 ms interval the burst ends before run.sh's poll (a pull takes ~13 s) reaches 20 texts, and the run is
  idle (V3F1). Use `INTERVAL=300` (a 30 s burst). Even then, 2 of 5 attempts were idle (V3F2, V3F3): after our
  held hang-up the iPhone sent its LINK_HELLO 77 ms later, before any mesh frame. Plan for up to 6 attempts.
- The delivery stats (hopAckLatency…) are counted since the app started, not per run. A row gives the value after
  that run; take the difference from the row before it to get the run's own figures.

- Count hang-ups from every source. The radio's own hang-ups (a stuck notification lane, a GATT server restart)
  write no LinkManager line; only the system's `BluetoothGattServer: cancelConnection()` in our process shows them.
  In V3K8, r7watch first counted 0 hang-ups and 0 stalls next to 3 "not confirmed" lines. It now counts
  cancelConnection lines and treats "notification lane stuck" as a stall.

- KEYCODE_WAKEUP turns a dark Pixel screen on but is NOT user activity: `lastUserActivityTime` (dumpsys power)
  stayed put across 8 wake keys (2026-12-10). A wake-key loop does not hold off the screen timeout; the phone's
  own timeout does. A non-wake key (Shift) does count, but it is an input event into the app under test: not in
  matrix runs (lead). Use `scripts/device-test/keepawake.sh` (wake keys only, every 10 s, one line per tick with
  the adb exit code, "!!!" lines on failure, self-restart).
- A loop that greps adb output must check the adb exit code. `grep -c` on empty output gives 0, so the old loop
  logged keyguard=0 while the Pixel was off USB (18:16). When the lock screen shows, read `logcat -b events`
  (screen_toggled, power_screen_state, wm_set_keyguard_shown): it tells a user screen-off (reason 2) from a
  timeout (3).
- The system's own GATT log lines carry half-masked addresses (four masked bytes, the last two in clear). Mask the whole `device=`
  field in any filter, not only full MAC addresses.
- manual.sh triggers ("go0".."go5") match any stored text, and the app keeps its database across a reinstall. A
  second session with `manual.sh <dist> <step>` fires every stored trigger at once (R3, then the R4 reinstall and
  the R5 reboot). For a redo, use a new trigger and tag (V3: `go3b`, R3b).
- A metal box alone did not break the link at 3 m (V3 R3: every hop ack under 1 s). Foil (3-4 layers) plus the
  box with the lid closed did. Always run a shield check without a burst first (`shieldwatch.sh`): the Pixel
  must log a GATT disconnect and stay disconnected.
- Shielding the iPhone also cuts its connection to the Mac: devicectl reports it "unavailable" and the
  stats/pull steps fail. Retry after it is back; the delivery counts need the receiver's database.
- The R5 precondition (the Pixel as the central) could not be reached: three drops each ended with the iPhone
  as the central again. manual.sh reboots anyway; check the role in `R5/stats-a-before.txt` before calling R5
  "as planned".
- A pulled SQLite copy can be torn when the app writes during the copy ("database disk image is malformed").
  The next pull is fine. Do not read a single failed poll as a missing trigger: pull again.
- Logcat `-v threadtime` puts a colon right after the tag ("D BluetoothGattServer: ..."). A grep that expects a
  space after the tag matches nothing, and the radio lines are lost (V3 S1, 23:39 to 00:14:20). Filter with tag
  specs (`BleRadio:V LinkManager:V BluetoothGattServer:D AndroidRuntime:E '*:S'`) and check the first lines.
- With wireless debugging on, `adb devices` can list the Pixel twice (USB and wireless). Pin `ANDROID_SERIAL` to the
  USB entry before any run.
- `timeout N adb logcat` ends with exit 124. That is the planned end, not a failure.
- `BluetoothGattServer` lines from Google Play services (another process) appear in the same tag. Split the
  callbacks by process ID before you count link ends for our app.
- A release Android build is not debuggable, so `run-as` cannot pull its database. The iPhone release build
  (development-signed) can still be pulled with `dt.sh pull`. Sender-side numbers for the Pixel wait for the debug
  reinstall.
- The clipboard keeps the last text after a feed ends, and an operator can paste and send it again (V3 T6: TPi3-5
  sent twice, two message ids). Tell the operator to stop after the last text, and count by tag and message id.
- Universal Clipboard check: tell the operator to delete the test text, or it is sent into the chat (V3: sent).
- `report.py throughput` expects exactly `--per-burst` texts per burst. With an extra send it prints "n/a" for the
  burst's kB/s and counts the second row as "dup". Compute that burst by hand and check message ids before calling it a duplicate.
- `dt.sh install a` (Gradle `installDebug`) stops the app and does not start it again. Run `dt.sh launch a` before
  any link check or pull that needs the link.
- A sleeping Mac stops background waits and loops without an error line. After a break, check each phone's
  installed build (`dumpsys package` flags and install time, `devicectl` apps) before you continue.

- "Done" from the person at the phones is not a result (PR #5, part 1: it had been skipped). Check every step in both
  databases, and keep what only the person saw as "reported".
- After `adb input text`, read the composer text (uiautomator, class `EditText`) before the row counts. Twice the tap
  did not focus the field and 0 packets looked like a pass.
- `uiautomator` matches: a bubble's description repeats its chips ("3 more reactions"). Tap the smallest matching node.
- `devicectl device capture screenshot` works on the iPhone: use it instead of asking for screenshots.
- A first `devicectl ... copy` after a pause can fail silently. Retry, and check that the file is there.
- `packetsOut` includes hop acks: airtime = packetsOut - hopAcksSent, and no handshake inside the window.
- One device in `adb devices` is not proof that it is the Pixel 6a: check `adb shell getprop ro.product.model` before any
  install. On 2026-12-16 the only device was an emulator with the app already on it.
- Put a validation worktree outside shared scratch names: two were removed by other agents' cleanups.

## Combined run: M9 emergency wipe (PR 13, not merged yet)
Run on the iPhone 16 Pro and the Pixel 6a after PR 13 is merged with its fixes. Every row: build commit hash.
Distance only where the radio matters (the mesh checks). Time = end of the hold to C1.
- W1 Wipe finishes in under 3 s from the end of the hold to C1. Record: time, build hash.
- W2 Kill the app during Erasing: the next launch resumes the wipe and ends at C1. Record: build hash, time from relaunch to C1.
- W3 C1 shows no trace: identity, chats, contacts, media, notifications, voice drafts, old theme. Record: build hash, what was checked.
- W4 Android: long press on the icon shows "Emergency wipe" / "Экстренное удаление", the Russian label is not cut off, the shortcut opens C11 cold and warm. Record: build hash, both labels, cold/warm.
- W5 iOS: the quick action opens C11 cold and warm, Russian title on a Russian device. Record: build hash, cold/warm, title.
- W6 Android: the mesh service notification is gone after the wipe. Record: build hash, time after the wipe.
- W7 iOS: after the in-app reset, onboarding and the mesh work without restarting the app; send one text after onboarding, the chat list holds only it. Record: build hash, distance, chat list content.
- W8 (review) Rotate the phone during the hold, let go at 2 s: no wipe. Record: build hash, result.
- W9 (review) Close from the Failed screen, relaunch: the app must not erase a new identity without a hold. Expected behaviour depends on the fix; record what happens, build hash.
- W10 (review) iOS: launch with Bluetooth not granted, wipe, onboard, grant Bluetooth: the old runtime must not write to the new database. Record: build hash, database check after the grant.
- W11 (PR 27, both phones) Wipe with "Also erase Saved messages" off, a note written just before the hold: after onboarding the
  notes are back once, with no duplicates, and nothing else is. Record: build hash, notes before/after, the switch after the wipe.
  Result:
- W12 (PR 27, both phones) W2 again with "Also erase Saved messages" off: killed halfway, the resumed wipe finishes and the
  notes come back once. Record: build hash, when the kill landed, notes before/after.
  Result:
- W13 (PR 27, both phones) A resumed wipe that fails at launch opens only C11 "Wipe did not finish", with no crash; a hold
  then finishes it and ends at C1. Blocked: needs a debug-only tool in `:core:debugtools` that forces the failure and is covered
  by the release checks; not built yet. Record: build hash, launches before the hold, result of the hold.
  Result:
- W14 (saved UI state, both phones) Open a chat, put the app in the background, come back, wipe; then a relaunch shows C1 and no
  old screen. The same after a wipe that was killed halfway and finished by the next launch. Record: build hash, what the relaunch showed.
  Result:
- W15 (known gap, iPhone) The same, but the app crashes in the foreground right after the finished wipe, before it goes to the
  background again (a debugger kill). iOS still has the saved state from before the wipe: does the next launch get it, and does it show
  an old screen? Also check whether `Library/Saved Application State` can be emptied by the app itself; the fix depends on that.
  Record: build hash, what the relaunch showed, whether the folder could be emptied.
  Result:
- M9 is not done after these checks alone: ADR-039 needs M11 (SQLCipher) and destroying the platform key before M9 counts as done.

## Combined run: big emoji with a local emoji.pack (PR 23, not merged yet)
This section goes if the pack reader is removed from PR 23. Send only in Saved messages.
- The pack is a local test file with Apple's artwork: never commit it, and **remove it before any release build**. It goes to
  `app/androidApp/src/main/assets/emoji.pack`. Source: Telegram for Android, commit
  `4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7`, `TMessagesProj/src/main/assets/emoji.pack`, 3,492,338 bytes, sha256
  `c4200fd8b0efbf2267297c084f23f8f490d03a1c55d76c87ea2f844328769652`.
- Before the install: the phone's database schema is not newer than the build's, and `unzip -v <apk> assets/emoji.pack` says `Stored`.
- E1 Android with the pack: 2 and 3 emoji alone render with the pack's images; an emoji inside a text keeps the system font.
  One emoji alone plays its Noto animation when it has one, otherwise it shows the pack's image. No `EmojiPack` warning in logcat.
  Record: build hash, screenshots.
  Result:
- E2 Android without the pack: the same messages render with the system font. Record: build hash, screenshots.
  Result:
- E3 iOS: always the system emoji (single emoji with a Noto animation play it). Record: build hash, screenshots.
  Result:

## Open items
- 2026-12-08 (V1, superseded): matrix at `6c6fee7`; K3 failed (36 s).
- 2026-12-08 (V2): matrix at `9fc76c1`; D6 failed (105 s, Pixel peripheral, cancelConnection had no effect).
  A1 check and R1-R5 wait for Ruslan via `manual.sh` (go0..go5).

# ADR-054: The Android mesh service comes back after a kill, a reboot or an update

Status: Proposed 2026-12-16 (Android background PR), for the lead's review. Host-tested only, not device-verified.

## Context
§7.3 said "Start at boot: not in v1". `MeshService` was `START_NOT_STICKY` and started only with an activity in the
foreground, so the mesh stopped for good when Android killed the process, and stayed off after a reboot until the user
opened the app. A messenger that relays for others has to keep running without being opened.

## Decision
- **Sticky.** `MeshService` returns `START_STICKY`. A restart after a kill goes to the foreground first, as every start
  must, then keeps the service only if `MeshSystemStart` says Go; otherwise it stops. If Android refuses
  `startForeground`, the service stops and nothing retries; the next time the app opens, it starts as usual.
- **Boot and update.** `MeshRestartReceiver` handles `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`. Both let Android 12+
  start a foreground service from the background; Android 15 allows `connectedDevice` from `BOOT_COMPLETED`. The app is
  not direct-boot aware, so the boot broadcast comes only after the first unlock. The receiver decides first and only
  then asks for the service, so a refusal shows no notification.
- **One decision for both** (`MeshSystemStart`), in this order: unlocked since boot; the launch is `AppStart.Ready`
  (reading it runs the launch: an unfinished wipe, the database version, the graph); no wipe in this process; Bluetooth
  permission granted; the mesh setting on; identity Ready (reading it starts the mesh); the mesh reaches `Foreground`
  within 8 s. The wipe is checked again at the end.
- **Mesh setting.** `SettingsRepository.meshOn`, on by default, stored in the `setting` table. Off holds over a restart
  and a reboot. `DefaultIdentityRepository`, the only caller of `MeshRuntime.start`, also waits for it. No switch shows
  it until `MeshRuntime.stop` exists.
- **Notification** stays as it is: "Bluetooth mesh is on" in English and Russian, no names, messages, peers or counts.
  §7.3's "· 12 in this area" is dropped.

## Not in this decision
- Background scan filter: the radio engineer's change in `core:transport` (background only).
- Battery-optimisation link and the visible mesh switch: a later PR, with `MeshRuntime.stop`.
- iOS: the lead's team.

## Known behaviour
- A sticky restart over an unfinished wipe (process killed during a wipe) shows the notification while the launch
  resumes the wipe, then stops: rule 5 (`startForeground` after every start) comes before the decision.
- After a finished wipe the process exits; if the system restarts the service, the new process has no identity and the
  service stops at once.

## To verify on a phone
Kill from the recent apps with the mesh running; `adb shell am kill`; reboot then unlock; install an update; each with
the mesh off, the permission revoked, and before onboarding. Android 12, 14 and 15 if possible.

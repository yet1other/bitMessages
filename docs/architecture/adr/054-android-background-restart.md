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

## Amendment 2026-12-25: "Work in the background" can be switched off (Ruslan)
- **In the notification** "Bluetooth mesh is on" there is one action, "Turn off in background". It needs no unlocking: it only makes this phone quieter.
- **In Settings** a switch "Work in the background", on by default, turns it off and on again. Its text says what off means: messages come
  and go only while the app is open.
- **A setting of its own**, `backgroundMesh`, in the `setting` table; no migration. `meshOn` keeps its meaning (the mesh at all) and still has no switch.
- **Off:** while the app is on screen the mesh runs as before, with the service and its notification. When the app has been out of sight for 30 s the
  mesh is stopped with `MeshRuntime.stop`: links are closed properly, so others see at once that this phone is gone, and what waits stays in the
  Outbox. Only then the service stops and its notification goes: without it Android freezes the process and the 30 s would never end. A wake lock of at most 40 s holds the processor until then: a phone that is locked and put away sleeps, and the wait would sleep with it. A picker or the camera over the app is shorter than that. When the app is opened the mesh starts again.
- **No start by the system** while it is off: `MeshSystemStart` says no after a kill, a reboot and an update.
- **On** again, in the settings: the service starts at once, since the app is on screen.
- **Android 10 and 11 with location off:** a mesh that was stopped does not start again until location is on; the app asks for it on the screen. One that runs goes on.
- **"Turn off in background" tapped while the app has been away** for more than 30 s stops the mesh and the service at once.
- An iPhone that is only the peripheral of a link cannot say goodbye: the other phone notices after up to 45 s (open, with ADR-059).
- Relaying for others stops with it.
- **Who decides:** the owner of the mesh's start (`core:data`) also stops it: the mesh runs while `meshOn` and (`backgroundMesh` or the app is on
  screen, or left it less than 30 s ago). The service follows the mesh, not the setting: it runs from the start of the mesh to `Stopped`.
- **A reply from a notification** that is still there while the mesh is stopped is stored and goes out when the app is opened.
- **Live area:** a stop of our own is not leaving an area: no line "You left the area". The history is cleared by the usual rule at the next entry.
- iOS gets the same switch with ADR-059.

Needs `MeshRuntime.stop` (branch `m8/mesh-off`) first.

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

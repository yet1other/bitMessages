# 7. Concurrency and lifecycle

## 7.1 Scopes and threads

```mermaid
flowchart TB
  app["AppScope (process): SupervisorJob"]
  rt["MeshRuntime scope: SupervisorJob, restarted per runtime mode"]
  lm["LinkManager owner (1 coroutine, Default.limitedParallelism(1))"]
  link["per-link writer + reader (2 coroutines per link)"]
  mr["MeshRouter owner"]
  sm["SessionManager owner"]
  de["DeliveryEngine owner"]
  ft["FileTransfer owner + per-transfer pump"]
  db["Database: io dispatcher, one writer connection"]
  ui["UI: Main; stores (MVIKotlin) collect repository Flows"]
  app --> rt --> lm --> link
  rt --> mr
  rt --> sm
  rt --> de
  rt --> ft
  de --> db
  ui -.Flow.-> db
```

| Rule | Detail |
|---|---|
| One owner per module | Each engine is a `StateOwner`: one coroutine, one bounded inbox, state as `StateFlow` snapshot |
| No shared mutable maps | Maps live inside the owner's state, are immutable (`persistentMapOf` style copy-on-write) and published as snapshots |
| Callbacks become events | Blue Falcon and platform callbacks call `offer(event)`; they never touch state. Inbox full → event dropped, counter, link reset if it was a link event |
| No blocking in owners | Crypto runs inline (fast); database and file I/O run as effects on `io`; results come back as events |
| Cancellation | `MeshRuntime.stop()` puts what was on its way back into the Outbox, closes the links within 2 s, zeroes the session keys and then cancels the scope of the run; a start after it, or during it, makes a new run (ADR-054); owners persist nothing on cancel because every durable change was already committed |
| Main thread | Only UI and Decompose. The template rule holds: the root component is created on the main thread |

## 7.2 Runtime modes

| Mode | Entered when | Runs | Stops |
|---|---|---|---|
| `Stopped` | no identity yet, Bluetooth mesh switched off, permission missing | UI only | everything radio |
| `Locked` | iOS protected data unavailable (before first unlock) | restoration callbacks accepted; nothing else | DB, vault, announces, acks, relaying |
| `Foreground` | app visible | all, scan/advertise per battery mode (§8.6) | — |
| `Background` | app not visible, process alive | links, relaying, receiving, acks, Outbox retries on reachability, BLE file chunks on existing links | fast transfer (Wi-Fi Aware, hotspot), media preparation, live-area sync |
| `Wiping` | wipe started | WipeService only | everything else |

## 7.3 Android

| Item | Decision | Source |
|---|---|---|
| Foreground service | `MeshService`, `foregroundServiceType="connectedDevice"`, permission `FOREGROUND_SERVICE_CONNECTED_DEVICE`; started when the runtime leaves `Stopped`, stopped when the runtime is `Stopped` again (Bluetooth mesh off, or 30 s after the app left the screen with "Work in the background" off) or by a wipe | <https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device> |
| Notification | ongoing, low importance: "Bluetooth mesh is on", nothing else (no names, messages, peers or counts); tap opens C2 | same, ADR-054 |
| Message notifications | one per chat, channel "Messages"; no text while the phone is locked unless "Text on lock screen" is on; tap opens the chat | ADR-058, ADR-057 |
| Start without an activity | sticky restart after a kill, `BOOT_COMPLETED` after the first unlock, `MY_PACKAGE_REPLACED`; each only through the launch and with permission, identity and the mesh setting (ADR-054) | <https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start> |
| Screen-off scans | always with a `ScanFilter` on the service UUID; unfiltered scans stop while the screen is off | AOSP `ScanManager` (screen-off handling), not verified in official docs |
| Scan restarts | at most 4 `startScan` per 30 s per app (AOSP limit is 5; more are silently ignored) | AOSP `GattService`/`AppScanStats` (excessive scanning), not verified in official docs |
| Permissions | API 31+: `BLUETOOTH_SCAN` (`neverForLocation`), `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`; API 29-30: `ACCESS_FINE_LOCATION`; API 33+: `NEARBY_WIFI_DEVICES` for fast transfer, `POST_NOTIFICATIONS` | <https://developer.android.com/develop/connectivity/bluetooth/bt-permissions> |
| Battery optimization | C9/C1 note "Battery optimization can stop the app in the background." (design); Settings links to the system page | design C1, C9 |
| Link to a chat | `bitmessage://chat/<id>` in an intent that names `MainActivity` (ADR-057); a release build has no intent filter for it | ADR-057 |
| GATT connection limits | central links capped by the link budget (§8.6); the chipset limit is learned per device (connect errors 133/257 lower the cap for the session) | Android `BluetoothGatt` status codes; per-chipset limits not verified |

## 7.4 iOS

| Item | Decision | Source |
|---|---|---|
| Background modes | `bluetooth-central`, `bluetooth-peripheral` | Core Bluetooth background processing guide: <https://developer.apple.com/library/archive/documentation/NetworkingInternetWeb/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html> |
| Background advertising | service UUID goes to the overflow area; only devices scanning for that UUID find it | same guide |
| Background scanning | always with the service UUID filter; duplicates are coalesced | same guide |
| State restoration | restoration identifiers on the central and the peripheral manager, made at launch ([ADR-059](adr/059-ios-background.md), draft; the app sets none yet). Blue Falcon restores the scan since 3.8.0 (#339); connections are not restored: rebuild links from scratch | ADR-003, ADR-059 |
| Launch options | do not read `launchOptions[.bluetoothCentrals]` (nil on iOS 27) | task input, not verified |
| Force-quit | iOS does not relaunch after the user force-quits; the banner "Delivery is slower when the app is not open." covers it | TN3115 (ADR-059), design C3/C9 |
| Before first unlock | runtime `Locked` (§3.8): Keychain `AfterFirstUnlock` items and class C files are unavailable | KSafe `SECURITY_MODEL.md` (default accessibility after first unlock); <https://developer.apple.com/documentation/foundation/nsfileprotectioncompleteuntilfirstuserauthentication> |
| Quick action | static `UIApplicationShortcutItems` "Emergency wipe" → C11 | design Wipe-entry board |
| Link to a chat | `openLink` from inside the app (ADR-057); a release build ignores chat links in `openUrl` | ADR-057 |
| Local notifications | one per chat, while the process runs; no push; what the lock screen shows follows the system's "Show Previews"; tap opens the chat | ADR-058, ADR-057 |

## 7.5 What happens on each lifecycle event

| Event | Effect |
|---|---|
| App start | `WipeService.resumeIfMarked()` → migration marker check → open vault and DB → runtime mode. If the resumed wipe fails again: only C11 with its retry (`AppStart.WipeUnfinished`), no graph, DB sealed, radio fenced. If the DB is from a newer build: only the "Update" screen. `LaunchComponent` (`:feature:root`) picks the screen from `AppStart`; MainActivity and `AppRoot` only render it. Saved UI state is restored only when there is a graph and this launch did not just finish a wipe; otherwise it is dropped |
| Foreground → background | power profile Background; fast transfers pause (state Paused); media preparation cancelled and restarted later |
| Background → foreground | power profile Foreground; Outbox due check; reconnect pass |
| Bluetooth off | links → Closed; runtime keeps DB; messages go to Queued; C2 "Bluetooth is off" |
| Low battery / OS power saver | power profile Saver regardless of setting (§8.6) |
| Process kill | nothing to do: all durable state is committed; on restart sessions start at None, links at scan |
| New message | the chat list changes and `MessageNotifier` shows, redraws or removes that chat's notification (ADR-058) |
| Wipe | runtime → `Wiping`, see §3.7. `MessageNotifier` stops when the erasing starts. From the hold on no UI state is saved; after the wipe only the new root's state is |

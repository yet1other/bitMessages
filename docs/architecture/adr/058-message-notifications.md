# ADR-058: Message notifications: a thin platform layer over one common notifier

Status: Proposed 2026-12-22 (notifications PR), for the lead's review. Not device-verified.

## Context
Messages arrive over Bluetooth, are decrypted on this phone and stored; nothing tells the user while the app is not on
screen. The settings page, its strings and `POST_NOTIFICATIONS` were prepared, the rest was missing. A tap has to open
the chat (ADR-057). There is no server, so there is no push: every notification is made by the app itself, while its
process runs. On Android that is always (ADR-030, ADR-054); on iOS only until the system suspends the app, before
background Bluetooth exists (ADR-059).

Ruslan asked whether a KMP library already does notifications and background work.

| Library (state on 2026-12-22) | Licence | What it brings | Why it does not fit |
|---|---|---|---|
| [Alarmee](https://github.com/tweener/alarmee) 2.7.2 | Apache-2.0 | Local and scheduled notifications; Firebase only in a separate `alarmee-push` | No conversation style, no lock screen visibility, no public version: exactly the parts a private messenger needs |
| [KMPNotifier](https://github.com/mirzemehdi/KMPNotifier) | not stated in its README | Push and local notifications | Its setup asks for Firebase and the google-services plugin; no lock screen control |
| [kmpworkmanager](https://github.com/brewkits/kmpworkmanager) 3.5.0 | Apache-2.0 | One API over WorkManager and BGTaskScheduler | Scheduled jobs, 15 minutes apart at best; its foreground services are for media, camera and data sync |
| [kmpworker](https://github.com/neuralheads/kmpworker) 0.1.0-beta06 | Apache-2.0 | The same idea, a beta | The same |

A mesh needs a radio that is on all the time, not a job that runs now and then. That is a `connectedDevice` foreground
service on Android and the CoreBluetooth background modes with state restoration on iOS. Schedulers replace neither,
and Blue Falcon already wraps the iOS part.

## Decision
- **No library for notifications or background work.** Two small presenters, `NotificationManager` and
  `UNUserNotificationCenter`, behind one common interface. The permission goes through Grant (ADR-056,
  `AppGrant.NOTIFICATION`).
- **One `MessageNotifier` in common code decides**, on the main thread, from the chat list (`ChatRepository.chats()`),
  the settings, whether the app is in front, whether text may be shown, and the emergency wipe. The presenters only draw. No
  second path from the mesh: what is in the database is what is notified, so a duplicate, a hidden message or a blocked
  sender cannot slip in.
- **When.** A chat's unread count rose, the chat is not muted, Messages is on, and the app is not in front.
  One notification per chat, replaced by the next. What was unread when the process started makes no sound.
  Unmuting a chat or switching Messages on does not announce old messages.
- **Nothing while the app is in front** (Ruslan, 2026-12-24), on any of its screens: no banner, no sound, nothing in the
  shade. The number on the chat's row says it. What came in that time is not announced later either; the next message after
  the app left notifies with the full count. A notification that is there already is only corrected, silently.
- **When it goes away.** The chat was read, muted, cleared or deleted, or Messages was switched off. If the last
  message changed without a new one (deleted by its author), the notification changes silently.
- **Archive.** The notifier has no rule of its own: a muted archived chat stays archived and silent, any other comes
  back to the list with the new message and notifies (the rule of the repository).
- **Never notify:** muted chats, Saved, Live and its reactions (ADR-046). Groups do not exist yet, and reactions in
  private chats do not raise a chat's unread count: the page hides those two switches until they do something.
- **Tap.** The notification carries `AppLink.Chat(id).url`. Android starts `MainActivity` by name, never through an
  intent filter; iOS hands it from the notification delegate to `AppRoot.openLink`. A tap that starts the app goes into
  the tree through the component factories (ADR-057).
- **In front** is, on Android, an activity on screen, also through a rotation; on iOS the app from started to stopped, so under
  Notification Center it still counts. Another app's full screen over ours (a picker on Android) does not.

### What the lock screen shows
- **"Text on lock screen" is off by default**: "Sam: New message". The name is shown, as the design says; a chat whose
  name must not be seen can be muted.
- **Android.** `VISIBILITY_PRIVATE` with a public version alone is not enough: with "show all content" in the phone's
  own settings (often the default) the lock screen shows the private version. So while the phone is locked and
  the switch is off, the notification is made without the text, and is silently remade when the phone is locked or
  unlocked. The text is then in no notification of a locked phone, whatever its settings.
- **iOS** decides itself ("Show Previews", by default only when unlocked). The notification has a category with "New
  message" as the hidden placeholder and the name kept.
- No conversation shortcuts, no picture: each would leave a copy of the chat list with the launcher.

### Reply and Mark as read (amendment 2026-12-25, order 3 B15)
An inline reply was forbidden together with the shortcuts. It needs none, so the reason does not hold for it.
- **Where.** On the notification of a private chat whose newest message is the peer's, and only while the notification shows that
  message: nobody answers or confirms what they cannot see. Android leaves both actions out while the phone is locked and "Text on lock
  screen" is off, iOS with "Show Previews: Never".
- **Both need an unlocked phone**, Mark as read too: whoever holds the phone could otherwise send the peer a read receipt. iOS
  `authenticationRequired`; Android `setAuthenticationRequired` from API 31, and on every version the receiver does nothing while the phone is
  locked.
- **Up to the message shown** (`LastMessage.key`), never "all": what came meanwhile stays unread. The receipt follows the user's setting.
  Older messages of the same chat are read with it, also those of a burst that no notification showed: opening the chat does the same.
- **Reply** is an ordinary text without a quote, then the chat is read up to the same message. It is never cut. One that is too long or was not
  stored goes to the chat's draft, after what is there, and the notification says "Not sent" and opens the chat.
- The system gets no suggestions of replies to make, and the sent text is not put into the notification again.
- During a wipe, or for a chat that is gone or blocked, an action does nothing and stores nothing.
- **Accepted:** an app that the user gave access to notifications (a watch, a car, an automation tool) can use both actions while the phone is
  unlocked, as with every messenger. It could read the notification before too.

### Emergency wipe
- Delivered and pending notifications are already cleared by `PlatformWipe.clearSystemTraces()` (architecture §7.5). New: the
  notifier stops for good when the erasing starts and checks again right before posting, so a message decrypted a moment
  earlier cannot appear after the wipe.
- **Out of our reach.** Android's [notification
  history](https://source.android.com/docs/core/display/notification-history) keeps notifications for 24 hours where the
  user switched it on, and no app can clear it. A watch or a car may have a copy. iOS kept deleted notifications in its
  own log until [iOS 26.4.2 and
  18.7.8](https://www.malwarebytes.com/blog/news/2026/04/apple-fixes-ios-bug-that-kept-deleted-notifications-including-chat-previews)
  (CVE-2026-28950); on older versions the text may survive a wipe. Android notifications are marked local only, so they
  are not bridged to a watch.

### Settings and permission
- `NotificationSettingsRepository`: two rows in the existing `setting` table, no migration. Messages on, text off.
- The permission is asked once in onboarding, after Bluetooth is granted, and its answer blocks nothing. Phones that
  finished onboarding earlier ask from the Notifications page, which shows a row while notifications are not allowed; a
  refusal leads to the system settings.

## Consequences
- No new dependency; Firebase and Google services stay out.
- The channel "Messages" is separate from "Bluetooth mesh": sound and importance are the user's, in the system settings.
- iOS notifies only while the app still runs in the background. Real delivery comes with ADR-059, with no change here.

## Alternatives
- *Notify from the mesh, where a message is decrypted:* it would have to repeat mute, archive, Live and "already read".
- *Never put the text into an iOS notification:* safest against system copies, but the phone's owner loses what every
  messenger shows on an unlocked phone. Open for Ruslan: it is one line in the iOS presenter.

## To verify on a phone
App open on each tab and in a chat (nothing), then left (still nothing), then a new message; swiped away; muted; archived with and without mute; the phone
locked, with the switch on and off and the phone's own setting at "show all"; lock with a notification shown; a second
message in the same chat; two chats; Reply and Mark as read, locked, unlocked and after the process was killed; a tap from a cold start; reading in the app removes it; permission refused, then
allowed in the system settings; the wipe with notifications shown.

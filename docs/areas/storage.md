# storage area notes

Older notes on schemas 6 to 8 are in `app.md`.

## Decisions
- 2026-12-22: Schema 9 (8.sqm, ADR-055 §6): `peer.announce_seq`, `peer.avatar_seed`, `identity.avatar_seed`; `live_message` copied once with `avatar_seed`,
  `hops` and the status NOT_SENT. `avatar_seed` is written since W2; nothing writes `hops` yet. NULL = unknown, never 0 (0 hops is a real value).
- 2026-12-22: `PeerDao` (Peer.sq; the table stays in Chat.sq) reads what the app shows of a peer. `setAnnounced` writes only over an older sequence, says
  whether it wrote, and makes no row. It does not compare the content: "only a change" (ADR-055 §7.1) is the writer's part.
- 2026-12-22: `PeerMapper.kt` in core:data is the only place that converts the two `PeerId`s, resolves an avatar and makes a stored nickname
  safe to show (`Nickname.shown`). The row keeps what was received.
- 2026-12-22: core:data sees `core:transport` through `api` edges (messaging -> protocol -> mesh -> transport); it needs no edge of its own.
- 2026-12-22: `DisplayText` (was `LiveDisplayText`) is for message text only. A received name goes through `Nickname.shown`, your own announced one through
  `Nickname.announced`; `Nickname.normalize` is for typed text, as it refuses a "#" that an older build may have stored. `live_message.sender_name` is cleaned on
  the write, so a row of an older build shows its old name until it expires (1 day).
- 2026-12-22 (W3 C, ADR-055 §7): `PeerDao.setAnnounced` (a new name or avatar) and `setSeen` (the same plus `last_seen`) are written by `PeerWriter` in
  core:messaging only. Both answer `Written`, `OldSequence`, `OtherKey` or `NoRow` from one transaction. `setSeen` stores the whole announce, so the
  sequence never stands beside the name of an older one.
- 2026-12-22 (W3 C): `peer.fingerprint` (32 B) comes from the first announce or from a handshake; `noise_key` and `signing_key` only from a handshake, so
  "proven" is `noise_key IS NOT NULL`, not the fingerprint. A handshake wins: with another fingerprint it clears name, avatar and sequence. Before
  a fingerprint is known the row has no name to lend to another key with the same 8 bytes.
- 2026-12-22: `identity.avatar_seed` is NULL until you choose; the default of the key is never stored. A choice at the first launch is in the INSERT with the nickname. `MyIdentity.avatar` goes through `PeerMapper`, over
  the nickname as others see it, so your own letter is the one they draw.
- 2026-12-22 (W2, ADR-044 §8): `DefaultChatRepository` hands the Live chat to `LiveChat`, as Saved to `SavedChat`. `LiveChat` has no function for what the
  area does not do; the repository refuses it: reactions `Invalid`, deletes `Committed(0)`, typing and read marks nothing. Pin, archive and mute are held by
  `kind = 'PRIVATE'` in Chat.sq. `DefaultLiveAreaRepository` serves it.
- 2026-12-22 (W2): The author of a Live row is joined to `peer` in `liveEntries`, on the first 8 bytes and, once a handshake gave the row its 32-byte fingerprint,
  on the 16 bytes of the sender. Name and avatar come from one place: the peer row if it has an announced name, else the message row.
- 2026-12-22 (W2): `live_message.sent_at` is the sender's claim (it was the display time); `sort_key` stays min(claim, received). A new `sender_name` is NULL
  when nothing in it is visible; the code is no longer stored as a name.
- 2026-12-22 (W2): A Live reply is broadcast with `reply_to` only when it names a stored Live message. The id of a private message must not become public.
- 2026-12-22 (W2): `chat.last_activity` 0 = opened by `openPrivateChat`, no message yet: `chatSummaries` leaves it out. Every other writer of a private chat
  must give a real time. The first session (`recordPeer`) or the first message gives it one (`showOpenedChat`, `touchChat`).
- 2026-12-22 (ADR-046 §7): Your Live message that no phone took is stored as NOT_SENT. Send again goes through `LiveDao.markSent`, never through `insert`: the
  id is in `live_seen` since the first try. The mutex in `sendAgain` holds from the check to the write, so two taps send once. "Clear on leave"
  (`clearHistory`) keeps it, as it clears just when somebody comes near; the 1-day rule and the wipe remove it. Its quote keeps the id when the original is
  cleared, and Send again sends that id: it named a Live message when it was written.
- 2026-12-22 (ADR-055 §7.6): Schema 11 (10.sqm): `chat.touched`. A new way to touch a private chat must set it in the same transaction (`touchChat` does it for
  every message). `PeerRetention` sweeps next to `LiveRetention.sweep`: `PeerDao.deleteUntouched` finds and deletes in one transaction and asks
  `Peer.staysForGood()` for each row, so a verified peer, a contact and a blocked one stay as soon as the mapper fills those fields (M5). A session or a message
  marks its peer as seen first, so whichever comes first, the row is there afterwards. A chat that is only tapped needs `ChatRepository.markOpened`
  from the screen.
- 2026-12-22 (ADR-055 §7.6): Its migration leaves old empty chats untouched and stores no date (a wrong clock would end their 30 days early): `stranger_sweep_wait` in
  `setting` makes `PeerRetention` count 31 changes of the day before its first deletion. A new database has no such row.
- 2026-12-23 (ADR-055 §7.6): `stranger_sweep_last` is the time of the last sweep. The first sweep deletes nobody, so a test of the sweep needs one before
  it. More than 2 days between two sweeps, forward or back, is a jump and starts the wait of 31 counted days again: a test that sets the clock a month
  ahead sweeps every 6 h up to then.
- 2026-12-23 (ADR-007): On iOS `openNativeDatabase` marks the folder `Application Support/databases` as excluded from backups before it opens the driver,
  every time. Keep new storage files in that folder, or mark their own folder. A wipe removes files, never this folder.
- 2026-12-23 (ADR-052 amendment 1): Schema 12 (11.sqm): `saved_voice`, a voice note in Saved whole in one row. Only Saved.sq may name the table (a test
  reads the .sq files). `savedMessages` gives length and waveform; the audio is read by itself (`voiceData`), as the list runs again after every write.
- 2026-12-23 (ADR-052 amendment 1, rule 8): Every file the voice notes write into the drafts folder goes through `DraftWrites`. The wipe's stop
  (`AudioGate.shutDown`) closes it and waits for a write that is running, so a decode or a join that ends later leaves no file behind the wipe. A new writer
  of voice files must take the graph's `DraftWrites`; an instance of its own is not stopped (`NativeAudioGraphTest`).
- 2026-12-23 (R3): `outbox.expires_at` is applied to texts and voice notes (`MessageDao.expireOwn`), not to events. FAILED leaves only through `sendAgain`, which
  opens the EXPIRED entries again, so an ack that comes after the expiry must not make them DONE. A voice note's payloads are made again from `media_message` and
  `media_part`. Whoever closes or opens entries of stored messages tells delivery inside `DefaultMessaging.outboxLock`.
- 2026-12-23 (R3): Send again on a failed voice note reopens all its entries, also the acked ones: the receiver may have dropped the parts since. A broken note is
  opened only by its first message (`insertIncomingMedia`), never by a part: a part cannot say which try it is from, and one of the old try would complete the
  sender's acks. A part that is not stored is not acked (`PartResult.acked`; a deleted note is the exception), and breaking a note drops the acks still owed for it.
  Opening it writes `received_at` (the 72 h count from it), not `sort_key` or `unread`.
- 2026-12-23: A failed message goes again only while `canSendAgain` holds (30 days from its own `sent_at`), decided inside the `sendAgain` transaction; a waiting
  one at any age. `deleted_message` keeps ids for 40 days (`DELETED_KEPT_MS`), longer than the last try can take, because a purged id brings a deleted message back.
  A rule that removes rows of `deleted_message` earlier breaks this. The sweep of unused peers leaves them.
- 2026-12-23: No scope of the app has an exception handler, so an exception that leaves a `launch` ends the app, and one that leaves a collector or a worker ends
  it for good. Jobs of the core call the database through `core/database/failure` (`databaseCall`, `databaseCallUntilDone`, `readAgain`, `UntilStored`), which
  logs the operation and the code only. Keep only the DAO call inside, so that a mistake elsewhere stays visible.
  For a new write ask: does somebody send it again? If yes, do not ack it. If no (an ack, a read mark, a proven peer), put it in an `UntilStored`, with the
  time of the event. Two writes that wait in different `UntilStored` land in any order: the SQL must give the same result either way (`keepLaterRead`).
  Its key is a thing there are few of (a peer, a setting), and what waits is merged under it: a key a peer can vary (a list of ids) grows for as long as the disk is full.
- 2026-12-24: A repository function a caller waits for has its body in `stored { }` (`core/data/storage`): what `isDatabaseRefusal()` calls a refusal leaves as
  `NotStoredException`, anything else as it is. It is one transaction, or nothing of it may be stored when it throws (so `markReadUpTo` moves the read mark and the unread count together).
  A flow for screens ends in `.shown("...")`, which reads again after a refusal and never throws one. A repository function reads such a flow with `now()`,
  not `first()`: `first()` would wait for the database. `NotStoredTest` lists every function and flow; add a new one there.
- 2026-12-24: Collecting a flow for screens writes nothing. The one exception: `SavedMessagesRepository.summary` makes the Saved chat when there is none yet.
- 2026-12-24: A Live text is stored as NOT_SENT, then broadcast, then marked sent (`marks`, an `UntilStored`). The list hides NOT_SENT of texts in `out`. A
  process that ends before the mark leaves the text not sent; Send again takes the same id. Others drop the copy by `live_seen` (30 min), then by the row
  itself; only who has cleared the history since shows it once more.
- 2026-12-24: `SavedMessagesRepository.eraseOnWipe` emits true when its read is refused, then reads again (ADR-052, rule 1: a choice that cannot be read is erase).
- 2026-12-23: `AndroidDatabaseDriverFactory` wraps SQLDelight's driver in `AndroidTransactions`: 2.4.1 keeps a dead transaction on its thread when COMMIT, ROLLBACK
  or BEGIN throws, and every later one on that thread is then no transaction. The JDBC driver of the host tests has the same fault, the native one has not.
  Check it again before the wrapper is removed after an update of SQLDelight.
- 2026-12-24 (order 3, B4 and B7): Schema 14 (13.sqm): `chat_draft` (ChatDraft.sq), one row per chat of any kind with the draft, the place of the list, or
  both. The quote and the place name a row of one of three message tables, so there is no reference: `ChatDraftDao` gives back only an id that is still in that
  chat, and stores no other. A new table of messages must go into `drafts` and `messagesOfChatWithId`. A cleared history needs no write here. A draft sets
  `chat.touched`; a place does not. Its `drafts` query runs again after every message and place: `distinctUntilChanged` in the repository stops it there.

## Known limitations
- 2026-12-23: A voice note can, rarely, show Delivered while the recipient does not have it whole. All of this must come together: the recipient's phone broke
  the note off first (its 72 h ended before the sender's), the sender is still on its first attempt, and the ack of the first message was lost while acks of
  parts arrived. Then the first message goes again and opens the note, the parts acked before are not sent again, and the last open part completes the sender's
  acks. The packet does not say which attempt it is from; closing this needs a wire change.
- 2026-12-23 (ADR-055, step E): `chatSummaries` and `chatById` join the `peer` row, so a chat's row and header carry their `Peer` from one query, with no list
  of ids to bind. `peerOf` maps it, as everywhere. `DefaultChatRepository` passes on only a changed list or header; a new `last_seen` is a change (every
  session, and at most every 5 minutes for a peer near). When M5 stores verified, favorite and blocked, both queries need them too.

## Pitfalls
- 2026-12-22: Only the newest schema works with today's DAOs. An older migration's test that reads through a DAO first migrates to `schema.version`.
- 2026-12-22: SQLDelight queries run again after any write to their tables, also one that changed no row. Every session writes `peer` and `chat`, so a peer
  flow needs `distinctUntilChanged` on the domain type; generated rows with a BLOB never compare equal.
- 2026-12-22: SQLite before 3.32 (Android 10 and 11) binds at most 999 values. `limit_variable_number` in the JDBC properties gives a host test the same limit.
- 2026-12-22: The newest migration's test compares the end of the chain with a fresh install; move that part along with each new schema
  (now `EditedTextMigrationTest`). Hand-made old files (`MessageDaoTest`, `NativeMigrationTest`) need every table a later migration alters.
- 2026-12-22: SavedToKeep takes its upper bound from `AppDatabase.Schema.version`, so a new schema is accepted by itself. Check that its SQL still fits.
- 2026-12-23: On SQLITE_FULL SQLite rolls the transaction back by itself, and the driver's own ROLLBACK then fails. On iOS that second error is the one thrown, so
  the log says SQLITE_ERROR for a full disk inside a transaction; `isDatabaseRefusal` knows it by "no transaction is active". `PRAGMA max_page_count` gives a test the real SQLITE_FULL; run it on the connection that writes.
- 2026-12-24 (chat window): Schema 13 (12.sqm): `private_message.unread` is the only truth of what is unread; the badge counts it over a partial index, so a
  delete needs no count to lower. `chat.unread` is always 0 and stays only because DROP COLUMN needs SQLite 3.35 (Android 10 has 3.22; no window functions).
- 2026-12-24: An UPDATE that matches no row still makes SQLDelight tell every query of that table to read again. The open chat marks itself read after each
  reading of its messages, so an unguarded clear ran for ever. Ask first (`unreadUpTo`) in any write that follows a read of its own table.
- 2026-12-24: A READ covers every lower `sender_seq` at the peer, the screen sorts by `sort_key`: the mark is taken below the first unread number.
- 2026-12-24 (chat window): `ChatHistoryRepository` (core:data `chat/history/`). A window is two PLACES (sort_key, sender_seq, message_id), not a list: each
  change reads what stands between them again, so a late, deleted or changed message needs no case of its own, and a place holds without its
  message. The end of the chat is "no last place", so new messages come in by themselves. Sizes: `HistorySizes`.
- 2026-12-24: Private chats are read by query; Saved messages and the Live area cut the window from their whole list (`ListRows`): the screen holds a window,
  the database still reads all of them. SQLite's LIKE ignores the case of ASCII only, so a search compares in Kotlin, 500 texts at a time.
- 2026-12-24: The rowid of a table with a BLOB key is no sequence: SQLite gives the rowid of a deleted newest row to the next one, so count + max(rowid) can
  stay the same over a delete and an insert. A generated row with a BLOB column never equals another one: select `hex(...)` where a flow compares.
- 2026-12-24: The window is the only way to the messages of a chat (`ChatRepository.messages`, `entries`, `markRead` are gone). Tests that want a whole chat have
  `messagesOf` / `reactionsOf` / `readAll` (`WholeChat.kt` in database, data and messaging), over the same queries as the screen.
- 2026-12-24 (vault errors): a key store error is `Unavailable` (Locked) only when an unlock or a later try may help; any other is `Failed`, which nothing
  tries again before the next launch. KSafe 3.3.2 has no error types: `KSafeSecretStore` reads the OSStatus and the words "device is locked" out of its
  messages, so compare them on every update of KSafe (`KSafeSecretStoreTest`). On Android every Keystore fault that may pass says "device is locked".
- 2026-12-24: KSafe `get()` gives the DEFAULT, not an error, for an entry it has but cannot open (damaged, key gone). `getKeyInfo` tells it from no entry; the
  store throws then. When the key is proven gone (a new iPhone set up from a backup) KSafe removes the entry at a start, so a later launch onboards.
- 2026-12-24: Simulator: an unsigned build installed over a signed one gives OSStatus -34018 on the old keys. Uninstall between them.
- 2026-12-24 (schema 15): A text can change. What keeps something read from the texts must follow `edit_version`, also for a text that never went out (it has a
  version and no `edited_at`). `contentOf` adds the versions for the search in a chat; joined queries (quote, chat row, Outbox) follow by themselves.
- 2026-12-24 (photos): `JpegStrip` rewrites what the platform encoder wrote through the allow list, and `JpegCheck` decides alone. The check reads segments, not
  pixels: it does not see bytes a decoder skips inside a scan. At most 32 scans, because each scan of a progressive file costs a pass over all pixels.
- 2026-12-24 (photos): ImageIO calls a cut-off file complete, by URL, by data and incremental, and draws what is there. There is no status to ask; Android's
  ImageDecoder is written to refuse such a file (not yet seen on a device). Android host tests have no codec, so `AndroidPictureReader` needs a device check.
- 2026-12-24 (schema 16): A photo is a `media_message` with a row in `media_photo`; `image/jpeg` without that row is content this build does not show. SQLDelight
  refuses a CHECK in `ALTER TABLE ADD COLUMN` that names the new column, so new columns with rules get a table of their own. A copy of Saved that a wipe keeps
  must leave out every new table with content in Saved: `SavedToKeep.kt` has a query per schema.
- 2026-12-24 (photos): The Outbox entry of a photo's message (PHOTO_MESSAGE) has no payload: `outgoingForSend` builds it from the row, as a text, so a new caption
  goes with the next try. `attempts` counts a try only when the peer takes photos; without that a caption changed while the photo waits would show as edited.
- 2026-12-25 (free space): `FreeSpace` (core:media) decides whether photos and files are received. `applyPeerPart` asks it only for a NEW part of a photo: a copy
  must be acked also on a full phone. The NoSpace of a photo is no state in the database, it is worked out when the window is read. Android asks the
  data volume without a Context, because the test graphs of `sharedLogic` have none.
- 2026-12-25 (schema 17, files): The content of a file is on disk, encrypted (`FileStore`, core:media), under a random name that its row knows. The disk follows the
  rows: triggers put the name of a file whose row goes, or lets go of it, into `file_left`, and `FileCleaner` deletes it and then the name. Write the file before
  its row and delete it after. SQLDelight does not tell a query of a table that a trigger wrote when a CASCADE fired the trigger, so `filesLeft` names the parent tables.
- 2026-12-25 (files): The nonce of a stored block has 4 random bytes besides its index: a torn block is written again under the same key, and Java's
  ChaCha20-Poly1305 refuses a nonce twice. `file_key` is for the chunks on the wire, `stored_key` for the disk; a new offer changes the first only.
- 2026-12-25 (files): a block of a stored file is 8 KiB, half of the credit window: a frame has 29 bytes besides its chunk, so only 15 chunks of 1 KiB fit
  the window, and with blocks of 16 KiB the 16th, which would end the block and bring credit, could never come. Keep the block at half the window or less.
- 2026-12-25 (files): `next_chunk` is written each 16 KiB (64 times for 1 MB), since each write wakes the chat, the Chats list and the Outbox. After a crash
  the row may be behind the disk or ahead of it; what counts is what `FileStore.write` finds, and the peer is asked again from there.
- 2026-12-25 (files): the Outbox entry of an own file is `file_message.offer_event`, not the message's id, and Send again gives it a new one. A query or a
  call that goes from an Outbox id to a message must know it (`messageOfOffer`), as for the parts of a photo. It is null for a peer's file.
- 2026-12-25 (files): every `IN ?` goes in portions of `MAX_BOUND_IDS` (999, Android 10 and 11).
- 2026-12-25 (files): `FileStore.wipe` needs neither the vault nor the database: `DefaultFileStore(disk, random, wall, dispatcher).wipe()` with
  `NativeFileDisk()` or `AndroidFileDisk(context)`. While the graph lives, wipe the graph's own store: only that one stops its uses first.
- 2026-12-25 (schema 18, ADR-060): `blocked_peer` is matched by `peer_id` and has no reference to `peer`: an author of the Live area may have no row there. A
  transaction that stores something from a peer, or makes something for one, calls `refuseBlocked` and throws `PeerBlocked`: rolled back, and the
  caller owes no ack. A new kind of content must do the same, and a new query that makes a `Peer` or lists Live rows must ask the table.
- 2026-12-26 (schema 19, ADR-013): `peer.verified_at` holds for the keys of the row. `setVerified` compares the whole fingerprint, since a peer id is only 8 bytes of
  it, and refuses a blocked peer. Only `Verifier` writes it. A new query that makes a `Peer` must select `verified`, and the `keys` and `verified` flows emit after
  every write to a peer: compare before slow work (the safety number is 10 400 hashes).
- 2026-12-26 (ADR-013): a proven row keeps its first keys, also when a session proves others under the same 8 bytes (`setPeerKeys`); that session only ends `verified_at`
  (`endVerifiedOfOtherKeys`, in the transaction of `recordPeer`), and `Verifier.confirm` refuses the stored keys while the session has others.

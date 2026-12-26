# 6. Storage

Plain SQLDelight in this phase ([ADR-006](adr/006-database-encryption-deferred.md)). Secrets never go in the
database: identity keys, group epoch keys, sender chain keys, file keys and the future database key live in
`KeyVault` (KSafe secrets store, [ADR-005](adr/005-key-storage.md)).

## 6.1 Tables

| Table | Key | Main columns | Milestone |
|---|---|---|---|
| `identity` | singleton | nickname, status_text, avatar_file, avatar_seed (NULL = the default of the key, ADR-055), created_at | M1 |
| `peer` | peer_id (8 B) | fingerprint (32 B; from an announce or a handshake, only `noise_key` says proven), noise_key, signing_key, nickname, first_seen, last_seen, announce_seq, avatar_seed (ADR-055); verified_at (schema 19: null, or when this person was verified; written only when the whole fingerprint matches and they are not blocked; null again when a session proves other keys, while the row keeps its first ones, [ADR-013](adr/013-verification.md)); favorite, they_favorite, status_text and fast_paired come with their first reader (M5) | M1 |
| `chat` | chat_id | kind (PRIVATE, GROUP, LIVE, SAVED), peer_id?, group_id?, pinned, archived, muted, unread, last_activity, hidden_at (Undo), read_up_to, read_owed (ADR-035), user_wrote (1 once the user sent a message here; deletes never clear it; the known-peer rule) | M1 |
| `private_message` | message_id (16 B) | chat_id, sender (null = me, else the 8 B peer_id), sender_seq, sent_at, received_at, sort_key, body, reply_to (16 B id of the quoted message, same chat only, not a foreign key; ADR-035), status, delivered_at, read_at, hops, edited_at, edit_version, edit_event (the Outbox entry of an own edit not acked; schema 15, ADR-048) | M1 |
| `live_message` | message_id (16 B) | chat_id, sender (null = me, else the 16 B fingerprint, joined to `peer` for the name and the avatar of now, never a key of it), sender_name (the nickname when the row was written), sent_at, received_at, sort_key, kind (TEXT, SYSTEM), body, reply_to, status (SENT, RECEIVED, NOT_SENT), avatar_seed (the author's when the row was written), hops | M3 |
| `saved_message` | message_id (16 B) | chat_id, sent_at, sort_key, body, reply_to, forwarded_from (the author's label of a copy), edited_at (schema 15); never sent (ADR-052) | C16 |
| `reaction` | (message_id, reactor, emoji) | position; reactor `X''` = this phone | ADR-035 |
| `reaction_set` | (message_id, reactor) | version (last writer wins), event_id | ADR-035 |
| `live_seen` | message_id | seen_at: Live ids against replays, kept 30 min | M3 |
| `deleted_message` | (message_id, sender) | deleted_at: tombstones of deleted messages, purged after 96 h | ADR-035 |
| `chat_draft` | chat_id | what the user left in a chat: body, reply_to, written_at (the draft); place, place_offset (where the list stood). Schema 14; goes with its chat, never sent | order 3 |
| `media_photo` | message_id | width, height, blurhash, album_id, album_index, album_count of a photo that goes or comes in parts (`media_message`). Schema 16; goes with its message | ADR-049 |
| `file_message` | message_id | name, size, sha256, file_key, chunk_size, the offer (number, event id, expires_at), state (OFFERED, WANTED, COMPLETE, CANCELLED, EXPIRED, BROKEN), next_chunk, versions of our events and the peer's, stored_name and stored_key of the file on disk. Schema 17; goes with its message | ADR-049 |
| `saved_file` | message_id | name, size, stored_name, stored_key of a file in Saved messages. Schema 17 | ADR-049 |
| `file_left` | stored_name | files on disk that no row needs any more, written by triggers; deleted from the disk, then from here. Schema 17 | ADR-049 |
| `blocked_peer` | peer_id (8 B) | fingerprint (the 16 bytes that are shown), nickname (when they were blocked), since. A table of its own, because an author of the Live area may have no `peer` row. Schema 18 | [ADR-060](adr/060-block.md) |
| `saved_photo` | message_id | the same, and data: the JPEG whole (≤ 128 KiB), in Saved messages. Schema 16 | ADR-049 |
| `outbox` | outbox_id | message_id, recipient (peer or group), kind, state (PENDING, IN_FLIGHT, DONE, EXPIRED, CANCELLED; WAITING: an edit until its message is Delivered, schema 15), attempts, next_attempt_at, expires_at, last_packet_id, last_error, payload (REACTIONS and DELETE entries; message_id is then the event id) | M1 (basic), M4 |
| `outbox_member` | (outbox_id, peer_id) | state (WAITING, DELIVERED, FAILED), delivered_at | M6 |
| `pending_ack` | (message_id, to_peer, kind) | created_at | M1 |
| `received_id` | message_id | chat_id, received_at (tombstones of deleted messages) | M4 |
| `group` | group_id (16 B) | name, creator_fp, epoch, roster_sig, state, history_days | M6 |
| `group_member` | (group_id, peer_id) | roster_index, joined_epoch, removed_epoch | M6 |
| `group_cache` | message_id | group_id, epoch, ciphertext, created_at, expires_at (text only) | M6 |
| `transfer` | transfer_id | message_id, direction, peer_id, name, mime, size, sha256, chunk_size, chunks, state, bitmap, local_path, blurhash | M7 |
| `setting` | key | value (read receipts, battery mode, Outbox period, histories, auto-download, theme) | M2 |

Each kind of chat has its own message table since schema 8 ([ADR-045](adr/045-message-tables.md)); a message id is in one
of them only. Foreign keys are on in every driver: `chat.peer_id` names a `peer`, and a message its `chat`, which takes its
messages with it when it is deleted.

Runtime-only state (never in the database): links, sessions, dedup set, reachability, fragments, timers.

## 6.2 Indexes

| Index | Serves |
|---|---|
| `private_message(chat_id, sort_key)` | C3 paging |
| `live_message(chat_id, sort_key)` | C5 history |
| `saved_message(chat_id, sort_key)` | C16 paging |
| `outbox(state, next_attempt_at)` | DeliveryEngine due query |
| `outbox(recipient, state)` | "peer became reachable" retry |
| `outbox_member(peer_id, state)` | group retry when a member is seen |
| `received_id(received_at)` | retention sweep |
| `group_cache(group_id, expires_at)` | sync inventory, sweep |
| `transfer(state)` | resume on start |

## 6.3 Ordering rule

`sort_key` is set once at insert: own messages = local time; incoming = `min(sent_at, received_at)`, then
clamped to be ≥ the sort_key of the previous message from the same sender in that chat (`sender_seq`
order). Ties: `sender_seq`, then `message_id` (found in M1: a burst sent within one millisecond keeps its
order; message ids are random). A late message is inserted in place; nothing waits for a gap.

## 6.4 Retention

| Data | Rule | Setting |
|---|---|---|
| Outbox entries | Failed at `expires_at`; row kept until the user deletes or sends again | Outbox period 24 / 48 / 72 h (default 72) |
| `received_id` tombstones | Outbox period max (72 h) + 24 h | — |
| Live area | cleared on leaving the area, or after 1 day | Live area history |
| Group history | 1 / 7 / 30 days; out-of-range group history 7 days | Group history |
| `group_cache` | 72 h, text only | — |
| Previous epoch key | 72 h after the new epoch | — |
| Partial transfers | deleted 24 h after Failed / Cancelled | — |
| Peers whose private chat the user never touched, with that chat; never a verified, favorite or blocked one (ADR-055 §7.6) | deleted 30 days after last_seen | — |

One sweep job runs at start and every 6 h while running; each rule is one `DELETE … WHERE` transaction.

## 6.5 Files

`<app data>/db/app.db`, `<app data>/media/<sha256>`, `<app data>/partial/<transfer_id>`, `<app data>/avatar/`,
`<app data>/files/<random name>`.
- `files/` holds the files of the chats (ADR-049 §4), each encrypted with a key of its own that is only in its row. A readable copy, to open
  or share one, is in `open-files/` of the caches; it goes at the next start or when the app was away for 10 minutes.
- iOS: all five directories `NSFileProtectionCompleteUntilFirstUserAuthentication` and `isExcludedFromBackup`
  ([ADR-007](adr/007-ios-file-protection.md)). Android: `noBackupFilesDir` for all five, plus
  `android:allowBackup="false"` and data extraction rules that exclude everything.
- KSafe's own DataStore file is in backups on iOS (KSafe does not set the exclusion; its keys are
  `…ThisDeviceOnly`) — source: KSafe `docs/SECURITY_MODEL.md`, iOS section. Recorded as a risk.

## 6.6 Wipe order

| Step | Action | Why this order |
|---|---|---|
| 0 | write `wipe.marker` and sync the file (`F_FULLFSYNC` on Apple) and, best effort, its folder | a crash at any later step resumes the wipe on next launch, before anything else |
| 1 | stop runtime: advertising, scanning, links, FGS; clear any kept copy of Saved messages, then copy them if the user chose to keep them ([ADR-052](adr/052-saved-messages.md)) | no new writes, no new packets; the copy needs the database still open |
| 2 | `KeyVault.wipeAll()` (not the `saved-keep` store, ADR-052) | identity and group keys gone first: no impersonation, encrypted data unreadable |
| 3 | close driver, delete `app.db` first, then `-wal`, `-shm`, `-journal` | while `app.db` exists a resumed wipe can repeat step 1 |
| 4 | delete `media/`, `partial/`, `avatar/`, `files/`, caches, KSafe settings store | |
| 5 | cancel notifications; Android: remove dynamic shortcuts | |
| 6 | delete `wipe.marker`, restart to C1 | no sign of a wipe |

After encryption is on (ADR-006), step 2 also deletes the database key, so the database is unreadable even if
step 3 fails. Flash storage cannot be overwritten in place; crypto-erase is the only real guarantee.

## 6.7 Later: encryption migration (summary of ADR-006)

1. Generate a 32-byte random key, store it in KeyVault (`AfterFirstUnlockThisDeviceOnly`).
2. Write `migrate.marker`. Open the plaintext DB with the SQLCipher driver (no key).
3. `ATTACH DATABASE 'app.enc.db' AS enc KEY "x'…'"; SELECT sqlcipher_export('enc'); PRAGMA enc.user_version = <v>; DETACH`.
4. Open `app.enc.db` with the key: `PRAGMA cipher_version` non-empty, `PRAGMA integrity_check` ok, row counts equal.
5. Atomic rename `app.enc.db` → `app.db`, keep `app.plain.bak` until the next successful open, then delete it.
6. Remove the marker. Any failure before step 5: keep the plaintext DB, retry on next launch.

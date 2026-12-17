# 6. Storage

Plain SQLDelight in this phase ([ADR-006](adr/006-database-encryption-deferred.md)). Secrets never go in the
database: identity keys, group epoch keys, sender chain keys, file keys and the future database key live in
`KeyVault` (KSafe secrets store, [ADR-005](adr/005-key-storage.md)).

## 6.1 Tables

| Table | Key | Main columns | Milestone |
|---|---|---|---|
| `identity` | singleton | nickname, status_text, avatar_file, created_at | M1 |
| `peer` | peer_id (8 B) | fingerprint (16 B), noise_key, signing_key, nickname, status_text, avatar_hash, trust (UNKNOWN, VERIFIED), verified_at, favorite, they_favorite, blocked, first_seen, last_seen, fast_paired | M1 |
| `chat` | chat_id | kind (PRIVATE, GROUP, LIVE), peer_id?, group_id?, pinned, archived, muted, unread, last_activity, hidden_at (Undo), read_up_to, read_owed (ADR-035), user_wrote (1 once the user sent a message here; deletes never clear it; the known-peer rule) | M1 |
| `message` | message_id (16 B) | chat_id, sender (null = me), sender_seq, sent_at, received_at, sort_key, kind (TEXT, FILE, ALBUM, SYSTEM), body, reply_to (16 B id of the quoted message, same chat only, not a foreign key; ADR-035), status, delivered_at, read_at, transport, hops, sender_name (Live rows: the nickname when the row was written). In Live rows `sender` is the 16 B fingerprint, never joined to `peer` | M1 |
| `reaction` | (message_id, reactor, emoji) | position; reactor `X''` = this phone | ADR-035 |
| `reaction_set` | (message_id, reactor) | version (last writer wins), event_id | ADR-035 |
| `live_seen` | message_id | seen_at: Live ids against replays, kept 30 min | M3 |
| `deleted_message` | (message_id, sender) | deleted_at: tombstones of deleted messages, purged after 96 h | ADR-035 |
| `outbox` | outbox_id | message_id, recipient (peer or group), kind, state (PENDING, IN_FLIGHT, DONE, EXPIRED, CANCELLED), attempts, next_attempt_at, expires_at, last_packet_id, last_error, payload (REACTIONS and DELETE entries; message_id is then the event id) | M1 (basic), M4 |
| `outbox_member` | (outbox_id, peer_id) | state (WAITING, DELIVERED, FAILED), delivered_at | M6 |
| `pending_ack` | (message_id, to_peer, kind) | created_at | M1 |
| `received_id` | message_id | chat_id, received_at (tombstones of deleted messages) | M4 |
| `group` | group_id (16 B) | name, creator_fp, epoch, roster_sig, state, history_days | M6 |
| `group_member` | (group_id, peer_id) | roster_index, joined_epoch, removed_epoch | M6 |
| `group_cache` | message_id | group_id, epoch, ciphertext, created_at, expires_at (text only) | M6 |
| `transfer` | transfer_id | message_id, direction, peer_id, name, mime, size, sha256, chunk_size, chunks, state, bitmap, local_path, blurhash | M7 |
| `setting` | key | value (read receipts, battery mode, Outbox period, histories, auto-download, theme) | M2 |

Runtime-only state (never in the database): links, sessions, dedup set, reachability, fragments, timers.

## 6.2 Indexes

| Index | Serves |
|---|---|
| `message(chat_id, sort_key)` | C3/C4 paging |
| `message(status) WHERE status IN (QUEUED, FAILED)` | C2 row status, C9 summary |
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
| Peers never favorite/verified, no chat | deleted 30 days after last_seen | — |

One sweep job runs at start and every 6 h while running; each rule is one `DELETE … WHERE` transaction.

## 6.5 Files

`<app data>/db/app.db`, `<app data>/media/<sha256>`, `<app data>/partial/<transfer_id>`, `<app data>/avatar/`.
- iOS: all four directories `NSFileProtectionCompleteUntilFirstUserAuthentication` and `isExcludedFromBackup`
  ([ADR-007](adr/007-ios-file-protection.md)). Android: `noBackupFilesDir` for all four, plus
  `android:allowBackup="false"` and data extraction rules that exclude everything.
- KSafe's own DataStore file is in backups on iOS (KSafe does not set the exclusion; its keys are
  `…ThisDeviceOnly`) — source: KSafe `docs/SECURITY_MODEL.md`, iOS section. Recorded as a risk.

## 6.6 Wipe order

| Step | Action | Why this order |
|---|---|---|
| 0 | write `wipe.marker` (fsync) | a crash at any later step resumes the wipe on next launch, before anything else |
| 1 | stop runtime: advertising, scanning, links, FGS; clear any kept copy of Saved messages, then copy them if the user chose to keep them ([ADR-052](adr/052-saved-messages.md)) | no new writes, no new packets; the copy needs the database still open |
| 2 | `KeyVault.wipeAll()` (not the `saved-keep` store, ADR-052) | identity and group keys gone first: no impersonation, encrypted data unreadable |
| 3 | close driver, delete `app.db` first, then `-wal`, `-shm`, `-journal` | while `app.db` exists a resumed wipe can repeat step 1 |
| 4 | delete `media/`, `partial/`, `avatar/`, caches, KSafe settings store | |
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

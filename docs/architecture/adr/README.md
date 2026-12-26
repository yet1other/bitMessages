# Architecture decision records

Status values: **Accepted** (fixed decision of this phase, recorded with its alternatives), **Proposed**
(the developer decides; options, trade-offs and a recommendation are given), **Decided** (the developer
answered during the architecture work).

Numbers: the lead and the engineer agents of this repository use numbers below 050. Pull requests from the
developer's other agents (Claude Duet) propose ADRs from 050 up, so two branches never take the same number.

| ADR | Title | Status |
|---|---|---|
| [001](001-module-boundaries.md) | Module boundaries: transport, mesh, crypto, protocol, messaging, media, storage, UI | Accepted |
| [002](002-deterministic-state-owners.md) | One state owner per module, pure reducers | Accepted |
| [003](003-blue-falcon.md) | Blue Falcon as the BLE layer (composite build, then release) | Accepted |
| [004](004-noise-xx.md) | Own Noise XX on cryptography-kotlin, explicit nonces, no persisted sessions | Accepted |
| [005](005-key-storage.md) | Identity keys in KSafe + own KeyVault, "key not available" state | Accepted |
| [006](006-database-encryption-deferred.md) | Database encryption, deferred | Accepted (timing: Decided, M11) |
| [007](007-ios-file-protection.md) | iOS file protection class and backup exclusion | Accepted |
| [008](008-tlv-codec.md) | Manual TLV codec on kotlinx-io | Accepted |
| [009](009-transactional-outbox.md) | Transactional Outbox, idempotent message IDs | Accepted |
| [010](010-android-min-sdk.md) | Android minSdk 29 | Decided |
| [011](011-signed-live-messages.md) | Signed (not encrypted) live-area messages | Accepted |
| [012](012-group-keys.md) | Groups: epoch key, signed roster, sender ratchet | Accepted |
| [013](013-verification.md) | Verification: rotating QR, check code, 1-hop rule, safety number | Accepted |
| [014](014-media-pipeline.md) | Media pipeline: re-encode, Kim check, blurhash | Accepted |
| [015](015-fast-transfer.md) | Fast transfer: Wi-Fi Aware and local hotspot, keys from Noise | Accepted, iOS part not verified |
| [016](016-avatar-sharing.md) | Avatar shared inside Noise | Decided |
| [017](017-voice-note-deferred.md) | Voice note button visible, disabled in v1 | Decided |
| [018](018-peer-id-and-announce-privacy.md) | Peer ID and announce contents | Accepted |
| [019](019-bitchat-compatibility.md) | Wire compatibility with bitchat | Decided: own protocol |
| [020](020-mesh-routing.md) | Mesh routing scheme | Decided: flood + dedup + direct-link send + suppression |
| [021](021-multiplexer.md) | Multiplexer: L2CAP vs GATT for mesh frames | Decided: all frames over L2CAP once open |
| [022](022-sender-flow-control.md) | Sender flow-control window | Decided: 16 KiB constant, tuned on devices |
| [023](023-ble-file-limit-per-hop.md) | BLE file size limit per hop count | Decided: direct link only in v1 |
| [024](024-group-size.md) | Group size 16 or 32 | Decided: 16 |
| [025](025-outbox-retention.md) | Outbox retention 24 h or 72 h | Decided: 24/48/72 h, default 72 h |
| [026](026-blue-falcon-maven-local.md) | Blue Falcon from mavenLocal while the fork is on AGP 8 | Superseded by the 3.8.0 release |
| [027](027-m1-raw-mode.md) | The M1 slice without Noise (raw mode) | Decided (M1), removed in M2 |
| [028](028-hop-ack.md) | Hop ack: "Sent" means the next phone has it | Decided (implemented in M2) |
| [029](029-identity-in-handshake.md) | The signing key travels in the Noise handshake | Decided (M2) |
| [030](030-transport-nonces-multi-hop.md) | Noise transport over multi-hop paths: explicit nonce, sliding replay window; what a relay sees | Decided 2026-12-13; [amendment](030-amendment-message-3-confirmation.md) on message 3 Decided 2026-12-08; [amendment 2](030-amendment-2-sessions-over-hops.md) on sessions over hops and handshake bounds Decided 2026-12-15 |
| [031](031-link-liveness.md) | Link liveness: a reopened link is Ready only on the neighbor's next other frame; LINK_HELLO does not count as life | Decided 2026-12-09 (M2: B1 + B2; C measured first) |
| [032](032-packet-signature-label.md) | A fixed label `bitmessage/pkt/1` on every packet signature; every identity-key signature has its own label | Decided 2026-12-11 (M3) |
| [033](033-announce-rules.md) | Announce rules: required fields, persisted sequence, pinned keys decided by the protocol side, schedule, unknown signers held | Decided 2026-12-11 (M3) |
| [035](035-chat-extensions.md) | Replies, reactions, delete for everyone, typing and read receipts in private chats; capabilities in the handshake (034 is reserved for Wi-Fi Aware) | Decided 2026-12-11 (PR #5) |
| [036](036-hop-ack-liveness.md) | Link liveness while a hop ack is outstanding: closed after 10 s without an inbound frame | Decided 2026-12-13 (M3), not device-verified |
| [037](037-stale-duplicate.md) | Duplicate links: a neighbor that comes back after a Duplicate close wins | Decided 2026-12-13 (M3), not device-verified |
| [038](038-relay-directed-packets.md) | Relay of directed packets: custody, bounded resends, limits per neighbor and sender, a relay's ack is not delivery | Accepted 2026-12-15 (M3), simulated only |
| [039](039-wipe-interim.md) | Emergency wipe with a radio fence and an identity overwrite until a runtime stop and a vault wipe exist | Accepted 2026-12-15 (M9) as interim, not device-verified |
| [040](040-voice-note-format.md) | Voice notes: AAC-LC .m4a at 16 kbit/s, with a codec field for later codecs | Decided 2026-12-15, not device-verified |
| [043](043-keepalive-answer.md) | A silent link answers its neighbor after 10 s of real time, so a dozing Android keeps its links | Accepted 2026-12-18, not device-verified |
| [044](044-chat-kind.md) | A chat has one sealed kind instead of Boolean flags; repository calls name their chat and return sealed results | Accepted 2026-12-22 |
| [045](045-message-tables.md) | One message table per kind of chat (schema 8); foreign keys on in every driver | Accepted 2026-12-22, not device-verified |
| [046](046-live-area-v2.md) | Live area v2: public reactions (LIVE_REACTION 0x04, one per person), hide on this phone, not sent, forward out only | Accepted 2026-12-22, §7 (not sent) and Message privately implemented, not device-verified |
| [047](047-live-talk.md) | Live talk: speech both ways over one direct link, the phones' own Opus, TALK_FRAME 0x05; a probe on two phones first | Accepted 2026-12-22, not implemented |
| [048](048-message-features.md) | Message features: a second capability field (bits 0-9 given out) and editing a sent text, EDIT 0x15, 48 h | Accepted 2026-12-24, editing implemented below the UI |
| [049](049-photos-and-files.md) | Photos (at most 128 KiB, in parts, relays too) and files (as they are, direct link, 1 MB until measured); files kept encrypted by a key of their own | Accepted 2026-12-24; photos and files implemented (schema 17) |
| [052](052-saved-messages.md) | Saved messages: a chat that never leaves the phone; what an emergency wipe keeps, in a store with its own key | Accepted 2026-12-16 (PR 18), its own store and key come with `KeyVault.wipeAll()`, not device-verified; amendment 1 (voice notes, always erased by a wipe) accepted 2026-12-23, not in the code |
| [053](053-emoji-section-big-emoji.md) | Emoji section, big emoji in the system font, 124 Noto animations; every other emoji stays still | Accepted 2026-12-16 (PR 23), not device-verified |
| [054](054-android-background-restart.md) | The Android mesh service comes back after a kill, a reboot or an update; the mesh setting | Proposed 2026-12-16, host-tested, not device-verified |
| [055](055-peer-and-avatar.md) | One peer entity, the name "nick #CODE", a generated avatar from a 3-byte seed in the announce | Decided 2026-12-22, parts A (types, storage), B (announce) and C (stored by one writer) implemented |
| [056](056-permissions-through-grant.md) | Runtime permissions (Bluetooth, microphone) through Grant, one implementation in common code | Proposed 2026-12-22, host-tested, compiled for Android and iOS, not device-verified |
| [057](057-link-to-a-chat.md) | A link opens a chat (`bitmessage://chat/<id>`): the root is kept and told; only the app itself makes such links | Proposed 2026-12-22, host-tested, not device-verified |
| [058](058-message-notifications.md) | Message notifications: one common notifier over the chat list, two thin platform presenters, no library; text off the lock screen by default | Proposed 2026-12-22, host-tested, not device-verified |
| [059](059-ios-background.md) | The iPhone in the background: both CoreBluetooth modes, restoration identifiers, links that stay; no scheduler, no location | Draft 2026-12-22, plan only; radio steps wait for PR 38 |
| [060](060-block.md) | Block a person: a rule of this phone, they are not told | Accepted 2026-12-25 |
| [061](061-groups.md) | Groups: the group key of ADR-012 in detail, acks as one broadcast, up to 50 members | Accepted 2026-12-26, the simulation of 50 comes first |

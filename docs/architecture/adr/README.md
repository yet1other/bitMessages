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
| [052](052-saved-messages.md) | Saved messages: a chat that never leaves the phone; what an emergency wipe keeps, in a store with its own key | Accepted 2026-12-16 (PR 18), its own store and key come with `KeyVault.wipeAll()`, not device-verified |
| [054](054-android-background-restart.md) | The Android mesh service comes back after a kill, a reboot or an update; the mesh setting | Proposed 2026-12-16, host-tested, not device-verified |

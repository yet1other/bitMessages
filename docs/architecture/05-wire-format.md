# 5. Wire format (protocol v1)

Own protocol, recommended in [ADR-019](adr/019-bitchat-compatibility.md) (open decision). Byte order: big-endian.
Codec: manual, on kotlinx-io `Source`/`Sink` ([ADR-008](adr/008-tlv-codec.md)). Every decoder is total: bad
input returns `Malformed(reason)`, never throws, never allocates more than the declared maximum.

## 5.1 Layers

| Layer | Unit | Scope | Max size |
|---|---|---|---|
| Link frame | segments over GATT writes/notifications, or a length-prefixed stream over L2CAP | one hop | 2 048 B per frame |
| Mesh packet | header + payload + optional signature | end to end, relayed | 1 024 B |
| Fragment | mesh packet of type FRAGMENT | end to end | payload ≤ 960 B, message ≤ 64 KiB |
| Inner payload | TLV inside Noise transport or group ciphertext | end to end, encrypted | 64 KiB after reassembly |

## 5.2 Link frame (`:core:transport`)

GATT: one service, two characteristics (UUIDs fixed in code, not shown here):
`rx` (write without response, centrals → us) and `tx` (notify, us → centrals). No reads after setup.

Segment header (1 byte): `F L C C C C C C` — `F` first, `L` last, `C` channel-local sequence (6 bits,
wraps). A first segment carries `channel(1) length(2)` next. Segments of one frame are never interleaved
with another frame of the same direction; GATT keeps order per characteristic.

L2CAP stream (M7): `channel(1) length(2) bytes`. Channels: `0 Control`, `1 Mesh`, `2 Bulk`.

Control frames (channel 0):

| Code | Frame | Fields |
|---|---|---|
| 0x01 | LINK_HELLO | protoMin, protoMax, peerIdHint(8), linkNonce(16), l2capPsm(2, 0 = none), maxFrame(2) |
| 0x02 | LINK_KEEPALIVE | — (sent once when the link becomes Ready, then when idle 20 s; ADR-031) |
| 0x03 | LINK_CREDIT | bulkBytes(4): the total granted since the link came up, from 0 (ADR-049 amendment §4) |
| 0x04 | LINK_CLOSE | reason(1) |
| 0x05 | LINK_ACK | epoch(4) count(1, 1..32) packetId(8) × count: hop ack of mesh packets received on this link; epoch = the session that opened them, 0 = relay custody (ADR-028) |
| 0x06 | ANNOUNCE_REQUEST | peerId(8): send the announce of this peer; answered at most once per 2 s per link ([ADR-033](adr/033-announce-rules.md)) |

LINK_ACK: a recipient acknowledges a packet once its session layer opened it (all fragments of a fragmented
message, once the whole opened), with that session's epoch; a relay (M3) on custody, with epoch 0. A duplicate
of an opened packet is acked again with the same epoch; a dropped packet never. Batched per link: 32 ids
or 50 ms after the first. Outside Noise, like every control frame: it can mark a message Sent, never Delivered.

## 5.3 Mesh packet header

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 1 | `version` | 1. A different value: drop, count `version_drops`. |
| 1 | 1 | `type` | §5.5 |
| 2 | 1 | `ttl` | high nibble = initial TTL (1..7), low nibble = hops so far. Relay: hops+1; drop when hops = initial. Not signed. |
| 3 | 1 | `flags` | bit0 HAS_RECIPIENT, bit1 SIGNED, bit2 PADDED, bit3 FRAGMENT_OF_SIGNED, bits 4-7 reserved (must be 0) |
| 4 | 8 | `timestamp` | sender wall clock, ms since epoch |
| 12 | 8 | `packetId` | random per transmission attempt |
| 20 | 8 | `sender` | `PeerId` |
| 28 | 8 | `recipient` | only if HAS_RECIPIENT |
| 28/36 | 2 | `payloadLength` | ≤ 1 024 − header − signature |
| … | n | `payload` | |
| … | 64 | `signature` | Ed25519 over `"bitmessage/pkt/1"` (16 B, not sent) followed by every byte before it except `ttl` ([ADR-032](adr/032-packet-signature-label.md)); only if SIGNED |

Header size: 30 B broadcast, 38 B directed. Signed broadcast overhead: 94 B.

## 5.4 TLV

`type(1) length(LEB128, 1-2 bytes) value`. Types `0x00-0x7F` are optional: unknown → skip. Types `0x80-0xFF`
are critical: unknown → reject the payload. Duplicate types → reject. This is the extension rule for v1.x.

## 5.5 Packet types

| Type | Name | Routing | Signed | Payload |
|---|---|---|---|---|
| 0x01 | ANNOUNCE | broadcast, TTL 7 (clamped, ADR-020) | yes | TLV: 0x01 nickname (1..32 B UTF-8), 0x82 noiseStaticKey(32), 0x83 signingKey(32), 0x04 announceSeq(4), 0x05 avatarSeed(3, optional; another length is ignored, not malformed; [ADR-055](adr/055-peer-and-avatar.md)); nickname and announceSeq required, highest sequence kept per sender ([ADR-033](adr/033-announce-rules.md)) |
| 0x02 | LEAVE | broadcast, TTL 3 | yes | — |
| 0x03 | LIVE_MESSAGE | broadcast, TTL 7 | yes ([ADR-011](adr/011-signed-live-messages.md)) | TLV: 0x81 messageId(16), 0x82 text (≤ 500 B), 0x03 replyTo(16) |
| 0x04 | LIVE_REACTION | broadcast, TTL 7 | yes | TLV: 0x81 target(16), 0x82 emoji (0..35 B, empty = removed), 0x83 version(8); one per person and message ([ADR-046](adr/046-live-area-v2.md), not implemented) |
| 0x05 | TALK_FRAME | direct link only (`hops == 0`) | no | talkId(8) seq(4) ciphertext(90) tag(16); 3 Opus frames of 30 B, a key per talk and direction ([ADR-047](adr/047-live-talk.md), not implemented) |
| 0x10 | NOISE_HANDSHAKE | directed | no | stage(1) + Noise message; payload of messages 2 and 3: protocolVersion, signingKey, bindSignature, capabilities ([ADR-029](adr/029-identity-in-handshake.md)) |
| 0x11 | NOISE_TRANSPORT | directed | no | nonce(8) + ciphertext + tag(16); plaintext `length(2) ‖ inner ‖ zeros`, packet padded to 256/512/1 024 (ADR-029); inner length 0 = session confirmation (ADR-030 amendment), handled by the session layer |
| 0x20 | GROUP_MESSAGE | broadcast, TTL 7 | yes (sender) | groupTag(8) epoch(4) senderIndex(1) counter(4) ciphertext (padded 256/512) |
| 0x21 | GROUP_ACK | directed to sender | yes | groupTag(8) epoch(4) messageId-ciphertext |
| 0x30 | FRAGMENT | as the original | inherits | fragmentId(8) index(2) count(2) origType(1) bytes |
| 0x40 | FILE_CHUNK | no mesh packet: a frame of its own on the Bulk channel, one link only (ADR-049 amendment §4) | no | 0x40(1) fileId(8) index(4) AEAD(fileKey, nonce=index) |

**Reserved for M3 (2026-12-11).** Packet types 0x01 ANNOUNCE, 0x02 LEAVE and 0x03 LIVE_MESSAGE are taken, with
the TLV numbers in their rows: ANNOUNCE 0x01 nickname, 0x82 noiseStaticKey, 0x83 signingKey, 0x04 announceSeq, 0x05 avatarSeed (ADR-055);
LIVE_MESSAGE 0x81 messageId, 0x82 text (1..500 B), 0x03 replyTo. Control frame 0x06 ANNOUNCE_REQUEST is taken too. No other change may use them. New private-message payloads
(between two peers, inside Noise) take inner payload codes below, never a packet type: 0x01-0x08, 0x10-0x12,
0x20-0x25 and 0x30-0x33 are assigned, 0x09 and 0x0A too ([ADR-035](adr/035-chat-extensions.md)); 0x0B-0x0E are held by ADR-047, 0x0F is free. A new number needs an ADR that names it.

No capabilities, fast-transfer flags or pairing needs in any public packet (fixed decision). They travel only
inside Noise: what a peer needs to talk to us in the handshake's TLV 0x04 `capabilities` (ADR-035 amends the
PEER_STATE-only rule), the rest in PEER_STATE.

Nested fields of the handshake's TLV 0x04 `capabilities` (≤ 64 B, §5.4 rules), numbered only here:

| Nested type | Field | Size | Meaning |
|---|---|---|---|
| 0x01 | chatFeatures | 1 | bit 0 reactions, bit 1 delete, bit 2 typing, bit 3 read, bit 4 live talk (ADR-047, not implemented), bit 5 voice notes in parts; bits 6-7 free |
| 0x02 | moreFeatures | 1..8 | bit 0 edit, bit 7 photos, bit 8 files ([ADR-049](adr/049-photos-and-files.md)); the other bits of 1-9 reserved ([ADR-048](adr/048-message-features.md)) |
| 0x03-0x7F, 0x82-0xFF | free | | taken by an ADR that names them (034, Wi-Fi Aware, takes its fast-transfer flags here) |

Inner payloads (first byte of the Noise plaintext; all TLV):

| Code | Inner payload | Key fields |
|---|---|---|
| 0x01 | PRIVATE_MESSAGE | messageId(16), senderSeq(4), sentAt(8), text, replyTo, readUpTo (optional) |
| 0x02 | DELIVERY_ACK | messageIds (≤ 32 per ack), readUpTo (optional) |
| 0x03 | READ | readUpTo(16) |
| 0x04 | REACTIONS | eventId(16), target(16), version(8), emoji list (0..8 emoji, 1..35 B UTF-8 each, each one emoji of ADR-035 rule 1; the receiver skips a well-formed entry of up to 64 B it does not know) |
| 0x05 | PEER_STATE | protocolVersion, capabilities (fastTransfer kinds, needsPairing), favorite flag, statusText (≤ 60 B), avatarHash |
| 0x06 | LINK_BIND | `81` nonce(16): the one of the LINK_HELLO the sender **got** on this link; the receiver compares it with the one it sent. Binds only with 0 hops, on the peer's own link, in the current session. Once per link and session, again without a hop ack: 5 s apart, 4 tries ([ADR-013](adr/013-verification.md)) |
| 0x07 | AVATAR_REQUEST / 0x08 AVATAR | hash / image (≤ 8 KiB, metadata stripped) |
| 0x09 | DELETE | eventId(16), targets (16 B each, 1..32) |
| 0x0A | TYPING | state(1); direct link only, never stored or retried |
| 0x0B-0x0D | TALK_OFFER, TALK_ANSWER, TALK_END | talkId(8), key(32), codec, result, reason; direct link only, never stored ([ADR-047](adr/047-live-talk.md), not implemented); 0x0E held for turns |
| 0x10 | VERIFY_REQUEST | `81` V(16), the one-time value of the scanned code. Only over a bound link, as the next two; elsewhere dropped and counted. Repeated every 3 s for 60 s |
| 0x11 | VERIFY_CONFIRM | `81` V(16) |
| 0x12 | VERIFY_REJECT | `81` V(16), `82` reason(1): 1 different code; 2 and every other value: V unknown, old or used |
| 0x13 | MEDIA_MESSAGE | messageId(16), senderSeq(4), sentAt(8), mime, size(4), parts(1), sha256(32); audio: codec(1), durationMs(4), waveform; a photo: width and height, blurhash, caption (≤ 1 024 B), album id, index and count; replyTo, readUpTo ([ADR-040](adr/040-voice-note-format.md) amendment 1, [ADR-049](adr/049-photos-and-files.md) §2) |
| 0x14 | MEDIA_PART | partId(16), messageId(16), index(1), data (1..8 192 B) |
| 0x15 | EDIT | eventId(16), target(16), version(8), text (1..4 096 B; for a photo the caption, may be empty) ([ADR-048](adr/048-message-features.md)); 0x16 PIN and 0x17 LISTENED reserved |
| 0x20 | FILE_OFFER | messageId(16), senderSeq(4), sentAt(8), name (≤ 255 B), size(8), sha256(32), fileKey(32), chunkSize(2), version(8), caption, replyTo, readUpTo ([ADR-049](adr/049-photos-and-files.md) §3 and amendment; only to a peer with bit 8 of moreFeatures) |
| 0x21, 0x22, 0x24, 0x25 | FILE_ACCEPT, FILE_DECLINE, FILE_COMPLETE, FILE_CANCEL | eventId(16), messageId(16), version(8), offer(8); accept: nextChunk(4); cancel: reason(1). 0x23 is free |
| 0x30-0x33 | GROUP_INVITE, GROUP_KEY_UPDATE, SYNC_INVENTORY, SYNC_DATA | signed roster, epoch key, ids, ciphertexts |

**Not on the air: the QR code of verification.** Text, `BM1:` and Base45 of `ver(1) noiseKey(32) signingKey(32) V(16) signature(64)`, 222
characters. The signature domain is `bitmessage/verify/1`. A reader takes nothing else: another length, version or a trailing byte is no code.
The check code of the two phones is never sent; how it is computed: ADR-013, amendment.

## 5.6 Fragmentation

- Any packet whose encoded size exceeds 1 024 B is split into FRAGMENTs of ≤ 960 B payload.
- Each fragment is a normal mesh packet (own packetId, dedup, TTL). Relays forward fragments without reassembly.
- Receiver: at most 16 assemblies per sender and 64 in total, 30 s timeout, 64 KiB cap. Evict oldest first.
- File content does not use FRAGMENT. It uses FILE_CHUNK (resumable, per-chunk AEAD).

## 5.7 TTL and dedup

- Origin sets `initial TTL` = 7 (the product maximum). Relays may lower it (ADR-020), never raise it.
- `hops` = number of relays so far. `hops == 0` on receipt means "nearby" (1 hop) and is used by verification.
- Seen-set key: `(sender, packetId)`. Capacity 16 384 entries, entry lifetime 15 min, in memory only.
- Packets with `timestamp` more than 15 min from local time are dropped (`clock_skew_drops`). Directed Noise
  packets are also protected by the Noise replay window; app payloads by `messageId` dedup in the database.
- Two IDs, two jobs: `packetId` (new per attempt) drives mesh dedup; `messageId` (stable across retries and
  "Send again") drives end-to-end idempotency.

## 5.8 Sizes and limits

| Item | Limit |
|---|---|
| Mesh packet | 1 024 B |
| Private text | 4 096 B UTF-8 (fragmented) |
| Live area text | 500 B (single packet) |
| Nickname | 32 B; status text 60 B |
| Group | 50 members ([ADR-061](adr/061-groups.md)), name 48 B |
| Photo | 128 KiB, in parts, relays too ([ADR-049](adr/049-photos-and-files.md)) |
| File over Bluetooth | 1 MB, direct link only; no relayed file data (ADR-023, ADR-049) |
| Avatar | 8 KiB |
| Blurhash | ~28 B (4×3 components) |
| File chunk | 4 KiB (GATT), 16 KiB (L2CAP, fast transfer) |

## 5.9 Versioning

- `version` byte = major. A v2 header is a new major; v1 phones drop it and do not relay it.
- Minor features: new packet types (unknown → relay per flags, do not process) and optional TLVs.
- PEER_STATE carries `protocolVersion` (shown in Settings > About as "Protocol version").
- `LINK_HELLO` carries `protoMin..protoMax`; no overlap → link closes with reason `version`.

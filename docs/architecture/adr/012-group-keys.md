# ADR-012: Groups: epoch key, signed roster, sender ratchet

Status: Accepted (fixed decision) · 2026-11-27 · detailed and corrected by [ADR-061](061-groups.md) (epochs, acks, key store writes, size)

## Context
Fixed: epoch key; roster signed by the creator; per-sender hash ratchet from the epoch key; signed messages;
padding 256/512 B; key updates through the Outbox; previous epoch key kept for a limited time; Group Outbox
with per-member acks; ciphertext cache only on members, synced inside Noise; group store-and-forward is text only.

## Design
| Item | Rule |
|---|---|
| State | `groupId(16)`, name, creator signing key, epoch `e`, roster (fingerprints, keys, index), roster signature |
| Epoch key | 32 random bytes, sent to each member in GROUP_INVITE / GROUP_KEY_UPDATE inside Noise, via the Outbox |
| Sender chain | `ck₀ = HKDF(epochKey, info = "chain" ‖ senderFingerprint)`; `mkᵢ = HMAC(ckᵢ, 0x01)`, `ckᵢ₊₁ = HMAC(ckᵢ, 0x02)`; `ckᵢ` deleted after use |
| Receiver | keeps each sender's next chain key; up to 256 skipped message keys per sender for reordering |
| Message | GROUP_MESSAGE: `groupTag = HMAC(epochKey, "tag" ‖ day)[0..8]` (relays cannot link groups across days), epoch, sender index, counter, AEAD(mk, padded plaintext), Ed25519 by sender |
| Acks | GROUP_ACK directed to the sender, signed by the member |
| Removal / leave | creator makes epoch `e+1`; previous key kept 72 h (Outbox period) then deleted |
| Cache sync | members keep text ciphertexts 72 h; on a Noise session between two members: SYNC_INVENTORY → SYNC_DATA |
| Storage | epoch keys and chain keys in KeyVault (one entry per `(group, epoch, sender)` holding key + counter, written atomically); epoch numbers and roster in the database |

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A. Fixed design above (chosen) | one broadcast per message; forward secrecy within an epoch | removal needs O(n) key updates |
| B. Pairwise Noise fan-out per member | strongest isolation | n packets per message on a slow mesh |
| C. MLS | standard, post-compromise security | heavy, no KMP implementation, chatty for BLE |

Idea sources: Signal "Sender Keys" (chain per sender), MLS epochs. No code taken.

## Consequences
One KeyVault write per sent group message (chain advance); measured in M6. Members who rejoin after 72 h
without a key update cannot read new-epoch messages until a member with a session gives them the key.

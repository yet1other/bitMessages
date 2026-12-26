# ADR-013: Verification: rotating QR, check code, 1-hop rule, safety number

Status: Accepted (fixed decision) · 2026-11-27

## Context
Fixed: QR changes every 30 s with a one-time value; the confirmation is accepted only from a peer 1 hop away;
a short check code is computed on each phone from both identity keys and the one-time value and is never sent;
compare path: one 60-digit safety number (12 groups of 5).

## Design
| Item | Rule |
|---|---|
| QR payload | `ver(1) noiseKey(32) signingKey(32) V(16) issuedAt(4)` + Ed25519 signature (≈ 150 B, binary QR) |
| One-time value `V` | new every 30 s; the phone remembers the last 2 values (60 s) and marks each used once |
| Check code | `HMAC-SHA256(key = V, fpLow ‖ fpHigh)`, first 4 bytes, 8 hex in 2 groups ("A7F3 09C2"); fingerprints sorted (the formula: see the amendment) |
| Confirm request | VERIFY_REQUEST{V} inside Noise |
| 1-hop rule | accept only if `ReceivedPacket.hops == 0` **and** the ingress link is bound to the sender: after a Noise session exists, each side sends LINK_BIND{linkNonce} on every direct link; a link is bound to peer P when P's session delivers the nonce of that link |
| Result | Codes match → both Verified (VERIFY_CONFIRM); Codes are different → both "Not verified" (VERIFY_REJECT) |
| Safety number | for each fingerprint: 30 digits from `SHA-512` iterated 5 200 times over `(version ‖ keys)` (Signal-style), 5-byte chunks mod 100 000; sorted by fingerprint, concatenated → 60 digits |
| Camera refused | "Compare safety number instead" |

## Options for the 1-hop proof
| Option | Pros | Cons |
|---|---|---|
| A. Trust `hops == 0` alone | trivial | any relay can rewrite the unsigned TTL byte |
| B. `hops == 0` + link bound by LINK_BIND inside Noise (chosen) | a remote attacker cannot pass a confirm off as local without relaying live | a real-time relay ("wormhole") is still possible |
| C. Distance bounding / RSSI threshold | stronger presence proof | not reliable on phones |

The check code is the real defence against a key substitution; the 1-hop rule adds a presence check.
Limitation recorded, not a blocker.

Idea sources: Signal safety numbers (numeric fingerprint), bitchat QR verification (reference only).

## Amendment 2026-12-26: before the implementation (M5)
- **`issuedAt` leaves the payload.** Phones without internet have clocks that differ, so the scanner cannot judge the age. The phone that shows the
  code does: `V` is good for 60 s after it was made, by its monotonic clock, and once.
- **Payload** `ver(1) noiseKey(32) signingKey(32) V(16) signature(64)`, 145 B. The signature covers a domain string and everything before it. In the
  QR code it is text, `BM1:` and Base45, because the scanner of iOS gives only text. It is no link: other apps can do nothing with it.
- **`V` exists only while the code is on screen.** A phone that shows none answers nothing, so nobody can make a prompt appear on it.
- **VERIFY_REJECT gets a reason (1 B):** 1 different code, 2 unknown or old `V`. Only 1 is shown as a danger.
- **VERIFY_REQUEST, CONFIRM and REJECT** go only over a direct bound link, are never stored, retried through the Outbox or relayed. The wait ends
  after 60 s on both phones. Confirm is repeated within that time until the scanner has it (the answer is the same for a repeated request).
- **The scanning phone** is verified only by the confirm; the other one when its user taps "Codes match" and it is stored. If the confirm never
  arrives, one side is verified and the other sees "no answer" and scans again; a verified peer can be asked again.
- **LINK_BIND** goes once on every direct link as soon as a session with that neighbor stands, and again after a new link or a new session. The
  sender puts in the nonce of the LINK_HELLO it **got** on that link; the receiver compares it with the one it **sent** on the link the packet came
  in on, with `hops == 0`. So what comes back is always the checker's own fresh random value.
- **Stored:** when the peer was verified (`verified_at`), a migration. It holds for the keys, and the id comes from the keys, so a new identity is a new
  person and never verified. Blocking keeps it. A blocked peer cannot verify and is not told.
- **Safety number:** needs only stored keys, no connection. Confirming it is told to nobody.
- **Not in this step:** the favorite flag, pairing for fast transfer, scanning a stranger's code to open a chat before there is a session.
- **Reading the code (Ruslan, 2026-12-26):** Android with CameraX and zxing-cpp (about 0.5 MB on a phone, both Apache-2.0, offline, no Google services);
  iOS with the system's own scanner. Not ZXing for Java, which is in maintenance mode, and not ML Kit, which is closed. zxing-cpp is C++ and sees
  pictures from strangers, so it is limited to QR codes, stays on its newest version, and what it gives is untrusted text until our strict codec took it.
  Drawing stays with qrose. Pictures of the camera are never stored.
- **CAMERA in the Android manifest** changes the photo camera of a chat: it has to ask for the permission first.
- **The check code is computed slowly (review, 2026-12-26).** 4 bytes can be searched: somebody who photographs the QR code and keeps the real scanner
  away has a minute to find keys of their own that give the same code, about 2^32 tries, seconds on one graphics card. It stays 2 groups of 4 hex, but
  is now the first 4 bytes of PBKDF2-HMAC-SHA512 with 200 000 iterations, password `domain ‖ fpLow ‖ fpHigh` (domain `bitmessage/check-code/1`), salt `V`, in place of the one HMAC of the
  table. The same search then needs thousands of graphics cards within the minute. The question on the phone that shows the code always has the name
  and the start of the fingerprint too: the attacker's fingerprint is another one.
- **Limits, for the external crypto review:** a relay that also copies the LINK_HELLO nonces in real time passes the bind, and only comparing the code
  protects; two sets of keys with the same 8-byte `PeerId` (about 2^64 tries) share a chat, and other keys than the verified ones end the
  verification; the row keeps its first keys, and nobody can be verified by them while the session has others.
- **"Different code"** also ends an earlier verification, on both phones. Only the peer this phone just scanned can cause it.

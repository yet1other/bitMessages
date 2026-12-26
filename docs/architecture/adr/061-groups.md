# ADR-061: Groups: signed events that members pass on

Status: **Draft** 2026-12-26, waits for the developer's yes: it replaces the fixed design of [ADR-012](012-group-keys.md). Keeps
[ADR-024](024-group-size.md) (16 members).

## Context

ADR-012 was written before there was code: one epoch key per group, a hash ratchet per sender, one broadcast per message, an ack from each member,
new keys for everybody after a removal, and a cache of ciphertexts that members sync inside Noise. Since then the app has Noise sessions with
everybody it writes to, also over relays, an Outbox, versions for edits and deletes, media in parts, and blocking. Three things about ADR-012 are
clear now:

- It needs a second end-to-end protocol of our own beside Noise, with its own state on each phone: chain keys, skipped keys, epochs, a write to the
  key store for each message sent. That is the largest risk of the external crypto review.
- The sync between members is needed in any case, because in a mesh somebody is always away. It runs inside Noise and is enough by itself.
- A broadcast shows every phone around that a group is talking, how much and when, even with a tag that changes daily.

## Decision

A group is a **signed list of members** and a **log of signed events for each member**. Each phone of the group passes on what another member does not
have yet, inside the Noise session of the two. There is no group key.

| Item | Rule |
|---|---|
| Group | `groupId(16)` random, name (≤ 48 B), creator, `version(4)`, members (≤ 16): noise key, signing key, nickname. The creator signs all of it. The highest version wins, and an equal version with other content is refused |
| Event | `groupId, author, seq(4), sentAt, messageId, kind, body`, signed by the author (Ed25519, domain `bitmessage/group-event/1`). `seq` counts from 1 for each author and group. Two different events with one `seq`: the first one here stays |
| Kinds | text with an optional reply; left; later edit, delete, reaction, photo, each with its own number and rules |
| What a phone has | for each author the highest `seq` up to which nothing is missing: 16 numbers, 64 B |
| Sync | two members with a session tell each other what they have, when the session starts and when it changes; each sends what the other lacks, oldest first. A new event goes at once to the members with a direct link. To members only relays reach it goes if they do not have it 5 s later |
| Delivered | "Delivered to 3 of 7" counts the members who told **this phone themselves** that they have it. There are no other acks |
| Kept for others | 72 h from `sentAt`, as the Outbox ([ADR-025](025-outbox-retention.md)). Who comes back later is told the first number that is left, and skips the gap |
| Storage | `group_chat`, `group_member`, `group_message` (its own table, ADR-045), `group_event` with the signed bytes for 72 h, `group_seen(group, member, author, seq)`. An own event and its `seq` are written in one transaction before anything is sent |
| Where it goes | only inside Noise, only to a peer whose keys are in the newest list this phone has, and with `moreFeatures` bit 10. Inner payloads 0x30 GROUP_STATE (list), 0x31 GROUP_HAVE, 0x32 GROUP_EVENTS, 0x33 GROUP_ANSWER (joined or declined) |

**Members**
- Only the creator adds, removes and renames. Each is a new version of the list.
- An invitation is a question: "Ana invites you to Camp B", Join or Decline. Before Join nothing of the group is stored but the list. An invitation of
  somebody who is blocked is dropped. Declined is remembered, so that it does not ask again.
- A new member sees what is written from then on, not what was before: the list has the numbers of all authors at the time they were added.
- A removed member gets nothing from anybody who has the new list. A phone that has not met the group since still sends to them: the same gap as in
  ADR-012, where such a phone still writes with the old key.
- Who leaves says so with an event; the others take them off the list at once, the creator's next version confirms it.
- **If the creator leaves or loses the phone, the group stays as it is:** everybody can write, nobody can be added or removed. A new group is the way
  out. Handing the group over needs a chain of signatures and is left for later.

**Blocking** ([ADR-060](060-block.md)): messages of a blocked member are not shown here. They are stored as events and passed on, so that nobody else
finds out or misses them. They still see what I write in the group; the block dialog says so when we share one.

**Screen:** the one chat screen with `ChatKind.Group(id)` and its capabilities (ADR-044). `feature:groupchat` gives its drawings of the member list,
the dialogs and the system lines and is then deleted. Text is up to 4 096 B as in a private chat.

## What it costs

Seven members in one place, one text of 100 B (an event is about 250 B, in Noise 512 B on the air):

| | ADR-012 | This |
|---|---|---|
| The text | one broadcast, which every phone in range repeats once, members or not | one transfer for each member who lacks it, mostly over one direct link |
| Who has it | 6 signed acks, each its own packet over the relays | one small packet of what is there, for many messages together |
| A removal | a new key to each member before the next message | the new list, sent with the next sync |
| Somebody comes back | sync inside Noise | the same |

The numbers are estimates. The first step is a simulation with 16 phones, half of them away, before any screen: messages delivered, bytes per message,
time to all, against the budget of the relays.

Members without a session to each other need a handshake first, up to 15 for one phone. A phone holds only a few links at a time, so only those need it;
the event reaches the others over them.

## What gets worse

- A member who holds an event can show it to others with a valid signature: proof who wrote it. The same is true of ADR-012, which signs too.
- The members' phones have events of the group on disk for 72 h in the open database, not as ciphertext with a deleted key. The chat's own messages lie there
  as well, until the database is encrypted (M11).
- A large group in which nobody has a direct link sends one packet per member over relays, where one broadcast would do.

## Options

| Option | For | Against |
|---|---|---|
| **A. Signed events over Noise (recommended)** | no new cipher; works with members away by design; edits, deletes and photos are more event kinds | see above |
| B. ADR-012 | one broadcast per text in a dense group | a ratchet, epochs and rekeying of our own, key store writes, and the sync of A on top |
| C. The sender sends to each member alone | least code | a member gets nothing while the sender is away, even with the rest of the group beside them |
| D. MLS | a standard | needs an order of all changes that a mesh cannot give; no Kotlin Multiplatform library |

## Order of work

1. Domain types and tables, one migration. 2. The sync as a pure reducer, with the simulation of 16. 3. Invite, join, leave, remove. 4. Screens: New group,
the group in the chat screen, members. 5. Reactions, edit and delete. 6. Photos and files, after a measurement on phones.

Steps 1 to 4 are the first version, for the first beta.

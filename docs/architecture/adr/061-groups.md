# ADR-061: Groups: the group key in detail, and up to 50 members

Status: Accepted 2026-12-26 (developer: the group key stays, 50 members if the simulation carries them). The group key of [ADR-012](012-group-keys.md) stays (developer, 2026-12-26); this fills in what it left open and corrects
three points. Replaces the number of [ADR-024](024-group-size.md).

## Context

ADR-012 is from before the first code: an epoch key, a chain per sender, one signed broadcast per message, per-member acks, a cache that members sync
inside Noise. Read against the code of today:

- **Why 16.** ADR-024 counted acks and new keys, not the text: the text is one broadcast for any number of members. A directed packet to somebody who is
  no neighbor goes out on **every** link of every relay (`route`), so each of the 15 acks is a flood of its own. With 50 members that is 49 floods for
  one text, and two texts in a row use up what one neighbor may hand us (burst 120, then 20/s). The acks are the limit, and nothing else.
- **An added member could read back.** Who gets the epoch key can compute every chain of that epoch from its start. ADR-012 makes a new epoch only when
  somebody is removed.
- **A write to the key store for each message** is slow and wears the store.
- GROUP_MESSAGE is not relayed yet: the router drops it, because it checks no signature of it.
- Texts of 4 096 B do not fit "padded 256/512", and broadcasts have no fragments.

## Decision

**Size.** 50 members, the creator included. The packets can name 255, and a phone takes any list up to 255, so that a later version can raise the number
alone. A simulation with 16, 32 and 50 decides before the screens: if the relays do not carry 50, the number is 32.

**Acks are one broadcast for all authors.** A member says "what I have": for each author the counter up to which nothing is missing, 5 B each, at most
250 B. It is a group message of its own kind, encrypted and padded as every other, so relays see no difference. It goes 2 to 4 s after something new in a
group of up to 8, 5 to 15 s in a larger one, by chance within that time, and at most one is on its way. So 50 members cost about 5 packets a second (one neighbor may hand us 10) while
people write and none in silence, however many texts and authors there are. "Delivered to 12 of 49" comes from these.

**Keys**

| Item | Rule |
|---|---|
| Epoch | a new one for **every** change of the members, added or removed; several people added together are one change. A rename is no new epoch |
| Epoch key | 32 random bytes from the creator, in Noise to each member. From it: a tag key and the first chain key of each member, then it is deleted. The creator keeps it until everybody has it, 72 h at most |
| Chain, message key, skipped keys | as ADR-012; at most 256 skipped per sender and 2 048 per group |
| Own chain in the key store | written ahead for 16 messages before the first of them is sent. A crash loses up to 16 counters and never uses a key twice |
| Others' chains | written at most every 5 s. After a crash an old message can be opened again and is dropped by its counter |
| Previous epoch | 72 h, for messages on their way |

**Packets**
- GROUP_MESSAGE: one packet of up to 1 024 B, padded to 256, 512 or the full size. A longer text is up to 6 packets, each with its own counter, key and
  signature; it is shown when all are here.
- Relays check the signature against the sender's announce as for the Live area, and count it into the sender's share of broadcasts.
- The list: each member with noise key, signing key and nickname, about 100 B, signed by the creator with the epoch. 50 members are 5 KB. A whole list goes
  only in an invitation; a change goes as "added these, removed those" with the signature over the whole new list, one or two packets.
- New number: `moreFeatures` bit 10, only then somebody can be invited.

**Somebody was away.** The author sends the same packet again while a member in reach lacks it, with growing pauses. Members keep the packets as received
for 72 h and give each other what is missing when they have a session (SYNC_INVENTORY is the same "what I have"). A gap older than 72 h is skipped.

**Members**
- Only the creator adds, removes and renames.
- An invitation is a question, Join or Decline. Before Join only the list is stored. From somebody blocked it is dropped. Declined is remembered.
- A new member sees what is written from then on.
- A removed member reads nothing of the new epoch. A phone that has not got the new key yet still writes with the old one, and they can read that.
- Who leaves says so; the others hide them at once, the creator's phone then makes a new epoch.
- **If the creator leaves or loses the phone, the group stays as it is:** everybody can write, nobody can be added or removed.

**Blocking** ([ADR-060](060-block.md)): messages of a blocked member are not shown on this phone, but are kept for the others and counted as "have". They
still see what I write in the group; the dialog says so when we share one.

**Storage.** `group_chat`, `group_member`, `group_message` (own table, ADR-045), `group_packet` (72 h), `group_seen(group, member, author, counter)`. Keys only
in the key store. Counter and text are stored before anything is sent.

**Screen.** The one chat screen with `ChatKind.Group(id)` (ADR-044). `feature:groupchat` gives its drawings of the members, dialogs and system lines and is
then deleted.

## Options for the size

| | Cost with "what I have" | |
|---|---|---|
| 16 | about 2 packets/s while people write | small for a camp or a hike |
| 32 | about 3 | the safe step |
| **50 (chosen)** | about 5; a new epoch is 49 directed messages, up to a minute when nobody has a session yet | needs the simulation |
| 100 and more | 10, the whole share of broadcasts of one neighbor | only without "delivered to N", as a channel; not now |

## Consequences

- The external crypto review has the chains, epochs and the key store in its scope.
- "Delivered" in a group comes some seconds later than in a private chat.
- Forward secrecy holds inside an epoch only once every member has the key, because the creator keeps it until then.

## Order of work

1. Simulation of the traffic with 16, 32 and 50, half of them away: delivered, packets per second, time to all. 2. Domain types, tables, migration.
3. Keys and packets, relaying of GROUP_MESSAGE. 4. Invite, join, leave, remove. 5. Screens. Steps 1 to 5 are the first version: texts and replies.
6. Reactions, edit, delete. 7. Photos and files.

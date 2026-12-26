# ADR-060: Block a person

Status: **Accepted** 2026-12-25 (Ruslan): blocking only. First part of M5; verification by QR stays as [ADR-013](013-verification.md) says and is the
second. Extends [ADR-046](046-live-area-v2.md) §10 and [ADR-055](055-peer-and-avatar.md) §7.6.

## Context
Anybody in range can write in the Live area and open a private chat. Today the user can only hide a message or mute a chat. `Peer.blocked` is always
false; the page of blocked people and the dialog exist as designs.

There is no server and no account: nobody can be removed from the network. So each user decides on their own phone.

## Decision

A block is a rule of this phone. It is about a key, and the blocked person is not told.

| | While somebody is blocked |
|---|---|
| Private content (text, voice, photo, file, reaction, edit, typing) | dropped after decryption, not stored, no notification, **no delivery ack**: they see "Sent", as if this phone were away |
| Live messages and reactions | new ones are not stored; those already here are left out of the list, the search and the counts, and are back after an unblock |
| Own content waiting for them | cancelled when the block starts; nothing is sent to them later, no typing and no read receipt |
| A file on its way | cancelled |
| Their packets for others | relayed as all others: a relay cannot be used to find out who blocks whom, and the mesh keeps its paths |
| The private chat | stays with its history; in place of the composer "You blocked Sam" and Unblock |
| Chats, People | the row stays and says "Blocked"; not counted as somebody nearby |

- **Unblock** brings back what was here before. What was sent meanwhile is gone, except what their phone still repeats (72 hours).
- **Limits, said in the dialog in plain words.** The announce of a phone is public: a blocked person still sees that this phone is near, its name and
  avatar. With a new identity they are a new person: a limit, which the dialog does not say. The text "or get your photo" in `chat_blocked_body` goes.
- "N in the area" goes on counting a blocked phone: it counts phones that hear this one, not people one talks to.
- A block drops a "Delete for everyone" that has not reached them yet: they keep the message. The dialog says so when one is waiting, or in general words.
- A session with somebody blocked makes no chat and no row in People.
- The sweep of ADR-055 §7.6 never takes a blocked peer. The emergency wipe takes the list.
- **Where:** the private chat's menu, the profile, the menu of a Live message. The list is in Settings, Privacy.
- **Storage:** a table of its own, `blocked_peer(peer_id, fingerprint, nickname, since)`, because an author of the Live area may have no `peer` row.
  Schema 18, with a migration test. The set of blocked ids is kept in memory by one owner in `core:messaging`; it is read before
  the first packet is handled after a start.

### Not in this version
A report to the developer, a word filter and rules to accept for the Live area (Ruslan, 2026-12-25): the chat is anonymous and has no server. Both
stores ask for more than blocking in apps with public content ([App Store 1.2](https://developer.apple.com/app-store/review/guidelines/), [Google
Play](https://support.google.com/googleplay/android-developer/answer/9876937)), so this is looked at again before the store review.

## Consequences
- Two people who both use the app can still meet in the Live area whatever a third does. This is the nature of a mesh.
- A missing ack makes the blocked phone repeat for up to 72 hours. It costs radio time, but an ack would say "Delivered", which is not true.

## Alternatives
- *Tell the blocked person:* honest, but it invites a new identity and anger at somebody who stands next to them.
- *Drop the packets of a blocked person in the relay:* others would lose messages, and it would show who blocks whom.
- *Shared block lists over the mesh:* one group could silence a person for everybody.

## Order of work
1. core: `blocked_peer`, the owner of the set, the rules above with simulations. 2. app: Block, Unblock, the list, the state of the chat. Then QR
(ADR-013) as an order of its own.

# ADR-024: Group size 16 or 32

Status: Replaced by [ADR-061](061-groups.md) (50) on 2026-12-26 · decided 2026-11-27: 16

## Context
The design already shows "8 of 16" and the developer note "Group: maximum 16 members".

| Cost per group | 16 members | 32 members |
|---|---|---|
| Acks per message (directed packets) | 15 | 31 |
| Key updates per removal (Outbox entries, may need handshakes) | 15 | 31 |
| Roster in GROUP_INVITE (≈ 72 B per member) | ~1.2 KB (2 fragments) | ~2.3 KB (3 fragments) |
| Sender index field | 1 byte either way | 1 byte |

## Options
| Option | Pros | Cons |
|---|---|---|
| A. 16 (recommended) | matches the approved design; half the ack and rekey traffic | larger camps need two groups |
| B. 32 | bigger groups | double control traffic on a slow mesh; design shows 16 |

## Decision
A. The limit is one constant; raising it later is a minor protocol change (roster TLV already variable).

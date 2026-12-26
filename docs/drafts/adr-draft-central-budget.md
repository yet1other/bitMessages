# ADR draft: how many links a phone opens

Status: **Draft** 2026-12-26 (radio-engineer), for Ruslan. Nothing is changed in the app. It asks for decision 2 of
`m3-phase3-plan.md` ("keep 1 in the app until the duplicate-close fix and the phone test") to be settled. Simulated only.

## Problem
Each phone opens one link as central (`LinkBudget.central = 1`, set in `DefaultLinkManager`; §8.6 plans 3 + 3 in the foreground).
Three phones L < M < H (by `PeerId`) need three links, so each must open exactly one, in a ring. If L and M both open theirs to H,
neither has a slot for the other. H has a free slot, but its links to L and M are duplicates, and the lower `PeerId` keeps its own
(§4.1). If H already knows their addresses, it does not even try. No timer ends this: it lasts until a link drops.

Four phones need six links and have four slots, so with a budget of one they are never fully linked.

## Numbers
200 seeds each, link managers on `SimAir`, no loss, starts spread over 20 s. "Fully linked" = held for 10 s, looked at for 10 min.

| Phones | Budget | p50 | p95 | after 1 / 3 / 10 min | duplicate closes per run |
|---|---|---|---|---|---|
| 3 | 1 | under 0.5 s | never | 65 / 65 / 65 % | 2.4 |
| 3 | 2 or 3 | under 0.5 s | 0.5 s | 100 / 100 / 100 % | 4.9 |
| 4 | 1 | never | never | 0 % | 2.5 |
| 4 | 2 | under 0.5 s | never | 86 / 86 / 86 % | 7.7 |
| 4 | 3 | under 0.5 s | 1.5 s | 100 / 100 / 100 % | 9.8 |
| 6 | 3 | never | never | 48 / 48 / 48 % | 18.2 |

Times count from the last possible start. In all these runs every phone was connected to every other over some path.
- **Loss of 5 %** (3 phones, budget 1): 70 / 72 / 79 %. Links that drop shuffle the slots.
- **Full stack** (messaging, 150 seeds, budget 1): 47 not fully linked after 1 min and the same 47 after 10 min, all with L and M
  opened to H. In all 47 a text each way between L and M was delivered over H, in 0.8 s at most.

**With the duplicate-close fault of the Pixel** (`duplicate-close-measurement.md`), modeled for every phone: when a phone closes the
link it opened as `Duplicate`, all links of that pair drop 4.1 s later.

| Phones | Budget | p50 | p95 | after 10 min | link deaths per run |
|---|---|---|---|---|---|
| 3 | 1 | 1.5 s | 14.5 s | 95 % | 2.1 |
| 3 | 2 | 3.0 s | 9.5 s | 100 % | 3.2 |
| 4 | 2 | 6.0 s | 11.5 s | 99 % | 5.7 |
| 4 | 3 | 4.5 s | 10.5 s | 100 % | 6.3 |

## What a missing pair loses
Texts go over the third phone (ADR-038). What needs a direct link does not work: the bytes of a file (ADR-023) and verifying a person
(ADR-013), although the two phones may lie side by side. Typing is not shown either.

## Not in the simulation
A phone knows a neighbor's address only if it opened a link to it once, and addresses change. A phone with a free slot then opens a link to a
neighbor it already has, which is a duplicate again. With a budget of one a full ring has no free slot; with more there is nearly always
one. So with the fault above, a larger budget may cost a link for a few seconds after every address change, for as long as the
phones are together. How many connections each chipset holds is not measured either.

## Options
| Option | Pros | Cons |
|---|---|---|
| A. Keep 1 | nothing new | a third of all groups of three miss a pair for good; no group of four is complete |
| B. 3 in the foreground, as §8.6 plans, after the duplicate-close fix (recommended) | three and four phones always link; no new rule | needs the measurement and the fix first |
| C. 2 now, without the fix | three phones always link, also with the fault modeled | the repeated link deaths above, not measured |
| D. H takes the link of L or M over to free its slot | would do with 1 for three phones (not built, not simulated) | breaks "the lower `PeerId` keeps its link", which both sides decide without a round trip; H must know that L and M are not linked; no help for four |

## Proposal
B. In the big device test: variants A and B of `duplicate-close-measurement.md`, then three phones with a budget of 3 for 30 min, counting links that drop
and pairs that are missing. The change itself is one number, the default of `LinkBudget.central`.

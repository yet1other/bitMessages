# protocol area notes

## Decisions
- 2026-12-04: Message 3 is repeated until a transport packet of the responder opens; the restart rule of ADR-030 is
  removed. Decided 2026-12-08: `docs/architecture/adr/030-amendment-message-3-confirmation.md`.
- Delivered: the only path is `Inbox.receive` → `DeliveryEvent.Acked` → `DeliveryReducer.acked` → `markDelivered`.
- 2026-12-08 (P2): owed acks go out again on two triggers: a new session (`peerReachable`) and a Ready link gone
  that carried a DELIVERY_ACK without a hop ack (all owed acks of that peer from `pending_ack`). The row is still
  deleted only on the hop ack (ADR-028). No transport or mesh change needed: `SessionSendResult.Sent.link` says where
  each ack went. After review: `Inbox.linksChanged()` on every emission of `links` compares the in-flight entries with
  the whole Ready set (`readyLinks()`, the value the mesh picks from); a `Sent` on a link no longer Ready resends at
  once; each recorded ack is checked again after 5 s, because `links` is conflated. This also bounds `acksInFlight`.
- 2026-12-08 (P2): an ack refused by the session layer is counted per reason (`InboxCounters.acksNotSentBackpressure`,
  `acksNotSentNoRoute`, `acksNotSentNoSession`) and not retried before M3. NoRoute and NoSession follow every ordinary
  loss of the last link, so only Backpressure is a signal on its own in a device run (re-review finding 7).
- 2026-12-08 (P2): `SimNode` derives the identity keys from the seed (test code). A sim seed now reproduces a run.
- 2026-12-08 (P2): the Timeline is kept in time order (insert after every entry of the same or an earlier time).
  Link steps come from `LinkManager.linkUps` with their own `atMs`: `<atMs>:<Phase>/<role>/L<link id>`;
  LinkUpPhase.Ready is `LinkReady` (the old `LinkUp` is the link entering the Ready set and stays).
- 2026-12-09 (P3, ADR-031 item 3): `DeliveryState.linkAcks` counts, per link, hop-ack timeouts of packets written
  to a link from which no hop ack at all has arrived (any hop ack on the link, any packet or epoch, stops the
  count). The last 32 links are kept; the maximum and the count of links that ended with such timeouts and no hop
  ack cover the whole run. Stats: `noHopAckTimeoutsOpen`, `noHopAckTimeoutsMax`, `noHopAckLinksEnded`. Counting
  only; `DeliveryEvent.HopAcked` now carries the link.
- 2026-12-09 (P3): two more counters for N of check C. Timeouts in a row since the link's last hop ack
  (`hopAckTimeoutsInARowOpen`, `hopAckTimeoutsInARowMax`): the link that worked and then stopped. Write-to-hop-ack
  latency of every hop-acked packet, also one whose attempt the timeout requeued (`hopAckLatencyMaxMs`,
  `hopAckLatencyUnder1s`, `hopAckLatency1to5s`, `hopAckLatency5to10s`, `hopAckLatencyOver10s`). Write times of the
  last 512 packets without a hop ack are kept. The times are read with the monotonic clock when `DefaultMessaging`
  collects `mesh.written` and `mesh.hopAcks`, so they include a few ms of collection delay.
- 2026-12-09 (P3 review): `LinkAckStats.recent` is ordered by last update. When full it evicts, least recently
  updated first: an ended link, then a live link with no timeout run open, then any link. A long-lived link in a run
  of timeouts survives newer healthy links. `hopAckLatencyUnmeasured` counts the samples the buckets miss: write
  times evicted before their hop ack (the slowest acks under sustained load) and hop acks collected before their
  Written.
- Race: `mesh.written` and `mesh.hopAcks` are collected by two coroutines, so a HopAcked can reach the delivery
  engine before its Written. Delivery is correct in either order. The latency keeps the last 64 such hop acks
  (`HopAckLatency.ackedEarly`); their Written then counts as unmeasured and leaves no write time. The fix at the
  source (stamping the time in the mesh's `onWritten`) is in the radio area; not requested.
- Limit: the "Open" values (`noHopAckTimeoutsOpen`, `hopAckTimeoutsInARowOpen`) look at kept links not yet ended.
  A link whose loss was never reported to the delivery engine (the conflated `links` flow: {} → {L1} → {} can
  reach the collector as nothing) stays open until it is evicted (it must be the least recently updated, and no
  ended link left to evict first). Its value can overstate "Open" for that long; the "Max" values are not affected.
- 2026-12-12 (M3 1.3): every announce we send has its own `announceSeq` (ADR-033 §2 read literally), also the 15 s
  ones. Receivers drop an equal sequence as a duplicate, so a peer that went and came back would never see us join
  again, and a lost first announce would be repaired only by ANNOUNCE_REQUEST. It costs one `setting` write
  (`announce_seq`) per announce, and none without a Ready link.
- 2026-12-12 (M3 1.3): `LiveStream` counts a peer in the area when a Ready link names it and a verified announce (or
  live message) of it came while it has one, until 10 s after the last link closed (`LiveFeed.LEFT_AFTER_MS`). The link hint is not authenticated: the count is a display value.
- 2026-12-12 (M3 1.3): `isKnownPeer` = the user sent a message in the private chat (`KnownPeers`). Contacts and
  verified keys have no storage yet. It reads `ChatDao.peersUserWroteTo()` (a mark on the chat) at start, so deleting
  the messages does not forget the peer. Announce pins live in memory only: the `PeerId` is a hash of the keys.
- 2026-12-13: a missed DELIVERY_ACK (30 s, with a path) waits 5 s, 15 s, 60 s, then 5 min before the resend
  (`Delivery.ackTimeouts`; a reachability change or a new session starts it again). After one, the entry is `overdue`
  until acked: overdue entries share 4 of the 16 window slots per peer, so they cannot keep newer texts out. A timeout
  without a path counts for nothing. Those 4 slots go to the overdue entries with the fewest attempts: in enqueue order,
  8 entries never acked and a reconnect every minute starved a text that had missed one ack (review 2026-12-13).
  First attempts use the full window and `overdue` is in memory only, so entries never acked delay a new text once when
  they are new and again after every app start: about 30 s for each 16 of them (31 s for 16, 61 s for 32, 122 s for 64).
  M4 should store the mark. "Retry now" does not exist yet (M4):
  it must clear `held` and `ackTimeouts`, not `overdue`.
- 2026-12-13 (docs/drafts/adr-035-amendment-unknown-reactions.md): the decoder skips a reaction entry this build does
  not know (1..64 B of valid UTF-8); the rest of the set is applied and the event acked. Only broken structure is
  Malformed. The skipped text is never stored or logged, only counted. Rule for new payloads: never answer "I do not
  know this value" with Malformed, it makes an older build block a newer one's event.

- 2026-12-15 (M3 3.5, review fixes, Ruslan): out of range = no path at all. Until 3.4 a peer counts as reachable over
  relays for 3 min after its last authenticated packet (one that opened, or the handshake that made it); a claimed
  sender never counts. A session ends when neither a link nor the directory shows the peer and nothing opened for
  3 min. `LinkPeerDirectory` names only peers with a Ready link. `send()` may start a handshake over hops to any peer
  the directory does not call out of range. The loss of the last link still ends a handshake without a session.
- 2026-12-15: `doubt` comes from the delivery reducer (`DeliveryEffect.Doubt`) on a hop-ack or DELIVERY_ACK timeout;
  `SessionManager` keeps its bounds (60 s, not heard within 30 s, no link).
- 2026-12-15: handshake answers (ADR-030 amendment, Ruslan): `AnswerCap` 16, then 8/s for the phone; each ingress link
  has two shares, 4 then 2/s each, one for the requests it relays and one for its neighbour's own; relayed requests
  leave 8 to direct neighbours. Answers go only on the ingress link (`MeshRouter.sendDirected(..., via)`). The
  per-sender relayed reads limit is kept per ingress link. At most 256 strangers in `sessions`.
- 2026-12-15: message 1 and message 3 repeats, the retry and the fallback are spread by 25 % each way from the app's
  `RandomBytes` (`SessionManager.NO_JITTER` in tests keeps exact times).
- 2026-12-15: `Inbox.onHopAck(ids, epoch)` settles owed DELIVERY_ACKs and read marks only on the epoch of the session
  that sealed them; a relay's epoch-0 ack settles nothing (ADR-028 amendment).
- 2026-12-15: `Messaging.nearby` = established and a Ready link to the peer.
- 2026-12-17 (M8 step 5): `MeshRuntime.start()` and `stop()` go into one queue and run one after the other, so the last
  call wins. A start does not hold the queue: a stop behind it cancels it. Everything but the link manager is new per run.
- The link manager is kept over every run. The radio reports Bluetooth on or off only when it changes, so a new manager would
  never scan; and a stopped manager still hangs up a phone that connects late (the one radio command possible after a stop).
- Order of a stop: links close (2 s at most, we wait 2.1 s) while the stack still runs, then the run's coroutines are joined, then
  `DeliveryEngine.finish()` writes Sending back to Queued (0.2 s at most), then `SessionLayer.close()` zeroes the session keys.
- The Live pump belongs to the process, not to the run: what waits at a stop, and the last `AreaChanged(0)`, still arrive.
- 2026-12-17 (review of `stop()`): a text is stored and offered under `sendLock`; the end of a run takes the same lock and
  puts every `SENDING` row back to `QUEUED`. `SessionLayer.close()` also destroys handshakes in progress. The return of
  `stop()` does not mean a silent radio (the scan and the GATT server end a little later): the wipe cuts the radio first.
- 2026-12-17: where we are the peripheral a stop has no drain and no goodbye (`docs/areas/radio.md`). Queued texts lose
  nothing but time: without a hop ack they go back to `QUEUED` and out again after the next start (`StopStartSimTest`).

## Pitfalls
- A command channel whose owner is cancelled leaves its callers waiting. `SessionManager.commands` answers undelivered sends
  (`onUndeliveredElement`); do the same for any new channel with a reply.
- `LinkManager.state` is published before the effects of that step run. To wait for "stopped", collect it on the link manager's
  own dispatcher. The radio's hang-up itself has no answer: `stop()` returns when it was ordered.
- A READ has no timer and no sender to repeat it: whatever is sealed in a session the peer gave up must go again when the
  new session is established (`Inbox.sessionEstablished` drops the in-flight entries of other epochs). One phone can
  reset its session while the other keeps the link and the old keys (2026-12-13, found by the radio branch's timing).
- CryptoKit signs Ed25519 with randomness: a known-answer test can compare signature bytes only on the JVM. Verify the
  known signature and a fresh one instead.
- `chatSummaries().last_mine` is true for a chat without messages (a NULL sender from the outer join). Check `last_at`.
- Nothing on the mesh side may wait for the app's Live collector: a wait there fills the router's 64 broadcasts, then
  the 256 inbound frames, and stops the link readers with their hop acks and silence timers. `LiveQueue` is the place
  where Live waits (256 texts, 32 per sender; area changes merged past 256).
- A phone that starts third in `SimAir` may link only to the first one: put the phone under test in the middle.
- A failed Noise read ends the handshake object. Read a message that may be forged on `NoiseXxHandshake.copy()`.
- `TransportCipher.open` checks the nonce before the tag: `Replay` from one session says nothing about the others.
- Message 1 proves nothing. It must not end, replace or delay a handshake or a timer. A message 2 that decrypts proves
  nothing either before the ADR-029 check: anyone can answer a message 1.
- A link can change with no report of a loss, and the peer may have restarted (iPhone as peripheral). Never continue
  an unconfirmed handshake on the new link.
- Remove a pending answer when its message 3 completes it. Completing it twice repeats the keys from nonce 0.
- The two sides can end on different sessions when both initiate. Run
  `SessionConfirmationTest.bothSidesAlwaysEndOnOneSession` with more `ROUNDS` after a change to the handshake rules.
- "cannot reuse nonce" from BouncyCastle in a test with two peers in one process is not nonce reuse: the JVM provider
  shares one cipher, and one peer tried to open with that key and nonce just before the other sealed with it. Real reuse
  fails the test with "a key and nonce sealed twice" (`FakeMesh.checkNonce`).
- `FakeMesh.drop` on both sides also loses the packets of `assertWorks`.
- First contact makes two links (both phones connect as central); one closes as a duplicate while the session
  stays. Anything written to it and not hop-acked is lost with no session event. With 60 ms writes this hit the
  DELIVERY_ACK in 183-228 of each 600 seeds (seeds 1-1800, Delivered at ~31 s); in ~16 % of runs it also left the
  `pending_ack` row after Delivered (only the LINK_ACK was lost). `FirstContactAckTest` guards it.
- A `session.send` suspends for the session owner: a link drop handled meanwhile finds nothing in flight. Check the
  returned link against the Ready set right after it, with no suspension before the entry is recorded. Link ids are
  a counter and never return.
- `LinkManager.links` is a conflated StateFlow: {} → {L1} → {} can reach a collector as nothing. Never rely on the
  difference of two samples alone to see every link loss.
- Identity keys from `vault.createIdentity()` are random on every run even with a fixed sim seed. The PeerIds decide
  the duplicate link and who initiates, so a seeded sim with random keys is flaky. Use `SimNode`'s seeded keys.
- A fake session layer in a test must refuse a link that is not Ready (as the mesh does), or the Inbox's resend on a
  gone link loops (seen as an OutOfMemoryError).
- `linkUps` replays its last 64: collect it with the `atMs` of the event, never the time of collection.
- A working link nearly always has a hop ack within the first second: the session confirmation (ADR-030) is a
  transport packet the peer opens and hop-acks. So the ADR-031 counter stays 0 on a link that worked once and
  then stopped taking frames; it sees only links that never took one (the D6 pattern). In a sim test, make the
  peer refuse to open before the link comes up, not after.

- To check that the runtime calls the link manager, pass `SimNode(wrapLinks = ...)` and wrap the real link manager
  with `object : LinkManager by real`. The wrapper is made again on every `start()`, so a test can also check that
  a restart talks to the new link manager (`DebugToolsTest`).

- A test that restarts a `SessionManager` needs the shared-cipher workaround on the new one too
  (`clearSharedCipherAfterFailedOpens`); without it a run dies on "cannot reuse nonce" and the test hangs in wall time.
- A confirmation must not take from the claimed sender's own limit: messages 1 made up in a peer's name would hold
  back the real peer's session.
- Never `git checkout` a file inside a long background command: it ran after later edits and reverted them.
- An initiator must never drop keys whose message 3 went out (timeout, or a new attempt on a link change): the
  responder may already use them. They stay to open (`late`), and a packet that opens under them makes them the
  session without ending a newer attempt. Found by the confirmation fuzz once sessions outlived a lost link.
- Limit tests need numbers written out; a count computed from the constants moves with a mutant. Run the mutants
  against the whole module (script in the 3.5 report).
- `PeerId` order is unsigned: `PeerId(Long.MIN_VALUE)` is high, `PeerId(1)` is low.
- Late keys (review 3.5 second pass): open for `LATE_KEYS_MS` = 60 s from when they became late, set once and never
  moved by traffic; one set per peer, `MAX_LATE_KEYS` = 64 in all, the oldest dropped first. Dropped keys are zeroed
  with `TransportCipher.destroy()`. `MeshRuntime.stop()` zeroing every session key is ADR-039 work (finding 12).
- `SessionManager` has no default `RandomBytes`: a default of zeros made production lose the jitter while every test
  passed. The zero source (`NO_JITTER`) lives in protocol test code; the sims pass their seeded bytes.
- Over relays the peer's own hop ack of our DELIVERY_ACK or READ never comes back (R acks with epoch 0, the next hop's
  ack stays at R). So the owed rows stay until a new session; an entry without the session's hop ack goes again after
  `ACK_TIMEOUT_MS`, at most `Inbox.UNCONFIRMED_RESENDS` = 2 times. A relay that loses packets in a sim: wrap R's
  `LinkManager.send` for `TrafficClass.Relay` (forwards do not use `sendAwaitingHopAck`).
- ADR-030 amendment 2 item 8: after the 2 resends an owed DELIVERY_ACK or READ is done (`settle`, counter
  `acksGivenUp`); the sender's next copy recovers it. `MessageDao.insertIncoming` writes the `pending_ack` row again for
  a duplicate, so a mutant that only skips the in-memory ack survives; the sim needs no duplicate while the row is
  there (drop A's copies at R too), and the killing mutant drops the duplicate's row and ack together.
- An owed ack's resend carries only its own ids and read mark, with its own count; an id that a newer entry carries
  (a duplicate brought the row back) is left to that entry, also at a give-up (item 8 review, points 1 and 2).
- 3.6 decisions: `Sent.direct` (the peer's own link) decides whether an epoch-0 hop ack counts; a relayed Sent is
  sealed again at a new session. `Delivery.links` holds every link of an attempt; only the last drop requeues.
  Delivery's reachable set = Established sessions + the directory's reachable peers. After the last link drops, an
  entry waits for `DeliveryEvent.RouteChanged` (links left or a new one), with no timer.
- 3.6 retry times: `ackTimeoutMs(r) = min(30 s + 10 s * r, 120 s)`, `retryMs(attempts, r) = min(base + 10 s * r, 5 min)`
  with base 5, 5, 15, 60 s, then 5 min; r = relays the directory shows (ViaHops), 0 when not named. Hop-ack timeout
  stays per hop. The Inbox's owed-ack resend stays at 30 s.
- Review 3.6: `r` is capped at `MAX_RELAYS` = MAX_TTL - 1 = 6 first (announces are not trusted for it), so the ack timeout
  is at most 90 s in practice. `DeliveryState.goneLinks` keeps the last 64 dropped links: `Transmitted` can come after
  the `LinkDropped` of its own link, and such a link is no part of the attempt (none left: back to Queued).
- Sims: "exactly once" in the database cannot fail on a duplicate send (one row per message id). Count `NoiseTransport`
  in `wrapRouter` and bound it (`HopChainSimTest.counting`). Frames toward a relay are `TrafficClass.Flooded`, not
  `Directed`. A faster text retry does not show in a sim with no loss: the ack comes first.
- Out of range is no path for delivery even while the session layer keeps the session (heard within 3 min): the
  partition sim showed resends every 20 s and doubts every 60 s for 3 min before this.
- In the sims a phone that is central on its links does not take a second central (no link budgets before 3.7):
  place a joining relay next to peripherals.
- A given-up READ: `chat.read_owed` stays 1, `Inbox.givenUpReads` (memory, the marker only) holds it out of every send
  but one READ per new session. The 7 days count from the `received_at` of the message `read_up_to` names
  (`MessageDao.receivedAt`, wall clock), for every owed mark: owed while now - received_at < 7 d; older, a gone row
  or a null time clears `read_owed`. Known limits: a restart loses the marker, so the mark goes at the first session
  with its normal two resends (the 7 days still hold); a chat read more than 7 days after its last message arrived
  owes no READ at all.
- Gradle's file watcher can miss an edit made right before the build: a mutant then runs as "UP-TO-DATE" and seems to
  survive. Check that `compileAndroidMain` ran (`--console=plain`) before trusting a surviving mutant.
- A sim peer reached only over relays must have been heard first (in range, then `setInRange(false)`): an unknown
  peer is OutOfRange and `send()` starts no handshake.

## Open items
- When a duplicate link closes, one phone can see no Ready link for some ms. It resets its session, the other one keeps
  it, and messages wait up to 5 s for the fallback (simulation, also before this task). Reproduced with fixed keys:
  `TwoNodeSimTest.aDuplicateLinkClosedBeforeItsReplacementIsReadyKeepsTheSession` (seed 11, `@Ignore`d; about 18 of
  60 seeds on a reconnect). The link manager closes the losing duplicate while the winner is GattReady, not Ready.

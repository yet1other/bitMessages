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
  `acksNotSentNoRoute`, `acksNotSentNoSession`) and not retried before M3 (changed 2026-12-17). NoRoute and NoSession follow every ordinary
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
- ANNOUNCE 0x05 avatarSeed (ADR-055 §4) is `Announce.avatarSeed`, read by `AvatarSeedTlv`: another length is null, not malformed, so its limit is the
  largest TLV and the length is checked afterwards. The mesh passes the 3 bytes on unchecked; `LiveSender.avatarSeed` is where core:messaging hands them out.
- `AnnounceSchedule` reads `IdentityDao.own()` (nickname and avatar in one row): one write of both is one announce, two writes can be two. With nothing
  chosen it sends the default of the key.
- 2026-12-22 (W3 C, ADR-055 §7): `PeerWriter` (core:messaging/peer) is the one owner of what announces write. Announces are only offered (a full mailbox is a
  counted drop, the next announce makes up for it); rows, neighbours, timers and write results wait for room. One write per peer in flight, so the
  write channel is bounded by the 1 024 followed peers. It learns of new rows from a query of the peer ids, whoever made them. `last_seen` is the time of the last
  verified announce or Live message, not of a link. A refused or failed write waits for something newer. A sealed database ends it.
- 2026-12-23 (R2b): each queue of `SessionManager` has one written policy (the table in its KDoc). Timers, the newest links and doubts have their own
  way to the owner, so a full command queue cannot lose them. A payload that the inbox has no room for gets no hop ack: before, it was acked and lost.
  New sessions wait as the newest per peer. Drops are in `SessionCounters`. `PausingDispatcher` (SessionChannelsTest) holds the owner still to fill a queue.
- 2026-12-23: `Inbox.readsInFlight` is written before `session.send`, which can wait for the session owner, and taken back when the send did not put the mark
  on the way. A path or a session that comes meanwhile skips the mark and does not ask again, so a failed send then sends it once more (`readsSkipped`).
- 2026-12-17 (M3 3.4): the runtime's directory is `MeshPeerDirectory`; `LinkPeerDirectory` is gone (`SessionManager` without a
  directory goes by the links alone, tests only). An ack or READ refused with NoRoute or Backpressure waits in
  `Inbox.unsent`: it goes at the next link change or at a check while a link is Ready, and keeps its count of resends. One
  entry per peer, at most 256 ids (the rest is read from the database once those are through), pauses of 5 s to a minute,
  and one packet per peer in turn: a peer that takes nothing costs one refused send per check.
  `acksNotSentNoRoute` and `acksNotSentBackpressure` count every refused try, so one ack can count more than once.
- 2026-12-25 (files, ADR-049 amendment 1 part 4): the bytes of files are `TransferReducer` (state) and `BulkFileTransfer` (workers for the queue, the
  disk and the rows). The receiver leads. A window has one number: `owed` (dealt with, not granted again).
  Bytes are owed when their chunk is on the disk or their frame was dropped, and are granted only while a file is to come, so a sender that has not
  heard of a cancel or a full disk stops after its 16 KiB. A frame of an old link is never paid for on the new one.
- 2026-12-25 (files): each silence grants a whole window more, without a cap. The receiver cannot tell the bytes of lost frames from bytes that did not go
  yet, and a cap on what is granted let a transfer stand still for as long as the link lived. What waits for the disk has its own bound
  (`MAX_WAITING_CHUNKS`, counted as `overrun`).
- 2026-12-25 (files): FILE_OFFER has an eventId (0x8A) of its own, new for each offer, and DELIVERY_ACK names that, not the message. An ack may be
  owed for days, so whatever goes twice with another meaning needs another id.
- 2026-12-25 (files): two Ready links to one neighbor do not exist: the duplicate rule closes the loser in the step that makes the winner Ready, and
  both phones keep the same one (`FileTransferSimTest.withTwoLinksBothSidesUseTheSameOne`). The transfer needs no choice of its own.
- 2026-12-25 (files): no event of a transfer is lost in a full mailbox: all but the ticks wait for room, and the grants bound what waits. The word
  that a frame went to the radio is the exception (it comes from the writer): a tick fills the queue again after 10 s.
- 2026-12-25 (`MeshRuntime.stop`): `start()` and `stop()` go into one queue and run one after the other, so the last call wins. A start does not hold
  the queue: a stop behind it cancels it. `start()` returns before `mode` is Starting. Everything but the link manager is new per run.
- The link manager is kept over every run. The radio reports Bluetooth on or off only when it changes, so a new manager would never scan; and a
  stopped manager still hangs up a phone that connects late (the one radio command possible after a stop).
- Order of a stop: links close (2 s at most, we wait 2.1 s) while the stack still runs, then the run's coroutines are joined, then
  `DeliveryEngine.finish()` writes Sending back to Queued (0.2 s at most), then `SessionLayer.close()` zeroes the keys of sessions and handshakes, then
  what is still Sending is put back under `outboxLock`. A send asks for its first status under the same lock (`firstStatus`), so none stays Sending.
  A text behind a Bulk frame that never went (`onWritten` does not run) comes back this way too.
- Files at a stop: `FileOffers.detach` takes the transfer away, else orders pile up in the channel of the dead run. `attach` of the next run goes on with
  what comes here, from the last whole block on the disk; an own file goes on when its peer asks again over the new session.
- The Live pump belongs to the process, not to the run: what waits at a stop, and the last `AreaChanged(0)`, still arrive.
- The return of `stop()` does not mean a silent radio (the scan and the GATT server end a little later): the wipe cuts the radio first. A sealed database
  neither holds a stop nor lets a start reach the radio (`StopStartMediaSimTest`).
- 2026-12-26 (ADR-054 amendment): `DefaultIdentityRepository` starts and stops the mesh by `meshWish` (core:data/identity). Three answers, not two: what cannot be
  read is Keep, so a failed read neither starts nor stops. Refused keys and location off (Android 10 and 11) are Keep too.
- A process suspended in the 30 s wakes with the wait over, before the screen is told: a wait that ended late gives the screen 5 s more.
- `AreaChanged.stopped` names a peer that our own stop took out of the count: no "You left the area", and no "joined" when it is back within 5 min (memory only), but `markLeft` is written, so the next entry clears after 5 min away as always.
- Where we are the peripheral a stop has no drain and no goodbye (`docs/areas/radio.md`). Queued texts lose nothing but time (`StopStartSimTest`).

## Pitfalls
- Over relays an ack always goes 3 times, also with no loss (its hop ack never comes back). A bound on sealed packets must
  count acks and texts apart (`HopChainSimTest`).
- `TrafficClass.Relay` also carries relayed announces and live texts. A test that loses "what R forwards" must look at the
  recipient flag (`LossyRelaySimTest.forwarded`).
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
- `FakeCrypto` in the mesh tests did not feel a change of the last byte before 2026-12-22. A test that alters the end of a signed packet relies on its last mixing step.
- 2026-12-22: `MeshRouter.broadcasts` waits for its slowest collector, and every link with it: a collector must never suspend.
- 2026-12-22: A mutant or a bug that loops without a delay hangs `runTest` for ever, and no timeout stops it. Let the fake throw an `Error` after some thousand
  calls (`WatchedPeers`).
- 2026-12-23: `DeliveryProgress.delivering` (iOS stays awake for it, ADR-059) follows delivery's reachable set, so a peer that just went counts until its session is dropped (up to 3 min), and a parked event never does.
- 2026-12-23: Inbox under a failing database: a payload that is not stored is counted (`payloadsNotStored`) and not acked. What is owed is read
  through `owedRows` inside `owing(peer)`, which after a refused read sends everything owed again from the rows, with a growing pause; a job outside it that touches the
  database ends the app. What a hop ack settled is only written again (`settled`), never sent again: on a full disk each resend would get a hop ack that cannot be
  stored either, one a second, and over a relay the two resends of ADR-030 amendment 2, item 8, would start anew. In `DeliveryEngine` a failed read of the message to
  send counts as Backpressure (1 s), never as NoRoute, which would mean the message is gone.
- 2026-12-24: Two waits in the Inbox, both needed: `unsent` is for a send the route refused (ids in memory, tried on a link change and in a check), `owing` for
  rows the database refused to read. A refused read inside the check lets the `unsent` entry go, for `owing` sends everything again from the rows. Whoever reads
  `pending_ack` again and again must leave out `settling`: on a full disk settled rows stay, and each would go once more for its own hop ack.
- 2026-12-24: What one packet says has one time: the Inbox looks at the clock once and gives it to `DeliveryEvent.Acked` and to the read mark. Two looks made a
  text delivered 1 ms after its own reading. A simulation cannot show this, its clock stands still between two steps: use a clock that moves at each look.
- 2026-12-24 (ADR-048, edit): `outbox.attempts` of a text is 0 only while no send ever read its row: `outgoingForSend` marks it in the same transaction as
  the read, and nothing sets it back. An edit relies on it. So on a full disk the first try of a text waits (Backpressure) and does not go out unmarked.
- 2026-12-24: An edit of a text that is not Delivered is an Outbox row in state WAITING. Delivery must never learn of one (no timer, no airtime). The transaction
  that stores Delivered, or the read mark that makes it READ, releases it. The transactions exclude each other by themselves; `outboxLock` is for the order in
  which delivery hears of them: without it the `Cancelled` of a newer edit could come before the `Enqueued` of the one it closed, which then stays open.
- 2026-12-24: `PeerCapabilities.features` is one Int: bits 0-7 are chatFeatures (0x01), bits 8 and up moreFeatures (0x02). Go through its constants, a bit number of
  an ADR is not the constant. A wrong 0x02 costs only its own bits.
- 2026-12-24: A sim with fixed pauses did not hit an edit between the read of a text and its send. A gate in the DAO (`wrapMessages`) does (`EditSimTest`).
- 2026-12-24 (ADR-049): A MEDIA_PART does not say what it is a part of. The Outbox kind does (PHOTO_PART), and picks the capability bit. A new kind of content in
  parts needs its own, or its parts go to a peer that never got the message.
- 2026-12-24 (ADR-049): EDIT with an empty text is valid on the wire. Whether it is applied depends on the target, which only the database knows (`applyPeerEdit`).
- 2026-12-24 (text first): The delivery window sends messages and events before parts of media, and at most `PART_WINDOW` parts at once. Delivery learns what is a part
  from `Enqueued`, `SendNow` and `Restored`; new code that queues parts must say so, or an album fills the window again. The link already writes small packets
  between the fragments of a part, so core:mesh needed no change. Measured with ten photos of 100 KB, 60 ms a write: 8.7 s before, 1.5 s after for a
  text 0.1 s behind the album (its ten messages go first), under 0.5 s for later ones. The album is not slower.
- 2026-12-25: A send reads `stack` AFTER its rows are written (`deliveryNow`). `build` sets the stack and then reads the Outbox, so one of the two always finds the
  rows; a stack read before the write can miss both, and the message waits for the next start.
- 2026-12-25: Parts refused for lack of space come again under the backoff: at most 2 overdue ones per 30 s to a peer, about 0.5 KB/s, for up to 72 h.
- 2026-12-25 (files, ADR-049): `FileOffers` decides nothing by itself: `FileDao` does, in one transaction with the event for the peer, and FileOffers tells delivery and
  the `FileTransfer` under `outboxLock`. A try is known by its offer AND its stored name: an accept after a cancel has the same offer and another name, a
  Send again of the sender the same name and another offer. What a transfer reports must carry both (`FileJob`), or a late chunk counts for the new try.
- 2026-12-25 (files): An accept in state WANTED without `event_id` means "the user said yes, but there is no room": the peer is not asked before the check of
  every `VoiceParts.EXPIRY_CHECK_MS` finds some. An offer counts as over by its state, not by the clock: the check uses `VoiceClock`, which ignores a clock set ahead.
  `FileDao.accept` and `MessageFile.canAskAgain` follow the same row (`withdrawn`); a broken file that ended stays BROKEN with `withdrawn = 1`.
- 2026-12-25: Two simulated phones whose wall clocks are 72 h apart do not talk. A sim of the 72 h moves both, and lets the offer arrive late to get two ends.
- 2026-12-25 (files): the cipher of Java keeps one instance per thread and refuses the key and nonce of the call before. A chunk that goes twice in a row
  (a full queue, an accept that goes back) must go through `ChunkSealer`, which keeps the last frame and
  seals again after other calls when Java refuses. Which cipher object a call gets is not known, so no memory of our own is enough.
- 2026-12-25 (files): right after the first session two phones may close a duplicate link. An accept from before is asked again on the link that stays,
  and up to 10 chunks go twice: a test that counts chunks waits 5 s first.
- 2026-12-25 (files): `Impairment.loss` is for each write, and a chunk is 6 of them at 182 B: 0.004 loses about 1 chunk in 40, 0.014 about 1 in 12.
- 2026-12-25 (ADR-060): `Blocks` never lacks a peer that `blocked_peer` has: a block is in memory before the row, an unblock after it. Memory is for the fast
  answer (inbox, nearby, sends), the transaction decides. Everything that goes to a peer must use the session of `SessionPastBlocks`, not the raw one.
- 2026-12-25 (ADR-060): Sends write their rows and tell delivery under `outboxLock`, or a block could cancel an entry before delivery hears that it exists. A new
  kind of send goes through `sending`. A start waits for a send that holds the lock.
- 2026-12-25 (ADR-060): For a blocked sender the entry goes between SENT and QUEUED for 72 h, as with a peer that is away. A test must not expect SENT all the time.
- 2026-12-26 (ADR-013): who is near is `SessionLayer.bound` and `InboundPayload.bound`, never `hops == 0`, `neighbors` or `neighborLinks`: any phone on the way can
  change a hop count or name another neighbor. LINK_BIND carries the nonce the sender GOT on the link; the receiver compares it with the one it SENT on the ingress
  link. It ends in `SessionManager` and never reaches the inbox. A receiver that does not see the link yet gives no hop ack, so it comes again (5 s, 4 tries).
  A phone that also copies the LINK_HELLOs passes; there the person who compares the check code is the defence.
- 2026-12-26 (ADR-013): `Verifier` lives as long as the process, its rules are in `VerifyReducer`. An event of a neighbor may be dropped (the phone that scans asks
  again after 3 s), every other one goes through `take` or `surely`. V, codes and numbers have a `toString` of their own; do not log a state or an event as text.
- 2026-12-26: LINK_BIND is one more sealed packet per phone and new link. A sim that counts sealed packets counts it, and it moved the luck of the seeds: links that
  reopen under loss or duplicates are as many as before (150 seeds each way), but at other seeds. `FirstContactAckTest` meets its lost ack at 40 ms per write, not at 60 any more.
- 2026-12-26: The links, their nonces and the packets reach `SessionManager` by different ways, so a right LINK_BIND can be ahead of what the phone sees. It is hop-acked
  only when it is taken or can never be right (hops, old epoch, malformed, another nonce on a link that is known); else the peer sends it again. A `Reach` in the
  mailbox can be older than the bind: compare with `neighborLinks.value`, not with the event.
- 2026-12-26: The check code is PBKDF2-HMAC-SHA512, 200 000 rounds, password `bitmessage/check-code/1` + the two whole fingerprints in byte order, salt V, first 4 bytes. About
  0.2 s on the JVM, 0.07 s on Apple: only in the flows, for the one question that is shown and once per scan. cryptography-kotlin takes the password as UTF-8 text on the
  JVM and has no PBKDF2 for CryptoKit, hence `pbkdf2Sha512` of our own.
- 2026-12-26: In a simulation lost acks alone never let a message wait for its second backoff: each ack timeout calls `doubt`, the new session releases what waits. Lose the
  handshakes too. A test that hangs on a link that stays up must wait for the link, not pick a seed; `SimNode` gives the link manager a random source of its own.
- 2026-12-26: `stop()` ends only when the link manager is down (it asks again every 2.1 s); a start behind it waits. `VoiceClock` is one per process.

## Open items
- When a duplicate link closes, one phone can see no Ready link for some ms. It resets its session, the other one keeps
  it, and messages wait up to 5 s for the fallback (simulation, also before this task). Reproduced with fixed keys:
  `TwoNodeSimTest.aDuplicateLinkClosedBeforeItsReplacementIsReadyKeepsTheSession` (seed 11, `@Ignore`d; about 18 of
  60 seeds on a reconnect). The link manager closes the losing duplicate while the winner is GattReady, not Ready.

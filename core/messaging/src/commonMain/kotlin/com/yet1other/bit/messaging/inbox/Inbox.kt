package com.yet1other.bit.messaging.inbox

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.Sha256
import com.yet1other.bit.database.block.PeerBlocked
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.failure.UntilStored
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.failure.databasePauseMs
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.NewIncoming
import com.yet1other.bit.database.message.AlbumPlace
import com.yet1other.bit.database.message.NewMedia
import com.yet1other.bit.database.message.NewPhoto
import com.yet1other.bit.database.message.PartResult
import com.yet1other.bit.database.message.PeerPart
import com.yet1other.bit.database.message.PeerDelete
import com.yet1other.bit.database.message.PeerEdit
import com.yet1other.bit.database.message.PeerReactions
import com.yet1other.bit.database.message.PeerReactionsResult
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.messaging.delivery.DeliveryLimits
import com.yet1other.bit.messaging.file.FileOffers
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.messaging.photo.PhotoContent
import com.yet1other.bit.messaging.voice.VoiceParts
import com.yet1other.bit.protocol.InboundPayload
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Receiver counters of architecture §9.3 (delivery part). */
data class InboxCounters(
    val messagesReceived: Long = 0,
    val duplicateMessagesReceived: Long = 0,
    val acksSent: Long = 0,
    val acksReceived: Long = 0,
    val malformedPayloads: Long = 0,
    /** Times the owed acks went out again because a link that carried one without a hop ack was gone. */
    val acksResentOnLinkDrop: Long = 0,
    /** Acks and READs sent again because no hop ack of the session came within the end-to-end timeout. */
    val acksResentUnconfirmed: Long = 0,
    /** Acks and READs counted as done after those resends (ADR-030 amendment 2, item 8); the sender recovers. */
    val acksGivenUp: Long = 0,
    /**
     * Tries to send an ack or READ that the session layer refused, by reason; one may count more than once. NoRoute and
     * NoSession follow every ordinary loss of the last link to a peer; Backpressure (a full link queue) does not.
     */
    val acksNotSentBackpressure: Long = 0,
    val acksNotSentNoRoute: Long = 0,
    val acksNotSentNoSession: Long = 0,
    /** Read marks sent riding on a DELIVERY_ACK, and as a READ packet of their own. */
    val readMarksOnAcks: Long = 0,
    val readsSent: Long = 0,
    val readMarksReceived: Long = 0,
    /**
     * Reaction sets that came before the message they react to: held for [Inbox.EARLY_REACTION_HOLD_MS], then
     * applied when it came, or dropped (time out, or more than [Inbox.MAX_EARLY_REACTIONS] held).
     */
    val earlyReactionsHeld: Long = 0,
    val earlyReactionsApplied: Long = 0,
    val earlyReactionsDropped: Long = 0,
    /** Entries of peers' reaction sets this build does not know as emoji: left out, the rest applied and acked. */
    val unknownReactionsSkipped: Long = 0,
    /** Peers' edits that changed a text, and those that did not: an older version, or no text of that peer here (any more). */
    val editsApplied: Long = 0,
    val editsIgnored: Long = 0,
    /** Parts of peers' voice notes stored, copies and unfit ones left out, and parts that came before their message (not acked). */
    val partsStored: Long = 0,
    val partsIgnored: Long = 0,
    val partsBeforeTheirMessage: Long = 0,
    /** Voice notes made whole by their last part, and those whose parts did not match their size and SHA-256 (dropped). */
    val mediaCompleted: Long = 0,
    val mediaBroken: Long = 0,
    /** Parts of a broken note, mostly after its 72 h wait: not stored, not acked. */
    val partsLate: Long = 0,
    /** Parts of photos that came while this phone had too little free space: not stored, not acked. */
    val partsWithoutSpace: Long = 0,
    /** What peers said about files, and what of it changed nothing: an old one, another offer, a file that is gone or whole. */
    val fileEventsApplied: Long = 0,
    val fileEventsIgnored: Long = 0,
    /** Payloads the database did not take: nothing of them is stored and they are not acked, so the sender sends them again. */
    val payloadsNotStored: Long = 0,
    /** Every database call that failed here, those payloads and tries again included. Nothing else counts as one. */
    val databaseFailures: Long = 0,
    /** Payloads of blocked peers (ADR-060): not stored, not acked. */
    val payloadsOfBlocked: Long = 0,
    /** VERIFY payloads dropped because they did not come over the peer's own proven link. */
    val verifyNotNear: Long = 0,
)

/**
 * The receiving side of architecture §3.1 / ADR-009: a PRIVATE_MESSAGE is stored with its pending ack in one
 * transaction, and only then acked. Duplicates (same message id) are acked again and shown once. Acks are
 * batched (≤ 32 ids, flushed after 200 ms). A `pending_ack` row is deleted only when the DELIVERY_ACK carrying
 * it was hop-acked, i.e. the sender opened it (ADR-028); until then it goes out again whenever the peer is
 * reachable (a new session) and whenever the link it was written to is gone, so an ack lost with a link is not
 * lost, also when the session stays. DELIVERY_ACKs go to the delivery engine.
 *
 * Read marks (ADR draft 2026-12-11) go only to a peer whose capabilities have READ, and the same way: the chat's
 * mark is owed until a packet carrying it is hop-acked. It rides on a DELIVERY_ACK when one is going, and goes as
 * a READ of its own otherwise, [READ_DELAY_MS] after the chat was read. A mark received names an own message the
 * peer has, so it also acks that message.
 *
 * A reaction set for a message not on this phone yet (the mesh can reorder) is acked and held in memory for
 * [EARLY_REACTION_HOLD_MS], newest version per reactor and message, at most [MAX_EARLY_REACTIONS]; it is applied
 * when that message arrives and dropped after that. A process death loses what is held.
 *
 * TYPING is taken only over a direct link (hops 0) and kept for [TYPING_TIMEOUT_MS] unless renewed; a message from
 * the peer or its stop ends it at once.
 *
 * A database that refuses (a full disk) ends no job here. What a peer sends again is not acked; what it does not (its read
 * mark, an early reaction, already acked) and what a hop ack settled is written later ([UntilStored]); the acks and the mark owed to a
 * peer are read again later ([owing]).
 */
class Inbox internal constructor(
    private val scope: CoroutineScope,
    private val session: SessionLayer,
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val wall: WallClock,
    /**
     * The Ready links now: the same value the mesh picks a link from (`LinkManager.links`). A link id is a local
     * counter: once it left this set it never comes back.
     */
    private val readyLinks: () -> Set<LinkId>,
    /** Now for a voice note's 72 h: [com.yet1other.bit.messaging.voice.VoiceClock] in the runtime. */
    private val voiceNow: () -> Long = { wall.nowEpochMs() },
    /** Stores a peer's read mark with its time ([com.yet1other.bit.messaging.delivery.DeliveryEngine.peerRead]). May throw when the database refuses. */
    private val applyRead: suspend (PeerId, MessageId, Long) -> Unit,
    /** This phone has room for one more part of a photo ([com.yet1other.bit.media.space.FreeSpace]). Texts and voice notes are not asked about. */
    private val hasRoom: () -> Boolean = { true },
    /** The user blocks this peer. The transactions decide for themselves: a block may come while a payload is handled. */
    private val isBlocked: (PeerId) -> Boolean = { false },
    /** What peers say about files. */
    private val files: FileOffers,
    /** VERIFY_REQUEST, CONFIRM and REJECT that came over the peer's own proven link. */
    private val verify: (PeerId, InnerPayload) -> Unit = { _, _ -> },
    /** To delivery: an ack received, or this phone's own entries a peer's delete made pointless. */
    private val toDelivery: (DeliveryEvent) -> Unit,
) {
    private val owed = Channel<Pair<PeerId, MessageId>>(Channel.UNLIMITED)

    /** A DELIVERY_ACK or READ on the way: the ack ids and the read mark it carries (either may be empty). */
    private class AckInFlight(
        val peer: PeerId,
        val ids: List<MessageId>,
        val read: MessageId?,
        val link: LinkId,
        val epoch: Int,
        /** Times it went again because no hop ack of the session came ([UNCONFIRMED_RESENDS]). */
        val resends: Int,
    )

    /**
     * DELIVERY_ACK packets on the way, by packet id, each on a link that was Ready when it was recorded. Confined
     * to [scope]. Bounded by the links: an entry whose link is gone is removed at the next [linksChanged].
     */
    private val acksInFlight = HashMap<Long, AckInFlight>()

    /**
     * What found no way out (NoRoute, or a full queue) while its session stays: one entry per peer, the one served last at
     * the end. A link change tries it, and while some link is Ready also a check every [GONE_LINK_CHECK_MS], less and less
     * often: a link that came before the entry was made changes nothing any more. Only peers with a session are here:
     * NoSession drops the entry, for a new session sends everything owed.
     */
    private val unsent = LinkedHashMap<PeerId, Unsent>()
    private var unsentCheck: Job? = null

    private class Unsent {
        /** Ack ids with their resends so far, at most [MAX_UNSENT_IDS]. None of them is in [acksInFlight]. */
        val ids = LinkedHashMap<MessageId, Int>()

        /** More is owed in the database than [ids] may hold: read it when they are through. */
        var more = false

        /** The resends so far of the read mark that waits; null = none does. */
        var read: Int? = null

        /** Checks between two tries, and those left until the next. */
        var pause = 1
        var wait = 1

        val isEmpty: Boolean get() = ids.isEmpty() && !more && read == null
    }

    /** For tests: the ids kept in memory for [peer], and those whose rows are still to be deleted. */
    internal fun settlingIds(peer: PeerId): Int = settling[peer]?.ids?.size ?: 0
    internal fun unsentIds(peer: PeerId): Int = unsent[peer]?.ids?.size ?: 0

    /** The read mark on the way to each peer, from before its [send] (then in some entry of [acksInFlight]): not sent again meanwhile. */
    private val readsInFlight = HashMap<PeerId, MessageId>()

    /**
     * Peers whose mark was to go while it was in [readsInFlight]. If that send then fails, the mark goes once more: what asked
     * for it (a path, a session) does not ask again.
     */
    private val readsSkipped = HashSet<PeerId>()

    /**
     * READs given up after their resends (ADR-030 amendment 2, item 8): at most one per peer, the newest. They stay owed
     * in the database (`chat.read_owed`) with no timer and go once more at each new session with the peer, never on a
     * path change or with an ack. Only this marker is in memory: the 7 days ([GIVEN_UP_READ_KEPT_MS]) count from the
     * `received_at` of the message the mark names ([owedMark]), so they hold across a restart.
     */
    private val givenUpReads = HashMap<PeerId, MessageId>()

    /** Peers seen with READ in their capabilities, so a mark owed to one goes as soon as it has the bit. */
    private var readPeers = emptySet<PeerId>()
    private val mutableCounters = MutableStateFlow(InboxCounters())
    val counters: StateFlow<InboxCounters> = mutableCounters.asStateFlow()

    private val mutableTyping = MutableStateFlow<Set<PeerId>>(emptySet())

    /** Peers typing to this phone now. The runtime keeps only those still nearby. */
    val typing: StateFlow<Set<PeerId>> = mutableTyping.asStateFlow()
    private val typingTimeouts = HashMap<PeerId, Job>()

    /** Early reaction sets by target and reactor, oldest first, each with its drop timer. Confined to [scope]. */
    private val early = LinkedHashMap<Pair<MessageId, PeerId>, Pair<PeerReactions, Job>>()

    /** Peers whose owed acks and mark wait to be read again after a failure; true: their given-up READ too. */
    private val owedLater = HashMap<PeerId, Boolean>()

    /** Peers with a READ on its way or in the pause after one; true when the mark moved again since. */
    private val readsGoing = HashMap<PeerId, Boolean>()

    /** Peers' read marks with their time: a mark is sent once. A newer one covers the ones before it. */
    private val peerReads = UntilStored<PeerId, Pair<MessageId, Long>>(scope, "store a peer's read mark", ::countFailure) { peer, (mark, at) ->
        applyRead(peer, mark, at)
    }

    /** Early reaction sets whose message is here now. They were acked when they came. */
    private val earlyApplied = UntilStored<Pair<MessageId, PeerId>, PeerReactions>(scope, "store an early reaction", ::countFailure) { _, set ->
        val result = try {
            messages.applyPeerReactions(set, oweAck = false)
        } catch (_: PeerBlocked) {
            null // Not again: it is no refusal of the database.
        }
        if (result == PeerReactionsResult.Applied) {
            mutableCounters.update { it.copy(earlyReactionsApplied = it.earlyReactionsApplied + 1) }
        }
    }

    /**
     * What hop acks settled, and the rows of acks given up: only the write is tried again, no packet goes for it. A full disk refuses
     * each of these writes, so a resend would go round, hop ack after hop ack, for as long as it is full. What to write is in [settling],
     * and each part leaves it once it is written.
     */
    private val settled = UntilStored<PeerId, Unit>(scope, "settle what was owed", ::countFailure) { peer, _ ->
        val left = settling[peer] ?: return@UntilStored
        val ids = left.ids.toList()
        if (ids.isNotEmpty()) messages.deletePendingAcks(peer.toBytes(), ids.map { it.toBytes() })
        left.ids -= ids.toSet()
        for (read in left.reads.toList()) {
            messages.readMarkSent(peer.toBytes(), read.toBytes())
            left.reads -= read
            // Only now: until its row says so the mark still looks owed.
            if (readsInFlight[peer] == read) readsInFlight.remove(peer)
            if (givenUpReads[peer] == read) givenUpReads.remove(peer)
        }
        if (left.ids.isEmpty() && left.reads.isEmpty()) settling.remove(peer)
    }

    /**
     * What [settled] has not written yet, by peer: these rows still look owed. As sets, so bounded by the rows owed, however often and in
     * whatever batches the peer makes us ack them. An id that is owed anew ([owe]) leaves it.
     */
    private val settling = HashMap<PeerId, Settling>()

    private class Settling {
        val ids = HashSet<MessageId>()
        val reads = HashSet<MessageId>()
    }

    init {
        scope.launch { session.received.collect { receive(it) } }
        scope.launch { batchAcks() }
        scope.launch {
            session.capabilities.collect { all ->
                val now = all.filterValues { it.has(PeerCapabilities.READ) }.keys
                (now - readPeers).forEach { owing(it) { sendOwedRead(it) } }
                readPeers = now
            }
        }
    }

    /** This phone set a new read mark in its chat with [peer]: it goes soon, on an ack if one is going; at most one READ a second. */
    fun readMarked(peer: PeerId) {
        scope.launch {
            if (peer in readsGoing) {
                readsGoing[peer] = true
                return@launch
            }
            readsGoing[peer] = false
            delay(READ_DELAY_MS)
            // The user scrolls: many marks a second, and the newest one stands for all before it.
            do {
                readsGoing[peer] = false
                owing(peer) { sendOwedRead(peer) }
                delay(READ_PAUSE_MS)
            } while (readsGoing[peer] == true)
            readsGoing.remove(peer)
        }
    }

    private fun countFailure() = mutableCounters.update { it.copy(databaseFailures = it.databaseFailures + 1) }

    private fun countBlocked() = mutableCounters.update { it.copy(payloadsOfBlocked = it.payloadsOfBlocked + 1) }

    /** Stores what a payload carries and owes its ack; the ack comes last, so nothing that is not stored is acked. */
    private suspend fun storing(store: suspend () -> Unit) {
        val stored = databaseCall("store a payload", ::countFailure) {
            try {
                store()
            } catch (_: PeerBlocked) {
                countBlocked()
            }
        }
        if (stored.isFailure) {
            mutableCounters.update { it.copy(payloadsNotStored = it.payloadsNotStored + 1) }
        }
    }

    /** The database refused a read of what is owed ([owedRows]); [owing] tries again. Any other exception is not its business. */
    private class NotRead(cause: Throwable) : Exception(cause)

    private suspend fun <T> owedRows(read: suspend () -> T): T =
        databaseCall("read what is owed", ::countFailure, read).getOrElse { throw NotRead(it) }

    /**
     * Sends what is owed to [peer]. The rows say what that is, so after a failed read everything goes again from them, later, with a
     * growing pause; the peer takes an ack it already had for a copy. [givenUp]: [work] sends the given-up READ too.
     */
    private suspend fun owing(peer: PeerId, attempt: Int = 0, givenUp: Boolean = false, work: suspend () -> Unit) {
        try {
            work()
        } catch (_: NotRead) {
            val waits = owedLater[peer]
            owedLater[peer] = givenUp || waits == true
            if (waits != null) return
            scope.launch {
                delay(databasePauseMs(attempt))
                val given = owedLater.remove(peer) == true
                owing(peer, attempt + 1, given) {
                    sendOwed(peer)
                    if (given) sendGivenUpRead(peer)
                }
            }
        }
    }

    /**
     * Hop acks: a DELIVERY_ACK the sender opened is done, its `pending_ack` rows go. Only an ack with the [epoch] of the
     * session that sealed it says so: a relay's custody ack (epoch 0) only means that the relay has the packet, which it
     * may still lose (ADR-028 amendment), so the packet stays owed and goes again with the next session or link change.
     */
    fun onHopAck(packetIds: List<Long>, epoch: Int) {
        scope.launch {
            for (id in packetIds) {
                val ack = acksInFlight[id] ?: continue
                if (epoch == 0 || epoch != ack.epoch) continue
                acksInFlight.remove(id)
                settle(ack.peer, ack.ids, ack.read)
            }
        }
    }

    /**
     * No hop ack after the last resend: the `pending_ack` rows of [ack] go and its read mark waits in [givenUpReads]. What another entry
     * in [acksInFlight] still carries is left to that entry (a duplicate brought the row back while this one was on the way).
     */
    private suspend fun giveUp(ack: AckInFlight) {
        val carried = acksInFlight.values
        ack.read?.takeIf { read -> carried.none { it.read == read } }?.let { read ->
            if (readsInFlight[ack.peer] == read) readsInFlight.remove(ack.peer)
            givenUpReads[ack.peer] = read // the newest replaces an older one
        }
        val ids = ack.ids - carried.flatMap { it.ids }.toSet()
        if (ids.isNotEmpty()) settle(ack.peer, ids, read = null)
    }

    /** [ids] and [read] are not owed any more, whenever the database takes that. */
    private suspend fun settle(peer: PeerId, ids: List<MessageId>, read: MessageId?) {
        unsent[peer]?.ids?.keys?.removeAll(ids.toSet())
        val left = settling.getOrPut(peer) { Settling() }
        left.ids += ids
        read?.let { left.reads += it }
        settled.put(peer, Unit)
    }

    /** An ack of [id] goes to [peer] soon; its row is stored. A copy of the peer owes it anew: an earlier hop ack no longer takes the row. */
    private suspend fun owe(peer: PeerId, id: MessageId) {
        settling[peer]?.ids?.remove(id)
        owed.send(peer to id)
    }

    /**
     * The read mark owed to [peer] while now − `received_at` of its message < [GIVEN_UP_READ_KEPT_MS] (Ruslan,
     * 2026-12-15). Older, or its message gone or without a time: no longer owed (`read_owed` cleared), null.
     */
    private suspend fun owedMark(peer: PeerId): MessageId? {
        val (mark, receivedAt) = owedRows {
            messages.owedReadMark(peer.toBytes())?.let { it to messages.receivedAt(peer.toBytes(), it) }
        } ?: return null
        if (receivedAt == null || wall.nowEpochMs() - receivedAt >= GIVEN_UP_READ_KEPT_MS) {
            // Refused: the next look finds it too old again.
            databaseCall("forget an old read mark", ::countFailure) { messages.readMarkSent(peer.toBytes(), mark) }
            givenUpReads.remove(peer)
            return null
        }
        return MessageId.of(mark)
    }

    /** The given-up READ of [peer] if it is still the owed mark ([owedMark]); else the marker goes. */
    private suspend fun givenUpRead(peer: PeerId): MessageId? {
        val given = givenUpReads[peer] ?: return null
        if (owedMark(peer) != given) {
            givenUpReads.remove(peer) // settled, expired, or a newer mark is owed: that one goes the normal way
            return null
        }
        return given
    }

    /** The peer has a path again: send every ack it is still owed (they survive restarts in the database). */
    fun peerReachable(peer: PeerId) {
        scope.launch { owing(peer) { sendOwed(peer) } }
    }

    /**
     * A new session with [peer] ([epoch]). What was sealed in another one and not hop-acked may never open there: it is
     * no longer on the way, and everything owed goes again with the new keys. The link may have stayed, so
     * [linksChanged] does not cover this.
     */
    fun sessionEstablished(peer: PeerId, epoch: Int) {
        scope.launch {
            forget(acksInFlight.filterValues { it.peer == peer && it.epoch != epoch })
            unsent.remove(peer) // all of it is owed and goes below
            owing(peer, givenUp = true) {
                sendOwed(peer)
                sendGivenUpRead(peer)
            }
        }
    }

    /** A given-up READ goes once in each new session, with no resend: its give-up comes 30 s later. */
    private suspend fun sendGivenUpRead(peer: PeerId) {
        sendableGivenUpRead(peer)?.let { sendRead(peer, it, UNCONFIRMED_RESENDS) }
    }

    private suspend fun sendableGivenUpRead(peer: PeerId): MessageId? = givenUpRead(peer)?.takeIf {
        session.capabilities.value[peer]?.has(PeerCapabilities.READ) == true && !onTheWay(peer, it)
    }

    private fun onTheWay(peer: PeerId, mark: MessageId): Boolean =
        (readsInFlight[peer] == mark).also { if (it) readsSkipped += peer }

    private fun forget(lost: Map<Long, AckInFlight>) {
        lost.keys.forEach(acksInFlight::remove)
        lost.values.forEach { if (it.read != null && readsInFlight[it.peer] == it.read) readsInFlight.remove(it.peer) }
    }

    /**
     * The Ready set changed. A DELIVERY_ACK written to a link that is gone and not hop-acked may be lost, and when
     * the session stays (a duplicate link closed) no new session sends it again: every peer that had one on a gone
     * link is sent all its owed acks now. A peer without a session gets NoSession here and its acks at the next
     * session. The whole set is compared, not the difference of two samples: a link that came and went between
     * two samples of the conflated `links` flow is caught too.
     */
    fun linksChanged() {
        scope.launch {
            resendFromGoneLinks()
            unsent.values.forEach { it.pause = 0 }
            resendUnsent(unsent.keys.toList())
            checkUnsent()
        }
    }

    /** One packet per peer in turn, so a peer with much to send does not use up the room of the others. */
    private suspend fun resendUnsent(peers: List<PeerId>) {
        if (readyLinks().isEmpty()) return // the next link change comes here again
        val turns = ArrayDeque(peers)
        while (true) {
            val peer = turns.removeFirstOrNull() ?: return
            val entry = unsent.remove(peer) ?: continue
            unsent[peer] = entry // now the one served last
            // Until it says otherwise: a refused read lets the entry go, for [owing] sends everything again from the rows.
            var result: SessionSendResult? = SessionSendResult.NoSession
            owing(peer, givenUp = entry.read != null) { result = sendUnsent(peer, entry) }
            when (result) {
                is SessionSendResult.Sent -> turns.addLast(peer)
                SessionSendResult.Backpressure, SessionSendResult.NoRoute -> {
                    entry.pause = (entry.pause * 2).coerceIn(1, MAX_UNSENT_PAUSE)
                    entry.wait = entry.pause
                }
                SessionSendResult.NoSession -> if (unsent[peer] === entry) unsent.remove(peer)
                // Something may have come while this one looked.
                null -> if (!entry.isEmpty) turns.addLast(peer) else if (unsent[peer] === entry) unsent.remove(peer)
            }
        }
    }

    /** Sends one packet of what waits in [entry]; null when nothing does any more. What is refused comes back to the list. */
    private suspend fun sendUnsent(peer: PeerId, entry: Unsent): SessionSendResult? {
        if (entry.ids.isEmpty() && entry.more) {
            entry.more = false
            // Without those that are settled: on a full disk their rows stay, and would come here again and again.
            val rows = owedRows { messages.pendingAcks(peer.toBytes()) }.map(MessageId::of).filter { it !in settling[peer]?.ids.orEmpty() }
            keepIds(entry, notInFlight(peer, rows), resends = 0)
        }
        val resends = entry.ids.values.firstOrNull() ?: entry.read ?: return null
        val ids = entry.ids.entries.filter { it.value == resends }.take(InnerPayload.MAX_ACK_IDS).map { it.key }
        entry.ids.keys.removeAll(ids.toSet())
        val read = if (entry.read == resends) {
            entry.read = null
            owedRead(peer)
        } else {
            null
        }
        if (ids.isNotEmpty()) return sendAck(peer, ids, read, resends)
        // A given-up READ is here only when its one send in this session was refused.
        val mark = read ?: sendableGivenUpRead(peer) ?: return null
        return sendRead(peer, mark, resends)
    }

    private fun notInFlight(peer: PeerId, ids: List<MessageId>): List<MessageId> {
        val carried = acksInFlight.values.filter { it.peer == peer }.flatMapTo(HashSet()) { it.ids }
        return ids.filter { it !in carried }
    }

    private fun keepIds(entry: Unsent, ids: List<MessageId>, resends: Int) {
        for (id in ids) {
            val had = entry.ids[id]
            if (had == null && entry.ids.size >= MAX_UNSENT_IDS) {
                entry.more = true
                return
            }
            entry.ids[id] = minOf(had ?: resends, resends) // a new ack of the same message starts its own count
        }
    }

    private fun keepUnsent(peer: PeerId, ids: List<MessageId>, read: Boolean, resends: Int) {
        val entry = unsent.getOrPut(peer, ::Unsent)
        keepIds(entry, notInFlight(peer, ids), resends)
        if (read) entry.read = minOf(entry.read ?: resends, resends)
        checkUnsent()
    }

    private fun checkUnsent() {
        if (unsentCheck?.isActive == true) return
        unsentCheck = scope.launch {
            while (unsent.isNotEmpty() && readyLinks().isNotEmpty()) {
                delay(GONE_LINK_CHECK_MS)
                unsent.values.forEach { it.wait-- }
                resendUnsent(unsent.filterValues { it.wait <= 0 }.keys.toList())
            }
        }
    }

    private suspend fun resendFromGoneLinks() {
        val ready = readyLinks()
        val lost = acksInFlight.filterValues { it.link !in ready }
        if (lost.isEmpty()) return
        forget(lost)
        mutableCounters.update { it.copy(acksResentOnLinkDrop = it.acksResentOnLinkDrop + 1) }
        lost.values.map { it.peer }.distinct().forEach { peer -> owing(peer) { sendOwed(peer) } }
    }

    /**
     * Sends again what [ack] carried and is still owed, with its own count (item 8 review, point 1): rows added later
     * have their own entries. Ids or a read mark that another entry carries are left to it. False when nothing went.
     */
    private suspend fun resend(ack: AckInFlight, resends: Int): Boolean {
        val pending = owedRows { messages.pendingAcks(ack.peer.toBytes()) }.map(MessageId::of).toSet()
        val ids = notInFlight(ack.peer, ack.ids).filter { it in pending }
        val read = ack.read?.let { mark -> owedRead(ack.peer)?.takeIf { it == mark } }
        when {
            ids.isNotEmpty() -> sendAck(ack.peer, ids, read, resends)
            read != null -> sendRead(ack.peer, read, resends)
            else -> return false
        }
        return true
    }

    /** Sends what [peer] is owed. After a refusal the rest waits too: it would be refused as well. */
    private suspend fun sendOwed(peer: PeerId) {
        val ids = owedRows { messages.pendingAcks(peer.toBytes()) }.map(MessageId::of)
        if (ids.isEmpty()) return sendOwedRead(peer)
        val read = owedRead(peer)
        for (from in ids.indices step InnerPayload.MAX_ACK_IDS) {
            val rest = ids.subList(from, ids.size)
            val result = sendAck(peer, rest.take(InnerPayload.MAX_ACK_IDS), read.takeIf { from == 0 })
            if (result is SessionSendResult.Sent) continue
            if (result != SessionSendResult.NoSession) keepUnsent(peer, rest, read = false, resends = 0)
            return
        }
    }

    /** The read mark owed to [peer], if it has READ and the mark is not already on the way. */
    private suspend fun owedRead(peer: PeerId): MessageId? {
        if (session.capabilities.value[peer]?.has(PeerCapabilities.READ) != true) return null
        val mark = owedMark(peer) ?: return null
        if (givenUpReads[peer] == mark) return null // given up: only at a new session
        return mark.takeIf { !onTheWay(peer, it) }
    }

    private suspend fun sendOwedRead(peer: PeerId) {
        owedRead(peer)?.let { sendRead(peer, it, resends = 0) }
    }

    private suspend fun receive(payload: InboundPayload) {
        if (isBlocked(payload.from)) return countBlocked()
        when (val decoded = InnerPayload.decode(payload.inner)) {
            is Decoded.Malformed -> {
                mutableCounters.update { it.copy(malformedPayloads = it.malformedPayloads + 1) }
                Log.w(TAG, "malformed inner payload: ${decoded.reason}")
            }
            is Decoded.Ok -> when (val inner = decoded.value) {
                is InnerPayload.PrivateMessage -> {
                    typing(payload.from, false)
                    storing { store(payload, inner) }
                    inner.readUpTo?.let { read(payload.from, it) }
                }
                is InnerPayload.DeliveryAck -> {
                    mutableCounters.update { it.copy(acksReceived = it.acksReceived + 1) }
                    val now = wall.nowEpochMs() // one time for the acks and the mark: see DeliveryEvent.Acked
                    toDelivery(DeliveryEvent.Acked(inner.messageIds, payload.from, now))
                    inner.readUpTo?.let { read(payload.from, it, now) }
                }
                is InnerPayload.Reactions -> storing { react(payload, inner) }
                is InnerPayload.Delete -> storing { delete(payload, inner) }
                is InnerPayload.Read -> read(payload.from, inner.readUpTo)
                // Over a relay it would come late and cost the mesh airtime: a relayed one is dropped.
                is InnerPayload.Typing -> if (payload.hops == 0) typing(payload.from, inner.typing)
                is InnerPayload.MediaMessage -> {
                    typing(payload.from, false)
                    storing { storeMedia(payload, inner) }
                    inner.readUpTo?.let { read(payload.from, it) }
                }
                is InnerPayload.MediaPart -> storing { part(payload, inner) }
                is InnerPayload.Edit -> storing { edit(payload, inner) }
                is InnerPayload.FileOffer -> {
                    typing(payload.from, false)
                    storing { offer(payload, inner) }
                    inner.readUpTo?.let { read(payload.from, it) }
                }
                is InnerPayload.FileEvent -> storing { fileEvent(payload, inner) }
                // From anywhere else it proves nothing, and nobody is told (ADR-013).
                is InnerPayload.VerifyRequest, is InnerPayload.VerifyConfirm, is InnerPayload.VerifyReject -> if (payload.bound) {
                    verify(payload.from, inner)
                } else {
                    mutableCounters.update { it.copy(verifyNotNear = it.verifyNotNear + 1) }
                }
            }
        }
    }

    private suspend fun store(payload: InboundPayload, message: InnerPayload.PrivateMessage) {
        val now = wall.nowEpochMs()
        val sender = payload.from.toBytes()
        val chat = chats.ensurePrivateChat(sender, now)
        val inserted = messages.insertIncoming(
            NewIncoming(
                messageId = message.messageId.toBytes(),
                chatId = chat,
                sender = sender,
                senderSeq = message.senderSeq,
                sentAtMs = message.sentAtMs,
                receivedAtMs = now,
                body = message.text,
                hops = payload.hops,
                replyTo = message.replyTo?.toBytes(),
            ),
            // §6.3: min(sent_at, received_at), never before an earlier message of the same sender.
            sortKey = { previous -> maxOf(minOf(message.sentAtMs, now), previous ?: Long.MIN_VALUE) },
        )
        mutableCounters.update {
            if (inserted) it.copy(messagesReceived = it.messagesReceived + 1)
            else it.copy(duplicateMessagesReceived = it.duplicateMessagesReceived + 1)
        }
        // Committed: now the ack may go (architecture §8.3).
        owe(payload.from, message.messageId)
        if (inserted) applyEarly(message.messageId, payload.from)
    }

    /** The message is stored now: the reaction set that came before it goes on it. Acked when it came: no second ack. */
    private suspend fun applyEarly(message: MessageId, from: PeerId) {
        val (set, timer) = early.remove(message to from) ?: return
        timer.cancel()
        earlyApplied.put(message to from, set)
    }

    /** A voice note or a photo (ADR-040 amendment 1, ADR-049): stored as its message, its parts come as events of their own. Again: it waits anew. */
    private suspend fun storeMedia(payload: InboundPayload, message: InnerPayload.MediaMessage) {
        val now = wall.nowEpochMs()
        val sender = payload.from.toBytes()
        val chat = chats.ensurePrivateChat(sender, now)
        val inserted = messages.insertIncomingMedia(
            NewIncoming(
                messageId = message.messageId.toBytes(),
                chatId = chat,
                sender = sender,
                senderSeq = message.senderSeq,
                sentAtMs = message.sentAtMs,
                receivedAtMs = now,
                body = message.photo?.caption.orEmpty(),
                hops = payload.hops,
                replyTo = message.replyTo?.toBytes(),
            ),
            NewMedia(
                mime = message.mime,
                size = message.size,
                parts = message.parts,
                sha256 = message.sha256,
                codec = message.voice?.codec,
                durationMs = message.voice?.durationMs,
                waveform = message.voice?.waveform?.let { levels -> ByteArray(levels.size) { levels[it].toByte() } },
                photo = message.photo?.let { photo ->
                    NewPhoto(photo.width, photo.height, photo.blurhash, photo.album?.let { AlbumPlace(it.id, it.index, it.count) })
                },
            ),
            sortKey = { previous -> maxOf(minOf(message.sentAtMs, now), previous ?: Long.MIN_VALUE) },
        )
        mutableCounters.update {
            if (inserted) it.copy(messagesReceived = it.messagesReceived + 1)
            else it.copy(duplicateMessagesReceived = it.duplicateMessagesReceived + 1)
        }
        owe(payload.from, message.messageId)
        if (inserted) applyEarly(message.messageId, payload.from)
    }

    /** The offer of a file: its message. A later one of the same message starts the file anew ([FileOffers.offered]). */
    private suspend fun offer(payload: InboundPayload, offer: InnerPayload.FileOffer) {
        val now = wall.nowEpochMs()
        val sender = payload.from.toBytes()
        val inserted = files.offered(
            NewIncoming(
                messageId = offer.messageId.toBytes(),
                chatId = chats.ensurePrivateChat(sender, now),
                sender = sender,
                senderSeq = offer.senderSeq,
                sentAtMs = offer.sentAtMs,
                receivedAtMs = now,
                body = offer.caption.orEmpty(),
                hops = payload.hops,
                replyTo = offer.replyTo?.toBytes(),
            ),
            offer,
            sortKey = { previous -> maxOf(minOf(offer.sentAtMs, now), previous ?: Long.MIN_VALUE) },
        )
        mutableCounters.update {
            if (inserted) it.copy(messagesReceived = it.messagesReceived + 1)
            else it.copy(duplicateMessagesReceived = it.duplicateMessagesReceived + 1)
        }
        owe(payload.from, offer.eventId)
        if (inserted) applyEarly(offer.messageId, payload.from)
    }

    /** Acked also when it changes nothing: an old one, or one about a file that is gone here. */
    private suspend fun fileEvent(payload: InboundPayload, event: InnerPayload.FileEvent) {
        val applied = files.apply(payload.from, event)
        mutableCounters.update { if (applied) it.copy(fileEventsApplied = it.fileEventsApplied + 1) else it.copy(fileEventsIgnored = it.fileEventsIgnored + 1) }
        owe(payload.from, event.eventId)
    }

    /**
     * A part of a voice note or a photo: stored and acked in one transaction. One that is not stored is not acked ([PartResult]), so the
     * sender's Outbox sends it again and never shows a note as Delivered that is not whole here.
     */
    private suspend fun part(payload: InboundPayload, part: InnerPayload.MediaPart) {
        val now = wall.nowEpochMs()
        val result = messages.applyPeerPart(
            PeerPart(
                partId = part.partId.toBytes(),
                messageId = part.messageId.toBytes(),
                sender = payload.from.toBytes(),
                index = part.index,
                data = part.data,
                receivedAtMs = now,
            ),
            Sha256::hash,
            PhotoContent::isPhoto,
            staleUpToMs = voiceNow() - VoiceParts.PERIOD_MS,
            hasRoom = hasRoom,
        )
        mutableCounters.update {
            when (result) {
                PartResult.Stored -> it.copy(partsStored = it.partsStored + 1)
                PartResult.Complete -> it.copy(partsStored = it.partsStored + 1, mediaCompleted = it.mediaCompleted + 1)
                PartResult.Broken -> it.copy(partsStored = it.partsStored + 1, mediaBroken = it.mediaBroken + 1)
                PartResult.Ignored, PartResult.Refused -> it.copy(partsIgnored = it.partsIgnored + 1)
                PartResult.Late -> it.copy(partsLate = it.partsLate + 1)
                PartResult.NoMessage -> it.copy(partsBeforeTheirMessage = it.partsBeforeTheirMessage + 1)
                PartResult.NoSpace -> it.copy(partsWithoutSpace = it.partsWithoutSpace + 1)
            }
        }
        if (result == PartResult.Broken) Log.w(TAG, "content in parts did not match its message or is no clean photo: dropped")
        if (result.acked) owe(payload.from, part.partId)
    }

    /**
     * A peer's reaction set: stored if it is newer, acked either way, so the peer stops resending it. One for a
     * message not here yet is held until it comes.
     */
    private suspend fun react(payload: InboundPayload, reactions: InnerPayload.Reactions) {
        if (reactions.skipped > 0) mutableCounters.update { it.copy(unknownReactionsSkipped = it.unknownReactionsSkipped + reactions.skipped) }
        val set = PeerReactions(
            eventId = reactions.eventId.toBytes(),
            target = reactions.target.toBytes(),
            reactor = payload.from.toBytes(),
            version = reactions.version,
            emoji = reactions.emoji,
            receivedAtMs = wall.nowEpochMs(),
        )
        if (messages.applyPeerReactions(set) == PeerReactionsResult.NoMessage) hold(reactions.target, payload.from, set)
        owe(payload.from, reactions.eventId)
    }

    private fun hold(target: MessageId, reactor: PeerId, set: PeerReactions) {
        val key = target to reactor
        val older = early[key]
        if (older != null && older.first.version >= set.version) return // a resend, or a set it replaced
        older?.second?.cancel()
        early.remove(key)
        if (older == null) mutableCounters.update { it.copy(earlyReactionsHeld = it.earlyReactionsHeld + 1) }
        if (early.size >= MAX_EARLY_REACTIONS) {
            val oldest = early.keys.first()
            early.remove(oldest)?.second?.cancel()
            mutableCounters.update { it.copy(earlyReactionsDropped = it.earlyReactionsDropped + 1) }
        }
        early[key] = set to scope.launch {
            delay(EARLY_REACTION_HOLD_MS)
            if (early.remove(key) != null) mutableCounters.update { it.copy(earlyReactionsDropped = it.earlyReactionsDropped + 1) }
        }
    }

    /**
     * A peer's delete for everyone: removes only that peer's own messages, remembers the rest so they are not shown
     * if they arrive later, drops this phone's reaction events on them, and acks it.
     */
    private suspend fun delete(payload: InboundPayload, delete: InnerPayload.Delete) {
        val result = messages.applyPeerDelete(
            PeerDelete(delete.eventId.toBytes(), payload.from.toBytes(), delete.targets.map(MessageId::toBytes), wall.nowEpochMs()),
        )
        if (result.cancelled.isNotEmpty()) toDelivery(DeliveryEvent.Cancelled(result.cancelled.map(MessageId::of)))
        files.deleted(result.removed.map(MessageId::of))
        owe(payload.from, delete.eventId)
    }

    /**
     * A peer's new text for a message it wrote (ADR-048 §4). Acked also when it changes nothing. One for a message not here is not
     * held: the peer sends it once the message is Delivered, so the message was deleted.
     */
    private suspend fun edit(payload: InboundPayload, edit: InnerPayload.Edit) {
        val applied = messages.applyPeerEdit(
            PeerEdit(
                edit.eventId.toBytes(), edit.target.toBytes(), payload.from.toBytes(), edit.version, edit.text.ifEmpty { null }, wall.nowEpochMs(),
                caption = edit.text.takeIf { it.encodeToByteArray().size <= PhotoLimits.MAX_CAPTION_BYTES },
            ),
        )
        mutableCounters.update { if (applied) it.copy(editsApplied = it.editsApplied + 1) else it.copy(editsIgnored = it.editsIgnored + 1) }
        owe(payload.from, edit.eventId)
    }

    /** [peer] read up to [mark]: it has that message, so the mark acks it too, and the read status is stored. */
    private suspend fun read(peer: PeerId, mark: MessageId, now: Long = wall.nowEpochMs()) {
        mutableCounters.update { it.copy(readMarksReceived = it.readMarksReceived + 1) }
        toDelivery(DeliveryEvent.Acked(listOf(mark), peer, now))
        peerReads.put(peer, mark to now)
    }

    private fun typing(peer: PeerId, typing: Boolean) {
        typingTimeouts.remove(peer)?.cancel()
        if (!typing) return mutableTyping.update { it - peer }
        mutableTyping.update { it + peer }
        typingTimeouts[peer] = scope.launch {
            delay(TYPING_TIMEOUT_MS)
            typingTimeouts.remove(peer)
            mutableTyping.update { it - peer }
        }
    }

    private suspend fun batchAcks() {
        while (true) {
            val first = owed.receiveCatching().getOrNull() ?: return
            val batch = LinkedHashMap<PeerId, MutableList<MessageId>>()
            batch.getOrPut(first.first) { mutableListOf() } += first.second
            withTimeoutOrNull(ACK_FLUSH_MS) {
                while (batch.values.all { it.size < InnerPayload.MAX_ACK_IDS }) {
                    val (peer, id) = owed.receive()
                    batch.getOrPut(peer) { mutableListOf() } += id
                }
            }
            batch.forEach { (peer, ids) ->
                owing(peer) {
                    val read = owedRead(peer)
                    ids.distinct().chunked(InnerPayload.MAX_ACK_IDS).forEachIndexed { i, chunk ->
                        sendAck(peer, chunk, read.takeIf { i == 0 })
                    }
                }
            }
        }
    }

    private suspend fun sendAck(peer: PeerId, ids: List<MessageId>, read: MessageId?, resends: Int = 0): SessionSendResult =
        send(peer, InnerPayload.encode(InnerPayload.DeliveryAck(ids, read)), ids, read, resends)

    private suspend fun sendRead(peer: PeerId, mark: MessageId, resends: Int): SessionSendResult =
        send(peer, InnerPayload.encode(InnerPayload.Read(mark)), emptyList(), mark, resends)

    /** Sends a DELIVERY_ACK (ack [ids], maybe a [read] mark) or a READ (no ids) and tracks it until its hop ack. */
    private suspend fun send(peer: PeerId, payload: ByteArray, ids: List<MessageId>, read: MessageId?, resends: Int): SessionSendResult {
        if (read != null) {
            // Before the send, which can wait for the session owner: the read timer or an ack meanwhile finds it on the way.
            readsInFlight[peer] = read
            readsSkipped -= peer
        }
        val result = try {
            session.send(peer, payload)
        } catch (e: Throwable) { // also a cancellation
            takeBack(peer, read)
            throw e
        }
        if (result is SessionSendResult.Sent) {
            unsent[peer]?.let { // there is a way again: the rest goes at the next check
                it.ids.keys.removeAll(ids.toSet())
                it.pause = 1
                it.wait = 0
            }
            mutableCounters.update {
                it.copy(
                    acksSent = it.acksSent + if (ids.isEmpty()) 0 else 1,
                    readMarksOnAcks = it.readMarksOnAcks + if (read != null && ids.isNotEmpty()) 1 else 0,
                    readsSent = it.readsSent + if (ids.isEmpty()) 1 else 0,
                )
            }
            if (result.link !in readyLinks()) {
                // The link went while we waited for the session owner (or before the links collector saw it):
                // send again. The mesh picks only from the Ready set, and a gone link id never comes back, so
                // this ends.
                mutableCounters.update { it.copy(acksResentOnLinkDrop = it.acksResentOnLinkDrop + 1) }
                sendOwedAgain(peer, skipped = takeBack(peer, read))
            } else if ((session.establishedPeer(peer)?.epoch ?: result.epoch) != result.epoch) {
                // A new session came while we waited: [sessionEstablished] may have run before this entry exists.
                sendOwedAgain(peer, skipped = takeBack(peer, read))
            } else {
                // No suspension between the check and the record: if the link goes after this, the Ready set
                // changes after it. `links` is conflated, though: a set equal to the one the collector saw last
                // (the link came and went) emits nothing. So the entry is checked again after
                // [GONE_LINK_CHECK_MS] in any case; that also bounds acksInFlight.
                result.packetIds.forEach { acksInFlight[it] = AckInFlight(peer, ids, read, result.link, result.epoch, resends) }
                scope.launch {
                    delay(GONE_LINK_CHECK_MS)
                    if (result.packetIds.any { it in acksInFlight }) resendFromGoneLinks()
                    // Only a relay's custody ack (epoch 0) came, or none: the relay may have lost it. A DELIVERY_ACK
                    // comes again with the sender's next copy, a READ never would: both go again on the sender's
                    // end-to-end timeout (review 3.5 finding 14). Over relays the peer's own hop ack never reaches
                    // us, so after [UNCONFIRMED_RESENDS] it counts as done and its rows and read mark go (ADR-030
                    // amendment 2, item 8): the sender's next copy of the message gets a fresh DELIVERY_ACK, and
                    // the next READ or `readUpTo` covers this one.
                    delay(DeliveryLimits.ACK_TIMEOUT_MS - GONE_LINK_CHECK_MS)
                    val stale = acksInFlight.filterKeys { it in result.packetIds }
                    if (stale.isNotEmpty()) {
                        forget(stale)
                        if (resends < UNCONFIRMED_RESENDS) {
                            stale.values.distinct().forEach { ack ->
                                owing(ack.peer) {
                                    if (resend(ack, resends + 1)) {
                                        mutableCounters.update { it.copy(acksResentUnconfirmed = it.acksResentUnconfirmed + 1) }
                                    }
                                }
                            }
                        } else {
                            stale.values.distinct().forEach { ack -> giveUp(ack) }
                            mutableCounters.update { it.copy(acksGivenUp = it.acksGivenUp + 1) }
                        }
                    }
                }
            }
        } else {
            // NoSession: the next session sends everything owed. The others go again with [unsent]: the sender may have
            // our ack already (an earlier copy), and then no copy of its message comes to ask for another one.
            if (result != SessionSendResult.NoSession) keepUnsent(peer, ids, read != null, resends)
            mutableCounters.update {
                when (result) {
                    SessionSendResult.Backpressure -> it.copy(acksNotSentBackpressure = it.acksNotSentBackpressure + 1)
                    SessionSendResult.NoRoute -> it.copy(acksNotSentNoRoute = it.acksNotSentNoRoute + 1)
                    SessionSendResult.NoSession -> it.copy(acksNotSentNoSession = it.acksNotSentNoSession + 1)
                    is SessionSendResult.Sent -> it
                }
            }
            if (takeBack(peer, read)) {
                scope.launch {
                    owing(peer, givenUp = true) {
                        sendOwedRead(peer)
                        sendGivenUpRead(peer)
                    }
                }
            }
        }
        // The rows stay in pending_ack until the hop ack (onHopAck); peerReachable and linksChanged send them
        // again meanwhile.
        return result
    }

    private fun sendOwedAgain(peer: PeerId, skipped: Boolean) {
        scope.launch {
            owing(peer, givenUp = skipped) {
                sendOwed(peer)
                if (skipped) sendGivenUpRead(peer)
            }
        }
    }

    /**
     * The send of [read] did not put it on the way: it is owed again. Not a newer mark that went meanwhile. True when
     * something asked for the mark during the send ([readsSkipped]).
     */
    private fun takeBack(peer: PeerId, read: MessageId?): Boolean {
        if (read == null || readsInFlight[peer] != read) return false
        readsInFlight.remove(peer)
        return readsSkipped.remove(peer)
    }

    companion object {
        /** How long a reaction set waits for the message it reacts to. */
        const val EARLY_REACTION_HOLD_MS = 5 * 60_000L

        /** Early reaction sets held at once; the oldest goes when another comes. */
        const val MAX_EARLY_REACTIONS = 64

        /** Ack ids kept in memory per peer for the next route: 8 full acks. The rest stays in the database until then. */
        const val MAX_UNSENT_IDS = 256

        /** The longest pause between two tries with no way out, in checks of [GONE_LINK_CHECK_MS]: a minute. */
        private const val MAX_UNSENT_PAUSE = 12

        private const val TAG = "Inbox"
        private const val ACK_FLUSH_MS = 200L

        /**
         * A new read mark waits this long for an ack to ride on: longer than [ACK_FLUSH_MS], so a message read as
         * it arrives (the chat is open) sends one DELIVERY_ACK with the mark, not an ack and a READ.
         */
        private const val READ_DELAY_MS = 400L

        /** Between two READs to one peer. */
        private const val READ_PAUSE_MS = 1_000L

        /** A typing peer that sent nothing more for this long has stopped (the sender renews every 10 s). */
        private const val TYPING_TIMEOUT_MS = 15_000L

        /** The hop-ack timeout of a message (ADR-028): a missed link loss delays an ack by at most this. */
        private const val GONE_LINK_CHECK_MS = 5_000L

        /** Resends of an ack or READ without a hop ack of the session, [DeliveryLimits.ACK_TIMEOUT_MS] apart. */
        const val UNCONFIRMED_RESENDS = 2

        /** A read mark is owed for this long after its message was received: 7 days (ADR-030 amendment 2, item 8). */
        const val GIVEN_UP_READ_KEPT_MS = 7 * 24 * 60 * 60_000L
    }
}

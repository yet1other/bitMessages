package com.yet1other.bit.transport

import com.yet1other.bit.common.state.StateOwner
import com.yet1other.bit.transport.link.LinkEvent
import com.yet1other.bit.transport.link.LinkManagerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** Owns every link: discovery, role choice, duplicate detection, reconnect, teardown (architecture §2.1). */
interface LinkManager : StateOwner<LinkManagerState, LinkEvent> {
    /** Ready links only. Each has its own bounded queues; a slow link never blocks another. */
    val links: StateFlow<Map<LinkId, LinkInfo>>

    /** Whole Mesh frames from Ready links. The manager consumes Control frames; Bulk frames are in [bulk]. */
    val inbound: Flow<InboundFrame>

    /**
     * Never suspends. [TrafficClass] picks the queue and its bound (architecture §8.5). [onWritten] runs when
     * the frame left the queue and went to the radio (the hop-ack timer starts then, ADR-028). Not for
     * [Channel.Bulk]: those need credit, see [sendBulk].
     */
    fun send(link: LinkId, channel: Channel, frame: ByteArray, cls: TrafficClass, onWritten: (() -> Unit)? = null): SendResult

    /**
     * [send] of the mesh packet [packetId] that the neighbor will hop-ack (ADR-028). From the end of its write until
     * a LINK_ACK names it or a packet written after it, the link closes after 10 s without an inbound frame
     * (architecture §8.1). For a fragmented packet use it for the last fragment only: the neighbor acks none before
     * it has them all. Never for a packet that gets no hop ack when all is well (handshakes, broadcasts).
     */
    fun sendAwaitingHopAck(link: LinkId, frame: ByteArray, packetId: Long, onWritten: (() -> Unit)? = null): SendResult

    /**
     * Queues [frames], the fragments of one large packet, all or none, behind every small frame of ours: a voice note or a
     * photo must not hold up a text. All or none, because a packet of which a part is refused is lost whole, and its other
     * fragments use up the air for nothing. [awaitedPacketId] is for the last frame, as in [sendAwaitingHopAck]; null = no
     * hop ack is waited for. [onWritten] gets the index of each frame as it is written.
     *
     * The default (for test doubles of other modules) sends them one by one.
     */
    fun sendWhole(link: LinkId, frames: List<ByteArray>, awaitedPacketId: Long?, onWritten: (Int) -> Unit): SendResult {
        frames.forEachIndexed { i, frame ->
            val result = if (awaitedPacketId != null && i == frames.lastIndex) {
                sendAwaitingHopAck(link, frame, awaitedPacketId) { onWritten(i) }
            } else {
                send(link, Channel.Mesh, frame, if (awaitedPacketId != null) TrafficClass.Directed else TrafficClass.Flooded) { onWritten(i) }
            }
            if (result != SendResult.Queued) return result
        }
        return SendResult.Queued
    }

    /**
     * Queues one opaque Bulk frame, a piece of a file, on a queue of 4 frames per link (ADR-049). Never suspends. Bulk
     * goes behind everything else; only other phones' relayed traffic lets one Bulk frame pass after each 4 KiB.
     *
     * A frame leaves the queue only within the total the neighbor granted with [grantBulk], and never with more than
     * [BULK_CREDIT_WINDOW_BYTES] sent that no credit has come back for, whatever was granted. Only the bytes of [frame]
     * count, on both sides. Without a grant frames wait for as long as the link lives.
     *
     * [onWritten] runs when the frame went to the radio: there is room for the next one. It never runs for a frame that
     * was queued or being written when the link ended, and a closing link sends no queued one; nothing of a link, neither frames nor credit, goes over to the next one.
     * [frame] must not be empty. The default (for test doubles of other modules) has no link.
     */
    fun sendBulk(link: LinkId, frame: ByteArray, onWritten: (() -> Unit)? = null): BulkSendResult = BulkSendResult.LinkGone

    /**
     * Lets the neighbor on [link] send [bytes] more of Bulk frames, and tells it the new total with LINK_CREDIT. False:
     * the link is not Ready, so nothing was granted and a new link needs a new grant. Never suspends. Only for a
     * neighbor that announced files: an older build drops the frame as malformed (its link stays).
     *
     * A grant cannot be lost here: the writer has no queue of credits but sends the newest total as soon as it can write.
     * One lost on the air is healed by the next, since each carries the total. If no other follows, the last total goes
     * out again in place of the LINK_KEEPALIVE of an idle link (after 20 s without a write of ours). On a link that is
     * never idle the caller heals it: a file that stands still is asked for again, with a new grant.
     *
     * [bytes] is 0 or more. A link grants at most 4 GiB in its life. The default (for test doubles of other modules)
     * grants nothing.
     */
    fun grantBulk(link: LinkId, bytes: Int): Boolean = false

    /**
     * Bulk frames from Ready links, within what [grantBulk] allowed, in order per link. Apart from [inbound]: a slow
     * collector holds up neither messages nor the reading of any link. What it has not taken yet waits in memory, and
     * the grants are the bound of that: whoever grants more only after it has stored a frame never has more than its
     * first grant there. With no collector the frames wait in the same way for the next one.
     *
     * For one collector: two would share the frames between them. Frames of a link that has ended meanwhile still come,
     * under its old id. The default (for test doubles of other modules) is empty.
     */
    val bulk: Flow<InboundFrame> get() = emptyFlow()

    /** Bulk frames from neighbors beyond what was granted (or empty), dropped; the link stays. For diagnostics. */
    val bulkFramesOverCredit: Long get() = 0

    /** Hop acks received: the neighbor on [HopAck.link] has custody of these packets (ADR-028). */
    val hopAcks: Flow<HopAck>

    /**
     * The timed steps of every link that comes up, for device tests and simulations. The last 64 are replayed to a
     * new collector. Use [LinkUpEvent.atMs], not the time of collection: AdvertisementSeen is published together
     * with the ConnectStarted it led to, and is absent when that connect used a sighting from before the link loss.
     * A neighbor that sends a new LINK_HELLO on a Ready link opens a new link (a reopen) with GattReady at that HELLO
     * and Ready on the neighbor's next frame (ADR-031): we do not see the GATT setup of that reconnect.
     */
    val linkUps: Flow<LinkUpEvent>

    /** Sends LINK_ACK frames (32 ids each) for packets received on [link]. Never suspends; a full queue drops them. */
    fun sendHopAck(link: LinkId, packetIds: List<Long>, epoch: Int)

    /**
     * ANNOUNCE_REQUESTs from neighbors, by link (ADR-033 §7). They change no link state. The default (for test
     * doubles of other modules) is empty.
     */
    val announceRequests: Flow<AnnounceRequest> get() = emptyFlow()

    /**
     * Asks the neighbor on [link] for the ANNOUNCE of [peerId] (ADR-033 §6). Never suspends. The default (for test
     * doubles of other modules) sends nothing.
     */
    fun sendAnnounceRequest(link: LinkId, peerId: PeerId): SendResult = SendResult.LinkGone

    /** Starts scanning, advertising and the radio event loop. Idempotent. */
    fun start()

    /**
     * Stops the radio and closes every link: each is hung up at the latest 2 s from now. A frame that was not written by then
     * is not sent, and its `onWritten` never runs.
     */
    fun stop()

    /**
     * Hangs up every Ready link at the radio, with no LINK_CLOSE: to the other phone it is a lost connection.
     * Debug tools only (the device-test link drop); scanning and reconnecting go on as after any loss.
     */
    fun disconnectAll()

    /**
     * Debug tools only (the forced V2 D6 run, ADR-031 decision item 1). While [enabled], this phone loses the
     * neighbor's LINK_HELLO when the neighbor's mesh frames came first on the same link, which is the HELLO the
     * neighbor sends from its reopen path when it still counted an old link Ready. The neighbor's reopened link then
     * gets no proof and must recover by itself (its 5 s hello timeout, then a fresh connection). Off by default,
     * and nothing changes while off. Not persisted: a new link manager (an app restart) starts with it off.
     */
    fun debugForceStuckReopen(enabled: Boolean) {}
}

/** Creates the link manager of one runtime run: the identity is known only after the vault opened. */
fun interface LinkManagerFactory {
    fun create(self: PeerId, scope: CoroutineScope): LinkManager
}

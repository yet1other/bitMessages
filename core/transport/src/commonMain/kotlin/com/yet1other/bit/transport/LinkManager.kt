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

    /** Whole frames from Ready links, Control frames excluded (the manager consumes them). */
    val inbound: Flow<InboundFrame>

    /**
     * Never suspends. [TrafficClass] picks the queue and its bound (architecture §8.5). [onWritten] runs when
     * the frame left the queue and went to the radio (the hop-ack timer starts then, ADR-028).
     */
    fun send(link: LinkId, channel: Channel, frame: ByteArray, cls: TrafficClass, onWritten: (() -> Unit)? = null): SendResult

    /**
     * [send] of the mesh packet [packetId] that the neighbor will hop-ack (ADR-028). From the end of its write until
     * a LINK_ACK names it or a packet written after it, the link closes after 10 s without an inbound frame
     * (architecture §8.1). For a fragmented packet use it for the last fragment only: the neighbor acks none before
     * it has them all. Never for a packet that gets no hop ack when all is well (handshakes, broadcasts).
     */
    fun sendAwaitingHopAck(link: LinkId, frame: ByteArray, packetId: Long, onWritten: (() -> Unit)? = null): SendResult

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

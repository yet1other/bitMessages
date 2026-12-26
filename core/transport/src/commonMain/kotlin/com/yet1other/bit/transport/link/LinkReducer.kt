package com.yet1other.bit.transport.link

import com.yet1other.bit.common.state.Next
import com.yet1other.bit.common.state.Reducer
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkInfo
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.LinkRole
import com.yet1other.bit.transport.Bearer
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.CloseReason
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.radio.RadioDeviceRef

/**
 * The peer link machine of architecture §4.1, M1 states only: Discovered, Connecting, GattSetup, Hello, Ready,
 * Closing, Backoff, Closed (no L2CAP upgrade before M7). One reducer owns every link of the phone.
 *
 * Discovered is not a link: it is [LinkManagerState.lastSeen]. Backoff is not a link either: it is a
 * [BackoffEntry] per neighbor (per device ref before the first hello), so a reconnect keeps its attempt count
 * across address changes. Closed means the link is gone from [LinkManagerState.links].
 */
enum class LinkPhase { Connecting, GattSetup, Hello, Ready, Closing }

data class Link(
    val id: LinkId,
    val ref: RadioDeviceRef,
    val role: LinkRole,
    val phase: LinkPhase,
    val maxSegment: Int = 0,
    val neighbor: PeerId? = null,
    /** Closing links that we close on purpose (duplicate, version, shutdown) do not back off. */
    val closeReason: CloseReason? = null,
    /** The neighbor's LINK_HELLO nonce: a HELLO with another one on a Ready link is a new link. */
    val peerNonce: List<Byte>? = null,
    /** The nonce of our last LINK_HELLO on this link; there since the link was opened (GattSetup ended). */
    val ownNonce: List<Byte>? = null,
    /**
     * A link reopened by the neighbor's new LINK_HELLO (ADR-031, B1): its HELLO is recorded, ours is sent, and it
     * stays in Hello until the neighbor's first frame other than LINK_HELLO proves it took ours, within 5 s.
     */
    val awaitingProof: Boolean = false,
    /**
     * This Ready link won the duplicate rule against a link the neighbor opened to us, less than
     * [LinkTimeouts.DUPLICATE_REFUSED_MS] ago. A neighbor that counts this link too does not come again; if it does,
     * it ended this one without our knowing, and its next link wins.
     */
    val refusedDuplicate: Boolean = false,
)

/** Of a Ready link: both HELLOs are exchanged. */
private fun Link.nonces() = LinkNonces(sent = ownNonce!!.toByteArray(), received = peerNonce!!.toByteArray())

data class BackoffEntry(
    val ref: RadioDeviceRef.Remote,
    val attempt: Int,
    /** True while the backoff timer runs; false once it fired and a reconnect may start. */
    val waiting: Boolean,
)

/** Central links we open and peripheral links we accept (architecture §8.6; M1: one peer). */
data class LinkBudget(val central: Int = 1, val peripheral: Int = 2)

data class LinkManagerState(
    val self: PeerId,
    val running: Boolean = false,
    val adapterOn: Boolean = false,
    val links: Map<LinkId, Link> = emptyMap(),
    val backoff: Map<BackoffKey, BackoffEntry> = emptyMap(),
    /** Neighbor named by the last hello on a remote ref: a ref of a linked neighbor is not connected again. */
    val knownPeer: Map<RadioDeviceRef.Remote, PeerId> = emptyMap(),
    val lastSeen: Map<RadioDeviceRef.Remote, Long> = emptyMap(),
    val nextLinkId: Long = 1,
    val budget: LinkBudget = LinkBudget(),
    /** `sm_unexpected_event{machine=link}` (architecture §4: ignored and counted, never thrown). */
    val unexpectedEvents: Long = 0,
    /**
     * Peripheral connections whose link timed out in Hello, with their segment size (ADR-031, decision item 2).
     * Our hang-up may not take (Android: another GATT server holds the connection, V2 D6) and the radio may say
     * nothing more, so the link is dead here whatever the radio does; the connection's next frame opens a new link
     * as a `PeripheralReady` would. Cleared by the radio's Disconnected or PeripheralReady for that session.
     *
     * A fallback for a radio that reports nothing after our hang-up. It is not the path the phones take: Blue
     * Falcon 3.8.1 always reports Disconnected after our hang-up (held by GMS on Android, impossible on iOS), which
     * clears the entry, and re-tracks the session on its next write (`PeripheralReady`). A frame read between our
     * hello timeout and that Disconnected opens a link here that the Disconnected ends again: one extra HELLO (and
     * one extra reopen on the neighbor), then it converges (review R5, finding 2).
     */
    val deadSessions: Map<RadioDeviceRef.Session, Int> = emptyMap(),
    /**
     * Refs with a reopen less than [LinkTimeouts.REOPEN_QUIET_MS] ago (review R5-6). A further new LINK_HELLO on
     * such a ref ends its link as a hello timeout does instead of reopening again: our answer to a new nonce is a
     * new nonce for the neighbor, so two sides that each take the other's answer as a new link reopen each other
     * for ever, proved at once by each other's traffic. Cleared by [LinkTimer.ReopenQuiet].
     */
    val recentReopens: Set<RadioDeviceRef> = emptySet(),
) {
    fun linkFor(ref: RadioDeviceRef): Link? = links.values.firstOrNull { it.ref == ref }

    val readyLinks: Map<LinkId, LinkInfo>
        get() = links.values.filter { it.phase == LinkPhase.Ready }.associate { link ->
            link.id to LinkInfo(link.id, link.role, Bearer.Gatt, link.neighbor!!, link.maxSegment, link.nonces())
        }
}

sealed interface BackoffKey {
    data class Peer(val peer: PeerId) : BackoffKey
    data class Ref(val ref: RadioDeviceRef.Remote) : BackoffKey
}

sealed interface LinkTimer {
    data class ConnectTimeout(val link: LinkId) : LinkTimer
    data class SetupTimeout(val link: LinkId) : LinkTimer
    data class HelloTimeout(val link: LinkId) : LinkTimer
    data class Healthy(val link: LinkId) : LinkTimer

    /** [Link.refusedDuplicate] of [link] is over. */
    data class DuplicateRefused(val link: LinkId) : LinkTimer
    data class BackoffDone(val key: BackoffKey) : LinkTimer

    /** The reopen damping window of [ref] is over (review R5-6). */
    data class ReopenQuiet(val ref: RadioDeviceRef) : LinkTimer
}

/**
 * Events that may open a link bring [ownNonce], fresh random bytes for the LINK_HELLO that goes out then: the reducer
 * draws none, and one event can open a link and make it Ready.
 */
sealed interface LinkEvent {
    data object Start : LinkEvent
    data object Stop : LinkEvent
    data class AdapterChanged(val on: Boolean) : LinkEvent
    data class Discovered(val ref: RadioDeviceRef.Remote, val nowMs: Long) : LinkEvent

    /** Only for [LinkUpRecorder]; the link machine ignores it, like every `atMs`. */
    data class Advertised(val ref: RadioDeviceRef.Remote, val atMs: Long) : LinkEvent
    data class CentralConnected(val ref: RadioDeviceRef.Remote) : LinkEvent
    data class CentralReady(val ref: RadioDeviceRef.Remote, val maxSegment: Int, val ownNonce: List<Byte>, val atMs: Long? = null) : LinkEvent
    data class PeripheralReady(val ref: RadioDeviceRef.Session, val maxSegment: Int, val ownNonce: List<Byte>, val atMs: Long? = null) : LinkEvent
    /**
     * [serviceMissing]: the device answered without our service, so its app is not running. Its sightings are
     * forgotten: the backoff then ends without a reconnect (the "not seen" exit), and the next connect waits for a
     * fresh advertisement of our service, which only a running app sends. Retrying on the old sighting escalated
     * the backoff to 8 s just when the app came back (review R2, finding 3).
     */
    data class GattFailed(val ref: RadioDeviceRef, val serviceMissing: Boolean = false) : LinkEvent
    data class Disconnected(val ref: RadioDeviceRef) : LinkEvent
    data class Control(val ref: RadioDeviceRef, val frame: ControlFrame, val ownNonce: List<Byte>) : LinkEvent

    /**
     * The neighbor sent a frame other than LINK_HELLO that does not go to the reducer itself (Mesh, Bulk, a hop
     * ack): the proof a reopened link waits for (ADR-031, B1), and the first frame of a dead peripheral
     * connection. Internal, not on the wire.
     */
    data class PeerFrame(val ref: RadioDeviceRef, val ownNonce: List<Byte>) : LinkEvent

    /** No frame from the neighbor for the liveness window (architecture §8.1). */
    data class Silent(val ref: RadioDeviceRef) : LinkEvent

    /** A Closing link finished draining and was disconnected. */
    data class Drained(val link: LinkId) : LinkEvent
    data class Timer(val timer: LinkTimer, val nowMs: Long) : LinkEvent
}

sealed interface LinkEffect {
    data object StartScan : LinkEffect
    data object StopScan : LinkEffect
    data object StartAdvertising : LinkEffect
    data object StopAdvertising : LinkEffect
    data class Connect(val ref: RadioDeviceRef.Remote) : LinkEffect
    data class Disconnect(val ref: RadioDeviceRef) : LinkEffect

    /** Starts the link's writer; sends our LINK_HELLO with [ownNonce] first. */
    data class OpenLink(val link: LinkId, val ref: RadioDeviceRef, val maxSegment: Int, val ownNonce: List<Byte>) : LinkEffect

    /**
     * Stops new frames, writes what is queued, sends LINK_CLOSE ([reason] != null), disconnects, then [LinkEvent.Drained]:
     * all within 2 s from now. What is not written by then is not sent.
     */
    data class CloseLink(val link: LinkId, val ref: RadioDeviceRef, val reason: CloseReason?) : LinkEffect

    /** Drops the writer at once (the radio link is already gone). */
    data class DropLink(val link: LinkId) : LinkEffect

    /** Queues one LINK_KEEPALIVE on the link's Control queue: every link sends one when it becomes Ready (ADR-031). */
    data class SendKeepAlive(val link: LinkId) : LinkEffect
    data class StartTimer(val timer: LinkTimer, val delayMs: Long, val jitter: Boolean = false) : LinkEffect
    data class CancelTimer(val timer: LinkTimer) : LinkEffect
}

object LinkTimeouts {
    const val CONNECT_MS = 10_000L
    const val SETUP_MS = 15_000L
    const val HELLO_MS = 5_000L
    const val HEALTHY_MS = 60_000L

    /**
     * After a reopen on a ref, a further new LINK_HELLO on it within this window ends the link (review R5-6). A
     * reopen loop takes one round trip per turn (36 ms in the fake, well under a second on the phones); genuine
     * reopens came 5-11 s apart (V2 D6).
     */
    const val REOPEN_QUIET_MS = 2_000L

    /**
     * How long a Ready link that refused a duplicate from its neighbor gives way to the neighbor's next one: long
     * enough for a sighting, a connect and its setup; well under the time after which a phone's address rotates.
     */
    const val DUPLICATE_REFUSED_MS = 30_000L
    const val NOT_SEEN_MS = 60_000L
    const val PROTOCOL_VERSION = 1

    /** 1, 2, 4, 8, 16, 30 s (±20 % jitter applied by the timer runner). */
    fun backoffMs(attempt: Int): Long = when (attempt) {
        1 -> 1_000L
        2 -> 2_000L
        3 -> 4_000L
        4 -> 8_000L
        5 -> 16_000L
        else -> 30_000L
    }
}

class LinkReducer : Reducer<LinkManagerState, LinkEvent, LinkEffect> {

    override fun reduce(state: LinkManagerState, event: LinkEvent): Next<LinkManagerState, LinkEffect> =
        when (event) {
            LinkEvent.Start -> start(state)
            LinkEvent.Stop -> stop(state)
            is LinkEvent.AdapterChanged -> adapter(state, event.on)
            is LinkEvent.Discovered -> discovered(state, event)
            is LinkEvent.Advertised -> Next(state)
            is LinkEvent.CentralConnected -> centralConnected(state, event.ref)
            is LinkEvent.CentralReady -> centralReady(state, event)
            is LinkEvent.PeripheralReady -> peripheralReady(state, event)
            is LinkEvent.GattFailed -> lost(forgetSighting(state, event), event.ref)
            is LinkEvent.Disconnected -> lost(state.forgetDead(event.ref), event.ref)
            is LinkEvent.Silent -> silent(state, event.ref)
            is LinkEvent.Control -> control(state, event)
            is LinkEvent.PeerFrame -> peerFrame(state, event)
            is LinkEvent.Drained -> drained(state, event.link)
            is LinkEvent.Timer -> timer(state, event)
        }

    private fun start(state: LinkManagerState): Next<LinkManagerState, LinkEffect> {
        if (state.running) return unexpected(state)
        val effects = if (state.adapterOn) listOf(LinkEffect.StartAdvertising, LinkEffect.StartScan) else emptyList()
        return Next(state.copy(running = true), effects)
    }

    private fun stop(state: LinkManagerState): Next<LinkManagerState, LinkEffect> {
        if (!state.running) return unexpected(state)
        val effects = mutableListOf<LinkEffect>(LinkEffect.StopScan, LinkEffect.StopAdvertising)
        val links = mutableMapOf<LinkId, Link>()
        for (link in state.links.values) {
            effects += timersOf(link.id).map(LinkEffect::CancelTimer)
            if (link.phase == LinkPhase.Hello || link.phase == LinkPhase.Ready) {
                // Open links drain and say goodbye; they leave the map on Drained.
                links[link.id] = link.copy(phase = LinkPhase.Closing, closeReason = CloseReason.Shutdown)
                effects += LinkEffect.CloseLink(link.id, link.ref, CloseReason.Shutdown)
            } else if (link.phase == LinkPhase.Closing) {
                links[link.id] = link
            } else {
                effects += LinkEffect.Disconnect(link.ref)
                effects += LinkEffect.DropLink(link.id)
            }
        }
        state.backoff.keys.forEach { effects += LinkEffect.CancelTimer(LinkTimer.BackoffDone(it)) }
        state.recentReopens.forEach { effects += LinkEffect.CancelTimer(LinkTimer.ReopenQuiet(it)) }
        return Next(
            state.copy(running = false, links = links, backoff = emptyMap(), deadSessions = emptyMap(), recentReopens = emptySet()),
            effects,
        )
    }

    private fun adapter(state: LinkManagerState, on: Boolean): Next<LinkManagerState, LinkEffect> {
        if (on == state.adapterOn) return Next(state)
        if (on) {
            val effects = if (state.running) listOf(LinkEffect.StartAdvertising, LinkEffect.StartScan) else emptyList()
            return Next(state.copy(adapterOn = true), effects)
        }
        // Bluetooth off: every link is gone at once, backoff and sightings are void (architecture §7.5).
        val effects = mutableListOf<LinkEffect>()
        state.links.values.forEach { link ->
            effects += LinkEffect.DropLink(link.id)
            effects += timersOf(link.id).map(LinkEffect::CancelTimer)
        }
        state.backoff.keys.forEach { effects += LinkEffect.CancelTimer(LinkTimer.BackoffDone(it)) }
        state.recentReopens.forEach { effects += LinkEffect.CancelTimer(LinkTimer.ReopenQuiet(it)) }
        return Next(
            state.copy(
                adapterOn = false,
                links = emptyMap(),
                backoff = emptyMap(),
                lastSeen = emptyMap(),
                deadSessions = emptyMap(),
                recentReopens = emptySet(),
            ),
            effects,
        )
    }

    private fun discovered(state: LinkManagerState, event: LinkEvent.Discovered): Next<LinkManagerState, LinkEffect> {
        val seen = state.copy(lastSeen = state.lastSeen + (event.ref to event.nowMs))
        return if (admits(seen, event.ref)) connect(seen, event.ref) else Next(seen)
    }

    /** Admission (architecture §8.1): budget free, neighbor not in backoff, not already linked by PeerId. */
    private fun admits(state: LinkManagerState, ref: RadioDeviceRef.Remote): Boolean {
        if (!state.running || !state.adapterOn) return false
        if (state.linkFor(ref) != null) return false
        if (state.backoff[BackoffKey.Ref(ref)]?.waiting == true) return false
        val peer = state.knownPeer[ref]
        if (peer != null) {
            if (state.backoff[BackoffKey.Peer(peer)]?.waiting == true) return false
            if (state.links.values.any { it.neighbor == peer && it.phase != LinkPhase.Closing }) return false
        }
        val centrals = state.links.values.count { it.role == LinkRole.Central && it.phase != LinkPhase.Closing }
        return centrals < state.budget.central
    }

    private fun connect(state: LinkManagerState, ref: RadioDeviceRef.Remote): Next<LinkManagerState, LinkEffect> {
        val id = LinkId(state.nextLinkId)
        val link = Link(id, ref, LinkRole.Central, LinkPhase.Connecting)
        return Next(
            state.copy(links = state.links + (id to link), nextLinkId = state.nextLinkId + 1),
            listOf(
                LinkEffect.Connect(ref),
                LinkEffect.StartTimer(LinkTimer.ConnectTimeout(id), LinkTimeouts.CONNECT_MS),
            ),
        )
    }

    /** Our connection came up after its link ended (a stop, a timeout): the hang-up of then may have found nothing to end. */
    private fun nobodyWants(state: LinkManagerState, ref: RadioDeviceRef.Remote): Next<LinkManagerState, LinkEffect> =
        Next(unexpected(state).state, listOf(LinkEffect.Disconnect(ref)))

    private fun centralConnected(state: LinkManagerState, ref: RadioDeviceRef.Remote): Next<LinkManagerState, LinkEffect> {
        val known = state.linkFor(ref) ?: return nobodyWants(state, ref)
        val link = known.takeIf { it.phase == LinkPhase.Connecting } ?: return unexpected(state)
        return Next(
            state.update(link.copy(phase = LinkPhase.GattSetup)),
            listOf(
                LinkEffect.CancelTimer(LinkTimer.ConnectTimeout(link.id)),
                LinkEffect.StartTimer(LinkTimer.SetupTimeout(link.id), LinkTimeouts.SETUP_MS),
            ),
        )
    }

    private fun centralReady(state: LinkManagerState, event: LinkEvent.CentralReady): Next<LinkManagerState, LinkEffect> {
        val known = state.linkFor(event.ref) ?: return nobodyWants(state, event.ref)
        val link = known.takeIf { it.phase == LinkPhase.GattSetup || it.phase == LinkPhase.Connecting }
            ?: return unexpected(state)
        return Next(
            state.update(link.copy(phase = LinkPhase.Hello, maxSegment = event.maxSegment, ownNonce = event.ownNonce)),
            listOf(
                LinkEffect.CancelTimer(LinkTimer.ConnectTimeout(link.id)),
                LinkEffect.CancelTimer(LinkTimer.SetupTimeout(link.id)),
                LinkEffect.OpenLink(link.id, link.ref, event.maxSegment, event.ownNonce),
                LinkEffect.StartTimer(LinkTimer.HelloTimeout(link.id), LinkTimeouts.HELLO_MS),
            ),
        )
    }

    private fun peripheralReady(state: LinkManagerState, event: LinkEvent.PeripheralReady): Next<LinkManagerState, LinkEffect> {
        if (!state.running || !state.adapterOn) return Next(state, listOf(LinkEffect.Disconnect(event.ref)))
        val live = state.forgetDead(event.ref)
        if (live.linkFor(event.ref) != null) return unexpected(live)
        return openPeripheral(live, event.ref, event.maxSegment, event.ownNonce)
    }

    private fun openPeripheral(
        state: LinkManagerState,
        ref: RadioDeviceRef.Session,
        maxSegment: Int,
        ownNonce: List<Byte>,
    ): Next<LinkManagerState, LinkEffect> {
        val id = LinkId(state.nextLinkId)
        val link = Link(id, ref, LinkRole.Peripheral, LinkPhase.Hello, maxSegment = maxSegment, ownNonce = ownNonce)
        return Next(
            state.copy(links = state.links + (id to link), nextLinkId = state.nextLinkId + 1),
            listOf(
                LinkEffect.OpenLink(id, ref, maxSegment, ownNonce),
                LinkEffect.StartTimer(LinkTimer.HelloTimeout(id), LinkTimeouts.HELLO_MS),
            ),
        )
    }

    /**
     * A frame on a peripheral connection whose link we ended in Hello while the radio kept the connection
     * (ADR-031, decision item 2): it opens a new link, as a `PeripheralReady` would, and a LINK_HELLO is then
     * taken on it. A LINK_CLOSE opens nothing. A fallback for a radio that reports nothing (see
     * [LinkManagerState.deadSessions]); with Blue Falcon the radio's own `PeripheralReady` opens that link.
     */
    private fun reopenDead(
        state: LinkManagerState,
        ref: RadioDeviceRef,
        frame: ControlFrame?,
        ownNonce: List<Byte>,
    ): Next<LinkManagerState, LinkEffect>? {
        val session = ref as? RadioDeviceRef.Session ?: return null
        val maxSegment = state.deadSessions[session] ?: return null
        if (frame is ControlFrame.Close || !state.running || !state.adapterOn) return null
        val opened = openPeripheral(state.forgetDead(session), session, maxSegment, ownNonce)
        if (frame !is ControlFrame.Hello) return opened
        val answered = hello(opened.state, opened.state.linkFor(session)!!, frame, ownNonce)
        return Next(answered.state, opened.effects + answered.effects)
    }

    private fun control(state: LinkManagerState, event: LinkEvent.Control): Next<LinkManagerState, LinkEffect> {
        val link = state.linkFor(event.ref) ?: return reopenDead(state, event.ref, event.frame, event.ownNonce) ?: unexpected(state)
        return when (val frame = event.frame) {
            is ControlFrame.Hello -> hello(state, link, frame, event.ownNonce)
            is ControlFrame.Close -> {
                if (link.phase == LinkPhase.Closing) return Next(state)
                // The neighbor closes on purpose: no LINK_CLOSE back, no backoff.
                Next(
                    state.update(link.copy(phase = LinkPhase.Closing, closeReason = frame.reason)),
                    timersOf(link.id).map(LinkEffect::CancelTimer) + LinkEffect.CloseLink(link.id, link.ref, null),
                )
            }
            ControlFrame.KeepAlive -> proven(state, link)
            is ControlFrame.Ack -> Next(state) // the link manager routes acks around the reducer
            is ControlFrame.AnnounceRequest -> Next(state) // and announce requests (ADR-033 §7)
            is ControlFrame.Credit -> Next(state) // and credits (ADR-049)
        }
    }

    private fun peerFrame(state: LinkManagerState, event: LinkEvent.PeerFrame): Next<LinkManagerState, LinkEffect> {
        val link = state.linkFor(event.ref) ?: return reopenDead(state, event.ref, null, event.ownNonce) ?: Next(state)
        return proven(state, link)
    }

    /** The neighbor's frame other than LINK_HELLO: a reopened link waiting for it is Ready now (ADR-031, B1). */
    private fun proven(state: LinkManagerState, link: Link): Next<LinkManagerState, LinkEffect> {
        if (link.phase != LinkPhase.Hello || !link.awaitingProof) return Next(state)
        val next = state.update(link.copy(awaitingProof = false))
        return confirmed(next, link.id, mutableListOf(LinkEffect.CancelTimer(LinkTimer.HelloTimeout(link.id))))
    }

    /** [ownNonce] is for our answer, if this HELLO gets a new one. */
    private fun hello(
        state: LinkManagerState,
        link: Link,
        hello: ControlFrame.Hello,
        ownNonce: List<Byte>,
    ): Next<LinkManagerState, LinkEffect> {
        val newNonce = link.peerNonce != null && link.peerNonce != hello.linkNonce.toList()
        val reopens = newNonce && (link.phase == LinkPhase.Ready || link.awaitingProof)
        // A second reopen on the ref within the quiet window: the two sides are reopening each other (review R5-6).
        if (reopens && link.ref in state.recentReopens) return endedLink(state, link)
        // A new nonce on a Ready link: a new link that answers it.
        if (reopens && link.phase == LinkPhase.Ready) return quieted(reopened(state, link, hello, ownNonce), link.ref)
        // A new nonce on a reopened link still waiting for proof: the neighbor opened yet another link.
        if (reopens) return quieted(reopenedAgain(state, link, hello, ownNonce), link.ref)
        if (link.phase != LinkPhase.Hello || link.awaitingProof) return unexpected(state)
        val effects = mutableListOf<LinkEffect>(LinkEffect.CancelTimer(LinkTimer.HelloTimeout(link.id)))
        if (refused(state, hello)) {
            val closing = link.copy(phase = LinkPhase.Closing, closeReason = CloseReason.Version)
            return Next(state.update(closing), effects + LinkEffect.CloseLink(link.id, link.ref, CloseReason.Version))
        }
        return confirmed(recorded(state, link, hello), link.id, effects)
    }

    private fun refused(state: LinkManagerState, hello: ControlFrame.Hello): Boolean =
        LinkTimeouts.PROTOCOL_VERSION !in hello.protoMin..hello.protoMax || hello.peerIdHint == state.self

    /** The neighbor and its HELLO nonce on [link]. */
    private fun recorded(state: LinkManagerState, link: Link, hello: ControlFrame.Hello): LinkManagerState {
        val neighbor = hello.peerIdHint
        val next = state.update(link.copy(neighbor = neighbor, peerNonce = hello.linkNonce.toList()))
        return if (link.ref is RadioDeviceRef.Remote) next.copy(knownPeer = next.knownPeer + (link.ref to neighbor)) else next
    }

    /** The HELLOs of [id] are exchanged: the duplicate rule, then Ready and one LINK_KEEPALIVE for the winner. */
    private fun confirmed(state: LinkManagerState, id: LinkId, effects: MutableList<LinkEffect>): Next<LinkManagerState, LinkEffect> {
        val link = state.links.getValue(id)
        val neighbor = link.neighbor!!
        var next = state
        // Duplicate links (architecture §4.1): keep the one whose central is the lower PeerId, so both phones
        // pick the same link without a round trip. With the same central on both, keep the newer one: a central
        // opens a second connection to the same peripheral only after its first one is gone, and an iOS
        // peripheral gets no disconnect callback, so the older link is a dead one it still counts as Ready
        // (measured: 45 s of refused reconnects until its silence timeout, device run 2026-12-01).
        val candidates = next.links.values.filter {
            it.neighbor == neighbor && (it.phase == LinkPhase.Ready || it.id == link.id)
        }
        // The exception: our Ready link already refused a link the neighbor opened to us, and here is another one. A
        // phone does not connect to a neighbor it counts as linked, so the neighbor ended the Ready link and its
        // hang-up did not reach us. Without this it is refused at every try until our 45 s silence window.
        val stale = link.role == LinkRole.Peripheral && candidates.any { it.id != link.id && it.refusedDuplicate }
        val winner = if (stale) link else candidates.minWith(compareBy<Link>({ centralOf(state.self, it) }, { -it.id.value }))
        for (loser in candidates) {
            if (loser.id == winner.id) continue
            next = next.update(loser.copy(phase = LinkPhase.Closing, closeReason = CloseReason.Duplicate))
            effects += timersOf(loser.id).map(LinkEffect::CancelTimer)
            effects += LinkEffect.CloseLink(loser.id, loser.ref, CloseReason.Duplicate)
        }
        if (winner.id == link.id) {
            next = next.update(next.links.getValue(link.id).copy(phase = LinkPhase.Ready))
            effects += LinkEffect.StartTimer(LinkTimer.Healthy(link.id), LinkTimeouts.HEALTHY_MS)
            // ADR-031: the neighbor's reopened link waits for a frame of ours other than LINK_HELLO.
            effects += LinkEffect.SendKeepAlive(link.id)
        } else if (link.role == LinkRole.Peripheral) {
            next = next.update(winner.copy(refusedDuplicate = true))
            effects += LinkEffect.StartTimer(LinkTimer.DuplicateRefused(winner.id), LinkTimeouts.DUPLICATE_REFUSED_MS)
        }
        return Next(next, effects)
    }

    /**
     * The neighbor sent a new LINK_HELLO on a link we count as Ready: it reconnected over the same radio ref
     * before we saw the old connection go (an iOS peripheral keeps the session of a central and is not told it
     * left). Drop the stale link without a goodbye and answer on a new one (device run 2026-12-01: 17 s lost).
     * The new link is Ready only on the neighbor's next frame other than LINK_HELLO, within 5 s (ADR-031, B1): a
     * neighbor that did not take our HELLO (V2 D6) never sends one, and the hello timeout ends the link.
     */
    private fun reopened(
        state: LinkManagerState,
        stale: Link,
        hello: ControlFrame.Hello,
        ownNonce: List<Byte>,
    ): Next<LinkManagerState, LinkEffect> {
        val id = LinkId(state.nextLinkId)
        val fresh = Link(id, stale.ref, stale.role, LinkPhase.Hello, maxSegment = stale.maxSegment, ownNonce = ownNonce)
        val effects = timersOf(stale.id).map(LinkEffect::CancelTimer) +
            LinkEffect.DropLink(stale.id) +
            LinkEffect.OpenLink(id, stale.ref, stale.maxSegment, ownNonce)
        val next = state.copy(links = state.links - stale.id + (id to fresh), nextLinkId = state.nextLinkId + 1)
        if (refused(next, hello)) {
            val closing = fresh.copy(phase = LinkPhase.Closing, closeReason = CloseReason.Version)
            return Next(next.update(closing), effects + LinkEffect.CloseLink(id, stale.ref, CloseReason.Version))
        }
        val waiting = recorded(next, fresh, hello).let { s -> s.update(s.links.getValue(id).copy(awaitingProof = true)) }
        return Next(waiting, effects + LinkEffect.StartTimer(LinkTimer.HelloTimeout(id), LinkTimeouts.HELLO_MS))
    }

    /**
     * A further new LINK_HELLO while a reopened link waits for proof. The same link answers it with a new HELLO of
     * ours (a fresh writer) and keeps the first reopen's 5 s hello timeout, so a chain of reopens cannot keep a link
     * without proof in Hello for ever (review R5, finding 4). It was never Ready, so nobody saw the nonces it had before.
     */
    private fun reopenedAgain(
        state: LinkManagerState,
        waiting: Link,
        hello: ControlFrame.Hello,
        ownNonce: List<Byte>,
    ): Next<LinkManagerState, LinkEffect> {
        if (refused(state, hello)) {
            val closing = waiting.copy(phase = LinkPhase.Closing, closeReason = CloseReason.Version, awaitingProof = false)
            return Next(
                state.update(closing),
                timersOf(waiting.id).map(LinkEffect::CancelTimer) + LinkEffect.CloseLink(waiting.id, waiting.ref, CloseReason.Version),
            )
        }
        return Next(
            recorded(state, waiting.copy(ownNonce = ownNonce), hello),
            listOf(LinkEffect.OpenLink(waiting.id, waiting.ref, waiting.maxSegment, ownNonce)),
        )
    }

    /** Opens the reopen damping window of [ref] (review R5-6). */
    private fun quieted(next: Next<LinkManagerState, LinkEffect>, ref: RadioDeviceRef): Next<LinkManagerState, LinkEffect> = Next(
        next.state.copy(recentReopens = next.state.recentReopens + ref),
        next.effects + LinkEffect.StartTimer(LinkTimer.ReopenQuiet(ref), LinkTimeouts.REOPEN_QUIET_MS),
    )

    private fun forgetSighting(state: LinkManagerState, event: LinkEvent.GattFailed): LinkManagerState {
        val ref = event.ref as? RadioDeviceRef.Remote ?: return state
        return if (event.serviceMissing) state.copy(lastSeen = state.lastSeen - ref) else state
    }

    private fun silent(state: LinkManagerState, ref: RadioDeviceRef): Next<LinkManagerState, LinkEffect> {
        val link = state.linkFor(ref)?.takeIf { it.phase == LinkPhase.Ready } ?: return Next(state)
        // A dead link: disconnect without a drain and back off like a supervision timeout. A peripheral cannot count
        // on that hang-up either (ADR-031, decision item 2): the connection's next frame opens a new link.
        val marked = if (ref is RadioDeviceRef.Session) state.copy(deadSessions = state.deadSessions + (ref to link.maxSegment)) else state
        return lost(marked, ref, extra = listOf(LinkEffect.Disconnect(link.ref)))
    }

    /** Disconnect, GATT failure, timeouts: the link is gone; a central link backs off (Ready → Backoff). */
    private fun lost(
        state: LinkManagerState,
        ref: RadioDeviceRef,
        extra: List<LinkEffect> = emptyList(),
    ): Next<LinkManagerState, LinkEffect> {
        val link = state.linkFor(ref) ?: return Next(state) // already removed (Drained, adapter off)
        val effects = mutableListOf<LinkEffect>()
        effects += extra
        effects += LinkEffect.DropLink(link.id)
        effects += timersOf(link.id).map(LinkEffect::CancelTimer)
        var next = state.copy(links = state.links - link.id)
        val onPurpose = link.phase == LinkPhase.Closing && link.closeReason != null
        if (link.role == LinkRole.Central && !onPurpose && state.running && state.adapterOn) {
            val remote = link.ref as RadioDeviceRef.Remote
            val key = link.neighbor?.let(BackoffKey::Peer) ?: BackoffKey.Ref(remote)
            val attempt = (state.backoff[key]?.attempt ?: 0) + 1
            next = next.copy(backoff = next.backoff + (key to BackoffEntry(remote, attempt, waiting = true)))
            effects += LinkEffect.StartTimer(LinkTimer.BackoffDone(key), LinkTimeouts.backoffMs(attempt), jitter = true)
        }
        return Next(next, effects)
    }

    private fun drained(state: LinkManagerState, id: LinkId): Next<LinkManagerState, LinkEffect> {
        val link = state.links[id] ?: return Next(state)
        return Next(state.copy(links = state.links - id), timersOf(id).map(LinkEffect::CancelTimer) + LinkEffect.DropLink(id))
    }

    private fun timer(state: LinkManagerState, event: LinkEvent.Timer): Next<LinkManagerState, LinkEffect> =
        when (val t = event.timer) {
            is LinkTimer.ConnectTimeout -> timeout(state, t.link, LinkPhase.Connecting)
            is LinkTimer.SetupTimeout -> timeout(state, t.link, LinkPhase.GattSetup)
            is LinkTimer.HelloTimeout -> timeout(state, t.link, LinkPhase.Hello)
            is LinkTimer.Healthy -> {
                val link = state.links[t.link]?.takeIf { it.phase == LinkPhase.Ready }
                if (link == null) {
                    Next(state)
                } else {
                    val keys = buildSet {
                        link.neighbor?.let { add(BackoffKey.Peer(it)) }
                        (link.ref as? RadioDeviceRef.Remote)?.let { add(BackoffKey.Ref(it)) }
                    }
                    Next(state.copy(backoff = state.backoff - keys))
                }
            }
            is LinkTimer.DuplicateRefused -> Next(state.links[t.link]?.let { state.update(it.copy(refusedDuplicate = false)) } ?: state)
            is LinkTimer.BackoffDone -> backoffDone(state, t.key, event.nowMs)
            is LinkTimer.ReopenQuiet -> Next(state.copy(recentReopens = state.recentReopens - t.ref))
        }

    private fun timeout(state: LinkManagerState, id: LinkId, phase: LinkPhase): Next<LinkManagerState, LinkEffect> {
        val link = state.links[id]?.takeIf { it.phase == phase } ?: return Next(state) // stale timer
        return if (phase == LinkPhase.Hello) endedLink(state, link) else lost(state, link.ref, extra = listOf(LinkEffect.Disconnect(link.ref)))
    }

    /**
     * A link ended as by its hello timeout: hang up; a central backs off and connects again. A peripheral cannot
     * count on the hang-up (Android: another GATT server may hold the connection, V2 D6; iOS: no hang-up at all):
     * the link is dead here, and the connection's next frame opens a new one.
     */
    private fun endedLink(state: LinkManagerState, link: Link): Next<LinkManagerState, LinkEffect> {
        val ref = link.ref
        val marked = if (ref is RadioDeviceRef.Session) {
            state.copy(deadSessions = state.deadSessions + (ref to link.maxSegment))
        } else {
            state
        }
        return lost(marked, ref, extra = listOf(LinkEffect.Disconnect(ref)))
    }

    private fun backoffDone(state: LinkManagerState, key: BackoffKey, nowMs: Long): Next<LinkManagerState, LinkEffect> {
        val entry = state.backoff[key] ?: return Next(state)
        val seenAt = state.lastSeen[entry.ref]
        if (seenAt == null || nowMs - seenAt >= LinkTimeouts.NOT_SEEN_MS) {
            // Backoff → [*]: the device was not seen for 60 s (its address may have rotated).
            return Next(state.copy(backoff = state.backoff - key))
        }
        val released = state.copy(backoff = state.backoff + (key to entry.copy(waiting = false)))
        return if (admits(released, entry.ref)) connect(released, entry.ref) else Next(released)
    }

    private fun timersOf(id: LinkId): List<LinkTimer> = listOf(
        LinkTimer.ConnectTimeout(id),
        LinkTimer.SetupTimeout(id),
        LinkTimer.HelloTimeout(id),
        LinkTimer.Healthy(id),
        LinkTimer.DuplicateRefused(id),
    )

    private fun centralOf(self: PeerId, link: Link): PeerId =
        if (link.role == LinkRole.Central) self else link.neighbor!!

    private fun LinkManagerState.update(link: Link) = copy(links = links + (link.id to link))

    private fun LinkManagerState.forgetDead(ref: RadioDeviceRef) =
        if (ref in deadSessions) copy(deadSessions = deadSessions.filterKeys { it != ref }) else this

    private fun unexpected(state: LinkManagerState) = Next<LinkManagerState, LinkEffect>(
        state.copy(unexpectedEvents = state.unexpectedEvents + 1),
    )
}

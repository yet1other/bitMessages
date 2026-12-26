package com.yet1other.bit.transport

import com.yet1other.bit.transport.frame.ControlFrame
import kotlin.jvm.JvmInline

/** Local, per process, never on the wire. */
@JvmInline
value class LinkId(val value: Long)

enum class LinkRole { Central, Peripheral }

enum class Bearer { Gatt, L2cap, WifiAware, Hotspot }

/** Multiplexer channels, highest priority first (architecture §5.2). */
enum class Channel(val code: Int) {
    Control(0),
    Mesh(1),
    Bulk(2),
    ;

    companion object {
        fun of(code: Int): Channel? = entries.firstOrNull { it.code == code }
    }
}

/**
 * [Directed]: ours, to the neighbor on that link. [Flooded]: ours, for a peer the neighbor relays to; its own queue,
 * so it never delays [Directed]. [Relay]: other phones' packets, behind those. [RelayedParts]: other phones' fragments of
 * a large packet, last ([LinkManager.sendWhole] is the way for our own). Bulk frames have their own way,
 * [LinkManager.sendBulk].
 */
enum class TrafficClass { Control, Directed, Broadcast, Flooded, Relay, RelayedParts }

sealed interface SendResult {
    data object Queued : SendResult

    /** The caller decides: drop (relay) or keep in the Outbox (own message). */
    data object QueueFull : SendResult
    data object LinkGone : SendResult
}

/** The answer of [LinkManager.sendBulk]. */
enum class BulkSendResult {
    Queued,

    /** Four frames wait already, for credit or for other traffic. There is room when one of them was written. */
    QueueFull,
    LinkGone,

    /** Over 2 048 B, what one link frame holds. It never fits, on any link. */
    TooLarge,
}

/**
 * [sent]: the nonce of our last LINK_HELLO on this link; [received]: the neighbor's. 16 B each, in the clear on the air,
 * new for every link. The neighbor has the same two the other way round (LINK_BIND, ADR-013).
 */
class LinkNonces(sent: ByteArray, received: ByteArray) {
    private val ours = sent.copyOf()
    private val theirs = received.copyOf()

    init {
        require(ours.size == ControlFrame.NONCE_SIZE && theirs.size == ControlFrame.NONCE_SIZE) { "link nonces are 16 bytes" }
    }

    /** A copy, as [received] is: the holders of a [LinkInfo] share one object. */
    val sent: ByteArray get() = ours.copyOf()
    val received: ByteArray get() = theirs.copyOf()

    override fun equals(other: Any?) = other is LinkNonces && ours.contentEquals(other.ours) && theirs.contentEquals(other.theirs)

    override fun hashCode() = ours.contentHashCode() * 31 + theirs.contentHashCode()

    override fun toString() = "LinkNonces"
}

/** A Ready link (architecture §2.1). [neighborHint] comes from LINK_HELLO and is not authenticated in M1. */
data class LinkInfo(
    val id: LinkId,
    val role: LinkRole,
    val bearer: Bearer,
    val neighborHint: PeerId,
    val maxSegment: Int,
    /** There from the first moment, and the same for as long as [id] lives. Null only in test doubles. */
    val nonces: LinkNonces? = null,
)

/**
 * The neighbor on [link] acknowledged [packetIds] (LINK_ACK, ADR-028). [epoch]: the session in which the
 * recipient opened them (first 4 bytes of its handshake hash); 0 = custody only (a relay, M3).
 */
class HopAck(val link: LinkId, val packetIds: List<Long>, val epoch: Int)

/** The neighbor on [link] asks for the ANNOUNCE of [peerId] (control frame ANNOUNCE_REQUEST, ADR-033 §7). */
data class AnnounceRequest(val link: LinkId, val peerId: PeerId)

/** A step of getting a link up, in this order. There is no L2CAP step before M7. */
enum class LinkUpPhase {
    /** Central only: the first advertisement of the device since its own last link loss or failed connect. */
    AdvertisementSeen,

    /** Central only. */
    ConnectStarted,

    /** Central: all GATT setup is done. Peripheral: the central subscribed (or wrote to us). */
    GattReady,

    /** LINK_HELLO exchanged. */
    Ready,
}

/**
 * [link] reached [phase] at [atMs] (the app's `MonotonicClock`, read when it happened). No device or peer
 * identifiers (architecture §9.2). AdvertisementSeen has the id of the link it led to.
 */
data class LinkUpEvent(val link: LinkId, val phase: LinkUpPhase, val role: LinkRole, val atMs: Long)

/** One whole link frame from a Ready link. */
class InboundFrame(val link: LinkId, val channel: Channel, val bytes: ByteArray)

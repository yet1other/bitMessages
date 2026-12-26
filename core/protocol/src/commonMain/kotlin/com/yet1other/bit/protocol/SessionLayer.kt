package com.yet1other.bit.protocol

import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What protects and carries inner payloads end to end (architecture §2.4): one Noise session per peer
 * ([SessionManager]). `:core:messaging` sends and receives inner payloads through it and never sees a key.
 */
interface SessionLayer {
    /** Seals [inner] for [to] and hands it to the mesh. Suspends only for the session owner's turn. */
    suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult

    /**
     * [send] only over the link that [to] proved to be at the other end of ([bound]): never over a relay or another link. NoRoute when there is none.
     * The default, for test doubles of other modules, has none.
     */
    suspend fun sendBound(to: PeerId, inner: ByteArray): SessionSendResult = SessionSendResult.NoRoute

    /**
     * The Ready link of each peer that proved in its session, with LINK_BIND, to be at the other end of it (ADR-013). It is gone with the link and
     * with the session, and stays over a renewal of the session with the same keys.
     */
    val bound: StateFlow<Map<PeerId, LinkId>> get() = NO_LINKS

    /** Opened inner payloads, after the replay window. */
    val received: Flow<InboundPayload>

    /**
     * [peer] did not answer end to end what was sent in its session: it may have restarted behind relays, and then it
     * cannot open anything and cannot say so (ADR-030 amendment 2). Starts a handshake beside the session, unless the
     * peer has a link of its own or something of it opened lately. Never suspends; the session stays in use meanwhile.
     */
    fun doubt(peer: PeerId) = Unit

    /**
     * Ends every session and handshake of a run that is over and zeroes their keys. What an earlier handshake or a
     * crypto provider copied is left to the garbage collector, and the identity keys stay with their owner. Call it only once the scope of this layer
     * is cancelled and joined: the keys have one owner. A [send] that still waits, or comes later, gets an answer and
     * sends nothing. No default: an implementation with keys must not forget it.
     */
    fun close()

    /** Peers with an Established session: M2 reachability ("Nearby") and the lock icon. */
    val established: StateFlow<Set<PeerId>>

    /**
     * The keys the handshake of the current session with [peer] proved (ADR-029), or null without a session. Any
     * thread; never suspends.
     */
    fun establishedPeer(peer: PeerId): EstablishedPeer?

    /** Each time a session is Established: the peer's proven keys (ADR-029), for its `peer` row. */
    val peers: Flow<EstablishedPeer>

    val counters: StateFlow<SessionCounters>

    /**
     * What each peer's app understands, from its latest handshake. Updated before [peers] and [established] show
     * the session, so a send that follows either sees it. A peer never seen reads as [PeerCapabilities.NONE].
     */
    val capabilities: StateFlow<Map<PeerId, PeerCapabilities>> get() = NO_CAPABILITIES
}

private val NO_LINKS: StateFlow<Map<PeerId, LinkId>> = MutableStateFlow(emptyMap())
private val NO_CAPABILITIES: StateFlow<Map<PeerId, PeerCapabilities>> = MutableStateFlow(emptyMap())

/**
 * [bound]: it came over the link of [SessionLayer.bound], with no hop between, and opened with the keys of the current session. Only this says that
 * the peer is near: [hops] can be changed by any phone on the way.
 */
class InboundPayload(val from: PeerId, val hops: Int, val ingress: LinkId, val inner: ByteArray, val bound: Boolean = false)

/**
 * A peer whose `PeerId` the handshake proved: fingerprint = SHA-256(domain ‖ noiseKey ‖ signingKey). [epoch]
 * names this session (first 4 bytes of the handshake hash, never 0): hop acks carry it (ADR-028).
 */
class EstablishedPeer(
    val peer: PeerId,
    val fingerprint: ByteArray,
    val noiseKey: ByteArray,
    val signingKey: ByteArray,
    val epoch: Int = 0,
    /** What the peer's app understands beyond M2, from its handshake payload. */
    val capabilities: PeerCapabilities = PeerCapabilities.NONE,
)

sealed interface SessionSendResult {
    /**
     * Queued on [link] (and [links]); the attempt is hop-acked when all [packetIds] are, by acks of the same [epoch] (the session
     * it was sealed in, ADR-028).
     */
    data class Sent(
        val packetIds: List<Long>,
        val link: LinkId,
        val epoch: Int = 0,
        /** Every link that took the whole attempt, [link] first; more than one only toward relays. */
        val links: List<LinkId> = listOf(link),
        /**
         * It went over the peer's own link. Otherwise it went to neighbors that relay it, and their hop acks have epoch 0
         * (custody: the recipient has not opened it yet, ADR-028 amendment 2026-12-13).
         */
        val direct: Boolean = true,
    ) : SessionSendResult

    /** No Established session with the peer (yet). */
    data object NoSession : SessionSendResult
    data object NoRoute : SessionSendResult
    data object Backpressure : SessionSendResult
}

/** Session counters of architecture §9.3 (no identifiers). */
data class SessionCounters(
    /** Message 1 written (this side initiated). */
    val handshakesStarted: Long = 0,
    val handshakesCompleted: Long = 0,
    val handshakeFailures: Long = 0,
    val identityBindFailures: Long = 0,
    val replays: Long = 0,
    val openFailures: Long = 0,
    /** Handshake packets dropped because their claimed sender, or all senders, cost too much work or memory. */
    val handshakesLimited: Long = 0,
    // What a full queue did not take ([SessionManager] says what happens then).
    /** Packets that came while the session owner was behind: not opened, not hop-acked. */
    val packetsDropped: Long = 0,
    /** Sends answered with Backpressure for the same reason. */
    val sendsRefused: Long = 0,
    /** Opened payloads that the inbox had no room for: not hop-acked, so the sender sends them again. */
    val payloadsRefused: Long = 0,
    val doubtsDropped: Long = 0,
    /** New sessions never told to [SessionLayer.peers]. */
    val peersDropped: Long = 0,
    /** LINK_BINDs that bound their link, and those that bound nothing: relayed, malformed, of an old session or with another nonce. */
    val linksBound: Long = 0,
    val bindsRefused: Long = 0,
)

/** Builds the session layer of one runtime run, for the identity the vault returned. */
fun interface SessionLayerFactory {
    fun create(identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope): SessionLayer

    /**
     * [directory]: who can be reached, so when a session ends. [known]: the user wrote to this peer (any thread), so
     * strangers never take its place. [nonces]: those of a Ready link, null while it is not one. A factory without this one has sessions
     * with neighbors only.
     */
    fun create(
        identity: IdentityKeys,
        mesh: MeshRouter,
        scope: CoroutineScope,
        directory: PeerDirectory,
        known: (PeerId) -> Boolean,
        nonces: (LinkId) -> LinkNonces?,
    ): SessionLayer = create(identity, mesh, scope)
}

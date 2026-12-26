@file:OptIn(ExperimentalCoroutinesApi::class)

package com.yet1other.bit.protocol

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.crypto.ChaChaPoly
import com.yet1other.bit.crypto.Ed25519
import com.yet1other.bit.crypto.IdentityProof
import com.yet1other.bit.crypto.KeyPair
import com.yet1other.bit.crypto.TransportCipher
import com.yet1other.bit.crypto.X25519
import com.yet1other.bit.mesh.BroadcastResult
import com.yet1other.bit.mesh.MeshCounters
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.MeshSendResult
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.Reachability
import com.yet1other.bit.mesh.ReceivedBroadcast
import com.yet1other.bit.mesh.ReceivedPacket
import com.yet1other.bit.mesh.wire.Announce
import com.yet1other.bit.mesh.wire.PacketId
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.mesh.wire.SignedBroadcast
import com.yet1other.bit.transport.HopAck
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/** A one-hop in-memory mesh between two session managers: no radio, no loss unless [drop] says so. */
internal class FakeMesh(val self: PeerId, private val scope: CoroutineScope) : MeshRouter {
    lateinit var other: FakeMesh
    val inbox = MutableSharedFlow<ReceivedPacket>(extraBufferCapacity = 256)
    val links = MutableStateFlow<Map<PeerId, LinkId>>(emptyMap())

    /** Every packet this side sent, in order. */
    val sent = mutableListOf<ReceivedPacket>()

    /** The same for every recipient, also one that is not [other]: those packets go nowhere. */
    val sentTo = mutableListOf<Triple<PeerId, ReceivedPacket, LinkId?>>()

    /** The relay a packet for a peer without a link goes to; null = no route. */
    var relay: LinkId? = LinkId(99)

    /** What the peer directory says. A Ready link counts as Nearby without an entry here. */
    val reachability = MutableStateFlow<Map<PeerId, Reachability>>(emptyMap())

    val directory = object : PeerDirectory {
        override val reachability get() = this@FakeMesh.reachability
    }

    fun heardOf(peer: PeerId, how: Reachability = Reachability.ViaHops(2)) = reachability.update { it + (peer to how) }

    /** True = the packet is lost on the way. */
    var drop: (PacketType, ByteArray) -> Boolean = { _, _ -> false }

    /** Time on the way; different values reorder packets. */
    var delayMs: () -> Long = { 0 }

    /** While true, sent packets wait here; [release] delivers them. */
    var hold = false
    private val held = mutableListOf<ReceivedPacket>()

    fun release() {
        hold = false
        held.forEach { other.inbox.tryEmit(it) }
        held.clear()
    }

    private var nextId = 1L

    /** Called when this side sealed twice with one key and nonce. */
    var onNonceReuse: () -> Unit = {}
    private val seals = HashMap<String, String>()

    /**
     * Finds nonce reuse without the keys. Test messages are short, so this part of a transport packet is padding
     * zeros: its ciphertext is the key stream of this key and nonce. Handshake messages 2 and 3 of one handshake
     * start with the same bytes and may only go out again unchanged.
     */
    private fun checkNonce(type: PacketType, payload: ByteArray) {
        val transport = type == PacketType.NoiseTransport
        val keyAndNonce = when {
            transport -> payload.copyOf(TransportCipher.NONCE_SIZE) + payload.copyOfRange(120, 152)
            isHandshake(2, type, payload) -> payload.copyOf(1 + 32)
            isHandshake(3, type, payload) -> payload.copyOf(1 + 48)
            else -> return
        }
        val data = if (transport) "" else payload.toHexString()
        val before = seals.put(keyAndNonce.toHexString(), data)
        if (before != null && (transport || before != data)) onNonceReuse()
    }

    override val received: Flow<ReceivedPacket> = inbox

    /** The links as `neighborLinks.value` shows them now, while its collectors still get those of [links]. */
    var linksNow: Map<PeerId, LinkId>? = null

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val neighborLinks: StateFlow<Map<PeerId, LinkId>> = object : StateFlow<Map<PeerId, LinkId>> by links {
        override val value get() = linksNow ?: links.value
    }

    /** The link the other side's packets come in on, when it is not the one of [links]. */
    var arrivesOn: LinkId? = null
    override val neighbors: StateFlow<Set<PeerId>> = links.map { it.keys }.stateIn(scope, SharingStarted.Eagerly, emptySet())
    override val counters: StateFlow<MeshCounters> = MutableStateFlow(MeshCounters())
    private val hopAckFlow = MutableSharedFlow<HopAck>(extraBufferCapacity = 256)
    override val hopAcks: Flow<HopAck> = hopAckFlow

    /** The LINK_HELLO nonces of the links; empty: no link can be bound. */
    val nonces = HashMap<LinkId, LinkNonces>()

    /** The link to [other] is [link] on this side; the two sides know each other's nonce, made from [seed]. */
    fun linkTo(link: LinkId, seed: Int) {
        val own = { mesh: FakeMesh -> ByteArray(16) { (seed + if (mesh.self < mesh.other.self) 0 else 100).toByte() } }
        nonces[link] = LinkNonces(sent = own(this), received = own(other))
        links.value = mapOf(other.self to link)
    }
    override val written: Flow<Long> = emptyFlow()

    // The session layer has no broadcasts. Written out, so the interface needs no defaults for this fake.
    override val broadcasts: Flow<ReceivedBroadcast> = emptyFlow()
    override fun broadcast(payload: SignedBroadcast): BroadcastResult = fail("no broadcasts here")
    override fun setAnnounce(announce: Announce) = fail("no announces here")
    override fun announceOn(link: LinkId): BroadcastResult = fail("no announces here")

    override fun sendDirected(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean): MeshSendResult {
        checkNonce(type, payload)
        val link = links.value[to] ?: relay ?: return MeshSendResult.NoRoute
        return deliver(to, type, payload, link, via = null)
    }

    override fun sendDirected(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean, via: LinkId?): MeshSendResult =
        if (via == null) sendDirected(to, type, payload, padded) else sendVia(to, type, payload, padded, via)

    /** [MeshRouter.sendDirected] on one link: [via] must be one of ours, a neighbor's or the relay. */
    fun sendVia(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean, via: LinkId): MeshSendResult {
        checkNonce(type, payload)
        if (via !in links.value.values && via != relay) return MeshSendResult.NoRoute
        return deliver(to, type, payload, via, via)
    }

    private fun deliver(to: PeerId, type: PacketType, payload: ByteArray, link: LinkId, via: LinkId?): MeshSendResult {
        val id = PacketId(nextId++)
        // As the other side sees it: over its own link to us, or from its relay.
        val direct = links.value[to] == link && ::other.isInitialized && self in other.links.value
        val ingress = if (direct) other.arrivesOn ?: other.links.value.getValue(self) else if (::other.isInitialized) other.relay ?: LinkId(99) else link
        val packet = ReceivedPacket(type, self, id, if (direct) 0 else 2, ingress, payload, 0)
        sentTo += Triple(to, packet, via)
        if (to != other.self) return MeshSendResult.Sent(listOf(id), link)
        sent += packet
        when {
            drop(type, payload) -> Unit
            hold -> held += packet
            else -> when (val ms = delayMs()) {
                0L -> other.inbox.tryEmit(packet)
                else -> scope.launch {
                    delay(ms)
                    other.inbox.tryEmit(packet)
                }
            }
        }
        return MeshSendResult.Sent(listOf(id), link)
    }

    /** Hop acks this side sent: (packet ids, epoch). */
    val acked = mutableListOf<Pair<List<Long>, Int>>()

    override fun ackOpened(packet: ReceivedPacket, epoch: Int) {
        acked += packet.parts.map { it.value } to epoch
        if (::other.isInitialized) other.hopAckFlow.tryEmit(HopAck(packet.ingress, packet.parts.map { it.value }, epoch))
    }

    /** Puts [packet] into this side's inbox as if it came over the air. */
    fun inject(packet: ReceivedPacket) {
        inbox.tryEmit(packet)
    }

    /** [payload] arrives at this side as a new packet that names the other side as its sender. */
    fun injectFromOther(type: PacketType, payload: ByteArray, hops: Int = 0, ingress: LinkId = LinkId(1)) =
        inject(ReceivedPacket(type, other.self, PacketId(-nextId++), hops, ingress, payload, 0))

    fun handshakes(stage: Int): List<ReceivedPacket> = sent.filter { isHandshake(stage, it.type, it.payload) }

    fun transports(): List<ReceivedPacket> = sent.filter { it.type == PacketType.NoiseTransport }
}

internal fun isHandshake(stage: Int, type: PacketType, payload: ByteArray) =
    type == PacketType.NoiseHandshake && payload[0].toInt() == stage

/** Message 1 is an ephemeral key and proves nothing: anyone can make one in any name. */
internal fun madeUpMessage1(): ByteArray = byteArrayOf(1) + X25519.generate().publicKey

/** A correct payload of message 2 or 3 for the identity [signing]. */
internal fun provenPayload(signing: KeyPair, handshakeHash: ByteArray): ByteArray =
    HandshakePayload(SessionManager.PROTOCOL_VERSION, signing.publicKey, IdentityProof.sign(signing.privateKey, handshakeHash)).encode()

internal fun ByteArray.flip(at: Int): ByteArray = copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }

internal class SessionPair(
    val a: SessionManager,
    var b: SessionManager,
    val ma: FakeMesh,
    val mb: FakeMesh,
    private val newB: () -> SessionManager,
) {
    /** B's app starts again: the same keys, no session. Nobody is told. */
    fun restartB() {
        b = newB()
    }

    private val aFirst = ma.self < mb.self

    /** The lower PeerId starts the first handshake. */
    val initiator get() = if (aFirst) a else b
    val responder get() = if (aFirst) b else a
    val initiatorMesh = if (aFirst) ma else mb
    val responderMesh = if (aFirst) mb else ma
}

/** Zero bytes: SessionManager keeps every repeat and retry time exact. Test code only (review 3.5 finding 13). */
internal val NO_JITTER = RandomBytes { ByteArray(it) }

/** A message each way opens. */
internal suspend fun TestScope.assertWorks(p: SessionPair, text: String) {
    val atB = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { p.b.received.first() }
    val atA = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { p.a.received.first() }
    assertIs<SessionSendResult.Sent>(p.a.send(p.mb.self, "$text a".encodeToByteArray()), text)
    assertIs<SessionSendResult.Sent>(p.b.send(p.ma.self, "$text b".encodeToByteArray()), text)
    runCurrent()
    assertTrue(atB.isCompleted && atA.isCompleted, "$text: both messages open")
    assertEquals("$text a", atB.await().inner.decodeToString())
    assertEquals("$text b", atA.await().inner.decodeToString())
}

/**
 * BouncyCastle refuses to seal with the key and nonce that its shared cipher tried to open last. Here both sides share
 * one; a phone never opens with its own send key. So each failed open (a counter) is followed by another one. That also
 * hides real reuse from BouncyCastle; FakeMesh.checkNonce finds it. Every manager needs it, also one made by a restart.
 */
private fun CoroutineScope.clearSharedCipherAfterFailedOpens(session: SessionManager) {
    launch(Dispatchers.Unconfined) {
        session.counters.collect { ChaChaPoly.open(ByteArray(32), ByteArray(12), ByteArray(0), ByteArray(32)) }
    }
}

/** Two session managers whose link becomes Ready on both at the same moment, or who hear of each other over hops. */
internal fun TestScope.sessionPair(
    fallbackMs: Long = SessionManager.FALLBACK_MS,
    capabilitiesA: PeerCapabilities = PeerCapabilities.SUPPORTED,
    capabilitiesB: PeerCapabilities = PeerCapabilities.SUPPORTED,
    linked: Boolean = true,
    knownB: (PeerId) -> Boolean = { false },
    /** The peer directory of each side; the fake one ([FakeMesh.reachability]) unless a test gives the production one. */
    directory: (FakeMesh) -> PeerDirectory = { it.directory },
    /** The random bytes of each manager; exact times unless a test spreads them. */
    random: (FakeMesh) -> RandomBytes = { NO_JITTER },
    /** Where A runs, instead of the test's dispatcher. */
    contextA: CoroutineContext = EmptyCoroutineContext,
    before: (FakeMesh, FakeMesh) -> Unit = { _, _ -> },
): SessionPair {
    val clock = MonotonicClock { testScheduler.currentTime }
    val a = IdentityKeys(X25519.generate(), Ed25519.generate())
    val b = IdentityKeys(X25519.generate(), Ed25519.generate())
    val ma = FakeMesh(PeerId.of(a.peerId), backgroundScope)
    val mb = FakeMesh(PeerId.of(b.peerId), backgroundScope)
    ma.other = mb
    mb.other = ma
    for (mesh in listOf(ma, mb)) mesh.onNonceReuse = { launch { fail("a key and nonce sealed twice") } }
    before(ma, mb)
    val sa = SessionManager(a, ma, CoroutineScope(backgroundScope.coroutineContext + contextA), clock, fallbackMs = fallbackMs, ownCapabilities = capabilitiesA, directory = directory(ma), linkSender = LinkSender(ma::sendVia), random = random(ma), nonces = ma.nonces::get)
    var runB: Job? = null
    val newB = {
        runB?.cancel()
        val job = Job(backgroundScope.coroutineContext[Job]).also { runB = it }
        val scope = CoroutineScope(backgroundScope.coroutineContext + job)
        SessionManager(b, mb, scope, clock, { X25519.generate() }, fallbackMs, capabilitiesB, knownB, directory(mb), LinkSender(mb::sendVia), random(mb), mb.nonces::get)
            .also { scope.clearSharedCipherAfterFailedOpens(it) }
    }
    val sb = newB()
    backgroundScope.clearSharedCipherAfterFailedOpens(sa)
    runCurrent()
    if (linked) {
        ma.links.value = mapOf(mb.self to LinkId(1))
        mb.links.value = mapOf(ma.self to LinkId(1))
    } else {
        ma.heardOf(mb.self)
        mb.heardOf(ma.self)
        runCurrent()
    }
    return SessionPair(sa, sb, ma, mb, newB)
}

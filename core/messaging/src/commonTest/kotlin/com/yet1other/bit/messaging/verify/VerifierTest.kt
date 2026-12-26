package com.yet1other.bit.messaging.verify

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.Ed25519
import com.yet1other.bit.crypto.VerifyCode
import com.yet1other.bit.crypto.X25519
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.chat.ProvenPeer
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.messaging.ScanProgress
import com.yet1other.bit.messaging.block.Blocks
import com.yet1other.bit.messaging.block.SessionPastBlocks
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.live.KnownPeers
import com.yet1other.bit.protocol.EstablishedPeer
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionCounters
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.IdentityKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The [Verifier] against a session layer of the test: what the air cannot make. */
@OptIn(ExperimentalCoroutinesApi::class)
class VerifierTest {
    private val them = IdentityKeys(X25519.generate(), Ed25519.generate())
    private val peer = PeerId.of(them.peerId)
    private val text = VerifyCode.text(them.noiseStatic.publicKey, them.signing, ByteArray(16) { 7 })

    private inner class FakeSession(var fingerprint: ByteArray = them.fingerprint) : SessionLayer {
        val sent = mutableListOf<InnerPayload>()
        override suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult = error("only over the bound link")
        override suspend fun sendBound(to: PeerId, inner: ByteArray): SessionSendResult {
            sent += (InnerPayload.decode(inner) as Decoded.Ok).value
            return SessionSendResult.Sent(listOf(1), LinkId(1), 1)
        }
        override val bound = MutableStateFlow(mapOf(peer to LinkId(1)))
        override val received = emptyFlow<Nothing>()
        override val established = MutableStateFlow(setOf(peer))
        override fun establishedPeer(peer: PeerId) = EstablishedPeer(peer, fingerprint, them.noiseStatic.publicKey, them.signing.publicKey)
        override val capabilities = MutableStateFlow(emptyMap<PeerId, PeerCapabilities>())
        override val peers = emptyFlow<EstablishedPeer>()
        override val counters = MutableStateFlow(SessionCounters())
        override fun close() = Unit
    }

    private lateinit var daos: DatabaseDaos
    private lateinit var known: KnownPeers

    private suspend fun TestScope.verifier(session: SessionLayer): Verifier {
        val dispatcher = StandardTestDispatcher(testScheduler)
        daos = DatabaseDaos.create(
            AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver),
            AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher),
        )
        known = KnownPeers(daos.chats, daos.verified)
        val random = Random(1)
        val vault = DefaultKeyVault(MemorySecretStore()).also { it.createIdentity() }
        return Verifier(
            backgroundScope, vault, daos.verified, isBlocked = { false }, onVerified = known::setVerified,
            MonotonicClock { testScheduler.currentTime }, WallClock { 1 }, RandomBytes { random.nextBytes(it) },
        ).also { it.attach(session, backgroundScope) }
    }

    @Test
    fun nothingOfItGoesToABlockedPeer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val daos = DatabaseDaos.create(
            AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver),
            AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher),
        )
        val blocks = Blocks(daos.blocks)
        val session = FakeSession()
        val past = SessionPastBlocks(session, blocks)
        val request = InnerPayload.encode(InnerPayload.VerifyRequest(InnerPayload.OneTimeValue(ByteArray(16))))
        assertIs<SessionSendResult.Sent>(past.sendBound(peer, request))
        blocks.block(peer, 0)
        assertEquals(SessionSendResult.NoSession, past.sendBound(peer, request))
        assertEquals(1, session.sent.size)
    }

    /** A peer id is only 8 bytes of the fingerprint. */
    @Test
    fun aCodeWithOtherKeysThanTheSessionsIsAnotherPerson() = runTest {
        val session = FakeSession(them.fingerprint.copyOf().also { it[31]++ })
        val steps = verifier(session).scan(text, expected = peer).toList()
        assertEquals(listOf<ScanProgress>(ScanProgress.OtherPerson(peer)), steps)
        assertEquals(emptyList(), session.sent)
    }

    @Test
    fun aSafetyNumberOfOtherKeysThanTheSessionsVerifiesNobody() = runTest {
        val session = FakeSession(them.fingerprint.copyOf().also { it[31]++ })
        val verifier = verifier(session)
        daos.chats.recordPeer(ProvenPeer(peer.toBytes(), them.fingerprint, them.noiseStatic.publicKey, them.signing.publicKey), 0)
        assertFalse(verifier.confirm(peer, them.fingerprint))
        session.fingerprint = them.fingerprint
        assertTrue(verifier.confirm(peer, them.fingerprint))
    }

    /** The announce gate keeps room for them. */
    @Test
    fun whoIsNotVerifiedAnyMoreIsOnlyKnownIfTheUserWroteToThem() = runTest {
        val verifier = verifier(FakeSession())
        daos.chats.recordPeer(ProvenPeer(peer.toBytes(), them.fingerprint, them.noiseStatic.publicKey, them.signing.publicKey), 0)
        for (wrote in listOf(false, true)) {
            if (wrote) known.add(peer)
            assertTrue(verifier.confirm(peer, them.fingerprint))
            assertTrue(peer in known)
            assertTrue(verifier.unverify(peer))
            assertEquals(wrote, peer in known)
        }
    }

    @Test
    fun whoLeavesTheScanStopsAsking() = runTest {
        val session = FakeSession()
        val verifier = verifier(session)
        val steps = mutableListOf<ScanProgress>()
        val scan = backgroundScope.launch { verifier.scan(text, null).collect(steps::add) }
        advanceTimeBy(7_000)
        assertIs<ScanProgress.Waiting>(steps.single())
        assertEquals(3, session.sent.size)
        scan.cancel()
        advanceTimeBy(60_000)
        assertEquals(3, session.sent.size)
    }

    @Test
    fun aNewScanEndsTheOneBefore() = runTest {
        val session = FakeSession()
        val verifier = verifier(session)
        val steps = mutableListOf<ScanProgress>()
        backgroundScope.launch { verifier.scan(text, null).collect(steps::add) }
        runCurrent()
        val next = mutableListOf<ScanProgress>()
        backgroundScope.launch { verifier.scan(text, null).collect(next::add) }
        runCurrent()
        assertEquals(ScanProgress.Failed.NoAnswer, steps.last())
        assertEquals(1, next.size)
        advanceTimeBy(7_000)
        assertEquals(4, session.sent.size, "the timers of the first one are gone, those of the second go on")
    }
}

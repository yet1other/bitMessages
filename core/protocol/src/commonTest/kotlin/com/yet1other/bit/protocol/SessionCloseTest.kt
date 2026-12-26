package com.yet1other.bit.protocol

import com.yet1other.bit.crypto.HandshakeFailure
import com.yet1other.bit.crypto.HandshakeStep
import com.yet1other.bit.crypto.OpenResult
import com.yet1other.bit.mesh.wire.PacketType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The end of a run ([SessionLayer.close]): the session keys go, and nobody is left waiting. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionCloseTest {

    @Test
    fun noKeyOpensOrSealsAfterTheClose() = runTest {
        val p = sessionPair()
        advanceTimeBy(1_000)
        runCurrent()
        assertWorks(p, "before")
        val ciphers = p.a.ciphers()
        assertTrue(ciphers.isNotEmpty())
        // A recorded packet that A has not seen: its keys would open it.
        p.ma.hold = true
        p.mb.hold = true
        assertIs<SessionSendResult.Sent>(p.b.send(p.ma.self, "recorded".encodeToByteArray()))
        val recorded = p.mb.transports().last().payload

        p.a.close()

        ciphers.forEach {
            assertIs<OpenResult.Invalid>(it.open(recorded))
            assertFailsWith<IllegalStateException> { it.seal(ByteArray(1)) }
        }
        assertEquals(emptyList(), p.a.ciphers())
        assertEquals(emptySet(), p.a.established.value)
        assertNull(p.a.establishedPeer(p.mb.self))
        assertTrue(p.a.capabilities.value.isEmpty())
    }

    @Test
    fun theKeysOfAnUnconfirmedHandshakeGoToo() = runTest {
        val lost: (PacketType, ByteArray) -> Boolean = { type, payload -> isHandshake(3, type, payload) }
        val p = sessionPair(before = { a, b -> a.drop = lost; b.drop = lost })
        advanceTimeBy(500)
        runCurrent()
        val cipher = p.initiator.ciphers().single()
        assertEquals(emptySet(), p.initiator.established.value)

        p.initiator.close()
        assertFailsWith<IllegalStateException> { cipher.seal(ByteArray(1)) }
    }

    @Test
    fun handshakesInProgressEndOnBothSides() = runTest {
        val lost: (PacketType, ByteArray) -> Boolean = { type, payload -> isHandshake(2, type, payload) }
        val p = sessionPair(before = { a, b -> a.drop = lost; b.drop = lost })
        advanceTimeBy(500)
        runCurrent()
        val handshakes = listOf(p.a, p.b).map { it.handshakes().also { all -> assertTrue(all.isNotEmpty()) } }

        p.a.close()
        p.b.close()

        handshakes.flatten().forEach { assertEquals(HandshakeFailure.State, assertIs<HandshakeStep.Failed>(it.readMessage(ByteArray(96))).reason) }
        assertEquals(emptyList(), p.a.handshakes() + p.b.handshakes())
    }

    @Test
    fun aSendThatWaitsIsAnsweredAndSoIsALaterOne() = runTest {
        val p = sessionPair()
        advanceTimeBy(1_000)
        runCurrent()
        val sent = p.ma.sentTo.size
        // Queued for the owner, which does not run any more.
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { p.a.send(p.mb.self, ByteArray(1)) }
        p.a.close()
        backgroundScope.cancel()

        assertEquals(SessionSendResult.NoSession, waiting.await())
        assertEquals(SessionSendResult.Backpressure, p.a.send(p.mb.self, ByteArray(1)))
        assertEquals(sent, p.ma.sentTo.size)
    }
}

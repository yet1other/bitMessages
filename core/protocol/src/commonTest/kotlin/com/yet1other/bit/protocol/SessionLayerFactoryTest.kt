package com.yet1other.bit.protocol

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.crypto.Ed25519
import com.yet1other.bit.crypto.X25519
import com.yet1other.bit.protocol.di.DefaultSessionLayerFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SessionLayerFactoryTest {
    @Test
    fun theFactoryGivesTheSessionLayerTheAppsRandomBytes() = runTest {
        // Review 3.5 finding 13: without them production would lose the jitter and every test would still pass.
        var asked = 0
        val random = RandomBytes { size -> asked++; ByteArray(size) { 1 } }
        val a = IdentityKeys(X25519.generate(), Ed25519.generate())
        val b = IdentityKeys(X25519.generate(), Ed25519.generate())
        val ma = FakeMesh(PeerId.of(a.peerId), backgroundScope)
        val mb = FakeMesh(PeerId.of(b.peerId), backgroundScope)
        ma.other = mb
        mb.other = ma
        DefaultSessionLayerFactory(MonotonicClock { testScheduler.currentTime }, random)
            .create(a, ma, backgroundScope, ma.directory, known = { false }, nonces = { null })
        runCurrent()
        ma.links.value = mapOf(mb.self to LinkId(1)) // a message 1 repeat or the fallback is spread
        runCurrent()
        assertTrue(asked > 0)
    }
}

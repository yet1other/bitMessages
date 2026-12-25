package com.yet1other.bit.messaging.delivery

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.ActorStateOwner
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.protocol.EstablishedPeer
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.protocol.SessionCounters
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class DeliveryEngineTest {
    private object NoSession : SessionLayer {
        override suspend fun send(to: PeerId, inner: ByteArray): SessionSendResult = SessionSendResult.NoRoute
        override val received = emptyFlow<Nothing>()
        override val established = MutableStateFlow(emptySet<PeerId>())
        override fun establishedPeer(peer: PeerId): EstablishedPeer? = null
        override val capabilities = MutableStateFlow(emptyMap<PeerId, PeerCapabilities>())
        override val peers = emptyFlow<EstablishedPeer>()
        override val counters = MutableStateFlow(SessionCounters())
        override fun close() = Unit
    }

    /** Nobody reads the Outbox a second time: without this event it is not sent before the next start. */
    @Test
    fun theOutboxReadAtTheStartEntersAlsoAFullMailbox() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
        val engine = DeliveryEngine(
            CoroutineScope(backgroundScope.coroutineContext + dispatcher), NoSession, daos.messages,
            MonotonicClock { testScheduler.currentTime }, WallClock { testScheduler.currentTime },
        )
        repeat(ActorStateOwner.DEFAULT_INBOX) { engine.offer(DeliveryEvent.RouteChanged) }
        assertFalse(engine.offer(DeliveryEvent.RouteChanged), "full")

        val id = MessageId(1, 2)
        // Before the actor's first turn: the mailbox is still full when it asks.
        val restoring = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.offerUntilTaken(DeliveryEvent.Restored(listOf(RestoredEntry(id, PeerId(9), sent = false)))) }
        advanceTimeBy(1_000)
        assertEquals(setOf(id), engine.state.value.entries.keys)
        assertFalse(restoring.isActive)
    }
}

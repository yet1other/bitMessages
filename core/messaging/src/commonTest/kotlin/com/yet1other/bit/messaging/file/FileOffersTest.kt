package com.yet1other.bit.messaging.file

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.file.NewFile
import com.yet1other.bit.database.file.StoredAt
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.media.file.DefaultFileStore
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.delivery.DeliveryEvent
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.messaging.sim.SimDisk
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** Delivery hears of the changes in the order of the rows. */
@OptIn(ExperimentalCoroutinesApi::class)
class FileOffersTest {
    @Test
    fun aCancelRightAfterTheSendReachesDeliveryAfterIt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
        val peer = PeerId(7)
        val chat = daos.chats.ensurePrivateChat(peer.toBytes(), 1)
        val random = Random(3)
        val bytes = RandomBytes { random.nextBytes(it) }
        val wall = WallClock { 1_000_000 }
        val disk = SimDisk().also { it.contents["/tmp/a"] = ByteArray(10) }

        // The row is there, and the one who wrote it was not on yet.
        val written = CompletableDeferred<MessageId>()
        val goOn = CompletableDeferred<Unit>()
        val rows = object : FileDao by daos.files {
            override suspend fun offer(message: NewOutgoing, file: NewFile, stored: StoredAt, encode: (senderSeq: Long) -> ByteArray) {
                daos.files.offer(message, file, stored, encode)
                written.complete(MessageId.of(message.messageId))
                goOn.await()
            }
        }
        val said = mutableListOf<DeliveryEvent>()
        val offers = FileOffers(rows, DefaultFileStore(disk, bytes, wall, dispatcher), { true }, wall, bytes, Mutex()) { said += it }

        launch { offers.send(chat, peer, "/tmp/a", "a.pdf", "", replyTo = null) { MessageStatus.QUEUED } }
        val id = written.await()
        launch { offers.cancel(chat, id) }
        runCurrent()
        goOn.complete(Unit)
        runCurrent()

        val offer = MessageId.of(assertNotNull(daos.files.file(id.toBytes())?.offer_event))
        assertEquals("CANCELLED", daos.files.file(id.toBytes())?.state)
        assertEquals(listOf(DeliveryEvent.Enqueued(offer, peer), DeliveryEvent.Cancelled(listOf(offer))), said.take(2))
    }

    /** The entry decides, not the age of the message: that limit is for a failed one. */
    @Test
    fun sendAgainOfAWaitingOfferKeepsItAndOfAnAckedOneDoesNothing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
        val peer = PeerId(7)
        val chat = daos.chats.ensurePrivateChat(peer.toBytes(), 1)
        val random = Random(4)
        val bytes = RandomBytes { random.nextBytes(it) }
        var now = 1_000_000L
        val wall = WallClock { now }
        val disk = SimDisk().also { it.contents["/tmp/a"] = ByteArray(10) }
        val said = mutableListOf<DeliveryEvent>()
        val offers = FileOffers(daos.files, DefaultFileStore(disk, bytes, wall, dispatcher), { true }, wall, bytes, Mutex()) { said += it }
        val id = assertIs<SendFileResult.Committed>(offers.send(chat, peer, "/tmp/a", "a.pdf", "", replyTo = null) { MessageStatus.QUEUED }).id
        val row = assertNotNull(daos.files.file(id.toBytes()))
        val offer = MessageId.of(assertNotNull(row.offer_event))
        suspend fun again(): SendAgainResult? {
            said.clear()
            return offers.sendAgainLocked(chat, id) { MessageStatus.SENDING }
        }

        now += 365L * 24 * 60 * 60_000
        for (tried in listOf(false, true)) {
            if (tried) daos.messages.markInFlight(offer.toBytes(), 1)
            assertEquals(SendAgainResult.Queued, again())
            assertEquals(listOf<DeliveryEvent>(DeliveryEvent.SendNow(listOf(offer), peer)), said)
        }
        val after = assertNotNull(daos.files.file(id.toBytes()))
        assertContentEquals(row.offer_event, after.offer_event)
        assertContentEquals(row.file_key, after.file_key)
        assertEquals(row.offer to row.expires_at, after.offer to after.expires_at)
        assertEquals(listOf(offer), daos.messages.openOutbox().map { MessageId.of(it.message_id) })

        now = 1_000_001
        daos.messages.markDelivered(offer.toBytes(), now)
        assertEquals(SendAgainResult.NotInOutbox, again())
        assertEquals(emptyList(), said)
        assertContentEquals(row.offer_event, daos.files.file(id.toBytes())?.offer_event)
        assertEquals(emptyList(), daos.messages.openOutbox())
    }
}

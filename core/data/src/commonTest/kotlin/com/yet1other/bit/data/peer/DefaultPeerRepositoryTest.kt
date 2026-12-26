package com.yet1other.bit.data.peer

import app.cash.turbine.test
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toBytes
import com.yet1other.bit.data.live.NoPeers
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.PeersByIds
import com.yet1other.bit.database.People
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.database.peer.AnnouncedPeer
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Over a real database, on the JVM and on iOS. */
class DefaultPeerRepositoryTest {
    private val alex = PeerId(0x3F2A_9C1E_77B0_D45A)
    private val stranger = PeerId(0x0102_0304_0506_0708)

    private fun TestScope.dispatchers(): AppDispatchers {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher)
    }

    private fun TestScope.daos(): DatabaseDaos {
        val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        return DatabaseDaos.create(database, dispatchers())
    }

    private fun bytes(id: PeerId) = id.value.toBytes()

    private fun nobody(id: PeerId, avatar: Avatar) = Peer(
        id, nickname = null, avatar = avatar, verified = false, favorite = false, blocked = false, lastSeen = null, known = false,
    )

    @Test
    fun aPeerNobodyStoredIsTheCodeAndTheDefaultAvatarUntilTheRowComes() = runTest {
        val daos = daos()
        DefaultPeerRepository(daos.peers, daos.blocks, dispatchers()).peer(alex).test {
            val unknown = awaitItem()
            assertEquals(nobody(alex, Avatar.Shape(0x22, 0x0F)), unknown)
            assertEquals(PeerName(null, "3F2A"), unknown.name)

            daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
            assertEquals(unknown.copy(lastSeen = Instant.fromEpochMilliseconds(7)), awaitItem(), "a row alone does not make a peer known")

            daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex #0102", 0x100501, sequence = 1))
            assertEquals(
                unknown.copy(nickname = "Alex", avatar = Avatar.Emoji(5, 1), lastSeen = Instant.fromEpochMilliseconds(7)),
                awaitItem(),
            )
        }
    }

    @Test
    fun aNewerAnnounceWithoutAnAvatarBringsTheDefaultBack() = runTest {
        val daos = daos()
        daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
        val repository = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers())
        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex", 0x100501, sequence = 1))
        assertEquals(Avatar.Emoji(5, 1), repository.peer(alex).first().avatar)

        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex", avatarSeed = null, sequence = 2))

        assertEquals(Avatar.Shape(0x22, 0x0F), repository.peer(alex).first().avatar)
    }

    @Test
    fun aPeerIsKnownOnceTheUserWrote() = runTest {
        val daos = daos()
        val chat = daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
        val repository = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers())
        assertFalse(repository.peer(alex).first().known)

        daos.messages.insertOutgoing(NewOutgoing(ByteArray(16) { 1 }, chat, bytes(alex), "hi", 10, 999, MessageStatus.QUEUED))

        assertTrue(repository.peer(alex).first().known)
        assertTrue(repository.peers(setOf(alex)).first().getValue(alex).known)
    }

    @Test
    fun aSetHasOneEntryForEachId() = runTest {
        val daos = daos()
        daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
        daos.chats.ensurePrivateChat(bytes(PeerId(5)), nowMs = 7)
        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex", null, sequence = 1))
        val repository = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers())

        val peers = repository.peers(setOf(alex, stranger)).first()

        assertEquals(setOf(alex, stranger), peers.keys)
        assertEquals("Alex", peers.getValue(alex).nickname)
        assertEquals(nobody(stranger, Avatar.Shape(0x1E, 0x01)), peers[stranger])
        assertEquals(emptyMap(), repository.peers(emptySet()).first())
    }

    /** An author of the Live area has no row and can be blocked. */
    @Test
    fun somebodyBlockedIsSoWithAndWithoutARow() = runTest {
        val daos = daos()
        daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
        val repository = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers())
        suspend fun blocked() = repository.peers(setOf(alex, stranger)).first().filterValues { it.blocked }.keys
        assertEquals(emptySet(), blocked())

        for (id in listOf(alex, stranger)) {
            daos.blocks.block(bytes(id), nowMs = 8)
            assertTrue(repository.peer(id).first().blocked)
        }
        assertEquals(setOf(alex, stranger), blocked())

        repository.peer(stranger).test {
            assertTrue(awaitItem().blocked)
            daos.blocks.unblock(bytes(stranger))
            assertFalse(awaitItem().blocked)
        }
        assertEquals(setOf(alex), blocked())
    }

    /** Every session and message writes to the two tables, and an announce the UI cannot tell from the last one may come. */
    @Test
    fun whatChangesNothingShownIsNotEmitted() = runTest {
        val daos = daos()
        daos.chats.ensurePrivateChat(bytes(alex), nowMs = 7)
        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex", 0x000C03, sequence = 1))
        val repository = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers())
        val one = mutableListOf<Peer>()
        val set = mutableListOf<Map<PeerId, Peer>>()
        backgroundScope.launchCollect(repository.peer(alex), one)
        backgroundScope.launchCollect(repository.peers(setOf(alex, stranger)), set)
        runCurrent()

        daos.chats.ensurePrivateChat(bytes(alex), nowMs = 6) // seen earlier: last_seen stays
        runCurrent()
        daos.chats.ensurePrivateChat(bytes(PeerId(5)), nowMs = 8) // somebody else
        runCurrent()
        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Alex #3F2A", 0x000C03, sequence = 2)) // shown as before
        runCurrent()
        assertEquals(1 to 1, one.size to set.size)

        daos.peers.setAnnounced(AnnouncedPeer(bytes(alex).copyOf(32), "Sasha", 0x000C03, sequence = 3))
        runCurrent()
        assertEquals("Sasha" to "Sasha", one.last().nickname to set.last().getValue(alex).nickname)
        assertEquals(2 to 2, one.size to set.size)
    }

    /** A dispatcher that knows whether the code running now runs on it. */
    private class Marked(private val real: CoroutineDispatcher) : CoroutineDispatcher() {
        var running = false

        override fun dispatch(context: CoroutineContext, block: Runnable) = real.dispatch(
            context,
            Runnable {
                running = true
                try {
                    block.run()
                } finally {
                    running = false
                }
            },
        )
    }

    /** A store collects on the main thread, and the rows come again after every write to a peer or a chat. */
    @Test
    fun theRowsAreNotMappedOnTheCollectorsThread() = runTest {
        val default = Marked(StandardTestDispatcher(testScheduler))
        val readOnDefault = mutableListOf<Boolean>()
        val rows = object : AbstractList<PeersByIds>() {
            override val size = 1
            override fun get(index: Int): PeersByIds {
                readOnDefault += default.running
                return PeersByIds(bytes(alex), "Alex", null, 7, false, false, false)
            }
        }
        val dao = object : PeerDao by NoPeers {
            override fun peer(peerId: ByteArray): Flow<PeersByIds?> = error("not used")
            override fun peers(peerIds: Collection<ByteArray>): Flow<List<PeersByIds>> = flowOf(rows)
            override fun ids(): Flow<List<ByteArray>> = error("not used")
            override fun people(): Flow<List<People>> = error("not used")
            override suspend fun setAnnounced(announced: AnnouncedPeer) = error("not used")
            override suspend fun setSeen(announced: AnnouncedPeer, seenAtMs: Long) = error("not used")
        }

        val peers = DefaultPeerRepository(dao, daos().blocks, AppDispatchers(default = default)).peers(setOf(alex)).first()

        assertEquals("Alex", peers.getValue(alex).nickname)
        assertEquals(setOf(true), readOnDefault.toSet())
    }

    private fun <T> CoroutineScope.launchCollect(flow: Flow<T>, into: MutableList<T>) {
        launch { flow.collect { into += it } }
    }
}

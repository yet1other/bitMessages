package com.yet1other.bit.messaging.live

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.database.chat.ProvenPeer
import com.yet1other.bit.mesh.DefaultMeshRouter
import com.yet1other.bit.mesh.MeshCounters
import com.yet1other.bit.mesh.wire.BroadcastSeenSet
import com.yet1other.bit.mesh.wire.LiveMessage
import com.yet1other.bit.mesh.wire.PacketCodec
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.protocol.IdentityPacketSigner
import com.yet1other.bit.protocol.IdentityPacketVerifier
import com.yet1other.bit.protocol.PinningAnnounceGate
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [LiveFeed] and [KnownPeers] over the real router, the real signatures and fake links. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveFeedTest {
    private val own = seededKeys(1)

    private inner class Phone(val test: TestScope, known: KnownPeers? = null, seen: BroadcastSeenSet = BroadcastSeenSet()) {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        private val random = Random(1)
        val links = FakeLinks(PeerId.of(own.peerId))
        val router = DefaultMeshRouter(
            links.state.value.self, links, CoroutineScope(test.backgroundScope.coroutineContext + dispatcher),
            MonotonicClock { test.testScheduler.currentTime }, WallClock { test.wall() }, RandomBytes { random.nextBytes(it) },
            IdentityPacketSigner(own), IdentityPacketVerifier, PinningAnnounceGate { known?.contains(it) == true }, seen,
        )
        val feed = LiveFeed()
        val events = mutableListOf<LiveStreamEvent>()

        fun start() = feed.start(test.backgroundScope, dispatcher, router, links.links)

        fun collect(each: suspend (LiveStreamEvent) -> Unit = {}) {
            test.backgroundScope.launch(dispatcher, CoroutineStart.UNDISPATCHED) { feed.events.collect { each(it); events += it } }
        }

        fun started() = apply {
            collect()
            start()
            test.runCurrent()
        }

        fun shown(): List<String> = events.map {
            when (it) {
                is LiveStreamEvent.AreaChanged -> "area ${it.inArea}"
                is LiveStreamEvent.Joined -> "joined ${it.sender.nickname}"
                is LiveStreamEvent.Message -> "${it.sender.nickname}: ${it.text}"
            }
        }
    }

    private fun TestScope.wall() = 1_800_000_000_000L + testScheduler.currentTime
    private fun TestScope.remote(seed: Int) = Remote(seed) { wall() }
    private fun live(n: Int, text: String, replyTo: ByteArray? = null) = LiveMessage(ByteArray(16) { n.toByte() }, text, replyTo)

    @Test
    fun startReturnsSubscribedToTheSource() = runTest {
        // As DefaultLiveAreaRepository.start() does over its adapter: undispatched, with only a map in between.
        val phone = Phone(this)
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            phone.feed.events.map { it }.filter { true }.collect { phone.events += it }
        }
        assertEquals(1, phone.feed.subscriptions.value, "subscribed before launch returned")

        // The feed is subscribed to the mesh when its start() returns: nothing ran in between.
        val alex = remote(2)
        phone.start()
        val link = phone.links.ready(1, alex.peer)
        launch { phone.links.deliver(link, alex.announce()) }
        runCurrent()
        assertEquals(listOf("area 1", "joined Alex"), phone.shown(), "the first event is there")
    }

    @Test
    fun aPeerIsCountedBeforeItsMessageAndNamedFromItsAnnounce() = runTest {
        val phone = Phone(this).started()
        val alex = remote(2)
        // The link, the announce and the message before anyone runs: the links flow is collected last.
        val link = phone.links.ready(1, alex.peer)
        launch {
            phone.links.deliver(link, alex.announce())
            phone.links.deliver(link, alex.frame(live(1, "hi", replyTo = ByteArray(16) { 9 })))
        }
        runCurrent()

        assertEquals(listOf("area 1", "joined Alex", "Alex: hi"), phone.shown())
        val message = phone.events.last() as LiveStreamEvent.Message
        assertContentEquals(alex.keys.fingerprint.copyOf(16), message.sender.fingerprint)
        assertContentEquals(ByteArray(16) { 1 }, message.messageId)
        assertContentEquals(ByteArray(16) { 9 }, message.replyTo)
        assertEquals(wall(), message.sentAtMs)
    }

    @Test
    fun leavingAndComingBackJoinsAgainWithTheNextAnnounce() = runTest {
        val phone = Phone(this).started()
        val alex = remote(2)
        val first = phone.links.ready(1, alex.peer)
        phone.links.deliver(first, alex.announce())
        runCurrent()
        phone.links.gone(first)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS + 1)
        val second = phone.links.ready(2, alex.peer)
        runCurrent()
        assertEquals(listOf("area 1", "joined Alex", "area 0"), phone.shown(), "a link alone does not count")
        phone.links.deliver(second, alex.announce("Alexa"))
        runCurrent()

        assertEquals(listOf("area 1", "joined Alexa"), phone.shown().drop(3))
    }

    @Test
    fun aSecondLinkToTheSamePeerCountsOnce() = runTest {
        val phone = Phone(this).started()
        val alex = remote(2)
        val first = phone.links.ready(1, alex.peer)
        phone.links.deliver(first, alex.announce())
        phone.links.deliver(phone.links.ready(2, alex.peer), alex.announce())
        runCurrent()
        phone.links.gone(first)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS * 3)

        assertEquals(listOf("area 1", "joined Alex"), phone.shown())
    }

    private suspend fun TestScope.inAreaOverOneLink(): Triple<Phone, Remote, LinkId> {
        val phone = Phone(this).started()
        val alex = remote(2)
        val link = phone.links.ready(1, alex.peer)
        phone.links.deliver(link, alex.announce())
        runCurrent()
        phone.events.clear()
        return Triple(phone, alex, link)
    }

    @Test
    fun aPeerLeftOnlyAfterTheGrace() = runTest {
        val (phone, _, link) = inAreaOverOneLink()
        phone.links.gone(link)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS)
        assertEquals(emptyList(), phone.shown(), "just before")
        runCurrent()
        assertEquals(listOf("area 0"), phone.shown())
    }

    @Test
    fun aLinkBackWithinTheGraceShowsNothing() = runTest {
        val (phone, alex, link) = inAreaOverOneLink()
        phone.links.gone(link)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS - 1)
        val back = phone.links.ready(2, alex.peer)
        runCurrent()
        phone.links.deliver(back, alex.announce())
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS * 3)
        assertEquals(emptyList(), phone.shown())

        phone.links.gone(back)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS)
        assertEquals(emptyList(), phone.shown(), "the next loss has its own whole grace")
        runCurrent()
        assertEquals(listOf("area 0"), phone.shown())
    }

    @Test
    fun aDuplicateLinkThatClosesBeforeItsReplacementIsReadyShowsNothing() = runTest {
        val (phone, alex, link) = inAreaOverOneLink()
        phone.links.gone(link)
        runCurrent()
        assertEquals(emptyMap(), phone.links.links.value.toMap())
        advanceTimeBy(40)
        phone.links.ready(2, alex.peer)
        advanceTimeBy(LiveFeed.LEFT_AFTER_MS * 3)
        assertEquals(emptyList(), phone.shown())
    }

    @Test
    fun anAnnounceOfAPeerWithoutALinkIsNotCounted() = runTest {
        val phone = Phone(this).started()
        val link = phone.links.ready(1, remote(2).peer)
        phone.links.deliver(link, remote(3).announce("Sam"))
        runCurrent()

        assertEquals(emptyList(), phone.shown())
    }

    @Test
    fun aSlowCollectorWithinTheCapsLosesNothingAndKeepsTheOrder() = runTest {
        val phone = Phone(this)
        phone.collect { delay(50) }
        phone.start()
        runCurrent()
        val alex = remote(2)
        val link = phone.links.ready(1, alex.peer)
        val texts = (1..32).map { "text $it" }
        phone.links.deliver(link, alex.announce())
        texts.forEachIndexed { i, text -> phone.links.deliver(link, alex.frame(live(i, text))) }
        testScheduler.advanceTimeBy(60_000)

        assertEquals(listOf("area 1", "joined Alex") + texts.map { "Alex: $it" }, phone.shown())
        assertEquals(0, phone.feed.textsDropped)
    }

    @Test
    fun aHungCollectorNeverHoldsUpTheMeshAndOnlyTextsOverTheCapsAreDropped() = runTest {
        val phone = Phone(this)
        val hung = CompletableDeferred<Unit>()
        phone.collect { hung.await() }
        phone.start()
        runCurrent()
        val flooder = remote(2)
        val kim = remote(3)
        val link = phone.links.ready(1, flooder.peer)
        val second = phone.links.ready(2, kim.peer)
        // Far more frames than the buffers of the mesh hold; the last one is still read.
        val feeding = launch {
            phone.links.deliver(link, flooder.announce("Flood"))
            for (i in 1..500) phone.links.deliver(link, flooder.frame(live(i, "f$i")))
            phone.links.deliver(second, kim.announce("Kim"))
            for (i in 1..10) phone.links.deliver(second, kim.frame(live(i, "k$i")))
        }
        runCurrent()
        assertTrue(feeding.isCompleted, "the mesh took every frame")
        assertEquals(512, phone.router.counters.value.packetsIn)
        assertEquals(468, phone.feed.textsDropped)

        hung.complete(Unit)
        runCurrent()
        assertEquals(
            listOf("area 1", "joined Flood") + (1..32).map { "Flood: f$it" } +
                listOf("area 2", "joined Kim") + (1..10).map { "Kim: k$it" },
            phone.shown(),
        )
    }

    @Test
    fun aBroadcastIsSignedAndGoesToEveryLink() = runTest {
        val phone = Phone(this)
        assertFalse(phone.feed.broadcast(ByteArray(16), "hi"), "the runtime does not run")
        phone.started()
        assertFalse(phone.feed.broadcast(ByteArray(16), "hi"), "no link")
        val links = listOf(phone.links.ready(1, PeerId(10)), phone.links.ready(2, PeerId(20)))

        assertTrue(phone.feed.broadcast(ByteArray(16) { 5 }, "hi", replyTo = ByteArray(16) { 6 }))

        assertEquals(links, phone.links.sent.map { it.first })
        val packet = phone.links.sent.last().second
        assertTrue(
            IdentityPacketVerifier.verify(
                own.signing.publicKey, PacketCodec.signedBytes(packet), packet.signature!!,
            ),
        )
        assertContentEquals(LiveMessage(ByteArray(16) { 5 }, "hi", ByteArray(16) { 6 }).encode(), packet.payload)
        assertFailsWith<IllegalArgumentException> { phone.feed.broadcast(ByteArray(16), "a".repeat(501)) }
        assertFailsWith<IllegalArgumentException> { phone.feed.broadcast(ByteArray(15), "hi") }
        assertEquals(2, phone.links.sent.size)
    }

    /**
     * A flood of throwaway identities fills the seen-set; then [late] appears, and the flood goes on. The newest
     * first-seen sender is evicted first, so only `isKnownPeer` protects it. Returns the router's counters after a
     * replay of the first packet of [late].
     */
    private suspend fun TestScope.replayAfterFlood(known: Boolean, verified: Boolean = false): MeshCounters {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val database = AppDatabase((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
        val daos = DatabaseDaos.create(database, AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher))
        val late = remote(500)
        val id = late.keys.peerId
        val chat = daos.chats.ensurePrivateChat(id, 0)
        if (known) daos.messages.insertOutgoing(NewOutgoing(ByteArray(16), chat, id, "hi", 0, 1, MessageStatus.QUEUED))
        if (verified) {
            daos.chats.recordPeer(ProvenPeer(id, late.keys.fingerprint, late.keys.noiseStatic.publicKey, late.keys.signing.publicKey), 0)
            check(daos.verified.verify(id, late.keys.fingerprint, 0))
        }
        val peers = KnownPeers(daos.chats, daos.verified).also { it.load() }
        val phone = Phone(this, peers, BroadcastSeenSet(capacity = 8, perSender = 4)).started()
        val link = phone.links.ready(1, PeerId(99))
        for (seed in 100..120) phone.links.deliver(link, remote(seed).announce("x"))
        val first = late.announce("Late")
        phone.links.deliver(link, first)
        for (seed in 121..140) phone.links.deliver(link, remote(seed).announce("x"))
        runCurrent()
        assertTrue(phone.router.counters.value.broadcastSendersEvicted > 20, "the flood did evict")
        val before = phone.router.counters.value
        phone.links.deliver(link, first)
        runCurrent()
        val after = phone.router.counters.value
        return after.copy(
            broadcastDedupDrops = after.broadcastDedupDrops - before.broadcastDedupDrops,
            evictedReplayDrops = after.evictedReplayDrops - before.evictedReplayDrops,
        )
    }

    @Test
    fun aVerifiedPeerIsKnownWithoutAMessage() = runTest {
        assertEquals(0, replayAfterFlood(known = false, verified = true).evictedReplayDrops)
    }

    @Test
    fun aKnownPeerThatAppearsAfterAFloodIsNotEvicted() = runTest {
        val counters = replayAfterFlood(known = true)
        assertEquals(1, counters.broadcastDedupDrops, "its entry is still in the seen-set")
        assertEquals(0, counters.evictedReplayDrops)
    }

    @Test
    fun anUnknownPeerThatAppearsAfterAFloodIsEvicted() = runTest {
        // The control of the test above: the chat row alone does not protect.
        val counters = replayAfterFlood(known = false)
        assertEquals(0, counters.broadcastDedupDrops)
        assertEquals(1, counters.evictedReplayDrops, "evicted whole; its mark refuses the replay")
    }
}

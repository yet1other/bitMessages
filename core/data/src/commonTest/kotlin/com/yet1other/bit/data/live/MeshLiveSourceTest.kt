package com.yet1other.bit.data.live

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.identity.FakeAppPresence
import com.yet1other.bit.data.peer.PeerRetention
import com.yet1other.bit.data.identity.DefaultIdentityRepository
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.identity.OwnProfile
import com.yet1other.bit.database.live.LiveStatus
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.messaging.LiveStream
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.DefaultKeyVault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import com.yet1other.bit.messaging.LiveSender as MeshLiveSender

private class FakeLiveStream : LiveStream {
    override val events = MutableSharedFlow<LiveStreamEvent>(extraBufferCapacity = 16)
    val sent = mutableListOf<Triple<ByteArray, String, ByteArray?>>()
    var accepts = true

    override suspend fun broadcast(messageId: ByteArray, text: String, replyTo: ByteArray?): Boolean {
        sent += Triple(messageId, text, replyTo)
        return accepts
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MeshLiveSourceTest {

    private val stream = FakeLiveStream()
    private val source = MeshLiveSource(stream)
    private val dao = FakeLiveDao()
    private val alex = MeshLiveSender(PeerId(7), ByteArray(16) { 0xB7.toByte() }, "Alex", avatarSeed = null)

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    private fun repository(dispatchers: AppDispatchers) = DefaultLiveAreaRepository(
        live = dao,
        source = source,
        retention = LiveRetention(dao, FakeSettingDao()),
        strangers = PeerRetention(NoPeers, NoMessaging(), FakeSettingDao()),
        wall = WallClock { 1_000 },
        random = RandomBytes { ByteArray(it) { 42 } },
        dispatchers = dispatchers,
    )

    @Test
    fun everyEventIsMappedInOrder() = runTest {
        val events = async { source.events.take(4).toList() }
        runCurrent()
        stream.events.emit(LiveStreamEvent.AreaChanged(2))
        stream.events.emit(LiveStreamEvent.Joined(alex))
        stream.events.emit(LiveStreamEvent.Message(alex, id(1), "hi", id(9), sentAtMs = 77))
        stream.events.emit(LiveStreamEvent.Message(alex, id(2), "no reply", null, sentAtMs = 78))

        val (area, joined, message, plain) = events.await()
        assertEquals(LiveEvent.AreaChanged(2), area)
        assertIs<LiveEvent.Joined>(joined)
        assertSame(alex.fingerprint, joined.sender.fingerprint)
        assertEquals("Alex", joined.sender.nickname)
        assertIs<LiveEvent.Message>(message)
        assertSame(alex.fingerprint, message.sender.fingerprint)
        assertEquals("Alex", message.sender.nickname)
        assertContentEquals(id(1), message.messageId)
        assertEquals("hi", message.text)
        assertContentEquals(id(9), message.replyTo)
        assertEquals(77, message.sentAtMs)
        assertNull(assertIs<LiveEvent.Message>(plain).replyTo)
    }

    @Test
    fun aBroadcastPassesTheMessageAndItsResult() = runTest {
        assertEquals(true, source.broadcast(LiveOutgoing(id(1), "hi", id(9))))
        stream.accepts = false
        assertEquals(false, source.broadcast(LiveOutgoing(id(2), "again", null)))

        assertEquals(listOf("hi", "again"), stream.sent.map { it.second })
        assertContentEquals(id(1), stream.sent[0].first)
        assertContentEquals(id(9), stream.sent[0].third)
        assertNull(stream.sent[1].third)
    }

    @Test
    fun startReturnsSubscribedToTheStream() {
        // The default dispatcher is a real one: only an undispatched collect is subscribed at this point for sure.
        val repository = repository(AppDispatchers())
        try {
            repository.start()

            assertEquals(1, stream.events.subscriptionCount.value)
        } finally {
            repository.close()
        }
    }

    @Test
    fun recordingIsSubscribedBeforeTheRuntimeStartsAndKeepsWhatItDeliversAtOnce() = runTest {
        val vault = DefaultKeyVault(MemorySecretStore()).also { it.createIdentity() }
        val repository = repository(AppDispatchers())
        val subscribers = CompletableDeferred<Int>()
        val runtime = object : MeshRuntime {
            override val mode = MutableStateFlow(RuntimeMode.Stopped)
            override suspend fun stop() = Unit

            override fun start() {
                subscribers.complete(stream.events.subscriptionCount.value)
                stream.events.tryEmit(LiveStreamEvent.AreaChanged(1))
                stream.events.tryEmit(LiveStreamEvent.Message(alex, id(1), "first", null, sentAtMs = 900))
            }
        }
        val identities = object : IdentityDao {
            override suspend fun exists() = true
            override fun own(): Flow<OwnProfile?> = MutableStateFlow(OwnProfile("Me", null))
            override suspend fun create(nickname: String, avatarSeed: Int?, nowMs: Long) = Unit
            override suspend fun setNickname(nickname: String) = Unit
            override suspend fun setAvatarSeed(seed: Int) = true
        }
        val bluetooth = object : BluetoothAccess {
            override val permission = MutableStateFlow(BluetoothPermission.Granted)
            override suspend fun request() = BluetoothPermission.Granted
            override fun openSettings() = Unit
        }
        try {
            DefaultIdentityRepository(vault, identities, runtime, repository, bluetooth, FakeSettingsRepository(), WallClock { 1_000 }, FakeAppPresence(), SystemClocks.monotonic, AppDispatchers())

            withContext(Dispatchers.Default) {
                withTimeout(10_000) {
                    assertEquals(1, subscribers.await())
                    val entries = repository.lines().first { it.isNotEmpty() }
                    assertEquals("first", assertIs<ChatMessage>(entries.single()).text)
                }
            }
        } finally {
            repository.close()
        }
    }

    @Test
    fun aBroadcastNobodyTookIsKeptAsNotSent() = runTest {
        val repository = repository(AppDispatchers())
        try {
            repository.start()
            stream.events.emit(LiveStreamEvent.AreaChanged(1))
            withContext(Dispatchers.Default) { withTimeout(10_000) { repository.area.first { it.inArea == 1 } } }
            stream.accepts = false

            assertEquals(SendResult.OutOfArea, repository.sendText("hello", null))

            assertEquals(1, stream.sent.size)
            assertEquals(LiveStatus.NOT_SENT, dao.rows.value.single().status)
        } finally {
            repository.close()
        }
    }
}

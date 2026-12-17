package com.yet1other.bit.data.chat

import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.saved.DefaultSavedMessagesRepository
import com.yet1other.bit.database.ChatById
import com.yet1other.bit.database.MessagesOfChat
import com.yet1other.bit.database.ReactionsOfChat
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.saved.SavedDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.transport.PeerId
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Read receipts and typing are both ways: off, nothing goes out and the peer's marks are not shown. */
class ChatRepositoryPrivacyTest {
    private val peer = PeerId(0x0102030405060708)
    private val settings = FakeSettings()
    private val messaging = RecordingMessaging(peer)

    private val myReadMessage = MessagesOfChat(
        message_id = ByteArray(16) { 1 }, mine = true, body = "hi", status = MessageStatus.READ, sort_key = 1,
        sent_at = 1, delivered_at = 2, reply_to = null, reply_body = null, reply_mine = false,
    )

    private val repository = DefaultChatRepository(
        chats = stub<ChatDao>("chat" to flowOf(ChatById(chat_id = 7, peer_id = peer.toBytes())), "clearUnread" to Unit),
        messages = stub<MessageDao>(
            "messages" to flowOf(listOf(myReadMessage)),
            "reactions" to flowOf(emptyList<ReactionsOfChat>()),
        ),
        messaging = messaging,
        settings = settings,
        saved = DefaultSavedMessagesRepository(
            saved = stub<SavedDao>("isSavedChat" to false),
            settings = stub<SettingDao>(),
            wall = WallClock { 0 },
            random = RandomBytes { ByteArray(it) },
        ),
    )

    @Test
    fun withReadReceiptsOnTheChatIsMarkedReadAndAReadMessageShowsRead() = runTest {
        repository.markRead(ChatId(7))

        assertEquals(listOf(7L), messaging.markedRead)
        assertEquals(listOf("clearUnread" to listOf<Any?>(7L)), calls.filter { it.first == "clearUnread" })
        assertEquals(DeliveryStatus.Read, repository.messages(ChatId(7)).first().single().status)
    }

    @Test
    fun withReadReceiptsOffNoReceiptGoesAndAReadMessageShowsDelivered() = runTest {
        settings.readReceipts.value = false

        repository.markRead(ChatId(7))

        assertEquals(emptyList(), messaging.markedRead)
        assertEquals(listOf("clearUnread" to listOf<Any?>(7L)), calls.filter { it.first == "clearUnread" }, "the badge clears all the same")
        assertEquals(DeliveryStatus.Delivered, repository.messages(ChatId(7)).first().single().status)
        assertEquals(DeliveryStatus.Delivered, MessageStatus.READ.toDeliveryStatus(showRead = false))
    }

    @Test
    fun withTheTypingIndicatorOffNoTypingGoesAndThePeerTypingIsNotShown() = runTest {
        messaging.typing.value = setOf(peer)
        assertTrue(repository.chat(ChatId(7)).first()!!.typing)

        settings.typingIndicator.value = false
        repository.setTyping(ChatId(7), typing = true)

        assertEquals(listOf(7L to false), messaging.typingCalls)
        assertFalse(repository.chat(ChatId(7)).first()!!.typing)
    }

    /** Each stubbed call: the method's name and its arguments, without the continuation of a suspend call. */
    private val calls = mutableListOf<Pair<String, List<Any?>>>()

    /** A DAO whose named methods return the given values; any other call fails the test. */
    private inline fun <reified T : Any> stub(vararg answers: Pair<String, Any>): T {
        val byName = answers.toMap()
        return Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            calls += method.name to args.orEmpty().filterNot { it is kotlin.coroutines.Continuation<*> }
            byName[method.name] ?: error("unexpected ${method.name}")
        } as T
    }

    private class FakeSettings : SettingsRepository {
        override val theme: Flow<ThemeMode> = MutableStateFlow(ThemeMode.System)
        override suspend fun setTheme(mode: ThemeMode) = Unit
        override val readReceipts = MutableStateFlow(true)
        override suspend fun setReadReceipts(on: Boolean) {
            readReceipts.value = on
        }
        override val typingIndicator = MutableStateFlow(true)
        override suspend fun setTypingIndicator(on: Boolean) {
            typingIndicator.value = on
        }
        override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
        override suspend fun setLiveHistory(history: LiveHistory) {
            liveHistory.value = history
        }
        override val meshOn = MutableStateFlow(true)
        override suspend fun setMeshOn(on: Boolean) {
            meshOn.value = on
        }
        override val about = AboutInfo(version = "test", protocolVersion = 1)
    }

    private class RecordingMessaging(peer: PeerId) : Messaging {
        val markedRead = mutableListOf<Long>()
        val typingCalls = mutableListOf<Pair<Long, Boolean>>()
        override val nearby = MutableStateFlow(setOf(peer))
        override val typing = MutableStateFlow(emptySet<PeerId>())
        override suspend fun sendText(chatId: Long, text: String, replyTo: MessageId?) = SendTextResult.NoSuchChat
        override suspend fun setReactions(target: MessageId, emoji: List<String>) = SetReactionsResult.NoSuchMessage
        override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
        override suspend fun markChatRead(chatId: Long) {
            markedRead += chatId
        }
        override suspend fun setTyping(chatId: Long, typing: Boolean) {
            typingCalls += chatId to typing
        }
        override suspend fun chatWith(peer: PeerId) = 0L
    }
}

package com.yet1other.bit.notifications

import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatHistory
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import com.yet1other.bit.feature.chat.UnsentTexts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val SAM = ChatId(1)
private val KEY = MessageKey("shown")

/** What each action did, in order: "send", "read", "draft", and what the notification heard; "done" comes last, once. */
class MessageActionsTest {
    private val log = mutableListOf<String>()
    private val wipe = MutableStateFlow<WipeState>(WipeState.Idle)
    private var peer: Peer? = peer(blocked = false)
    private var result: SendResult = SendResult.Committed

    /** The phone stores no message, no read mark, no draft. */
    private var sendFull = false
    private var readFull = false
    private var draftFull = false
    private var sending = CompletableDeferred(Unit)
    private var drawing = CompletableDeferred(Unit)

    private fun peer(blocked: Boolean) = Peer(
        id = PeerId(0x3F2A_0000_0000_0001),
        nickname = "Sam",
        avatar = Avatar.Shape(index = 0, color = 0),
        verified = false,
        favorite = false,
        blocked = blocked,
        lastSeen = null,
        known = true,
    )

    private val chats = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = error("unused")
        override fun chat(id: ChatId) =
            flowOf(peer?.takeIf { id == SAM }?.let { ChatHeader(id, ChatKind.Private("3F2A"), nearby = false, peer = it) })

        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails = error("unused")
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?): SendResult {
            sending.await()
            if (sendFull) throw NotStoredException(IllegalStateException())
            log += "send $text quoting ${replyTo?.value}"
            return result
        }

        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>): SetReactionsResult = error("unused")
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DeleteMessagesResult = error("unused")
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = error("unused")
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = error("unused")
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = error("unused")
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = error("unused")
    }
    private val history = object : ChatHistoryRepository {
        override fun history(chat: ChatId, start: HistoryPlace): ChatHistory = error("unused")
        override fun message(chat: ChatId, key: MessageKey): Flow<ChatMessage?> = error("unused")
        override suspend fun messages(chat: ChatId, keys: Set<MessageKey>): List<ChatMessage> = error("unused")
        override fun search(chat: ChatId, query: String): Flow<List<MessageKey>> = error("unused")
        override suspend fun clear(chat: ChatId): DeleteMessagesResult = error("unused")
        override suspend fun markRead(chat: ChatId, upTo: MessageKey) {
            if (readFull) throw NotStoredException(IllegalStateException())
            log += "read ${upTo.value}"
        }
    }
    private val unsent = UnsentTexts { _, text ->
        if (!draftFull) log += "draft $text"
        !draftFull
    }
    private val notifications = object : AnsweredNotifications {
        override fun sent(chat: ChatId) {
            log += "sent"
        }

        override suspend fun notSent(chat: ChatId, kept: Boolean) {
            drawing.await()
            log += "not sent, kept $kept"
        }

        override suspend fun drawAgain(chat: ChatId) {
            drawing.await()
            log += "again"
        }
    }

    private fun TestScope.actions() =
        MessageActions(chats, history, unsent, wipe, notifications, CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job()))

    private fun TestScope.reply(text: String = "hi", chat: ChatId = SAM): List<String> {
        log.clear()
        actions().reply(chat, KEY, text) { log += "done" }
        return log.toList()
    }

    private fun TestScope.markRead(chat: ChatId = SAM): List<String> {
        log.clear()
        actions().markRead(chat, KEY) { log += "done" }
        return log.toList()
    }

    @Test
    fun aReplyIsAnOrdinaryTextAndReadsUpToTheMessageItAnswers() = runTest {
        assertEquals(listOf("send hi quoting null", "sent", "read shown", "done"), reply())
    }

    @Test
    fun markAsReadReadsUpToTheMessageShown() = runTest {
        assertEquals(listOf("read shown", "done"), markRead())
    }

    /** The system may stop the app when it has its answer. */
    @Test
    fun theSystemGetsItsAnswerOnlyWhenTheReplyIsStored() = runTest {
        sending = CompletableDeferred()
        assertEquals(emptyList(), reply())

        sending.complete(Unit)

        assertEquals("done", log.last())
    }

    /** iOS may suspend the app right after its answer, and the user would never see that the reply was not sent. */
    @Test
    fun theSystemGetsItsAnswerOnlyWhenTheNotificationIsDrawn() = runTest {
        result = SendResult.Invalid
        drawing = CompletableDeferred()
        assertEquals(listOf("send long quoting null", "draft long"), reply("long"))

        drawing.complete(Unit)

        assertEquals(listOf("not sent, kept true", "done"), log.takeLast(2))
    }

    @Test
    fun aReplyThatIsTooLongOrDoesNotFitOnThePhoneGoesWholeToTheComposerAndReadsNothing() = runTest {
        result = SendResult.Invalid
        assertEquals(listOf("send long quoting null", "draft long", "not sent, kept true", "done"), reply("long"))

        sendFull = true
        assertEquals(listOf("draft hi", "not sent, kept true", "done"), reply())

        draftFull = true
        assertEquals(listOf("not sent, kept false", "done"), reply())
    }

    @Test
    fun anEmptyReplyLeavesTheComposerAlone() = runTest {
        result = SendResult.Invalid

        assertEquals(listOf("send   quoting null", "not sent, kept false", "done"), reply(" "))
    }

    @Test
    fun aReadMarkThatWasNotStoredLeavesTheNotification() = runTest {
        readFull = true

        assertEquals(listOf("again", "done"), markRead())
        assertEquals(listOf("send hi quoting null", "sent", "again", "done"), reply())
    }

    @Test
    fun nothingHappensDuringAWipeItsHoldAndItsCountdown() = runTest {
        for (state in listOf(WipeState.Holding(0.5f), WipeState.CountingDown(3), WipeState.Erasing(WipeStep.Keys), WipeState.Failed(WipeStep.Keys))) {
            wipe.value = state
            assertEquals(listOf("again", "done"), reply(), "$state")
            assertEquals(listOf("again", "done"), markRead(), "$state")
        }
    }

    @Test
    fun nothingHappensForAChatThatIsGoneOrWhosePeerIsBlocked() = runTest {
        assertEquals(listOf("again", "done"), reply(chat = ChatId(2)))
        assertEquals(listOf("again", "done"), markRead(chat = ChatId(2)))

        peer = peer(blocked = true)
        assertEquals(listOf("again", "done"), reply())
        assertEquals(listOf("again", "done"), markRead())
    }

    @Test
    fun aPhoneThatStaysLockedSaysThatTheReplyWasNotSentAndStoresNothing() = runTest {
        actions().refuseLocked(SAM, reply = true) { log += "done" }
        actions().refuseLocked(SAM, reply = false) { log += "done" }

        assertEquals(listOf("not sent, kept false", "done", "again", "done"), log)
    }

    @Test
    fun aChatDeletedWhileTheReplyWasWrittenGetsNoDraft() = runTest {
        result = SendResult.NoSuchChat

        assertEquals(listOf("send hi quoting null", "again", "done"), reply())
    }
}

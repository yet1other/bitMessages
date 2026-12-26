package com.yet1other.bit.feature.tab.outbox

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.pause
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.outbox.OutboxContent
import com.yet1other.bit.domain.outbox.OutboxItem
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.outbox.OutboxTimeLimit
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.peer.PeerRepository
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Notice
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Preview
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Reason
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Recipient
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.TimeLeft
import com.yet1other.bit.feature.tab.outbox.store.OutboxStoreFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class OutboxComponentTest {

    private var now = START
    private val stored = MutableStateFlow(emptyList<OutboxItem>())
    private val names = MutableStateFlow(mapOf(LEVAN to "Levan"))
    private var subscriptions = 0

    /** Every call as "key" with its chat. */
    private val sentAgain = mutableListOf<Pair<ChatId, String>>()
    private val deleted = mutableListOf<Triple<ChatId, List<String>, Boolean>>()
    private var againResult = SendAgainResult.Queued
    private var deleteResult: DeleteMessagesResult = DeleteMessagesResult.Committed(1)
    private var gate: CompletableDeferred<Unit>? = null

    private val outbox = object : OutboxRepository {
        override val items: Flow<List<OutboxItem>> = stored.onStart { subscriptions++ }
        override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendAgainResult {
            sentAgain += chat to key.value
            gate?.await()
            return againResult
        }
    }
    private val peers = object : PeerRepository {
        override fun peer(id: PeerId): Flow<Peer> = emptyFlow()
        override fun peers(ids: Set<PeerId>): Flow<Map<PeerId, Peer>> = names.map { known -> ids.associateWith { peer(it, known[it]) } }
    }
    private val chats = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = emptyFlow()
        override fun chat(id: ChatId): Flow<ChatHeader?> = emptyFlow()
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?) = SendResult.Committed
        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DeleteMessagesResult {
            deleted += Triple(chat, keys.map { it.value }, forEveryone)
            gate?.await()
            return deleteResult
        }
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
    }

    private val lifecycle = LifecycleRegistry()
    private val notices = mutableListOf<Notice>()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private lateinit var component: OutboxComponent

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        lifecycle.resume()
        component = DefaultOutboxComponentFactory(
            OutboxStoreFactory(DefaultStoreFactory(), outbox, chats, peers, WallClock { now.toEpochMilliseconds() }),
        )(DefaultComponentContext(lifecycle))
        scope.launch { component.notices.collect { notices += it } }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private val cards get() = component.model.value.items

    @Test
    fun anEmptyOutboxCountsNothing() {
        assertEquals(OutboxComponent.Model(items = emptyList(), waiting = 0, failed = 0), component.model.value)
    }

    @Test
    fun aCardSaysWhoWhatAndWhy() {
        stored.value = listOf(
            item("a", LEVAN, text = "Did you get it?"),
            item("b", STRANGER, nearby = true),
            item("c", LEVAN, status = DeliveryStatus.Sending, nearby = true, voice = 11_200.milliseconds),
            item("d", LEVAN, status = DeliveryStatus.Sent),
        )

        assertEquals(Recipient.Person(PeerName("Levan", "0D44")), cards[0].recipient)
        assertEquals("L" to 5, cards[0].initials to cards[0].colorIndex)
        assertEquals(Avatar.Shape(0, 0), cards[0].avatar)
        assertEquals(Preview.Text("Did you get it?"), cards[0].preview)
        assertEquals(Recipient.Person(PeerName(null, "91C0")), cards[1].recipient)
        assertEquals("9", cards[1].initials)
        assertEquals(Preview.Voice("0:12"), cards[2].preview)
        assertEquals(
            listOf(Reason.PeerOutOfRange(since = null), Reason.InRangeNotSent, Reason.Sending, Reason.WaitingForRecipient),
            cards.map { it.reason },
        )
        assertEquals(1, subscriptions)

        names.value = mapOf(LEVAN to "Lev")
        assertEquals(Recipient.Person(PeerName("Lev", "0D44")), cards[0].recipient, "a new nickname")
    }

    @Test
    fun aPhotoIsAPhotoWithItsCaptionNotAText() {
        stored.value = listOf(
            item("a", LEVAN).copy(content = OutboxContent.Photo("Water point")),
            item("b", LEVAN).copy(content = OutboxContent.Photo("")),
        )

        assertEquals(listOf(Preview.Photo("Water point"), Preview.Photo("")), cards.map { it.preview })
    }

    @Test
    fun aFileIsItsNameWithItsCaption() {
        stored.value = listOf(item("a", LEVAN).copy(content = OutboxContent.File("trail-map.pdf", "Water point")))

        assertEquals(Preview.File("trail-map.pdf", "Water point"), cards.single().preview)
    }

    @Test
    fun aFailedMessageIsACardOfItsOwnKindAndIsCounted() {
        stored.value = listOf(item("a", LEVAN, status = DeliveryStatus.Failed, age = 80.hours), item("b", LEVAN))

        val (failed, waiting) = cards
        assertTrue(failed.failed)
        assertEquals(Reason.NotDelivered, failed.reason)
        assertNull(failed.timeLeft)
        assertFalse(waiting.failed)
        assertEquals(1 to 1, component.model.value.waiting to component.model.value.failed)
    }

    @Test
    fun aFailedMessageCanBeSentAgainFor30Days() {
        stored.value = listOf(
            item("29", LEVAN, status = DeliveryStatus.Failed, age = 29.days),
            item("31", LEVAN, status = DeliveryStatus.Failed, age = 31.days),
        )

        assertEquals(listOf(null, TimeLeft.TooOldToSendAgain), cards.map { it.timeLeft })
        assertEquals(listOf(true, false), cards.map { it.canRetry })
        component.onCancelClicked(MessageKey("31"))
        assertEquals(listOf("31"), deleted.single().second, "Delete stays")
    }

    @Test
    fun aMessageThatGotTooOldMeanwhileSaysSoAndStays() {
        stored.value = listOf(item("a", LEVAN, status = DeliveryStatus.Failed, age = 30.days))
        againResult = SendAgainResult.TooOld
        val before = component.model.value

        component.onRetryClicked(MessageKey("a"))

        assertEquals(listOf(Notice.TooOldToSendAgain), notices)
        assertEquals(before, component.model.value)
    }

    @Test
    fun theTimeLeftCountsStartedHours() {
        stored.value = listOf(
            item("new", LEVAN),
            item("1 min", LEVAN, age = 1.minutes),
            item("1 h", LEVAN, age = 1.hours),
            item("last", LEVAN, age = 72.hours - 1.minutes),
            item("over", LEVAN, age = 73.hours),
            item("clock set back", LEVAN, age = (-5).hours),
        )

        assertEquals(listOf(72, 72, 71, 1, 1, 72).map(TimeLeft::FailsIn), cards.map { it.timeLeft })
    }

    @Test
    fun theTimeLeftIsFreshWhenTheTabComesBack() {
        stored.value = listOf(item("a", LEVAN))
        lifecycle.pause()
        now += 5.hours
        lifecycle.resume()

        assertEquals(TimeLeft.FailsIn(67), cards.single().timeLeft)
    }

    @Test
    fun cancelAndDeleteRemoveTheMessageForEveryone() {
        stored.value = listOf(item("a", LEVAN), item("b", STRANGER, status = DeliveryStatus.Failed))

        component.onCancelClicked(MessageKey("a"))
        component.onCancelClicked(MessageKey("b"))
        component.onCancelClicked(MessageKey("gone"))

        assertEquals(listOf(Triple(ChatId(1), listOf("a"), true), Triple(ChatId(2), listOf("b"), true)), deleted)
        assertEquals(emptyList(), notices)
    }

    @Test
    fun retryAndSendAgainGoToTheOutbox() {
        stored.value = listOf(item("a", LEVAN), item("b", STRANGER, status = DeliveryStatus.Failed))

        component.onRetryClicked(MessageKey("a"))
        againResult = SendAgainResult.NotInOutbox
        component.onRetryClicked(MessageKey("b"))

        assertEquals(listOf(ChatId(1) to "a", ChatId(2) to "b"), sentAgain)
        assertEquals(emptyList(), notices, "delivered meanwhile is no failure")
    }

    @Test
    fun aSecondTapWaitsForTheFirst() {
        stored.value = listOf(item("a", LEVAN))
        val first = CompletableDeferred<Unit>().also { gate = it }
        component.onRetryClicked(MessageKey("a"))
        component.onRetryClicked(MessageKey("a"))
        assertEquals(1, sentAgain.size)

        first.complete(Unit)
        component.onRetryClicked(MessageKey("a"))
        assertEquals(2, sentAgain.size)
    }

    @Test
    fun whatDidNotWorkIsSaidAndCanBeTriedAgain() {
        stored.value = listOf(item("a", LEVAN))
        gate = CompletableDeferred<Unit>().also { it.completeExceptionally(NotStoredException(IllegalStateException())) }
        component.onRetryClicked(MessageKey("a"))
        component.onCancelClicked(MessageKey("a"))
        gate = null
        deleteResult = DeleteMessagesResult.NotOwn
        component.onCancelClicked(MessageKey("a"))

        assertEquals(listOf(Notice.NotSentAgain, Notice.NotDeleted, Notice.NotDeleted), notices)
    }

    private fun item(
        key: String,
        peer: PeerId,
        status: DeliveryStatus = DeliveryStatus.Queued,
        nearby: Boolean = false,
        age: Duration = Duration.ZERO,
        text: String = "text",
        voice: Duration? = null,
    ) = OutboxItem(
        key = MessageKey(key),
        chat = ChatId(if (peer == LEVAN) 1 else 2),
        peer = peer,
        nearby = nearby,
        content = voice?.let(OutboxContent::Voice) ?: OutboxContent.Text(text),
        status = status,
        sentAt = START - age,
        expiresAt = START - age + OutboxTimeLimit,
    )

    private fun peer(id: PeerId, nickname: String?) = Peer(
        id, nickname, Avatar.Shape(0, 0),
        verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
    )

    private companion object {
        val START = Instant.parse("2026-12-23T10:00:00Z")
        val LEVAN = PeerId(0x0D44L shl 48)
        val STRANGER = PeerId(0x91C0L shl 48)
    }
}

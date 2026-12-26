package com.yet1other.bit.feature.chat.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatPlace
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessageVoice
import com.yet1other.bit.domain.chat.QuotedMessage
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.chat.VoiceState
import com.yet1other.bit.domain.outbox.OutboxItem
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.TestBlocks
import com.yet1other.bit.feature.chat.TestDrafts
import com.yet1other.bit.feature.chat.TestHistory
import com.yet1other.bit.feature.chat.mapper.toModel
import com.yet1other.bit.feature.chat.testChatDrafts
import com.yet1other.bit.feature.chat.testChatPlaces
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where a chat opens, what counts as read, and where the button down and a tap on a quote go (work order 3, B1, B2, B3, B5). */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatPlaceTest {

    private val messages = MutableStateFlow(emptyList<ChatMessage>())
    private val history = TestHistory(side = 30, more = 20) { messages }
    private var kind: ChatKind = ChatKind.Private("3F2A")

    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = error("an open chat does not follow every other one")
        override fun chat(id: ChatId): Flow<ChatHeader?> = flowOf(ChatHeader(id, kind, nearby = true))
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?): SendResult {
            messages.value += message(messages.value.size, mine = true)
            return SendResult.Committed
        }
        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = Unit
    }
    private val outbox = object : OutboxRepository {
        override val items: Flow<List<OutboxItem>> = emptyFlow()
        override suspend fun sendAgain(chat: ChatId, key: MessageKey) = SendAgainResult.Queued
    }
    private val main = UnconfinedTestDispatcher()
    private val labels = mutableListOf<ChatStore.Label>()
    private var opened: ChatStore? = null
    private val stored = TestDrafts()
    private var places = testChatPlaces(stored)

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(main)
    }

    @AfterTest
    fun tearDown() {
        opened?.dispose()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    /** Message [n] of the peer, or yours, one a minute. */
    private fun message(n: Int, mine: Boolean = false, quote: Int? = null) = ChatMessage(
        MessageKey("m$n"), "text $n", mine, if (mine) DeliveryStatus.Sent else null, at = START + n.minutes,
        replyTo = quote?.let { QuotedMessage(MessageKey("m$it"), "text $it", mine = false) },
    )

    private fun key(n: Int) = MessageKey("m$n")

    /** A chat of [count] messages of the peer, the last [unread] of them not read, in front. */
    private fun open(count: Int, unread: Int = 0, visible: Boolean = true): ChatStore {
        messages.value = List(count) { message(it) }
        history.unread.value = (count - unread until count).mapTo(HashSet(), ::key)
        return open(visible)
    }

    private fun open(visible: Boolean = true): ChatStore {
        val drafts = testChatDrafts(stored)
        val store = ChatStoreFactory(
            DefaultStoreFactory(), repository, history, drafts, ChatSender(repository, drafts, AppDispatchers()),
            testChatVoices(repository, TestAudioPlayer()), ChatClearer(history, AppDispatchers()), ChatEditor(repository, AppDispatchers()), ChatOpener(repository, AppDispatchers()), outbox, places, TestBlocks(),
        ).create(ChatId(1))
        opened = store
        store.labels.onEach { labels += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        store.accept(ChatStore.Intent.Visible(visible))
        return store
    }

    /** The list went to its place and has the messages [oldest] to [newest] on the screen. */
    private fun ChatStore.show(oldest: Int, newest: Int) {
        state.place?.let { accept(ChatStore.Intent.Placed(it.move)) }
        accept(ChatStore.Intent.Shown(key(oldest), key(newest)))
    }

    private fun ChatStore.model() = state.toModel(TimeZone.UTC, START)

    private fun ChatStore.quote(reply: Int, original: Int) = accept(ChatStore.Intent.ShowOriginal(key(reply), key(original)))

    @Test
    fun moreUnreadThanOneScreenOpenAtTheLineAndOnlyWhatShowsIsRead() {
        val store = open(count = 100, unread = 40)

        assertEquals("new", store.model().place?.item)
        val line = store.model().items.indexOfFirst { it is Item.NewMessages }
        assertEquals(Item.NewMessages(40), store.model().items[line])
        assertEquals("m60", store.model().items[line + 1].id)
        assertEquals(emptyList(), history.marks, "opening reads nothing")
        assertEquals(40, store.model().unreadBelow)

        store.show(58, 67)
        assertEquals(listOf(key(67)), history.marks)
        assertEquals(32, store.model().unreadBelow)

        store.show(62, 71)
        assertEquals(28, store.model().unreadBelow, "the count falls while the list scrolls")
        store.show(50, 59)
        assertEquals(28, store.model().unreadBelow, "and never rises on the way back")
        assertEquals(key(71), history.marks.last())
    }

    @Test
    fun oneUnreadHasItsLineAndNoneOpensAtTheEnd() {
        val one = open(count = 5, unread = 1)
        assertEquals("new", one.model().place?.item)
        assertEquals(listOf("m3", "new", "m4"), one.model().items.takeLast(3).map { it.id })
        one.show(0, 4)
        assertEquals(0, one.model().unreadBelow)
        assertEquals(listOf("m3", "new", "m4"), one.model().items.takeLast(3).map { it.id }, "the line stays")
        one.dispose()

        val none = open(count = 5)
        assertEquals(ChatComponent.ListPlace(0, item = null), none.model().place)
        assertTrue(none.model().items.none { it is Item.NewMessages })
    }

    @Test
    fun aTargetWinsOverTheUnread() {
        val store = open(count = 100, unread = 40)

        store.quote(reply = 61, original = 10)

        assertEquals("m10", store.model().place?.item)
        assertEquals(40, store.model().unreadBelow)
        store.show(8, 15)
        assertEquals(40, store.model().unreadBelow, "nothing unread was on the screen")
        assertTrue(store.model().hasNewer)
    }

    @Test
    fun messagesThatComeWhileTheListLoadsDoNotMoveIt() {
        val store = open(count = 100, unread = 25)
        val place = store.state.place

        messages.value += message(100)
        history.unread.value += key(100)

        assertEquals(place, store.state.place)
        assertEquals(Item.NewMessages(25), store.model().items.first { it is Item.NewMessages })
        assertEquals(26, store.model().unreadBelow)
        store.show(70, 80)
        messages.value += message(101)
        assertNull(store.state.place, "nor does one that comes later")
    }

    private fun delete(vararg numbers: Int) {
        val keys = numbers.map(::key).toSet()
        messages.value = messages.value.filter { it.key !in keys }
        history.unread.value -= keys
    }

    @Test
    fun theFirstUnreadDeletedBeforeTheListIsThereTakesThePlaceAlong() {
        val store = open(count = 100, unread = 40)

        delete(60, 61)

        assertEquals(ChatComponent.ListPlace(0, "new"), store.model().place)
        val items = store.model().items
        assertEquals("m62", items[items.indexOfFirst { it is Item.NewMessages } + 1].id)
        assertEquals(emptyList(), history.marks)
        store.show(59, 68)
        assertEquals(listOf(key(68)), history.marks)
    }

    @Test
    fun anOriginalDeletedOnTheWayToItLeadsToTheMessageAfterIt() {
        val store = open(count = 100)
        store.show(90, 99)
        store.quote(reply = 95, original = 10)

        delete(10)

        assertEquals("m11", store.model().place?.item)
    }

    @Test
    fun withNothingLeftAfterThePlaceTheChatOpensAtTheEnd() {
        val store = open(count = 20, unread = 1)

        delete(19)

        assertNull(store.model().place!!.item)
        store.show(10, 18)
        assertNull(store.state.place)
    }

    /** The window never had it, so nothing says what came after it: the chat looks for the first unread message again. */
    @Test
    fun aPlaceThatNoWindowEverHadIsLookedForAgainAndNothingIsReadMeanwhile() {
        val answer = CompletableDeferred<Unit>()
        history.goneInRead = key(60)
        history.onMove = { answer.await() }
        val store = open(count = 100, unread = 40)

        store.show(90, 99)
        assertEquals(emptyList(), history.marks, "the list has nowhere to go yet, so it stands at the end")

        delete(60)
        answer.complete(Unit)
        assertEquals(HistoryPlace.FirstUnread, history.moves.last())
        assertEquals("m61", store.model().place?.item)
        store.show(60, 69)
        assertEquals(listOf(key(69)), history.marks)
    }

    @Test
    fun rowsShownBeforeTheListIsInItsPlaceAreNotRead() {
        val store = open(count = 100, unread = 40)

        store.accept(ChatStore.Intent.Shown(key(80), key(90)))

        assertEquals(emptyList(), history.marks)
    }

    @Test
    fun coveredOrInTheBackgroundNothingIsRead() {
        val store = open(count = 10, unread = 4, visible = false)
        store.show(5, 9)
        assertEquals(emptyList(), history.marks)

        store.accept(ChatStore.Intent.Visible(true))
        assertEquals(listOf(key(9)), history.marks, "in front again: what is on the screen is read")

        store.accept(ChatStore.Intent.Visible(false))
        messages.value += message(10)
        history.unread.value += key(10)
        store.show(6, 10)
        assertEquals(1, store.model().unreadBelow)
        assertEquals(listOf(key(9)), history.marks)
    }

    @Test
    fun aLateMessageAboveTheScreenIsReadWithTheRest() {
        val store = open(count = 10)
        store.show(5, 9)

        messages.value = messages.value.toMutableList().apply { add(3, message(2).copy(key = MessageKey("late"))) }
        history.unread.value += MessageKey("late")

        assertEquals(emptySet(), history.unread.value)
    }

    @Test
    fun nearAnEdgeMoreIsLoadedAndTheListStays() {
        val store = open(count = 200, unread = 100)
        assertEquals(listOf("m70", "m130"), store.state.messages.let { listOf(it.first(), it.last()) }.map { it.key.value })

        store.show(95, 105)
        assertEquals("m130", store.state.messages.last().key.value, "in the middle nothing is loaded")

        store.show(105, 115)
        assertEquals("m150", store.state.messages.last().key.value)
        store.show(80, 95)
        assertEquals("m50", store.state.messages.first().key.value)
        assertNull(store.state.place)
        assertEquals(emptyList(), history.moves)
    }

    @Test
    fun theButtonDownGoesToTheFirstUnreadThenToTheEnd() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)

        store.accept(ChatStore.Intent.GoDown)
        assertEquals("m68", store.model().place?.item)
        store.show(67, 77)
        store.accept(ChatStore.Intent.GoDown)
        assertEquals(ChatComponent.ListPlace(2, item = null), store.model().place)
        store.show(90, 99)
        assertEquals(0, store.model().unreadBelow)
        assertFalse(store.model().hasNewer)
    }

    @Test
    fun aDoubleTapOnTheButtonDownGoesToTheEnd() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)

        store.accept(ChatStore.Intent.GoDown)
        store.accept(ChatStore.Intent.GoDown)

        assertEquals(listOf(HistoryPlace.FirstUnread, HistoryPlace.Newest), history.moves)
    }

    @Test
    fun theButtonDownStopsAtTheUnreadAgainOnceTheUserWentUp() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)
        store.accept(ChatStore.Intent.GoDown)
        store.show(67, 77)

        store.show(40, 50)
        store.accept(ChatStore.Intent.GoDown)

        assertEquals("m78", store.model().place?.item)
    }

    @Test
    fun aQuoteWorksTwiceAndTheButtonDownGoesBackToTheReply() {
        val store = open(count = 100)
        store.show(90, 99)

        store.quote(reply = 95, original = 10)
        val first = store.model()
        assertEquals("m10", first.place?.item)
        fun highlighted() = store.model().items.filterIsInstance<Item.Message>().single { it.highlighted }
        val once = highlighted()
        assertEquals("m10", once.id)
        store.show(5, 14)

        store.quote(reply = 95, original = 10)
        assertTrue(store.model().place!!.move > first.place!!.move)
        assertTrue(highlighted().highlight != once.highlight, "highlighted again")
        store.show(5, 14)

        store.accept(ChatStore.Intent.GoDown)
        assertEquals("m95", store.model().place?.item)
        store.show(90, 96)
        store.accept(ChatStore.Intent.GoDown)
        assertNull(store.model().place!!.item, "then to the end")
        assertEquals(emptyList(), labels)
    }

    @Test
    fun aQuoteWhoseOriginalIsOnTheScreenLeavesNoWayBack() {
        val store = open(count = 100)
        store.show(90, 99)

        store.quote(reply = 97, original = 92)
        store.show(90, 98)

        assertEquals(emptyList(), store.state.returns)
    }

    /** The list has just arrived and has not told what it shows: what it showed before the jump says nothing. */
    @Test
    fun aMessageThatComesRightAfterAJumpLeavesTheWayBack() {
        val store = open(count = 100)
        store.show(90, 99)
        store.quote(reply = 95, original = 75)
        store.accept(ChatStore.Intent.Placed(store.state.place!!.move))

        messages.value += message(100)
        history.unread.value += key(100)

        assertEquals(listOf(key(95)), store.state.returns)
        store.show(70, 80)
        assertEquals(listOf(key(95)), store.state.returns)
        assertEquals(1, store.model().unreadBelow)
    }

    /** The list did not move, so it does not tell its rows again: they still count. */
    @Test
    fun aMoveThatFailsForgetsNoRows() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)
        store.accept(ChatStore.Intent.GoDown)
        store.show(67, 77)
        store.show(40, 50)
        history.onMove = { throw NotStoredException(IllegalStateException()) }
        store.accept(ChatStore.Intent.GoDown)
        history.onMove = {}

        store.accept(ChatStore.Intent.GoDown)

        assertEquals("m78", store.model().place?.item, "still above the unread ones")
    }

    @Test
    fun aReplyDeletedMeanwhileIsNoPlaceToGoBackTo() {
        val store = open(count = 100)
        store.show(90, 99)
        store.quote(reply = 95, original = 10)
        store.show(5, 14)
        messages.value = messages.value.filter { it.key != key(95) }

        store.accept(ChatStore.Intent.GoDown)

        assertNull(store.model().place!!.item)
        assertEquals(emptyList(), labels)
    }

    @Test
    fun anOriginalThatIsGoneSaysSoAndTheListStays() {
        val store = open(count = 20)
        store.show(10, 19)
        messages.value = messages.value.filter { it.key != key(3) }

        store.quote(reply = 15, original = 3)

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.MessageGone), labels)
        assertNull(store.state.place)
        assertEquals(emptyList(), store.state.returns)
    }

    @Test
    fun aPhoneThatCannotReadNowStaysWhereItIs() {
        val store = open(count = 20)
        store.show(10, 19)
        history.onMove = { throw NotStoredException(IllegalStateException()) }

        store.quote(reply = 15, original = 3)
        store.accept(ChatStore.Intent.GoDown)

        assertNull(store.state.place)
        assertEquals(emptyList(), labels)
    }

    @Test
    fun yourOwnMessageBringsTheListToTheEndAndAnotherOnesDoesNot() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)
        messages.value += message(100)
        assertNull(store.state.place)

        store.type("on my way")
        store.accept(ChatStore.Intent.Send)

        assertEquals(ChatComponent.ListPlace(1, item = null), store.model().place)
        assertEquals("m101", store.state.messages.last().key.value)
        assertFalse(store.model().hasNewer)
    }

    @Test
    fun aWipeOrAClearWhileTheChatIsOpenLeavesItEmpty() {
        val store = open(count = 100, unread = 40)
        store.show(58, 67)
        store.accept(ChatStore.Intent.ToggleSelection(key(60)))
        store.accept(ChatStore.Intent.StartReply(key(61)))

        history.unread.value = emptySet()
        messages.value = emptyList()

        val model = store.model()
        assertEquals(emptyList(), model.items)
        assertTrue(model.loaded)
        assertNull(model.selection)
        assertNull(model.composer.reply)
        assertFalse(model.hasNewer)
        assertEquals(0, model.unreadBelow)
    }

    @Test
    fun theLineMovesToTheNextMessageWhenItsOwnIsDeleted() {
        val store = open(count = 20, unread = 5)

        messages.value = messages.value.filter { it.key != key(15) }

        val items = store.model().items
        assertEquals(listOf("m14", "new", "m16"), items.dropWhile { it.id != "m14" }.take(3).map { it.id })
    }

    @Test
    fun theLineIsThereAgainWhenTheWindowComesBackToIt() {
        val store = open(count = 200, unread = 100)
        store.show(98, 105)
        store.quote(reply = 101, original = 10)
        assertTrue(store.model().items.none { it is Item.NewMessages })
        store.show(5, 14)

        store.accept(ChatStore.Intent.GoDown)

        val items = store.model().items
        assertEquals("m100", items[items.indexOf(Item.NewMessages(100)) + 1].id)
    }

    @Test
    fun aSelectionAndAReplyOutliveTheWindowButNotTheirMessages() {
        val store = open(count = 100)
        store.show(90, 99)
        store.accept(ChatStore.Intent.ToggleSelection(key(98)))
        store.accept(ChatStore.Intent.ToggleSelection(key(97)))
        store.accept(ChatStore.Intent.StartReply(key(97)))

        store.quote(reply = 95, original = 10)

        assertEquals("text 97\ntext 98", store.model().selection?.copyText)
        assertEquals(key(97), store.model().composer.reply?.key)

        messages.value = messages.value.filter { it.key != key(97) }
        assertEquals("text 98", store.model().selection?.copyText)
        assertNull(store.model().composer.reply)
    }

    /** A quote has only the text: that its original is a voice note is known from the original. */
    @Test
    fun aQuoteOfAVoiceNoteOutOfTheWindowIsStillAVoiceNote() {
        val note = message(3).copy(text = "", voice = MessageVoice(4.seconds, listOf(1), VoiceState.Complete, partsHere = 1, parts = 1))
        messages.value = List(100) { if (it == 3) note else message(it) } +
            message(100).copy(replyTo = QuotedMessage(key(3), "", mine = false))
        val store = open()

        val quote = store.model().items.filterIsInstance<Item.Message>().last().quote
        assertTrue(quote?.body is ChatComponent.Body.Voice)
    }

    @Test
    fun theSearchFindsWhatIsOutOfTheWindowAfterAPauseInTheTyping() {
        val store = open(count = 100)
        store.show(90, 99)
        store.accept(ChatStore.Intent.OpenSearch)

        for (query in listOf("t", "text", "text 1")) {
            store.accept(ChatStore.Intent.ChangeQuery(query))
            main.scheduler.advanceTimeBy(100)
        }
        assertEquals(emptyList(), history.queries)
        assertTrue(store.model().search!!.finding)
        main.scheduler.advanceTimeBy(300)

        assertEquals(listOf("text 1"), history.queries)
        assertEquals("m19", store.model().place?.item, "the newest of 1 and 10 to 19")
        assertEquals(11, store.model().search?.count)
        store.show(15, 22)
        store.accept(ChatStore.Intent.SearchOlder)
        assertEquals("m18", store.model().place?.item)
    }

    @Test
    fun aMarkThatWaitsGoesWithTheNewestMessageOnly() {
        val gate = CompletableDeferred<Unit>()
        history.onMark = { gate.await() }
        val store = open(count = 100, unread = 40)
        for (newest in 62..70) store.show(newest - 8, newest)

        gate.complete(Unit)

        assertEquals(listOf(key(62), key(70)), history.marks)
    }

    /** The list is placed and stands with [offset] of message [n] below the edge. */
    private fun ChatStore.stand(n: Int, offset: Int) {
        show(n - 9, n)
        accept(ChatStore.Intent.Stands(ChatPlace(key(n), offset)))
    }

    private fun ChatStore.leave() {
        accept(ChatStore.Intent.Visible(false))
        dispose()
    }

    /** The process ends: only what was stored is left. */
    private fun restart() {
        places = testChatPlaces(stored)
    }

    @Test
    fun theChatOpensWhereItWasLeftAlsoAfterARestart() {
        for (chat in listOf(ChatKind.Private("3F2A"), ChatKind.Saved, ChatKind.Live)) {
            kind = chat
            open(count = 200).run { stand(40, offset = 12); leave() }
            restart()

            val store = open()

            assertEquals(ChatComponent.ListPlace(1, "m40", below = 12), store.model().place, "$chat")
            assertTrue(store.model().hasNewer)
            assertEquals(emptyList(), history.marks.filter { it != key(40) })
            store.leave()
            assertEquals(ChatPlace(key(40), 12), stored.places[ChatId(1)], "left before the list was there")
        }
    }

    /** A scroll writes nothing: a write wakes the drafts of every chat. */
    @Test
    fun thePlaceIsStoredOnlyWhenTheChatIsLeft() {
        val store = open(count = 100)
        for (n in 50..60) store.stand(n, offset = n)
        assertEquals(emptyList(), stored.placeWrites)

        store.accept(ChatStore.Intent.Visible(false))
        assertEquals(listOf<ChatPlace?>(ChatPlace(key(60), 60)), stored.placeWrites)
    }

    @Test
    fun leftAtTheEndTheChatOpensAtTheEnd() {
        open(count = 100).run { stand(40, offset = 0); leave() }
        val store = open()
        store.show(90, 99)
        store.accept(ChatStore.Intent.Stands(null))
        store.leave()
        assertNull(stored.places[ChatId(1)])

        assertEquals(ChatComponent.ListPlace(0, item = null), open().model().place)
    }

    /** Your message took the list to the end, and the chat closed before the list was there. */
    @Test
    fun leftOnTheWayToTheEndIsTheEnd() {
        val store = open(count = 100)
        store.stand(40, offset = 0)
        store.accept(ChatStore.Intent.GoDown)
        store.leave()

        assertNull(stored.places[ChatId(1)])
        assertEquals(1, stored.placeWrites.size)
    }

    @Test
    fun unreadMessagesComeBeforeThePlace() {
        open(count = 100).run { stand(40, offset = 12); leave() }

        val store = open(count = 110, unread = 10)

        assertEquals(ChatComponent.ListPlace(0, "new"), store.model().place)
        assertEquals(emptyList(), history.moves)
        store.quote(reply = 105, original = 30)
        assertEquals(ChatComponent.ListPlace(1, "m30"), store.model().place, "nothing of the old place is left")
    }

    @Test
    fun aPlaceWhoseMessageIsGoneOrThatCannotBeReadIsTheEnd() {
        open(count = 100).run { stand(40, offset = 12); leave() }
        delete(40)
        val gone = open()
        assertEquals(ChatComponent.ListPlace(0, item = null), gone.model().place)
        gone.dispose()

        history.onMove = { throw NotStoredException(IllegalStateException()) }
        stored.places[ChatId(1)] = ChatPlace(key(50), 0)
        val unread = open()
        assertEquals(ChatComponent.ListPlace(0, item = null), unread.model().place)
        unread.dispose()

        stored.full = true
        restart()
        assertEquals(ChatComponent.ListPlace(0, item = null), open().model().place)
    }

    /** What the user asks for while the chat looks for its place wins, and no window of the opening shows before. */
    @Test
    fun aTargetWinsOverThePlace() {
        open(count = 100).run { stand(40, offset = 12); leave() }
        val answer = CompletableDeferred<Unit>()
        history.onMove = {
            history.onMove = {}
            answer.await()
        }
        val store = open()
        assertFalse(store.model().loaded)

        store.accept(ChatStore.Intent.GoDown)
        assertEquals(ChatComponent.ListPlace(1, item = null), store.model().place)
    }

    /** Up in the chat, Send, back and in again at once: the send ends while the place is read. */
    @Test
    fun aMessageSentBeforeThePlaceIsReadWinsOverIt() {
        open(count = 100).run { stand(40, offset = 12); leave() }
        restart()
        val read = CompletableDeferred<Unit>()
        stored.onPlace = { read.await() }
        val store = open()

        store.type("on my way")
        store.accept(ChatStore.Intent.Send)
        read.complete(Unit)

        assertEquals(listOf<HistoryPlace>(HistoryPlace.Newest), history.moves.takeLast(1))
        assertNull(store.model().place!!.item)
        assertEquals("m100", store.state.messages.last().key.value)
    }

    /** The jump overtook the way to the place and leads nowhere, so no window comes after the one that was held back. */
    @Test
    fun aJumpToAMessageThatIsGoneStillShowsTheChat() {
        for (fails in listOf(false, true)) {
            open(count = 100).run { stand(40, offset = 12); leave() }
            val overtaken = CompletableDeferred<Unit>()
            history.onMove = {
                history.onMove = { if (fails) throw NotStoredException(IllegalStateException()) }
                overtaken.await()
            }
            val store = open()
            assertFalse(store.model().loaded)

            store.quote(reply = 95, original = 500)

            assertTrue(store.model().loaded)
            assertEquals(ChatComponent.ListPlace(0, item = null), store.model().place)
            history.onMove = {}
            store.dispose()
        }
    }

    @Test
    fun aPlaceIsThereForTheNextVisitBeforeItIsStored() {
        val gate = CompletableDeferred<Unit>()
        stored.onWrite = { gate.await() }
        open(count = 100).run { stand(40, offset = 12); leave() }

        val store = open()
        assertEquals("m40", store.model().place?.item)
        store.stand(60, offset = 3)
        store.leave()
        gate.complete(Unit)

        assertEquals(listOf<ChatPlace?>(ChatPlace(key(40), 12), ChatPlace(key(60), 3)), stored.placeWrites)
    }

    private companion object {
        val START: Instant = Instant.parse("2026-12-24T08:00:00Z")
    }
}

/** Into the text that the composer has now. */
private fun ChatStore.type(text: String) = accept(ChatStore.Intent.ChangeText(text, state.editing?.key))

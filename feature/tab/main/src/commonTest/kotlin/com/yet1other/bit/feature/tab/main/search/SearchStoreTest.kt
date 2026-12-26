package com.yet1other.bit.feature.tab.main.search

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.LastMessage
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.tab.main.search.mapper.toModel
import com.yet1other.bit.feature.tab.main.search.store.SearchStore
import com.yet1other.bit.feature.tab.main.search.store.SearchStoreFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SearchStoreTest {

    private val chats = MutableStateFlow(
        listOf(
            chat(1, "Levan · 0D44", nearby = true, text = "Sam is with me"),
            chat(2, "Nika · 91C0", nearby = false, text = "ok"),
            chat(3, "Sara · 3F2A", nearby = true, text = null),
            chat(4, "Tsasha · 12AB", nearby = true, text = "water"),
        ),
    )
    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = chats
        override fun chat(id: ChatId): Flow<ChatHeader?> = emptyFlow()
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?) = SendResult.Committed
        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
    }

    private val savedNote = MutableStateFlow(SavedSummary(SAVED, lastText = "buy water", lastActivity = at))
    private val savedMessages = object : SavedMessagesRepository {
        override suspend fun chat() = SAVED
        override val summary: Flow<SavedSummary> = savedNote
        override suspend fun save(items: List<SavedItem>) = true
        override val eraseOnWipe: Flow<Boolean> = flowOf(true)
        override suspend fun setEraseOnWipe(erase: Boolean) = Unit
    }

    private val dispatcher = StandardTestDispatcher()
    private val recents = InMemoryRecentSearches()
    private lateinit var store: SearchStore

    private val model get() = store.state.toModel(SearchComponent.Origin.Chats)

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(dispatcher)
        store = SearchStoreFactory(DefaultStoreFactory(), repository, savedMessages).create(recents)
        store.accept(SearchStore.Intent.Open)
        dispatcher.scheduler.runCurrent()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun searchStartsClosedAndTypingWhileClosedDoesNothing() {
        val closed = SearchStoreFactory(DefaultStoreFactory(), repository, savedMessages).create(recents)
        dispatcher.scheduler.runCurrent()
        assertFalse(closed.state.active)

        closed.accept(SearchStore.Intent.ChangeQuery("sa"))
        dispatcher.scheduler.advanceTimeBy(SearchStore.DEBOUNCE_MILLIS + 1)
        dispatcher.scheduler.runCurrent()

        assertEquals("", closed.state.query)
    }

    /** The first look at the summary makes the chat. */
    @Test
    fun withNoRoomForTheSavedChatTheSearchFindsTheOthers() {
        val broken = object : SavedMessagesRepository by savedMessages {
            override val summary: Flow<SavedSummary> = flow { throw NotStoredException(IllegalStateException()) }
        }
        store = SearchStoreFactory(DefaultStoreFactory(), repository, broken).create(InMemoryRecentSearches())
        store.accept(SearchStore.Intent.Open)
        dispatcher.scheduler.runCurrent()

        assertEquals(4, model.everyone.size)
        assertNull(store.state.savedMessages)
    }

    @Test
    fun nothingTypedShowsNoResults() {
        assertTrue(model.active)
        assertNull(model.results)
    }

    @Test
    fun nothingTypedShowsTheWholeListUnderRecentAndTypingHidesIt() {
        assertEquals(listOf(ChatId(1), ChatId(2), ChatId(3), ChatId(4)), model.everyone.map { it.id })
        assertEquals("Sam is with me", model.everyone.first().line)

        search("sa")
        assertEquals(emptyList(), model.everyone)
    }

    @Test
    fun theWholeListOnPeopleHasNoMessageLines() {
        val people = store.state.toModel(SearchComponent.Origin.People)

        assertEquals(listOf(null, null, null, null), people.everyone.map { it.line })
    }

    @Test
    fun closingDropsTheQueryAndItsResults() {
        search("sa")

        store.accept(SearchStore.Intent.Close)
        dispatcher.scheduler.runCurrent()

        assertFalse(model.active)
        assertEquals("", model.query)
        assertNull(model.results)
    }

    @Test
    fun closingCancelsAResultStillWaitingForTheDebounce() {
        store.accept(SearchStore.Intent.ChangeQuery("sa"))
        store.accept(SearchStore.Intent.Close)
        dispatcher.scheduler.advanceTimeBy(SearchStore.DEBOUNCE_MILLIS + 1)
        dispatcher.scheduler.runCurrent()

        assertNull(model.results)
    }

    @Test
    fun aRestoredSearchComesBackOpenAndEmpty() {
        val restored = SearchStoreFactory(DefaultStoreFactory(), repository, savedMessages)
            .create(recents, SearchStore.Saved(active = true))
        dispatcher.scheduler.advanceTimeBy(SearchStore.DEBOUNCE_MILLIS + 1)
        dispatcher.scheduler.runCurrent()

        val restoredModel = restored.state.toModel(SearchComponent.Origin.Chats)
        assertTrue(restoredModel.active)
        assertEquals("", restoredModel.query)
        assertNull(restoredModel.results)
    }

    @Test
    fun peopleSearchFindsPeersByNameOnly() {
        search("sa")

        val people = store.state.toModel(SearchComponent.Origin.People).results!!
        assertEquals(emptyList(), people.chats)
        assertEquals(listOf(ChatId(3), ChatId(4)), people.people.map { it.id })
    }

    @Test
    fun resultsWaitFor150MillisecondsAfterTheLastKey() {
        store.accept(SearchStore.Intent.ChangeQuery("s"))
        dispatcher.scheduler.advanceTimeBy(100)
        store.accept(SearchStore.Intent.ChangeQuery("sa"))
        dispatcher.scheduler.advanceTimeBy(149)
        dispatcher.scheduler.runCurrent()
        assertEquals("sa", model.query)
        assertNull(model.results, "the field shows the text at once, results wait")

        dispatcher.scheduler.advanceTimeBy(2)
        dispatcher.scheduler.runCurrent()
        assertEquals("sa", model.results?.query)
    }

    @Test
    fun namesThatStartWithTheQueryComeFirstThenNamesThenLastMessages() {
        search("sa")

        val hits = model.results!!.chats
        assertEquals(listOf(ChatId(3), ChatId(4), ChatId(1)), hits.map { it.id })
        assertEquals(0..1, hits[0].nicknameMatch)
        assertEquals(1..2, hits[1].nicknameMatch)
        assertNull(hits[2].nicknameMatch)
        assertEquals(0..1, hits[2].lineMatch, "Levan is found by \"Sam is with me\"")
    }

    @Test
    fun aCodeIsFoundAlsoAsTheScreenShowsItAndIsMarked() {
        for (query in listOf("3f2a", "#3F2A")) {
            search(query)

            val hit = model.results!!.chats.single()
            assertEquals(PeerName("Sara", "3F2A") to FOX, hit.name to hit.avatar)
            assertEquals(null to 0..3, hit.nicknameMatch to hit.codeMatch)
        }
        search("f2")
        assertEquals(1..2, model.results!!.chats.single().codeMatch)
        search("#")
        assertEquals(emptyList(), model.results!!.chats)
    }

    @Test
    fun aPeerWithoutANicknameIsFoundByTheCode() {
        chats.value = listOf(chat(5, "77B1", nearby = false, text = null), chat(6, "91C0", nearby = false, text = null).copy(peer = null))
        search("77")
        assertEquals(PeerName(null, "77B1") to 0..1, model.results!!.chats.single().let { it.name to it.codeMatch })

        search("91")
        val unknown = model.results!!.chats.single()
        assertEquals(PeerName(null, "91C0") to 0..1, unknown.name to unknown.codeMatch)
        assertNull(unknown.avatar)
    }

    @Test
    fun aHitFollowsANewNicknameAndAvatar() {
        search("sara")
        val thumb = Avatar.Shape(index = 3, color = 9)
        chats.value = chats.value.map { chat -> if (chat.id == ChatId(3)) chat.copy(peer = chat.peer!!.copy(nickname = "Sarah", avatar = thumb)) else chat }
        dispatcher.scheduler.runCurrent()

        assertEquals(PeerName("Sarah", "3F2A") to thumb, model.results!!.chats.single().let { it.name to it.avatar })
    }

    @Test
    fun aBlockedPeerIsFoundAndSaysSo() {
        chats.value = chats.value.map { chat -> if (chat.id == ChatId(3)) chat.copy(nearby = true, peer = chat.peer!!.copy(blocked = true)) else chat }
        search("sara")
        val hit = model.results!!.chats.single()
        assertTrue(hit.blocked)
        assertFalse(hit.nearby)
        assertTrue(store.state.toModel(SearchComponent.Origin.People).results!!.people.single().blocked)

        search("sam")
        assertFalse(model.results!!.chats.any { it.blocked })
    }

    @Test
    fun noResultsKeepsTheQueryTheyAreFor() {
        search("zebra")

        assertEquals("zebra", model.results?.query)
        assertEquals(emptyList(), model.results?.chats)
    }

    @Test
    fun clearingTheFieldGoesBackToTheEmptyPageAtOnce() {
        search("sa")
        store.accept(SearchStore.Intent.ChangeQuery(""))

        assertNull(model.results)
    }

    @Test
    fun aQueryIsKeptInRecentOnlyWhenSaved() {
        search("water")
        assertEquals(emptyList(), model.recents, "typing alone saves nothing")

        store.accept(SearchStore.Intent.SaveQuery)
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("water"), model.recents)
    }

    @Test
    fun recentKeepsFiveNewestFirstWithoutDuplicates() {
        listOf("a", "b", "c", "d", "e", "f", "C").forEach {
            store.accept(SearchStore.Intent.ChangeQuery(it))
            store.accept(SearchStore.Intent.SaveQuery)
        }
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf("C", "f", "e", "d", "b"), model.recents)
    }

    @Test
    fun oneRecentCanBeRemovedOrAllCleared() {
        recents.add("water")
        recents.add("Sara")
        store.accept(SearchStore.Intent.RemoveRecent("water"))
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("Sara"), model.recents)

        store.accept(SearchStore.Intent.ClearRecents)
        dispatcher.scheduler.runCurrent()
        assertEquals(emptyList(), model.recents)
    }

    @Test
    fun resultsFollowNewChats() {
        search("giorgi")
        assertEquals(emptyList(), model.results?.chats)

        chats.value = chats.value + chat(5, "Giorgi · 77B1", nearby = false, text = null)
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf(ChatId(5)), model.results?.chats?.map { it.id })
    }

    @Test
    fun anArchivedChatIsFoundToo() {
        chats.value = chats.value + chat(5, "Giorgi · 77B1", nearby = false, text = null).copy(archived = true, muted = true)
        dispatcher.scheduler.runCurrent()

        search("giorgi")

        assertEquals(listOf(ChatId(5)), model.results?.chats?.map { it.id })
    }

    @Test
    fun onChatsSavedMessagesComesFirstInTheWholeList() {
        val chatsSearch = openWithSavedMessages()

        val everyone = chatsSearch.state.toModel(SearchComponent.Origin.Chats).everyone
        assertEquals(listOf(SAVED, ChatId(1), ChatId(2), ChatId(3), ChatId(4)), everyone.map { it.id })
        assertEquals(ChatKind.Saved, everyone.first().kind)
        assertEquals("buy water", everyone.first().line)
    }

    @Test
    fun aMatchingNoteFindsSavedMessagesFirstAmongTheChatsFoundByTheirLastMessage() {
        val chatsSearch = openWithSavedMessages()

        chatsSearch.search("water")
        val water = chatsSearch.state.toModel(SearchComponent.Origin.Chats).results?.chats.orEmpty()
        assertEquals(listOf(SAVED, ChatId(4)), water.map { it.id })
        assertEquals(4 until 9, water.first().lineMatch)

        // Names first, then Saved messages, then the other chats found by their last message.
        savedNote.value = savedNote.value.copy(lastText = "salt")
        chatsSearch.search("sa")
        val sa = chatsSearch.state.toModel(SearchComponent.Origin.Chats).results?.chats.orEmpty()
        assertEquals(listOf(ChatId(3), ChatId(4), SAVED, ChatId(1)), sa.map { it.id })
    }

    @Test
    fun aVoiceNoteAsTheLastMessageShowsItsLengthAndNotAnEmptyLine() {
        chats.value = listOf(
            chat(1, "Levan · 0D44", nearby = true, text = "").voice(12_300.milliseconds),
            chat(2, "Nika · 91C0", nearby = false, text = "").let { it.copy(lastMessage = it.lastMessage?.copy(needsUpdate = true)) },
        )
        savedNote.value = savedNote.value.copy(lastText = "", lastVoice = 4_000.milliseconds)
        val search = openWithSavedMessages()

        val everyone = search.state.toModel(SearchComponent.Origin.Chats).everyone
        assertEquals(listOf<String?>("0:04", "0:13", null), everyone.map { it.voice })
        assertEquals(listOf(false, false, true), everyone.map { it.needsUpdate })
        assertEquals(listOf<String?>(null, null), search.state.toModel(SearchComponent.Origin.People).everyone.map { it.voice })

        search.search("Levan")
        assertEquals("0:13", search.state.toModel(SearchComponent.Origin.Chats).results?.chats?.single()?.voice)
        val person = search.state.toModel(SearchComponent.Origin.People).results?.people?.single()
        assertEquals<List<Any?>>(listOf(null, null), listOf(person?.line, person?.voice), "People has no message lines")
    }

    @Test
    fun aFileIsFoundByItsNameAndByItsCaption() {
        chats.value = listOf(chat(1, "Levan · 0D44", nearby = true, text = "Water point").let { it.copy(lastMessage = it.lastMessage?.copy(file = "trail-map.pdf")) })
        savedNote.value = savedNote.value.copy(lastText = "", lastFile = "map.txt")
        val search = openWithSavedMessages()
        fun found() = search.state.toModel(SearchComponent.Origin.Chats).results!!.chats.map { listOf(it.file, it.fileMatch, it.lineMatch) }

        search.search("map")
        assertEquals(listOf(listOf("map.txt", 0..2, null), listOf("trail-map.pdf", 6..8, null)), found())
        search.search("point")
        assertEquals(listOf(listOf<Any?>("trail-map.pdf", null, 6..10)), found())
    }

    @Test
    fun aNoteThatDoesNotMatchLeavesSavedMessagesOut() {
        val chatsSearch = openWithSavedMessages()

        chatsSearch.search("Sara")

        val found = chatsSearch.state.toModel(SearchComponent.Origin.Chats).results?.chats?.map { it.id }
        assertEquals(listOf(ChatId(3)), found)
    }

    @Test
    fun peopleNeverShowsSavedMessages() {
        val peopleSearch = openWithSavedMessages()
        assertFalse(peopleSearch.state.toModel(SearchComponent.Origin.People).everyone.any { it.kind == ChatKind.Saved })

        peopleSearch.search("water")
        assertEquals(emptyList(), peopleSearch.state.toModel(SearchComponent.Origin.People).results?.people)
    }

    private fun openWithSavedMessages(): SearchStore =
        SearchStoreFactory(DefaultStoreFactory(), repository, savedMessages)
            .create(recents, withSavedMessages = true)
            .also {
                it.accept(SearchStore.Intent.Open)
                dispatcher.scheduler.runCurrent()
            }

    private fun SearchStore.search(query: String) {
        accept(SearchStore.Intent.ChangeQuery(query))
        dispatcher.scheduler.advanceTimeBy(SearchStore.DEBOUNCE_MILLIS + 1)
        dispatcher.scheduler.runCurrent()
    }

    private fun search(query: String) {
        store.accept(SearchStore.Intent.ChangeQuery(query))
        dispatcher.scheduler.advanceTimeBy(SearchStore.DEBOUNCE_MILLIS + 1)
        dispatcher.scheduler.runCurrent()
    }

    private fun ChatSummary.voice(length: Duration) = copy(lastMessage = lastMessage?.copy(voice = length))

    /** [name]: "Levan · 0D44", or "0D44" for a peer without a nickname. */
    private fun chat(id: Long, name: String, nearby: Boolean, text: String?) = ChatSummary(
        id = ChatId(id),
        peerCode = name.takeLast(4),
        nearby = nearby,
        lastMessage = text?.let { LastMessage(MessageKey("m"), it, mine = false, status = null, at = at) },
        lastActivity = at,
        peer = Peer(
            PeerId(name.takeLast(4).toLong(16) shl 48), name.dropLast(7).ifEmpty { null }, FOX,
            verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
        ),
    )

    private companion object {
        val FOX = Avatar.Emoji(index = 5, color = 1)
        val at = Instant.parse("2026-12-11T18:00:00Z")
        val SAVED = ChatId(99)
    }
}

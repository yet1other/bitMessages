package com.yet1other.bit.feature.tab.chats.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatDraft
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.LastMessage
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.live.LiveArea
import com.yet1other.bit.domain.live.LiveAreaRepository
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.tab.chats.ChatsComponent
import com.yet1other.bit.feature.tab.chats.TestDrafts
import com.yet1other.bit.feature.tab.chats.mapper.toModel
import com.yet1other.bit.feature.tab.chats.mapper.voiceLength
import com.yet1other.bit.feature.tab.chats.mapper.toNetworkSheetModel
import com.yet1other.bit.feature.tab.chats.page.archive.ArchiveComponent
import com.yet1other.bit.feature.tab.chats.page.archive.mapper.toModel
import com.yet1other.bit.feature.tab.chats.page.archive.store.ArchiveStore
import com.yet1other.bit.feature.tab.chats.page.archive.store.ArchiveStoreFactory
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChatsStoreTest {

    private val chats = MutableStateFlow(emptyList<ChatSummary>())
    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = chats
        override fun chat(id: ChatId): Flow<ChatHeader?> = typing.map { now ->
            headersRead += id
            ChatHeader(id, ChatKind.Private("3F2A"), nearby = true, typing = id in now)
        }
        override suspend fun sendText(chat: ChatId, text: String, replyTo: com.yet1other.bit.domain.chat.MessageKey?) = SendResult.Committed
        override suspend fun setReactions(chat: ChatId, key: com.yet1other.bit.domain.chat.MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun setTyping(chat: com.yet1other.bit.domain.chat.ChatId, typing: Boolean) = Unit
        // Like the database: an archived chat is not pinned, and archiving unpins.
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
            calls += "pin $on ${chats.ids()}"
            update(chats) { if (on && it.archived) it else it.copy(pinned = on) }
        }
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
            calls += "archive $on ${chats.ids()}"
            update(chats) { it.copy(archived = on, pinned = if (on) false else it.pinned) }
        }
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
            calls += "mute $on ${chats.ids()}"
            update(chats) { it.copy(muted = on) }
        }
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun deleteMessages(chat: ChatId, keys: List<com.yet1other.bit.domain.chat.MessageKey>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
    }

    private val typing = MutableStateFlow(emptySet<ChatId>())
    private val headersRead = mutableSetOf<ChatId>()

    private val calls = mutableListOf<String>()

    /** No room left on the phone: every write throws. */
    private var full = false

    private fun Set<ChatId>.ids() = map { it.value }.sorted()

    private fun update(ids: Set<ChatId>, change: (ChatSummary) -> ChatSummary) {
        chats.value = chats.value.map { if (it.id in ids) change(it) else it }
    }

    private val permission = MutableStateFlow(BluetoothPermission.Granted)
    private var answer = BluetoothPermission.Granted
    private var settingsOpened = 0
    private var locationOpened = 0
    private val bluetooth = object : BluetoothAccess {
        override val permission = this@ChatsStoreTest.permission
        override suspend fun request(): BluetoothPermission = answer.also { permission.value = it }
        override fun openSettings() {
            settingsOpened++
        }
        override fun openLocationSettings() {
            locationOpened++
        }
    }

    private val liveArea = MutableStateFlow(LiveArea(inArea = 4))
    private val live = object : LiveAreaRepository {
        override val area: Flow<LiveArea> = liveArea
        override suspend fun chat(): ChatId = if (full) throw NotStoredException(IllegalStateException()) else ChatId(77)
    }

    /** Null: the Saved row has not loaded, so the tests about private chats see only them. */
    private val savedSummary = MutableStateFlow<SavedSummary?>(null)
    private val saved = object : SavedMessagesRepository {
        override suspend fun chat() = ChatId(99)
        override val summary: Flow<SavedSummary> = savedSummary.filterNotNull()
        override suspend fun save(items: List<SavedItem>) = true
        override val eraseOnWipe: Flow<Boolean> = emptyFlow()
        override suspend fun setEraseOnWipe(erase: Boolean) = Unit
    }

    private val now = Instant.parse("2026-11-27T18:00:00Z") // a Friday
    private val drafts = TestDrafts()
    private lateinit var store: ChatsStore

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = ChatsStoreFactory(DefaultStoreFactory(), repository, bluetooth, live, saved, drafts).create()
    }

    @AfterTest
    fun tearDown() {
        store.dispose()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private fun model() = store.state.toModel(TimeZone.UTC, now)

    private fun rows() = model().rows

    private fun summary(
        id: Long,
        code: String,
        text: String?,
        at: Instant = now,
        nearby: Boolean = true,
        pinned: Boolean = false,
        archived: Boolean = false,
        muted: Boolean = false,
        unread: Int = 0,
        peer: Peer? = null,
    ) = ChatSummary(
        ChatId(id),
        code,
        nearby,
        text?.let { LastMessage(MessageKey("m"), it, mine = false, status = null, at = at) },
        lastActivity = at,
        pinned = pinned,
        archived = archived,
        muted = muted,
        unread = unread,
        peer = peer,
    )

    private fun peer(code: String, nickname: String?, avatar: Avatar = Avatar.Shape(index = 3, color = 9)) = Peer(
        PeerId(code.toLong(16) shl 48), nickname, avatar, verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
    )

    @Test
    fun aBlockedPeerIsNeitherNearbyNorTypingAndTheRowSaysBlocked() {
        val nino = peer("3F2A", "nino")
        chats.value = listOf(summary(1, "3F2A", "hi", peer = nino, nearby = true))
        typing.value = setOf(ChatId(1))
        assertEquals(listOf(1L), typingRows())

        chats.value = listOf(summary(1, "3F2A", "hi", peer = nino.copy(blocked = true, verified = true), nearby = true))

        val model = store.state.toModel(TimeZone.UTC, now)
        assertTrue(model.rows.single { it.id == ChatId(1) }.blocked)
        // The block keeps the verification; the badge comes back with the unblock.
        assertFalse(model.rows.single { it.id == ChatId(1) }.verified)
        assertEquals(ChatsComponent.Reach.OutOfRange, model.rows.single { it.id == ChatId(1) }.reach)
        assertEquals(emptyList(), typingRows())
        assertTrue((model.network.inArea ?: 0) == 0)
    }

    @Test
    fun aRowHasTheNicknameTheCodeAndTheAvatarOfItsPeerAndFollowsThem() {
        chats.value = listOf(summary(1, "3F2A", "hi", peer = peer("3F2A", "nino")), summary(2, "91C0", "ok", peer = peer("91C0", null)))

        assertEquals(listOf(PeerName("nino", "3F2A"), PeerName(null, "91C0")), rows().map { it.peer })
        assertEquals(listOf("N", "9"), rows().map { it.initials })
        assertEquals(listOf(false, false), rows().map { it.verified })
        assertEquals(listOf("nino", "91C0"), rows().map { it.name }, "the code alone without a nickname")
        assertEquals(listOf<Int?>(0x3F % 8, 0x91 % 8), rows().map { it.colorIndex })

        val fox = Avatar.Emoji(index = 5, color = 1)
        chats.value = listOf(summary(1, "3F2A", "hi", peer = peer("3F2A", "Nina", fox).copy(verified = true)))
        assertTrue(rows().single().verified)
        assertEquals(PeerName("Nina", "3F2A") to fox, rows().single().let { it.peer to it.avatar })
    }

    /** It changes every few minutes for a peer that stays near, and no row shows it. */
    @Test
    fun aRowDoesNotChangeWhenThePeerWasOnlySeenAgain() {
        val nino = peer("3F2A", "Nino")
        chats.value = listOf(summary(1, "3F2A", "hi", peer = nino.copy(lastSeen = now)))
        val before = model()

        chats.value = listOf(summary(1, "3F2A", "hi", peer = nino.copy(lastSeen = now + 5.minutes)))

        assertEquals(before, model())
    }

    @Test
    fun aRowWithoutAPeerHasTheCodeAndNoAvatar() {
        chats.value = listOf(summary(1, "3F2A", "hi"))

        assertEquals(PeerName(null, "3F2A") to null, rows().single().let { it.peer to it.avatar })
    }

    @Test
    fun aSearchFindsTheNicknameAndTheCode() {
        chats.value = listOf(summary(1, "3F2A", "a", peer = peer("3F2A", "Nino")), summary(2, "91C0", "b", peer = peer("91C0", "Sam")))
        fun found(query: String): List<ChatId> {
            store.accept(ChatsStore.Intent.Search(query))
            return rows().map { it.id }
        }

        assertEquals(listOf(ChatId(1)), found("nin"))
        assertEquals(listOf(ChatId(2)), found("91c"))
        assertEquals(listOf(ChatId(2)), found("#91C0"))
        assertEquals(emptyList(), found("#"))
    }

    @Test
    fun rowsFollowTheRepositoryWithTheOwnStatusAndTime() {
        val at = Instant.parse("2026-11-27T14:04:00Z")
        chats.value = listOf(
            ChatSummary(ChatId(1), "3F2A", nearby = true, LastMessage(MessageKey("m"), "hi", mine = true, DeliveryStatus.Sent, at), at),
            ChatSummary(ChatId(2), "91C0", nearby = false, lastMessage = null, lastActivity = at),
        )

        val model = model()
        val rows = rows()

        assertEquals(listOf("3F2A", "91C0"), rows.map { it.name })
        assertEquals(listOf("3", "9"), rows.map { it.initials })
        // The first fingerprint byte mod 8: 0x3F = 63 -> 7, 0x91 = 145 -> 1.
        assertEquals(listOf(7, 1), rows.map { it.colorIndex })
        assertEquals(listOf(ChatsComponent.Reach.Nearby, ChatsComponent.Reach.OutOfRange), rows.map { it.reach })
        assertEquals(
            ChatsComponent.Preview.Message("hi", mine = true, sender = null, status = ChatsComponent.Status.Sent),
            rows[0].preview,
        )
        assertEquals(ChatsComponent.Time.Today("14:04"), rows[0].time)
        assertNull(rows[1].preview)
        assertNull(model.empty)
    }

    @Test
    fun aVoiceNoteShowsItsLengthRoundedUp() {
        chats.value = listOf(summary(1, "3F2A", "").let { it.copy(lastMessage = it.lastMessage?.copy(voice = 12_400.milliseconds)) })

        assertEquals("0:13", (rows().single().preview as ChatsComponent.Preview.Message).voice)
        assertEquals(listOf("0:01", "1:00", "1:01"), listOf(1, 60_000, 60_001).map { voiceLength(it.milliseconds) })
    }

    @Test
    fun contentThisBuildCannotOpenAsksForAnUpdate() {
        chats.value = listOf(summary(1, "3F2A", "").let { it.copy(lastMessage = it.lastMessage?.copy(needsUpdate = true)) })

        val preview = rows().single().preview as ChatsComponent.Preview.Message
        assertEquals(true to null, preview.needsUpdate to preview.voice)
    }

    @Test
    fun aMessageFromThePeerHasNoStatus() {
        chats.value = listOf(summary(1, "3F2A", "yo"))

        assertNull((rows().single().preview as ChatsComponent.Preview.Message).status)
    }

    @Test
    fun theTimeIsTheClockTodayTheWeekdayThisWeekAndTheDateBefore() {
        chats.value = listOf(
            summary(1, "3F2A", "a", at = Instant.parse("2026-11-27T09:05:00Z")),
            summary(2, "91C0", "b", at = Instant.parse("2026-11-23T10:00:00Z")),
            summary(3, "0A0B", "c", at = Instant.parse("2026-11-20T10:00:00Z")),
        )

        assertEquals(
            listOf(
                ChatsComponent.Time.Today("09:05"),
                ChatsComponent.Time.ThisWeek(DayOfWeek.MONDAY),
                ChatsComponent.Time.Earlier(LocalDate(2026, 11, 20)),
            ),
            rows().map { it.time },
        )
    }

    @Test
    fun searchFiltersByNameAndLastMessageIgnoringCase() {
        chats.value = listOf(
            summary(1, "3F2A", "See you at the north gate"),
            summary(2, "91C0", "Bring the power bank"),
            summary(3, "C0DE", null),
        )

        store.accept(ChatsStore.Intent.Search("3f2a"))
        assertEquals(listOf("3F2A"), rows().map { it.name })
        assertEquals("3f2a", model().query)

        store.accept(ChatsStore.Intent.Search("  POWER "))
        assertEquals(listOf("91C0"), rows().map { it.name })

        // "c0" is in two codes; the chat without a message matches by its name.
        store.accept(ChatsStore.Intent.Search("c0"))
        assertEquals(listOf("91C0", "C0DE"), rows().map { it.name })
        assertNull(model().empty)

        store.accept(ChatsStore.Intent.Search(""))
        assertEquals(3, rows().size)
    }

    @Test
    fun aSearchThatFindsNothingSaysNoResultsAndNoChatsSaysNoChats() {
        assertEquals(ChatsComponent.Empty.NoChats, model().empty)
        assertEquals(emptyList(), rows())

        chats.value = listOf(summary(1, "3F2A", "hello"))
        store.accept(ChatsStore.Intent.Search("tent"))

        assertEquals(ChatsComponent.Empty.NoResults, model().empty)
        assertEquals(emptyList(), rows())
    }

    @Test
    fun theChipCountsNearbyPeersOnlyWhileBluetoothIsAllowed() {
        chats.value = listOf(
            summary(1, "3F2A", null, nearby = true),
            summary(2, "91C0", null, nearby = true),
            summary(3, "C0DE", null, nearby = false),
        )

        assertEquals(ChatsComponent.NetworkChip(ChatsComponent.Bluetooth.On, inArea = 2), model().network)
        assertEquals(2, store.state.toNetworkSheetModel().nearby)
        assertNull(store.state.toNetworkSheetModel().viaHops)

        permission.value = BluetoothPermission.Denied
        assertEquals(ChatsComponent.NetworkChip(ChatsComponent.Bluetooth.NotAllowed, inArea = null), model().network)

        permission.value = BluetoothPermission.LocationOff
        assertEquals(ChatsComponent.Bluetooth.LocationOff, model().network.bluetooth)
    }

    @Test
    fun theBluetoothButtonAsksThenOpensTheSystemPageThatFixesIt() {
        permission.value = BluetoothPermission.NotAsked
        answer = BluetoothPermission.Denied
        store.accept(ChatsStore.Intent.FixBluetooth)
        assertEquals(BluetoothPermission.Denied, store.state.permission)
        assertEquals(0, settingsOpened)

        store.accept(ChatsStore.Intent.FixBluetooth)
        assertEquals(1, settingsOpened)

        permission.value = BluetoothPermission.LocationOff
        store.accept(ChatsStore.Intent.FixBluetooth)
        assertEquals(1, locationOpened)
    }

    @Test
    fun theLiveAreaRowFollowsTheAreaCount() {
        assertEquals(ChatsComponent.LiveArea(4), model().liveArea)

        liveArea.value = LiveArea(0)

        assertEquals(ChatsComponent.LiveArea(0), model().liveArea, "out of the area the row stays: the history is readable")
    }

    @Test
    fun aPhotoIsNamedInItsRowAlsoInSavedMessages() {
        chats.value = listOf(summary(1, "3F2A", "Water point").let { it.copy(lastMessage = it.lastMessage?.copy(photo = true)) })
        savedSummary.value = SavedSummary(ChatId(99), lastText = "", lastActivity = Instant.parse("2026-11-27T09:12:00Z"), lastPhoto = true)

        val previews = rows().map { it.preview as ChatsComponent.Preview.Message }
        assertEquals(setOf("Water point", ""), previews.filter { it.photo }.map { it.text }.toSet())
    }

    @Test
    fun aFileIsNamedInItsRowAndFoundByItsName() {
        chats.value = listOf(summary(1, "3F2A", "Water point").let { it.copy(lastMessage = it.lastMessage?.copy(file = "trail-map.pdf")) })
        savedSummary.value = SavedSummary(ChatId(99), lastText = "", lastActivity = Instant.parse("2026-11-27T09:12:00Z"), lastFile = "camp.txt")

        fun files() = rows().map { it.preview as ChatsComponent.Preview.Message }.map { it.file to it.text }.toSet()
        assertEquals(setOf<Pair<String?, String>>("trail-map.pdf" to "Water point", "camp.txt" to ""), files())
        store.accept(ChatsStore.Intent.Search("MAP"))
        assertEquals(setOf<Pair<String?, String>>("trail-map.pdf" to "Water point"), files())
    }

    @Test
    fun aVoiceNoteInSavedMessagesShowsItsLengthInItsRow() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "", lastActivity = Instant.parse("2026-11-27T09:12:00Z"), lastVoice = 12_300.milliseconds)

        assertEquals(
            ChatsComponent.Preview.Message("", mine = true, sender = null, status = null, voice = "0:13"),
            rows().single().preview,
        )
    }

    @Test
    fun savedMessagesStaysAboveTheNoChatsStateAndAboveTheChatsThatAreNotPinned() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "Gate code", lastActivity = Instant.parse("2026-11-27T09:12:00Z"))

        val model = model()
        val row = model.rows.single()
        assertEquals(ChatKind.Saved, row.kind)
        assertEquals(ChatsComponent.Reach.OnThisPhone, row.reach)
        assertEquals(ChatsComponent.Preview.Message("Gate code", mine = true, sender = null, status = null), row.preview)
        assertEquals(ChatsComponent.Empty.NoChats, model.empty, "the onboarding stays under the Saved row")

        chats.value = listOf(summary(1, "3F2A", "hello"))
        assertEquals(listOf(ChatId(99), ChatId(1)), rows().map { it.id }, "Saved is older than the chat and still first")
        assertNull(model().empty)
    }

    @Test
    fun aSearchKeepsSavedMessagesOnlyWhenItsNoteMatches() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "Tent pegs", lastActivity = now)
        chats.value = listOf(summary(1, "3F2A", "hello"))

        store.accept(ChatsStore.Intent.Search("tent"))
        assertEquals(listOf(ChatKind.Saved), rows().map { it.kind })
        assertNull(model().empty)

        store.accept(ChatsStore.Intent.Search("water"))
        assertEquals(emptyList(), rows())
        assertEquals(ChatsComponent.Empty.NoResults, model().empty)
    }

    // C2 pin, archive and mute.

    private fun at(hour: Int) = Instant.parse("2026-11-27T${hour.toString().padStart(2, '0')}:00:00Z")

    @Test
    fun savedAndPinnedComeFirstThenTheOthersEachNewestFirstAndArchivedChatsAreOnlyCounted() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "note", lastActivity = at(11))
        chats.value = listOf(
            summary(1, "AAAA", "a", at = at(9)),
            summary(2, "BBBB", "b", at = at(10), pinned = true),
            summary(3, "CCCC", "c", at = at(12)),
            summary(4, "DDDD", "d", at = at(14), pinned = true, muted = true),
            summary(5, "EEEE", "e", at = at(15), archived = true),
            summary(6, "FFFF", "f", at = at(8), archived = true, muted = true),
        )

        // "" is Saved messages: among the pinned chats by its own last activity, whatever the others' times are.
        assertEquals(listOf("DDDD", "", "BBBB", "CCCC", "AAAA"), rows().map { it.name })
        assertEquals(2, model().archived)
        assertEquals(listOf("DDDD" to true, "" to false, "BBBB" to false), rows().filter { it.pinned }.map { it.name to it.muted })
    }

    @Test
    fun theRowsOfferPinMuteAndArchiveButNotDeleteYet() {
        chats.value = listOf(summary(1, "AAAA", "a"))

        assertEquals(
            setOf(ChatsComponent.ChatAction.Pin, ChatsComponent.ChatAction.Mute, ChatsComponent.ChatAction.Archive),
            model().actions,
        )
        assertNull(model().archived, "no Archived row while nothing is archived")
    }

    @Test
    fun rowsShowTheirUnreadCountAndTheArchivedRowAddsUpTheArchivedOnes() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "note", lastActivity = now)
        chats.value = listOf(
            summary(1, "AAAA", "a", unread = 2),
            summary(2, "BBBB", "b", pinned = true, muted = true, unread = 1),
            summary(3, "CCCC", "c"),
            summary(4, "DDDD", "d", archived = true, muted = true, unread = 3),
            summary(5, "EEEE", "e", archived = true, muted = true, unread = 4),
            summary(6, "FFFF", "f", archived = true),
        )

        assertEquals(mapOf("" to 0, "AAAA" to 2, "BBBB" to 1, "CCCC" to 0), rows().associate { it.name to it.unread })
        assertEquals(true, rows().single { it.name == "BBBB" }.muted, "a muted chat's badge is neutral")
        assertEquals(3, model().archived)
        assertEquals(7, model().archivedUnread)

        store.accept(ChatsStore.Intent.Search("dd"))
        assertNull(model().archived)
        assertEquals(0, model().archivedUnread, "no Archived row while searching")
        assertEquals(listOf("DDDD" to 3), rows().map { it.name to it.unread })
    }

    @Test
    fun whenEveryChatIsArchivedTheArchivedRowShowsInsteadOfNoChats() {
        chats.value = listOf(summary(1, "AAAA", "a", archived = true))

        assertNull(model().empty)
        assertEquals(1, model().archived)
        assertEquals(emptyList(), rows())
    }

    @Test
    fun aSearchFindsArchivedChatsTooAndHidesTheArchivedRow() {
        chats.value = listOf(summary(1, "AAAA", "north gate", archived = true), summary(2, "BBBB", "south"))

        store.accept(ChatsStore.Intent.Search("gate"))

        assertEquals(listOf("AAAA"), rows().map { it.name })
        assertNull(model().archived)
    }

    @Test
    fun aSwipeOrACustomActionPinsUnpinsMutesAndArchivesOneChat() {
        chats.value = listOf(summary(1, "AAAA", "a"), summary(2, "BBBB", "b"))

        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Pin))
        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Pin))
        store.accept(ChatsStore.Intent.Act(ChatId(2), ChatsComponent.ChatAction.Mute))
        store.accept(ChatsStore.Intent.Act(ChatId(2), ChatsComponent.ChatAction.Mute))
        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Archive))

        assertEquals(
            listOf("pin true [1]", "pin false [1]", "mute true [2]", "mute false [2]", "archive true [1]"),
            calls,
        )
        assertEquals(listOf("BBBB"), rows().map { it.name })
    }

    @Test
    fun archivingAPinnedChatTakesItOffTheList() {
        chats.value = listOf(summary(1, "AAAA", "a", pinned = true), summary(2, "BBBB", "b"))

        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Archive))

        assertEquals(listOf("BBBB"), rows().map { it.name })
        assertEquals(1, model().archived)
    }

    @Test
    fun longPressSelectsAndTheLastUnselectedRowEndsSelection() {
        chats.value = listOf(summary(1, "AAAA", "a"), summary(2, "BBBB", "b"))

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))
        assertEquals(setOf(ChatId(1), ChatId(2)), model().selection?.ids)

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))
        assertNull(model().selection)
    }

    @Test
    fun savedMessagesAndAnArchivedChatAreNeverSelected() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "note", lastActivity = now)
        chats.value = listOf(summary(1, "AAAA", "a", archived = true))

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(99)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))

        assertNull(model().selection)
    }

    @Test
    fun theSelectionBarPinsAllUnlessAllArePinnedThenUnpinsAllAndEndsSelection() {
        chats.value = listOf(summary(1, "AAAA", "a", pinned = true), summary(2, "BBBB", "b"))

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))
        store.accept(ChatsStore.Intent.ActOnSelection(ChatsComponent.ChatAction.Pin))
        assertNull(model().selection)

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))
        store.accept(ChatsStore.Intent.ActOnSelection(ChatsComponent.ChatAction.Pin))

        assertEquals(listOf("pin true [1, 2]", "pin false [1, 2]"), calls)
    }

    @Test
    fun theSelectionBarMutesAndArchivesEverySelectedChat() {
        chats.value = listOf(summary(1, "AAAA", "a", muted = true), summary(2, "BBBB", "b"), summary(3, "CCCC", "c"))

        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))
        store.accept(ChatsStore.Intent.ActOnSelection(ChatsComponent.ChatAction.Mute))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(3)))
        store.accept(ChatsStore.Intent.ActOnSelection(ChatsComponent.ChatAction.Archive))

        assertEquals(listOf("mute true [1, 2]", "archive true [1, 3]"), calls)
        assertEquals(listOf("BBBB"), rows().map { it.name })
    }

    @Test
    fun aSelectedChatThatLeavesTheListIsUnselected() {
        chats.value = listOf(summary(1, "AAAA", "a"), summary(2, "BBBB", "b"))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(2)))

        chats.value = listOf(summary(1, "AAAA", "a", archived = true), summary(2, "BBBB", "b"))

        assertEquals(setOf(ChatId(2)), model().selection?.ids)
    }

    @Test
    fun clearingTheSelectionChangesNoChat() {
        chats.value = listOf(summary(1, "AAAA", "a"))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))

        store.accept(ChatsStore.Intent.ClearSelection)

        assertNull(model().selection)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun aChangeThePhoneCannotStoreSaysNotSavedAndTheRowStaysAsItIs() {
        full = true
        chats.value = listOf(summary(1, "AAAA", "a"))
        val before = rows()
        val labels = labelsOf(store)

        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Pin))
        store.accept(ChatsStore.Intent.Act(ChatId(1), ChatsComponent.ChatAction.Mute))
        store.accept(ChatsStore.Intent.ToggleSelected(ChatId(1)))
        store.accept(ChatsStore.Intent.ActOnSelection(ChatsComponent.ChatAction.Archive))
        store.accept(ChatsStore.Intent.OpenLiveArea)

        assertEquals(List<ChatsStore.Label>(4) { ChatsStore.Label.NotSaved }, labels)
        assertEquals(before, rows())
    }

    /** The first look at the summary makes the chat. */
    @Test
    fun withNoRoomForTheSavedChatTheOtherRowsAreThere() {
        val broken = object : SavedMessagesRepository by saved {
            override val summary: Flow<SavedSummary> = flow { throw NotStoredException(IllegalStateException()) }
        }
        store = ChatsStoreFactory(DefaultStoreFactory(), repository, bluetooth, live, broken, drafts).create()
        val labels = labelsOf(store)
        chats.value = listOf(summary(1, "AAAA", "a"))

        assertEquals(listOf("AAAA"), rows().map { it.name })
        assertEquals(emptyList(), labels, "nobody asked for it")
    }

    @Test
    fun anArchivedChatThePhoneCannotUnarchiveOrMuteStaysAsItIs() {
        full = true
        chats.value = listOf(summary(1, "AAAA", "a", archived = true))
        val archive = ArchiveStoreFactory(DefaultStoreFactory(), repository, drafts).create()
        val labels = mutableListOf<ArchiveStore.Label>()
        archive.labels.onEach { labels += it }.launchIn(TestScope(UnconfinedTestDispatcher()))

        archive.accept(ArchiveStore.Intent.Act(ChatId(1), ArchiveComponent.Action.Unarchive))
        archive.accept(ArchiveStore.Intent.Act(ChatId(1), ArchiveComponent.Action.Mute))

        assertEquals(List<ArchiveStore.Label>(2) { ArchiveStore.Label.NotSaved }, labels)
        assertEquals(chats.value, archive.state.chats)
    }

    private fun labelsOf(store: ChatsStore): List<ChatsStore.Label> {
        val labels = mutableListOf<ChatsStore.Label>()
        store.labels.onEach { labels += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        return labels
    }

    @Test
    fun aPeerThatTypesShowsInTheRowAlsoWhenMutedOrArchived() {
        chats.value = listOf(
            summary(1, "AAAA", "a", muted = true),
            summary(2, "BBBB", "b", archived = true),
            summary(3, "CCCC", "c"),
            summary(4, "DDDD", "d", nearby = false),
        )
        val archive = ArchiveStoreFactory(DefaultStoreFactory(), repository, drafts).create()
        assertEquals(emptyList(), typingRows())

        typing.value = setOf(ChatId(1), ChatId(2), ChatId(4))
        assertEquals(listOf(1L), typingRows())
        assertEquals(setOf(ChatId(2)), archive.state.typing)
        assertEquals(listOf(true), archive.state.toModel(TimeZone.UTC, now).rows.map { it.typing })
        store.accept(ChatsStore.Intent.Search("BBBB"))
        assertEquals(listOf(2L), typingRows(), "a search finds the archived chat")
        store.accept(ChatsStore.Intent.Search(""))
        assertEquals(setOf(ChatId(1), ChatId(2), ChatId(3)), headersRead, "a peer out of range cannot type")

        typing.value = setOf(ChatId(3))
        assertEquals(listOf(3L), typingRows())
        chats.value = chats.value.map { it.copy(nearby = false) }
        assertEquals(emptyList(), typingRows(), "gone out of range while typing")
    }

    private fun typingRows(): List<Long> = store.state.toModel(TimeZone.UTC, now).rows.filter { it.typing }.map { it.id.value }

    /** The order and the times are those of the messages: a draft moves nothing. */
    @Test
    fun aDraftShowsInTheRowAndMovesNothing() {
        savedSummary.value = SavedSummary(ChatId(99), lastText = "note", lastVoice = null, lastActivity = now - 1.minutes)
        chats.value = listOf(
            summary(1, "AAAA", "a", at = now - 3.minutes),
            summary(2, "BBBB", "b", at = now - 2.minutes),
            summary(3, "CCCC", "c", unread = 2),
            summary(4, "DDDD", "d", archived = true),
        )
        val archive = ArchiveStoreFactory(DefaultStoreFactory(), repository, drafts).create()
        val before = rows()

        drafts.drafts.value = listOf(1L, 3L, 4L, 99L).associate { ChatId(it) to ChatDraft(" to $it \n\n and more", null, now) } +
            (ChatId(2) to ChatDraft("", MessageKey("k"), now))

        val shown = mapOf(ChatId(99) to "to 99 and more", ChatId(1) to "to 1 and more")
        assertEquals(before.map { it.copy(draft = shown[it.id]) }, rows(), "not over unread messages, nor for a reply without a text")
        assertEquals(listOf<String?>("to 4 and more"), archive.state.toModel(TimeZone.UTC, now).rows.map { it.draft })

        chats.value = chats.value.map { it.copy(unread = 0) }
        assertEquals("to 3 and more", rows().first { it.id == ChatId(3) }.draft, "read")
        drafts.drafts.value = emptyMap()
        assertEquals(before.map { it.copy(unread = 0) }, rows())
    }

    @Test
    fun aRowThatASearchFoundShowsTheMessage() {
        chats.value = listOf(summary(1, "AAAA", "meet at noon"))
        drafts.drafts.value = mapOf(ChatId(1) to ChatDraft("late", null, now))
        store.accept(ChatsStore.Intent.Search("noon"))
        assertNull(rows().single().draft)

        store.accept(ChatsStore.Intent.Search(""))
        assertEquals("late", rows().single().draft)
    }
}

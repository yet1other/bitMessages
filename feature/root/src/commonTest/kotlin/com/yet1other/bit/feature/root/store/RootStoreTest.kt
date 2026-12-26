package com.yet1other.bit.feature.root.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class RootStoreTest {

    private val identity = FakeIdentity()
    private val settings = FakeSettings()
    private val appearance = FakeAppearance()
    private val chats = FakeChats()
    private val wipe = FakeWipe()

    private val ready =
        IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))

    private lateinit var collecting: CoroutineScope

    private fun store(): RootStore =
        RootStoreFactory(DefaultStoreFactory(), identity, settings, appearance, chats, wipe).create()

    private fun labelsOf(store: RootStore): List<RootStore.Label> {
        val labels = mutableListOf<RootStore.Label>()
        collecting.launch { store.labels.collect { labels += it } }
        return labels
    }

    private fun answer(chat: Long, canOpen: Boolean) = RootStore.StartChat(ChatId(chat), canOpen)

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        collecting = CoroutineScope(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        collecting.cancel()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun theStateFollowsTheIdentityTheWipeAndTheSettings() {
        val store = store()
        assertEquals(RootStore.State(wipe = WipeState.Idle), store.state)

        identity.state.value = ready
        wipe.state.value = WipeState.Erasing(WipeStep.Keys)
        settings.theme.value = ThemeMode.Dark
        appearance.appearance.value = Appearance(pureBlack = true)

        val expected = RootStore.State(
            identity = ready,
            wipe = WipeState.Erasing(WipeStep.Keys),
            theme = ThemeMode.Dark,
            appearance = Appearance(pureBlack = true),
        )
        assertEquals(expected, store.state)
    }

    @Test
    fun theFirstStateKnowsTheIdentityAndAFailedWipe() {
        identity.state.value = ready
        wipe.state.value = WipeState.Failed(WipeStep.Database)

        val state = store().state

        assertEquals<IdentityState>(ready, state.identity)
        assertEquals<WipeState>(WipeState.Failed(WipeStep.Database), state.wipe)
    }

    @Test
    fun aStartChatIsReadOnlyOnceTheIdentityIsReady() {
        val store = store()
        store.accept(RootStore.Intent.CheckStartChat(ChatId(1)))
        identity.state.value = IdentityState.Locked
        assertNull(store.state.startChat)
        assertEquals(emptyList(), chats.read)

        identity.state.value = ready

        assertEquals(answer(1, canOpen = true), store.state.startChat)
        assertEquals(listOf(ChatId(1)), chats.read)
    }

    @Test
    fun aStartChatThatIsGoneCannotBeOpened() {
        identity.state.value = ready
        val store = store()

        store.accept(RootStore.Intent.CheckStartChat(ChatId(7)))

        assertEquals(answer(7, canOpen = false), store.state.startChat)
    }

    @Test
    fun aStartChatReadAfterAWipeStartedCannotBeOpened() {
        identity.state.value = ready
        chats.answer = CompletableDeferred()
        val store = store()
        store.accept(RootStore.Intent.CheckStartChat(ChatId(1)))

        wipe.state.value = WipeState.Erasing(WipeStep.Keys)
        chats.answer.complete(Unit)

        assertEquals(answer(1, canOpen = false), store.state.startChat)
    }

    @Test
    fun aNewerStartChatReplacesTheOlder() {
        identity.state.value = ready
        val store = store()
        store.accept(RootStore.Intent.CheckStartChat(ChatId(1)))

        chats.answer = CompletableDeferred()
        store.accept(RootStore.Intent.CheckStartChat(ChatId(7)))
        assertNull(store.state.startChat, "the answer for chat 1 says nothing about chat 7")
        store.accept(RootStore.Intent.CheckStartChat(ChatId(2)))
        chats.answer.complete(Unit)

        assertEquals(answer(2, canOpen = true), store.state.startChat)
    }

    @Test
    fun aChatAskedForInARunningAppIsALabel() {
        identity.state.value = ready
        val store = store()
        val labels = labelsOf(store)

        store.accept(RootStore.Intent.OpenChat(ChatId(1)))
        store.accept(RootStore.Intent.OpenChat(ChatId(7)))

        assertEquals(listOf<RootStore.Label>(RootStore.Label.OpenChat(ChatId(1))), labels, "chat 7 is gone")
        assertNull(store.state.startChat)
    }

    @Test
    fun aNewerChatReplacesOneStillBeingRead() {
        identity.state.value = ready
        chats.answer = CompletableDeferred()
        val store = store()
        val labels = labelsOf(store)

        store.accept(RootStore.Intent.OpenChat(ChatId(1)))
        store.accept(RootStore.Intent.OpenChat(ChatId(2)))
        chats.answer.complete(Unit)

        assertEquals(listOf<RootStore.Label>(RootStore.Label.OpenChat(ChatId(2))), labels)
    }

    @Test
    fun aStartedWipeStopsAChatStillBeingRead() {
        identity.state.value = ready
        chats.answer = CompletableDeferred()
        val store = store()
        val labels = labelsOf(store)

        store.accept(RootStore.Intent.OpenChat(ChatId(1)))
        wipe.state.value = WipeState.Erasing(WipeStep.Keys)
        chats.answer.complete(Unit)

        assertEquals(emptyList(), labels)
    }

    @Test
    fun aChatThatNeedsAWriteThePhoneCannotStoreIsNotOpened() {
        identity.state.value = ready
        chats.full = true
        val store = store()
        val labels = labelsOf(store)

        store.accept(RootStore.Intent.CheckStartChat(ChatId(1)))
        store.accept(RootStore.Intent.OpenChat(ChatId(1)))

        assertEquals(answer(1, canOpen = false), store.state.startChat)
        assertEquals(emptyList(), labels)
    }

    private class FakeIdentity : IdentityRepository {
        override val state = MutableStateFlow<IdentityState>(IdentityState.Loading)
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String, avatar: Avatar?) = true
        override suspend fun rename(nickname: String) = true
        override suspend fun setAvatar(avatar: Avatar) = true
    }

    private class FakeWipe : WipeService {
        override val state = MutableStateFlow<WipeState>(WipeState.Idle)
        override fun holdStarted() = Unit
        override fun holdReleased() = Unit
        override fun countdownStarted() = Unit
        override fun countdownCancelled() = Unit
    }

    private class FakeSettings : SettingsRepository {
        override val theme = MutableStateFlow(ThemeMode.System)
        override suspend fun setTheme(mode: ThemeMode) = Unit
        override val readReceipts = MutableStateFlow(true)
        override suspend fun setReadReceipts(on: Boolean) = Unit
        override val typingIndicator = MutableStateFlow(true)
        override suspend fun setTypingIndicator(on: Boolean) = Unit
        override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
        override suspend fun setLiveHistory(history: LiveHistory) = Unit
        override val meshOn = MutableStateFlow(true)
        override suspend fun setMeshOn(on: Boolean) = Unit
        override val backgroundMesh = MutableStateFlow(true)
        override suspend fun setBackgroundMesh(on: Boolean) {
            backgroundMesh.value = on
        }
        override val about = AboutInfo("1.0", 1)
    }

    private class FakeAppearance : AppearanceRepository {
        override val appearance = MutableStateFlow(Appearance())
        override suspend fun setPalette(palette: ColorPalette) = Unit
        override suspend fun setWallpaperColors(on: Boolean) = Unit
        override suspend fun setPureBlack(on: Boolean) = Unit
        override suspend fun setMessageTextSize(size: MessageTextSize) = Unit
        override suspend fun setChatBackground(background: ChatBackground) = Unit
    }

    /** Chats 1 and 2 exist. A test may hold the answer back with [answer]. */
    private class FakeChats : ChatRepository {
        var answer = CompletableDeferred(Unit)
        val read = mutableListOf<ChatId>()

        /** No room left on the phone. */
        var full = false

        override fun chat(id: ChatId): Flow<ChatHeader?> = flow {
            read += id
            answer.await()
            if (full) throw NotStoredException(IllegalStateException())
            emit(if (id.value in 1L..2L) ChatHeader(id, ChatKind.Private("3F2A"), nearby = false) else null)
        }
        override fun chats(): Flow<List<ChatSummary>> = flowOf(emptyList())
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?): SendResult = SendResult.NoSuchChat
        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>): SetReactionsResult =
            SetReactionsResult.NoSuchMessage
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DeleteMessagesResult =
            DeleteMessagesResult.Committed(0)
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = Unit
    }
}

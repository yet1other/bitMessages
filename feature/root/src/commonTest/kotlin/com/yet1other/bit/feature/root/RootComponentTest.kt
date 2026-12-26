package com.yet1other.bit.feature.root

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.statekeeper.SerializableContainer
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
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
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.onboarding.PreviewOnboardingComponent
import com.yet1other.bit.feature.root.link.AppLink
import com.yet1other.bit.feature.root.store.RootStoreFactory
import com.yet1other.bit.feature.tab.main.tab.TabComponent
import com.yet1other.bit.feature.tab.outbox.PreviewOutboxComponent
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import com.yet1other.bit.feature.wipe.PreviewWipeComponent
import com.yet1other.bit.feature.wipe.WipeComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class RootComponentTest {

    private val identityState = MutableStateFlow<IdentityState>(IdentityState.Loading)
    private val themeFlow = MutableStateFlow(ThemeMode.System)

    private val identity = object : IdentityRepository {
        override val state = identityState
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String, avatar: Avatar?) = true
        override suspend fun rename(nickname: String) = true
        override suspend fun setAvatar(avatar: Avatar) = true
    }

    private val settings = object : SettingsRepository {
        override val theme: Flow<ThemeMode> = themeFlow
        override suspend fun setTheme(mode: ThemeMode) {
            themeFlow.value = mode
        }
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
        override val backgroundMesh = MutableStateFlow(true)
        override suspend fun setBackgroundMesh(on: Boolean) {
            backgroundMesh.value = on
        }
        override val about = AboutInfo("1.0", 1)
    }

    private val appearanceFlow = MutableStateFlow(Appearance())
    private val appearance = object : AppearanceRepository {
        override val appearance: Flow<Appearance> = appearanceFlow
        override suspend fun setPalette(palette: ColorPalette) = appearanceFlow.update { it.copy(palette = palette) }
        override suspend fun setWallpaperColors(on: Boolean) = appearanceFlow.update { it.copy(wallpaperColors = on) }
        override suspend fun setPureBlack(on: Boolean) = appearanceFlow.update { it.copy(pureBlack = on) }
        override suspend fun setMessageTextSize(size: MessageTextSize) =
            appearanceFlow.update { it.copy(messageTextSize = size) }
        override suspend fun setChatBackground(background: ChatBackground) =
            appearanceFlow.update { it.copy(chatBackground = background) }
    }

    private var tabsCreated = 0
    private var tabOutput: ((TabComponent.Output) -> Unit)? = null
    private var wipeOutput: ((WipeComponent.Output) -> Unit)? = null

    private val wipeState = MutableStateFlow<WipeState>(WipeState.Idle)
    private val wipe = object : WipeService {
        override val state = wipeState
        override fun holdStarted() = Unit
        override fun holdReleased() = Unit
        override fun countdownStarted() = Unit
        override fun countdownCancelled() = Unit
    }

    /** Chats 1 and 2 exist. A test may hold the answer back with [chatRead]. */
    private var chatRead = CompletableDeferred(Unit)
    private val chats = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = flowOf(emptyList())
        override fun chat(id: ChatId): Flow<ChatHeader?> = flow {
            chatRead.await()
            emit(if (id.value in 1L..2L) ChatHeader(id, ChatKind.Private("3F2A"), nearby = false) else null)
        }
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

    /** Opened by a call to the tabs, and what each tabs component was made with. */
    private val opened = mutableListOf<ChatId>()
    private val startChats = mutableListOf<ChatId?>()
    private var keeper = StateKeeperDispatcher()
    private val lifecycle = LifecycleRegistry().apply { resume() }

    private val ready =
        IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))

    private fun link(chat: Long) = AppLink.Chat(ChatId(chat))

    private fun root(startLink: AppLink? = null, saved: SerializableContainer? = null): RootComponent {
        keeper = StateKeeperDispatcher(saved)
        return factory()(DefaultComponentContext(lifecycle, keeper), startLink)
    }

    /** What the last root saves, through its text as on iOS. */
    private fun saved(): SerializableContainer {
        val text = Json.encodeToString(SerializableContainer.serializer(), keeper.save())
        return Json.decodeFromString(SerializableContainer.serializer(), text)
    }

    private fun factory() = DefaultRootComponentFactory(
        factories = RootFactories(
            onboarding = { PreviewOnboardingComponent() },
            tab = { _, chat, onOutput -> tabsCreated++; startChats += chat; tabOutput = onOutput; FakeTabComponent(opened) },
            wipe = { _, onOutput -> wipeOutput = onOutput; PreviewWipeComponent() },
        ),
        storeFactory = RootStoreFactory(DefaultStoreFactory(), identity, settings, appearance, chats, wipe),
    )

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun emergencyWipeFromSettingsOpensC11OverTheTabsAndCloseDismissesIt() {
        val root = root()
        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))
        assertNull(root.wipeSlot.value.child)

        tabOutput!!(TabComponent.Output.EmergencyWipe)
        assertNotNull(root.wipeSlot.value.child)
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)

        wipeOutput!!(WipeComponent.Output.Close)
        assertNull(root.wipeSlot.value.child)
    }

    @Test
    fun theShortcutOpensC11AndAWipeClosesIt() {
        val root = root()
        root.openWipe()
        root.openWipe()
        assertNotNull(root.wipeSlot.value.child)

        wipeOutput!!(WipeComponent.Output.Wiped)
        assertNull(root.wipeSlot.value.child)
    }

    @Test
    fun aWipeTheLastLaunchCouldNotFinishOpensC11AtStart() {
        wipeState.value = WipeState.Failed(WipeStep.Database)
        assertNotNull(root().wipeSlot.value.child)
    }

    /** ADR-039, amendment of 2026-12-22: the countdown of the title runs without C11, its wipe does not. */
    @Test
    fun aCountdownOpensC11AtZeroAndNotBefore() {
        identityState.value = ready
        val root = root()

        wipeState.value = WipeState.CountingDown(1)
        assertNull(root.wipeSlot.value.child)

        wipeState.value = WipeState.Erasing(WipeStep.Marker)
        assertNotNull(root.wipeSlot.value.child)

        wipeOutput!!(WipeComponent.Output.Wiped)
        wipeState.value = WipeState.Idle
        assertNull(root.wipeSlot.value.child)
    }

    @Test
    fun aWipeOfTheCountdownThatFailsAtOnceStillShowsC11() {
        identityState.value = ready
        val root = root()

        wipeState.value = WipeState.CountingDown(1)
        wipeState.value = WipeState.Failed(WipeStep.Marker)

        assertNotNull(root.wipeSlot.value.child)
    }

    @Test
    fun onboardingUntilTheIdentityIsReadyThenTheTabs() {
        val root = root()
        assertEquals(RootComponent.Child.Waiting(blocked = false), root.stack.value.active.instance)

        identityState.value = IdentityState.NeedsOnboarding
        assertIs<RootComponent.Child.Onboarding>(root.stack.value.active.instance)

        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)
        assertEquals(1, root.stack.value.items.size, "no way back into onboarding")
    }

    @Test
    fun aLockedPhoneWaits() {
        val root = root()
        identityState.value = IdentityState.Locked
        assertEquals(RootComponent.Child.Waiting(blocked = true), root.stack.value.active.instance)
    }

    /** Unlocking does not help there, so it is told apart, also after the process ended. */
    @Test
    fun keysThatFailedAreNotALockedPhone() {
        val root = root()
        identityState.value = IdentityState.Failed
        assertEquals(RootComponent.Child.Waiting(blocked = true, failed = true), root.stack.value.active.instance)
        assertEquals(RootComponent.Child.Waiting(blocked = true, failed = true), root(saved = saved()).stack.value.active.instance)

        identityState.value = IdentityState.Locked
        assertEquals(RootComponent.Child.Waiting(blocked = true), root.stack.value.active.instance)
    }

    @Test
    fun aReadyIdentityKeepsTheTabs() {
        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))
        val root = root()
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)

        identityState.value = IdentityState.Ready(MyIdentity("Sam", IdentityKeysView("3F2A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)
        assertEquals(1, tabsCreated, "a rename does not rebuild the tabs")
    }

    @Test
    fun theThemeFollowsTheSetting() {
        val root = root()
        themeFlow.value = ThemeMode.Dark
        assertEquals(ThemeMode.Dark, root.theme.value)
    }

    @Test
    fun theAppearanceFollowsTheSettings() {
        val root = root()
        assertEquals(Appearance(), root.appearance.value)

        val chosen = Appearance(ColorPalette.Pink, pureBlack = true, chatBackground = ChatBackground.Aurora)
        appearanceFlow.value = chosen
        assertEquals(chosen, root.appearance.value)
    }

    @Test
    fun aLinkOpensItsChatInTheTabs() {
        identityState.value = ready
        val root = root()

        root.openLink(link(1))
        root.openLink(link(2))

        assertEquals(listOf(ChatId(1), ChatId(2)), opened)
    }

    @Test
    fun aStartLinkIsWhatTheTabsAreMadeOnOnceTheIdentityIsReady() {
        val root = root(startLink = link(1))
        assertEquals(RootComponent.Child.Waiting(blocked = false), root.stack.value.active.instance)

        identityState.value = ready
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)
        assertEquals(listOf<ChatId?>(ChatId(1)), startChats)

        identityState.value = ready.copy(identity = ready.identity.copy(nickname = "Sam"))
        assertEquals(1, startChats.size, "a rename opens nothing again")
        assertEquals(emptyList(), opened, "the factory got it, nothing is opened by a call")
    }

    @Test
    fun aStartLinkWithTheIdentityAlreadyReadyIsWhatTheTabsAreMadeOn() {
        identityState.value = ready
        root(startLink = link(1))

        assertEquals(listOf<ChatId?>(ChatId(1)), startChats)
    }

    @Test
    fun withoutALinkTheTabsStartOnTheList() {
        identityState.value = ready
        root()

        assertEquals(listOf<ChatId?>(null), startChats)
    }

    @Test
    fun aNewerLinkTakesThePlaceOfTheStartLinkUntilTheTabsAreMade() {
        val root = root(startLink = link(1))
        root.openLink(link(2))
        identityState.value = ready

        assertEquals(listOf<ChatId?>(ChatId(2)), startChats)
        assertEquals(emptyList(), opened)
    }

    @Test
    fun aNewerLinkTakesThePlaceOfTheStartLinkWhileItsChatIsRead() {
        chatRead = CompletableDeferred()
        identityState.value = ready
        val root = root(startLink = link(7))
        assertEquals(emptyList(), startChats, "the chat is read first")
        root.openLink(link(2))

        chatRead.complete(Unit)

        assertEquals(listOf<ChatId?>(ChatId(2)), startChats)
    }

    @Test
    fun aStartLinkWaitsWhileThePhoneIsLocked() {
        val root = root(startLink = link(1))
        identityState.value = IdentityState.Locked
        assertEquals(RootComponent.Child.Waiting(blocked = true), root.stack.value.active.instance)

        identityState.value = ready
        assertEquals(listOf<ChatId?>(ChatId(1)), startChats)
    }

    @Test
    fun onboardingDropsALink() {
        val root = root(startLink = link(1))
        identityState.value = IdentityState.NeedsOnboarding
        root.openLink(link(2))
        identityState.value = ready

        assertEquals(listOf<ChatId?>(null), startChats)
        assertEquals(emptyList(), opened)
    }

    @Test
    fun aStartLinkToAChatThatIsGoneOrIntoAWipeStartsOnTheList() {
        identityState.value = ready
        root(startLink = link(7))
        chatRead = CompletableDeferred()
        root(startLink = link(1))
        wipeState.value = WipeState.Erasing(WipeStep.Keys)
        chatRead.complete(Unit)

        assertEquals(listOf<ChatId?>(null, null), startChats)
    }

    /** The process ended while the phone was locked, before the chat could open. */
    @Test
    fun aLinkStillWaitingComesBackWithTheSavedState() {
        root(startLink = link(1))
        identityState.value = IdentityState.Locked

        root(saved = saved())
        identityState.value = ready

        assertEquals(ChatId(1), startChats.last())
    }

    /** The tabs restore their own screens; the chat they once started on is not opened by the root again. */
    @Test
    fun restoredTabsTakeALinkAsARunningAppDoes() {
        identityState.value = ready
        root(startLink = link(1))

        val restored = root(saved = saved())
        assertIs<RootComponent.Child.Tab>(restored.stack.value.active.instance)
        assertEquals(emptyList(), opened)

        restored.openLink(link(2))
        assertEquals(listOf(ChatId(2)), opened)
    }

    @Test
    fun aLinkToAChatThatIsGoneOpensNothing() {
        identityState.value = ready
        root().openLink(link(7))
        assertEquals(emptyList(), opened)
    }

    @Test
    fun aNewerLinkReplacesOneStillBeingRead() {
        identityState.value = ready
        chatRead = CompletableDeferred()
        val root = root()
        root.openLink(link(1))
        root.openLink(link(2))

        chatRead.complete(Unit)

        assertEquals(listOf(ChatId(2)), opened)
    }

    @Test
    fun aLinkUnderC11OpensItsChatAndLeavesC11OnTop() {
        identityState.value = ready
        val root = root()
        root.openWipe()

        root.openLink(link(1))

        assertEquals(listOf(ChatId(1)), opened)
        assertNotNull(root.wipeSlot.value.child)
    }

    @Test
    fun aStartedWipeStopsLinks() {
        identityState.value = ready
        val root = root()
        chatRead = CompletableDeferred()
        root.openLink(link(1))
        wipeState.value = WipeState.Erasing(WipeStep.Keys)
        chatRead.complete(Unit)
        assertEquals(emptyList(), opened, "asked for before the wipe, read after its start")

        root.openLink(link(2))
        assertEquals(emptyList(), opened)
    }

    @Test
    fun aDestroyedRootOpensNothing() {
        identityState.value = ready
        chatRead = CompletableDeferred()
        root().openLink(link(1))
        lifecycle.destroy()

        chatRead.complete(Unit)

        assertEquals(emptyList(), opened)
    }

    private class FakeTabComponent(private val opened: MutableList<ChatId>) : TabComponent {
        override val childStack = MutableValue(
            ChildStack(configuration = Unit, instance = TabComponent.MainChild.OutboxChild(PreviewOutboxComponent())),
        )
        override val barSearch = MutableValue(TabComponent.BarSearch(null))
        override fun openChats() = Unit
        override fun openPeople() = Unit
        override fun openOutbox() = Unit
        override fun openSettings() = Unit
        override fun openChat(id: ChatId) {
            opened += id
        }
        override fun setPanelsMode(mode: ChildPanelsMode) = Unit
        override val model = MutableValue(TabComponent.Model(outboxFailed = 0))
    }
}

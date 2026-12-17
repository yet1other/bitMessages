package com.yet1other.bit.feature.root

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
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
import com.yet1other.bit.feature.tab.main.tab.TabComponent
import com.yet1other.bit.feature.tab.outbox.PreviewOutboxComponent
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import com.yet1other.bit.feature.wipe.PreviewWipeComponent
import com.yet1other.bit.feature.wipe.WipeComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
        override suspend fun finish(nickname: String) = true
        override suspend fun rename(nickname: String) = true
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
    }

    private fun root() = DefaultRootComponentFactory(
        factories = RootFactories(
            onboarding = { PreviewOnboardingComponent() },
            tab = { _, onOutput -> tabsCreated++; tabOutput = onOutput; FakeTabComponent() },
            wipe = { _, onOutput -> wipeOutput = onOutput; PreviewWipeComponent() },
        ),
        identity = identity,
        settings = settings,
        appearance = appearance,
        wipe = wipe,
    )(DefaultComponentContext(LifecycleRegistry()))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun emergencyWipeFromSettingsOpensC11OverTheTabsAndCloseDismissesIt() {
        val root = root()
        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr")))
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

    @Test
    fun onboardingUntilTheIdentityIsReadyThenTheTabs() {
        val root = root()
        assertEquals(RootComponent.Child.Waiting(blocked = false), root.stack.value.active.instance)

        identityState.value = IdentityState.NeedsOnboarding
        assertIs<RootComponent.Child.Onboarding>(root.stack.value.active.instance)

        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr")))
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)
        assertEquals(1, root.stack.value.items.size, "no way back into onboarding")
    }

    @Test
    fun aLockedPhoneWaits() {
        val root = root()
        identityState.value = IdentityState.Locked
        assertEquals(RootComponent.Child.Waiting(blocked = true), root.stack.value.active.instance)
    }

    @Test
    fun aReadyIdentityKeepsTheTabs() {
        identityState.value = IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr")))
        val root = root()
        assertIs<RootComponent.Child.Tab>(root.stack.value.active.instance)

        identityState.value = IdentityState.Ready(MyIdentity("Sam", IdentityKeysView("3F2A", 4, "qr")))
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

    private class FakeTabComponent : TabComponent {
        override val childStack = MutableValue(
            ChildStack(configuration = Unit, instance = TabComponent.MainChild.OutboxChild(PreviewOutboxComponent())),
        )
        override val barSearch = MutableValue(TabComponent.BarSearch(null))
        override fun openChats() = Unit
        override fun openPeople() = Unit
        override fun openOutbox() = Unit
        override fun openSettings() = Unit
        override fun openChat(id: ChatId) = Unit
        override fun setPanelsMode(mode: ChildPanelsMode) = Unit
        override val model = MutableValue(TabComponent.Model(outboxFailed = 0))
    }
}

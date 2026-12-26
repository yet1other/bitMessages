package com.yet1other.bit.feature.tab.settings.list

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.avatar.AvatarPickerComponent
import com.yet1other.bit.feature.avatar.PreviewAvatarPickerComponent
import com.yet1other.bit.feature.tab.settings.FakeBlocks
import com.yet1other.bit.feature.tab.settings.FakeNotificationAccess
import com.yet1other.bit.feature.tab.settings.FakeNotificationSettings
import com.yet1other.bit.feature.tab.settings.FakeVerified
import com.yet1other.bit.feature.tab.settings.dialog.nickname.EditNicknameComponent
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent
import com.yet1other.bit.feature.tab.settings.list.store.SettingsStoreFactory
import com.yet1other.bit.feature.tab.settings.page.network.BackgroundWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The avatar picker over Settings: opened from the card, in the component's sheet slot. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsAvatarTest {

    private val fromKey = Avatar.Shape(index = 3, color = 9)
    private val identity = FakeIdentity(MyIdentity("Ruslan", IdentityKeysView("3F2A", 4, "qr", fromKey), Avatar.Letter(2)))
    private val back = BackDispatcher()

    /** What the picker was opened with, and its output. */
    private var start: AvatarPickerComponent.Start? = null
    private var pickerOutput: (AvatarPickerComponent.Output) -> Unit = {}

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
    fun thePickerStartsOnTheAvatarOfTheCard() {
        val settings = settings()
        assertNull(settings.sheetSlot.value.child)

        settings.onAvatarClicked()

        assertNotNull(settings.sheetSlot.value.child)
        assertEquals(AvatarPickerComponent.Start("Ruslan", Avatar.Letter(2), default = fromKey), start)
    }

    @Test
    fun theChosenAvatarIsStoredAndTheCardShowsIt() {
        val settings = settings()
        settings.onAvatarClicked()

        pickerOutput(AvatarPickerComponent.Output.Chosen(Avatar.Emoji(index = 5, color = 27)))

        assertNull(settings.sheetSlot.value.child)
        assertEquals(listOf<Avatar>(Avatar.Emoji(index = 5, color = 27)), identity.stored)
        assertEquals(Avatar.Emoji(index = 5, color = 27), settings.model.value.avatar)
    }

    @Test
    fun theAvatarInUseIsNotWrittenAgain() {
        val settings = settings()
        settings.onAvatarClicked()

        pickerOutput(AvatarPickerComponent.Output.Chosen(Avatar.Letter(2)))

        assertNull(settings.sheetSlot.value.child)
        assertEquals(emptyList(), identity.stored)
    }

    @Test
    fun closeAndBackChangeNothing() {
        val settings = settings()

        settings.onAvatarClicked()
        pickerOutput(AvatarPickerComponent.Output.Dismissed)
        assertNull(settings.sheetSlot.value.child)

        settings.onAvatarClicked()
        assertTrue(back.back())
        assertNull(settings.sheetSlot.value.child)
        assertEquals(emptyList(), identity.stored)
    }

    @Test
    fun beforeTheIdentityIsReadThereIsNothingToOpen() {
        identity.state.value = IdentityState.Loading
        val settings = settings()

        settings.onAvatarClicked()

        assertNull(settings.model.value.avatar)
        assertNull(settings.sheetSlot.value.child)
    }

    @Test
    fun theOpenPickerComesBackAfterProcessDeath() {
        val before = StateKeeperDispatcher()
        settings(before).onAvatarClicked()
        val opened = start
        start = null

        val after = settings(StateKeeperDispatcher(before.save()))

        assertNotNull(after.sheetSlot.value.child)
        assertEquals(opened, start)
    }

    @Test
    fun anAvatarThePhoneCannotStoreSaysNotSavedAndTheCardKeepsTheOldOne() {
        identity.full = true
        val settings = settings()
        var told = 0
        settings.notSaved.onEach { told++ }.launchIn(TestScope(UnconfinedTestDispatcher()))
        settings.onAvatarClicked()

        pickerOutput(AvatarPickerComponent.Output.Chosen(Avatar.Emoji(index = 5, color = 27)))

        assertEquals(1, told)
        assertNull(settings.sheetSlot.value.child)
        assertEquals(Avatar.Letter(2), settings.model.value.avatar)
    }

    private fun settings(stateKeeper: StateKeeperDispatcher = StateKeeperDispatcher()): SettingsComponent {
        val access = FakeNotificationAccess()
        val factory = DefaultSettingsComponentFactory(
            SettingsStoreFactory(DefaultStoreFactory(), identity, Preferences, FakeNotificationSettings(), access, FakeBlocks(), FakeVerified()),
            SettingsChildFactories(
                myQrCode = MyQrCodeComponent.Factory { _, _, _ -> error("No dialog here") },
                editNickname = EditNicknameComponent.Factory { _, _, _ -> error("No dialog here") },
                avatarPicker = AvatarPickerComponent.Factory { _, start, onOutput ->
                    this.start = start
                    pickerOutput = onOutput
                    PreviewAvatarPickerComponent()
                },
            ),
            Preferences,
            access,
            BackgroundWork(chosenByUser = true),
        )
        val context: ComponentContext = DefaultComponentContext(
            lifecycle = LifecycleRegistry().apply { resume() },
            stateKeeper = stateKeeper,
            backHandler = back,
        )
        return factory(context) {}
    }

    private class FakeIdentity(me: MyIdentity) : IdentityRepository {
        override val state = MutableStateFlow<IdentityState>(IdentityState.Ready(me))
        val stored = mutableListOf<Avatar>()

        /** No room left on the phone. */
        var full = false
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String, avatar: Avatar?) = true
        override suspend fun rename(nickname: String) = true
        override suspend fun setAvatar(avatar: Avatar): Boolean {
            if (full) throw NotStoredException(IllegalStateException())
            stored += avatar
            val me = (state.value as IdentityState.Ready).identity
            state.value = IdentityState.Ready(me.copy(avatar = avatar))
            return true
        }
    }

    private object Preferences : SettingsRepository {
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
}

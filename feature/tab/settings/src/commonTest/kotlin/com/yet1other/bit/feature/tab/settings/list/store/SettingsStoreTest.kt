package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.device.NotificationPermission
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.tab.settings.FakeBlocks
import com.yet1other.bit.feature.tab.settings.FakeNotificationAccess
import com.yet1other.bit.feature.tab.settings.FakeNotificationSettings
import com.yet1other.bit.feature.tab.settings.FakeVerified
import com.yet1other.bit.feature.tab.settings.list.SettingsComponent
import com.yet1other.bit.feature.tab.settings.list.mapper.toModel
import com.yet1other.bit.feature.tab.settings.list.mapper.toQrModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsStoreTest {

    private val identityState = MutableStateFlow<IdentityState>(
        IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A 9C1E 77B0 D45A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0))),
    )
    private val theme = MutableStateFlow(ThemeMode.System)

    private val identity = object : IdentityRepository {
        override val state = identityState
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String, avatar: Avatar?) = true
        override suspend fun rename(nickname: String) = true
        override suspend fun setAvatar(avatar: Avatar) = true
    }

    private val settings = object : SettingsRepository {
        override val theme = this@SettingsStoreTest.theme
        override suspend fun setTheme(mode: ThemeMode) {
            theme.value = mode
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

    private val notifications = FakeNotificationSettings()
    private val notificationAccess = FakeNotificationAccess()

    private fun store() =
        SettingsStoreFactory(DefaultStoreFactory(), identity, settings, notifications, notificationAccess, FakeBlocks(), FakeVerified(2L to "Sam")).create()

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
    fun showsTheIdentityAndFollowsARename() {
        val store = store()
        val model = store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = false)
        assertEquals("Ruslan", model.nickname)
        assertEquals("R", model.initial)
        assertEquals(Avatar.Shape(0, 0), model.avatar)
        assertEquals("qr", store.state.toQrModel().qrText)
        assertEquals(Avatar.Shape(0, 0), store.state.toQrModel().avatar)

        identityState.value = IdentityState.Ready(MyIdentity("Sam", IdentityKeysView("3F2A 9C1E 77B0 D45A", 4, "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0)))
        assertEquals("Sam", store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = false).nickname)
    }

    @Test
    fun theFingerprintOpensAndCloses() {
        val store = store()
        store.accept(SettingsStore.Intent.ToggleFingerprint)
        assertTrue(store.state.fingerprintOpen)
        store.accept(SettingsStore.Intent.ToggleFingerprint)
        assertEquals(false, store.state.fingerprintOpen)
    }

    @Test
    fun theListHasOnlyTheRowsThatWorkToday() {
        val store = store()
        val model = store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = false)

        assertEquals(
            listOf(
                SettingsComponent.Row.Privacy(readReceipts = true, blocked = 0, verified = 1),
                SettingsComponent.Row.Notifications(
                    messages = true,
                    groups = false,
                    reactions = false,
                    textOnLockScreen = false,
                ),
                SettingsComponent.Row.ChatsAndMedia(
                    groupHistory = null,
                    outboxPeriod = null,
                    liveHistory = LiveHistory.ClearOnLeave,
                ),
                SettingsComponent.Row.Appearance(ThemeMode.System),
                SettingsComponent.Row.About("1.0"),
            ),
            model.rows,
        )
        settings.readReceipts.value = false
        assertEquals(
            SettingsComponent.Row.Privacy(readReceipts = false, blocked = 0, verified = 1),
            store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = false).rows.first(),
        )
        settings.liveHistory.value = LiveHistory.OneDay
        assertEquals(
            SettingsComponent.Row.ChatsAndMedia(
                groupHistory = null,
                outboxPeriod = null,
                liveHistory = LiveHistory.OneDay,
            ),
            store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = false).rows[2],
        )
        assertEquals(true, model.canEmergencyWipe)
        assertEquals(null, model.status)
        assertTrue(model.canShowMyQrCode)
    }

    @Test
    fun theNetworkRowStandsAfterNotificationsWhereTheUserChoosesAndFollowsTheSetting() {
        val store = store()
        fun row() = store.state.toModel(settings.about, controlsLockScreenText = true, choosesBackground = true).rows[2]
        val on = SettingsComponent.Row.Network(bluetoothOn = true, background = true, fastTransfer = null, paired = 0)
        assertEquals<SettingsComponent.Row>(on, row())

        settings.backgroundMesh.value = false

        assertEquals<SettingsComponent.Row>(on.copy(background = false), row())
    }

    @Test
    fun theNotificationsRowSaysOffWithoutThePermissionOrTheSwitch() {
        val store = store()
        fun row(controlsLockScreenText: Boolean = true) =
            store.state.toModel(settings.about, controlsLockScreenText, choosesBackground = false).rows[1] as SettingsComponent.Row.Notifications
        assertTrue(row().messages)

        notificationAccess.permission.value = NotificationPermission.Denied
        assertEquals(false, row().messages)

        notificationAccess.permission.value = NotificationPermission.Granted
        notifications.messages.value = false
        assertEquals(false, row().messages)

        notifications.textOnLockScreen.value = true
        assertEquals(true, row().textOnLockScreen)
        assertEquals(null, row(controlsLockScreenText = false).textOnLockScreen)
    }
}

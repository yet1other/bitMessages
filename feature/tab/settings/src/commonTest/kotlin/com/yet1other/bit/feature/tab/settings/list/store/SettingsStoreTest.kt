package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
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
        IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("3F2A 9C1E 77B0 D45A", 4, "qr"))),
    )
    private val theme = MutableStateFlow(ThemeMode.System)

    private val identity = object : IdentityRepository {
        override val state = identityState
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String) = true
        override suspend fun rename(nickname: String) = true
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
        override val about = AboutInfo("1.0", 1)
    }

    private fun store() = SettingsStoreFactory(DefaultStoreFactory(), identity, settings).create()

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
        val model = store.state.toModel(settings.about)
        assertEquals("Ruslan", model.nickname)
        assertEquals("R", model.initial)
        assertEquals(4, model.colorIndex)
        assertEquals("qr", store.state.toQrModel().qrText)

        identityState.value = IdentityState.Ready(MyIdentity("Sam", IdentityKeysView("3F2A 9C1E 77B0 D45A", 4, "qr")))
        assertEquals("Sam", store.state.toModel(settings.about).nickname)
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
        val model = store.state.toModel(settings.about)

        assertEquals(
            listOf(
                SettingsComponent.Row.Privacy(readReceipts = true, blocked = 0, verified = 0),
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
            SettingsComponent.Row.Privacy(readReceipts = false, blocked = 0, verified = 0),
            store.state.toModel(settings.about).rows.first(),
        )
        settings.liveHistory.value = LiveHistory.OneDay
        assertEquals(
            SettingsComponent.Row.ChatsAndMedia(
                groupHistory = null,
                outboxPeriod = null,
                liveHistory = LiveHistory.OneDay,
            ),
            store.state.toModel(settings.about).rows[1],
        )
        assertEquals(true, model.canEmergencyWipe)
        assertEquals(false, model.canEditPhoto)
        assertEquals(null, model.status)
        assertTrue(model.canShowMyQrCode)
    }
}

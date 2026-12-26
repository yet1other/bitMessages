package com.yet1other.bit.feature.tab.settings.page.privacy.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.tab.settings.FakeBlocks
import com.yet1other.bit.feature.tab.settings.FakeVerified
import com.yet1other.bit.feature.tab.settings.page.privacy.mapper.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PrivacyStoreTest {

    /** No room left on the phone: every write throws. */
    private var full = false

    private val settings = object : SettingsRepository {
        override val theme = MutableStateFlow(ThemeMode.System)
        override suspend fun setTheme(mode: ThemeMode) = Unit
        override val readReceipts = MutableStateFlow(true)
        override suspend fun setReadReceipts(on: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
            readReceipts.value = on
        }
        override val typingIndicator = MutableStateFlow(true)
        override suspend fun setTypingIndicator(on: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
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
        override val about = AboutInfo(version = "1.0", protocolVersion = 1)
    }

    private val saved = object : SavedMessagesRepository {
        override suspend fun chat() = ChatId(1)
        override val summary = emptyFlow<SavedSummary>()
        override suspend fun save(items: List<SavedItem>) = true
        override val eraseOnWipe = MutableStateFlow(true)
        override suspend fun setEraseOnWipe(erase: Boolean) {
            if (full) throw NotStoredException(IllegalStateException())
            eraseOnWipe.value = erase
        }
    }

    private fun store() = PrivacyStoreFactory(DefaultStoreFactory(), settings, saved, FakeBlocks(1L to "Alex"), FakeVerified(2L to "Sam").andBlocked(3L, "Eve")).create()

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
    fun bothSwitchesStartOnAndToggleTheStoredSetting() {
        val store = store()
        assertTrue(store.state.readReceipts)
        assertTrue(store.state.typingIndicator)

        store.accept(PrivacyStore.Intent.ToggleReadReceipts)
        store.accept(PrivacyStore.Intent.ToggleTypingIndicator)

        assertEquals(false, settings.readReceipts.value)
        assertEquals(false, settings.typingIndicator.value)
        assertEquals(PrivacyStore.State(readReceipts = false, typingIndicator = false, blocked = 1, verified = 1), store.state)

        store.accept(PrivacyStore.Intent.ToggleReadReceipts)
        assertEquals(true, settings.readReceipts.value)
    }

    @Test
    fun eraseSavedStartsOnAndTogglesTheStoredSetting() {
        val store = store()
        assertTrue(store.state.eraseSaved)
        assertTrue(store.state.toModel().eraseSaved)

        store.accept(PrivacyStore.Intent.ToggleEraseSaved)

        assertEquals(false, saved.eraseOnWipe.value)
        assertEquals(false, store.state.toModel().eraseSaved)
    }

    @Test
    fun thePageCountsTheBlockedPeersAndShowsNoVerifiedPeersYet() {
        val model = store().state.toModel()

        assertEquals(1, model.blocked)
        assertEquals(1, model.verified)
    }

    @Test
    fun aSwitchThePhoneCannotStoreGoesBackAndSaysNotSaved() {
        full = true
        val store = store()
        val before = store.state
        val labels = mutableListOf<PrivacyStore.Label>()
        store.labels.onEach { labels += it }.launchIn(TestScope(UnconfinedTestDispatcher()))

        store.accept(PrivacyStore.Intent.ToggleReadReceipts)
        store.accept(PrivacyStore.Intent.ToggleTypingIndicator)
        store.accept(PrivacyStore.Intent.ToggleEraseSaved)

        assertEquals(List<PrivacyStore.Label>(3) { PrivacyStore.Label.NotSaved }, labels)
        assertEquals(before, store.state)
    }
}

package com.yet1other.bit.feature.tab.settings.page.chats

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.tab.settings.page.chats.store.ChatsAndMediaStoreFactory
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
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ChatsAndMediaComponentTest {

    /** No room left on the phone: every write throws. */
    private var full = false

    private val settings = object : SettingsRepository {
        override val theme = MutableStateFlow(ThemeMode.System)
        override suspend fun setTheme(mode: ThemeMode) = Unit
        override val readReceipts = MutableStateFlow(true)
        override suspend fun setReadReceipts(on: Boolean) = Unit
        override val typingIndicator = MutableStateFlow(true)
        override suspend fun setTypingIndicator(on: Boolean) = Unit
        override val liveHistory = MutableStateFlow(LiveHistory.ClearOnLeave)
        val written = mutableListOf<LiveHistory>()
        override suspend fun setLiveHistory(history: LiveHistory) {
            if (full) throw NotStoredException(IllegalStateException())
            written += history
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

    private val outputs = mutableListOf<ChatsAndMediaComponent.Output>()

    private fun page(): ChatsAndMediaComponent {
        val lifecycle = LifecycleRegistry().apply { resume() }
        return DefaultChatsAndMediaComponentFactory(ChatsAndMediaStoreFactory(DefaultStoreFactory(), settings))(
            DefaultComponentContext(lifecycle),
        ) { outputs += it }
    }

    private fun ChatsAndMediaComponent.liveDialog() =
        assertIs<ChatsAndMediaComponent.Dialog.LiveHistoryChoice>(dialogSlot.value.child?.instance).component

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
    fun thePageShowsOnlyTheLiveAreaHistory() {
        settings.liveHistory.value = LiveHistory.OneDay
        val model = page().model.value

        assertEquals(LiveHistory.OneDay, model.liveHistory)
        assertNull(model.groupHistory)
        assertNull(model.outboxPeriod)
        assertNull(model.autoDownload)
    }

    @Test
    fun theDialogStartsOnTheStoredChoiceAndOkWritesTheNewOne() {
        val page = page()

        page.onLiveHistoryClicked()
        val dialog = page.liveDialog()
        assertEquals(LiveHistory.entries, dialog.model.value.options)
        assertEquals(LiveHistory.ClearOnLeave, dialog.model.value.selected)

        dialog.onOptionSelected(LiveHistory.OneDay)
        assertEquals(emptyList(), settings.written, "nothing is written before OK")
        dialog.onConfirmClicked()

        assertEquals(listOf(LiveHistory.OneDay), settings.written)
        assertEquals(LiveHistory.OneDay, page.model.value.liveHistory)
        assertNull(page.dialogSlot.value.child)
    }

    @Test
    fun cancelAndDismissWriteNothing() {
        val page = page()

        page.onLiveHistoryClicked()
        page.liveDialog().apply {
            onOptionSelected(LiveHistory.OneDay)
            onCancelClicked()
        }
        assertNull(page.dialogSlot.value.child)

        page.onLiveHistoryClicked()
        page.onDialogDismissed()

        assertNull(page.dialogSlot.value.child)
        assertEquals(emptyList(), settings.written)
        assertEquals(LiveHistory.ClearOnLeave, page.model.value.liveHistory)
    }

    @Test
    fun backLeavesThePage() {
        page().onBackClicked()

        assertEquals(listOf<ChatsAndMediaComponent.Output>(ChatsAndMediaComponent.Output.Back), outputs)
    }

    @Test
    fun aHistoryChoiceThePhoneCannotStoreSaysNotSavedAndThePageShowsTheStoredOne() {
        full = true
        val page = page()
        var told = 0
        page.notSaved.onEach { told++ }.launchIn(TestScope(UnconfinedTestDispatcher()))

        page.onLiveHistoryClicked()
        page.liveDialog().apply {
            onOptionSelected(LiveHistory.OneDay)
            onConfirmClicked()
        }

        assertEquals(1, told)
        assertNull(page.dialogSlot.value.child)
        assertEquals(LiveHistory.ClearOnLeave, page.model.value.liveHistory)
    }
}

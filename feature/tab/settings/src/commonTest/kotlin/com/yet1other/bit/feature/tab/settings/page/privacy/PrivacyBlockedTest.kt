package com.yet1other.bit.feature.tab.settings.page.privacy

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.settings.AboutInfo
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.feature.tab.settings.FakeBlocks
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.DefaultBlockedPeersComponentFactory
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.store.BlockedPeersStoreFactory
import com.yet1other.bit.feature.tab.settings.page.privacy.store.PrivacyStoreFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class PrivacyBlockedTest {
    private val main = UnconfinedTestDispatcher()
    private val blocks = FakeBlocks(ALEX to "Alex", SAM to "Sam")
    private val lifecycle = LifecycleRegistry()

    private val settings = object : SettingsRepository {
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
        override val about = AboutInfo(version = "1.0", protocolVersion = 1)
    }

    private val saved = object : SavedMessagesRepository {
        override suspend fun chat() = ChatId(1)
        override val summary = emptyFlow<SavedSummary>()
        override suspend fun save(items: List<SavedItem>) = true
        override val eraseOnWipe = MutableStateFlow(true)
        override suspend fun setEraseOnWipe(erase: Boolean) = Unit
    }

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(main)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private fun page(): PrivacyComponent {
        lifecycle.resume()
        return DefaultPrivacyComponentFactory(
            PrivacyStoreFactory(DefaultStoreFactory(), settings, saved, blocks),
            DefaultBlockedPeersComponentFactory(BlockedPeersStoreFactory(DefaultStoreFactory(), blocks)),
        )(DefaultComponentContext(lifecycle)) {}
    }

    private fun PrivacyComponent.list() = assertIs<PrivacyComponent.Sheet.Blocked>(sheetSlot.value.child?.instance).component

    @Test
    fun somebodyUnblockedLeavesTheListAndUndoBlocksThemAgain() = runTest(main) {
        val page = page()
        page.onBlockedClicked()
        val list = page.list()
        val notices = mutableListOf<BlockedPeersComponent.Notice>()
        backgroundScope.launch { list.notices.collect { notices += it } }
        assertEquals(listOf(PeerName("Alex", "371C"), PeerName("Sam", "7C41")), list.model.value.peers?.map { it.name })
        assertEquals("2026-12-25", list.model.value.peers?.first()?.since.toString())

        list.onUnblockClicked(PeerId(SAM shl 48))
        list.onUnblockClicked(PeerId(SAM shl 48))
        assertEquals(listOf("Alex"), list.model.value.peers?.map { it.name.nickname })
        assertEquals(1, page.model.value.blocked)
        val unblocked = BlockedPeersComponent.Notice.Unblocked(PeerId(SAM shl 48), PeerName("Sam", "7C41"))
        assertEquals(listOf<BlockedPeersComponent.Notice>(unblocked), notices)

        list.onUndoClicked(PeerId(SAM shl 48))
        assertEquals(2, page.model.value.blocked)

        list.onDismissed()
        assertNull(page.sheetSlot.value.child)
    }

    @Test
    fun aSecondTapDoesNotUnblockWhoTookThePlaceOfTheFirst() = runTest(main) {
        val page = page()
        page.onBlockedClicked()
        val list = page.list()

        list.onUnblockClicked(PeerId(ALEX shl 48))
        list.onUnblockClicked(PeerId(SAM shl 48))
        assertEquals(listOf("Sam"), list.model.value.peers?.map { it.name.nickname })

        advanceTimeBy(501)
        list.onUnblockClicked(PeerId(SAM shl 48))
        assertEquals(emptyList(), list.model.value.peers)
    }

    @Test
    fun anUnblockThatWasNotStoredKeepsTheRowAndSaysSo() = runTest(main) {
        blocks.full = true
        val page = page()
        page.onBlockedClicked()
        val list = page.list()
        val notices = mutableListOf<BlockedPeersComponent.Notice>()
        backgroundScope.launch { list.notices.collect { notices += it } }

        list.onUnblockClicked(PeerId(SAM shl 48))

        assertEquals(listOf<BlockedPeersComponent.Notice>(BlockedPeersComponent.Notice.NotSaved), notices)
        assertEquals(2, list.model.value.peers?.size)
    }

    private companion object {
        const val ALEX = 0x371CL
        const val SAM = 0x7C41L
    }
}

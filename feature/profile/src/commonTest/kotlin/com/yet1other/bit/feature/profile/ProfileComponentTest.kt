package com.yet1other.bit.feature.profile

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.PreviewBlockPeerComponent
import com.yet1other.bit.feature.profile.dialog.unverify.DefaultUnverifyComponentFactory
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.feature.profile.menu.more.DefaultProfileMenuComponentFactory
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.page.verify.FakeVerification
import com.yet1other.bit.feature.profile.page.verify.PreviewVerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.feature.profile.store.ProfileStoreFactory
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileComponentTest {

    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = emptyFlow()
        override fun chat(id: ChatId): Flow<ChatHeader?> = header
        override suspend fun sendText(chat: ChatId, text: String, replyTo: com.yet1other.bit.domain.chat.MessageKey?): SendResult = SendResult.Committed
        override suspend fun setReactions(chat: ChatId, key: com.yet1other.bit.domain.chat.MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun setTyping(chat: com.yet1other.bit.domain.chat.ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun messageDetails(chat: ChatId, key: com.yet1other.bit.domain.chat.MessageKey): com.yet1other.bit.domain.chat.MessageDetails? = null
        override suspend fun deleteMessages(chat: ChatId, keys: List<com.yet1other.bit.domain.chat.MessageKey>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
    }
    private val header = MutableStateFlow<ChatHeader?>(ChatHeader(ChatId(3), ChatKind.Private("7C41"), nearby = true))
    private var stored = true
    private val blocks = object : BlockRepository {
        override val blocked: Flow<List<BlockedPeer>> = emptyFlow()
        override suspend fun block(id: PeerId): Boolean = set(id, true)
        override suspend fun unblock(id: PeerId): Boolean = set(id, false)

        private fun set(id: PeerId, on: Boolean): Boolean {
            assertEquals(SAM.id, id)
            if (stored) header.value = header.value?.copy(peer = SAM.copy(blocked = on))
            return stored
        }
    }
    private val verification = FakeVerification()
    private val lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<ProfileComponent.Output>()

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        lifecycle.resume()
    }

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private fun profile(): ProfileComponent =
        DefaultProfileComponentFactory(
            ProfileStoreFactory(DefaultStoreFactory(), repository, blocks),
            blockPeer = { _, _, _, onOutput -> PreviewBlockPeerComponent { output ->
                if (output == BlockPeerComponent.Output.Blocked) header.value = header.value?.copy(peer = SAM.copy(blocked = true))
                onOutput(if (stored) output else BlockPeerComponent.Output.NotSaved)
            } },
            verify = { _, _, onOutput -> PreviewVerifyComponent(onOutput = onOutput) },
            moreMenu = DefaultProfileMenuComponentFactory(),
            unverify = DefaultUnverifyComponentFactory(verification),
        )(
            DefaultComponentContext(lifecycle),
            ChatId(3),
        ) { outputs += it }

    @Test
    fun messageOpensTheChatAndBackLeaves() {
        val profile = profile()

        profile.onActionClicked(ProfileComponent.ProfileAction.Message)
        profile.onBackClicked()

        assertEquals(listOf(ProfileComponent.Output.OpenChat(ChatId(3)), ProfileComponent.Output.Back), outputs)
    }

    @Test
    fun whatIsNotOfferedDoesNothing() {
        val profile = profile()

        profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
        profile.onActionClicked(ProfileComponent.ProfileAction.Favorite)
        profile.onBlockClicked()
        profile.onMoreClicked()

        assertEquals(emptyList(), outputs)
        assertNull(profile.pageSlot.value.child)
        assertNull(profile.dialogSlot.value.child)
        assertNull(profile.menuSlot.value.child)
    }

    private fun ProfileComponent.dialog() = (dialogSlot.value.child?.instance as? ProfileComponent.Dialog.Block)?.component

    @Test
    fun blockAsksFirstAndUnblockIsAtOnce() {
        header.value = header.value?.copy(peer = SAM)
        val profile = profile()

        profile.onBlockClicked()
        assertNotNull(profile.dialog()).onCancelClicked()
        assertNull(profile.dialog())
        assertEquals(ProfileComponent.BlockRow.Block, profile.model.value.block)

        profile.onBlockClicked()
        assertNotNull(profile.dialog()).onBlockClicked()
        assertNull(profile.dialog())
        assertEquals(ProfileComponent.BlockRow.Unblock, profile.model.value.block)
        assertEquals(ProfileComponent.Reach.OutOfRange(lastSeen = null), profile.model.value.reach)

        profile.onBlockClicked()
        assertNull(profile.dialog())
        assertEquals(ProfileComponent.BlockRow.Block, profile.model.value.block)
    }

    @Test
    fun itSaysWhenAnUnblockOrABlockWasNotStored() = runTest(UnconfinedTestDispatcher()) {
        header.value = header.value?.copy(peer = SAM)
        stored = false
        val profile = profile()
        var said = 0
        backgroundScope.launch { profile.notSaved.collect { said++ } }

        profile.onBlockClicked()
        assertNotNull(profile.dialog()).onBlockClicked()
        assertNull(profile.dialog())
        assertEquals(1, said)

        header.value = header.value?.copy(peer = SAM.copy(blocked = true))
        profile.onBlockClicked()
        assertEquals(2, said)
    }

    private fun ProfileComponent.verifyPage() = (pageSlot.value.child?.instance as? ProfileComponent.Page.Verify)?.component

    private fun ProfileComponent.verifyButton() = model.value.actions.firstOrNull { it.action == ProfileComponent.ProfileAction.Verify }

    @Test
    fun verifyOpensThePageAndIsOffForAVerifiedOrBlockedPeer() {
        val profile = profile()
        assertNull(profile.verifyButton())

        header.value = header.value?.copy(peer = SAM)
        profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
        assertNotNull(profile.verifyPage()).onCloseClicked()
        assertNull(profile.verifyPage())

        for (peer in listOf(SAM.copy(verified = true), SAM.copy(blocked = true), SAM.copy(verified = true, blocked = true))) {
            header.value = header.value?.copy(peer = peer)
            assertEquals(false, profile.verifyButton()?.enabled)
            assertEquals(!peer.blocked, profile.model.value.peer.verified)
            assertEquals(!peer.blocked, profile.model.value.hasMenu)
            profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
            assertNull(profile.verifyPage())
        }
    }

    @Test
    fun theVerifyPageLeadsToTheChatAndToTheBlockQuestion() {
        header.value = header.value?.copy(peer = SAM)
        val profile = profile()

        profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
        assertNotNull(profile.verifyPage()).onActionClicked(VerifyComponent.VerifyAction.MessagePeer)
        assertEquals(listOf<ProfileComponent.Output>(ProfileComponent.Output.OpenChat(ChatId(3))), outputs)
        assertNull(profile.verifyPage())

        profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
        assertNotNull(profile.verifyPage()).onActionClicked(VerifyComponent.VerifyAction.BlockPeer)
        assertNull(profile.verifyPage())
        assertNotNull(profile.dialog())
    }

    @Test
    fun theMenuTakesAVerificationBackAfterAQuestion() = runTest(UnconfinedTestDispatcher()) {
        header.value = header.value?.copy(peer = SAM.copy(verified = true))
        val profile = profile()
        var said = 0
        backgroundScope.launch { profile.notSaved.collect { said++ } }
        fun ask(): UnverifyComponent {
            profile.onMoreClicked()
            val menu = assertIs<ProfileComponent.Menu.More>(profile.menuSlot.value.child?.instance).component
            assertEquals(listOf(ProfileMenuComponent.ProfileMenuItem.RemoveVerification), menu.model.value.items)
            menu.onItemClicked(ProfileMenuComponent.ProfileMenuItem.RemoveVerification)
            assertNull(profile.menuSlot.value.child)
            return assertIs<ProfileComponent.Dialog.Unverify>(profile.dialogSlot.value.child?.instance).component
        }

        ask().onCancelClicked()
        assertEquals(emptyList(), verification.unverified)
        ask().onRemoveClicked()
        assertEquals(listOf(SAM.id), verification.unverified)
        assertEquals(0, said)

        verification.stored = false
        ask().onRemoveClicked()
        assertEquals(1, said)
        assertNull(profile.dialogSlot.value.child)
    }

    @Test
    fun thePreviewWalksTheMutualScan() {
        val profile = PreviewProfileComponent(state = PreviewProfileComponent.State.Favorite, onOutput = { outputs += it })

        profile.onActionClicked(ProfileComponent.ProfileAction.Verify)
        val verify = assertIs<ProfileComponent.Page.Verify>(profile.pageSlot.value.child?.instance).component
        verify.onCodeScanned("bitmessage:fp:7c41")
        assertEquals(VerifyComponent.Step.Waiting(PreviewConfirmCodeComponent.CHECK_CODE), verify.model.value.step)

        verify.onActionClicked(VerifyComponent.VerifyAction.Cancel)
        assertNull(profile.pageSlot.value.child)
    }

    @Test
    fun thePreviewBlocksAfterTheDialog() {
        val profile = PreviewProfileComponent(state = PreviewProfileComponent.State.Favorite)

        profile.onBlockClicked()
        assertIs<ProfileComponent.Dialog.Block>(profile.dialogSlot.value.child?.instance).component.onBlockClicked()

        assertNull(profile.dialogSlot.value.child)
        assertEquals(ProfileComponent.Trust.Blocked, profile.model.value.trust)
        assertEquals(ProfileComponent.BlockRow.Unblock, profile.model.value.block)
    }

    private companion object {
        val SAM = Peer(
            PeerId(0x7C41_0000_0000_0001), "Sam", Avatar.Shape(index = 3, color = 9),
            verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
        )
    }
}

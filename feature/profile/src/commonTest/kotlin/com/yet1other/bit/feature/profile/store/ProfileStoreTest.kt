package com.yet1other.bit.feature.profile.store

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
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.profile.ProfileComponent
import com.yet1other.bit.feature.profile.mapper.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileStoreTest {

    private val header = MutableStateFlow<ChatHeader?>(ChatHeader(ChatId(1), ChatKind.Private("7C41"), nearby = true))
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
    private val blocks = object : BlockRepository {
        override val blocked: Flow<List<BlockedPeer>> = emptyFlow()
        override suspend fun block(id: PeerId): Boolean = error("the dialog blocks")
        override suspend fun unblock(id: PeerId): Boolean = true
    }
    private lateinit var store: ProfileStore

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = ProfileStoreFactory(DefaultStoreFactory(), repository, blocks).create(ChatId(1))
    }

    @AfterTest
    fun tearDown() {
        store.dispose()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun thePeerHasItsCodeColourAndReach() {
        val model = store.state.toModel()

        assertEquals(PeerName(null, "7C41"), model.peer.name)
        assertNull(model.peer.avatar)
        assertEquals("7", model.peer.initial)
        assertEquals(0x7C % 8, model.peer.colorIndex)
        assertEquals(ProfileComponent.Reach.Nearby, model.reach)
    }

    @Test
    fun itShowsTheNicknameTheAvatarAndTheTrustAndFollowsThem() {
        val sam = Peer(
            PeerId(0x7C41_0000_0000_0001), "sam", Avatar.Shape(index = 3, color = 9),
            verified = true, favorite = true, blocked = false, lastSeen = null, known = true,
        )
        header.value = ChatHeader(ChatId(1), ChatKind.Private("7C41"), nearby = true, peer = sam)

        val model = store.state.toModel()
        assertEquals(PeerName("sam", "7C41"), model.peer.name)
        assertEquals("S", model.peer.initial)
        assertEquals(Avatar.Shape(index = 3, color = 9), model.peer.avatar)
        assertTrue(model.peer.verified)
        assertEquals(ProfileComponent.Trust.Verified(mutualFavorite = false), model.trust)

        val fox = Avatar.Emoji(index = 5, color = 1)
        header.value = header.value?.copy(peer = sam.copy(nickname = "Sammy", avatar = fox, verified = false))
        val renamed = store.state.toModel()
        assertEquals(PeerName("Sammy", "7C41") to fox, renamed.peer.name to renamed.peer.avatar)
        assertEquals(ProfileComponent.Trust.Favorite, renamed.trust)
    }

    @Test
    fun itFollowsTheReach() {
        header.value = ChatHeader(ChatId(1), ChatKind.Private("7C41"), nearby = false)

        assertEquals(ProfileComponent.Reach.OutOfRange(lastSeen = null), store.state.toModel().reach)
    }

    @Test
    fun todayOnlyMessageWorksAndTrustIsUnknown() {
        val model = store.state.toModel()

        assertEquals(
            listOf(ProfileComponent.ActionButton(ProfileComponent.ProfileAction.Message, enabled = true, on = false)),
            model.actions,
        )
        assertEquals(ProfileComponent.Trust.Unknown, model.trust)
        assertNull(model.fingerprint)
        assertNull(model.fastTransfer)
        assertNull(model.block, "nobody is known behind the code")
        assertFalse(model.hasMenu)
        assertFalse(model.peer.verified)
    }

    @Test
    fun aGoneChatCannotBeMessaged() {
        header.value = null

        val model = store.state.toModel()

        assertTrue(model.actions.none { it.enabled })
        assertEquals("?", model.peer.initial)
    }
}

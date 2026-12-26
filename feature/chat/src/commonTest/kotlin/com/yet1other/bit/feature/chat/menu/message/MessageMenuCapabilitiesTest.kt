package com.yet1other.bit.feature.chat.menu.message

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.QuickReaction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.MessageAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessageMenuCapabilitiesTest {

    private val everything = ChatKind.Private("3F2A").capabilities
    private val outputs = mutableListOf<MessageMenuComponent.Output>()

    private fun menu(can: ChatCapabilities, notSent: Boolean = false, canEdit: Boolean = true, hasFile: Boolean = true, author: PeerName? = null) = DefaultMessageMenuComponent(
        DefaultComponentContext(LifecycleRegistry()),
        MessageMenuComponent.Bubble(ChatComponent.Body.Text("hi"), "14:03", mine = true),
        mine = emptySet(),
        can = can,
        notSent = notSent,
        canRetry = false,
        canEdit = canEdit,
        hasFile = hasFile,
        author = author,
        onOutput = outputs::add,
    )

    @Test
    fun eachCapabilityTakesAwayItsOwnPartOnly() {
        assertTrue(menu(everything).model.value.moreReactions)
        val all = MessageAction.entries - MessageAction.SendAgain - MessageAction.Block
        assertEquals(all + MessageAction.Block, menu(everything, author = PeerName("Sam", "7C41")).model.value.actions.sorted())
        assertEquals(all, menu(everything).model.value.actions.sorted())

        val noReply = menu(everything.copy(canReply = false)).model.value
        assertEquals(all - MessageAction.Reply, noReply.actions.sorted())
        assertTrue(noReply.reactions.isNotEmpty())

        val noInfo = menu(everything.copy(hasDeliveryInfo = false)).model.value
        assertEquals(all - MessageAction.Info, noInfo.actions.sorted())

        assertEquals(all - MessageAction.Edit, menu(everything, canEdit = false).model.value.actions.sorted())
        assertEquals(all - setOf(MessageAction.Share, MessageAction.Save), menu(everything, hasFile = false).model.value.actions.sorted())
    }

    @Test
    fun aMessageNobodyTookHasSendAgainInPlaceOfReply() {
        val actions = menu(everything, notSent = true).model.value.actions
        assertEquals(MessageAction.SendAgain, actions.first())
        assertFalse(MessageAction.Reply in actions)
        assertTrue(MessageAction.Copy in actions)
    }

    @Test
    fun withoutReactionsTheRowIsGoneAndAStrayTapDoesNothing() {
        val menu = menu(everything.copy(reactionsPerPerson = 0))

        assertEquals(emptyList(), menu.model.value.reactions)
        assertFalse(menu.model.value.moreReactions)
        assertTrue(MessageAction.Reply in menu.model.value.actions)
        menu.onReactionClicked(QuickReaction.entries.first())
        menu.onMoreReactionsClicked()
        assertEquals(emptyList(), outputs)
    }
}

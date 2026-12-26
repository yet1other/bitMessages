package com.yet1other.bit.feature.chat.menu.message

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.QuickReaction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.MessageAction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.Output
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.QuickChoice

/**
 * For Compose previews and UI tests: the full design menu (MsgMenu.dc.html). [mine]: your reactions on the
 * message ("reaction-menu" has 🙏). [reactions] false: no row (a group or the Live area). A reaction toggles in
 * place and reports [Output.ReactionToggled].
 */
class PreviewMessageMenuComponent(
    bubble: MessageMenuComponent.Bubble = MessageMenuComponent.Bubble(
        body = ChatComponent.Body.Text("Battery at 40%. I stay near the tent."),
        time = "14:05",
        mine = false,
    ),
    mine: Set<QuickReaction> = emptySet(),
    reactions: Boolean = true,
    actions: List<MessageAction> = MessageAction.entries - setOf(MessageAction.SendAgain, MessageAction.Share, MessageAction.Save, MessageAction.Block),
    author: PeerName? = null,
    private val onOutput: (Output) -> Unit = {},
) : MessageMenuComponent {

    private val current = MutableValue(
        MessageMenuComponent.Model(
            bubble = bubble,
            reactions = if (reactions) QuickReaction.entries.map { QuickChoice(it, it in mine) } else emptyList(),
            moreReactions = reactions,
            actions = actions,
            author = author,
        ),
    )
    override val model: Value<MessageMenuComponent.Model> = current

    override fun onReactionClicked(reaction: QuickReaction) {
        val now = current.value
        current.value =
            now.copy(reactions = now.reactions.map { if (it.reaction == reaction) it.copy(mine = !it.mine) else it })
        onOutput(Output.ReactionToggled(reaction))
    }

    override fun onMoreReactionsClicked() = onOutput(Output.MoreReactions)

    override fun onActionClicked(action: MessageAction) = onOutput(Output.ActionClicked(action))

    override fun onDismissed() = onOutput(Output.Dismissed)
}

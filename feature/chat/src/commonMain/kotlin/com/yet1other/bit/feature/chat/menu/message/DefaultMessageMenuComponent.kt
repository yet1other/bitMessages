package com.yet1other.bit.feature.chat.menu.message

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.QuickReaction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.MessageAction
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent.Output
import dev.zacsweers.metro.Inject

/**
 * What the domain can do today: the quick reaction row (yours pressed) with its "+" for the emoji picker, Reply, Copy
 * (text), Forward (text), Edit, Info, Select and Delete. The chat's kind decides all but Copy (its capabilities, `can`).
 */
internal class DefaultMessageMenuComponent(
    componentContext: ComponentContext,
    bubble: MessageMenuComponent.Bubble,
    mine: Set<String>,
    can: ChatCapabilities,
    notSent: Boolean,
    canRetry: Boolean,
    canEdit: Boolean,
    hasFile: Boolean,
    author: PeerName?,
    private val onOutput: (Output) -> Unit,
) : MessageMenuComponent, ComponentContext by componentContext {

    override val model: Value<MessageMenuComponent.Model> = MutableValue(
        MessageMenuComponent.Model(
            bubble = bubble,
            reactions = if (can.canReact) {
                QuickReaction.entries.map { MessageMenuComponent.QuickChoice(it, mine = it.emoji in mine) }
            } else {
                emptyList()
            },
            moreReactions = can.canReact,
            actions = listOfNotNull(
                MessageAction.SendAgain.takeIf { notSent || canRetry },
                MessageAction.Reply.takeIf { can.canReply && !notSent },
                MessageAction.Copy.takeIf { bubble.body.words != null },
                MessageAction.SelectText.takeIf { bubble.body.words != null },
                MessageAction.Forward.takeIf { can.canForward && (bubble.body is ChatComponent.Body.Text || bubble.body is ChatComponent.Body.Photos) },
                MessageAction.Share.takeIf { hasFile },
                MessageAction.Save.takeIf { hasFile },
                MessageAction.Edit.takeIf { canEdit },
                MessageAction.Info.takeIf { can.hasDeliveryInfo },
                MessageAction.Select.takeIf { can.canSelect },
                MessageAction.Delete.takeIf { can.canDeleteMessages },
                MessageAction.Block.takeIf { author != null },
            ),
            author = author,
        ),
    )

    override fun onReactionClicked(reaction: QuickReaction) {
        if (model.value.reactions.isNotEmpty()) onOutput(Output.ReactionToggled(reaction))
    }

    override fun onMoreReactionsClicked() {
        if (model.value.moreReactions) onOutput(Output.MoreReactions)
    }

    override fun onActionClicked(action: MessageAction) {
        if (action in model.value.actions) onOutput(Output.ActionClicked(action))
    }

    override fun onDismissed() = onOutput(Output.Dismissed)
}

@Inject
internal class DefaultMessageMenuComponentFactory : MessageMenuComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        bubble: MessageMenuComponent.Bubble,
        mine: Set<String>,
        can: ChatCapabilities,
        notSent: Boolean,
        canRetry: Boolean,
        canEdit: Boolean,
        hasFile: Boolean,
        author: PeerName?,
        onOutput: (Output) -> Unit,
    ): MessageMenuComponent = DefaultMessageMenuComponent(componentContext, bubble, mine, can, notSent, canRetry, canEdit, hasFile, author, onOutput)
}

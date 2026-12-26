package com.yet1other.bit.feature.chat.menu.message

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.QuickReaction

/**
 * The message menu (MsgMenu.dc.html, Msgact and Reactions boards): the pressed bubble lifted over a scrim, the
 * quick reaction row with "+" above it (private chats only) and the action list under it.
 *
 * In the code (M2): [MessageAction.Copy] and [MessageAction.SelectText] (text), [MessageAction.Info] and [MessageAction.Select].
 * Beyond the code, filled only by [PreviewMessageMenuComponent]: "+" for any emoji (the picker has no Default yet),
 * Forward and Delete on this phone (M4).
 */
interface MessageMenuComponent {
    val model: Value<Model>

    /** A quick reaction: adds it, or removes it when it is yours ([QuickChoice.mine]). */
    fun onReactionClicked(reaction: QuickReaction)

    /** The "+" (add_reaction) at the end of the row: the emoji picker. */
    fun onMoreReactionsClicked()

    /** For [MessageAction.Copy] the UI puts the text on the clipboard first, then calls this. */
    fun onActionClicked(action: MessageAction)

    /** The scrim, back or Escape. */
    fun onDismissed()

    data class Model(
        val bubble: Bubble,
        /** The quick row in protocol order; empty: no row. */
        val reactions: List<QuickChoice>,
        /** The "+" at the end of the row. Only with a row. */
        val moreReactions: Boolean,
        /** In design order: Send again, Reply, Copy, Select text, Forward, Share, Save, Edit, Info, Delete on this phone (error colour), Select, Block. */
        val actions: List<MessageAction>,
        /** Whom [MessageAction.Block] names. */
        val author: PeerName? = null,
    )

    /** The pressed message as the menu shows it. */
    data class Bubble(val body: ChatComponent.Body, val time: String, val mine: Boolean)

    /** [mine]: you reacted with it (pressed; "Remove your reaction: thumbs up"). */
    data class QuickChoice(val reaction: QuickReaction, val mine: Boolean)

    enum class MessageAction {
        /** send: a message that nobody took, or that failed. */
        SendAgain,

        /** reply (M4). */
        Reply,

        /** content_copy: text messages only. */
        Copy,

        /** The text on a sheet, to copy a part of it. */
        SelectText,

        /** forward (M4). */
        Forward,

        /** share: a file that is here whole, with another app. */
        Share,

        /** download: such a file, to a place the user picks. */
        Save,

        /** edit: your own text while it can be changed. */
        Edit,

        /** info: the message info sheet. */
        Info,

        /** delete, error colour: "Delete on this phone" (M4). */
        Delete,

        /** check_circle: selection mode with this message selected (not on the design's menu; the lead's list). */
        Select,

        /** block "Block Alex": who wrote it, where several people write. */
        Block,
    }

    sealed interface Output {
        data object Dismissed : Output

        data class ActionClicked(val action: MessageAction) : Output

        /** Adds [reaction], or removes it when it is yours. */
        data class ReactionToggled(val reaction: QuickReaction) : Output

        /** The "+": the parent closes the menu and opens the emoji picker for this message. */
        data object MoreReactions : Output
    }

    fun interface Factory {
        operator fun invoke(
            componentContext: ComponentContext,
            bubble: Bubble,
            /** Your reactions on the message (the pressed quick choices). */
            mine: Set<String>,
            /** Decides everything but Copy, Edit and Send again. */
            can: ChatCapabilities,
            /** Nobody took the message: Send again, and no Reply. */
            notSent: Boolean,
            /** Its Outbox time limit ended, and it is not too old to send again: Send again. */
            canRetry: Boolean,
            /** It can still be edited ([com.yet1other.bit.domain.chat.ChatMessage.canBeEdited]): Edit. */
            canEdit: Boolean,
            /** A file that is here whole: Share and Save. */
            hasFile: Boolean,
            /** Somebody else who can be blocked: Block. */
            author: PeerName?,
            onOutput: (Output) -> Unit,
        ): MessageMenuComponent
    }
}

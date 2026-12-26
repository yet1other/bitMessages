package com.yet1other.bit.feature.chat.menu.chat

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent.ChatMenuItem
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent.Output

/** For Compose previews and UI tests: the design's menu; [muted] shows Unmute ("muted-menu"); [searchOnly]: Saved messages; [blocked]: Unblock. */
class PreviewChatMenuComponent(
    muted: Boolean = false,
    searchOnly: Boolean = false,
    blocked: Boolean = false,
    private val onOutput: (Output) -> Unit = {},
) : ChatMenuComponent {

    override val model: Value<ChatMenuComponent.Model> = MutableValue(
        ChatMenuComponent.Model(
            if (searchOnly) listOf(ChatMenuItem.Search) else listOf(
                ChatMenuItem.ViewProfile,
                ChatMenuItem.Search,
                if (muted) ChatMenuItem.Unmute else ChatMenuItem.Mute,
                ChatMenuItem.ClearHistory,
                if (blocked) ChatMenuItem.Unblock else ChatMenuItem.Block,
            ),
            peer = PeerName("Sam", "7C41"),
        ),
    )

    override fun onItemClicked(item: ChatMenuItem) = onOutput(Output.ItemClicked(item))

    override fun onDismissed() = onOutput(Output.Dismissed)
}

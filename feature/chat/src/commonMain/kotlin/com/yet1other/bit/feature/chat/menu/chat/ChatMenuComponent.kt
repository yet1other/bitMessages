package com.yet1other.bit.feature.chat.menu.chat

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.peer.PeerName

/**
 * The chat's more-options menu under the top bar (Chat.dc.html "menu", "muted-menu").
 *
 * In the code: [ChatMenuItem.ViewProfile], [ChatMenuItem.Search] (Telegram's search in a chat, over the messages on
 * this phone), [ChatMenuItem.Mute] or [ChatMenuItem.Unmute] (the chat's muted flag, as on Chats),
 * [ChatMenuItem.ClearHistory] and [ChatMenuItem.Block] (each after a confirm) or [ChatMenuItem.Unblock].
 */
interface ChatMenuComponent {
    val model: Value<Model>

    fun onItemClicked(item: ChatMenuItem)

    /** The scrim, back or Escape. */
    fun onDismissed()

    /** [items] in design order. [peer]: whom Block and Unblock name. */
    data class Model(val items: List<ChatMenuItem>, val peer: PeerName? = null)

    enum class ChatMenuItem {
        /** person "View profile". */
        ViewProfile,

        /** search "Search": the search bar replaces the top bar. */
        Search,

        /** notifications_off "Mute". */
        Mute,

        /** notifications_active "Unmute". */
        Unmute,

        /** delete_sweep "Clear history on this phone", error colour. */
        ClearHistory,

        /** block "Block Sam". */
        Block,

        /** block "Unblock Sam". */
        Unblock,
    }

    sealed interface Output {
        data object Dismissed : Output

        data class ItemClicked(val item: ChatMenuItem) : Output
    }

    /** Somebody who can be blocked, or is ([blocked]). */
    data class Peer(val name: PeerName, val blocked: Boolean)

    fun interface Factory {
        /**
         * [can] decides View profile, Search, Mute and Clear history; [muted] shows Unmute in place of Mute; [peer] Block or Unblock, null:
         * neither.
         */
        operator fun invoke(
            componentContext: ComponentContext,
            can: ChatCapabilities,
            muted: Boolean,
            peer: Peer?,
            onOutput: (Output) -> Unit,
        ): ChatMenuComponent
    }
}

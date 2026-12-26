package com.yet1other.bit.feature.tab.main.search

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import kotlinx.serialization.Serializable

/**
 * N3 v3 search: a state of the Chats or People tab, not a page over it. A tap on the field over the bar opens it
 * ([onOpen]), the field types into it, and the tab's own list shows its results in place. Each searchable
 * tab owns one, kept while the tab lives; [origin] is that tab and sets the scope and the placeholder. Everything
 * runs on this phone, nothing goes over the radio.
 */
interface SearchComponent {
    /** The tab this search belongs to. */
    val origin: Origin

    val model: Value<Model>

    /**
     * Predictive back while open: 0 at rest, up to 1 while the gesture is held (the bar runs its open motion back).
     * A finished gesture leaves it where the finger let go while the bar folds; it is 0 again on [onOpen]. A
     * cancelled one drops to 0, and the UI springs to it.
     */
    val backProgress: Value<Float>

    /** A tap on the closed field over the bar, or on the search button in the rail's top row. */
    fun onOpen()

    fun onQueryChanged(query: String)

    /** The keyboard's search key: keeps the query in Recent. */
    fun onSearchSubmitted()

    /** Fills the field with a recent query. */
    fun onRecentClicked(query: String)

    fun onRecentRemoved(query: String)

    fun onRecentsCleared()

    /** A result: keeps the query in Recent and opens it ([Output.OpenChat] on Chats, [Output.OpenPerson] on People). */
    fun onResultClicked(id: ChatId)

    /** The folded tab circle, Esc, or a finished back gesture. The query is dropped. */
    fun onCloseClicked()

    @Serializable
    enum class Origin { Chats, People }

    data class Model(
        /** The field is open and the tab's list is in its search state. */
        val active: Boolean,
        val query: String,
        /** Nothing typed: up to five queries of this tab, newest first. */
        val recents: List<String>,
        /**
         * Nothing typed: the whole list under Recent ("All chats" on Chats, "Everyone" on People), most recent
         * first. Empty while closed or typing.
         */
        val everyone: List<ChatHit>,
        /** The results below, or null while nothing is typed or the 150 ms after the last key has not passed. */
        val results: Results?,
        /** A query is typed and its results are not in yet. */
        val searching: Boolean,
    )

    data class Results(
        /** The query these results are for; the no-results state quotes it. */
        val query: String,
        /** Chats tab: chats by nickname or code, then by their last message. */
        val chats: List<ChatHit>,
        /** People tab: people by nickname or code. */
        val people: List<ChatHit>,
    ) {
        val count: Int get() = chats.size + people.size
    }

    data class ChatHit(
        val id: ChatId,
        /** Drawn as the nickname and the code apart (ADR-055 §2). Null for Saved messages. */
        val name: PeerName?,
        val initials: String,
        val colorIndex: Int?,
        val nearby: Boolean,
        /** Characters of the nickname that matched, for the tertiary-container mark. */
        val nicknameMatch: IntRange?,
        /** Characters of the code that matched. */
        val codeMatch: IntRange?,
        /** The last message, the line under the name (Chats only). Empty for a voice note and for [needsUpdate]. */
        val line: String?,
        /** Characters of [line] that matched, when the name did not. */
        val lineMatch: IntRange?,
        /** Null when it is not known: [initials] on [colorIndex]. */
        val avatar: Avatar?,
        /** Saved messages (C16, [ChatKind.Saved]): no peer, so [name] is null and the UI shows its own name and icon. */
        val kind: ChatKind,
        /** "0:12": the last message is a voice note of this length (Chats only). */
        val voice: String? = null,
        /** The last message is content this build cannot open (Chats only). */
        val needsUpdate: Boolean = false,
        /** The last message is a photo, [line] its caption, often empty (Chats only). */
        val photo: Boolean = false,
        /** The last message is a file with this name, [line] its caption, often empty (Chats only). */
        val file: String? = null,
        /** Characters of [file] that matched, when nothing before it did. */
        val fileMatch: IntRange? = null,
        /** You blocked them: "Blocked" stands in place of [line], as on Chats and People. */
        val blocked: Boolean = false,
    )

    sealed interface Output {
        /** A chat found on Chats. */
        data class OpenChat(val id: ChatId) : Output

        /** A person found on People: their profile. */
        data class OpenPerson(val chat: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(
            componentContext: ComponentContext,
            origin: Origin,
            recents: RecentSearches,
            onOutput: (Output) -> Unit,
        ): SearchComponent
    }
}

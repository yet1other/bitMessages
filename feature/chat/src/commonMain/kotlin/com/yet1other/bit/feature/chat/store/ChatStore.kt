package com.yet1other.bit.feature.chat.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.ChatPlace
import com.yet1other.bit.domain.chat.HistoryWindow
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessageText
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.photo.PhotoLimits

internal interface ChatStore : Store<ChatStore.Intent, ChatStore.State, ChatStore.Label> {

    sealed interface Intent {
        /**
         * The new text of the edit of [edited], or of the draft when null. Dropped when the composer has another one by now: a key
         * typed just before a save or a cancel can come after it, and would replace the draft.
         */
        data class ChangeText(val text: String, val edited: MessageKey?) : Intent

        /** Sends the draft; while [State.editing], stores the changed text. */
        data object Send : Intent

        /** Sends [Greeting] as a message, past the draft and the reply. Only while [State.canGreet]. */
        data object Greet : Intent

        /** Adds [key] to the selection or removes it; starts selection mode when it was empty. */
        data class ToggleSelection(val key: MessageKey) : Intent

        /** Ends selection mode. */
        data object ClearSelection : Intent

        /** Shows the covered photo [key] and the rest of its album, for as long as this store lives. */
        data class Uncover(val key: MessageKey) : Intent

        /** Opens the search in this chat with an empty query; ends selection mode. */
        data object OpenSearch : Intent

        /** Once the user pauses, the newest message that holds [query] becomes the current match and the list goes to it. */
        data class ChangeQuery(val query: String) : Intent

        /** The match before the current one (up in the list). */
        data object SearchOlder : Intent

        /** The match after the current one (down in the list). */
        data object SearchNewer : Intent

        data object CloseSearch : Intent

        /** The next message replies to [key] (swipe or Reply in the message menu). Only a message of this chat. */
        data class StartReply(val key: MessageKey) : Intent

        data object CancelReply : Intent

        /**
         * The composer changes the text of [key] now ([State.editing]); the draft waits. Leaves the selection and the search. Only in
         * a chat that can edit ([ChatCapabilities.canEdit]); whether it may be changed still is asked before ([ChatMessage.canBeEdited]).
         */
        data class StartEdit(val key: MessageKey) : Intent

        /**
         * Leaves the edit; the draft is back. A text that is being stored already ([Editing.saving]) still is, and when it cannot be, the
         * chat is told so.
         */
        data object CancelEdit : Intent

        /** The list goes to the message that is edited. */
        data object ShowEdited : Intent

        /** A tap on the quote in [reply]: the list goes to [original] and highlights it; [Label.MessageGone] when there is none. */
        data class ShowOriginal(val reply: MessageKey, val original: MessageKey) : Intent

        /** The list has gone to [State.place], the one of [move]. */
        data class Placed(val move: Int) : Intent

        /** The [oldest] and the [newest] entry on the screen, each time one of them changes. */
        data class Shown(val oldest: MessageKey, val newest: MessageKey) : Intent

        /** Where the list stands, each time it moves; null at the end of the chat. Stored when the chat is left. */
        data class Stands(val place: ChatPlace?) : Intent

        /** The button down: back to the quote the user came from, else to the first unread message below, else to the end. */
        data object GoDown : Intent

        /**
         * Removes [emoji] from your reactions on [key], or adds it after the others. When you already have as many as
         * the chat allows ([ChatCapabilities.reactionsPerPerson]) and it is not one of them, nothing changes and
         * [Label.ReactionLimitReached] says why.
         */
        data class ToggleReaction(val key: MessageKey, val emoji: String) : Intent

        /** Ends selection mode and deletes; the list drops them once committed (the messages flow). */
        data class Delete(val keys: List<MessageKey>, val forEveryone: Boolean) : Intent

        /**
         * The chat is on screen (resumed) or not. While it is, the peer's messages are marked read as they are [Shown];
         * when it goes, your typing stops.
         */
        data class Visible(val visible: Boolean) : Intent

        /** Sends the message [key] once more: one that nobody took ([ChatMessage.notSent]), or one that [failed]. */
        data class SendAgain(val key: MessageKey) : Intent

        /** Asks for the private chat with [peer]; [Label.OpenChat], or [Label.NoPrivateChat]. */
        data class MessagePrivately(val peer: PeerId) : Intent

        /**
         * Sends the recorder's finished [draft] as a voice note, replying to [State.replyTo]; from here the draft is the
         * store's to delete. [Label.VoiceSendRefused] when it is not stored.
         */
        data class SendVoice(val draft: String) : Intent

        /** Asks for the peer's file [key]. */
        data class AcceptFile(val key: MessageKey) : Intent

        /** Stops the file [key] on both phones. */
        data class CancelFile(val key: MessageKey) : Intent

        /** Photos or a file were stored as a reply to [replyTo]: the reply is used up, and the list goes to them. */
        data class AttachmentSent(val replyTo: MessageKey?) : Intent

        /**
         * Plays the voice note [key], pauses it while it plays, or plays on from where it was paused. A note still
         * arriving plays the parts that are here and goes on with those that come meanwhile.
         */
        data class ToggleVoice(val key: MessageKey) : Intent

        /** Stops the note that plays (the recorder needs the player). */
        data object StopVoice : Intent

        /** Mutes or unmutes this chat; only a kind with [ChatCapabilities.canMute]. The header follows (the chat flow). */
        data class SetMuted(val on: Boolean) : Intent

        /**
         * Deletes every message of this chat on this phone, as Delete does without "for everyone": they stay on the
         * peer's phone, and your messages that have not gone yet are not sent. Only a kind that can delete the whole
         * chat and its messages ([ChatCapabilities.canDelete], [ChatCapabilities.canDeleteMessages]).
         */
        data object ClearHistory : Intent

        /** Takes back the block of [peer]: the one of a private chat, or somebody just blocked in the Live area. */
        data class Unblock(val peer: PeerId) : Intent
    }

    data class State(
        val header: ChatHeader? = null,
        /** The part of the chat the list has, oldest first: messages, and in the Live area the notes between them. */
        val entries: List<ChatEntry> = emptyList(),
        /** [entries] are the chat's, not the empty start. */
        val loaded: Boolean = false,
        /** The chat goes on before, and after, [entries]. */
        val hasOlder: Boolean = false,
        val hasNewer: Boolean = false,
        /** The last move of the window; null before the first. */
        val move: Int? = null,
        /** Where the list has to go; null once it is there ([Intent.Placed]). Nothing counts as seen until then. */
        val place: Place? = null,
        /** "N new messages"; null when nothing was unread as the chat opened. */
        val line: Line? = null,
        /** The unread messages of the chat. What is on the screen is read, so while it shows these are below. */
        val unread: Int = 0,
        /** The replies whose quotes were tapped, the last one at the end: the button down goes back to them first. */
        val returns: List<MessageKey> = emptyList(),
        /** Messages out of the window that are still needed ([missing]). */
        val kept: List<ChatMessage> = emptyList(),
        val text: String = "",
        /** A send waits for its commit; the draft stays until then (architecture §8.3). */
        val committing: Boolean = false,
        /** Selection mode while not empty. A selected message can be out of the window ([selected]). */
        val selection: Set<MessageKey> = emptySet(),
        /** Searching in this chat; null when the search is closed. */
        val search: Search? = null,
        /** The message the draft replies to; null when it is not a reply. */
        val replyTo: MessageKey? = null,
        /** A message of yours is edited in the composer; [text] and [replyTo] stay the draft's. */
        val editing: Editing? = null,
        /** The original of the last tapped quote. */
        val original: MessageKey? = null,
        /** Counts the taps on quotes, so that a second one highlights the same original again. */
        val originalShown: Int = 0,
        /** The voice note that plays or is paused; null when none. */
        val playback: Playback? = null,
        /** The voice notes of this chat played since the app started: no unplayed dot. */
        val played: Set<MessageKey> = emptySet(),
        /** The covered photos that were tapped. Never stored: the next visit covers them again. */
        val uncovered: Set<MessageKey> = emptySet(),
    ) {
        val messages: List<ChatMessage> by lazy(LazyThreadSafetyMode.NONE) { entries.filterIsInstance<ChatMessage>() }

        /** [entries] as the list shows them ([inRows]). */
        val rows: List<List<ChatEntry>> by lazy(LazyThreadSafetyMode.NONE) { entries.inRows() }

        /** The selected messages in display order. */
        val selected: List<ChatMessage>
            get() = if (selection.isEmpty()) emptyList() else (messages + kept).filter { it.key in selection }.sortedBy { it.at }

        /** The message [key], in the window or kept. */
        fun message(key: MessageKey): ChatMessage? = messages.firstOrNull { it.key == key } ?: kept.firstOrNull { it.key == key }

        /** You blocked the peer of this private chat (ADR-060): it can be read, and nothing goes to them. The draft stays. */
        val blocked: Boolean get() = header?.peer?.blocked == true

        /** Null until the header is loaded: nothing that depends on the kind is done before. Less while [blocked]. */
        val can: ChatCapabilities? get() = header?.kind?.capabilities?.let { if (blocked) it.withoutPeer() else it }

        /** Nobody is in the Live area: what you send is kept as not sent. */
        val nobodyNear: Boolean get() = header?.inArea == 0

        val canSend: Boolean
            get() = editing == null && !committing && !blocked && normalized(text) != null

        /** The edited text can be stored; also when it is the old one, which only ends the edit. */
        val canSaveEdit: Boolean
            get() = editing.let { it != null && !it.saving && normalizedEdit(it) != null }

        /** The limit of what is edited, in bytes of UTF-8. */
        val maxEditBytes: Int?
            get() = if (editing?.caption == true) PhotoLimits.MAX_CAPTION_BYTES else can?.maxTextBytes

        /** [text] as it is stored; null when it is empty, too long, or before the kind is known. */
        fun normalized(text: String): String? = can?.let { MessageText.normalize(text, it.maxTextBytes) }

        /** [text] of [edit] as it is stored; null when it is too long, or empty and no caption: a photo needs none. */
        fun normalizedEdit(edit: Editing, text: String = edit.text): String? = when {
            !edit.caption -> normalized(text)
            text.isBlank() -> ""
            else -> MessageText.normalize(text, PhotoLimits.MAX_CAPTION_BYTES)
        }

        /** The chat has no line yet, and its kind greets. */
        val canGreet: Boolean get() = can?.hasGreeting == true && loaded && entries.isEmpty()
    }

    /** [text]: what stands in the composer for the message [key], the [caption] of a photo or a text. [saving]: it is being stored. In no draft and in no log. */
    data class Editing(val key: MessageKey, val text: String, val caption: Boolean = false, val saving: Boolean = false) {
        override fun toString(): String = "Editing(***)"
    }

    /** [positionMs] into the note [key]; [playing] false while paused. */
    data class Playback(val key: MessageKey, val positionMs: Long, val playing: Boolean)

    /**
     * [at]: the entry the list goes to, null for the end of the chat. [offset]: where the list stood when the chat was left, [at] the
     * last one on the screen and so much of it below the edge, in dp; null: [at] comes near the top.
     */
    data class Place(val move: Int, val at: MessageKey?, val offset: Int? = null)

    /** The line stands before the message [before]. [count]: how many were unread when the chat opened. */
    data class Line(val before: MessageKey, val count: Int)

    /**
     * [matches]: every message of the chat that holds [query], oldest first. [current]: the one the list shows; null when there is
     * none. [finding]: [matches] are not those of [query] yet.
     */
    data class Search(
        val query: String = "",
        val matches: List<MessageKey> = emptyList(),
        val current: MessageKey? = null,
        val finding: Boolean = false,
    )

    /** One-off events for the component; not kept in [State], so they never come back after a restore. */
    sealed interface Label {
        /** The phone could not store a change (mute, a delete, a reaction); the chat still shows what is stored. */
        data object NotSaved : Label

        /** A new reaction was refused: you already have the most a person can put on one message. */
        data object ReactionLimitReached : Label

        /** The reactions were refused as not valid; nothing changed. */
        data object ReactionRefused : Label

        /** Delete for everyone was refused: not every message was yours. Nothing was deleted. */
        data object DeleteRefused : Label

        /** The text was not stored and not sent; it is still in the field. */
        data object SendRefused : Label

        /** The message may not be changed any more (too old by now); what was typed is still in the composer. */
        data object EditRefused : Label

        /** The wave was not stored and not sent; it can be tapped again. */
        data object GreetingRefused : Label

        /** Send again found nobody either; the message stays as it is. */
        data object StillNobodyNear : Label

        /** A failed message could not go back to the Outbox; it is still failed. */
        data object NotQueuedAgain : Label

        /** A failed message is past the limit for Send again; it is still failed. */
        data object TooOldToSendAgain : Label

        data class OpenChat(val chat: ChatId) : Label

        /** Message privately: there is no chat to open. */
        data object NoPrivateChat : Label

        /** The recorded note did not encode or was not stored; the draft is gone. */
        data object VoiceSendRefused : Label

        /** The original of a tapped quote, or the message that was edited, does not exist any more. */
        data object MessageGone : Label

        /** Nothing of the note can be played yet: its first part has not arrived. */
        data object VoiceNotHereYet : Label

        /** The note arrived damaged ([com.yet1other.bit.domain.chat.VoiceState.Broken]) or this phone cannot play it. */
        data object VoiceNotPlayable : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class HeaderLoaded(val header: ChatHeader?) : Msg
        /** [offset]: of its place ([Place.offset]), when it is the stored one. */
        data class WindowLoaded(val window: HistoryWindow, val offset: Int? = null) : Msg

        /** Of the messages [asked] for out of the window, [found] are still there. */
        data class KeptLoaded(val asked: Set<MessageKey>, val found: List<ChatMessage>) : Msg
        data class Placed(val move: Int) : Msg
        data class ReturnsChanged(val keys: List<MessageKey>) : Msg
        data class TextChanged(val text: String) : Msg
        data class Committing(val on: Boolean) : Msg
        data class SelectionToggled(val keys: Set<MessageKey>) : Msg
        data object SelectionCleared : Msg
        data class SearchChanged(val search: Search?) : Msg
        data class ReplyChanged(val key: MessageKey?) : Msg

        /** Null: the composer is the draft's again. */
        data class EditChanged(val editing: Editing?) : Msg
        data class OriginalShown(val key: MessageKey?) : Msg
        data class PlaybackChanged(val playback: Playback?) : Msg
        data class Played(val keys: Set<MessageKey>) : Msg
        data class Uncovered(val keys: Set<MessageKey>) : Msg
    }
}

/** What is left while the peer is blocked: everything that stays on this phone. */
internal fun ChatCapabilities.withoutPeer(): ChatCapabilities = copy(
    hasGreeting = false,
    canReply = false,
    reactionsPerPerson = 0,
    canDeleteForEveryone = false,
    canEdit = false,
    canAttach = false,
    showsTyping = false,
    sendsVoice = false,
)

/** Yours, and its Outbox time limit ended or a block cancelled it. It stays until you send it again or delete it. */
internal val ChatMessage.failed: Boolean get() = mine && status == DeliveryStatus.Failed

/** Yours, and Send again offers it once more: it [failed], or its offer was stopped or ended. */
internal val ChatMessage.canGoAgain: Boolean get() = failed || mine && file?.state in setOf(FileState.Cancelled, FileState.Expired)

/** What the wave of an empty chat sends: an ordinary text message. */
internal const val Greeting: String = "\uD83D\uDC4B"

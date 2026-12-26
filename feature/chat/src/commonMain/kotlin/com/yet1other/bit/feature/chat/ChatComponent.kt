package com.yet1other.bit.feature.chat

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.chat.dialog.clear.ClearHistoryComponent
import com.yet1other.bit.feature.chat.dialog.delete.DeleteMessagesComponent
import com.yet1other.bit.feature.chat.files.FilePlace
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.link.LinkMenuComponent
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent
import com.yet1other.bit.feature.chat.panel.emoji.EmojiPanelComponent
import com.yet1other.bit.feature.chat.photos.PhotosComponent
import com.yet1other.bit.feature.chat.photos.PickedPhoto
import com.yet1other.bit.feature.chat.sendfile.PickedFile
import com.yet1other.bit.feature.chat.sendfile.SendFileComponent
import com.yet1other.bit.feature.chat.sheet.attach.AttachComponent
import com.yet1other.bit.feature.chat.sheet.emoji.EmojiPickerComponent
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent
import com.yet1other.bit.feature.chat.sheet.info.MessageInfoComponent
import com.yet1other.bit.feature.chat.sheet.reactions.ReactionsComponent
import com.yet1other.bit.feature.chat.sheet.text.SelectTextComponent
import com.yet1other.bit.feature.chat.viewer.PhotoViewerComponent
import com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent
import kotlinx.coroutines.flow.Flow

/** The [ChatComponent.Item.id] of the "new messages" line. */
internal const val NEW_MESSAGES_ID: String = "new"

/**
 * C3 private conversation (Chat.dc.html, Chat-states, Msgact, Msgact2, Reactions, Composer, Limits, Album).
 *
 * The Model carries what the current domain can do; the UI draws whatever it holds (capabilities, not dead
 * buttons). In the code today (M2): the header (code, identity colour, nearby or out of range, Bluetooth while
 * nearby), text messages with Queued / Sending / Sent / Delivered, day separators, bubble runs, the "Queued in
 * the Outbox" note, the composer with the byte counter (4 096 B, Limits) and Send, selection with Copy, and the
 * overlays [Menu.Message] (Copy, Info, Select), [Menu.Chat] (View profile) and [Sheet.Info] (status and time).
 *
 * Beyond the code, filled only by [PreviewChatComponent] (docs/architecture/12-milestones.md):
 * - M3: nicknames (announces, ADR-029), "via N hops", "seen 14:20", the no-peers banner, system lines from
 *   reachability.
 * - M4: Read and Failed, the Outbox time limit and Send again, reply and quotes, reactions (the quick six),
 *   per-step times in message info, Delete on this phone ([Dialog.DeleteMessages]).
 * - In the code although not in the milestones: Mute in the chat menu, and Clear history on this phone
 *   ([Dialog.ClearHistory]), which deletes the chat's messages here as Delete on this phone does.
 * - M5: verified, favorite.
 * - M7: files, albums and transfers, the attachment sheet ([Sheet.Attach]), avatar photos (ADR-016).
 * - M10: fast transfer ([Transport.FastTransfer], "Needs fast transfer").
 * - Not in the milestones (design only): Forward of photos, files and to groups ([Sheet.Forward] sends texts to private
 *   chats and Saved messages), and
 *   Pass 5 reactions (any emoji, several per person: [Sheet.EmojiPicker],
 *   [Sheet.Reactions]).
 * - Voice messages: private chats record in [recorderSlot] and send the note in parts (ADR-040 amendment); Saved
 *   messages keep it on this phone (ADR-052 amendment 1), Live has none.
 *
 * Search in the chat ([Model.search]) works on the messages on this phone; it needs nothing from the peer.
 *
 * Overlays are child components in slots: [menuSlot] (long press, chat menu), [sheetSlot], [dialogSlot],
 * [recorderSlot] (the recorder replaces the composer row while the mic is held or locked) and [panelSlot] (the emoji
 * section takes the keyboard's place under the composer).
 */
interface ChatComponent : BackHandlerOwner {
    val model: Value<Model>

    val menuSlot: Value<ChildSlot<*, Menu>>

    val sheetSlot: Value<ChildSlot<*, Sheet>>

    val dialogSlot: Value<ChildSlot<*, Dialog>>

    val recorderSlot: Value<ChildSlot<*, VoiceRecorderComponent>>

    /** What shows under the composer in place of the keyboard: the emoji section, or nothing. Back closes it. */
    val panelSlot: Value<ChildSlot<*, Panel>>

    /** A full page over the chat. Back closes it before anything else. */
    val pageSlot: Value<ChildSlot<*, Page>>

    /**
     * One-off notices the chat shows once as a short message (a snackbar), such as why a reaction was refused. Not
     * in [model]: a notice that nobody collects when it happens is dropped, so it never comes back after a rotation
     * or when the chat opens again.
     */
    val notices: Flow<Notice>

    /** A file for the system to open, share or save, once each. Dropped when nobody collects it, as [notices] are. */
    val fileRequests: Flow<FileRequest>

    fun onBackClicked()

    /** The list stands at [Model.place], the one of [move]. The component gives each place until the UI has said so. */
    fun onListPlaced(move: Int)

    /**
     * The [Item.id] of the [oldest] and of the [newest] line on the screen, days and the "new messages" line left out: when one of
     * them changes, and once after [onListPlaced]. Decides what is read and when more of the chat is loaded.
     */
    fun onRowsShown(oldest: String, newest: String)

    /**
     * Where the list stands, each time it moves: the [Item.id] of the last message on the screen and how much of it is [below] the
     * edge, in dp; null at the end of the chat. The chat opens there again.
     */
    fun onListStands(item: String?, below: Int)

    /**
     * The button down: back to the reply whose quote brought the user here, else to the first unread message below, else to the
     * newest message.
     */
    fun onDownClicked()

    /** The title pill (avatar and name): the profile ([Output.OpenProfile]). */
    fun onTitleClicked()

    /** More options: the chat menu. Only when [Model.hasMenu]. */
    fun onMoreClicked()

    /**
     * A tap on a bubble (or the screen reader's double tap): the message menu, as in Telegram for Android;
     * toggles the message while [Model.selection] is on. A message of big emoji ([Body.Text.bigEmoji]) opens its menu
     * on a long press instead, since a tap plays the emoji; the UI calls this for both.
     */
    fun onMessageClicked(key: MessageKey)

    /** A tap on the name above a bubble ([Item.Message.author]): the author's menu. */
    fun onAuthorClicked(key: MessageKey)

    /**
     * Long press on a link in the text of [key]: its menu. [text] is the link as written, [url] what it opens; the UI finds
     * them, as it draws them.
     */
    fun onLinkLongPressed(key: MessageKey, text: String, url: String)

    /** Long press: starts selection with this message; toggles it while selecting. Only when [Model.canSelect]. */
    fun onMessageLongPressed(key: MessageKey)

    /** Swipe left past the threshold: reply. Only when [Model.canReply] and [Item.Message.canReply]. */
    fun onMessageSwiped(key: MessageKey)

    /** Tap on the quote inside [key]'s bubble: the list goes to the original and highlights it, or [Notice.MessageGone]. */
    fun onQuoteClicked(key: MessageKey)

    /**
     * A reaction chip under [key]: removes yours, or adds the same emoji as the peer's. Adding past the limit gives
     * [Notice.ReactionLimit], as from the message menu's row and the emoji picker.
     */
    fun onReactionClicked(key: MessageKey, emoji: String)

    /** The +N chip: who reacted ([Sheet.Reactions]). */
    fun onMoreReactionsClicked(key: MessageKey)

    /**
     * "Send again" under a message that failed or that nobody in the Live area took ([Item.Message.sendAgain]).
     * [Notice.StillNobodyNear] when nobody takes it now either.
     */
    fun onSendAgainClicked(key: MessageKey)

    /** The play circle of a voice message: plays it, or pauses it while it plays ([Body.Voice.playing]). */
    fun onVoiceClicked(key: MessageKey)

    /**
     * A tap on the photo [key] ([Photo.key]): it opens in full size ([Page.Viewer]). A covered one is shown first, with the rest of its
     * album, until the chat is closed. Nothing for one that is not here ([Photo.arrival]).
     */
    fun onPhotoClicked(key: MessageKey)

    /**
     * A tap on the file [key], as [Body.File.tap] says: the peer's phone is asked for it, or [FileRequest.Open]. Nothing without one.
     */
    fun onFileClicked(key: MessageKey)

    /** Cancel under the file [key] ([Transfer.cancellable]): it stops on both phones, and what came of it is deleted. */
    fun onFileCancelClicked(key: MessageKey)

    /** The system has no app for the file [key]: [Notice.NoAppForFile]. */
    fun onFileNotOpened(key: MessageKey)

    /** Share of that notice: [FileRequest.Share]. */
    fun onFileShareClicked(key: MessageKey)

    /** The user chose where [FileRequest.Save] goes. [Notice.FileSaved], or [Notice.FileNotSaved]. */
    fun onFilePlaceChosen(key: MessageKey, place: FilePlace)

    /** The JPEG of the photo [key], checked; null until it is all here, when it is broken, and while it is [Body.Photos.covered]. */
    suspend fun photo(key: MessageKey): ByteArray?

    /**
     * The whole text after typing. The cursor counts as at its end until [onCursorChanged] says otherwise. [edited] is the message
     * whose text it is ([Composer.editing] of the field that was typed in), null for the draft; ignored when that is not the present one.
     */
    fun onTextChanged(text: String, edited: MessageKey?)

    /**
     * Where the field's cursor is (UTF-16 offsets; [start] is less than [end] for a selection). The emoji section types
     * and deletes there. [edited] as in [onTextChanged].
     */
    fun onCursorChanged(start: Int, end: Int, edited: MessageKey?)

    /** The emoji button in the composer: opens the emoji section ([panelSlot]) in place of the keyboard or the attach section, or closes it for the keyboard. */
    fun onEmojiPanelClicked()

    /** The text field was focused (the keyboard is coming up): the open section closes. */
    fun onComposerFocused()

    fun onSendClicked()

    /** The wave of an empty chat ([Model.greeting]): sends it as a message. The draft and the reply stay. */
    fun onGreetingClicked()

    /**
     * The attach button: opens the attach section ([panelSlot]) with [items] in place of the keyboard or the emoji section, or closes it
     * for the keyboard. Only when [Composer.canAttach]. With nothing but the system's picker to offer, the UI opens that at once instead.
     */
    fun onAttachClicked(items: List<AttachPanelComponent.Item>)

    /** The camera did not open: [Notice.CameraUnavailable]. */
    fun onCameraUnavailable()

    /**
     * [photos] from the system's picker, in the order they were picked, from the camera or from the clipboard; none when it was cancelled.
     * Only when [Composer.canAttach].
     */
    fun onPhotosPicked(photos: List<PickedPhoto>)

    /** [file] from the system's file picker: its page opens ([Page.File]). Only when [Composer.canAttach]. */
    fun onFilePicked(file: PickedFile)

    /**
     * The mic is pressed. With [Voice.Available] the recorder opens in [recorderSlot]; with [Voice.NotAvailable]
     * nothing happens (the UI shows the "Not available yet" tooltip itself).
     */
    fun onMicPressed()

    /**
     * The mic is activated with no finger held on it: a screen reader's double tap, a keyboard, a mouse click. As
     * [onMicPressed], but the recorder opens hands free ([VoiceRecorderComponent.Phase.Locked]): Delete, Pause and Send
     * from the start, nothing to hold.
     */
    fun onMicClicked()

    fun onReplyCancelled()

    /** The cross of the strip over an edit ([Composer.editing]), as Back does: nothing changes, and the draft is in the field again. */
    fun onEditCancelled()

    /** The strip itself: the list goes to the message that is edited. */
    fun onEditedMessageClicked()

    /** Unblock in place of the composer ([Composer.blocked]). */
    fun onUnblockClicked()

    /** Undo of [Notice.Blocked]. */
    fun onUndoBlockClicked(peer: PeerId)

    fun onSelectionCancelled()

    /**
     * An action of the selection bar ([Selection.actions]). For [SelectionAction.Copy] the UI puts
     * [Selection.copyText] on the clipboard first, then calls this; the selection ends.
     */
    fun onSelectionActionClicked(action: SelectionAction)

    /** The search field changed ([Model.search]); the newest message that holds the text becomes current. */
    fun onSearchQueryChanged(query: String)

    /** Up in the search bar: the older match. Only when [Search.canGoOlder]. */
    fun onSearchOlderClicked()

    /** Down in the search bar: the newer match. Only when [Search.canGoNewer]. */
    fun onSearchNewerClicked()

    /** Close in the search bar (or back): the top bar returns. */
    fun onSearchClosed()

    data class Model(
        /**
         * What kind of chat this is; null until its header is loaded, and then nothing that depends on it is offered, no composer either.
         *
         * Saved messages (C16, ADR-052): notes and forwarded copies on this phone only. The header reads
         * "Saved messages · Only on this phone" with no reach, typing, transport or profile; messages have no
         * status, and the reactions are yours only; the composer says "Note to yourself"; the list opens with "Only on this phone.
         * Nothing here is sent."
         *
         * The Live area (C5, ADR-044 §8): public. The header reads "Live area · 12 in this area · Public" ([inArea]);
         * the name and the code stand above each run of a peer's bubbles ([Item.Message.author]).
         */
        val kind: ChatKind?,
        val peer: Peer,
        val reach: Reach,
        /** The peer is typing now: "typing…" takes the reach text's place in the header. */
        val typing: Boolean = false,
        /** How the peer is reached while reachable; null when out of range. */
        val transport: Transport?,
        /** "No peers nearby" banner: nobody is in the area (M3, area counts). */
        val noPeers: Boolean,
        /** The Live area: other phones in it now, 0 = nobody. Null in every other chat. */
        val inArea: Int? = null,
        /** More options has something to offer. */
        val hasMenu: Boolean = true,
        /** A long press selects; without it, it opens the message menu as a tap does. */
        val canSelect: Boolean = true,
        /** Swipe to reply exists (M4). */
        val canReply: Boolean,
        /** A tap on a reaction adds or takes back yours, and "+N" opens who reacted. Off while the peer is blocked. */
        val canReact: Boolean = true,
        /** A part of the chat in display order, oldest first. Empty: the empty state ("No messages yet"), once [loaded]. */
        val items: List<Item>,
        /** Where the list has to go now; null: it stays where it is, whatever changes in [items]. */
        val place: ListPlace? = null,
        /** The chat goes on after [items]: their last one is not its newest line. */
        val hasNewer: Boolean = false,
        /** The number on the button down: the unread messages below what is on the screen. */
        val unreadBelow: Int = 0,
        /** The kind and the messages are the chat's, not the empty start. */
        val loaded: Boolean = true,
        /** The emoji that one tap sends from the empty state; null where the chat offers none. */
        val greeting: String? = null,
        val composer: Composer,
        /** Selection mode: the selection bar replaces the top bar. Null when not selecting. */
        val selection: Selection?,
        /**
         * Search in this chat (Telegram's "Search" in the chat menu): the search bar replaces the top bar while
         * not selecting. The current match is the message with [Item.Message.highlighted]. Null when closed.
         */
        val search: Search? = null,
    )

    /**
     * The list goes to the item with the id [item], or to the newest message when it is null. Each [move] is another one. [below]: the
     * item is the last one on the screen with so much of it below the edge, in dp, as the user left it; null: it comes near the top.
     */
    data class ListPlace(val move: Int, val item: String?, val below: Int? = null)

    /**
     * [finding]: the numbers are still those of the query before. [count] messages hold [query]; [position] is the current one counted from the newest ("1 of 3"), 0 when
     * nothing matches. Matches are whole text messages, case ignored.
     */
    data class Search(
        val query: String,
        val count: Int,
        val position: Int,
        val canGoOlder: Boolean,
        val canGoNewer: Boolean,
        val finding: Boolean = false,
    )

    data class Peer(
        val name: PeerName,
        val initial: String,
        /** Identity colour (first fingerprint byte mod 8); null: neutral. */
        val colorIndex: Int?,
        /** M5. */
        val verified: Boolean,
        /** M5. */
        val favorite: Boolean,
        /** The chat's muted flag: set on Chats or in the chat menu. */
        val muted: Boolean,
        /** Null when it is not known: [initial] on [colorIndex]. */
        val avatar: Avatar? = null,
    )

    /** Reach of the peer (status icon map: radar, route, link_off). */
    sealed interface Reach {
        data object Nearby : Reach

        /** M3. */
        data class ViaHops(val hops: Int) : Reach

        /** [lastSeen]: "14:20" (M3); null when not known. */
        data class OutOfRange(val lastSeen: String?) : Reach
    }

    /** Status icon map: bluetooth, wifi_tethering. */
    enum class Transport { Bluetooth, FastTransfer }

    sealed interface Item {
        /** Stable key for the list. */
        val id: String

        data class Day(val day: DayLabel) : Item {
            override val id: String get() = "day:$day"
        }

        /** "2 new messages" divider above the message that was the first unread one when the chat opened. */
        data class NewMessages(val count: Int) : Item {
            override val id: String get() = NEW_MESSAGES_ID
        }

        /** A centred system line with its icon (M3 reachability, M5 block). [time]: "14:20" where it has one. */
        data class System(
            override val id: String,
            val event: SystemEvent,
            val time: String?,
            /** Whom [event] is about, where it is not the peer of the chat. */
            val name: PeerName? = null,
        ) : Item

        data class Message(
            /** Of an album: its first photo's. What is done with it is done to all of them. */
            val key: MessageKey,
            val mine: Boolean,
            val body: Body,
            val time: String,
            /** Own messages only. */
            val status: MessageStatus?,
            /** The small line under the bubble. */
            val note: Note? = null,
            /** M4. */
            val quote: Quote? = null,
            /** Chips under the bubble; null when nobody reacted (M4). */
            val reactions: Reactions? = null,
            /** Joins the previous bubble of the same side (2 dp gap, 4 dp inner corners). */
            val joined: Boolean = false,
            val selected: Boolean = false,
            /** The original of a tapped quote, highlighted for a moment (M4). */
            val highlighted: Boolean = false,
            /** Another number while [highlighted]: highlight it once more. */
            val highlight: Int = 0,
            /** Send again under the message: [Note.NotSent] or [Note.Failed]. */
            val sendAgain: Boolean = false,
            /** False for a message that nobody has: there is nothing to answer. */
            val canReply: Boolean = true,
            /** Saved messages: "Forwarded from Sam" above a copy of the peer's message; null for your own. */
            val forwardedFrom: String? = null,
            /** Who wrote it, where several people write; null for your own and in a chat of two. */
            val author: Author? = null,
            /** "edited" before the time: its text was changed after it was sent. */
            val edited: Boolean = false,
        ) : Item {
            override val id: String get() = key.value
        }
    }

    data class Author(
        val id: PeerId,
        val name: PeerName,
        val initial: String,
        val avatar: Avatar,
        val verified: Boolean,
    )

    enum class SystemEvent {
        /** link_off "Sam went out of range at 14:20". */
        WentOutOfRange,

        /** radar "Sam is nearby. Sending photos and files". */
        CameNearby,

        /** block "You blocked Sam at 14:30". */
        Blocked,

        /** smartphone "Only on this phone. Nothing here is sent." at the top of Saved messages. */
        OnlyOnThisPhone,

        /** public "Public. Not encrypted. Anyone in this area can read this." at the top of the Live area. */
        PublicArea,

        /** radar "Alex joined the area" ([Item.System.name]). */
        JoinedArea,

        /** link_off "You left the area at 14:40". */
        LeftArea,
    }

    sealed interface Body {
        /** What Copy takes and Select text shows; null when there is no text. */
        val words: String? get() = null

        /**
         * [bigEmoji]: the one to three emoji of a text that is nothing else, when the message has no quote or
         * "Forwarded from" line (Big-emoji.dc.html): drawn large without a bubble. Empty for any other text.
         */
        data class Text(val text: String, val bigEmoji: List<String> = emptyList()) : Body {
            override val words: String get() = text
        }

        /**
         * A file, or one large photo as a file row (M7), with its [caption] under it. [transfer]: while it moves; null when done. [bytes]: null in a
         * quote, which knows only the name. [state]: how far it is, for a message of the list; null where only the file is named. [tap]: what
         * a tap on it does; null opens the menu, as on any bubble.
         */
        data class File(
            val name: String,
            val bytes: Long?,
            val photo: Boolean,
            val transport: Transport?,
            val transfer: Transfer?,
            val caption: String = "",
            val state: FileState? = null,
            val tap: FileTap? = null,
        ) : Body {
            override val words: String? get() = caption.ifEmpty { null }
        }

        /**
         * A photo, or an album as a grid (ADR-049, Album.dc.html): 1 photo in its shape (height clamped 120-320 dp), 2 side by side, 3 as
         * 1 + 2, 4 as 2 x 2, 5 and more as 4 tiles with "+N" on the last. [caption] stands under them. In a quote, a menu or a sheet,
         * where only the words are shown, [photos] is empty.
         */
        data class Photos(
            val photos: List<Photo>,
            val caption: String,
            /** From a peer you never wrote to: only the blurred shapes, until a tap ([ChatComponent.onPhotoClicked]). */
            val covered: Boolean = false,
        ) : Body {
            override val words: String? get() = caption.ifEmpty { null }
        }

        /** A voice message (Voice-recorder phase 7). */
        data class Voice(
            val duration: String,
            /** Bar heights 0..1. */
            val levels: List<Float>,
            /** Incoming and not played: the primary dot. */
            val played: Boolean,
            /** While playing: "0:05"; null otherwise. */
            val position: String?,
            /** While playing: the share of bars filled, 0..1. */
            val progress: Float?,
            /** It plays now: the circle shows pause. Paused keeps [position] and [progress]. */
            val playing: Boolean = false,
            /** An incoming note that is not all here; null once it is (and always for your own). */
            val arrival: Arrival? = null,
        ) : Body

        /** Content this build cannot open (ChatMessage.needsUpdate): "Update bitMessages to open this". */
        data object NeedsUpdate : Body
    }

    /** How much of an incoming voice note or photo is on this phone. */
    sealed interface Arrival {
        /** "3 of 12 received": parts still on their way. */
        data class Partly(val here: Int, val of: Int) : Arrival

        /** "Not received": the parts did not make it, or the sender's 72 h passed. */
        data object NotReceived : Arrival

        /** "Not enough space": this phone takes nothing new until some is free. */
        data object NoSpace : Arrival
    }

    enum class FileTap {
        /** Asks for the peer's file, also once more after it was stopped or came damaged. */
        Download,

        /** The system shows it. Never for a file that could install or run something ([com.yet1other.bit.domain.file.FileName.canBeOpened]). */
        Open,
    }

    /** For the system's own screens; [path] is a readable copy that stays for a few minutes, under the name of the file. */
    sealed interface FileRequest {
        val key: MessageKey
        val path: String

        /** [onFileNotOpened] when there is no app for it. */
        data class Open(override val key: MessageKey, override val path: String) : FileRequest

        data class Share(override val key: MessageKey, override val path: String) : FileRequest

        /** The user picks the place: [onFilePlaceChosen]. [name] is offered as the name. */
        data class Save(override val key: MessageKey, override val path: String, val name: String) : FileRequest
    }

    data class Transfer(
        /** 0..1. */
        val progress: Float,
        val doneBytes: Long,
        val totalBytes: Long,
        val transport: Transport?,
        /** "Waiting to connect": not started yet. */
        val waiting: Boolean,
        /** A Cancel button under the bubble. */
        val cancellable: Boolean,
    )

    /**
     * [width], [height] and [blurhash] are the sender's claim: the shape and the blurred picture until [ChatComponent.photo] gives the
     * real one.
     */
    data class Photo(
        val key: MessageKey,
        val width: Int,
        val height: Int,
        val blurhash: String,
        /** Null once it is all here. */
        val arrival: Arrival? = null,
    )

    sealed interface Note {
        /** "Read 14:04" (M4). */
        data class Read(val time: String) : Note

        /** "Queued in the Outbox"; with "· fails in 47 h" once the Outbox has a time limit (M4). */
        data class Queued(val failsInHours: Int?) : Note

        /** "This photo goes when Sam is nearby." / "This file goes …" by the body (M7, ADR-023). */
        data object WaitsForNearby : Note

        /** "Not delivered." in the error colour: its time in the Outbox ended (M4), or a block cancelled it (ADR-060). */
        data object Failed : Note

        /** "Not delivered. Too old to send again." in the error colour: failed, and past the limit for Send again. */
        data object TooOldToSendAgain : Note

        /** "Not sent" in the error colour: nobody in the Live area took it. */
        data object NotSent : Note

        /** "Paused: Sam is out of range. Resumes when Sam is back." (M7). */
        data object Paused : Note
    }

    /**
     * A quoted message: in a bubble, and as the reply draft above the composer. [from] is the author of a forwarded copy
     * in Saved messages, shown in place of "You" or the peer's name. [author]: who wrote it, when it is not you; null for a peer nothing is known of.
     */
    data class Quote(
        val key: MessageKey,
        val mine: Boolean,
        val body: Body,
        val from: String? = null,
        val author: PeerName? = null,
        /** False: this phone does not have the original, and the quote says only that. */
        val isHere: Boolean = true,
        /** Of [author], where several people write; null in a chat of two. */
        val avatar: Avatar? = null,
    )

    /** Up to 5 chips, else 4 chips and [more] ("+N", opens who reacted). The peer's emoji first, then yours. */
    data class Reactions(val chips: List<ReactionChip>, val more: Int)

    data class ReactionChip(
        val emoji: String,
        /** 1 or 2 in a private chat; the UI shows the number from 2. */
        val count: Int,
        /** Yours is in it: selected (secondary container); a tap removes it. */
        val mine: Boolean,
        /** Yours, not delivered yet: 50 % opacity, no Outbox card. */
        val pending: Boolean,
    )

    data class Composer(
        val text: String,
        val canSend: Boolean,
        /** From 80 % of the limit (Limits rule 1); null below. */
        val counter: Counter?,
        /** "Replying to Sam: …" above the field (M4). */
        val reply: Quote?,
        /** The peer is out of range: placeholder "Message (goes to Outbox)". */
        val toOutbox: Boolean,
        /** Attach photo or file (M7). */
        val canAttach: Boolean,
        val voice: Voice,
        /** You blocked the peer: "You blocked Sam" and Unblock replace the composer. */
        val blocked: Boolean,
        /** Nobody is in the Live area: said above the field, which stays on. */
        val nobodyNear: Boolean = false,
        /**
         * One of your messages is edited: [text] is its text, a check mark stands for Send, and there is no mic and no [reply]. The
         * draft waits behind it. Null: the composer is for a new message.
         */
        val editing: Editing? = null,
    )

    /** The strip "Edit message" above the field: the message [key] as it still is in the chat. [caption]: of a photo, and it may be empty. */
    data class Editing(val key: MessageKey, val before: Body, val caption: Boolean = false)

    /**
     * Characters you can still type: bytes left ÷ bytes of the last character (Latin 1, Cyrillic 2, emoji 4).
     * [over]: [left] is negative, Send is off and the hint shows ("Too long to send. Shorten it or send it in
     * two parts.").
     */
    data class Counter(val left: Int, val over: Boolean)

    enum class Voice {
        /** No mic: this chat never takes voice messages. */
        None,

        /** The mic shows, disabled (Saved messages); long press or focus shows "Not available yet". */
        NotAvailable,

        /** Hold to record ([recorderSlot]). */
        Available,
    }

    data class Selection(
        val count: Int,
        /** The selection bar's actions; Default: Copy, Edit (exactly one, or one album, that can be edited), Forward (texts, and photos that are here) and Delete. */
        val actions: List<SelectionAction>,
        /** The selected texts in list order, one per line: what Copy puts on the clipboard. */
        val copyText: String,
    )

    enum class SelectionAction { Copy, Edit, Forward, Delete }

    sealed interface Menu {
        class Message(val component: MessageMenuComponent) : Menu

        class Chat(val component: ChatMenuComponent) : Menu

        /** Opens at the name above [message]. */
        class Author(val message: MessageKey, val component: AuthorMenuComponent) : Menu

        /** Opens at the link in [message]. */
        class Link(val message: MessageKey, val component: LinkMenuComponent) : Menu
    }

    sealed interface Sheet {
        class Info(val component: MessageInfoComponent) : Sheet

        /** The text of one message, to copy a part of it. */
        class SelectText(val component: SelectTextComponent) : Sheet

        /** Every emoji, from the "+" in the message menu's reaction row. */
        class EmojiPicker(val component: EmojiPickerComponent) : Sheet

        /** Who reacted, from the +N chip. */
        class Reactions(val component: ReactionsComponent) : Sheet

        /** M7: Preview only. */
        class Attach(val component: AttachComponent) : Sheet

        /** Not in the milestones: Preview only. */
        class Forward(val component: ForwardComponent) : Sheet
    }

    sealed interface Page {
        /** The picked photos with a caption, before they are sent. */
        data class Photos(val component: PhotosComponent) : Page

        /** The picked file with a caption, before it is sent. */
        data class File(val component: SendFileComponent) : Page

        /** A photo in full size. */
        data class Viewer(val component: PhotoViewerComponent) : Page
    }

    sealed interface Panel {
        /** The emoji section of the composer. */
        class Emoji(val component: EmojiPanelComponent) : Panel

        /** What can be attached: photos, the camera, a file, the clipboard. */
        class Attach(val component: AttachPanelComponent) : Panel
    }

    sealed interface Dialog {
        class DeleteMessages(val component: DeleteMessagesComponent) : Dialog

        /** Clear history on this phone, from the chat menu. */
        class ClearHistory(val component: ClearHistoryComponent) : Dialog

        /** "Block Sam?", from the chat menu, or in the Live area from a message or the name above it. */
        class Block(val component: BlockPeerComponent) : Dialog
    }

    sealed interface Notice {
        /** The phone could not store a change; the chat still shows what is stored. */
        data object NotSaved : Notice

        /**
         * A new reaction was refused: you already have [max] different emoji on that message
         * ([com.yet1other.bit.domain.chat.MessageReactions.MAX_PER_PERSON]). Removing one of yours always works.
         */
        data class ReactionLimit(val max: Int) : Notice

        /** Your reaction could not be set; nothing changed. */
        data object ReactionFailed : Notice

        /** Delete for everyone was refused, and nothing was deleted. */
        data object DeleteFailed : Notice

        /** The text could not be sent; it is still in the field. */
        data object SendFailed : Notice

        /** The wave could not be sent; it can be tapped again. */
        data object GreetingFailed : Notice

        /** Send again: nobody is near now either; the message stays as not sent. */
        data object StillNobodyNear : Notice

        /** A failed message could not be sent again; it is still there. */
        data object SendAgainFailed : Notice

        /** Send again: the message got too old for it while it was on screen; it stays failed. */
        data object TooOldToSendAgain : Notice

        /** Message privately: the private chat could not be opened. */
        data object NoPrivateChat : Notice

        /** The recorded voice message could not be sent, or in Saved messages not stored; the recording is gone. */
        data object VoiceSendFailed : Notice

        /** The message is too old by now to be edited. What was typed is still in the field. */
        data object TooOldToEdit : Notice

        /** The user did not let the app use the camera, or there is none that takes a photo. */
        data object CameraUnavailable : Notice

        /** "No app on this phone can open this file", with Share ([onFileShareClicked]). */
        data class NoAppForFile(val key: MessageKey) : Notice

        /** There is no copy to open, share or save: "This file cannot be read." */
        data object FileUnreadable : Notice

        data object FileSaved : Notice

        data object FileNotSaved : Notice

        /** The original of a tapped quote, or the message that was edited, does not exist any more. */
        data object MessageGone : Notice

        /** Nothing of this voice message has arrived yet. */
        data object VoiceNotHereYet : Notice

        /** This voice message cannot be played: it arrived broken or does not decode. */
        data object VoiceNotPlayable : Notice

        /** The hold recorded nothing ([com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent.Output.Unavailable]). */
        data class VoiceUnavailable(val reason: VoiceRecorderComponent.Reason) : Notice

        /** A tap on the mic records nothing: "Hold to record" ([VoiceRecorderComponent.Output.TooShort]). */
        data object HoldToRecord : Notice

        /**
         * "Forwarded to 2 chats", or "Saved to Saved messages" when [toSavedOnly]: every text is stored there or in the
         * Outbox.
         */
        data class Forwarded(val chats: Int, val toSavedOnly: Boolean) : Notice

        /** Nothing was forwarded or saved ([toSavedOnly]); [some]: only a part was. */
        data class ForwardFailed(val some: Boolean, val toSavedOnly: Boolean) : Notice

        /**
         * "Alex blocked" with Undo ([onUndoBlockClicked]), in the Live area: their messages are gone from it. A private chat says it in place
         * of the composer.
         */
        data class Blocked(val peer: PeerId, val name: PeerName) : Notice

        /**
         * "Copied": Copy put the text on the clipboard. The UI shows it where the system shows no notice of its own
         * (iOS, and Android below 13).
         */
        data object Copied : Notice
    }

    sealed interface Output {
        data object Back : Output

        data class OpenProfile(val chat: ChatId) : Output

        /** Message privately: the private chat of somebody who writes here. */
        data class OpenChat(val chat: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, chat: ChatId, onOutput: (Output) -> Unit): ChatComponent
    }
}

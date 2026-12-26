package com.yet1other.bit.domain.chat

import kotlin.jvm.JvmInline
import com.yet1other.bit.domain.live.LiveText
import com.yet1other.bit.domain.peer.Peer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@JvmInline
value class ChatId(val value: Long)

/** A message as the UI knows it; the id is opaque (hex of the 16-byte message id). */
@JvmInline
value class MessageKey(val value: String)

/**
 * Delivery of an own message (architecture §4.3; Sent = the next phone has it, ADR-028; Read = the peer's read
 * receipt reached it, ADR draft 2026-12-11). Failed and Cancelled come with M4.
 * The UI maps each value to exactly one icon (13-ui-coverage.md, status icon map).
 */
/** [Failed]: the Outbox gave up after its time limit (a voice note after 72 h, draft ADR-040 amendment §3a). */
enum class DeliveryStatus { Queued, Sending, Sent, Delivered, Read, Failed }

/**
 * A Home row (C2). [peer] is who the chat is with: name and avatar come from it (ADR-055). [peerCode] is the code of
 * [peer]; it goes when nothing reads it any more.
 */
data class ChatSummary(
    val id: ChatId,
    val peerCode: String,
    val nearby: Boolean,
    val lastMessage: LastMessage?,
    val lastActivity: Instant,
    /** In the Pinned section. Never with [archived]. */
    val pinned: Boolean = false,
    /** On the Archived page, not in Chats; still found by search. */
    val archived: Boolean = false,
    /** Shows the muted icon and keeps an archived chat archived when the peer writes (notifications come in M8). */
    val muted: Boolean = false,
    /** Messages from the peer since the chat was last on screen with its newest messages (task 6). */
    val unread: Int = 0,
    /** Null only in Saved messages: the repository names every private chat's peer, also before the first announce. */
    val peer: Peer? = null,
)

data class LastMessage(
    /** Of the message described here: a notification marks read up to it, not up to one that came meanwhile. */
    val key: MessageKey,
    val text: String,
    val mine: Boolean,
    /** Null for a message from the peer. */
    val status: DeliveryStatus?,
    val at: Instant,
    /** The length of a voice note ([text] is empty then); null for a text. */
    val voice: Duration? = null,
    /**
     * Content this build cannot open ([ChatMessage.needsUpdate]: a kind it does not know, or a voice note in a codec it
     * cannot play); [text] is empty and [voice] null, and the row reads "Update BitMessage to open this".
     */
    val needsUpdate: Boolean = false,
    /** A photo; [text] is its caption, often empty. */
    val photo: Boolean = false,
    /** The name of a file; [text] is its caption, often empty. */
    val file: String? = null,
)

/**
 * What kind of chat this is (ADR-044). A kind is added with its first user, never ahead of it. "Not known yet" is no
 * kind: whoever has no header yet holds null.
 */
sealed interface ChatKind {
    /**
     * What a chat of this kind can do. A screen asks this, not the kind, so a kind gets a feature in one place. The
     * kind itself is still asked for how a chat looks: its name, its icon, the lock.
     */
    val capabilities: ChatCapabilities
        get() = when (this) {
            is Private -> ChatCapabilities(
                hasProfile = true, showsAuthors = false, hasGreeting = true,
                canReply = true, reactionsPerPerson = MessageReactions.MAX_PER_PERSON,
                canDeleteForEveryone = true, canEdit = true, hasDeliveryInfo = true, maxTextBytes = MessageText.MAX_BYTES,
                acceptsForwards = true, canAttach = true, showsTyping = true,
                canSelect = true, canForward = true, canSearch = true, canDeleteMessages = true,
                canPin = true, canMute = true, canArchive = true, canDelete = true, sendsVoice = true,
            )
            Saved -> ChatCapabilities(
                hasProfile = false, showsAuthors = false, hasGreeting = false,
                canReply = true, reactionsPerPerson = MessageReactions.MAX_PER_PERSON,
                canDeleteForEveryone = false, canEdit = true, hasDeliveryInfo = false, maxTextBytes = MessageText.MAX_BYTES,
                acceptsForwards = true, canAttach = true, showsTyping = false,
                canSelect = true, canForward = true, canSearch = true, canDeleteMessages = true,
                canPin = false, canMute = false, canArchive = false, canDelete = false, sendsVoice = true,
            )
            // What ADR-046 does not name stays off here (ADR-044 §12). Reactions, selection, forward and search come with W5.
            Live -> ChatCapabilities(
                hasProfile = false, showsAuthors = true, hasGreeting = false, canReply = true, reactionsPerPerson = 0,
                canDeleteForEveryone = false, canEdit = false, hasDeliveryInfo = false, maxTextBytes = LiveText.MAX_BYTES,
                acceptsForwards = false, canAttach = false, showsTyping = false,
                canSelect = false, canForward = false, canSearch = false, canDeleteMessages = false,
                canPin = false, canMute = false, canArchive = false, canDelete = false, sendsVoice = false,
            )
            // Only its row on Chats is there; the group chat (C4) sets the rest when it comes.
            Group -> ChatCapabilities(
                hasProfile = false, showsAuthors = false, hasGreeting = false, canReply = false, reactionsPerPerson = 0,
                canDeleteForEveryone = false, canEdit = false, hasDeliveryInfo = false, maxTextBytes = MessageText.MAX_BYTES,
                acceptsForwards = false, canAttach = false, showsTyping = false,
                canSelect = false, canForward = false, canSearch = false, canDeleteMessages = false,
                canPin = true, canMute = true, canArchive = true, canDelete = true, sendsVoice = false,
            )
        }

    /** With one peer, named by the code until the domain has a peer of its own (ADR-055). */
    data class Private(val peerCode: String) : ChatKind

    /**
     * Saved messages (C16, ADR-052): notes on this phone only. No peer and never nearby; its messages are never sent
     * and carry no status. A reply quotes another note, and the reactions are your own, on this phone only.
     */
    data object Saved : ChatKind

    /**
     * The Live area (C5): public, signed and not encrypted (ADR-011). Everybody near reads it, so nothing private may
     * reach it by a slip: see [ChatCapabilities.acceptsForwards].
     */
    data object Live : ChatKind

    /** A group. Only the Chats row draws one so far; it gets an id when groups have storage (ADR-012). */
    data object Group : ChatKind
}

/** See [ChatKind.capabilities]. No defaults: a new one is decided for every kind. A flag comes with the code that reads it. */
data class ChatCapabilities(
    /** The title and the menu open the peer's profile (C7). */
    val hasProfile: Boolean,
    /** Several people write here: the name and the code stand above a bubble, and a tap on them opens the author's menu. */
    val showsAuthors: Boolean,
    /**
     * While it is empty, the chat offers a wave that one tap sends as a message. Only where one person gets it: in the
     * Live area a slip would go to everybody near, and a note greets nobody.
     */
    val hasGreeting: Boolean,
    val canReply: Boolean,
    /** How many emoji one person may put on a message; 0 = no reactions. */
    val reactionsPerPerson: Int,
    /** Offered for your own messages: there is somebody to delete them for. */
    val canDeleteForEveryone: Boolean,
    /** The text of your own message can be changed ([ChatMessage.canBeEdited]). */
    val canEdit: Boolean,
    /** Info shows when a message was sent, delivered and read. */
    val hasDeliveryInfo: Boolean,
    /** The limit of the composer, in bytes of UTF-8. */
    val maxTextBytes: Int,
    /** Offered as a target of Forward. Off where a private message would become public ([forwardText] refuses it too). */
    val acceptsForwards: Boolean,
    /** Several messages can be selected, for the actions below and Copy. */
    val canSelect: Boolean,
    /** A copy of a message may leave for another chat. */
    val canForward: Boolean,
    /** Search in this chat. */
    val canSearch: Boolean,
    /** Messages can be deleted from this phone. */
    val canDeleteMessages: Boolean,
    /** The attach and the voice button. */
    val canAttach: Boolean,
    /** "typing" is told and shown. */
    val showsTyping: Boolean,
    /** The actions of its row on Chats (C2); [canDelete] is the whole chat. */
    val canPin: Boolean,
    val canMute: Boolean,
    val canArchive: Boolean,
    val canDelete: Boolean,
    /**
     * Voice notes are recorded here (draft ADR-040 amendment 1): sent in a private chat, kept on this phone in Saved messages
     * (ADR-052 amendment 1). Not in the Live area.
     */
    val sendsVoice: Boolean,
) {
    val canReact: Boolean
        get() = reactionsPerPerson > 0
}

/**
 * The C3 header. Reach is [nearby] (M3 adds "via N hops"). The lock is not here: it shows [kind], and every
 * private chat is end-to-end encrypted (13-ui-coverage), whatever the session is doing right now.
 */
data class ChatHeader(
    val id: ChatId,
    val kind: ChatKind,
    val nearby: Boolean,
    /** The peer is typing to you now (told over a direct link only, so only while [nearby]). */
    val typing: Boolean = false,
    /** [ChatKind.Live] only: other phones in the area now; 0 = nobody, a message is kept as not sent. */
    val inArea: Int? = null,
    /** Muted on Chats or in the chat menu ([ChatRepository.setMuted]); only a kind with [ChatCapabilities.canMute]. */
    val muted: Boolean = false,
    /** [ChatKind.Private] only: who the chat is with, now and after every change of their name or avatar. */
    val peer: Peer? = null,
)

/** One line of a chat, oldest first. [key] is unique in the chat. */
sealed interface ChatEntry {
    val key: MessageKey
    val at: Instant
}

/** What happened in the Live area. Not a message: it cannot be selected, quoted, searched or reacted to. */
sealed interface ChatNote : ChatEntry {
    /** "Alex joined the area": the first announce of a peer who was out of the area. */
    data class Joined(override val key: MessageKey, override val at: Instant, val peer: Peer) : ChatNote

    /** "You left the area at 14:40": the in-area count fell to 0. */
    data class YouLeft(override val key: MessageKey, override val at: Instant) : ChatNote
}

data class ChatMessage(
    override val key: MessageKey,
    val text: String,
    val mine: Boolean,
    /** Null for a message from the peer. */
    val status: DeliveryStatus?,
    override val at: Instant,
    /** The message this one replies to; null when it is not a reply. */
    val replyTo: QuotedMessage? = null,
    val reactions: MessageReactions = MessageReactions.NONE,
    /** Saved messages only: the author's label of a forwarded copy ("3F2A"); null for your own note or message. */
    val forwardedFrom: String? = null,
    /** Who wrote it, where [ChatCapabilities.showsAuthors]; null for your own and in every other chat. */
    val author: Peer? = null,
    /**
     * Your own message in the Live area that no phone took ([SendResult.OutOfArea]): "Not sent", with Send again
     * ([ChatRepository.sendAgain]). One that a link took says nothing more: the Live area has no ticks (ADR-046 §7).
     */
    val notSent: Boolean = false,
    /** The voice note this message is (its [text] is empty then); null for a text message. */
    val voice: MessageVoice? = null,
    /**
     * Content in parts that this build cannot open: a kind it does not know, or a voice note in a codec it cannot
     * play. Its [text] is empty and [voice] null; the bubble asks to update BitMessage.
     */
    val needsUpdate: Boolean = false,
    /** Its text was changed after somebody could have seen it (ADR-048): the bubble says "edited". */
    val edited: Boolean = false,
    /** The photo this message is, with its caption in [text]; null for any other message. */
    val photo: MessagePhoto? = null,
    /** The file this message is, with its caption in [text]; null for any other message. */
    val file: MessageFile? = null,
) : ChatEntry {
    /** Edit is offered for it at [now]: your own text or the caption of your photo, in a private chat for [EDIT_TIME], in Saved messages always. */
    fun canBeEdited(kind: ChatKind, now: Instant): Boolean =
        kind.capabilities.canEdit && mine && forwardedFrom == null && voice == null && file == null && !needsUpdate &&
            (kind == ChatKind.Saved || now - at <= EDIT_TIME)

    companion object {
        /** By this phone's clock; the peer's phone does not check it, an edit may reach it days later. */
        val EDIT_TIME: Duration = 48.hours
    }
}

/**
 * A voice note in a message (draft ADR-040 amendment 1). [waveform]: its bars, 0..255 each. [partsHere] of [parts] are on
 * this phone; the run from part 0 can be played before the rest arrives ([ChatRepository.voiceContent]).
 */
data class MessageVoice(
    val duration: Duration,
    val waveform: List<Int>,
    val state: VoiceState,
    val partsHere: Int,
    val parts: Int,
)

/**
 * A photo in a message (ADR-049 §2). [width] and [height] give the bubble its shape and [blurhash] fills it before the picture is here;
 * all three are the sender's claim, within the limits. The picture itself: [ChatRepository.photoContent].
 */
data class MessagePhoto(
    val width: Int,
    val height: Int,
    val blurhash: String,
    val state: PhotoState,
    val partsHere: Int,
    val parts: Int,
    /** Null for a photo alone. */
    val album: PhotoAlbum? = null,
    /** From a peer you never wrote to: it stays blurred until you tap it. */
    val covered: Boolean = false,
)

/**
 * The place of a photo in an album. Photos with the same [id] and author that stand next to each other are drawn as one; one that is late,
 * lost or deleted leaves the others as they are, so [count] is only what the sender said.
 */
data class PhotoAlbum(val id: String, val index: Int, val count: Int)

enum class PhotoState {
    /** Parts are still missing. */
    Receiving,

    /** This phone has too little free space for the parts that are missing; they wait at the sender. */
    NoSpace,

    /** Every part is here and the photo matches its hash. */
    Complete,

    /** It did not match, is no clean JPEG, or the parts never came: nothing to show. */
    Broken,
}

/**
 * A file in a message (ADR-049 §3). [name] is cleaned ([com.yet1other.bit.domain.file.FileName.clean]). [bytesHere] of [size] have
 * reached the receiver: this phone, or for your own file the peer's as far as it told. [canAskAgain]: the peer's file is
 * [FileState.Cancelled] or [FileState.Broken] and its offer still stands, so [ChatRepository.acceptFile] starts it once more; false when
 * the sender withdrew it or its 72 hours are over.
 */
data class MessageFile(val name: String, val size: Long, val state: FileState, val bytesHere: Long = 0, val canAskAgain: Boolean = false)

/** One set for both sides: what a bubble says and offers also depends on [ChatMessage.mine]. */
enum class FileState {
    /** Nobody asked for it yet. The peer's: [ChatRepository.acceptFile]. Yours: it waits for the peer's tap. */
    Offered,

    /** Asked for, and bytes come. */
    Transferring,

    /** Asked for, but the phones have no direct link now. It goes on by itself from where it was. */
    WaitingNearby,

    /** Asked for, but this phone, or the peer's, has less than [com.yet1other.bit.domain.file.FileLimits.MIN_FREE_BYTES] free. */
    NoSpace,

    /** Whole, and it matches its hash: [ChatRepository.openableFile]. In Saved messages at once. */
    Complete,

    /** You or the peer stopped it. See [MessageFile.canAskAgain]. */
    Cancelled,

    /** The offer ended after 72 hours, or its sender deleted it. */
    Expired,

    /** What came did not match its hash. */
    Broken,
}

enum class VoiceState {
    /** Parts are still missing. */
    Receiving,

    /** Every part is here and the note matches its hash. */
    Complete,

    /** The parts did not match the note: nothing to play. */
    Broken,
}

/**
 * What this phone keeps about one message of a private chat or the Live area (message info, C3). Times are this
 * phone's clock except [sentAt] of the peer's message, which is the sender's own claim.
 *
 * [sentAt]: when it was written (own) or when the sender says it wrote it (the peer's). When an own message first
 * left the phone is not kept (M4). [receivedAt]: the peer's message, when it arrived; null for own messages.
 * [deliveredAt], [readAt]: own messages, when the peer's ack or read mark reached this phone; null until then, and
 * [readAt] also while read receipts are off here. [hops]: the peer's message, the relays it came through as the
 * packet said (0 = straight from the sender). Not authenticated (relays change it): show it, never decide by it.
 * Null for own messages, which keep no count, and where it was not stored. [signedBy]: the Live area only, the hex of the
 * author's full fingerprint, whose signature was checked before the message was stored (ADR-046 §8).
 */
data class MessageDetails(
    val sentAt: Instant,
    val receivedAt: Instant? = null,
    val deliveredAt: Instant? = null,
    val readAt: Instant? = null,
    val hops: Int? = null,
    val signedBy: String? = null,
    /** When this phone changed the text, or got the change; null when it never was ([ChatMessage.edited]). */
    val editedAt: Instant? = null,
    /** Your edit is not acked yet: the peer's phone still shows the earlier text. */
    val editWaiting: Boolean = false,
) {
    /** Without [signedBy]: logs never print who somebody is. */
    override fun toString(): String = "MessageDetails(***)"
}

/**
 * Reactions on one message of a private chat: the peer's set and yours, each in the order chosen. [pending] are yours
 * the peer has not acked yet (it may not support reactions yet, or is not reachable).
 */
data class MessageReactions(val peer: List<String>, val mine: List<String>, val pending: Set<String>) {
    companion object {
        val NONE = MessageReactions(emptyList(), emptyList(), emptySet())

        /** At most this many emoji per person on one message (ADR draft 2026-12-11). The wire limit is this rule. */
        const val MAX_PER_PERSON = 8
    }
}

/**
 * The message a reply quotes. [text] and [mine] are null when this phone does not have it (never got it, or deleted).
 * [from] is the author's label when the quoted message is a forwarded copy in Saved messages; it is not yours then.
 * [author] is as in [ChatMessage.author].
 */
data class QuotedMessage(
    val key: MessageKey,
    val text: String?,
    val mine: Boolean?,
    val from: String? = null,
    val author: Peer? = null,
    /** It is a photo; [text] is its caption. */
    val photo: Boolean = false,
    /** It is a file with this name; [text] is its caption. */
    val file: String? = null,
)

/** Text rules shared by the composer (enable Send) and the sender (reject). Architecture §5.8: 4 096 B UTF-8. */
object MessageText {
    const val MAX_BYTES = 4_096

    /** The text to send, or null when there is nothing to send or it is over [maxBytes] ([ChatCapabilities.maxTextBytes]). */
    fun normalize(raw: String, maxBytes: Int = MAX_BYTES): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.encodeToByteArray().size > maxBytes) return null
        return text
    }
}

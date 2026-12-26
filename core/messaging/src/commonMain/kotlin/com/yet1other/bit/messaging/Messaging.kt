package com.yet1other.bit.messaging

import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What `:core:data` uses: send a text, see who is nearby. */
interface Messaging {
    /**
     * Peers with an Established Noise session over a Ready link (M2: reachable, "Nearby", lock icon; the peer
     * directory of M3 adds peers further away).
     */
    val nearby: StateFlow<Set<PeerId>>

    /** The peers with a direct link or a session now, also one over relays. */
    val connected: Set<PeerId> get() = nearby.value

    /**
     * Commits the message and its Outbox entry in one transaction (ADR-009); the UI shows it only after this
     * returns. Delivery continues in the background, also across restarts. [replyTo] quotes an earlier message
     * of the chat; the peer shows the quote only if it has that message.
     */
    suspend fun sendText(chatId: Long, text: String, replyTo: MessageId? = null): SendTextResult

    /**
     * A voice note (draft ADR-040 amendment 1): commits the message, its parts and their Outbox entries in one
     * transaction, as [sendText] does. The message goes first, then each part as an event of its own, so a lost part
     * is sent again alone. Only a peer whose handshake announced voice notes is sent them; for any other they wait.
     */
    suspend fun sendVoice(chatId: Long, note: VoiceNote, replyTo: MessageId? = null): SendVoiceResult

    /**
     * Sends [photos], 1..[PhotoLimits.MAX_ALBUM], with [caption] on the first (blank: none) and [replyTo] on the first (ADR-049 §2): each is a
     * message with parts as a voice note is, all committed in one transaction. The JPEGs are checked again here. Only a peer whose
     * handshake announced photos is sent them; for any other they wait.
     */
    suspend fun sendPhotos(chatId: Long, photos: List<Photo>, caption: String = "", replyTo: MessageId? = null): SendPhotosResult =
        SendPhotosResult.Invalid

    /**
     * Offers the file at [path] (ADR-049 §3): keeps an encrypted copy of it and commits the message and its Outbox entry in one transaction. The bytes go
     * only when the peer asks for them. Only a peer whose handshake announced files is sent the offer; for any other it waits.
     */
    suspend fun sendFile(chatId: Long, path: String, name: String, caption: String = "", replyTo: MessageId? = null): SendFileResult = SendFileResult.Invalid

    /** Asks for the peer's file [id]; nothing when it is asked for or here already, or its offer is over. With no room the peer is asked once there is. */
    suspend fun acceptFile(chatId: Long, id: MessageId) = Unit

    /** Stops the file [id] on both phones, yours or the peer's; what came of it is deleted. */
    suspend fun cancelFile(chatId: Long, id: MessageId) = Unit

    /** The path of a readable copy of the whole file [id] in the app's cache ([com.yet1other.bit.media.file.FileStore.copy]); null when there is none. */
    suspend fun openableFile(chatId: Long, id: MessageId): String? = null

    /** The files whose bytes come or go now. */
    val movingFiles: StateFlow<Set<MessageId>> get() = MutableStateFlow(emptySet())

    /**
     * Replaces this phone's reactions on [target] with [emoji] (empty removes them) and queues the whole set for the
     * chat's peer, in one transaction. A set not yet acked is superseded and never sent. Only a peer whose handshake
     * announced reactions is sent it; for any other it waits.
     */
    suspend fun setReactions(target: MessageId, emoji: List<String>): SetReactionsResult

    /**
     * Replaces the text of this phone's own message [id], or the caption of its photo (blank takes it away), in the private chat [chatId], up to [ChatMessage.EDIT_TIME] after it was
     * sent (ADR-048). Committed when this returns. The peer is sent an EDIT unless the message certainly never went out: once the
     * message is Delivered, and only when its handshake announced edits. A newer edit supersedes one not yet acked.
     */
    suspend fun editText(chatId: Long, id: MessageId, text: String): EditTextResult = EditTextResult.NotAllowed

    /**
     * Deletes messages, in one transaction. [forEveryone]: this phone's own messages of one chat only; the chat's
     * peer is sent a DELETE for those that may have reached it (one never sent is just cancelled), once its handshake
     * announced delete. Otherwise any messages, on this phone only.
     */
    suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult

    /**
     * The peer's messages of [chatId] up to [upTo] were on the screen: none of them is unread, and the peer is told (a read receipt) once
     * its handshake announced read receipts. Cheap to call on every change of the chat: at most one receipt a second goes to a peer, the
     * last mark always does, and nothing goes when the mark did not move.
     */
    suspend fun markReadUpTo(chatId: Long, upTo: MessageId)

    /** Peers typing to this phone now, among [nearby] (typing is told only over a direct link). */
    val typing: StateFlow<Set<PeerId>>

    /**
     * This phone's composer in [chatId] has text ([typing]) or was cleared. Cheap to call on every keystroke: the
     * chat's peer is sent a TYPING only over a direct link (never over a relay) and only when it announced typing,
     * at most once per 10 s while typing
     * goes on, and a stop only after a start the peer still shows (15 s). A sent message ends it at the peer: no
     * stop follows it, and the next start goes at once. Never stored or resent.
     */
    suspend fun setTyping(chatId: Long, typing: Boolean)

    /** The private chat with [peer] (created when missing). */
    suspend fun chatWith(peer: PeerId): Long
}

/** Whom this phone blocks (ADR-060). */
interface PeerBlocks {
    /**
     * From now on nothing private of [peer] is stored or acked and nothing goes to it; what waits for it is cancelled, files on their way too. It is not told.
     * Blocked already: nothing changes. False when it was not stored, or [peer] is this phone: then it is not blocked.
     */
    suspend fun block(peer: PeerId): Boolean

    /** What the block cancelled does not start again. False when it was not stored: then [peer] is still blocked. */
    suspend fun unblock(peer: PeerId): Boolean
}

/** The Outbox: what the user does with a message that waits or failed. */
interface OutboxControl {
    /**
     * A failed own message waits again, as the same message with a new time limit; one that waits goes now, without its backoff.
     * Committed when this returns. The rules are those of `OutboxRepository.sendAgain`.
     */
    suspend fun sendAgain(chatId: Long, id: MessageId): SendAgainResult
}

sealed interface SendTextResult {
    data class Committed(val id: MessageId) : SendTextResult
    data object NoSuchChat : SendTextResult
    /** This user blocks the peer of the chat. */
    data object Blocked : SendTextResult
    data object Invalid : SendTextResult
}

/**
 * A recorded voice note: [frames] are Opus frames of 20 ms (ADR-047 settings), each `len(1) ‖ frame`; [waveform] is
 * 1..64 bars of 0..255 for the bubble.
 */
class VoiceNote(val frames: ByteArray, val durationMs: Long, val waveform: List<Int>)

sealed interface SendVoiceResult {
    data class Committed(val id: MessageId) : SendVoiceResult
    data object NoSuchChat : SendVoiceResult
    data object Blocked : SendVoiceResult

    /** Not whole frames, longer than 60 s or 16 parts, or a waveform out of range. */
    data object Invalid : SendVoiceResult
}

sealed interface SendPhotosResult {
    /** In the order of the photos. */
    data class Committed(val ids: List<MessageId>) : SendPhotosResult
    data object NoSuchChat : SendPhotosResult
    data object Blocked : SendPhotosResult

    /** None or too many, a caption that is too long, or a photo that is not a clean JPEG of its size. */
    data object Invalid : SendPhotosResult
}

sealed interface SendFileResult {
    data class Committed(val id: MessageId) : SendFileResult
    data object NoSuchChat : SendFileResult
    data object Blocked : SendFileResult

    /** An empty, too big or unreadable file, no name, a caption that is too long, or no room for the copy. */
    data object Invalid : SendFileResult
}

sealed interface SetReactionsResult {
    data class Committed(val eventId: MessageId) : SetReactionsResult
    /** The same set as stored: nothing sent. */
    data object Unchanged : SetReactionsResult
    data object NoSuchMessage : SetReactionsResult
    /** More than [com.yet1other.bit.domain.chat.MessageReactions.MAX_PER_PERSON], a duplicate, or not an emoji; or the peer is blocked. */
    data object Invalid : SetReactionsResult
}

enum class EditTextResult {
    /** Also for the text the message already has: then nothing is written or sent. */
    Done,

    /** Empty or over [com.yet1other.bit.domain.chat.MessageText.MAX_BYTES]; for a photo only over [PhotoLimits.MAX_CAPTION_BYTES]. */
    Invalid,

    /** Not this phone's own text or photo, too old, or in a chat with a blocked peer. */
    NotAllowed,
    NoSuchMessage,
}

/**
 * Starts and stops the whole stack (architecture §2.5). The calls run one after the other in the order they were made,
 * from any thread, so the last call wins: a [start] during a [stop] runs after it, a [stop] ends a start in progress.
 */
interface MeshRuntime {
    val mode: StateFlow<RuntimeMode>

    /**
     * Opens the vault, then builds and starts the stack. Without an identity (onboarding not done) it stops in
     * [RuntimeMode.NoIdentity], and with keys the phone still refuses in [RuntimeMode.Locked]; from both it may be
     * started again later. Idempotent while running. After a [stop] it builds a new stack: every session needs a new
     * handshake, the Outbox goes on where it was and a file goes on from its next part. Does nothing in
     * [RuntimeMode.Failed]: [stop] first.
     */
    fun start()

    /**
     * Ends scanning, advertising, every link and every session; [mode] is then [RuntimeMode.Stopped], from any mode.
     * Messages stay in the Outbox, and no text says Sending any more. Safe to repeat. The stop goes on when the caller
     * is cancelled.
     *
     * A link this phone made (as the central) gets up to 2 s to send what is queued and to say goodbye. A link the other
     * phone made ends at once: what is queued on it is not sent, and the neighbor is not told. Either way an unsent text
     * goes out after the next [start].
     *
     * Returns when every link is hung up, after 2.3 s at most plus what the database needs. The radio does not confirm the
     * end of the scan and of the GATT server, which may come a little later. So never take the return for a silent radio:
     * the wipe cuts the radio itself, first.
     */
    suspend fun stop()
}

/**
 * Modes of architecture §7.2 so far (Background and Wiping come with M8 and M9). [NoIdentity]: the vault or the
 * `identity` row is empty, so onboarding (C1) must run; the runtime never creates an identity (ADR-005).
 */
enum class RuntimeMode { Stopped, Starting, NoIdentity, Locked, Foreground, Failed }

sealed interface DeleteMessagesResult {
    /** [deleted] messages were removed from this phone (ids already gone are not counted). */
    data class Committed(val deleted: Int) : DeleteMessagesResult

    /** Delete for everyone named a message that is not this phone's own, messages of more than one chat, or some for a blocked peer. */
    data object NotOwn : DeleteMessagesResult
}

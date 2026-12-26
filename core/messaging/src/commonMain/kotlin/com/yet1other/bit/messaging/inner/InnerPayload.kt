package com.yet1other.bit.messaging.inner

import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.bytes.decodeTotal
import com.yet1other.bit.common.bytes.malformed
import com.yet1other.bit.common.bytes.readLongAt
import com.yet1other.bit.common.bytes.toBytes
import com.yet1other.bit.common.bytes.u8
import com.yet1other.bit.crypto.VerifyCode
import com.yet1other.bit.domain.chat.MessageReactions
import com.yet1other.bit.domain.chat.ReactionEmoji
import com.yet1other.bit.domain.file.FileLimits
import com.yet1other.bit.domain.file.FileName
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.mesh.wire.Tlv.readAll
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.file.FileChunk
import com.yet1other.bit.protocol.PeerCapabilities
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * Inner payloads (architecture §5.5): a code byte, then TLV. In M2 this is the Noise plaintext; in M1 raw
 * mode it travels as is (ADR-027). M1 has PRIVATE_MESSAGE and DELIVERY_ACK.
 *
 * TLV types (critical ≥ 0x80): PRIVATE_MESSAGE 0x81 messageId(16), 0x82 senderSeq(4), 0x83 sentAt(8),
 * 0x84 text (UTF-8, ≤ 4 096 B), 0x05 replyTo(16, optional), 0x06 readUpTo(16, optional); DELIVERY_ACK 0x81 messageIds
 * (16 × 1..32), 0x06 readUpTo(16, optional).
 *
 * Chat extensions (ADR draft 2026-12-11), sent only to a peer whose handshake announced the feature:
 * READ 0x81 readUpTo(16); TYPING 0x81 state(1: typing, 0: stopped); REACTIONS 0x81 eventId(16), 0x82 target(16), 0x83 version(8), 0x84 emoji list (count(1), then per emoji
 * length(1) + UTF-8; 0..8 distinct, each 1..32 B); DELETE 0x81 eventId(16), 0x82 targets (16 × 1..32). An event
 * id is acked by DELIVERY_ACK like a message id.
 *
 * Media in parts (draft ADR-040 amendment 1, docs/drafts/2026-12-22-adr-040-amendment-voice-in-parts.md), sent only to a
 * peer with [PeerCapabilities.VOICE]: MEDIA_MESSAGE 0x81 messageId(16), 0x82 senderSeq(4), 0x83 sentAt(8), 0x84 mime
 * (UTF-8, 1..64 B), 0x85 size(4), 0x86 parts(1), 0x87 sha256(32), for audio 0x88 codec(1), 0x89 durationMs(4), 0x8A
 * waveform (1..64 B), then 0x05 replyTo and 0x06 readUpTo as in PRIVATE_MESSAGE; MEDIA_PART 0x81 partId(16), 0x82
 * messageId(16), 0x83 index(1), 0x84 data (1..8 192 B).
 *
 * A photo (ADR-049 §2) is a MEDIA_MESSAGE of [PHOTO_MIME], sent only to a peer with [PeerCapabilities.PHOTO], with optional fields that an
 * older build skips: 0x0B width(2) height(2), 0x0C blurhash (6..40 B ASCII), 0x0D caption (UTF-8, 1..1 024 B), 0x0E album id(8) index(1)
 * count(1).
 *
 * Editing (ADR-048 §2), sent only to a peer with [PeerCapabilities.EDIT]: EDIT 0x81 eventId(16), 0x82 target(16), 0x83
 * version(8), 0x84 text (UTF-8, 0..4 096 B; for a photo the caption, where empty means none, ADR-049 §2).
 *
 * Files (ADR-049 §3, amendment 2), sent only to a peer with [PeerCapabilities.FILE]: FILE_OFFER 0x81
 * messageId(16), 0x82 senderSeq(4), 0x83 sentAt(8), 0x84 name (UTF-8, 1..255 B), 0x85 size(8), 0x86 sha256(32), 0x87 fileKey(32), 0x88
 * chunkSize(2), 0x89 version(8), 0x8A eventId(16, what the ack names), 0x05 replyTo(16, optional), 0x06 readUpTo(16, optional), 0x0D caption
 * (optional). FILE_ACCEPT, FILE_DECLINE, FILE_COMPLETE, FILE_CANCEL 0x81 eventId(16), 0x82 messageId(16), 0x83 version(8), 0x84 offer(8); accept 0x85 nextChunk(4), cancel 0x85 reason(1).
 */
sealed interface InnerPayload {
    data class PrivateMessage(
        val messageId: MessageId,
        val senderSeq: Long,
        val sentAtMs: Long,
        val text: String,
        val replyTo: MessageId? = null,
        /** The reader's read mark riding along (see [Read]); null when none is owed. */
        val readUpTo: MessageId? = null,
    ) : InnerPayload

    /**
     * Read receipt: [readUpTo] is the newest message from the receiver that the sender has seen in their chat, so
     * every message of the receiver up to it is read. Not acked end to end: a lost mark is repaired by the next.
     */
    data class Read(val readUpTo: MessageId) : InnerPayload

    /** Typing indicator, direct link only, never stored or resent. [typing] false: the composer was cleared. */
    data class Typing(val typing: Boolean) : InnerPayload

    /**
     * The sender's whole reaction set on [target] (empty: removes them all). The receiver keeps the set with the
     * highest [version] per (target, sender); a lower or equal one is acked and dropped.
     * [skipped]: entries a decoded set had that this build does not know as emoji (ADR-035 amendment); never sent.
     */
    data class Reactions(
        val eventId: MessageId,
        val target: MessageId,
        val version: Long,
        val emoji: List<String>,
        val skipped: Int = 0,
    ) : InnerPayload {
        init {
            require(emoji.size <= MAX_REACTIONS) { "at most $MAX_REACTIONS emoji" }
            require(emoji.distinct().size == emoji.size) { "duplicate emoji" }
            require(emoji.all(ReactionEmoji::isValid)) { "not a reaction emoji" }
        }
    }

    /**
     * Delete for everyone: the sender asks the receiver to remove [targets], messages the sender wrote. The receiver
     * removes only messages it holds from that sender, and remembers the rest so they are not shown if they arrive later.
     */
    data class Delete(val eventId: MessageId, val targets: List<MessageId>) : InnerPayload {
        init {
            require(targets.size in 1..MAX_DELETE_IDS) { "1..32 targets per delete" }
            require(targets.distinct().size == targets.size) { "duplicate target" }
        }
    }

    /**
     * The new [text] of [target], a text the sender wrote in this chat, or the new caption of its photo. An empty one is
     * valid only for a photo, one over [PhotoLimits.MAX_CAPTION_BYTES] only for a text: what the target is, the database of the receiver knows. The receiver keeps the one with the highest [version]
     * and acks the others too. The edit time it shows is its own.
     */
    data class Edit(val eventId: MessageId, val target: MessageId, val version: Long, val text: String) : InnerPayload {
        init {
            require(text.encodeToByteArray().size <= MAX_TEXT_BYTES) { "text of at most $MAX_TEXT_BYTES B" }
        }
    }

    /**
     * The message of a voice note (later a picture or a small file): what the bubble needs at once, before any of its
     * [parts] arrive. Acked by its [messageId] like a [PrivateMessage]. [sha256] is of the whole content, checked when
     * the last part is in. [voice] is set for an `audio/` [mime] and only then. [photo] is set only for [PHOTO_MIME]; a picture without
     * it is content this build does not show.
     */
    class MediaMessage(
        val messageId: MessageId,
        val senderSeq: Long,
        val sentAtMs: Long,
        val mime: String,
        val size: Int,
        val parts: Int,
        val sha256: ByteArray,
        val voice: Voice? = null,
        val replyTo: MessageId? = null,
        val readUpTo: MessageId? = null,
        val photo: Photo? = null,
    ) : InnerPayload {
        init {
            require(mime.encodeToByteArray().size in 1..MAX_MIME_BYTES) { "mime of 1..$MAX_MIME_BYTES B" }
            require(parts in 1..MAX_PARTS) { "1..$MAX_PARTS parts" }
            require(size in parts..parts * MAX_PART_BYTES) { "size does not fit the parts" }
            require(sha256.size == SHA256_SIZE) { "sha256 of 32 B" }
            require((voice != null) == mime.startsWith(AUDIO)) { "voice fields go with an audio mime only" }
            require(photo == null || mime == PHOTO_MIME) { "photo fields go with $PHOTO_MIME only" }
        }

        override fun equals(other: Any?): Boolean = other is MediaMessage && messageId == other.messageId &&
            senderSeq == other.senderSeq && sentAtMs == other.sentAtMs && mime == other.mime && size == other.size &&
            parts == other.parts && sha256.contentEquals(other.sha256) && voice == other.voice &&
            replyTo == other.replyTo && readUpTo == other.readUpTo && photo == other.photo

        override fun hashCode(): Int = messageId.hashCode() * 31 + sha256.contentHashCode()

        override fun toString(): String = "MediaMessage($messageId, $mime, $size B in $parts, voice=$voice)"
    }

    /**
     * What a voice note adds: the [codec] id of [com.yet1other.bit.domain.audio.VoiceCodec] (an unknown one is kept,
     * so the chat can say an update is needed), its length, and its bars, each 0..255.
     */
    data class Voice(val codec: Int, val durationMs: Long, val waveform: List<Int>) {
        init {
            require(codec in 1..0xFF) { "codec 1..255" }
            require(durationMs in 1..MAX_VOICE_MS) { "duration 1..$MAX_VOICE_MS ms" }
            require(waveform.size in 1..MAX_WAVEFORM) { "1..$MAX_WAVEFORM bars" }
            require(waveform.all { it in 0..0xFF }) { "a bar is 0..255" }
        }
    }

    /** What a photo adds: its sides, its blur, and maybe a [caption] and a place in an album. The sender's claims, within the limits. */
    data class Photo(val width: Int, val height: Int, val blurhash: String, val caption: String? = null, val album: Album? = null) {
        init {
            require(width in 1..PhotoLimits.MAX_SIDE && height in 1..PhotoLimits.MAX_SIDE) { "sides 1..${PhotoLimits.MAX_SIDE}" }
            require(width * height <= PhotoLimits.MAX_PIXELS) { "at most ${PhotoLimits.MAX_PIXELS} pixels" }
            require(blurhash.length in BLURHASH && blurhash.all { it in '!'..'~' }) { "blurhash" }
            require(caption == null || caption.encodeToByteArray().size in 1..PhotoLimits.MAX_CAPTION_BYTES) { "caption" }
        }

        /** The caption is what somebody wrote: never in a log. */
        override fun toString(): String = "Photo($width x $height, album=$album)"
    }

    /** The [index]th of [count] photos sent together under [id], which is random and names nothing else. */
    data class Album(val id: Long, val index: Int, val count: Int) {
        init {
            require(count in 1..PhotoLimits.MAX_ALBUM && index in 0 until count) { "album place" }
        }
    }

    /**
     * Part [index] of [messageId]'s content: an event of its own ([partId]), acked by DELIVERY_ACK, so a lost part is
     * sent again alone. Parts are cut on a frame border, so each plays without the next.
     */
    class MediaPart(val partId: MessageId, val messageId: MessageId, val index: Int, val data: ByteArray) : InnerPayload {
        init {
            require(index in 0 until MAX_PARTS) { "index 0..${MAX_PARTS - 1}" }
            require(data.size in 1..MAX_PART_BYTES) { "1..$MAX_PART_BYTES B" }
        }

        override fun equals(other: Any?): Boolean = other is MediaPart && partId == other.partId &&
            messageId == other.messageId && index == other.index && data.contentEquals(other.data)

        override fun hashCode(): Int = partId.hashCode()

        override fun toString(): String = "MediaPart($messageId #$index, ${data.size} B)"
    }

    /**
     * A file the sender has (ADR-049 §3); its bytes come only when the receiver asks. [fileKey] seals the chunks of this one offer, whose
     * [version] is higher than that of an earlier offer of the same message. The ack names [eventId], new for each offer: one of an earlier offer
     * says nothing about this one. [name] is always clean ([FileName.clean]).
     */
    class FileOffer(
        val eventId: MessageId,
        val messageId: MessageId,
        val senderSeq: Long,
        val sentAtMs: Long,
        val name: String,
        val size: Long,
        val sha256: ByteArray,
        val fileKey: ByteArray,
        val chunkSize: Int,
        val version: Long,
        val caption: String? = null,
        val replyTo: MessageId? = null,
        val readUpTo: MessageId? = null,
    ) : InnerPayload {
        init {
            require(FileName.clean(name) == name) { "a clean name" }
            require(size in 1..FileLimits.MAX_BYTES) { "size 1..${FileLimits.MAX_BYTES}" }
            require(sha256.size == SHA256_SIZE && fileKey.size == FILE_KEY_SIZE) { "sha256 and key of 32 B" }
            require(isChunkSize(chunkSize)) { "chunk size" }
            require(version > 0) { "version above 0" }
            require(caption == null || caption.encodeToByteArray().size in 1..FileLimits.MAX_CAPTION_BYTES) { "caption" }
        }

        override fun equals(other: Any?): Boolean = other is FileOffer && eventId == other.eventId && messageId == other.messageId && senderSeq == other.senderSeq &&
            sentAtMs == other.sentAtMs && name == other.name && size == other.size && sha256.contentEquals(other.sha256) &&
            fileKey.contentEquals(other.fileKey) && chunkSize == other.chunkSize && version == other.version && caption == other.caption &&
            replyTo == other.replyTo && readUpTo == other.readUpTo

        override fun hashCode(): Int = messageId.hashCode() * 31 + version.hashCode()

        /** The name, the caption and the key are never in a log. */
        override fun toString(): String = "FileOffer($messageId, $size B)"
    }

    /**
     * What the receiver, or for [FileAction.Cancel] either side, says about the file [messageId]. Of one [offer]; the highest [version] of
     * each phone wins. An event as a reaction set is: acked by its [eventId].
     */
    data class FileEvent(val eventId: MessageId, val messageId: MessageId, val offer: Long, val version: Long, val action: FileAction) : InnerPayload

    sealed interface FileAction {
        /** The chunks from [nextChunk] on: 0 at first, later the first one that is not here. */
        data class Accept(val nextChunk: Long) : FileAction {
            init {
                require(nextChunk in 0..Int.MAX_VALUE) { "chunk" }
            }
        }
        data object Decline : FileAction

        /** Whole, and it matches its hash. */
        data object Complete : FileAction

        /** [over]: the offer ended (72 h, or its message was deleted); otherwise the user stopped it. */
        data class Cancel(val over: Boolean) : FileAction
    }

    data class DeliveryAck(val messageIds: List<MessageId>, val readUpTo: MessageId? = null) : InnerPayload {
        init {
            require(messageIds.size in 1..MAX_ACK_IDS) { "1..32 ids per ack" }
        }
    }

    /** "I scanned your code" (ADR-013): the one-time value of the code. These three go only over the peer's own proven link and are never stored. */
    data class VerifyRequest(val value: OneTimeValue) : InnerPayload

    /** The user saw the same check code; the request named [value]. */
    data class VerifyConfirm(val value: OneTimeValue) : InnerPayload

    /** [different]: the user saw another check code. Otherwise [value] is unknown, too old or used; so is any reason this build does not know. */
    data class VerifyReject(val value: OneTimeValue, val different: Boolean) : InnerPayload

    /** The 16 bytes V of a QR code. Never in a log. */
    class OneTimeValue(val bytes: ByteArray) {
        init {
            require(bytes.size == VerifyCode.VALUE_SIZE) { "a value of ${VerifyCode.VALUE_SIZE} B" }
        }

        override fun equals(other: Any?): Boolean = other is OneTimeValue && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
        override fun toString(): String = "V(***)"
    }

    companion object {
        const val PRIVATE_MESSAGE = 0x01
        const val DELIVERY_ACK = 0x02
        const val READ = 0x03
        const val REACTIONS = 0x04
        const val DELETE = 0x09
        const val TYPING = 0x0A
        const val VERIFY_REQUEST = 0x10
        const val VERIFY_CONFIRM = 0x11
        const val VERIFY_REJECT = 0x12
        const val MEDIA_MESSAGE = 0x13
        const val MEDIA_PART = 0x14
        const val EDIT = 0x15
        const val FILE_OFFER = 0x20
        const val FILE_ACCEPT = 0x21
        const val FILE_DECLINE = 0x22
        const val FILE_COMPLETE = 0x24
        const val FILE_CANCEL = 0x25
        const val MAX_DELETE_IDS = 32
        /** One rule with the domain: [MessageReactions.MAX_PER_PERSON]. */
        const val MAX_REACTIONS = MessageReactions.MAX_PER_PERSON

        /** The receiver's bound per emoji entry: room for emoji longer than the sender's [ReactionEmoji.MAX_BYTES]. */
        const val MAX_REACTION_ENTRY_BYTES = 64
        const val MAX_TEXT_BYTES = 4_096
        const val MAX_ACK_IDS = 32

        /** Media in parts (draft ADR-040 amendment 1): 60 s of codec 2 is about 93 KB, so twelve parts. */
        const val MAX_PARTS = 16
        const val MAX_PART_BYTES = 8_192
        const val MAX_MIME_BYTES = 64
        const val MAX_WAVEFORM = 64
        const val MAX_VOICE_MS = 60_000L
        const val SHA256_SIZE = 32
        const val AUDIO = "audio/"

        /** The mime of a voice note in Opus frames (codec 2). */
        const val VOICE_MIME = "audio/opus"
        const val PHOTO_MIME = "image/jpeg"
        const val FILE_KEY_SIZE = 32

        /** So a whole number of chunks is one block of a stored file, and a chunk fits the two bytes. */
        private const val MIN_CHUNK = 256

        /** What a frame of the link holds: a file with bigger chunks could be asked for and would never come. More needs a capability of its own. */
        private const val MAX_CHUNK = FileChunk.MAX_BYTES
        private val BLURHASH = 6..40

        fun isChunkSize(size: Int): Boolean = size in MIN_CHUNK..MAX_CHUNK && size.countOneBits() == 1

        private const val T_ID = 0x81
        private const val T_SEQ = 0x82
        private const val T_SENT_AT = 0x83
        private const val T_TEXT = 0x84
        private const val T_REPLY_TO = 0x05
        private const val T_READ_UP_TO = 0x06
        private const val T_MARK = 0x81
        private const val T_STATE = 0x81
        private const val T_IDS = 0x81
        private const val T_EVENT = 0x81
        private const val T_TARGET = 0x82
        private const val T_VERSION = 0x83
        private const val T_EMOJI = 0x84
        private const val T_MIME = 0x84
        private const val T_SIZE = 0x85
        private const val T_PARTS = 0x86
        private const val T_SHA256 = 0x87
        private const val T_CODEC = 0x88
        private const val T_DURATION = 0x89
        private const val T_WAVEFORM = 0x8A
        private const val T_SIDES = 0x0B
        private const val T_BLURHASH = 0x0C
        private const val T_CAPTION = 0x0D
        private const val T_ALBUM = 0x0E
        private const val T_PART_ID = 0x81
        private const val T_PART_OF = 0x82
        private const val T_INDEX = 0x83
        private const val T_DATA = 0x84
        private const val T_NAME = 0x84
        private const val T_FILE_SIZE = 0x85
        private const val T_FILE_SHA256 = 0x86
        private const val T_FILE_KEY = 0x87
        private const val T_CHUNK_SIZE = 0x88
        private const val T_OFFER_VERSION = 0x89
        private const val T_OFFER_EVENT = 0x8A
        private const val T_OFFER = 0x84
        private const val T_NEXT_CHUNK = 0x85
        private const val T_REASON = 0x85
        private const val T_VALUE = 0x81
        private const val T_REJECT_REASON = 0x82
        private const val REJECT_DIFFERENT: Byte = 1
        private const val REJECT_UNKNOWN: Byte = 2
        private const val REASON_USER: Byte = 0
        private const val REASON_OVER: Byte = 1

        private val messageLimits = mapOf(T_ID to 16, T_SEQ to 4, T_SENT_AT to 8, T_TEXT to MAX_TEXT_BYTES, T_REPLY_TO to 16, T_READ_UP_TO to 16)
        private val ackLimits = mapOf(T_IDS to 16 * MAX_ACK_IDS, T_READ_UP_TO to 16)
        private val readLimits = mapOf(T_MARK to 16)
        private val typingLimits = mapOf(T_STATE to 1)
        private val reactionLimits = mapOf(
            T_EVENT to 16,
            T_TARGET to 16,
            T_VERSION to 8,
            T_EMOJI to 1 + MAX_REACTIONS * (1 + MAX_REACTION_ENTRY_BYTES),
        )
        private val deleteLimits = mapOf(T_EVENT to 16, T_TARGET to 16 * MAX_DELETE_IDS)
        private val editLimits = mapOf(T_EVENT to 16, T_TARGET to 16, T_VERSION to 8, T_TEXT to MAX_TEXT_BYTES)
        private val mediaLimits = mapOf(
            T_ID to 16, T_SEQ to 4, T_SENT_AT to 8, T_MIME to MAX_MIME_BYTES, T_SIZE to 4, T_PARTS to 1,
            T_SHA256 to SHA256_SIZE, T_CODEC to 1, T_DURATION to 4, T_WAVEFORM to MAX_WAVEFORM, T_REPLY_TO to 16,
            T_READ_UP_TO to 16, T_SIDES to 4, T_BLURHASH to BLURHASH.last, T_CAPTION to PhotoLimits.MAX_CAPTION_BYTES, T_ALBUM to 10,
        )
        private val partLimits = mapOf(T_PART_ID to 16, T_PART_OF to 16, T_INDEX to 1, T_DATA to MAX_PART_BYTES)

        private val offerLimits = mapOf(
            T_ID to 16, T_SEQ to 4, T_SENT_AT to 8, T_NAME to FileLimits.MAX_NAME_BYTES, T_FILE_SIZE to 8, T_FILE_SHA256 to SHA256_SIZE,
            T_FILE_KEY to FILE_KEY_SIZE, T_CHUNK_SIZE to 2, T_OFFER_VERSION to 8, T_OFFER_EVENT to 16, T_REPLY_TO to 16, T_READ_UP_TO to 16,
            T_CAPTION to FileLimits.MAX_CAPTION_BYTES,
        )
        private val fileEventLimits = mapOf(T_EVENT to 16, T_TARGET to 16, T_VERSION to 8, T_OFFER to 8)
        private val verifyLimits = mapOf(T_VALUE to VerifyCode.VALUE_SIZE)
        private val rejectLimits = verifyLimits + (T_REJECT_REASON to 1)
        private val fileAcceptLimits = fileEventLimits + (T_NEXT_CHUNK to 4)
        private val fileCancelLimits = fileEventLimits + (T_REASON to 1)

        /**
         * The peer capability (handshake CAPABILITIES) an encoded payload needs before it may be sent, or null for one
         * every peer understands or this build does not send as an event. [photo]: it is of a photo; a part does not say so itself.
         */
        fun featureOf(encoded: ByteArray, photo: Boolean = false): Int? = when (encoded.firstOrNull()?.toInt()?.and(0xFF)) {
            REACTIONS -> PeerCapabilities.REACTIONS
            DELETE -> PeerCapabilities.DELETE
            READ -> PeerCapabilities.READ
            TYPING -> PeerCapabilities.TYPING
            MEDIA_MESSAGE, MEDIA_PART -> if (photo) PeerCapabilities.PHOTO else PeerCapabilities.VOICE
            EDIT -> PeerCapabilities.EDIT
            FILE_OFFER, FILE_ACCEPT, FILE_DECLINE, FILE_COMPLETE, FILE_CANCEL -> PeerCapabilities.FILE
            else -> null
        }

        fun encode(payload: InnerPayload): ByteArray = when (payload) {
            is PrivateMessage -> {
                val text = payload.text.encodeToByteArray()
                require(text.size <= MAX_TEXT_BYTES) { "text over $MAX_TEXT_BYTES B" }
                val tlv = Tlv.Writer()
                    .put(T_ID, payload.messageId.toBytes())
                    .put(T_SEQ, payload.senderSeq.toInt().let { byteArrayOf((it ushr 24).toByte(), (it ushr 16).toByte(), (it ushr 8).toByte(), it.toByte()) })
                    .put(T_SENT_AT, payload.sentAtMs.toBytes())
                    .put(T_TEXT, text)
                payload.replyTo?.let { tlv.put(T_REPLY_TO, it.toBytes()) }
                payload.readUpTo?.let { tlv.put(T_READ_UP_TO, it.toBytes()) }
                byteArrayOf(PRIVATE_MESSAGE.toByte()) + tlv.toByteArray()
            }
            is DeliveryAck -> {
                val ids = Buffer().apply { payload.messageIds.forEach { write(it.toBytes()) } }.readByteArray()
                val tlv = Tlv.Writer().put(T_IDS, ids)
                payload.readUpTo?.let { tlv.put(T_READ_UP_TO, it.toBytes()) }
                byteArrayOf(DELIVERY_ACK.toByte()) + tlv.toByteArray()
            }
            is Read -> byteArrayOf(READ.toByte()) + Tlv.Writer().put(T_MARK, payload.readUpTo.toBytes()).toByteArray()
            is Typing -> byteArrayOf(TYPING.toByte()) +
                Tlv.Writer().put(T_STATE, byteArrayOf(if (payload.typing) 1 else 0)).toByteArray()
            is Reactions -> {
                val list = Buffer().apply {
                    writeByte(payload.emoji.size.toByte())
                    for (emoji in payload.emoji) {
                        val bytes = emoji.encodeToByteArray()
                        writeByte(bytes.size.toByte())
                        write(bytes)
                    }
                }.readByteArray()
                byteArrayOf(REACTIONS.toByte()) + Tlv.Writer()
                    .put(T_EVENT, payload.eventId.toBytes())
                    .put(T_TARGET, payload.target.toBytes())
                    .put(T_VERSION, payload.version.toBytes())
                    .put(T_EMOJI, list)
                    .toByteArray()
            }
            is Delete -> {
                val ids = Buffer().apply { payload.targets.forEach { write(it.toBytes()) } }.readByteArray()
                byteArrayOf(DELETE.toByte()) + Tlv.Writer()
                    .put(T_EVENT, payload.eventId.toBytes())
                    .put(T_TARGET, ids)
                    .toByteArray()
            }
            is Edit -> byteArrayOf(EDIT.toByte()) + Tlv.Writer()
                .put(T_EVENT, payload.eventId.toBytes())
                .put(T_TARGET, payload.target.toBytes())
                .put(T_VERSION, payload.version.toBytes())
                .put(T_TEXT, payload.text.encodeToByteArray())
                .toByteArray()
            is MediaMessage -> {
                val tlv = Tlv.Writer()
                    .put(T_ID, payload.messageId.toBytes())
                    .put(T_SEQ, u32(payload.senderSeq.toInt()))
                    .put(T_SENT_AT, payload.sentAtMs.toBytes())
                    .put(T_MIME, payload.mime.encodeToByteArray())
                    .put(T_SIZE, u32(payload.size))
                    .put(T_PARTS, byteArrayOf(payload.parts.toByte()))
                    .put(T_SHA256, payload.sha256)
                payload.voice?.let { voice ->
                    tlv.put(T_CODEC, byteArrayOf(voice.codec.toByte()))
                        .put(T_DURATION, u32(voice.durationMs.toInt()))
                        .put(T_WAVEFORM, ByteArray(voice.waveform.size) { voice.waveform[it].toByte() })
                }
                payload.photo?.let { photo ->
                    tlv.put(T_SIDES, u32((photo.width shl 16) or photo.height)).put(T_BLURHASH, photo.blurhash.encodeToByteArray())
                    photo.caption?.let { tlv.put(T_CAPTION, it.encodeToByteArray()) }
                    photo.album?.let { tlv.put(T_ALBUM, it.id.toBytes() + byteArrayOf(it.index.toByte(), it.count.toByte())) }
                }
                payload.replyTo?.let { tlv.put(T_REPLY_TO, it.toBytes()) }
                payload.readUpTo?.let { tlv.put(T_READ_UP_TO, it.toBytes()) }
                byteArrayOf(MEDIA_MESSAGE.toByte()) + tlv.toByteArray()
            }
            is MediaPart -> byteArrayOf(MEDIA_PART.toByte()) + Tlv.Writer()
                .put(T_PART_ID, payload.partId.toBytes())
                .put(T_PART_OF, payload.messageId.toBytes())
                .put(T_INDEX, byteArrayOf(payload.index.toByte()))
                .put(T_DATA, payload.data)
                .toByteArray()
            is FileOffer -> {
                val tlv = Tlv.Writer()
                    .put(T_ID, payload.messageId.toBytes())
                    .put(T_SEQ, u32(payload.senderSeq.toInt()))
                    .put(T_SENT_AT, payload.sentAtMs.toBytes())
                    .put(T_NAME, payload.name.encodeToByteArray())
                    .put(T_FILE_SIZE, payload.size.toBytes())
                    .put(T_FILE_SHA256, payload.sha256)
                    .put(T_FILE_KEY, payload.fileKey)
                    .put(T_CHUNK_SIZE, byteArrayOf((payload.chunkSize ushr 8).toByte(), payload.chunkSize.toByte()))
                    .put(T_OFFER_VERSION, payload.version.toBytes())
                    .put(T_OFFER_EVENT, payload.eventId.toBytes())
                payload.caption?.let { tlv.put(T_CAPTION, it.encodeToByteArray()) }
                payload.replyTo?.let { tlv.put(T_REPLY_TO, it.toBytes()) }
                payload.readUpTo?.let { tlv.put(T_READ_UP_TO, it.toBytes()) }
                byteArrayOf(FILE_OFFER.toByte()) + tlv.toByteArray()
            }
            is VerifyRequest -> byteArrayOf(VERIFY_REQUEST.toByte()) + Tlv.Writer().put(T_VALUE, payload.value.bytes).toByteArray()
            is VerifyConfirm -> byteArrayOf(VERIFY_CONFIRM.toByte()) + Tlv.Writer().put(T_VALUE, payload.value.bytes).toByteArray()
            is VerifyReject -> byteArrayOf(VERIFY_REJECT.toByte()) + Tlv.Writer()
                .put(T_VALUE, payload.value.bytes)
                .put(T_REJECT_REASON, byteArrayOf(if (payload.different) REJECT_DIFFERENT else REJECT_UNKNOWN))
                .toByteArray()
            is FileEvent -> {
                val tlv = Tlv.Writer()
                    .put(T_EVENT, payload.eventId.toBytes())
                    .put(T_TARGET, payload.messageId.toBytes())
                    .put(T_VERSION, payload.version.toBytes())
                    .put(T_OFFER, payload.offer.toBytes())
                val code = when (val action = payload.action) {
                    is FileAction.Accept -> FILE_ACCEPT.also { tlv.put(T_NEXT_CHUNK, u32(action.nextChunk.toInt())) }
                    FileAction.Decline -> FILE_DECLINE
                    FileAction.Complete -> FILE_COMPLETE
                    is FileAction.Cancel -> FILE_CANCEL.also { tlv.put(T_REASON, byteArrayOf(if (action.over) REASON_OVER else REASON_USER)) }
                }
                byteArrayOf(code.toByte()) + tlv.toByteArray()
            }
        }

        /** Unknown codes are [Decoded.Malformed]; the caller drops and counts them. */
        fun decode(bytes: ByteArray): Decoded<InnerPayload> = decodeTotal(bytes) {
            when (val code = u8("inner code")) {
                PRIVATE_MESSAGE -> {
                    val fields = readAll(messageLimits)
                    val id = fields.exact(T_ID, 16)
                    val seq = fields.exact(T_SEQ, 4)
                    val sentAt = fields.exact(T_SENT_AT, 8)
                    val text = fields[T_TEXT] ?: malformed("no text")
                    val replyTo = fields[T_REPLY_TO]?.also { if (it.size != 16) malformed("replyTo size") }
                    val readUpTo = fields[T_READ_UP_TO]?.also { if (it.size != 16) malformed("readUpTo size") }
                    PrivateMessage(
                        messageId = MessageId.of(id),
                        senderSeq = ((seq[0].toLong() and 0xFF) shl 24) or ((seq[1].toLong() and 0xFF) shl 16) or
                            ((seq[2].toLong() and 0xFF) shl 8) or (seq[3].toLong() and 0xFF),
                        sentAtMs = sentAt.readLongAt(0),
                        text = utf8(text),
                        replyTo = replyTo?.let(MessageId::of),
                        readUpTo = readUpTo?.let(MessageId::of),
                    )
                }
                DELIVERY_ACK -> {
                    val fields = readAll(ackLimits)
                    val ids = fields[T_IDS] ?: malformed("no ids")
                    if (ids.isEmpty() || ids.size % 16 != 0) malformed("ids size")
                    val readUpTo = fields[T_READ_UP_TO]?.also { if (it.size != 16) malformed("readUpTo size") }
                    DeliveryAck(
                        (0 until ids.size / 16).map { MessageId.of(ids.copyOfRange(it * 16, it * 16 + 16)) },
                        readUpTo?.let(MessageId::of),
                    )
                }
                READ -> Read(MessageId.of(readAll(readLimits).exact(T_MARK, 16)))
                TYPING -> when (readAll(typingLimits).exact(T_STATE, 1)[0].toInt()) {
                    1 -> Typing(true)
                    0 -> Typing(false)
                    else -> malformed("typing state")
                }
                REACTIONS -> {
                    val fields = readAll(reactionLimits)
                    val event = fields.exact(T_EVENT, 16)
                    val target = fields.exact(T_TARGET, 16)
                    val version = fields.exact(T_VERSION, 8).readLongAt(0)
                    val entries = emojiList(fields[T_EMOJI] ?: malformed("no emoji list"))
                    if (entries.size > MAX_REACTIONS || entries.distinct().size != entries.size) malformed("emoji list")
                    // A newer build may know more emoji: the rest of its set counts, and the event is acked.
                    val emoji = entries.filter(ReactionEmoji::isValid)
                    Reactions(MessageId.of(event), MessageId.of(target), version, emoji, skipped = entries.size - emoji.size)
                }
                DELETE -> {
                    val fields = readAll(deleteLimits)
                    val event = fields.exact(T_EVENT, 16)
                    val ids = fields[T_TARGET] ?: malformed("no targets")
                    if (ids.isEmpty() || ids.size % 16 != 0) malformed("targets size")
                    val targets = (0 until ids.size / 16).map { MessageId.of(ids.copyOfRange(it * 16, it * 16 + 16)) }
                    if (targets.distinct().size != targets.size) malformed("duplicate target")
                    Delete(MessageId.of(event), targets)
                }
                EDIT -> {
                    val fields = readAll(editLimits)
                    val text = fields[T_TEXT] ?: malformed("no text")
                    Edit(
                        MessageId.of(fields.exact(T_EVENT, 16)),
                        MessageId.of(fields.exact(T_TARGET, 16)),
                        fields.exact(T_VERSION, 8).readLongAt(0),
                        utf8(text),
                    )
                }
                MEDIA_MESSAGE -> mediaMessage(readAll(mediaLimits))
                MEDIA_PART -> {
                    val fields = readAll(partLimits)
                    val index = fields.exact(T_INDEX, 1)[0].toInt() and 0xFF
                    val data = fields[T_DATA] ?: malformed("no data")
                    if (index >= MAX_PARTS) malformed("part index")
                    if (data.isEmpty()) malformed("empty part")
                    MediaPart(MessageId.of(fields.exact(T_PART_ID, 16)), MessageId.of(fields.exact(T_PART_OF, 16)), index, data)
                }
                VERIFY_REQUEST -> VerifyRequest(OneTimeValue(readAll(verifyLimits).exact(T_VALUE, VerifyCode.VALUE_SIZE)))
                VERIFY_CONFIRM -> VerifyConfirm(OneTimeValue(readAll(verifyLimits).exact(T_VALUE, VerifyCode.VALUE_SIZE)))
                VERIFY_REJECT -> {
                    val fields = readAll(rejectLimits)
                    VerifyReject(
                        OneTimeValue(fields.exact(T_VALUE, VerifyCode.VALUE_SIZE)),
                        different = fields.exact(T_REJECT_REASON, 1)[0] == REJECT_DIFFERENT,
                    )
                }
                FILE_OFFER -> fileOffer(readAll(offerLimits))
                FILE_ACCEPT, FILE_DECLINE, FILE_COMPLETE, FILE_CANCEL -> {
                    val fields = readAll(if (code == FILE_ACCEPT) fileAcceptLimits else if (code == FILE_CANCEL) fileCancelLimits else fileEventLimits)
                    FileEvent(
                        eventId = MessageId.of(fields.exact(T_EVENT, 16)),
                        messageId = MessageId.of(fields.exact(T_TARGET, 16)),
                        offer = fields.exact(T_OFFER, 8).readLongAt(0),
                        version = fields.exact(T_VERSION, 8).readLongAt(0),
                        action = when (code) {
                            FILE_ACCEPT -> FileAction.Accept(fields.exact(T_NEXT_CHUNK, 4).u32At().toLong())
                            FILE_DECLINE -> FileAction.Decline
                            FILE_COMPLETE -> FileAction.Complete
                            else -> FileAction.Cancel(over = fields.exact(T_REASON, 1)[0] == REASON_OVER)
                        },
                    )
                }
                else -> malformed("inner code")
            }
        }

        private fun utf8(bytes: ByteArray): String =
            bytes.decodeToString().also { if (!it.encodeToByteArray().contentEquals(bytes)) malformed("text not UTF-8") }

        private fun mediaMessage(fields: Map<Int, ByteArray>): MediaMessage {
            val mimeBytes = fields[T_MIME] ?: malformed("no mime")
            val mime = mimeBytes.decodeToString()
            if (mimeBytes.isEmpty() || !mime.encodeToByteArray().contentEquals(mimeBytes)) malformed("mime")
            val size = fields.exact(T_SIZE, 4).u32At()
            val parts = fields.exact(T_PARTS, 1)[0].toInt() and 0xFF
            if (parts !in 1..MAX_PARTS) malformed("parts")
            if (size < parts || size.toLong() > parts.toLong() * MAX_PART_BYTES) malformed("size")
            val audio = mime.startsWith(AUDIO)
            val codec = fields[T_CODEC]
            val duration = fields[T_DURATION]
            val waveform = fields[T_WAVEFORM]
            val voice = if (audio) {
                val id = (codec?.takeIf { it.size == 1 } ?: malformed("codec"))[0].toInt() and 0xFF
                val ms = (duration?.takeIf { it.size == 4 } ?: malformed("duration")).u32At().toLong()
                val bars = waveform?.takeIf { it.isNotEmpty() } ?: malformed("waveform")
                if (id == 0) malformed("codec 0")
                if (ms !in 1..MAX_VOICE_MS) malformed("duration")
                Voice(id, ms, bars.map { it.toInt() and 0xFF })
            } else {
                if (codec != null || duration != null || waveform != null) malformed("voice fields without audio")
                null
            }
            val replyTo = fields[T_REPLY_TO]?.also { if (it.size != 16) malformed("replyTo size") }
            val readUpTo = fields[T_READ_UP_TO]?.also { if (it.size != 16) malformed("readUpTo size") }
            return MediaMessage(
                messageId = MessageId.of(fields.exact(T_ID, 16)),
                senderSeq = fields.exact(T_SEQ, 4).let { ((it[0].toLong() and 0xFF) shl 24) or ((it[1].toLong() and 0xFF) shl 16) or ((it[2].toLong() and 0xFF) shl 8) or (it[3].toLong() and 0xFF) },
                sentAtMs = fields.exact(T_SENT_AT, 8).readLongAt(0),
                mime = mime,
                size = size,
                parts = parts,
                sha256 = fields.exact(T_SHA256, SHA256_SIZE),
                voice = voice,
                replyTo = replyTo?.let(MessageId::of),
                readUpTo = readUpTo?.let(MessageId::of),
                photo = if (mime == PHOTO_MIME) photo(fields) else null,
            )
        }

        /** Null without its fields: a picture of a build that says less, or more. One without the other, or out of the limits, is malformed. */
        private fun photo(fields: Map<Int, ByteArray>): Photo? {
            if (fields[T_SIDES] == null && fields[T_BLURHASH] == null) return null
            val sides = fields.exact(T_SIDES, 4)
            val width = u16At(sides, 0)
            val height = u16At(sides, 2)
            if (width !in 1..PhotoLimits.MAX_SIDE || height !in 1..PhotoLimits.MAX_SIDE || width * height > PhotoLimits.MAX_PIXELS) malformed("sides")
            val hash = fields[T_BLURHASH]?.takeIf { it.size in BLURHASH && it.all { byte -> byte in 0x21..0x7E } } ?: malformed("blurhash")
            val caption = fields[T_CAPTION]?.let { if (it.isEmpty()) malformed("empty caption") else utf8(it) }
            val album = fields[T_ALBUM]?.let {
                if (it.size != 10) malformed("album size")
                val index = it[8].toInt() and 0xFF
                val count = it[9].toInt() and 0xFF
                if (count !in 1..PhotoLimits.MAX_ALBUM || index >= count) malformed("album place")
                Album(it.readLongAt(0), index, count)
            }
            return Photo(width, height, hash.decodeToString(), caption, album)
        }

        private fun fileOffer(fields: Map<Int, ByteArray>): FileOffer {
            val size = fields.exact(T_FILE_SIZE, 8).readLongAt(0)
            if (size !in 1..FileLimits.MAX_BYTES) malformed("file size")
            val chunkSize = u16At(fields.exact(T_CHUNK_SIZE, 2), 0)
            if (!isChunkSize(chunkSize)) malformed("chunk size")
            val version = fields.exact(T_OFFER_VERSION, 8).readLongAt(0)
            if (version <= 0) malformed("offer version")
            return FileOffer(
                eventId = MessageId.of(fields.exact(T_OFFER_EVENT, 16)),
                messageId = MessageId.of(fields.exact(T_ID, 16)),
                senderSeq = fields.exact(T_SEQ, 4).let { ((it[0].toLong() and 0xFF) shl 24) or ((it[1].toLong() and 0xFF) shl 16) or ((it[2].toLong() and 0xFF) shl 8) or (it[3].toLong() and 0xFF) },
                sentAtMs = fields.exact(T_SENT_AT, 8).readLongAt(0),
                // Whatever the sender did not clean is cleaned here: it is shown, and a copy gets this name.
                name = FileName.clean(utf8(fields[T_NAME] ?: malformed("no name"))) ?: malformed("name"),
                size = size,
                sha256 = fields.exact(T_FILE_SHA256, SHA256_SIZE),
                fileKey = fields.exact(T_FILE_KEY, FILE_KEY_SIZE),
                chunkSize = chunkSize,
                version = version,
                caption = fields[T_CAPTION]?.let { if (it.isEmpty()) malformed("empty caption") else utf8(it) },
                replyTo = fields[T_REPLY_TO]?.let { if (it.size != 16) malformed("replyTo size") else MessageId.of(it) },
                readUpTo = fields[T_READ_UP_TO]?.let { if (it.size != 16) malformed("readUpTo size") else MessageId.of(it) },
            )
        }

        private fun u16At(bytes: ByteArray, at: Int): Int = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

        private fun u32(value: Int): ByteArray =
            byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())

        /** Big endian; a value over [Int.MAX_VALUE] is malformed (no size or length here comes near it). */
        private fun ByteArray.u32At(): Int {
            val value = ((this[0].toLong() and 0xFF) shl 24) or ((this[1].toLong() and 0xFF) shl 16) or
                ((this[2].toLong() and 0xFF) shl 8) or (this[3].toLong() and 0xFF)
            if (value > Int.MAX_VALUE) malformed("u32 over Int")
            return value.toInt()
        }

        /** count(1), then count × (length(1) + UTF-8), nothing after. */
        private fun emojiList(bytes: ByteArray): List<String> {
            if (bytes.isEmpty()) malformed("emoji count")
            val count = bytes[0].toInt() and 0xFF
            val out = ArrayList<String>(count)
            var at = 1
            repeat(count) {
                if (at >= bytes.size) malformed("emoji cut")
                val length = bytes[at].toInt() and 0xFF
                if (length !in 1..MAX_REACTION_ENTRY_BYTES || at + 1 + length > bytes.size) malformed("emoji length")
                val raw = bytes.copyOfRange(at + 1, at + 1 + length)
                val text = raw.decodeToString()
                if (!text.encodeToByteArray().contentEquals(raw)) malformed("emoji not UTF-8")
                out += text
                at += 1 + length
            }
            if (at != bytes.size) malformed("emoji list trailing bytes")
            return out
        }

        private fun Map<Int, ByteArray>.exact(type: Int, size: Int): ByteArray {
            val value = this[type] ?: malformed("missing tlv $type")
            if (value.size != size) malformed("tlv $type size")
            return value
        }
    }
}

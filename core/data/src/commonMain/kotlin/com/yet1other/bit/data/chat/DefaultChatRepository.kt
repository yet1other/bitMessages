package com.yet1other.bit.data.chat

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.hexToBytes
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.live.LiveChat
import com.yet1other.bit.data.peer.peerOf
import com.yet1other.bit.data.peer.toDomain
import com.yet1other.bit.data.peer.toTransport
import com.yet1other.bit.data.saved.SavedChat
import com.yet1other.bit.data.storage.now
import com.yet1other.bit.data.storage.shown
import com.yet1other.bit.data.storage.stored
import com.yet1other.bit.database.ChatById
import com.yet1other.bit.database.ChatSummaries
import com.yet1other.bit.database.MessagesBetween
import com.yet1other.bit.database.ReactionsBetween
import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.file.FileRowState
import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.database.message.MediaState
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.domain.audio.EncodedVoice
import com.yet1other.bit.domain.audio.VoiceCodec
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.peer.PeerId as DomainPeerId
import com.yet1other.bit.domain.chat.DeleteMessagesResult as DomainDeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.EditResult
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.LastMessage
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageFile
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessagePhoto
import com.yet1other.bit.domain.chat.MessageReactions
import com.yet1other.bit.domain.chat.MessageVoice
import com.yet1other.bit.domain.chat.PhotoAlbum
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.QuotedMessage
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult as DomainSetReactionsResult
import com.yet1other.bit.domain.chat.VoiceState
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.EditTextResult
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.SendPhotosResult
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SendVoiceResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.VoiceNote
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * Read receipts and the typing indicator work both ways ([SettingsRepository]): off, this phone sends none and its
 * own messages show Delivered instead of Read, or the header shows no typing. The Saved messages chat goes to [saved]:
 * its rows never reach messaging. The Live area goes to [live], and what it has no function for is refused here (ADR-044
 * §12), whatever a screen offers.
 *
 * The rows are read again after every write to a chat, a message or a peer, so only a changed list or header is passed on, and it
 * is mapped on the default dispatcher: a store collects on the main thread.
 */
@Inject
internal class DefaultChatRepository(
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val messaging: Messaging,
    private val settings: SettingsRepository,
    private val saved: SavedChat,
    private val live: LiveChat,
    private val vault: KeyVault,
    private val dispatchers: AppDispatchers,
    private val wall: WallClock,
) : ChatRepository {

    override fun chats(): Flow<List<ChatSummary>> =
        combine(chats.chatSummaries(), messaging.nearby, settings.readReceipts) { rows, nearby, showRead ->
            rows.map { it.toDomain(nearby, showRead) }
        }.distinctUntilChanged().flowOn(dispatchers.default).shown("read the chats")

    override fun chat(id: ChatId): Flow<ChatHeader?> = flow {
        if (saved.isSaved(id)) {
            emit(saved.header(id))
            return@flow
        }
        if (live.isLive(id)) {
            emitAll(live.header(id))
            return@flow
        }
        emitAll(
            combine(chats.chat(id.value), messaging.nearby, messaging.typing, settings.typingIndicator) { row, nearby, typing, on ->
                row?.toDomain(nearby, if (on) typing else emptySet())
            }.distinctUntilChanged().flowOn(dispatchers.default),
        )
    }.shown("read a chat")

    /** Also null while the keys cannot be read: then this phone cannot tell whether [peer] is you, nor send anything. */
    override suspend fun privateChat(peer: DomainPeerId): ChatId? = stored {
        val own = (vault.identity() as? KeyVaultResult.Present)?.value ?: return@stored null
        val id = peer.toTransport()
        if (id == PeerId.of(own.peerId)) return@stored null
        ChatId(chats.openPrivateChat(id.toBytes(), wall.nowEpochMs()))
    }

    override suspend fun markOpened(chat: ChatId) = stored { chats.markOpened(chat.value) }

    /** Saved messages keep no such times; with read receipts off the read time is not shown, as Read is not. */
    override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = stored {
        if (saved.isSaved(chat)) return@stored null
        if (live.isLive(chat)) return@stored live.messageDetails(key)
        val id = runCatching { key.value.hexToBytes() }.getOrNull()?.takeIf { it.size == MessageId.SIZE } ?: return@stored null
        val row = messages.details(chat.value, id) ?: return@stored null
        val showRead = settings.readReceipts.now()
        MessageDetails(
            sentAt = Instant.fromEpochMilliseconds(row.sent_at),
            receivedAt = row.received_at?.let(Instant::fromEpochMilliseconds),
            deliveredAt = row.delivered_at?.let(Instant::fromEpochMilliseconds),
            readAt = row.read_at?.takeIf { showRead }?.let(Instant::fromEpochMilliseconds),
            hops = row.hops?.toInt(),
            editedAt = row.edited_at?.let(Instant::fromEpochMilliseconds),
            editWaiting = row.edit_waiting,
        )
    }

    override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>): DomainSetReactionsResult = stored {
        if (saved.isSaved(chat)) return@stored saved.setReactions(key, emoji)
        // Until reactions have a packet of their own (ADR-046).
        if (live.isLive(chat)) return@stored DomainSetReactionsResult.Invalid
        val id = key.toMessageId()?.takeIf { it.isIn(chat) } ?: return@stored DomainSetReactionsResult.NoSuchMessage
        when (messaging.setReactions(id, emoji)) {
            is SetReactionsResult.Committed -> DomainSetReactionsResult.Committed
            SetReactionsResult.Unchanged -> DomainSetReactionsResult.Unchanged
            SetReactionsResult.NoSuchMessage -> DomainSetReactionsResult.NoSuchMessage
            SetReactionsResult.Invalid -> DomainSetReactionsResult.Invalid
        }
    }

    /** A note is edited here at any time, a private text goes to messaging; the Live area has no edits (ADR-048 §5). */
    override suspend fun editText(chat: ChatId, key: MessageKey, text: String): EditResult = stored {
        if (saved.isSaved(chat)) return@stored saved.edit(key, text)
        if (live.isLive(chat)) return@stored EditResult.NotAllowed
        val id = key.toMessageId() ?: return@stored EditResult.Gone
        when (messaging.editText(chat.value, id, text)) {
            EditTextResult.Done -> EditResult.Done
            EditTextResult.Invalid -> EditResult.Invalid
            EditTextResult.NotAllowed -> EditResult.NotAllowed
            EditTextResult.NoSuchMessage -> EditResult.Gone
        }
    }

    /**
     * A Saved chat's rows are deleted here and only on this phone; a private chat's delete goes to messaging. The Live area
     * deletes nothing: others keep what was public.
     */
    override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DomainDeleteMessagesResult = stored {
        if (saved.isSaved(chat)) return@stored DomainDeleteMessagesResult.Committed(saved.delete(keys.distinct()))
        if (live.isLive(chat)) return@stored DomainDeleteMessagesResult.Committed(0)
        val ids = keys.distinct().mapNotNull { it.toMessageId() }.filter { it.isIn(chat) }
        if (ids.isEmpty()) return@stored DomainDeleteMessagesResult.Committed(0)
        when (val result = messaging.deleteMessages(ids, forEveryone)) {
            is DeleteMessagesResult.Committed -> DomainDeleteMessagesResult.Committed(result.deleted)
            DeleteMessagesResult.NotOwn -> DomainDeleteMessagesResult.NotOwn
        }
    }

    /**
     * Messaging finds a message by id alone, so a key of another chat stops here. A message never changes its chat,
     * so the answer still holds when messaging writes.
     */
    private suspend fun MessageId.isIn(chat: ChatId): Boolean = messages.details(chat.value, toBytes()) != null

    /** Off: a start already sent still gets its stop. Saved messages has nobody to tell, the Live area is not told. */
    override suspend fun setTyping(chat: ChatId, typing: Boolean) = stored {
        if (saved.isSaved(chat) || live.isLive(chat)) return@stored
        messaging.setTyping(chat.value, typing && settings.typingIndicator.now())
    }

    // Saved messages and the Live row take no flags: the queries change private chats only.
    override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = stored { this.chats.setPinned(chats.map { it.value }, on) }

    override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = stored { this.chats.setArchived(chats.map { it.value }, on) }

    override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = stored { this.chats.setMuted(chats.map { it.value }, on) }

    /** In Saved messages the text is a note: stored at once, never sent. In the Live area it is a broadcast. */
    override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?): SendResult = stored {
        if (saved.isSaved(chat)) return@stored saved.note(text, replyTo)
        if (live.isLive(chat)) return@stored live.sendText(text, replyTo)
        when (messaging.sendText(chat.value, text, replyTo?.toMessageId())) {
            is SendTextResult.Committed -> SendResult.Committed
            SendTextResult.Invalid -> SendResult.Invalid
            SendTextResult.NoSuchChat -> SendResult.NoSuchChat
            SendTextResult.Blocked -> SendResult.NotAllowed
        }
    }

    /** In Saved messages the note is kept on this phone (ADR-052 amendment 1); the Live area takes no voice (ADR-044 §12). */
    override suspend fun sendVoice(chat: ChatId, voice: EncodedVoice, replyTo: MessageKey?): SendResult = stored {
        if (saved.isSaved(chat)) return@stored saved.voice(voice, replyTo)
        if (live.isLive(chat)) return@stored SendResult.NotAllowed
        val note = VoiceNote(voice.content, voice.durationMs, voice.waveform)
        when (messaging.sendVoice(chat.value, note, replyTo?.toMessageId())) {
            is SendVoiceResult.Committed -> SendResult.Committed
            SendVoiceResult.Invalid -> SendResult.Invalid
            SendVoiceResult.NoSuchChat -> SendResult.NoSuchChat
            SendVoiceResult.Blocked -> SendResult.NotAllowed
        }
    }

    override suspend fun voiceContent(chat: ChatId, key: MessageKey): ByteArray? = stored {
        if (saved.isSaved(chat)) return@stored saved.voiceContent(key)
        if (live.isLive(chat)) return@stored null
        val id = key.toMessageId()?.toBytes() ?: return@stored null
        if (messages.details(chat.value, id) == null) return@stored null
        messages.mediaArrived(id)
    }

    /** In Saved messages the photos are kept on this phone; the Live area takes none (ADR-049 §6). */
    override suspend fun sendPhotos(chat: ChatId, photos: List<Photo>, caption: String, replyTo: MessageKey?): SendResult = stored {
        if (saved.isSaved(chat)) return@stored saved.photos(photos, caption, replyTo)
        if (live.isLive(chat)) return@stored SendResult.NotAllowed
        when (messaging.sendPhotos(chat.value, photos, caption, replyTo?.toMessageId())) {
            is SendPhotosResult.Committed -> SendResult.Committed
            SendPhotosResult.Invalid -> SendResult.Invalid
            SendPhotosResult.NoSuchChat -> SendResult.NoSuchChat
            SendPhotosResult.Blocked -> SendResult.NotAllowed
        }
    }

    /** Every COMPLETE one was checked: a peer's with its last part, an own one before it was stored. */
    override suspend fun photoContent(chat: ChatId, key: MessageKey): ByteArray? = stored {
        if (saved.isSaved(chat)) return@stored saved.photoContent(key)
        if (live.isLive(chat)) return@stored null
        val id = key.toMessageId()?.toBytes() ?: return@stored null
        if (messages.details(chat.value, id) == null || messages.media(id)?.width == null) return@stored null
        messages.mediaContent(id)
    }

    /** In Saved messages the file is kept on this phone; the Live area takes none (ADR-049 §6). */
    override suspend fun sendFile(chat: ChatId, path: String, name: String, caption: String, replyTo: MessageKey?): SendResult = stored {
        if (saved.isSaved(chat)) return@stored saved.file(path, name, caption, replyTo)
        if (live.isLive(chat)) return@stored SendResult.NotAllowed
        when (messaging.sendFile(chat.value, path, name, caption, replyTo?.toMessageId())) {
            is SendFileResult.Committed -> SendResult.Committed
            SendFileResult.Invalid -> SendResult.Invalid
            SendFileResult.NoSuchChat -> SendResult.NoSuchChat
            SendFileResult.Blocked -> SendResult.NotAllowed
        }
    }

    override suspend fun acceptFile(chat: ChatId, key: MessageKey) = stored {
        if (isPrivate(chat)) key.toMessageId()?.let { messaging.acceptFile(chat.value, it) }
        Unit
    }

    override suspend fun cancelFile(chat: ChatId, key: MessageKey) = stored {
        if (isPrivate(chat)) key.toMessageId()?.let { messaging.cancelFile(chat.value, it) }
        Unit
    }

    override suspend fun openableFile(chat: ChatId, key: MessageKey): String? = stored {
        if (saved.isSaved(chat)) return@stored saved.openableFile(key)
        if (live.isLive(chat)) return@stored null
        messaging.openableFile(chat.value, key.toMessageId() ?: return@stored null)
    }

    private suspend fun isPrivate(chat: ChatId) = !saved.isSaved(chat) && !live.isLive(chat)

    /** Only the Live area keeps such messages: a private one waits in the Outbox, a note is never sent. */
    override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendResult = stored {
        if (live.isLive(chat)) live.sendAgain(key) else SendResult.NotAllowed
    }
}

private fun peerIdOf(bytes: ByteArray?): PeerId? = bytes?.takeIf { it.size == PeerId.SIZE }?.let(PeerId::of)

internal fun ChatSummaries.toDomain(nearby: Set<PeerId>, showRead: Boolean = true): ChatSummary {
    val peer = peerIdOf(peer_id)
    return ChatSummary(
        id = ChatId(chat_id),
        peerCode = peer?.shortCode().orEmpty(),
        nearby = peer != null && peer in nearby,
        lastMessage = last_id?.let { id ->
            val mine = last_mine == true
            val playable = playableVoice(last_media_mime, last_media_codec)
            LastMessage(
                key = MessageKey(id.toHex()),
                text = last_body.orEmpty(),
                mine = mine,
                status = if (mine) last_status?.toDeliveryStatus(showRead) else null,
                at = Instant.fromEpochMilliseconds(last_at ?: last_activity),
                voice = last_voice_ms?.takeIf { playable }?.milliseconds,
                needsUpdate = last_media_mime != null && !last_photo && (!playable || last_voice_ms == null),
                photo = last_photo,
                file = last_file,
            )
        },
        lastActivity = Instant.fromEpochMilliseconds(last_activity),
        pinned = pinned == 1L,
        archived = archived == 1L,
        muted = muted == 1L,
        unread = unread.toInt(),
        peer = peer?.let { peerOf(it.toDomain(), nickname, avatar_seed, last_seen, known = user_wrote == 1L, blocked = blocked, verified = verified) },
    )
}

internal fun ChatById.toDomain(nearby: Set<PeerId>, typing: Set<PeerId> = emptySet()): ChatHeader {
    val peer = peerIdOf(peer_id)
    // M2: a peer is nearby (reachable) when its session is Established over a Ready link (ADR-029).
    return ChatHeader(
        ChatId(chat_id),
        ChatKind.Private(peer?.shortCode().orEmpty()),
        nearby = peer != null && peer in nearby,
        typing = peer != null && peer in typing,
        muted = muted == 1L,
        peer = peer?.let { peerOf(it.toDomain(), nickname, avatar_seed, last_seen, known = user_wrote == 1L, blocked = blocked, verified = verified) },
    )
}

/** [hasRoom], for so many more bytes, is asked only about a photo or a file that is not whole. [moving]: the files whose bytes come or go now. */
internal fun MessagesBetween.toDomain(showRead: Boolean, moving: Set<MessageId>, hasRoom: (Long) -> Boolean): ChatMessage {
    val isMine = mine == true
    return ChatMessage(
        key = MessageKey(message_id.toHex()),
        text = body,
        mine = isMine,
        status = if (isMine) status.toDeliveryStatus(showRead) else null,
        at = Instant.fromEpochMilliseconds(sort_key),
        replyTo = reply_to?.let { id ->
            QuotedMessage(MessageKey(id.toHex()), text = reply_body, mine = reply_mine.takeIf { reply_body != null }, photo = reply_photo, file = reply_file)
        },
        voice = voice(),
        needsUpdate = media_mime != null && voice() == null && photo_width == null,
        edited = edited_at != null,
        photo = photo(isMine, hasRoom),
        file = file(isMine, moving, hasRoom),
    )
}

private fun MessagesBetween.file(mine: Boolean, moving: Set<MessageId>, hasRoom: (Long) -> Boolean): MessageFile? {
    val size = file_size ?: return null
    val here = minOf(size, (file_next ?: 0) * (file_chunk ?: 0))
    val state = when (file_state) {
        FileRowState.OFFERED -> FileState.Offered
        FileRowState.COMPLETE -> FileState.Complete
        FileRowState.CANCELLED -> FileState.Cancelled
        FileRowState.EXPIRED -> FileState.Expired
        FileRowState.BROKEN -> FileState.Broken
        else -> when {
            MessageId.of(message_id) in moving -> FileState.Transferring
            !mine && !hasRoom(size - here) -> FileState.NoSpace
            else -> FileState.WaitingNearby
        }
    }
    return MessageFile(
        name = file_name ?: return null,
        size = size,
        state = state,
        bytesHere = if (state == FileState.Complete) size else here,
        // The rule of FileDao.accept.
        canAskAgain = !mine && file_withdrawn == 0L && (state == FileState.Cancelled || state == FileState.Broken),
    )
}

private fun MessagesBetween.photo(mine: Boolean, hasRoom: (Long) -> Boolean): MessagePhoto? = MessagePhoto(
    width = photo_width?.toInt() ?: return null,
    height = photo_height?.toInt() ?: return null,
    blurhash = photo_blurhash ?: return null,
    state = when (media_state) {
        MediaState.COMPLETE -> PhotoState.Complete
        MediaState.BROKEN -> PhotoState.Broken
        else -> if (hasRoom(0)) PhotoState.Receiving else PhotoState.NoSpace
    },
    partsHere = media_arrived.toInt(),
    parts = media_parts?.toInt() ?: return null,
    album = photoAlbum(photo_album, photo_index, photo_count),
    covered = !mine && user_wrote != 1L,
)

/** Null for a photo alone. The id is random and only compared. */
internal fun photoAlbum(id: Long?, index: Long?, count: Long?): PhotoAlbum? =
    if (id == null || index == null || count == null) null else PhotoAlbum(id.toString(), index.toInt(), count.toInt())

/** The mime of a voice note this build plays (InnerPayload.VOICE_MIME). */
private const val PLAYABLE_VOICE_MIME = "audio/opus"

/** A voice note this build can play; any other content in parts (a later kind, a later codec) is null. */
/** A voice note this build plays: the voice mime in a codec it knows. */
private fun playableVoice(mime: String?, codec: Long?): Boolean =
    mime == PLAYABLE_VOICE_MIME && codec?.let { VoiceCodec.of(it.toInt()) } == VoiceCodec.OpusFrames

private fun MessagesBetween.voice(): MessageVoice? {
    if (!playableVoice(media_mime, media_codec)) return null
    val duration = media_duration_ms ?: return null
    val parts = media_parts ?: return null
    return MessageVoice(
        duration = duration.milliseconds,
        waveform = media_waveform?.map { it.toInt() and 0xFF }.orEmpty(),
        state = when (media_state) {
            MediaState.COMPLETE -> VoiceState.Complete
            MediaState.BROKEN -> VoiceState.Broken
            else -> VoiceState.Receiving
        },
        partsHere = media_arrived.toInt(),
        parts = parts.toInt(),
    )
}

/** The rows of one message, already in the order chosen (reactionsBetween). */
internal fun List<ReactionsBetween>.toDomain(): MessageReactions = MessageReactions(
    peer = filter { !it.mine }.map { it.emoji },
    mine = filter { it.mine }.map { it.emoji },
    pending = filter { it.pending }.map { it.emoji }.toSet(),
)

/** A key of this chat's messages (hex of the 16-byte id); null for anything else. */
internal fun MessageKey.toMessageId(): MessageId? =
    runCatching { value.hexToBytes() }.getOrNull()?.takeIf { it.size == MessageId.SIZE }?.let(MessageId::of)

/** [showRead] false: read receipts are off here, so Read shows as Delivered. */
internal fun String.toDeliveryStatus(showRead: Boolean = true): DeliveryStatus = when (this) {
    MessageStatus.QUEUED -> DeliveryStatus.Queued
    MessageStatus.SENDING -> DeliveryStatus.Sending
    MessageStatus.SENT -> DeliveryStatus.Sent
    MessageStatus.DELIVERED -> DeliveryStatus.Delivered
    MessageStatus.READ -> if (showRead) DeliveryStatus.Read else DeliveryStatus.Delivered
    MessageStatus.FAILED -> DeliveryStatus.Failed
    else -> DeliveryStatus.Queued
}

package com.yet1other.bit.feature.chat.mapper

import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatNote
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.MessageFile
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessageText
import com.yet1other.bit.domain.chat.MessageVoice
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.VoiceState
import com.yet1other.bit.domain.file.FileName
import com.yet1other.bit.domain.outbox.canSendAgain
import com.yet1other.bit.domain.peer.Peer as DomainPeer
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.NEW_MESSAGES_ID
import com.yet1other.bit.feature.chat.emoji.EmojiText
import com.yet1other.bit.feature.chat.ChatComponent.Author
import com.yet1other.bit.feature.chat.ChatComponent.Body
import com.yet1other.bit.feature.chat.ChatComponent.Composer
import com.yet1other.bit.feature.chat.ChatComponent.Counter
import com.yet1other.bit.feature.chat.ChatComponent.FileTap
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.ChatComponent.Model
import com.yet1other.bit.feature.chat.ChatComponent.Note
import com.yet1other.bit.feature.chat.ChatComponent.Peer
import com.yet1other.bit.feature.chat.ChatComponent.Quote
import com.yet1other.bit.feature.chat.ChatComponent.Reach
import com.yet1other.bit.feature.chat.ChatComponent.ReactionChip
import com.yet1other.bit.feature.chat.ChatComponent.Reactions
import com.yet1other.bit.feature.chat.ChatComponent.Selection
import com.yet1other.bit.feature.chat.ChatComponent.SelectionAction
import com.yet1other.bit.feature.chat.ChatComponent.SystemEvent
import com.yet1other.bit.feature.chat.ChatComponent.Transport
import com.yet1other.bit.feature.chat.ChatComponent.Voice
import com.yet1other.bit.feature.chat.store.ChatStore
import com.yet1other.bit.feature.chat.store.Greeting
import com.yet1other.bit.feature.chat.store.canGoAgain
import com.yet1other.bit.feature.chat.store.covered
import com.yet1other.bit.feature.chat.store.inOrder
import com.yet1other.bit.feature.chat.store.leastFar
import com.yet1other.bit.feature.chat.store.editable
import com.yet1other.bit.feature.chat.store.failed
import com.yet1other.bit.feature.chat.store.forwardable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * What the chat's kind and the domain give today: text messages, the draft, and for a private chat the peer and whether they
 * are near (the only bearer is Bluetooth GATT). [now] names the days (Today, Yesterday, a date).
 */
internal fun ChatStore.State.toModel(zone: TimeZone, now: Instant): Model {
    val name = header?.peer?.name ?: PeerName(nickname = null, code = (header?.kind as? ChatKind.Private)?.peerCode.orEmpty())
    val nearby = header?.nearby == true && !blocked
    // The search match while searching, else the original of the last tapped quote.
    val voices = VoiceView(playback, played)
    val lines = itemsOf(this, search?.current ?: original, header?.peer?.name, voices, zone, now)
    return Model(
        kind = header?.kind,
        peer = Peer(
            name = name,
            initial = name.initial,
            colorIndex = identityColorOf(name.code),
            verified = header?.peer?.verified == true && header.peer?.blocked != true,
            favorite = header?.peer?.favorite == true,
            muted = header?.muted == true,
            avatar = header?.peer?.avatar,
        ),
        reach = if (nearby) Reach.Nearby else Reach.OutOfRange(lastSeen = null),
        typing = nearby && can?.showsTyping == true && header?.typing == true,
        transport = if (nearby) Transport.Bluetooth else null,
        noPeers = false,
        inArea = header?.inArea,
        loaded = loaded && header != null,
        greeting = Greeting.takeIf { canGreet },
        hasMenu = can?.hasMenu != false,
        canSelect = can?.canSelect == true,
        canReply = can?.canReply == true,
        canReact = can?.canReact == true,
        items = if (lines.isEmpty()) lines else listOfNotNull(firstLineOf(header?.kind).takeIf { !hasOlder }) + lines,
        place = place?.let { ChatComponent.ListPlace(it.move, item = it.at?.let(::itemOf), below = it.offset) },
        hasNewer = hasNewer,
        unreadBelow = unread,
        composer = editComposer() ?: Composer(
            text = text,
            canSend = canSend,
            counter = can?.let { counterOf(text, it.maxTextBytes) },
            reply = replyQuote(),
            // What has a delivery waits in the Outbox for its peer.
            toOutbox = can?.hasDeliveryInfo == true && !nearby,
            canAttach = can?.canAttach == true,
            voice = when {
                can?.sendsVoice == true -> Voice.Available
                can?.canAttach == false -> Voice.None
                else -> Voice.NotAvailable
            },
            blocked = blocked,
            nobodyNear = nobodyNear,
        ),
        selection = header?.kind?.let { selectionOf(selected, editable(selection).takeIf { can?.canEdit == true }, canForward = selected.all(::forwardable), it, now) },
        search = search?.let(::searchOf),
    )
}

/** The line of the list that has the entry [at]: an album goes by its first photo, and the "new messages" line stands above its message. */
private fun ChatStore.State.itemOf(at: MessageKey): String {
    if (at == line?.before) return NEW_MESSAGES_ID
    val row = rows.firstOrNull { row -> row.any { it.key == at } }
    return (row?.first()?.key ?: at).value
}

/** Of a message that is edited, in place of the draft. */
private fun ChatStore.State.editComposer(): Composer? = editing?.let { edit ->
    Composer(
        text = edit.text,
        canSend = canSaveEdit,
        counter = maxEditBytes?.let { counterOf(edit.text, it) },
        reply = null,
        toOutbox = false,
        canAttach = false,
        voice = Voice.None,
        blocked = false,
        editing = ChatComponent.Editing(edit.key, before = message(edit.key)?.quotedBody() ?: Body.Text(""), caption = edit.caption),
    )
}

/** The chat menu has an item. */
internal val ChatCapabilities.hasMenu: Boolean get() = hasProfile || canSearch

/** What the list opens with, once it has a line: who can read what is written here, where it is not one peer. */
internal fun firstLineOf(kind: ChatKind?): Item.System? = when (kind) {
    ChatKind.Saved -> Item.System("line:only-here", SystemEvent.OnlyOnThisPhone, null)
    ChatKind.Live -> Item.System("line:public", SystemEvent.PublicArea, null)
    is ChatKind.Private, ChatKind.Group, null -> null
}

private fun ChatStore.State.replyQuote(): Quote? =
    replyTo?.let(::message)?.let {
        Quote(it.key, mine = it.mine && it.forwardedFrom == null, it.quotedBody(), from = it.forwardedFrom, author = it.author?.name ?: header?.peer?.name.takeUnless { _ -> it.mine }, avatar = it.author?.avatar)
    }

/** What a quote or a sheet about this message shows: its text, or that it is a voice note, a photo, a file or content this build cannot open. */
internal fun ChatMessage.quotedBody(): Body = when {
    needsUpdate -> Body.NeedsUpdate
    photo != null -> Body.Photos(emptyList(), caption = text)
    file != null -> fileBody(file!!.name, file!!.size, text)
    else -> voice?.let { voiceBody(it, mine, played = true, playback = null) } ?: Body.Text(text)
}

internal fun fileBody(name: String, size: Long?, caption: String) = Body.File(name, size, photo = false, transport = null, transfer = null, caption)

/** A file of the list: how far it is and what a tap does. [blocked]: nothing is asked of its peer. */
internal fun fileBody(message: ChatMessage, file: MessageFile, blocked: Boolean): Body.File {
    // Only a file on its way to this phone lacks room here; at the peer it is one more reason to wait for that phone.
    // And an offer that is not there yet waits for that phone, not for its user.
    val offerThere = message.status == DeliveryStatus.Delivered || message.status == DeliveryStatus.Read
    val waitsForPhone = file.state == FileState.NoSpace || file.state == FileState.Offered && !offerThere
    val state = if (message.mine && waitsForPhone) FileState.WaitingNearby else file.state
    val underWay = file.state == FileState.Transferring || file.state == FileState.WaitingNearby || file.state == FileState.NoSpace
    return fileBody(file.name, file.size, message.text).copy(
        state = state,
        tap = when {
            state == FileState.Complete -> FileTap.Open.takeIf { FileName.canBeOpened(file.name) }
            message.mine || blocked -> null
            state == FileState.Offered || file.canAskAgain -> FileTap.Download
            else -> null
        },
        transfer = if (!underWay) null else ChatComponent.Transfer(
            progress = if (file.size > 0) (file.bytesHere.toFloat() / file.size).coerceIn(0f, 1f) else 0f,
            doneBytes = file.bytesHere,
            totalBytes = file.size,
            transport = null,
            waiting = state != FileState.Transferring,
            cancellable = !blocked,
        ),
    )
}

/** The photos of [album] with its caption. */
private fun ChatStore.State.photosBody(album: List<ChatMessage>) = Body.Photos(
    photos = album.mapNotNull { message ->
        message.photo?.let {
            ChatComponent.Photo(
                message.key, it.width, it.height, it.blurhash,
                arrival = if (message.mine) null else when (it.state) {
                    PhotoState.Complete -> null
                    PhotoState.Receiving -> ChatComponent.Arrival.Partly(it.partsHere, it.parts)
                    PhotoState.NoSpace -> ChatComponent.Arrival.NoSpace
                    PhotoState.Broken -> ChatComponent.Arrival.NotReceived
                },
            )
        }
    },
    caption = album.captions(),
    covered = covered(album),
)

/** A sender puts the caption on the first photo; whatever else has one is shown too. */
internal fun List<ChatMessage>.captions(): String = mapNotNull { it.text.ifEmpty { null } }.joinToString("\n")

/** What the list needs to draw voice notes: the one that plays, and those played. */
private class VoiceView(val playback: ChatStore.Playback?, val played: Set<MessageKey>)

/**
 * A voice note's bubble: its length ("0:12"), bars 0..1 from the note's 0..255, and while it plays or is paused the
 * position and the share played. Your own notes never show the unplayed dot.
 */
internal fun voiceBody(voice: MessageVoice, mine: Boolean, played: Boolean, playback: ChatStore.Playback?): Body.Voice {
    val total = voice.duration.inWholeMilliseconds
    return Body.Voice(
        duration = voiceClock(total),
        levels = voice.waveform.map { it.coerceIn(0, 255) / 255f },
        played = mine || played,
        position = playback?.let { voiceClock(it.positionMs) },
        progress = playback?.let { if (total > 0) (it.positionMs.toFloat() / total).coerceIn(0f, 1f) else 0f },
        playing = playback?.playing == true,
        arrival = if (mine) null else when (voice.state) {
            VoiceState.Complete -> null
            VoiceState.Receiving -> ChatComponent.Arrival.Partly(voice.partsHere, voice.parts)
            VoiceState.Broken -> ChatComponent.Arrival.NotReceived
        },
    )
}

/** "0:07", "1:00": whole seconds, rounded up for a length so a short note never reads 0:00. */
internal fun voiceClock(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0) + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** "1 of 3" counts from the newest match, as Telegram does; up goes to older matches. */
private fun searchOf(search: ChatStore.Search): ChatComponent.Search {
    val matches = search.matches
    val index = matches.indexOf(search.current)
    return ChatComponent.Search(
        query = search.query,
        count = matches.size,
        position = if (index < 0) 0 else matches.size - index,
        canGoOlder = index > 0,
        canGoNewer = index >= 0 && index < matches.lastIndex,
        finding = search.finding,
    )
}

private fun itemsOf(
    state: ChatStore.State,
    match: MessageKey?,
    /** The one who writes to you in a private chat; null elsewhere, and while nothing is known of them. */
    peer: PeerName?,
    voices: VoiceView,
    zone: TimeZone,
    now: Instant,
): List<Item> {
    val rows: List<List<ChatEntry>> = state.rows
    val showsMissingQuotes = state.can?.showsAuthors == true
    val today = now.toLocalDateTime(zone).date
    val items = ArrayList<Item>(rows.size + 4)
    // A quote carries the text and whether it is a photo or a file. The text is empty for a voice note and for content this build cannot open: what it is
    // comes from the original, in the window or kept beside it.
    val withoutText = (state.messages + state.kept).filter { it.voice != null || it.needsUpdate }.associateBy { it.key }
    var day: LocalDate? = null
    for ((index, row) in rows.withIndex()) {
        val entry = row.first()
        val at = entry.at.toLocalDateTime(zone)
        if (at.date != day) {
            day = at.date
            items += Item.Day(dayLabelOf(at.date, today))
        }
        if (state.line != null && row.any { it.key == state.line.before }) items += Item.NewMessages(state.line.count)
        val message = when (entry) {
            is ChatMessage -> entry
            is ChatNote.Joined -> {
                items += Item.System(entry.key.value, SystemEvent.JoinedArea, time = null, name = entry.peer.name)
                continue
            }
            is ChatNote.YouLeft -> {
                items += Item.System(entry.key.value, SystemEvent.LeftArea, time = clockOf(at))
                continue
            }
        }
        // One message, or an album: one row with one of everything.
        val album = row.filterIsInstance<ChatMessage>().inOrder()
        val next = rows.getOrNull(index + 1)?.first() as? ChatMessage
        val failed = album.filter { it.failed }
        val canRetry = album.any { it.canGoAgain && canSendAgain(it.at, now) }
        val status = album.leastFar()?.status
        val matched = album.any { it.key == match }
        val quote = album.firstNotNullOfOrNull { it.replyTo }?.let { quoted ->
            // A message this phone never got, or that is gone: said in the Live area (ADR-046 §6), no quote elsewhere.
            quoted.text?.let { text ->
                val body = if (quoted.photo) Body.Photos(emptyList(), text) else quoted.file?.let { fileBody(it, size = null, text) } ?: withoutText[quoted.key]?.quotedBody() ?: Body.Text(text)
                Quote(quoted.key, quoted.mine == true, body, quoted.from, quoted.author?.name ?: peer.takeUnless { quoted.mine == true }, avatar = quoted.author?.avatar)
            }
                ?: Quote(quoted.key, mine = false, Body.Text(""), isHere = false).takeIf { showsMissingQuotes }
        }
        items += Item.Message(
            key = message.key,
            mine = message.mine,
            body = if (message.needsUpdate) Body.NeedsUpdate else if (message.photo != null) state.photosBody(album) else message.voice?.let {
                voiceBody(it, message.mine, played = message.key in voices.played, playback = voices.playback?.takeIf { p -> p.key == message.key })
            } ?: message.file?.let { fileBody(message, it, state.blocked) } ?: Body.Text(message.text, bigEmoji = if (quote == null && message.forwardedFrom == null) EmojiText.bigEmoji(message.text) else emptyList()),
            time = clockOf(at),
            status = if (message.mine) status?.toStatus() else null,
            // Under the last of a run of queued messages (Chat.dc.html "out-of-range", "no-peers").
            note = when {
                message.notSent -> Note.NotSent
                // Its bubble says so; that no answer came in time is not why.
                message.file?.state == FileState.Cancelled -> null
                failed.isNotEmpty() -> if (canRetry) Note.Failed else Note.TooOldToSendAgain
                else -> Note.Queued(failsInHours = null).takeIf { message.mine && status == DeliveryStatus.Queued && next?.isQueued() != true }
            },
            sendAgain = message.notSent || canRetry && !state.blocked,
            canReply = !message.notSent,
            quote = quote,
            reactions = album.map { it.reactions }.let { all -> reactionsOf(all.flatMap { it.peer }, all.flatMap { it.mine }, all.flatMapTo(HashSet()) { it.pending }) },
            forwardedFrom = message.forwardedFrom,
            author = message.author?.toAuthor(),
            edited = album.any { it.edited },
            selected = album.any { it.key in state.selection },
            // The current search match or a quote's original: outlined, and the list scrolls to it.
            highlighted = matched,
            highlight = if (matched) state.originalShown else 0,
        )
    }
    return joinRuns(items)
}

private fun DomainPeer.toAuthor(): Author =
    Author(id, name, name.initial, avatar, verified)

private fun ChatMessage.isQueued(): Boolean = mine && status == DeliveryStatus.Queued

private fun selectionOf(selected: List<ChatMessage>, editable: ChatMessage?, canForward: Boolean, kind: ChatKind, now: Instant): Selection? {
    if (selected.isEmpty()) return null
    val can = kind.capabilities
    // Copy also takes captions.
    val words = selected.filter { it.text.isNotEmpty() }
    return Selection(
        count = selected.size,
        actions = listOfNotNull(
            SelectionAction.Copy.takeIf { words.isNotEmpty() },
            SelectionAction.Edit.takeIf { editable?.canBeEdited(kind, now) == true },
            SelectionAction.Forward.takeIf { can.canForward && canForward },
            SelectionAction.Delete.takeIf { can.canDeleteMessages },
        ),
        copyText = words.joinToString("\n") { it.text },
    )
}

/**
 * The byte counter (Limits, rule 1): null below 80 % of [limit]; else the characters left, counted in the bytes of
 * the last character (Latin 1, Cyrillic 2, CJK 3, emoji 4). Over the limit [Counter.left] is negative. Counts the
 * trimmed text, as [MessageText.normalize] does.
 */
internal fun counterOf(text: String, limit: Int = MessageText.MAX_BYTES): Counter? {
    val trimmed = text.trim()
    val bytes = trimmed.encodeToByteArray().size
    if (bytes * 5 < limit * 4) return null
    val per = lastCharBytes(trimmed)
    return if (bytes > limit) {
        Counter(left = -((bytes - limit + per - 1) / per), over = true)
    } else {
        Counter(left = (limit - bytes) / per, over = false)
    }
}

/** UTF-8 bytes of the last code point (a surrogate pair is one code point of 4 bytes); 1 for empty text. */
private fun lastCharBytes(text: String): Int {
    val last = text.lastOrNull() ?: return 1
    if (last.isLowSurrogate() && text.length >= 2 && text[text.length - 2].isHighSurrogate()) return 4
    return when {
        last.code < 0x80 -> 1
        last.code < 0x800 -> 2
        else -> 3
    }
}

/**
 * Bubble runs (Chat.dc.html grouping pass): a message joins the previous one when both are bubbles from the same
 * side, it has no quote, and the previous one has no reactions, note, Send again or transfer with Cancel. Photos
 * stand apart. Recomputes [Item.Message.joined] for every message.
 */
internal fun joinRuns(items: List<Item>): List<Item> =
    items.mapIndexed { index, item ->
        if (item !is Item.Message) return@mapIndexed item
        val previous = items.getOrNull(index - 1) as? Item.Message
        val joined = previous != null && joins(previous, item)
        if (item.joined == joined) item else item.copy(joined = joined)
    }

private fun joins(previous: Item.Message, current: Item.Message): Boolean =
    previous.mine == current.mine &&
        previous.author?.id == current.author?.id &&
        previous.body !is Body.Photos &&
        current.body !is Body.Photos &&
        current.quote == null &&
        previous.reactions == null &&
        previous.note == null &&
        !previous.sendAgain &&
        (previous.body as? Body.File)?.transfer?.cancellable != true

/** Up to 5 chips, else 4 and "+N" (Reactions-spec). */
internal const val MAX_REACTION_CHIPS: Int = 5

/**
 * Reaction chips for one message of a private chat (Reactions-spec, Pass 5): the peer's emoji first, then yours, each
 * emoji once with its count; [pending] are yours not delivered yet. Null when nobody reacted.
 */
internal fun reactionsOf(peer: List<String>, mine: List<String>, pending: Set<String> = emptySet()): Reactions? {
    val order = (peer + mine).distinct()
    if (order.isEmpty()) return null
    val chips = order.map { emoji ->
        ReactionChip(
            emoji = emoji,
            count = (if (emoji in peer) 1 else 0) + (if (emoji in mine) 1 else 0),
            mine = emoji in mine,
            pending = emoji in pending && emoji in mine,
        )
    }
    if (chips.size <= MAX_REACTION_CHIPS) return Reactions(chips, more = 0)
    val shown = MAX_REACTION_CHIPS - 1
    return Reactions(chips.take(shown), more = chips.size - shown)
}

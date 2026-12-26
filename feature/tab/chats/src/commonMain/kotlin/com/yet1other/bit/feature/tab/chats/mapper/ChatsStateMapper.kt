package com.yet1other.bit.feature.tab.chats.mapper

import com.yet1other.bit.domain.chat.ChatDraft
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.feature.tab.chats.ChatsComponent
import com.yet1other.bit.feature.tab.chats.ChatsComponent.Bluetooth
import com.yet1other.bit.feature.tab.chats.ChatsComponent.ChatAction
import com.yet1other.bit.feature.tab.chats.ChatsComponent.Empty
import com.yet1other.bit.feature.tab.chats.ChatsComponent.Time
import com.yet1other.bit.feature.tab.chats.sheet.network.NetworkSheetComponent
import com.yet1other.bit.feature.tab.chats.store.ChatsStore
import com.yet1other.bit.feature.tab.chats.store.listedFor
import com.yet1other.bit.feature.tab.chats.store.nearbyIds
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Instant

/** What a Home row can do (C2). Delete chat and its Undo come later (they touch the Outbox and the known-peer rule). */
internal val HomeActions = setOf(ChatAction.Pin, ChatAction.Mute, ChatAction.Archive)

/**
 * One flat list: Saved messages (C16) and the pinned chats, then the other chats, each newest activity first, with
 * the Live area row (M3) above and the Archived row below; no groups yet. Archived chats are on the Archived page,
 * and a search finds them too. [now] places the row times (clock today, weekday this week, else the date). The empty
 * state is about private chats: Saved messages is always there, and the Archived row says where the others went.
 */
internal fun ChatsStore.State.toModel(zone: TimeZone, now: Instant): ChatsComponent.Model {
    val listed = chats.filter { it.listedFor(query) && it.matches(query) }.sortedByDescending { it.lastActivity }
    val (pinned, others) = listed.partition { it.pinned && !it.archived }
    val savedNote = saved?.takeIf { it.matches(query) }
    // A search finds a chat by its message, so its rows show the message.
    val shown = if (query.isBlank()) drafts else emptyMap()
    // Saved messages is always pinned: it stands among the pinned chats by its own last activity.
    val top = pinned.map { it.lastActivity to it.toRow(zone, now, typing = it.id in typing, draft = shown[it.id]) } +
        listOfNotNull(savedNote?.let { it.lastActivity to it.toRow(zone, now, draft = shown[it.id]) })
    val archivedCount = chats.count { it.archived }.takeIf { it > 0 && query.isBlank() }
    return ChatsComponent.Model(
        query = query,
        network = ChatsComponent.NetworkChip(bluetooth = permission.toBluetooth(), inArea = inArea()),
        liveArea = liveInArea?.let(ChatsComponent::LiveArea),
        rows = top.sortedByDescending { (at, _) -> at }.map { (_, row) -> row } + others.map { it.toRow(zone, now, typing = it.id in typing, draft = shown[it.id]) },
        archived = archivedCount,
        archivedUnread = if (archivedCount == null) 0 else chats.filter { it.archived }.sumOf { it.unread },
        empty = when {
            archivedCount != null -> null
            chats.isEmpty() && query.isBlank() -> Empty.NoChats
            listed.isEmpty() && savedNote == null -> if (chats.isEmpty()) Empty.NoChats else Empty.NoResults
            else -> null
        },
        selection = selection.takeIf { it.isNotEmpty() }?.let(ChatsComponent::Selection),
        actions = HomeActions,
        fab = emptyList(),
        snackbar = null,
    )
}

/** The network sheet: in M2 every peer in the area is 1 hop away, and there are no network settings yet. */
internal fun ChatsStore.State.toNetworkSheetModel(): NetworkSheetComponent.Model {
    val inArea = inArea()
    return NetworkSheetComponent.Model(
        inArea = inArea,
        nearby = inArea,
        viaHops = null,
        bluetooth = permission.toBluetooth(),
        fastTransfer = null,
        battery = null,
        canOpenNetworkSettings = false,
    )
}

/** Peers in the area: a private chat exists for every proven peer, and M2 reaches only direct (1 hop) peers. */
private fun ChatsStore.State.inArea(): Int? =
    if (permission == BluetoothPermission.Granted) chats.nearbyIds().size else null

/**
 * The adapter switch is not in the domain yet, so [Bluetooth.Off] never comes from here. Before the user answers the
 * prompt the mesh cannot run, which the chip draws like a refusal.
 */
private fun BluetoothPermission.toBluetooth(): Bluetooth =
    when (this) {
        BluetoothPermission.Granted -> Bluetooth.On
        BluetoothPermission.NotAsked, BluetoothPermission.Denied -> Bluetooth.NotAllowed
        BluetoothPermission.LocationOff -> Bluetooth.LocationOff
    }

/** Case-insensitive, on the nickname, the code (also typed as "#3F2A") and the last message, the name of a file too. A blank query matches every chat. */
private fun ChatSummary.matches(query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return peerName.nickname?.contains(needle, ignoreCase = true) == true ||
        peerName.code.contains(needle.codeQuery(), ignoreCase = true) ||
        lastMessage?.text?.contains(needle, ignoreCase = true) == true ||
        lastMessage?.file?.contains(needle, ignoreCase = true) == true
}

/** The screen shows the code as "#3F2A". A lone "#" finds nobody by code. */
private fun String.codeQuery(): String = if (length > 1) removePrefix("#") else this

/** The note text only: the row's name is the UI's ("Saved messages"), so a search for it finds nothing here. */
private fun SavedSummary.matches(query: String): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || lastText?.contains(needle, ignoreCase = true) == true || lastFile?.contains(needle, ignoreCase = true) == true
}

private fun SavedSummary.toRow(zone: TimeZone, now: Instant, draft: ChatDraft?) = ChatsComponent.Row(
    id = id,
    name = "",
    initials = "",
    colorIndex = null,
    kind = ChatKind.Saved,
    reach = ChatsComponent.Reach.OnThisPhone,
    pinned = true,
    muted = false,
    unread = 0,
    preview = lastText?.let { ChatsComponent.Preview.Message(text = it, mine = true, sender = null, status = null, voice = lastVoice?.let(::voiceLength), photo = lastPhoto, file = lastFile) },
    time = lastActivity.toTime(zone, now),
    draft = draft?.line(),
)

internal fun ChatSummary.toRow(zone: TimeZone, now: Instant, typing: Boolean, draft: ChatDraft?) = ChatsComponent.Row(
    id = id,
    name = peerName.nickname ?: peerName.code,
    initials = peerName.initial,
    colorIndex = peerColorIndex(peerCode),
    kind = ChatKind.Private(peerCode),
    reach = if (nearby && !blocked) ChatsComponent.Reach.Nearby else ChatsComponent.Reach.OutOfRange,
    pinned = pinned,
    muted = muted,
    unread = unread,
    preview = lastMessage?.let {
        ChatsComponent.Preview.Message(
            text = it.text,
            mine = it.mine,
            sender = null,
            status = it.status?.toStatus(),
            voice = it.voice?.let(::voiceLength),
            needsUpdate = it.needsUpdate,
            photo = it.photo,
            file = it.file,
        )
    },
    time = (lastMessage?.at ?: lastActivity).toTime(zone, now),
    peer = peerName,
    avatar = peer?.avatar,
    typing = typing && !blocked,
    draft = draft?.takeIf { unread == 0 && !blocked }?.line(),
    blocked = blocked,
    verified = peer?.verified == true && !blocked,
)

/** The row has one line for it. Null for a draft that is a reply without a text yet. */
private fun ChatDraft.line(): String? = text.trim().replace(LineBreaks, " ").ifEmpty { null }

private val LineBreaks = Regex("\\s*\\n\\s*")

private val ChatSummary.blocked: Boolean get() = peer?.blocked == true

private val ChatSummary.peerName: PeerName get() = peer?.name ?: PeerName(nickname = null, code = peerCode)

/** "0:12": a voice note's length, whole seconds rounded up so a short note never reads 0:00. */
internal fun voiceLength(length: Duration): String {
    val seconds = (length.inWholeMilliseconds + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/**
 * The identity colour is the first fingerprint byte mod 8 (Identity.kt). The peer code is the first two bytes of the
 * peer id in hex, and the peer id starts with the fingerprint, so its first byte is the same.
 */
private fun peerColorIndex(peerCode: String): Int? = peerCode.take(2).toIntOrNull(16)?.mod(8)

private fun DeliveryStatus.toStatus(): ChatsComponent.Status =
    when (this) {
        DeliveryStatus.Queued -> ChatsComponent.Status.Queued
        DeliveryStatus.Sending -> ChatsComponent.Status.Sending
        DeliveryStatus.Sent -> ChatsComponent.Status.Sent
        DeliveryStatus.Delivered -> ChatsComponent.Status.Delivered
        DeliveryStatus.Read -> ChatsComponent.Status.Read
        DeliveryStatus.Failed -> ChatsComponent.Status.Failed
    }

private fun Instant.toTime(zone: TimeZone, now: Instant): Time {
    val at = toLocalDateTime(zone)
    val days = at.date.daysUntil(now.toLocalDateTime(zone).date)
    return when {
        days <= 0 -> Time.Today("${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}")
        days < 7 -> Time.ThisWeek(at.date.dayOfWeek)
        else -> Time.Earlier(at.date)
    }
}

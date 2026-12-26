package com.yet1other.bit.feature.tab.main.search.mapper

import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.LastMessage
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.feature.tab.main.search.SearchComponent
import com.yet1other.bit.feature.tab.main.search.store.SearchStore
import kotlin.time.Duration

internal fun SearchStore.State.toModel(origin: SearchComponent.Origin): SearchComponent.Model {
    val typed = query.isNotBlank()
    val results = searched.takeIf { typed && it.isNotBlank() }?.let { searched ->
        when (origin) {
            SearchComponent.Origin.Chats ->
                SearchComponent.Results(
                    query = searched,
                    chats = chats.search(searched, savedMessages = savedMessages),
                    people = emptyList(),
                )
            // Every proven peer has a private chat, so the people are the chats' peers, found by nickname or code only.
            SearchComponent.Origin.People ->
                SearchComponent.Results(query = searched, chats = emptyList(), people = chats.search(searched, byLine = false))
        }
    }
    // Nothing typed: the tab's whole list under Recent, so a tap there opens it the same way as a result. On Chats,
    // Saved messages comes first, as it does on the list.
    val everyone = if (active && !typed) {
        val onChats = origin == SearchComponent.Origin.Chats
        listOfNotNull(savedMessages?.takeIf { onChats }?.toHit(lineMatch = null)) +
            chats.map { it.toHit(last = it.lastMessage?.takeIf { onChats }) }
    } else {
        emptyList()
    }
    return SearchComponent.Model(
        active = active,
        query = query,
        recents = recents,
        everyone = everyone,
        results = results,
        searching = typed && searched != query.trim(),
    )
}

/**
 * Case-insensitive on the nickname and the code (also typed as the screen shows it, "#3F2A"), then (with [byLine]) on the
 * last message, the name of a file before its caption. Nicknames and codes that start with the query come first, then those that contain it, then chats found by their last message; inside each group the repository's
 * order (most recent activity first) stays.
 *
 * [savedMessages] (Chats only) is found by its last note alone, first among the chats found by their last message,
 * as it is first on the list. Its name is the UI's ("Saved messages"), so typing that name finds nothing, as on the
 * Chats list's own filter.
 */
internal fun List<ChatSummary>.search(
    query: String,
    byLine: Boolean = true,
    savedMessages: SavedSummary? = null,
): List<SearchComponent.ChatHit> {
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()
    val saved = savedMessages?.takeIf { byLine }?.let { summary ->
        val inFile = summary.lastFile?.find(needle)
        val inLine = if (inFile == null) summary.lastText?.find(needle) else null
        if (inFile != null || inLine != null) summary.toHit(inLine, inFile) else null
    }
    val found = mapNotNull { chat ->
        val nickname = chat.name.nickname?.find(needle)
        val code = chat.name.code.find(if (needle.length > 1) needle.removePrefix("#") else needle)
        val last = chat.lastMessage?.takeIf { byLine }
        val inFile = if (nickname == null && code == null) last?.file?.find(needle) else null
        val inLine = if (nickname == null && code == null && inFile == null) last?.text?.find(needle) else null
        val rank = when {
            nickname?.first == 0 || code?.first == 0 -> 0
            nickname != null || code != null -> 1
            inFile != null || inLine != null -> 2
            else -> return@mapNotNull null
        }
        rank to chat.toHit(nickname, code, last, inLine, inFile)
    }.sortedBy { it.first }
    val (byName, byMessage) = found.partition { it.first < 2 }
    return byName.map { it.second } + listOfNotNull(saved) + byMessage.map { it.second }
}

private fun String.find(needle: String): IntRange? =
    indexOf(needle, ignoreCase = true).takeIf { it >= 0 }?.let { it until it + needle.length }

private fun SavedSummary.toHit(lineMatch: IntRange? = null, fileMatch: IntRange? = null) = SearchComponent.ChatHit(
    id = id,
    name = null,
    initials = "",
    colorIndex = null,
    nearby = false,
    nicknameMatch = null,
    codeMatch = null,
    line = lastText,
    lineMatch = lineMatch,
    avatar = null,
    kind = ChatKind.Saved,
    voice = lastVoice?.let(::voiceLength),
    photo = lastPhoto,
    file = lastFile,
    fileMatch = fileMatch,
)

private val ChatSummary.name: PeerName get() = peer?.name ?: PeerName(nickname = null, code = peerCode)

private fun ChatSummary.toHit(
    nicknameMatch: IntRange? = null,
    codeMatch: IntRange? = null,
    last: LastMessage?,
    lineMatch: IntRange? = null,
    fileMatch: IntRange? = null,
) = SearchComponent.ChatHit(
    id = id,
    name = name,
    initials = name.initial,
    colorIndex = peerColorIndex(peerCode),
    nearby = nearby && peer?.blocked != true,
    nicknameMatch = nicknameMatch,
    codeMatch = codeMatch,
    line = last?.text,
    lineMatch = lineMatch,
    avatar = peer?.avatar,
    kind = ChatKind.Private(peerCode),
    voice = last?.voice?.let(::voiceLength),
    needsUpdate = last?.needsUpdate == true,
    photo = last?.photo == true,
    file = last?.file,
    fileMatch = fileMatch,
    blocked = peer?.blocked == true,
)

/** "0:12", rounded up as on the Chats row (ChatsStateMapper). */
private fun voiceLength(length: Duration): String {
    val seconds = (length.inWholeMilliseconds + 999) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Same identity colour as the Chats rows: the first fingerprint byte mod 8. */
private fun peerColorIndex(peerCode: String): Int? = peerCode.take(2).toIntOrNull(16)?.mod(8)

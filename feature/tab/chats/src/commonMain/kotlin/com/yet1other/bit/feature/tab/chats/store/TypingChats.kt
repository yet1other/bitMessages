package com.yet1other.bit.feature.tab.chats.store

import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The chats among [nearby] whose peer is typing to you now. The list has no such field, so the headers say it, and only
 * those of peers in range are read: typing is told over a direct link only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun ChatRepository.typingIn(nearby: Flow<Set<ChatId>>): Flow<Set<ChatId>> =
    nearby.distinctUntilChanged().flatMapLatest { ids ->
        if (ids.isEmpty()) return@flatMapLatest flowOf(emptySet())
        combine(ids.map { id -> chat(id).map { it?.takeIf { it.typing && it.kind.capabilities.showsTyping }?.id } }) { typing ->
            typing.filterNotNull().toSet()
        }
    }.distinctUntilChanged()

/** A blocked peer is not shown as nearby (ADR-060). */
internal fun List<ChatSummary>.nearbyIds(): Set<ChatId> = filter { it.nearby && it.peer?.blocked != true }.mapTo(mutableSetOf()) { it.id }

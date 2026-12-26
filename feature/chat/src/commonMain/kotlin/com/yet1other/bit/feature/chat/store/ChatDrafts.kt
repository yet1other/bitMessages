package com.yet1other.bit.feature.chat.store

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.domain.chat.ChatDraft
import com.yet1other.bit.domain.chat.ChatDraftRepository
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.feature.chat.UnsentTexts
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** What stands in a composer: its text and the message it replies to. */
internal data class Unsent(val text: String = "", val replyTo: MessageKey? = null) {
    val isEmpty: Boolean get() = text.isBlank() && replyTo == null

    /** Texts of the user are in no log. */
    override fun toString(): String = "Unsent(***)"
}

/**
 * Keeps what was not sent in each chat, also after a restart (order 3, B7). A change is stored after a pause in the typing, or at
 * once with [save]. Until it is stored it is held here, so a chat that opens again has it, and one that the phone could not store
 * is stored with the next change. Lives for the app process, on the main thread like [ChatSender]: the chat may close at once.
 */
@SingleIn(AppScope::class)
@Inject
internal class ChatDrafts(
    private val repository: ChatDraftRepository,
    private val wallClock: WallClock,
    dispatchers: AppDispatchers,
) : UnsentTexts {
    private class Held(var unsent: Unsent, var at: Instant) {
        var changed = true
        var writing = false
        var write: Job? = null
        var pause: Job? = null
    }

    /** Lazy: the graph is built where there may be no main thread yet (host tests of the launch). */
    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatchers.main.immediate) }
    private val held = HashMap<ChatId, Held>()

    /** Counts the changes: a read that one overtook is read again. */
    private var changes = 0

    private val additions = MutableSharedFlow<ChatId>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Nothing when there is no draft, and when the phone cannot read. */
    suspend fun load(chat: ChatId): Unsent {
        storing(onNotStored = { Log.w(TAG, "draft not read") }) { return read(chat) }
        return held[chat]?.unsent ?: Unsent()
    }

    private suspend fun read(chat: ChatId): Unsent {
        while (true) {
            held[chat]?.let { return it.unsent }
            val before = changes
            val stored = repository.draft(chat)
            if (before == changes) return stored?.let { Unsent(it.text, it.replyTo) } ?: Unsent()
        }
    }

    /** The draft of [chat] each time [add] changed it: an open composer has to show it, or its next key would undo it. */
    fun added(chat: ChatId): Flow<Unsent> = additions.filter { it == chat }.map { load(chat) }

    /** A draft that cannot be read is left alone: it may be there. */
    override suspend fun add(chat: ChatId, text: String): Boolean {
        val now = try {
            read(chat)
        } catch (_: NotStoredException) {
            Log.w(TAG, "draft not read")
            return false
        }
        change(chat, now.copy(text = if (now.text.isBlank()) text else "${now.text}\n$text"))
        additions.tryEmit(chat)
        save(chat)
        val draft = held[chat] ?: return true
        draft.write?.join()
        return !draft.changed
    }

    fun change(chat: ChatId, unsent: Unsent) {
        changes++
        val at = Instant.fromEpochMilliseconds(wallClock.nowEpochMs())
        val draft = held.getOrPut(chat) { Held(unsent, at) }
        draft.unsent = unsent
        draft.at = at
        draft.changed = true
        draft.pause?.cancel()
        draft.pause = scope.launch {
            delay(PAUSE_MS)
            save(chat)
        }
    }

    /**
     * [sent] is a message now. What was typed or picked meanwhile is the new draft and stays. Stored at once, by the same one
     * writer as every change: no older text can come after it.
     */
    suspend fun sent(chat: ChatId, sent: Unsent) {
        val now = load(chat)
        val left = Unsent(now.text.takeIf { it != sent.text }.orEmpty(), now.replyTo.takeIf { it != sent.replyTo })
        if (left == now) return
        change(chat, left)
        save(chat)
    }

    /** Writes of one chat go one at a time, the newest last. */
    fun save(chat: ChatId) {
        val draft = held[chat] ?: return
        draft.pause?.cancel()
        if (draft.writing) return
        draft.writing = true
        draft.write = scope.launch {
            try {
                while (draft.changed) {
                    draft.changed = false
                    storing(
                        onNotStored = {
                            Log.w(TAG, "draft not stored")
                            draft.changed = true
                            return@launch
                        },
                    ) { repository.setDraft(chat, draft.unsent.takeUnless { it.isEmpty }?.let { ChatDraft(it.text, it.replyTo, draft.at) }) }
                }
                held -= chat
            } finally {
                draft.writing = false
            }
        }
    }

    private companion object {
        const val TAG = "Chat"
        const val PAUSE_MS = 500L
    }
}

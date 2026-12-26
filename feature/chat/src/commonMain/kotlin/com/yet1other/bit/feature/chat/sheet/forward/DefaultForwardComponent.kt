package com.yet1other.bit.feature.chat.sheet.forward

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.common.Log
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.mapper.captions
import com.yet1other.bit.feature.chat.mapper.identityColorOf
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.Output
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.Target
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.TargetKind
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.TargetReach
import com.yet1other.bit.feature.chat.store.captioned
import com.yet1other.bit.feature.chat.store.inOrder
import com.yet1other.bit.feature.chat.store.inRows
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * Forward of texts and photos (handoff task 5, ADR-049): Saved messages first, then the private chats of `ChatRepository.chats()`
 * (Nearby, or out of range and waiting in the Outbox). Saved messages stays first whatever the search, as its name
 * is the UI's. Several messages go in list order; they are read when the sheet opens, and again to be sent, so
 * one deleted while the sheet is open is skipped. Send works once:
 * [ForwardSender] owns the sending, so a double tap or a closed sheet changes nothing.
 */
internal class DefaultForwardComponent(
    componentContext: ComponentContext,
    private val source: ChatId,
    keys: List<MessageKey>,
    chats: ChatRepository,
    private val histories: ChatHistoryRepository,
    saved: SavedMessagesRepository,
    private val sender: ForwardSender,
    private val onOutput: (Output) -> Unit,
) : ForwardComponent, ComponentContext by componentContext {

    private data class State(
        val query: String = "",
        val chats: List<ChatSummary> = emptyList(),
        val saved: SavedSummary? = null,
        /** Those to forward that this phone still has, in the chat's list order. */
        val messages: List<ChatMessage> = emptyList(),
        /** The source chat's peer code: the author label of the peer's messages in Saved messages. */
        val sourceCode: String? = null,
        val checked: List<ChatId> = emptyList(),
        val sent: Boolean = false,
    )

    private val wanted = keys.toSet()
    private var state = State()
    private val current = MutableValue(state.toModel())
    override val model: Value<ForwardComponent.Model> = current

    init {
        val scope = coroutineScope()
        scope.launch {
            chats.chats().collect { list ->
                val blocked = list.filter { it.peer?.blocked == true }.map { it.id }
                update { copy(chats = list, checked = checked - blocked.toSet()) }
            }
        }
        scope.launch {
            // The first look makes the chat; without room for it Saved messages is not among the targets.
            storing(onNotStored = { Log.w(TAG, "no Saved messages to forward to: not stored") }) {
                saved.summary.collect { summary -> update { copy(saved = summary) } }
            }
        }
        scope.launch { chats.chat(source).collect { header -> update { copy(sourceCode = (header?.kind as? ChatKind.Private)?.peerCode?.ifEmpty { null }) } } }
        scope.launch {
            storing(onNotStored = { Log.w(TAG, "nothing to forward: the messages could not be read") }) {
                val read = histories.messages(source, wanted)
                update { copy(messages = read) }
            }
        }
    }

    private inline fun update(change: State.() -> State) {
        state = state.change()
        current.value = state.toModel()
    }

    override fun onQueryChanged(query: String) = update { copy(query = query) }

    override fun onTargetClicked(chat: ChatId) {
        if (state.sent || state.targets().none { it.chat == chat && it.available }) return
        update { copy(checked = if (chat in checked) checked - chat else checked + chat) }
    }

    override fun onSendClicked() {
        val now = state
        if (now.sent || now.checked.isEmpty()) return
        if (now.messages.isEmpty()) return
        update { copy(sent = true) }
        // In the list's order: Saved messages, then the chats as Chats lists them.
        val order = now.targets().map { it.chat }
        val targets = now.checked.sortedBy { order.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        onOutput(Output.Sent(sender.send(source, targets, now.saved?.id) { read(now.sourceCode) }))
    }

    override fun onDismissed() = onOutput(Output.Dismissed)

    private suspend fun read(sourceCode: String?): List<ForwardItem> = histories.messages(source, wanted).inRows().map { row ->
        val messages = row.filterIsInstance<ChatMessage>().inOrder()
        val first = messages.first()
        if (first.photo != null) {
            ForwardItem.Photos(messages, messages.caption())
        } else {
            ForwardItem.Text(SavedItem(first.text, from = if (first.mine) first.forwardedFrom else sourceCode))
        }
    }

    /** An album goes with one caption: all of them, or the first where they are too long together. */
    private fun List<ChatMessage>.caption(): String =
        captions().takeIf { it.encodeToByteArray().size <= PhotoLimits.MAX_CAPTION_BYTES } ?: captioned()?.text.orEmpty()

    private fun State.targets(): List<Target> {
        val needle = query.trim()
        // Forwarding from Saved messages to itself would only copy it again.
        val savedTarget = saved?.takeIf { it.id != source }?.let {
            Target(it.id, TargetKind.Saved, name = "", initials = "", colorIndex = null, TargetReach.OnThisPhone,
                available = true, checked = it.id in checked)
        }
        // Nothing goes to somebody who is blocked.
        val people = chats.filter { it.peer?.blocked != true }
            .map { it to (it.peer?.name ?: PeerName(nickname = null, code = it.peerCode)) }
            .filter { (_, name) -> name.matches(needle) }
            .map { (it, name) ->
                Target(
                    chat = it.id,
                    kind = TargetKind.Person,
                    name = name.nickname ?: name.code,
                    initials = name.initial,
                    colorIndex = identityColorOf(name.code),
                    reach = if (it.nearby) TargetReach.Nearby else TargetReach.WaitsInOutbox,
                    available = true,
                    checked = it.id in checked,
                    peer = name,
                    avatar = it.peer?.avatar,
                )
            }
        return listOfNotNull(savedTarget) + people
    }

    /** By nickname or code, the code also as the screen shows it ("#3F2A"). */
    private fun PeerName.matches(needle: String): Boolean =
        needle.isEmpty() || nickname?.contains(needle, ignoreCase = true) == true ||
            code.contains(if (needle.length > 1) needle.removePrefix("#") else needle, ignoreCase = true)

    private fun State.toModel(): ForwardComponent.Model {
        return ForwardComponent.Model(
            body = messages.firstOrNull()?.takeIf { it.photo != null }?.let { ChatComponent.Body.Photos(emptyList(), it.text) }
                ?: ChatComponent.Body.Text(messages.firstOrNull()?.text.orEmpty()),
            query = query,
            targets = targets(),
            checked = checked.size,
            canSend = !sent && checked.isNotEmpty() && messages.isNotEmpty(),
            count = messages.size,
        )
    }

    private companion object {
        const val TAG = "Forward"
    }
}

@Inject
internal class DefaultForwardComponentFactory(
    private val chats: ChatRepository,
    private val histories: ChatHistoryRepository,
    private val saved: SavedMessagesRepository,
    private val sender: ForwardSender,
) : ForwardComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        chat: ChatId,
        keys: List<MessageKey>,
        onOutput: (Output) -> Unit,
    ): ForwardComponent = DefaultForwardComponent(componentContext, chat, keys, chats, histories, saved, sender, onOutput)
}

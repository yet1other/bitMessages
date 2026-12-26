package com.yet1other.bit.feature.chat.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.common.Log
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatPlace
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.EditResult
import com.yet1other.bit.domain.chat.GoTo
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.domain.chat.HistoryWindow
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.storage.storing
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Inject
internal class ChatStoreFactory(
    private val storeFactory: StoreFactory,
    private val chats: ChatRepository,
    private val histories: ChatHistoryRepository,
    private val drafts: ChatDrafts,
    private val sender: ChatSender,
    private val voices: ChatVoices,
    private val clearer: ChatClearer,
    private val editor: ChatEditor,
    private val opener: ChatOpener,
    private val outbox: OutboxRepository,
    private val places: ChatPlaces,
    private val blocks: BlockRepository,
) {
    fun create(chat: ChatId): ChatStore =
        object : ChatStore, Store<ChatStore.Intent, ChatStore.State, ChatStore.Label> by storeFactory.create(
            name = "ChatStore",
            initialState = ChatStore.State(),
            bootstrapper = SimpleBootstrapper(ChatStore.Action.Observe),
            executorFactory = { ExecutorImpl(chat) },
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl(private val chat: ChatId) :
        CoroutineExecutor<ChatStore.Intent, ChatStore.Action, ChatStore.State, ChatStore.Msg, ChatStore.Label>() {

        private val history = histories.history(chat, HistoryPlace.FirstUnread)

        private var visible = false

        /** What the list shows; null from a move of the window until the list tells it there. */
        private var shown: ChatStore.Intent.Shown? = null

        /** The last word of the list on where it stands; null before the first. */
        private var stands: ChatStore.Intent.Stands? = null

        /** The chat was left there. Null once the chat went to it, or to something that comes first. */
        private var leftAt: ChatPlace? = null

        /** What the chat shows when [leftAt] is gone: the window it opened with. */
        private var withheld: HistoryWindow? = null

        /** The user or a sent message moved the list, maybe before the place the chat was left at is read: it comes too late then. */
        private var movedOn = false

        /** The newest message of the peer that was on the screen while the chat was [visible]. */
        private var seen: ChatEntry? = null

        /** The last mark that was stored; null when it has to go again. */
        private var marked: MessageKey? = null

        /** Read marks, one call at a time and only the newest waiting: while the list scrolls there are many. */
        private val readMarks = Channel<MessageKey>(Channel.CONFLATED)

        /** The button down went to the first unread message: from there the next tap goes to the end. */
        private var wentToUnread = false

        private var keptJob: Job? = null
        private var searchJob: Job? = null

        /** A wave went and the list does not show it yet: a second tap must not send another. */
        private var greeted = false

        /**
         * Here and not at the callers: every way into a chat makes this store (a row, search, a profile, a link, a
         * notification, a restored screen). What the user sends waits for it, the composer does not.
         */
        private val opening = opener.open(chat)

        /**
         * Composer changes for messaging, one call at a time and only the newest waiting: a coroutine per keystroke
         * could run a stop after the start that followed it.
         */
        private val typingChanges = Channel<Boolean>(Channel.CONFLATED)

        private val voicePlayer = ChatVoicePlayer(
            voices = voices,
            scope = scope,
            content = { key -> chats.voiceContent(chat, key) },
            voiceOf = { key -> state().message(key)?.voice },
            onChange = { dispatch(ChatStore.Msg.PlaybackChanged(it)) },
            onPlayed = { key ->
                voices.markPlayed(key)
                dispatch(ChatStore.Msg.Played(setOf(key)))
            },
            onRefused = ::publish,
        )

        override fun executeAction(action: ChatStore.Action) {
            when (action) {
                ChatStore.Action.Observe -> {
                    sender.sending(chat)?.let(::follow)
                    scope.launch { restoreDraft() }
                    scope.launch { drafts.added(chat).collect { dispatch(ChatStore.Msg.TextChanged(it.text)) } }
                    scope.launch { chats.chat(chat).collect(::onHeader) }
                    scope.launch { for (typing in typingChanges) silently("typing") { chats.setTyping(chat, typing) } }
                    scope.launch {
                        for (upTo in readMarks) silently("read mark") {
                            histories.markRead(chat, upTo)
                            marked = upTo
                        }
                    }
                    scope.launch {
                        leftAt = places.load(chat).takeUnless { movedOn }
                        history.window.collect(::onWindow)
                    }
                }
            }
        }

        /** When the peer is blocked, what goes to them stops. The draft and its reply stay for after an unblock. */
        private fun onHeader(header: ChatHeader?) {
            val before = state().blocked
            dispatch(ChatStore.Msg.HeaderLoaded(header))
            if (before || !state().blocked) return
            typingChanges.trySend(false)
            if (state().editing != null) dispatch(ChatStore.Msg.EditChanged(null))
        }

        /** Unread messages come first. Without them the chat goes to where it was left, and shows nothing before it is there. */
        private fun onWindow(window: HistoryWindow) {
            val place = leftAt ?: return show(window)
            val first = withheld
            when {
                first != null && window.move != first.move -> {
                    leftAt = null
                    withheld = null
                    show(window, place.offset.takeIf { window.at == place.message })
                }
                window.unread != null -> {
                    leftAt = null
                    show(window)
                }
                else -> {
                    withheld = window
                    if (first == null) scope.launch { goToLeft(place) }
                }
            }
        }

        private suspend fun goToLeft(place: ChatPlace) {
            val answer = ask(HistoryPlace.Message(place.message))
            // The window of the place, or of a later move, comes by itself.
            if (answer == GoTo.Gone || answer == null) showWithheld()
        }

        /** The move that was to come after it leads nowhere. */
        private fun showWithheld() {
            val window = withheld ?: return
            leftAt = null
            withheld = null
            show(window)
        }

        private fun show(window: HistoryWindow, offset: Int? = null) {
            // The rows of the place it leaves say nothing about the new one.
            if (window.move != state().move) shown = null
            // One more unread: it may have come in above what was read already.
            if (window.unreadNow > state().unread) marked = null
            dispatch(ChatStore.Msg.WindowLoaded(window, offset))
            if (window.entries.isNotEmpty()) greeted = false
            if (state().lost) scope.launch { goTo(HistoryPlace.FirstUnread) }
            findKept()
            followVoices()
            followShown()
        }

        /** Nothing while the list has not said where it stands: what is stored stays. */
        private fun leave() {
            typingChanges.trySend(false)
            drafts.save(chat)
            val going = state().place
            when {
                // On its way to the end, as after a message of your own.
                going != null && going.at == null && stands != null -> places.leave(chat, null)
                else -> stands?.let { places.leave(chat, it.place) }
            }
        }

        override fun executeIntent(intent: ChatStore.Intent) {
            when (intent) {
                is ChatStore.Intent.ChangeText -> changeText(intent.text, intent.edited)
                ChatStore.Intent.Send -> send()
                ChatStore.Intent.Greet -> greet()
                is ChatStore.Intent.ToggleSelection ->
                    if (state().messages.any { it.key == intent.key }) dispatch(ChatStore.Msg.SelectionToggled(state().albumKeys(intent.key)))
                is ChatStore.Intent.Uncover -> dispatch(ChatStore.Msg.Uncovered(state().albumKeys(intent.key)))
                ChatStore.Intent.ClearSelection -> dispatch(ChatStore.Msg.SelectionCleared)
                ChatStore.Intent.OpenSearch -> {
                    dispatch(ChatStore.Msg.SelectionCleared)
                    dispatch(ChatStore.Msg.OriginalShown(null))
                    if (state().search == null) dispatch(ChatStore.Msg.SearchChanged(ChatStore.Search()))
                }
                is ChatStore.Intent.ChangeQuery -> changeQuery(intent.query)
                ChatStore.Intent.SearchOlder -> stepSearch(-1)
                ChatStore.Intent.SearchNewer -> stepSearch(+1)
                ChatStore.Intent.CloseSearch -> closeSearch()
                is ChatStore.Intent.StartReply ->
                    if (state().messages.any { it.key == intent.key && !it.notSent }) {
                        // The composer has room for one of them, and the reply is what was asked for last.
                        dispatch(ChatStore.Msg.EditChanged(null))
                        changeReply(intent.key)
                    }
                ChatStore.Intent.CancelReply -> changeReply(null)
                is ChatStore.Intent.StartEdit -> startEdit(intent.key)
                ChatStore.Intent.CancelEdit -> dispatch(ChatStore.Msg.EditChanged(null))
                ChatStore.Intent.ShowEdited -> showEdited()
                is ChatStore.Intent.ShowOriginal -> showOriginal(intent.reply, intent.original)
                is ChatStore.Intent.Placed -> dispatch(ChatStore.Msg.Placed(intent.move))
                is ChatStore.Intent.Shown -> if (state().place == null) {
                    shown = intent
                    followShown()
                }
                is ChatStore.Intent.Stands -> if (state().place == null) stands = intent
                ChatStore.Intent.GoDown -> goDown()
                is ChatStore.Intent.ToggleReaction -> toggleReaction(intent.key, intent.emoji)
                is ChatStore.Intent.Delete -> delete(intent.keys, intent.forEveryone)
                is ChatStore.Intent.SendAgain -> sendAgain(intent.key)
                ChatStore.Intent.ClearHistory -> {
                    val can = state().can
                    if (can?.canDelete == true && can.canDeleteMessages) clearHistory()
                }
                is ChatStore.Intent.SetMuted ->
                    if (state().can?.canMute == true) scope.launch { saving { chats.setMuted(setOf(chat), intent.on) } }
                is ChatStore.Intent.MessagePrivately -> scope.launch {
                    // Null: the keys cannot be read, the peer is you, or the new chat could not be stored.
                    var private: ChatId? = null
                    silently("private chat") { private = chats.privateChat(intent.peer) }
                    publish(private?.let(ChatStore.Label::OpenChat) ?: ChatStore.Label.NoPrivateChat)
                }
                is ChatStore.Intent.Visible -> {
                    visible = intent.visible
                    if (visible) markSeen() else leave()
                }
                is ChatStore.Intent.SendVoice -> sendVoice(intent.draft)
                is ChatStore.Intent.AcceptFile -> if (!state().blocked) scope.launch { saving { chats.acceptFile(chat, intent.key) } }
                is ChatStore.Intent.CancelFile -> if (!state().blocked) scope.launch { saving { chats.cancelFile(chat, intent.key) } }
                is ChatStore.Intent.AttachmentSent -> {
                    if (state().replyTo == intent.replyTo) changeReply(null)
                    scope.launch { goToEnd() }
                }
                is ChatStore.Intent.ToggleVoice ->
                    if (state().messages.any { it.key == intent.key && it.voice != null }) voicePlayer.toggle(intent.key)
                ChatStore.Intent.StopVoice -> voicePlayer.stop()
                is ChatStore.Intent.Unblock -> scope.launch { if (!blocks.unblock(intent.peer)) publish(ChatStore.Label.NotSaved) }
            }
        }

        override fun dispose() {
            voicePlayer.close()
            super.dispose()
        }

        /** A note that left the list stops; notes played in an earlier visit of the chat show as played. */
        private fun followVoices() {
            val messages = state().messages + state().kept
            voicePlayer.follow(messages.mapTo(HashSet()) { it.key })
            val played = messages.filter { it.voice != null && it.key !in state().played && voices.played(it.key) }
            if (played.isNotEmpty()) dispatch(ChatStore.Msg.Played(played.mapTo(HashSet()) { it.key }))
        }

        /** The note goes even when the chat closes now; the reply clears once it is stored. */
        private fun sendVoice(draft: String) {
            // A chat that takes no voice notes (or whose kind is not loaded yet) never sends one, whatever the screen did.
            if (state().can?.sendsVoice != true) {
                voices.discard(draft)
                publish(ChatStore.Label.VoiceSendRefused)
                return
            }
            val replyTo = state().replyTo
            val sending = voices.send(chat, draft, replyTo, after = opening)
            scope.launch {
                val result = sending.await()
                if (result == SendResult.Committed && state().replyTo == replyTo) changeReply(null)
                if (result == SendResult.Committed) goToEnd() else publish(ChatStore.Label.VoiceSendRefused)
            }
        }

        /** What was picked and is out of the window may be deleted meanwhile, or changed. */
        private fun findKept() {
            keptJob?.cancel()
            val missing = state().missing
            if (missing.isEmpty()) return
            keptJob = scope.launch {
                silently("messages out of the window") {
                    val found = histories.messages(chat, missing)
                    // The one edited now, not when the read began: the edit may have been left or saved meanwhile.
                    val editedIsGone = state().editing?.key.let { key -> key in missing && found.none { it.key == key } }
                    dispatch(ChatStore.Msg.KeptLoaded(missing, found))
                    // Deleted elsewhere than here: what was typed goes with it, so say why.
                    if (editedIsGone) publish(ChatStore.Label.MessageGone)
                    followVoices()
                }
            }
        }

        /** The list or the window changed: read marks, more entries near an edge, and the ways back that are not needed any more. */
        private fun followShown() {
            markSeen()
            val shown = shown ?: return
            val state = state()
            if (state.place != null) return
            val newest = state.lastOfRow(shown.newest)
            val oldest = state.entries.indexOfFirst { it.key == shown.oldest }
            if (state.hasOlder && oldest in 0 until NEAR_EDGE) history.loadOlder()
            if (state.hasNewer && newest > state.entries.lastIndex - NEAR_EDGE) history.loadNewer()
            if (newest < 0) return
            val atEnd = !state.hasNewer && newest == state.entries.lastIndex
            if (atEnd) wentToUnread = false
            if (state.returns.isEmpty()) return
            val above = state.entries.subList(0, newest + 1).mapTo(HashSet()) { it.key }
            val left = if (atEnd) emptyList() else state.returns.filter { it !in above }
            if (left != state.returns) dispatch(ChatStore.Msg.ReturnsChanged(left))
        }

        /**
         * Everything of the peer up to the newest one on the screen is read: a late message can have come in above it. Only while the
         * chat is in front, and never back.
         */
        private fun markSeen() {
            if (!visible || state().place != null) return
            val newest = newestOfPeerShown()
            val before = seen
            if (newest != null && (before == null || newest.at >= before.at)) seen = newest
            val upTo = seen?.key ?: return
            if (upTo != marked) readMarks.trySend(upTo)
        }

        private fun newestOfPeerShown(): ChatEntry? {
            val newest = shown?.newest ?: return null
            val entries = state().entries
            return entries.subList(0, state().lastOfRow(newest) + 1).lastOrNull { it is ChatMessage && !it.mine }
        }

        private fun showOriginal(reply: MessageKey, original: MessageKey) {
            scope.launch {
                when (goTo(HistoryPlace.Message(original))) {
                    GoTo.Shown -> {
                        wentToUnread = false
                        dispatch(ChatStore.Msg.ReturnsChanged(state().returns - reply + reply))
                        dispatch(ChatStore.Msg.OriginalShown(original))
                    }
                    GoTo.Gone -> publish(ChatStore.Label.MessageGone)
                    GoTo.Overtaken, null -> Unit
                }
            }
        }

        private fun goDown() {
            scope.launch {
                while (true) {
                    val back = state().returns.lastOrNull() ?: break
                    dispatch(ChatStore.Msg.ReturnsChanged(state().returns - back))
                    if (goTo(HistoryPlace.Message(back)) != GoTo.Gone) return@launch
                }
                val seenAt = seen?.at
                // The user went up again to read: the first unread message is worth a stop once more.
                val above = newestOfPeerShown()?.let { seenAt != null && it.at < seenAt } == true
                val toUnread = state().unread > 0 && (!wentToUnread || above)
                wentToUnread = toUnread
                goTo(if (toUnread) HistoryPlace.FirstUnread else HistoryPlace.Newest)
            }
        }

        /** Your new message stands there. */
        private suspend fun goToEnd() {
            wentToUnread = false
            if (state().returns.isNotEmpty()) dispatch(ChatStore.Msg.ReturnsChanged(emptyList()))
            goTo(HistoryPlace.Newest)
        }

        /** Null when the phone could not read. A move wins over the place the chat was left at, and may have overtaken it. */
        private suspend fun goTo(place: HistoryPlace): GoTo? {
            movedOn = true
            val answer = ask(place)
            if (answer == GoTo.Gone || answer == null) showWithheld()
            return answer
        }

        private suspend fun ask(place: HistoryPlace): GoTo? {
            var answer: GoTo? = null
            silently("a move in the chat") { answer = history.goTo(place) }
            return answer
        }

        /** Not in this store's scope: closing the chat right after the confirm must not stop it. */
        private fun clearHistory() {
            if (state().entries.isEmpty()) return
            dispatch(ChatStore.Msg.SelectionCleared)
            if (state().replyTo != null) changeReply(null)
            dispatch(ChatStore.Msg.EditChanged(null))
            val clearing = clearer.clear(chat)
            scope.launch { if (!clearing.await()) publish(ChatStore.Label.NotSaved) }
        }

        /** [write], or "Not saved". The list follows the database, so it still shows what is stored. */
        private suspend fun saving(write: suspend () -> Unit) =
            storing(onNotStored = { publish(ChatStore.Label.NotSaved) }) { write() }

        /** [write] that nobody asked for by hand, so nobody is told when it could not be stored; [what] is for the log. */
        private suspend fun silently(what: String, write: suspend () -> Unit) =
            storing(onNotStored = { Log.w(TAG, "$what not stored") }) { write() }

        private fun delete(keys: List<MessageKey>, forEveryone: Boolean) {
            if (keys.isEmpty()) return
            // Blocked while the dialog was open.
            if (forEveryone && state().blocked) return publish(ChatStore.Label.DeleteRefused)
            dispatch(ChatStore.Msg.SelectionCleared)
            if (state().replyTo in keys) changeReply(null)
            if (state().editing?.key in keys) dispatch(ChatStore.Msg.EditChanged(null))
            scope.launch {
                saving {
                    when (chats.deleteMessages(chat, keys, forEveryone)) {
                        // Fewer than asked: the peer deleted some meanwhile, and they are gone as asked.
                        is DeleteMessagesResult.Committed -> Unit
                        DeleteMessagesResult.NotOwn -> publish(ChatStore.Label.DeleteRefused)
                    }
                }
            }
        }

        /**
         * The whole new set goes to the repository; the list shows it once it is committed (the messages flow). A new
         * emoji past the limit is refused, and the chat is told why: a silent tap looks broken.
         */
        private fun toggleReaction(key: MessageKey, emoji: String) {
            val most = state().can?.reactionsPerPerson ?: return
            if (most == 0) return
            val message = state().reacted(key, emoji) ?: return
            val mine = message.reactions.mine
            val next = when {
                emoji in mine -> mine - emoji
                mine.size < most -> mine + emoji
                else -> {
                    publish(ChatStore.Label.ReactionLimitReached)
                    return
                }
            }
            scope.launch {
                saving {
                    when (chats.setReactions(chat, message.key, next)) {
                        // A fast second tap sends the same set; a message the peer just deleted leaves the list.
                        SetReactionsResult.Committed, SetReactionsResult.Unchanged, SetReactionsResult.NoSuchMessage -> Unit
                        SetReactionsResult.Invalid -> publish(ChatStore.Label.ReactionRefused)
                    }
                }
            }
        }

        /** From the last visit, or from before the app was closed; or what was typed since the chat opened, which comes first. */
        private suspend fun restoreDraft() {
            val draft = drafts.load(chat)
            if (draft.isEmpty) return
            dispatch(ChatStore.Msg.TextChanged(draft.text))
            dispatch(ChatStore.Msg.ReplyChanged(draft.replyTo))
            // The message it replies to can be anywhere in the chat.
            findKept()
        }

        /** The draft follows every change, so leaving the chat keeps it. */
        private fun keepDraft() {
            drafts.change(chat, Unsent(state().text, state().replyTo))
        }

        private fun changeReply(to: MessageKey?) {
            dispatch(ChatStore.Msg.ReplyChanged(to))
            keepDraft()
        }

        private fun closeSearch() {
            searchJob?.cancel()
            dispatch(ChatStore.Msg.SearchChanged(null))
        }

        private fun startEdit(key: MessageKey) {
            if (state().can?.canEdit != true) return
            dispatch(ChatStore.Msg.SelectionCleared)
            // Tapped once more: what was typed stays.
            if (state().editing?.key == key) return
            val message = state().message(key) ?: return
            if (state().search != null) closeSearch()
            // The draft is not written any more.
            typingChanges.trySend(false)
            dispatch(ChatStore.Msg.EditChanged(ChatStore.Editing(key, message.text, caption = message.photo != null)))
        }

        private fun showEdited() {
            val key = state().editing?.key ?: return
            scope.launch {
                when (goTo(HistoryPlace.Message(key))) {
                    GoTo.Shown -> {
                        wentToUnread = false
                        dispatch(ChatStore.Msg.OriginalShown(key))
                    }
                    GoTo.Gone -> endEdit(key, ChatStore.Label.MessageGone)
                    GoTo.Overtaken, null -> Unit
                }
            }
        }

        private fun endEdit(key: MessageKey, label: ChatStore.Label? = null) {
            if (state().editing?.key != key) return
            dispatch(ChatStore.Msg.EditChanged(null))
            label?.let(::publish)
        }

        /** Tells the answer of the newest save from an older one. */
        private var lastSave = 0

        /** The mode ends when the text is stored. When it is not, what was typed stays there to be copied or tried again. */
        private fun saveEdit() {
            val state = state()
            val edit = state.editing ?: return
            if (!state.canSaveEdit) return
            val text = state.normalizedEdit(edit) ?: return
            if (text == state.message(edit.key)?.text?.let { state.normalizedEdit(edit, it) }) return endEdit(edit.key)
            dispatch(ChatStore.Msg.EditChanged(edit.copy(saving = true)))
            val save = ++lastSave
            val storing = editor.edit(chat, edit.key, text)
            scope.launch {
                val result = storing.await()
                if (result == EditResult.Gone) return@launch endEdit(edit.key, ChatStore.Label.MessageGone)
                // Null when this edit was left meanwhile. The same message may be edited again, and stored again.
                val now = state().editing?.takeIf { it.key == edit.key && it.saving && save == lastSave }
                if (now != null) {
                    // Typed on meanwhile: that is not stored yet.
                    if (result == EditResult.Done && now.text == edit.text) return@launch endEdit(edit.key)
                    dispatch(ChatStore.Msg.EditChanged(now.copy(saving = false)))
                }
                // Also when it was left: the user believes the text is stored.
                when (result) {
                    EditResult.NotAllowed -> publish(ChatStore.Label.EditRefused)
                    EditResult.Invalid, null -> publish(ChatStore.Label.NotSaved)
                    EditResult.Done, EditResult.Gone -> Unit
                }
            }
        }

        private fun changeText(text: String, edited: MessageKey?) {
            if (edited != state().editing?.key) return
            state().editing?.let { return dispatch(ChatStore.Msg.EditChanged(it.copy(text = text))) }
            dispatch(ChatStore.Msg.TextChanged(text))
            keepDraft()
            // Every change: messaging sends a start at most every 10 s, and a stop only after a start.
            if (state().can?.showsTyping == true) typingChanges.trySend(text.isNotBlank())
        }

        /** Every text of the chat is read for a query, so it waits for a pause in the typing. */
        private fun changeQuery(query: String) {
            val search = state().search ?: return
            searchJob?.cancel()
            if (query.isBlank()) {
                dispatch(ChatStore.Msg.SearchChanged(ChatStore.Search(query)))
                return
            }
            dispatch(ChatStore.Msg.SearchChanged(search.copy(query = query, finding = true)))
            searchJob = scope.launch {
                delay(SEARCH_PAUSE_MS)
                silently("search") { histories.search(chat, query).collect(::found) }
            }
        }

        /** Telegram: the newest match is shown first. The current one stays while it matches, whatever comes. */
        private suspend fun found(matches: List<MessageKey>) {
            val search = state().search ?: return
            val current = search.current?.takeIf { !search.finding && it in matches } ?: matches.lastOrNull()
            dispatch(ChatStore.Msg.SearchChanged(search.copy(matches = matches, current = current, finding = false)))
            if (current != null && (search.finding || current != search.current)) goToMatch(current)
        }

        private suspend fun goToMatch(key: MessageKey) {
            wentToUnread = false
            if (state().returns.isNotEmpty()) dispatch(ChatStore.Msg.ReturnsChanged(emptyList()))
            goTo(HistoryPlace.Message(key))
        }

        /** [step] -1 goes to the older match, +1 to the newer one; nothing past either end. */
        private fun stepSearch(step: Int) {
            val search = state().search ?: return
            val index = search.matches.indexOf(search.current)
            if (index < 0) return
            val next = search.matches.getOrNull(index + step) ?: return
            dispatch(ChatStore.Msg.SearchChanged(search.copy(current = next)))
            scope.launch { goToMatch(next) }
        }

        private fun send() {
            val state = state()
            if (state.editing != null) return saveEdit()
            if (!state.canSend) return
            follow(sender.send(chat, state.text, state.replyTo, after = opening))
        }

        /** [ChatSender] holds one send per chat, so a tap while a text goes does nothing either. */
        private fun greet() {
            val state = state()
            if (!state.canGreet || state.committing || greeted) return
            follow(sender.send(chat, Greeting, replyTo = null, after = opening, greeting = true))
        }

        /** The composer waits for [sending], also for one that was started before this chat was closed and opened again. */
        private fun follow(sending: ChatSender.Sending) {
            dispatch(ChatStore.Msg.Committing(true))
            if (sending.greeting) greeted = true
            scope.launch {
                val result = sending.result.await()
                // The composer clears only after the commit, and only if nobody typed meanwhile.
                if (result.isStored && !sending.greeting) {
                    if (state().text == sending.text) dispatch(ChatStore.Msg.TextChanged(""))
                    if (state().replyTo == sending.replyTo) dispatch(ChatStore.Msg.ReplyChanged(null))
                }
                if (!result.isStored) greeted = false
                dispatch(ChatStore.Msg.Committing(false))
                when (result) {
                    SendResult.Committed, SendResult.OutOfArea -> goToEnd()
                    SendResult.Invalid, SendResult.NoSuchChat, SendResult.NotAllowed, null ->
                        publish(if (sending.greeting) ChatStore.Label.GreetingRefused else ChatStore.Label.SendRefused)
                }
            }
        }

        /** Messages on their way again: a second tap waits for the first. */
        private val sendingAgain = mutableSetOf<MessageKey>()

        private fun sendAgain(key: MessageKey) {
            if (state().blocked) return
            val message = state().messages.firstOrNull { it.key == key } ?: return
            when {
                message.notSent -> sendAgainNow(key)
                message.canGoAgain -> queueAgain(key)
            }
        }

        /** Back to the Outbox with a new time limit; it stays in its place in the chat. */
        private fun queueAgain(key: MessageKey) {
            if (!sendingAgain.add(key)) return
            scope.launch {
                try {
                    opening.join()
                    storing(onNotStored = { publish(ChatStore.Label.NotQueuedAgain) }) {
                        when (outbox.sendAgain(chat, key)) {
                            // Not there: delivered meanwhile or deleted, and the list shows it.
                            SendAgainResult.Queued, SendAgainResult.NotInOutbox -> Unit
                            SendAgainResult.TooOld -> publish(ChatStore.Label.TooOldToSendAgain)
                        }
                    }
                } finally {
                    sendingAgain -= key
                }
            }
        }

        /** In the Live area it goes at once or not at all. */
        private fun sendAgainNow(key: MessageKey) {
            if (!sendingAgain.add(key)) return
            scope.launch {
                try {
                    storing(onNotStored = { publish(ChatStore.Label.NotQueuedAgain) }) {
                        when (chats.sendAgain(chat, key)) {
                            // It moved to the end of the chat.
                            SendResult.Committed -> goToEnd()
                            SendResult.OutOfArea -> publish(ChatStore.Label.StillNobodyNear)
                            // It is not waiting any more: sent by a tap before the list followed, or gone with the history.
                            SendResult.NotAllowed, SendResult.Invalid, SendResult.NoSuchChat -> Unit
                        }
                    }
                } finally {
                    sendingAgain -= key
                }
            }
        }
    }

    private object ReducerImpl : Reducer<ChatStore.State, ChatStore.Msg> {
        override fun ChatStore.State.reduce(msg: ChatStore.Msg): ChatStore.State =
            when (msg) {
                is ChatStore.Msg.HeaderLoaded -> copy(header = msg.header)
                is ChatStore.Msg.WindowLoaded -> with(msg.window, msg.offset)
                is ChatStore.Msg.KeptLoaded -> withKept(msg.asked, msg.found)
                is ChatStore.Msg.Placed -> if (place?.move == msg.move && !lost) copy(place = null) else this
                is ChatStore.Msg.ReturnsChanged -> copy(returns = msg.keys)
                is ChatStore.Msg.TextChanged -> copy(text = msg.text)
                is ChatStore.Msg.Committing -> copy(committing = msg.on)
                is ChatStore.Msg.SelectionToggled ->
                    copy(selection = if (msg.keys.any { it in selection }) selection - msg.keys else selection + msg.keys)
                ChatStore.Msg.SelectionCleared -> copy(selection = emptySet())
                is ChatStore.Msg.SearchChanged -> copy(search = msg.search)
                is ChatStore.Msg.ReplyChanged -> copy(replyTo = msg.key)
                is ChatStore.Msg.EditChanged -> copy(editing = msg.editing)
                is ChatStore.Msg.OriginalShown -> copy(original = msg.key, originalShown = originalShown + 1)
                is ChatStore.Msg.PlaybackChanged -> copy(playback = msg.playback)
                is ChatStore.Msg.Played -> copy(played = played + msg.keys)
                is ChatStore.Msg.Uncovered -> copy(uncovered = uncovered + msg.keys)
            }
    }

    private companion object {
        const val TAG = "Chat"

        /** So close to an edge of the window, more of the chat is read. */
        const val NEAR_EDGE = 20
        const val SEARCH_PAUSE_MS = 250L
    }
}

package com.yet1other.bit.notifications

import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.create
import com.arkivanov.essenty.lifecycle.pause
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.lifecycle.start
import com.arkivanov.essenty.lifecycle.stop
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.LastMessage
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val SAM = ChatId(1)
private val ALEX = ChatId(2)
private val AT = Instant.fromEpochSeconds(1_000)

@OptIn(ExperimentalCoroutinesApi::class)
class MessageNotifierTest {
    private val inputs = MutableStateFlow(
        MessageNotifier.Inputs(chats = emptyList(), messagesOn = true, textOnLockScreen = false, inFront = false, locked = false),
    )
    private val wipe = MutableStateFlow<WipeState>(WipeState.Idle)
    private val presenter = FakePresenter()
    private var label = CompletableDeferred("New message")

    private lateinit var notifier: MessageNotifier
    private val texts = object : NotificationTexts {
        override suspend fun newMessage() = label.await()
        override suspend fun voiceMessage(length: String) = "Voice message, $length"
        override suspend fun needsUpdate() = "Update bitMessages to open this"
        override suspend fun photoMessage(caption: String) = "Photo:$caption"
        override suspend fun fileMessage(name: String, caption: String) = "$name:$caption"
        override suspend fun actions() = ActionLabels("Reply", "Message", "Send", "Mark as read")
        override suspend fun notSent(kept: Boolean) = if (kept) "Not sent, kept" else "Not sent"
    }

    private fun TestScope.start(vararg chats: ChatSummary) {
        inputs.update { it.copy(chats = chats.toList()) }
        notifier = MessageNotifier(
            inputs = inputs,
            wipe = wipe,
            presenter = presenter,
            texts = texts,
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job()),
        )
        notifier.start()
    }

    private fun chat(
        id: ChatId = SAM,
        unread: Int = 0,
        text: String = "hello",
        mine: Boolean = false,
        muted: Boolean = false,
        voice: Duration? = null,
        needsUpdate: Boolean = false,
        photo: Boolean = false,
        file: String? = null,
        peer: Peer? = null,
        key: String = text,
    ) = ChatSummary(
        id = id,
        peerCode = "3F2A",
        nearby = true,
        lastMessage = LastMessage(key = MessageKey(key), text = text, mine = mine, status = null, at = AT, voice = voice, needsUpdate = needsUpdate, photo = photo, file = file),
        lastActivity = AT,
        muted = muted,
        unread = unread,
        peer = peer,
    )

    private fun peer(nickname: String?, blocked: Boolean = false) = Peer(
        id = PeerId(0x3F2A_0000_0000_0001),
        nickname = nickname,
        avatar = Avatar.Shape(index = 0, color = 0),
        verified = false,
        favorite = false,
        blocked = blocked,
        lastSeen = null,
        known = false,
    )

    private fun inFront(value: Boolean) = inputs.update { it.copy(inFront = value) }

    private fun chats(vararg chats: ChatSummary) = inputs.update { it.copy(chats = chats.toList()) }

    @Test
    fun aNewMessageAlerts() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "one"))

        val shown = presenter.log.single()
        assertEquals(SAM, shown.chat)
        assertEquals("3F2A", shown.name)
        assertEquals("one", shown.text)
        assertEquals("New message", shown.label)
        assertEquals(1, shown.unread)
        assertEquals(true, shown.alert)
    }

    @Test
    fun itIsNamedAsInTheChatListByNicknameAndCodeOrTheCodeAlone() = runTest {
        start(chat())

        chats(chat(unread = 1, peer = peer("Alex")))
        chats(chat(unread = 2, peer = peer(null)))
        chats(chat(unread = 3, peer = null))

        assertEquals(listOf("\u2068Alex\u2069 #3F2A", "3F2A", "3F2A"), presenter.log.map { it.name })
    }

    /** A nickname that comes with a later announce reaches the notification that is there, and makes no sound. */
    @Test
    fun aNewNicknameRenamesTheNotificationSilently() = runTest {
        start(chat(peer = peer(null)))
        chats(chat(unread = 1, peer = peer(null)))

        chats(chat(unread = 1, peer = peer("Alex")))

        assertEquals(listOf("3F2A" to true, "\u2068Alex\u2069 #3F2A" to false), presenter.log.map { it.name to it.alert })
    }

    @Test
    fun theNameStaysWhileTheTextIsHidden() = runTest {
        start(chat())
        inputs.update { it.copy(locked = true) }

        chats(chat(unread = 1, text = "secret", peer = peer("Alex")))

        assertEquals("\u2068Alex\u2069 #3F2A" to null, presenter.log.single().let { it.name to it.text })
    }

    @Test
    fun theNextMessageOfTheChatReplacesItAndAlertsAgain() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "one"))
        chats(chat(unread = 2, text = "two"))

        assertEquals(listOf("one" to true, "two" to true), presenter.log.map { it.text to it.alert })
        assertEquals(setOf(SAM), presenter.onPhone.keys)
    }

    @Test
    fun aChatThatDidNotExistAlertsWithItsFirstMessage() = runTest {
        start()

        chats(chat(ALEX, unread = 1))

        assertEquals(ALEX, presenter.log.single().chat)
    }

    @Test
    fun whatWasUnreadWhenTheAppStartedIsSilent() = runTest {
        start(chat(unread = 3))
        assertEquals(emptyList(), presenter.log)

        chats(chat(unread = 3), chat(ALEX, unread = 1))
        assertEquals(listOf(ALEX), presenter.log.map { it.chat }, "another chat says nothing about this one")
    }

    @Test
    fun inFrontNothingIsShownAndLeavingAnnouncesNothing() = runTest {
        start(chat())
        inFront(true)

        chats(chat(unread = 1), chat(ALEX, unread = 1))
        inFront(false)

        assertEquals(emptyList(), presenter.log)
    }

    @Test
    fun theNextMessageAfterLeavingAlertsWithEverythingUnread() = runTest {
        start(chat())
        inFront(true)
        chats(chat(unread = 2, text = "two"))
        inFront(false)

        chats(chat(unread = 3, text = "three"))

        assertEquals(Triple("three", 3, true), presenter.log.single().let { Triple(it.text, it.unread, it.alert) })
    }

    @Test
    fun oneThatIsThereStaysWhenTheAppOpensAndLeavesAgain() = runTest {
        start(chat())
        chats(chat(unread = 1))

        inFront(true)
        inFront(false)

        assertEquals(setOf(SAM), presenter.onPhone.keys)
        assertEquals(1, presenter.log.size, "nothing is drawn again")
    }

    @Test
    fun oneThatIsThereIsCorrectedSilentlyByAMessageInFront() = runTest {
        start(chat(), chat(ALEX))
        chats(chat(unread = 1, text = "one"), chat(ALEX))
        inFront(true)

        chats(chat(unread = 2, text = "two"), chat(ALEX, unread = 1))

        assertEquals(setOf(SAM), presenter.onPhone.keys, "the other chat gets none")
        assertEquals(Triple("two", 2, false), presenter.log.last().let { Triple(it.text, it.unread, it.alert) })
    }

    @Test
    fun inFrontItGoesAwayWhenItsChatIsRead() = runTest {
        start(chat())
        chats(chat(unread = 1))
        inFront(true)

        chats(chat())

        assertEquals(emptySet(), presenter.onPhone.keys)
    }

    /** The app leaves while the label is still being read for a message that came in front. */
    @Test
    fun aMessageJustBeforeTheAppLeavesIsNotAnnounced() = runTest {
        start(chat())
        inFront(true)
        label = CompletableDeferred()
        chats(chat(unread = 1))

        inFront(false)
        label.complete("New message")
        assertEquals(emptyList(), presenter.log)

        chats(chat(unread = 2))
        assertEquals(listOf(2 to true), presenter.log.map { it.unread to it.alert })
    }

    @Test
    fun aMessageJustAfterTheAppLeftAlerts() = runTest {
        start(chat())
        inFront(true)
        label = CompletableDeferred()

        inFront(false)
        chats(chat(unread = 1))
        label.complete("New message")

        assertEquals(listOf(true), presenter.log.map { it.alert })
    }

    /** It came just before the app was opened, and was not drawn yet. */
    @Test
    fun aMessageOnItsWayWhenTheAppOpensIsNotAnnouncedNorLater() = runTest {
        start(chat())
        label = CompletableDeferred()
        chats(chat(unread = 1))

        inFront(true)
        label.complete("New message")
        inFront(false)

        assertEquals(emptyList(), presenter.log)
    }

    /** Pulling Notification Center down pauses the app, and it stays in front; the lifecycle outlives the graph. */
    @Test
    fun theAppIsInFrontFromStartToStopOfItsLifecycle() {
        val lifecycle = LifecycleRegistry()
        val inFront = lifecycle.inFront()
        lifecycle.create()
        assertEquals(false, inFront.value)

        lifecycle.resume()
        assertEquals(true, inFront.value)
        lifecycle.pause()
        assertEquals(true, inFront.value, "paused")

        lifecycle.stop()
        assertEquals(false, inFront.value)
        lifecycle.start()
        assertEquals(true, inFront.value)
        assertEquals(true, lifecycle.inFront().value, "asked for in a running app")
    }

    @Test
    fun aMutedChatIsSilentAndUnmutingDoesNotAnnounceOldMessages() = runTest {
        start(chat(muted = true))

        chats(chat(unread = 1, muted = true))
        chats(chat(unread = 1))
        assertEquals(emptyList(), presenter.log)

        chats(chat(unread = 2))
        assertEquals(1, presenter.log.size)
    }

    @Test
    fun switchedOffNothingIsShownAndSwitchingOnDoesNotAnnounceOldMessages() = runTest {
        start(chat())
        inputs.update { it.copy(messagesOn = false) }

        chats(chat(unread = 1))
        inputs.update { it.copy(messagesOn = true) }

        assertEquals(emptyList(), presenter.log)
    }

    @Test
    fun itGoesAwayWhenTheChatIsReadMutedDeletedOrMessagesAreSwitchedOff() = runTest {
        val reasons = mapOf<String, (MessageNotifier.Inputs) -> MessageNotifier.Inputs>(
            "read" to { it.copy(chats = listOf(chat())) },
            "muted" to { it.copy(chats = listOf(chat(unread = 1, muted = true))) },
            "deleted" to { it.copy(chats = emptyList()) },
            "switched off" to { it.copy(messagesOn = false) },
        )
        val clean = inputs.value.copy(chats = listOf(chat()))
        start(chat())

        for ((reason, change) in reasons) {
            inputs.value = clean
            chats(chat(unread = 1))
            assertEquals(setOf(SAM), presenter.onPhone.keys, reason)

            inputs.update(change)
            assertEquals(emptySet(), presenter.onPhone.keys, reason)
        }
    }

    @Test
    fun oneLeftByAnEarlierProcessGoesAwayWhenItsChatIsReadAlready() = runTest {
        presenter.onPhone[SAM] = null
        presenter.onPhone[ALEX] = null

        start(chat(), chat(ALEX, unread = 1))

        assertEquals(setOf(ALEX), presenter.onPhone.keys)
        assertEquals(listOf(false), presenter.log.map { it.alert }, "the other one is brought up to date silently")
    }

    @Test
    fun aMessageDeletedByItsAuthorLeavesTheNotificationSilently() = runTest {
        start(chat())
        chats(chat(unread = 2, text = "secret"))

        chats(chat(unread = 1, text = "before it"))

        assertEquals("before it" to false, presenter.log.last().let { it.text to it.alert })
    }

    @Test
    fun oneTheUserSwipedAwayStaysAwayUntilTheNextMessage() = runTest {
        start(chat())
        chats(chat(unread = 1))
        presenter.onPhone.clear()

        inputs.update { it.copy(locked = true) }
        assertEquals(1, presenter.log.size)

        chats(chat(unread = 2))
        assertEquals(2, presenter.log.size)
    }

    @Test
    fun theTextIsInNoNotificationOfALockedPhone() = runTest {
        start(chat())
        chats(chat(unread = 1, text = "secret"))

        inputs.update { it.copy(locked = true) }
        assertEquals(null to false, presenter.log.last().let { it.text to it.alert })

        chats(chat(unread = 2, text = "secret too"))
        assertEquals(null to true, presenter.log.last().let { it.text to it.alert })

        inputs.update { it.copy(locked = false) }
        assertEquals("secret too" to false, presenter.log.last().let { it.text to it.alert })
    }

    @Test
    fun theActionsAnswerTheMessageThatIsShown() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "one"))
        chats(chat(unread = 2, text = "two"))

        assertEquals(listOf<MessageKey?>(MessageKey("one"), MessageKey("two")), presenter.log.map { it.answers })
    }

    @Test
    fun aLockedPhoneThatHidesTheTextOffersNoActionsUntilItIsUnlocked() = runTest {
        start(chat())
        inputs.update { it.copy(locked = true) }

        chats(chat(unread = 1, text = "one"))
        assertNull(presenter.log.last().answers)

        inputs.update { it.copy(locked = false) }
        assertEquals(MessageKey("one") to false, presenter.log.last().let { it.answers to it.alert })

        inputs.update { it.copy(locked = true, textOnLockScreen = true) }
        assertEquals(MessageKey("one"), presenter.log.last().answers, "the text shows, so it can be answered")
    }

    @Test
    fun aBlockTakesTheNotificationAwayAndAnUnblockDoesNotBringItBack() = runTest {
        start(chat())
        chats(chat(unread = 1, peer = peer("Alex")))
        assertEquals(setOf(SAM), presenter.onPhone.keys)

        chats(chat(unread = 1, peer = peer("Alex", blocked = true)))
        assertEquals(emptySet(), presenter.onPhone.keys)

        chats(chat(unread = 1, peer = peer("Alex")))
        assertEquals(1, presenter.log.size)
    }

    @Test
    fun whatShowsNoMessageOfThePeerOffersNoActions() = runTest {
        start(chat(), chat(ALEX))
        val none = listOf(
            "your own" to chat(unread = 1, text = "mine", mine = true),
            "cannot be opened" to chat(unread = 2, text = "", needsUpdate = true),
        )
        for ((why, chat) in none) {
            chats(chat)
            assertNull(presenter.log.last().answers, why)
        }

        presenter.showsText = false
        chats(chat(unread = 4, text = "one"))
        assertNull(presenter.log.last().answers, "Show Previews: Never")
    }

    /** iOS took the notification away with the action, so it is drawn though it is not on the phone. */
    @Test
    fun aReplyThatWasNotSentIsSaidOnceAloudAndStaysUntilTheChatIsRead() = runTest {
        start(chat())
        chats(chat(unread = 1, text = "one"))
        presenter.onPhone.clear()

        notifier.notSent(SAM, kept = true)
        assertEquals(Triple("one", "Not sent, kept", true), presenter.log.last().let { Triple(it.text, it.notSent, it.alert) })

        inputs.update { it.copy(locked = true) }
        assertEquals("Not sent, kept" to false, presenter.log.last().let { it.notSent to it.alert })

        chats(chat())
        assertEquals(emptySet(), presenter.onPhone.keys)
        chats(chat(unread = 1, text = "two"))
        assertNull(presenter.log.last().notSent)
    }

    @Test
    fun notSentSoundsOnceAndNotWhileTheAppIsInFront() = runTest {
        start(chat())
        chats(chat(unread = 1, text = "one"))
        notifier.notSent(SAM, kept = true)

        notifier.drawAgain(SAM)
        assertEquals("Not sent, kept" to false, presenter.log.last().let { it.notSent to it.alert }, "a Mark as read that was refused")

        inFront(true)
        notifier.notSent(SAM, kept = false)
        assertEquals("Not sent" to false, presenter.log.last().let { it.notSent to it.alert }, "in front")
        inFront(false)
        notifier.drawAgain(SAM)
        assertEquals(false, presenter.log.last().alert, "nor later")
    }

    @Test
    fun aReplyThatGoesTakesNotSentAway() = runTest {
        start(chat())
        chats(chat(unread = 1, text = "one"))
        notifier.notSent(SAM, kept = false)

        notifier.sent(SAM)
        chats(chat(unread = 2, text = "two"))

        assertNull(presenter.log.last().notSent)
    }

    /** The system gets its answer after it, and may suspend the app then. */
    @Test
    fun anActionWaitsUntilTheSystemHasTheNotificationButNotForLong() = runTest {
        start(chat(), chat(ALEX))
        chats(chat(unread = 1, text = "one"), chat(ALEX))
        presenter.quick = false
        label = CompletableDeferred()

        val drawn = launch { notifier.notSent(SAM, kept = true) }
        runCurrent()
        assertEquals(1, presenter.log.size, "the texts are not read yet")
        label.complete("New message")
        runCurrent()
        assertEquals("Not sent, kept", presenter.log.last().notSent)
        assertFalse(drawn.isCompleted)
        presenter.takes()
        runCurrent()
        assertTrue(drawn.isCompleted)

        // One the system never takes, and a chat without a notification.
        notifier.drawAgain(SAM)
        assertEquals(3.seconds, testScheduler.currentTime.milliseconds)
        notifier.drawAgain(ALEX)
        assertEquals(3.seconds, testScheduler.currentTime.milliseconds)
    }

    @Test
    fun noActionWaitsForADrawingOnceTheErasingHasStarted() = runTest {
        start(chat())
        chats(chat(unread = 1))
        wipe.value = WipeState.Erasing(WipeStep.Marker)

        notifier.drawAgain(SAM)

        assertEquals(1, presenter.log.size)
        assertEquals(0, testScheduler.currentTime)
        assertTrue(presenter.stopped)
    }

    /** Android shows a spinner until the notification is there again. */
    @Test
    fun oneIsDrawnAgainSilentlyThoughNothingChanged() = runTest {
        start(chat(), chat(ALEX))
        chats(chat(unread = 1, text = "one"), chat(ALEX))

        notifier.drawAgain(SAM)
        assertEquals(listOf("one" to true, "one" to false), presenter.log.map { it.text to it.alert })

        notifier.drawAgain(ALEX)
        assertEquals(2, presenter.log.size, "a chat that is read has none")
    }

    @Test
    fun aVoiceNoteReadsAsInTheChatList() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "", voice = 11_200.milliseconds))
        chats(chat(unread = 2, text = "", voice = 300.milliseconds))

        assertEquals(listOf("Voice message, 0:12", "Voice message, 0:01"), presenter.log.map { it.text })
    }

    @Test
    fun contentThisBuildCannotOpenAsksForAnUpdateAndIsHiddenWhenLocked() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "", needsUpdate = true))
        inputs.update { it.copy(locked = true) }

        assertEquals(listOf("Update bitMessages to open this", null), presenter.log.map { it.text })
    }

    @Test
    fun aPhotoIsNamedWithItsCaptionAndHiddenWhenLocked() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "", photo = true))
        chats(chat(unread = 2, text = "Water point", photo = true))
        inputs.update { it.copy(locked = true) }

        assertEquals(listOf("Photo:", "Photo:Water point", null), presenter.log.map { it.text })
    }

    @Test
    fun aFileIsItsNameAndCaptionAndHiddenWhenLocked() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "", file = "trail-map.pdf"))
        chats(chat(unread = 2, text = "Water point", file = "trail-map.pdf"))
        inputs.update { it.copy(locked = true) }

        assertEquals(listOf("trail-map.pdf:", "trail-map.pdf:Water point", null), presenter.log.map { it.text })
    }

    @Test
    fun aVoiceNoteIsInNoNotificationOfALockedPhoneEither() = runTest {
        start(chat())
        inputs.update { it.copy(locked = true) }

        chats(chat(unread = 1, text = "", voice = 12.seconds))

        assertNull(presenter.log.single().text)
    }

    @Test
    fun aTextAfterAVoiceNoteShowsTheText() = runTest {
        start(chat())

        chats(chat(unread = 1, text = "", voice = 12.seconds))
        chats(chat(unread = 2, text = "and this"))

        assertEquals(listOf("Voice message, 0:12", "and this"), presenter.log.map { it.text })
    }

    @Test
    fun theUserMayLetTheTextShowWhileLocked() = runTest {
        start(chat())
        inputs.update { it.copy(locked = true, textOnLockScreen = true) }

        chats(chat(unread = 1, text = "hello"))

        assertEquals("hello" to true, presenter.log.single().let { it.text to it.textOnLockScreen })
    }

    @Test
    fun yourOwnLastMessageIsNotShownAsTheirs() = runTest {
        start(chat())
        chats(chat(unread = 1))

        chats(chat(unread = 1, text = "mine", mine = true))

        assertNull(presenter.log.last().text)
    }

    @Test
    fun aChangeOfTheListThatChangesNoNotificationDrawsNothing() = runTest {
        start(chat())
        chats(chat(unread = 1))

        chats(chat(unread = 1).copy(nearby = false))

        assertEquals(1, presenter.log.size)
    }

    @Test
    fun nothingAppearsOnceTheErasingHasStarted() = runTest {
        start(chat())
        label = CompletableDeferred()
        chats(chat(unread = 1))

        wipe.value = WipeState.Erasing(WipeStep.Marker)
        label.complete("New message")
        wipe.value = WipeState.Done
        wipe.value = WipeState.Idle
        chats(chat(unread = 2))

        assertEquals(emptyList(), presenter.log)
    }

    @Test
    fun aReleasedHoldChangesNothingAndAFailedWipeStaysSilent() = runTest {
        start(chat())
        wipe.value = WipeState.Holding(0.5f)
        wipe.value = WipeState.Idle
        chats(chat(unread = 1))
        assertEquals(1, presenter.log.size)

        wipe.value = WipeState.Failed(WipeStep.Database)
        chats(chat(unread = 2))
        assertEquals(1, presenter.log.size)
    }

    /** Nothing is erased while the countdown from the title runs, and it can still be cancelled. */
    @Test
    fun aMessageDuringTheCountdownAlerts() = runTest {
        start(chat())
        wipe.value = WipeState.CountingDown(secondsLeft = 3)
        chats(chat(unread = 1))
        assertEquals(1, presenter.log.size)
    }

    @Test
    fun theNewGraphAfterAWipeNotifies() = runTest {
        wipe.value = WipeState.Done
        start()
        wipe.value = WipeState.Idle

        chats(chat(unread = 1))

        assertEquals(1, presenter.log.size)
    }

    @Test
    fun theNewGraphAfterAWipeIsSilentInFrontFromItsFirstLook() = runTest {
        inFront(true)
        wipe.value = WipeState.Done
        start()

        chats(chat(unread = 1))
        inFront(false)
        assertEquals(emptyList(), presenter.log)

        chats(chat(unread = 2))
        assertEquals(1, presenter.log.size)
    }
}

private class FakePresenter : MessageNotificationPresenter {
    /** Null: left there by an earlier process. */
    val onPhone = LinkedHashMap<ChatId, MessageNotification?>()
    val log = ArrayList<MessageNotification>()
    var showsText = true

    /** False: the system takes its time, and [takes] says when it has it. */
    var quick = true
    var takes: () -> Unit = {}

    override fun show(notification: MessageNotification, done: () -> Unit) {
        onPhone[notification.chat] = notification
        log += notification
        if (quick) done() else takes = done
    }

    override fun clear(chat: ChatId) {
        onPhone.remove(chat)
    }

    var stopped = false

    override fun stop() {
        stopped = true
    }

    override suspend fun shown(): Set<ChatId> = onPhone.keys.toSet()

    override suspend fun showsText(): Boolean = showsText
}

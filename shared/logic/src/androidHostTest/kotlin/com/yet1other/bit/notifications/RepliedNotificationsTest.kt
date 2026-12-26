package com.yet1other.bit.notifications

import com.yet1other.bit.domain.chat.ChatId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

private val SAM = ChatId(1)

@OptIn(ExperimentalCoroutinesApi::class)
class RepliedNotificationsTest {
    /** The notification of [SAM], as Android 15 treats it: one with the flag is not cancelled, and a new post takes the flag away. */
    private var text: String? = "secret"
    private var flagged = false
    private val log = mutableListOf<String>()

    private fun cancel() {
        if (!flagged) text = null
    }

    private val shade = object : RepliedNotifications.Shade {
        override fun kept(chat: ChatId) = text?.let { flagged }

        override fun postAnswered(chat: ChatId) {
            log += "post $text"
            flagged = false
        }

        override fun cancel(chat: ChatId) {
            log += "cancel"
            this@RepliedNotificationsTest.cancel()
        }
    }

    private fun TestScope.replied() = RepliedNotifications(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job()), shade)

    @Test
    fun oneThatWasRepliedToIsPostedOnceMoreAndGoes() = runTest {
        flagged = true
        replied().clear(SAM)
        advanceUntilIdle()

        assertEquals(null, text)
        assertEquals(listOf("cancel", "post secret", "cancel"), log)
    }

    @Test
    fun aNewMessageIsNotTakenAway() = runTest {
        flagged = true
        val replied = replied()
        replied.clear(SAM)

        replied.shown(SAM)
        text = "new"
        advanceUntilIdle()

        assertEquals("new", text)
        assertEquals(listOf("cancel"), log)
    }

    @Test
    fun theOldTextIsNotPostedOnceTheErasingHasStarted() = runTest {
        flagged = true
        val replied = replied()
        replied.clear(SAM)
        advanceTimeBy(200.milliseconds)

        replied.stop()
        replied.clear(SAM)
        advanceUntilIdle()

        assertEquals(listOf("cancel", "cancel"), log)
    }

    private suspend fun wipe() = clearForWipe(
        cancelAll = ::cancel,
        left = { listOfNotNull(text) },
        kept = { flagged },
        empty = {
            text = ""
            flagged = false
            log += "empty"
        },
    )

    @Test
    fun theWipeEmptiesOneThatWasRepliedToAndTakesItAway() = runTest {
        flagged = true
        wipe()

        assertEquals(null, text)
        assertEquals(listOf("empty"), log)
    }

    @Test
    fun theWipeWaitsForNothingWhenNothingIsLeft() = runTest {
        wipe()

        assertEquals(null, text)
        assertEquals(emptyList(), log)
        assertEquals(0, testScheduler.currentTime)
    }

    /** A system that keeps it all the same has nothing to show. */
    @Test
    fun theWipeEndsThoughTheSystemKeepsIt() = runTest {
        flagged = true
        var texts = listOf("secret")
        clearForWipe(cancelAll = {}, left = { texts }, kept = { true }, empty = { texts = listOf("") })

        assertEquals(listOf(""), texts)
        assertEquals(1_500, testScheduler.currentTime)
    }
}

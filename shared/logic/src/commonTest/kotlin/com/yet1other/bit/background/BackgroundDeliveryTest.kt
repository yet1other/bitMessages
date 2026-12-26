package com.yet1other.bit.background

import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.lifecycle.start
import com.arkivanov.essenty.lifecycle.stop
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** iOS ends an app that keeps a background task past its time, and a task ended twice is another one's by then. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundDeliveryTest {

    /** Fails on a second end of one loan, and on a second loan while one is open. */
    private class FakeTime : BackgroundTime {
        var borrowed = 0
        var open: (() -> Unit)? = null
        var lends = true
        var expiresAtOnce = false

        override fun borrow(onExpired: () -> Unit): BackgroundTime.Loan? {
            check(open == null) { "a loan is open already" }
            borrowed++
            if (!lends) return null
            if (expiresAtOnce) onExpired()
            open = onExpired
            var ended = false
            return BackgroundTime.Loan {
                check(!ended) { "ended twice" }
                ended = true
                open = null
            }
        }

        fun expire() = checkNotNull(open) { "nothing to expire" }()
    }

    private val lifecycle = LifecycleRegistry()
    private val delivering = MutableStateFlow(false)
    private val wipe = MutableStateFlow<WipeState>(WipeState.Idle)
    private val time = FakeTime()

    private fun TestScope.onScreen() {
        lifecycle.resume()
        BackgroundDelivery(
            lifecycle, delivering, wipe, time, CoroutineScope(StandardTestDispatcher(testScheduler) + Job()),
        ).start()
        runCurrent()
    }

    private fun TestScope.deliver(now: Boolean) {
        delivering.value = now
        runCurrent()
    }

    private fun assertLoans(borrowed: Int, open: Boolean) {
        assertEquals(borrowed, time.borrowed, "times borrowed")
        assertEquals(open, time.open != null, "a loan is open")
    }

    @Test
    fun onScreenNothingIsBorrowed() = runTest {
        onScreen()

        deliver(true)

        assertLoans(borrowed = 0, open = false)
    }

    @Test
    fun withNothingOnItsWayNothingIsBorrowed() = runTest {
        onScreen()

        lifecycle.stop()
        runCurrent()

        assertLoans(borrowed = 0, open = false)
    }

    @Test
    fun leavingTheScreenBorrowsAtOnceAndTheLastAckEndsIt() = runTest {
        onScreen()
        deliver(true)

        lifecycle.stop() // no runCurrent: the system may suspend the app right after this call
        assertLoans(borrowed = 1, open = true)

        deliver(false)
        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun aMessageThatReachesTheDeliveryJustAfterTheAppLeftBorrowsToo() = runTest {
        onScreen()
        lifecycle.stop()

        deliver(true)
        assertLoans(borrowed = 1, open = true)

        deliver(false)
        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun theSystemsEndIsObeyedAndNothingMoreIsBorrowedUntilTheAppWasOnScreen() = runTest {
        onScreen()
        deliver(true)
        lifecycle.stop()

        time.expire()
        assertLoans(borrowed = 1, open = false)

        // The late ack ends nothing a second time, and the next message does not ask again.
        deliver(false)
        deliver(true)
        assertLoans(borrowed = 1, open = false)

        lifecycle.start()
        lifecycle.stop()
        assertLoans(borrowed = 2, open = true)
    }

    @Test
    fun theWayBackToTheScreenEndsIt() = runTest {
        onScreen()
        deliver(true)
        lifecycle.stop()

        lifecycle.start()
        assertLoans(borrowed = 1, open = false)

        deliver(false)
        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun aRefusalIsNotAskedAgain() = runTest {
        time.lends = false
        onScreen()
        deliver(true)

        lifecycle.stop()
        deliver(false)
        deliver(true)

        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun aLoanThatIsOverBeforeItIsHandedOutIsStillEnded() = runTest {
        time.expiresAtOnce = true
        onScreen()
        deliver(true)

        lifecycle.stop()

        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun theStartOfAWipeEndsItForGood() = runTest {
        onScreen()
        deliver(true)
        lifecycle.stop()

        wipe.value = WipeState.Erasing(WipeStep.entries.first())
        runCurrent()
        assertLoans(borrowed = 1, open = false)

        lifecycle.start()
        lifecycle.stop()
        runCurrent()
        assertLoans(borrowed = 1, open = false)
    }

    @Test
    fun coveredWorkAnswersOnceWhenItIsDoneOrWhenTheTimeIsOver() {
        val time = FakeTime()
        var answers = 0

        val done = time.cover { answers++ }
        assertEquals(0, answers)
        done()
        done()
        assertEquals(1 to null, answers to time.open)

        val late = time.cover { answers++ }
        time.open?.invoke()
        late()
        assertEquals(2 to null, answers to time.open)
    }

    @Test
    fun workWithNoTimeOrOneThatIsOverAtOnceIsAnsweredToo() {
        var answers = 0
        FakeTime().apply { lends = false }.cover { answers++ }()
        assertEquals(1, answers)

        val time = FakeTime().apply { expiresAtOnce = true }
        time.cover { answers++ }()
        assertEquals(2 to null, answers to time.open)
    }
}

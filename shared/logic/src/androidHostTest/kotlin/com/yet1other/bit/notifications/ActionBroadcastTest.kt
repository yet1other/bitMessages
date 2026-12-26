package com.yet1other.bit.notifications

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ActionBroadcastTest {
    private val log = mutableListOf<String>()
    private var locked = false
    private var stored = {}
    private var meshRuns = {}

    private fun TestScope.answer() {
        ActionBroadcast(CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job()), { locked }, finish = { log += "finish" }).answer(
            unlockLimit = 2.seconds,
            refused = { done ->
                log += "refused"
                done()
            },
            work = listOf(
                { done ->
                    log += "reply"
                    stored = done
                },
                { done ->
                    log += "mesh"
                    meshRuns = done
                },
            ),
        )
    }

    /** In a process that starts for the action the reply is stored long before the mesh can take it out. */
    @Test
    fun itLastsUntilTheReplyIsStoredAndTheMeshRuns() = runTest {
        answer()
        stored()
        runCurrent()
        assertEquals(listOf("reply", "mesh"), log)

        meshRuns()
        assertEquals(listOf("reply", "mesh", "finish"), log)

        advanceTimeBy(10.seconds)
        assertEquals(1, log.count { it == "finish" })
    }

    @Test
    fun itEndsBeforeTheSystemLosesPatienceAndOnlyOnce() = runTest {
        answer()
        advanceTimeBy(7_999.milliseconds)
        assertEquals(listOf("reply", "mesh"), log)

        advanceTimeBy(2.milliseconds)
        assertEquals(listOf("reply", "mesh", "finish"), log)

        stored()
        meshRuns()
        runCurrent()
        assertEquals(1, log.count { it == "finish" })
    }

    @Test
    fun itWaitsForTheUnlockTheSystemAskedFor() = runTest {
        locked = true
        answer()
        advanceTimeBy(500.milliseconds)
        assertEquals(emptyList(), log)

        locked = false
        advanceTimeBy(101.milliseconds)
        assertEquals(listOf("reply", "mesh"), log)
    }

    @Test
    fun aPhoneThatStaysLockedIsRefused() = runTest {
        locked = true
        answer()
        advanceTimeBy(1_999.milliseconds)
        assertEquals(emptyList(), log)

        advanceTimeBy(2.milliseconds)
        assertEquals(listOf("refused", "finish"), log)
    }
}

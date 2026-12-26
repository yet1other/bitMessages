package com.yet1other.bit.notifications

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The broadcast of one notification action (ADR-058). While it lasts the system keeps the process, so [finish] comes when all the work
 * is done, once, and after 8 s at the latest: the system ends a process whose receiver takes 10 s. The work goes on after that, in what
 * time the process has. Main thread.
 */
class ActionBroadcast(
    private val scope: CoroutineScope,
    /** A PIN or a finger is due. Not whether the lock screen is in front: it still is after the unlock. */
    private val locked: () -> Boolean,
    private val finish: () -> Unit,
) {
    /**
     * Runs every part of [work], or [refused] alone on a phone that is still locked after [unlockLimit]: the system sends the action in
     * the middle of the unlock it asked for, when the phone still counts as locked. Each calls its `done` when it is over.
     */
    fun answer(unlockLimit: Duration, refused: (done: () -> Unit) -> Unit, work: List<(done: () -> Unit) -> Unit>) {
        var finished = false
        val finishOnce = {
            if (!finished) {
                finished = true
                finish()
            }
        }
        val limit = scope.launch {
            delay(LIMIT)
            finishOnce()
        }
        scope.launch {
            withTimeoutOrNull(unlockLimit) { while (locked()) delay(STEP) }
            val parts = if (locked()) listOf(refused) else work
            parts.map { part -> CompletableDeferred<Unit>().also { over -> part { over.complete(Unit) } } }.awaitAll()
            limit.cancel()
            finishOnce()
        }
    }

    private companion object {
        val LIMIT = 8.seconds
        val STEP = 100.milliseconds
    }
}

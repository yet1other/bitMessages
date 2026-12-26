package com.yet1other.bit.background

/** Time to run that the system lends an app off the screen (iOS: `beginBackgroundTask`). Main thread only. */
fun interface BackgroundTime {
    /**
     * Null when the system lends none. [onExpired]: the time is over, and [Loan.end] is due before it returns, or the
     * system ends the app.
     */
    fun borrow(onExpired: () -> Unit): Loan?

    /**
     * Covers one piece of work that has to end with [done], as the system asks for an answer. The result ends it: call it when the
     * work is stored. When the time is over first, [done] runs then, and the work goes on for as long as the system lets it.
     */
    fun cover(done: () -> Unit): () -> Unit {
        var over = false
        var loan: Loan? = null
        val finish = {
            if (!over) {
                over = true
                done()
                loan?.end()
            }
        }
        loan = borrow(onExpired = finish)
        // Over before it was ours.
        if (over) loan?.end()
        return finish
    }

    /** Borrowed time. Every loan is ended, once. */
    fun interface Loan {
        fun end()
    }
}

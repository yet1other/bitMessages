package com.yet1other.bit.service

import com.yet1other.bit.transport.AppRadioState
import com.yet1other.bit.transport.RadioConditions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tells the radio whether the app is in the foreground (ADR-041): from the started activities, and from the launch
 * for a process that has none. One per process. It reports nothing until [attach], which only a launch with a graph
 * makes, and then at once what it already knows.
 *
 * [screenOn] is read when the app goes to the background, not followed after: both background states scan the same
 * way today.
 *
 * Not thread-safe: every call comes from the main thread.
 */
class RadioStateReporter(private val screenOn: () -> Boolean) {
    private val started = MutableStateFlow(0)

    /** How many activities are started. During a rotation it is 0 for a moment, with no report to the radio. */
    val startedActivities: StateFlow<Int> = started.asStateFlow()

    /** Null until something is known. The launch of an activity is such a moment: the radio's default fits it. */
    private var state: AppRadioState? = null
    private var conditions: RadioConditions? = null

    /** Before the graph is built, so the first scan already runs with the right settings. */
    internal fun attach(conditions: RadioConditions) {
        this.conditions = conditions
        state?.let(conditions::update)
    }

    /**
     * The system started the process without an activity (boot, update, sticky restart). Call it before the launch.
     * Once anything is known, a system start says nothing new.
     */
    fun startedBySystem() {
        if (state == null) report(background())
    }

    fun activityStarted() {
        started.value++
        report(AppRadioState.Foreground)
    }

    /** [recreating] (`isChangingConfigurations`): a new instance of the activity starts next, so nothing is reported. */
    fun activityStopped(recreating: Boolean) {
        started.value--
        if (started.value == 0 && !recreating) report(background())
    }

    private fun background() =
        if (screenOn()) AppRadioState.BackgroundScreenOn else AppRadioState.BackgroundScreenOff

    private fun report(new: AppRadioState) {
        if (new == state) return
        state = new
        conditions?.update(new)
    }
}

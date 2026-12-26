package com.yet1other.bit.background

import com.yet1other.bit.domain.device.AppPresence
import kotlinx.coroutines.flow.StateFlow

/** The [AppPresence] of the platform's own "in front": Android counts its activities, iOS has the app's life cycle. */
internal class ScreenPresence(override val onScreen: StateFlow<Boolean>) : AppPresence

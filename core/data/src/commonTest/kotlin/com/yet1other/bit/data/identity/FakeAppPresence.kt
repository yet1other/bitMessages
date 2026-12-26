package com.yet1other.bit.data.identity

import com.yet1other.bit.domain.device.AppPresence
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeAppPresence(onScreen: Boolean = false) : AppPresence {
    override val onScreen = MutableStateFlow(onScreen)
}

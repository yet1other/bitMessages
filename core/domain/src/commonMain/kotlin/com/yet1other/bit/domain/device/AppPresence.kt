package com.yet1other.bit.domain.device

import kotlinx.coroutines.flow.StateFlow

/** Whether the user has the app in front of them. The platform tells; a rotation is not a leave. */
interface AppPresence {
    /**
     * False in a process the system started, until a screen shows. Also false while a picker, the camera or the lock screen
     * covers the app: who acts on it waits a while first (ADR-054: 30 s before the mesh stops).
     */
    val onScreen: StateFlow<Boolean>
}

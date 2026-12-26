package com.yet1other.bit.background

import com.yet1other.bit.ui.common.uiApplication
import platform.UIKit.UIBackgroundTaskInvalid

/** UIKit's background task. The system decides how long it lasts, usually about 30 s for the whole app. */
internal class IosBackgroundTime : BackgroundTime {
    override fun borrow(onExpired: () -> Unit): BackgroundTime.Loan? {
        val app = uiApplication() ?: return null
        val task = app.beginBackgroundTaskWithName("Deliver messages", expirationHandler = onExpired)
        if (task == UIBackgroundTaskInvalid) return null
        return BackgroundTime.Loan { app.endBackgroundTask(task) }
    }
}

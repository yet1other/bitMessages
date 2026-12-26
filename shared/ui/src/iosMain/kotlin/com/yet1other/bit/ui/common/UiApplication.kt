package com.yet1other.bit.ui.common

import platform.UIKit.UIApplication

/**
 * The application, or null in a process without one, as a test's. Kotlin's type of `sharedApplication` says that it is always there, so
 * nobody would check, and the first Kotlin call on what it gives is a crash of the process: ask here, never `sharedApplication` itself.
 */
internal fun uiApplication(): UIApplication? = UIApplication.sharedApplication

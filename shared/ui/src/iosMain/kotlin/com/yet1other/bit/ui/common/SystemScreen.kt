package com.yet1other.bit.ui.common

import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject

/**
 * A full screen of the system over the app, one at a time. UIKit does not hold on to a delegate, and a composition may be gone under a
 * screen that covers it: so the delegate is held here, from the moment the screen opens until it gives its result or is cancelled. What the
 * delegate calls must therefore be good without the composition too, as a component's method is.
 */
internal object SystemScreen {
    private var delegate: NSObject? = null

    /** Opens the screen that [make] gives for [delegate]. Does nothing when there is one already, as after a second tap. */
    fun open(delegate: NSObject, make: () -> UIViewController) {
        val screen = appScreen()
        if (screen == null || screen.presentedViewController != null) return
        this.delegate = delegate
        screen.presentViewController(make(), animated = true, completion = null)
    }

    /**
     * Takes away whatever the system shows over the app, also what did not come from here (the share sheet), at once: the emergency wipe must
     * not open under somebody's file. No delegate is called for it.
     */
    fun close(screen: UIViewController? = appScreen()) {
        delegate = null
        if (screen?.presentedViewController != null) screen.dismissViewControllerAnimated(false, completion = null)
    }

    /** [delegate] was called for the last time. */
    fun ended(delegate: NSObject) {
        if (this.delegate === delegate) this.delegate = null
    }
}

/** Null in a process without an application. Not Compose's LocalUIViewController: a chat in a test has none. */
internal fun appScreen(): UIViewController? = uiApplication()?.connectedScenes
    ?.filterIsInstance<UIWindowScene>()
    ?.firstNotNullOfOrNull { it.keyWindow?.rootViewController }

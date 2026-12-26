package com.yet1other.bit.ui.common

import com.yet1other.bit.background.IosBackgroundTime
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

class SystemScreenTest {
    private class Screen(private val over: UIViewController?) : UIViewController(nibName = null, bundle = null) {
        val dismissed = mutableListOf<Boolean>()

        override fun presentedViewController(): UIViewController? = over

        override fun dismissViewControllerAnimated(flag: Boolean, completion: (() -> Unit)?) {
            dismissed += flag
        }
    }

    @Test
    fun whatIsOverTheAppGoesAtOnce() {
        val covered = Screen(over = Screen(null))
        SystemScreen.close(covered)
        assertEquals(listOf(false), covered.dismissed)
    }

    @Test
    fun withNothingOverTheAppNothingHappens() {
        val app = Screen(over = null)
        SystemScreen.close(app)
        SystemScreen.close(null)
        assertEquals(emptyList(), app.dismissed)
    }

    /** A test process has no application, as [uiApplication] says: what asks for one must live with that. */
    @Test
    fun withoutAnApplicationThereIsNoScreenAndNoBackgroundTime() {
        assertNull(uiApplication())
        assertNull(appScreen())
        assertNull(IosBackgroundTime().borrow {})
        SystemScreen.close()
        SystemScreen.open(NSObject()) { fail("A screen was made") }
    }
}

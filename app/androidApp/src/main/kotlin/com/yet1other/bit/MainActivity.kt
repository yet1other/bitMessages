package com.yet1other.bit

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.arkivanov.decompose.retainedComponent
import com.yet1other.bit.feature.root.launch.LaunchComponent
import com.yet1other.bit.feature.root.launch.launchComponent
import com.yet1other.bit.ui.screens.root.launch.LaunchContent

class MainActivity : ComponentActivity() {

    private val app get() = application as BitMessageApplication
    private var launch: LaunchComponent? = null

    /** False when the launch has no graph ([AppStart]): only one screen, and nothing here may reach the graph. */
    private val ready get() = app.start is AppStart.Ready

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Bluetooth registers with the activity before the tree is made; without a graph there is none to reach.
        if (ready) app.bluetooth.attach(this)

        // The tree picks the screen (LaunchComponent): without a graph, C11 alone or the newer-database screen, and a
        // recreated activity lands on the same one. Retained across configuration changes; back presses reach the
        // stack through its back handler. LaunchComponent also drops a saved instance state from before a wipe: the
        // system keeps one when the process dies, or cannot start the activity again, during or after the wipe.
        val launch = retainedComponent { context -> launchComponent(context, app.start.launch) }
        this.launch = launch
        setContent { LaunchContent(launch) }
        if (!ready) return

        // Onboarding (C1) asks for Bluetooth; the mesh starts once there is an identity and the permission.
        app.graph.identityRepository
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        if (ready) app.meshService.activityStarted()
    }

    override fun onStop() {
        if (ready) app.meshService.activityStopped(isChangingConfigurations)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (ready) app.bluetooth.refresh() // back from the system settings
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (!ready) return
        // The "Emergency wipe" app shortcut (res/xml/shortcuts.xml): C11, over whatever the app shows.
        if (intent?.action == ACTION_EMERGENCY_WIPE) {
            launch?.openWipe()
            return
        }
        intent?.dataString?.let(app.debugLinks)
    }

    private companion object {
        const val ACTION_EMERGENCY_WIPE = "com.yet1other.bit.action.EMERGENCY_WIPE"
    }
}

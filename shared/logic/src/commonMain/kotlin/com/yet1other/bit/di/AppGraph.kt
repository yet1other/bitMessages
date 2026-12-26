package com.yet1other.bit.di

import com.yet1other.bit.data.identity.UnlockRetry
import com.yet1other.bit.data.saved.SavedRestore
import com.yet1other.bit.domain.audio.AudioShutdown
import com.yet1other.bit.domain.chat.ChatHistoryRepository
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.settings.NotificationSettingsRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.feature.chat.UnsentTexts
import com.yet1other.bit.feature.root.RootComponent
import com.yet1other.bit.media.file.FileStore
import com.yet1other.bit.messaging.DeliveryProgress
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.runtime.DefaultMessaging

/**
 * What the platform apps take from the graph. The `@DependencyGraph` itself lives in each platform
 * source set ([AndroidAppGraph], `NativeAppGraph` in nativeMain) so it can provide platform-only bindings.
 */
interface AppGraph {
    val rootComponentFactory: RootComponent.Factory

    /**
     * Read at launch: it starts the mesh once an identity exists and Bluetooth is allowed (no app starts the
     * runtime itself any more).
     */
    val identityRepository: IdentityRepository

    /** iOS tells it about each unlock of the phone. */
    val unlockRetry: UnlockRetry

    /** Where SavedKeep puts back the Saved messages that a wipe kept. */
    val savedRestore: SavedRestore

    /** While it wipes, the launch saves no state of the tree. */
    val wipeService: WipeService

    /** The wipe stops a voice note that plays or records through it (ADR-052 amendment 1, rule 8). */
    val audioShutdown: AudioShutdown

    /** The files of the chats: the wipe ends every use of them through it, and the launch tells it whether the app is in front (ADR-049 §4). */
    val fileStore: FileStore

    /** The mode of the mesh: the Android foreground service follows it. */
    val meshRuntime: MeshRuntime

    /** Whether our messages are on their way: iOS is asked for time in the background only then (ADR-059). */
    val deliveryProgress: DeliveryProgress

    /** Read by a start without an activity (Android): with the mesh setting off, the service stops at once. */
    val settingsRepository: SettingsRepository

    /** The chat list and the settings: what the notifications are made of (ADR-058). */
    val chatRepository: ChatRepository
    val notificationSettings: NotificationSettingsRepository

    /** What "Reply" and "Mark as read" of a notification use besides (ADR-058). */
    val chatHistory: ChatHistoryRepository
    val unsentTexts: UnsentTexts

    /** For the debug tools of debug builds. */
    val messaging: Messaging

    /** The counters as one line, no identifiers (debug tools). */
    fun diagnostics(): String {
        val runtime = messaging as? DefaultMessaging
        val state = identityRepository.state.value::class.simpleName
        return "mode=${runtime?.mode?.value} identity=$state ${runtime?.diagnostics()}"
    }

    /** Debug tools: a timeline mark, the device-test link drop, and the forced stuck reopen. */
    fun debugMark() {
        (messaging as? DefaultMessaging)?.debugMark()
    }

    fun debugDropLinks() {
        (messaging as? DefaultMessaging)?.debugDropLinks()
    }

    fun debugForceStuckReopen(enabled: Boolean) {
        (messaging as? DefaultMessaging)?.debugForceStuckReopen(enabled)
    }
}

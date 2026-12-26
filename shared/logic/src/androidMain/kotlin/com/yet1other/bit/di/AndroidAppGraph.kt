package com.yet1other.bit.di

import android.content.Context
import com.yet1other.bit.database.driver.DatabaseDriverFactory
import com.yet1other.bit.domain.audio.VoiceDrafts
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.NotificationAccess
import com.yet1other.bit.domain.settings.AppVersion
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.feature.chat.photos.PhotoCopies
import com.yet1other.bit.feature.chat.share.CopyTimer
import com.yet1other.bit.feature.chat.viewer.PhotoExport
import com.yet1other.bit.feature.tab.settings.page.network.BackgroundWork
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.vault.SecretStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory

@DependencyGraph(AppScope::class)
internal interface AndroidAppGraph : AppGraph {

    /**
     * Cleaned once when the graph is made: a draft still there at launch was left by a kill or a crash
     * mid-recording (ADR-040), so it goes before anything can record.
     */
    val voiceDrafts: VoiceDrafts

    /** Cleaned with [voiceDrafts]: a copy still there was left in the middle of the encoding. A photo of the camera gets [copyTimer]. */
    val photoCopies: PhotoCopies
    val copyTimer: CopyTimer
    val photoExport: PhotoExport

    @Provides
    fun appVersion(context: Context): AppVersion =
        AppVersion(context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty())

    /** The service lets the user choose. */
    @Provides
    fun backgroundWork(): BackgroundWork = BackgroundWork(chosenByUser = true)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides context: Context,
            @Provides bluetooth: BluetoothAccess,
            @Provides notifications: NotificationAccess,
            @Provides presence: AppPresence,
            @Provides radio: BleRadio,
            @Provides database: DatabaseDriverFactory,
            @Provides secrets: SecretStore,
            @Provides wipe: WipeService,
        ): AndroidAppGraph
    }
}

/**
 * [bluetooth] and [notifications] are the app's permission controllers (they need an Activity to ask), [presence] counts its activities. [radio],
 * [database], [secrets] and [wipe] are made before the graph, so the emergency wipe can reach them at launch, switch
 * the radio off and seal the database (AndroidWipe).
 */
internal fun createAndroidAppGraph(
    context: Context,
    bluetooth: BluetoothAccess,
    notifications: NotificationAccess,
    presence: AppPresence,
    radio: BleRadio,
    database: DatabaseDriverFactory,
    secrets: SecretStore,
    wipe: WipeService,
): AppGraph =
    createGraphFactory<AndroidAppGraph.Factory>()
        .create(context.applicationContext, bluetooth, notifications, presence, radio, database, secrets, wipe)
        .also {
            it.voiceDrafts.clean()
            it.photoCopies.clean()
            it.copyTimer.start(it.photoCopies::cleanTaken)
            it.photoExport.clean()
        }

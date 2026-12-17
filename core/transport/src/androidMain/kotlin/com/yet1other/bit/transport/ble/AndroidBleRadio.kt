package com.yet1other.bit.transport.ble

import android.content.Context
import com.yet1other.bit.transport.DefaultPowerProfiles
import com.yet1other.bit.transport.PowerProfiles
import com.yet1other.bit.transport.radio.BleRadio
import dev.bluefalcon.engine.android.AndroidEngine
import dev.bluefalcon.peripheral.android.createBlueFalconPeripheral
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The process-wide radio of the Android app (provided by `AndroidAppGraph`). [profiles]: the app's one
 * [DefaultPowerProfiles], on which it reports its state; without it the scan stays as in the foreground.
 */
fun androidBleRadio(context: Context, profiles: PowerProfiles = DefaultPowerProfiles()): BleRadio {
    val app = context.applicationContext
    return BlueFalconRadio(
        engine = AndroidEngine(app),
        peripheral = createBlueFalconPeripheral(app),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        engineDiscoversOnConnect = true, // AndroidEngine's autoDiscoverAllServicesAndCharacteristics (default)
        profiles = profiles,
    )
}

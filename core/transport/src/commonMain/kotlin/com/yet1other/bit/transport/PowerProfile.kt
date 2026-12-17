package com.yet1other.bit.transport

import com.yet1other.bit.transport.link.LinkBudget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The profile in force now; it follows the battery mode, the app state and the battery level (architecture §8.6). */
interface PowerProfiles {
    val current: StateFlow<PowerProfile>
}

/** Where the app is, as far as the radio cares. */
enum class AppRadioState { Foreground, BackgroundScreenOn, BackgroundScreenOff }

/**
 * The app tells the radio where it is; [PowerProfiles.current] follows (ADR-041). Any thread, as often as the state
 * changes: the radio keeps its own limit on scan starts. The app never starts or stops a scan itself.
 */
interface RadioConditions {
    fun update(state: AppRadioState)
}

/**
 * One per process, made before the radio and given to it. Until the first [update] the profile is
 * [PowerProfile.ALWAYS_ON].
 */
class DefaultPowerProfiles : PowerProfiles, RadioConditions {
    private val profile = MutableStateFlow(PowerProfile.ALWAYS_ON)
    override val current: StateFlow<PowerProfile> = profile.asStateFlow()

    override fun update(state: AppRadioState) {
        profile.value = when (state) {
            AppRadioState.Foreground -> PowerProfile.ALWAYS_ON
            // The same for both, so the screen alone never restarts the scan: Android itself slows this scan down
            // when the screen goes off.
            AppRadioState.BackgroundScreenOn, AppRadioState.BackgroundScreenOff -> PowerProfile.BACKGROUND
        }
    }
}

/**
 * How much radio time the phone spends (architecture §8.6). The battery modes are the last step of M3 phase 3; until
 * then the app runs [ALWAYS_ON], and [BACKGROUND] once the app reports its state ([RadioConditions]). The radio follows
 * [scanPower] and [platformScanFilter] only.
 *
 * Nothing above the radio may assume that the phone always scans or advertises: a neighbor may be noticed only after
 * [longestScanGapMs], and every timeout about other phones must hold for the slowest profile, because a peer's
 * profile is not on the wire ([SLOWEST_ANNOUNCE_INTERVAL_MS]).
 */
data class PowerProfile(
    val scan: DutyCycle,
    val scanPower: RadioPower,
    /**
     * Android: the platform filters for our service UUID. Without it Android suspends the scan while the screen is off;
     * with it, some phones may miss advertisers, so the foreground scan goes without. iOS always filters.
     */
    val platformScanFilter: Boolean,
    /** Not followed yet: a new advertise mode needs a restart of the GATT server, which ends every link. */
    val advertisePower: RadioPower,
    /** Our ANNOUNCE on every Ready link this often. */
    val announceIntervalMs: Long,
    /** The most links this profile keeps. The app still opens one as central (m3-phase3-plan, decision 2). */
    val links: LinkBudget,
) {
    val longestScanGapMs: Long get() = scan.offMs

    companion object {
        /** The longest announce interval of any profile (Saver): a peer that is only heard less often is not gone. */
        const val SLOWEST_ANNOUNCE_INTERVAL_MS = 60_000L

        /** What the app does today: constant scan and advertising at low latency, 15 s announces, one link as central. */
        val ALWAYS_ON = PowerProfile(
            scan = DutyCycle.Constant,
            scanPower = RadioPower.LowLatency,
            platformScanFilter = false,
            advertisePower = RadioPower.LowLatency,
            announceIntervalMs = 15_000L,
            links = LinkBudget(),
        )

        /**
         * The app in the background. Advertising stays as in the foreground: a background iPhone is found by nobody's
         * Android scan, so it must find us (ADR-041).
         */
        val BACKGROUND = ALWAYS_ON.copy(scanPower = RadioPower.LowPower, platformScanFilter = true)
    }
}

/** On for [onMs], then off for [offMs]; [offMs] 0 is constant. */
data class DutyCycle(val onMs: Long, val offMs: Long) {
    init {
        require(onMs > 0 && offMs >= 0) { "duty cycle" }
    }

    companion object {
        val Constant = DutyCycle(onMs = 1L, offMs = 0L)
    }
}

/** Android's scan and advertise modes. iOS sets its own intervals and ignores it. */
enum class RadioPower { LowLatency, Balanced, LowPower }

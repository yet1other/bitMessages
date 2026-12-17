package com.yet1other.bit.transport.ble

import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothCharacteristicDescriptor
import dev.bluefalcon.core.BluetoothManagerState
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.BluetoothService
import dev.bluefalcon.core.BluetoothSocket
import dev.bluefalcon.core.CharacteristicNotification
import dev.bluefalcon.core.CharacteristicWriteCapability
import dev.bluefalcon.core.CharacteristicWriteKey
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionPriority
import dev.bluefalcon.core.ConnectionStateUpdate
import dev.bluefalcon.core.NotificationSubscriptionResult
import dev.bluefalcon.core.ScanConfig
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import dev.bluefalcon.core.ServiceFilter
import dev.bluefalcon.core.Uuid
import dev.bluefalcon.peripheral.BlueFalconPeripheral
import dev.bluefalcon.peripheral.DisconnectResult
import dev.bluefalcon.peripheral.GattCharacteristicId
import dev.bluefalcon.peripheral.GattServerRequest
import dev.bluefalcon.peripheral.NotificationMode
import dev.bluefalcon.peripheral.NotificationReadiness
import dev.bluefalcon.peripheral.NotificationReadinessState
import dev.bluefalcon.peripheral.NotificationResult
import dev.bluefalcon.peripheral.PeripheralCapabilities
import dev.bluefalcon.peripheral.PeripheralConfig
import dev.bluefalcon.peripheral.PeripheralEvent
import dev.bluefalcon.peripheral.PeripheralManagerState
import dev.bluefalcon.peripheral.PeripheralPluginConfig
import dev.bluefalcon.peripheral.PeripheralPluginFactory
import dev.bluefalcon.peripheral.PeripheralPluginRegistry
import dev.bluefalcon.peripheral.PeripheralSession
import dev.bluefalcon.peripheral.PeripheralSessionId
import dev.bluefalcon.peripheral.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/*
 * Blue Falcon 3.8.1 as far as BlueFalconRadio sees it, with the behaviors of the V1 device runs:
 * - FakeServer: the Android GATT server keeps a notification completion per central address across connections
 *   (AndroidPeripheralBackend.pendingNotifications); only stop() retires it. stop() ends the Blue Falcon
 *   sessions but not the connections (closeCurrentGattServer has no cancelConnection).
 * - FakeEngine: a central connection to a phone whose app is not running reaches the phone's OS, whose GATT
 *   database lacks our service. Only a running app advertises our service.
 *
 * Known departures from 3.8.1 (review R2, findings 5 and 9); do not take this fake as ground truth:
 * - session.disconnect() ends the session and the central's connection at once, then answers Disconnected, as
 *   3.8.2 does once Android's callback came (#351); the callback's real delay is not modeled. With
 *   [FakeServer.cancelConnectionHolds] (GMS holds the link) it answers Failed after 3.8.2's 5 s and the session stays.
 * - A stranded lane is modeled only for a new session of the address. A live session whose own notification
 *   never completes (Busy until the 10 s deadline, then the same exception) is not.
 * - notify checks are ordered like the real backend (connected, subscription, then the stranded lane), but
 *   there is no length check, and Busy only when a test sets [FakeServer.Session.busy] (readiness never changes).
 * - Writes from a connection that outlived stop() are not delivered to the new server (as in Blue Falcon, which
 *   ignores sessions it does not know); the fake simply has no session to deliver them on.
 */

/*
 * The Apple peripheral backend cannot hang up a central: with [FakeServer.canDisconnect] false, disconnect() answers
 * Unsupported and the connection stays (ApplePeripheralBackend in 3.8.1).
 */

/** Blue Falcon's own exception (internal in Kotlin, public on the JVM): a rename breaks the tests, not only the app. */
internal fun strandedLaneFailure(): Throwable =
    Class.forName("dev.bluefalcon.peripheral.android.AndroidNotificationCompletionAmbiguousException")
        .getDeclaredConstructor().apply { isAccessible = true }.newInstance() as Throwable

internal class FakeServer : BlueFalconPeripheral {
    override val state = MutableStateFlow<PeripheralManagerState>(PeripheralManagerState.Stopped)
    override val capabilities = PeripheralCapabilities.Unsupported
    override val plugins = object : PeripheralPluginRegistry {
        override fun <C : PeripheralPluginConfig, T> install(factory: PeripheralPluginFactory<C, T>, configure: C.() -> Unit): T =
            error("no plugins")
    }
    override val sessions = MutableStateFlow<Set<PeripheralSession>>(emptySet())
    override val requests = MutableSharedFlow<GattServerRequest>(extraBufferCapacity = 256)
    override val events: Flow<PeripheralEvent> = emptyFlow()
    override val notificationReadiness: Flow<NotificationReadiness> = emptyFlow()
    override val notificationReadinessState = MutableStateFlow(NotificationReadinessState())

    var starts = 0
        private set
    var stops = 0
        private set

    /** The next stop() throws and leaves the manager Failed, as Blue Falcon does when its backend stop fails. */
    var failNextStop = false

    /** The next notify of any session fails with this cause. */
    var failNextNotify: Throwable? = null

    /** False: the iOS model, disconnect() is Unsupported and the central stays connected. */
    var canDisconnect = true

    /**
     * True: Android with another GATT server on the link (GMS). cancelConnection() is called but the link stays up
     * and the session stays Active (device run V2 D6: 102 s); Blue Falcon 3.8.2 (#351) answers Failed after its 5 s
     * wait for the closure.
     */
    var cancelConnectionHolds = false

    /**
     * With [cancelConnectionHolds]: the late answer is AlreadyDisconnected instead of Failed, the session still Active.
     * Blue Falcon 3.8.2 answers so when its session token is no longer current, whatever the session state
     * (DefaultPeripheralSession.disconnect).
     */
    var heldAnswerIsStale = false

    /** The session whose notification never completed, per address: later sessions from it cannot notify. */
    private val strandedBy = HashMap<String, Session>()

    override suspend fun start(config: PeripheralConfig) {
        check(state.value == PeripheralManagerState.Stopped) { "start from ${state.value}" }
        starts++
        state.value = PeripheralManagerState.Running
    }

    override suspend fun stop() {
        stops++
        sessions.value.forEach { (it as Session).closed() }
        sessions.value = emptySet()
        strandedBy.clear()
        if (failNextStop) {
            failNextStop = false
            val cause = IllegalStateException("backend stop failed")
            state.value = PeripheralManagerState.Failed(cause)
            throw cause
        }
        state.value = PeripheralManagerState.Stopped
    }

    override suspend fun close() = stop()

    /** A central connects from [address]: Android names the session by the address. */
    fun accept(address: String): Session = Session(address).also { sessions.value += it }

    /** A session that exists but is not in [sessions] yet (its write may come before the list update). */
    fun pending(address: String): Session = Session(address)

    /** One `sessions` update that swaps [old] for [new] (a conflated emission); [old] keeps its state. */
    fun replace(old: Session, new: Session) {
        sessions.value = sessions.value - old + new
    }

    /** The connection of [session] drops with one of our notifications accepted but never reported sent. */
    fun strand(session: Session) {
        strandedBy[session.id.value] = session
        drop(session)
    }

    /** The connection of [session] ends: either side hung up, or the link was lost. */
    fun drop(session: Session) {
        session.connected = false
        session.closed()
        sessions.value -= session
    }

    companion object {
        /** Blue Falcon 3.8.2's default `PeripheralConfig.disconnectConfirmationTimeout`. */
        const val DISCONNECT_CONFIRMATION_MS = 5_000L
    }

    inner class Session(address: String) : PeripheralSession {
        override val id = PeripheralSessionId(address)
        override val state = MutableStateFlow<SessionState>(SessionState.Active)
        override val subscriptions = MutableStateFlow<Set<GattCharacteristicId>>(emptySet())
        override val maximumUpdateValueLength = MutableStateFlow<Int?>(182)
        override val notificationReady: Flow<Unit> = emptyFlow()

        /** Notifications that reached the central, in order. */
        val received = ArrayList<ByteArray>()

        /** The connection as the central sees it: it outlives the Blue Falcon session when the server stops. */
        var connected = true

        /** Every notify answers Busy (a congested link whose readiness never comes back). */
        var busy = false

        /** How long a notify stays in flight before it returns (a cancellable wait, as Blue Falcon's own). */
        var notifyInFlightMs = 0L

        /**
         * With [notifyInFlightMs]: the notify in flight answers Failed with this cause once its wait ends, whatever
         * happened to the session or the server meanwhile (Blue Falcon's notification deadline firing late).
         */
        var failAfterInFlight: Throwable? = null

        /** Thrown by the next notify, then cleared (a library error instead of a result). */
        var notifyThrows: Throwable? = null

        val open get() = state.value == SessionState.Active

        override suspend fun notify(characteristic: GattCharacteristicId, value: ByteArray, mode: NotificationMode): NotificationResult {
            if (!open) return NotificationResult.Disconnected
            if (characteristic !in subscriptions.value) return NotificationResult.Unsupported
            notifyThrows?.let { notifyThrows = null; throw it }
            strandedBy[id.value]?.let { if (it !== this) return NotificationResult.Failed(strandedLaneFailure()) }
            failNextNotify?.let { failNextNotify = null; return NotificationResult.Failed(it) }
            if (busy) return NotificationResult.Busy
            if (notifyInFlightMs > 0) delay(notifyInFlightMs)
            failAfterInFlight?.let { failAfterInFlight = null; return NotificationResult.Failed(it) }
            received += value.copyOf()
            return NotificationResult.Sent
        }

        /** As Blue Falcon 3.8.2 on Android: Disconnected only once the session closed, else Failed after 5 s. */
        override suspend fun disconnect(): DisconnectResult {
            if (!canDisconnect) return DisconnectResult.Unsupported
            if (!open) return DisconnectResult.AlreadyDisconnected
            disconnectRequests++
            if (cancelConnectionHolds) {
                delay(DISCONNECT_CONFIRMATION_MS)
                return if (heldAnswerIsStale) {
                    DisconnectResult.AlreadyDisconnected
                } else {
                    DisconnectResult.Failed(IllegalStateException("The connection did not close within 5s"))
                }
            }
            drop(this)
            return DisconnectResult.Disconnected
        }

        /** disconnect() calls that reached the platform (Android: cancelConnection). */
        var disconnectRequests = 0

        fun closed() {
            state.value = SessionState.Closed
        }
    }
}

internal class FakeCharacteristic(override val uuid: Uuid, private val owner: () -> BluetoothService?) : BluetoothCharacteristic {
    override val name: String? = null
    override val value: ByteArray? = null
    override val notifications = MutableSharedFlow<ByteArray>()
    override val descriptors: List<BluetoothCharacteristicDescriptor> = emptyList()
    override val isNotifying = false
    override val service: BluetoothService? get() = owner()
}

internal class FakeService(override val uuid: Uuid, characteristicUuids: List<Uuid>) : BluetoothService {
    override val name: String? = null
    override val characteristics: List<BluetoothCharacteristic> = characteristicUuids.map { FakeCharacteristic(it) { this } }
}

internal class FakeDevice(override val uuid: String, override val services: List<BluetoothService> = emptyList()) : BluetoothPeripheral {
    override val name: String? = null
    override val rssi: Float? = null
    override val mtuSize: Int? = null
    override val characteristics: List<BluetoothCharacteristic> get() = services.flatMap { it.characteristics }
}

/**
 * The Android engine (it discovers all services by itself after connect) and one remote phone, [REMOTE].
 * While [appRunning] is false the remote's GATT database has only an OS service. [now] stamps the connections.
 */
internal class FakeEngine(override val scope: CoroutineScope, private val now: () -> Long) : BlueFalconEngine {
    var appRunning = false

    /** The remote app's LINK_HELLO segments: sent as notifications after our first write on a connection. */
    var remoteHello: List<ByteArray> = emptyList()
    private var answered = false

    /**
     * The remote app sends its LINK_HELLO as soon as our subscription reaches it, and our subscription call returns
     * [subscribeResultMs] later (device run V1 B4: the peer's hello came before our setup ended).
     */
    var helloOnSubscribe = false
    var subscribeResultMs = SUBSCRIBE_RESULT_MS

    /**
     * iOS in the background: a running scan reports the remote once, the first time it hears it; only a new scan
     * reports it again. False: a report per advertisement, whether we scan or not (older tests do not start a scan).
     */
    var reportsOncePerScan = false
    private var reported = false

    /** (time, config) of each scan start. */
    val scans = ArrayList<Pair<Long, ScanConfig>>()
    val filters = ArrayList<List<ServiceFilter>>()
    override var isScanning = false
        private set

    /** Advertisements of our service, every [ADVERTISE_MS] while the app runs (a scan with our filter). */
    fun advertise() {
        scope.launch {
            while (true) {
                if (appRunning && (!reportsOncePerScan || (isScanning && !reported))) {
                    reported = true
                    rssiUpdates.emit(REMOTE to -50f)
                }
                delay(ADVERTISE_MS)
            }
        }
    }

    /** The app dies: its phone drops our connection and stops advertising our service. */
    suspend fun killApp() {
        appRunning = false
        val device = peripherals.value.first()
        disconnect(device)
    }

    /** (opened, closed) of each connection to the remote; closed is null while it is open. */
    val connections = ArrayList<Pair<Long, Long?>>()

    override val peripherals = MutableStateFlow<Set<BluetoothPeripheral>>(setOf(FakeDevice(REMOTE)))
    override val managerState = MutableStateFlow(BluetoothManagerState.Ready)
    override val characteristicNotifications = MutableSharedFlow<CharacteristicNotification>(extraBufferCapacity = 256)
    override val rssiUpdates = MutableSharedFlow<Pair<String, Float>>(extraBufferCapacity = 256)
    override val connectionStateUpdates = MutableSharedFlow<ConnectionStateUpdate>(extraBufferCapacity = 256)
    override val serviceDiscoveryUpdates = MutableSharedFlow<ServiceDiscoveryUpdate>(extraBufferCapacity = 256)
    override val characteristicWriteCapabilities = MutableStateFlow(
        mapOf(CharacteristicWriteKey(REMOTE, CharacteristicWriteType.WithoutResponse) to CharacteristicWriteCapability(182, ready = true, supported = true)),
    )

    private fun database(): FakeDevice = FakeDevice(
        REMOTE,
        buildList {
            add(FakeService(OS_SERVICE, emptyList()))
            if (appRunning) add(FakeService(GattProfile.SERVICE, listOf(GattProfile.RX, GattProfile.TX)))
        },
    )

    private val connected get() = connections.lastOrNull()?.second == null && connections.isNotEmpty()

    override suspend fun scan(filters: List<ServiceFilter>) = scan(filters, ScanConfig())
    override suspend fun scan(filters: List<ServiceFilter>, config: ScanConfig) {
        scans += now() to config
        this.filters += filters
        isScanning = true
        reported = false
    }
    override suspend fun stopScanning() {
        isScanning = false
    }
    override fun clearPeripherals() = Unit

    override suspend fun connect(peripheral: BluetoothPeripheral, autoConnect: Boolean) {
        scope.launch {
            delay(CONNECT_MS)
            connections += now() to null
            answered = false
            connectionStateUpdates.emit(ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Connected))
            delay(DISCOVERY_MS) // the engine's own discovery (autoDiscoverAllServicesAndCharacteristics)
            if (connected) serviceDiscoveryUpdates.emit(ServiceDiscoveryUpdate(database(), ServiceDiscoveryPhase.ServicesDiscovered))
        }
    }

    override suspend fun disconnect(peripheral: BluetoothPeripheral) {
        if (!connected) return
        connections[connections.lastIndex] = connections.last().first to now()
        connectionStateUpdates.emit(ConnectionStateUpdate(peripheral, BluetoothPeripheralState.Disconnected))
    }

    override fun connectionState(peripheral: BluetoothPeripheral) =
        if (connected) BluetoothPeripheralState.Connected else BluetoothPeripheralState.Disconnected

    override fun retrievePeripheral(identifier: String): BluetoothPeripheral? = null
    /** (time, priority) of each connection priority request. */
    val priorityRequests = ArrayList<Pair<Long, ConnectionPriority>>()

    override fun requestConnectionPriority(peripheral: BluetoothPeripheral, priority: ConnectionPriority) {
        priorityRequests += now() to priority
    }

    override suspend fun discoverServices(peripheral: BluetoothPeripheral, serviceUUIDs: List<Uuid>) {
        scope.launch {
            delay(DISCOVERY_MS)
            if (connected) serviceDiscoveryUpdates.emit(ServiceDiscoveryUpdate(database(), ServiceDiscoveryPhase.ServicesDiscovered))
        }
    }

    override suspend fun discoverCharacteristics(peripheral: BluetoothPeripheral, service: BluetoothService, characteristicUUIDs: List<Uuid>) = Unit
    override suspend fun readCharacteristic(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic): ByteArray? = null
    override suspend fun writeCharacteristic(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic, value: String, writeType: Int?) = Unit
    override suspend fun writeCharacteristic(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic, value: ByteArray, writeType: Int?) = Unit

    /**
     * How long a write stays in flight before it returns. Blue Falcon on Android suspends a write without response
     * until `onCharacteristicWrite` (a cancellable continuation), so a cancel can land inside the call.
     */
    var writeInFlightMs = 0L

    /** Thrown by the next write (then cleared): a library failure, or a `CancellationException` not of our job. */
    var writeThrows: Throwable? = null

    override suspend fun writeCharacteristic(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        value: ByteArray,
        writeType: CharacteristicWriteType,
    ): CharacteristicWriteResult {
        if (!connected) return CharacteristicWriteResult.Disconnected
        // As in 3.8.1: a write without response answers Backpressured exactly while its capability is not ready, so
        // a test makes a link congested by setting `ready` to false and nothing else.
        if (characteristicWriteCapabilities.value[CharacteristicWriteKey(peripheral.uuid, writeType)]?.ready == false) {
            return CharacteristicWriteResult.Backpressured
        }
        if (appRunning && !answered && characteristic.uuid == GattProfile.RX) {
            answered = true
            val tx = database().services.first { it.uuid == GattProfile.SERVICE }.characteristics.first { it.uuid == GattProfile.TX }
            scope.launch {
                delay(DISCOVERY_MS / 10)
                remoteHello.forEach { characteristicNotifications.emit(CharacteristicNotification(peripheral, tx, it)) }
            }
        }
        writeThrows?.let { writeThrows = null; throw it }
        if (writeInFlightMs > 0) delay(writeInFlightMs)
        return CharacteristicWriteResult.Sent
    }

    /** Every subscription fails with this cause: answered as `Failed`, or thrown when [subscriptionThrows]. */
    var subscriptionFailure: Throwable? = null
    var subscriptionThrows = false

    override suspend fun setNotificationSubscription(
        peripheral: BluetoothPeripheral,
        characteristic: BluetoothCharacteristic,
        enabled: Boolean,
    ): NotificationSubscriptionResult {
        if (!connected) return NotificationSubscriptionResult.Disconnected
        subscriptionFailure?.let { if (subscriptionThrows) throw it else return NotificationSubscriptionResult.Failed(it) }
        if (enabled && helloOnSubscribe && appRunning && characteristic.uuid == GattProfile.TX && !answered) {
            answered = true
            remoteHello.forEach { characteristicNotifications.emit(CharacteristicNotification(peripheral, characteristic, it)) }
            delay(subscribeResultMs)
        }
        return NotificationSubscriptionResult.Updated(enabled)
    }

    override suspend fun notifyCharacteristic(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic, notify: Boolean) = Unit
    override suspend fun indicateCharacteristic(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic, indicate: Boolean) = Unit
    override suspend fun readDescriptor(peripheral: BluetoothPeripheral, characteristic: BluetoothCharacteristic, descriptor: BluetoothCharacteristicDescriptor) = Unit
    override suspend fun writeDescriptor(peripheral: BluetoothPeripheral, descriptor: BluetoothCharacteristicDescriptor, value: ByteArray) = Unit
    override suspend fun changeMTU(peripheral: BluetoothPeripheral, mtuSize: Int) = Unit
    override fun refreshGattCache(peripheral: BluetoothPeripheral) = false
    override suspend fun openL2capChannel(peripheral: BluetoothPeripheral, psm: Int, secure: Boolean): BluetoothSocket = error("no L2CAP")
    override suspend fun createBond(peripheral: BluetoothPeripheral) = Unit
    override suspend fun removeBond(peripheral: BluetoothPeripheral) = Unit

    companion object {
        const val REMOTE = "remote"
        const val CONNECT_MS = 50L
        const val DISCOVERY_MS = 300L
        const val ADVERTISE_MS = 500L
        const val SUBSCRIBE_RESULT_MS = 20L
        val OS_SERVICE: Uuid = Uuid.parse("00001800-0000-1000-8000-00805f9b34fb")
    }
}

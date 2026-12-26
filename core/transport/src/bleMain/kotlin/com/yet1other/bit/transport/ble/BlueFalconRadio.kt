package com.yet1other.bit.transport.ble

import com.yet1other.bit.common.Log
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.transport.DefaultPowerProfiles
import com.yet1other.bit.transport.PowerProfile
import com.yet1other.bit.transport.PowerProfiles
import com.yet1other.bit.transport.RadioPower
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.ScanLoop
import com.yet1other.bit.transport.radio.ScanSettings
import com.yet1other.bit.transport.radio.Sightings
import com.yet1other.bit.transport.radio.WriteResult
import dev.bluefalcon.core.BlueFalconEngine
import dev.bluefalcon.core.BluetoothCharacteristic
import dev.bluefalcon.core.BluetoothManagerState
import dev.bluefalcon.core.BluetoothPeripheral
import dev.bluefalcon.core.BluetoothPeripheralState
import dev.bluefalcon.core.CharacteristicWriteKey
import dev.bluefalcon.core.CharacteristicWriteResult
import dev.bluefalcon.core.CharacteristicWriteType
import dev.bluefalcon.core.ConnectionPriority
import dev.bluefalcon.core.NotificationSubscriptionResult
import dev.bluefalcon.core.ScanConfig
import dev.bluefalcon.core.ScanMode
import dev.bluefalcon.core.ServiceDiscoveryPhase
import dev.bluefalcon.core.ServiceDiscoveryUpdate
import dev.bluefalcon.core.ServiceFilter
import dev.bluefalcon.peripheral.AdvertiseConfig
import dev.bluefalcon.peripheral.AdvertiseMode
import dev.bluefalcon.peripheral.BlueFalconPeripheral
import dev.bluefalcon.peripheral.CharacteristicProperty
import dev.bluefalcon.peripheral.DisconnectResult
import dev.bluefalcon.peripheral.GattCharacteristicConfig
import dev.bluefalcon.peripheral.GattCharacteristicId
import dev.bluefalcon.peripheral.GattCharacteristicWriteBatchRequest
import dev.bluefalcon.peripheral.GattCharacteristicWriteRequest
import dev.bluefalcon.peripheral.GattDescriptorWriteRequest
import dev.bluefalcon.peripheral.GattResponseStatus
import dev.bluefalcon.peripheral.GattServerRequest
import dev.bluefalcon.peripheral.GattServiceConfig
import dev.bluefalcon.peripheral.NotificationResult
import dev.bluefalcon.peripheral.PeripheralConfig
import dev.bluefalcon.peripheral.PeripheralManagerState
import dev.bluefalcon.peripheral.PeripheralSession
import dev.bluefalcon.peripheral.SessionState
import dev.bluefalcon.core.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

/**
 * [BleRadio] over Blue Falcon (ADR-003): the engine for the central role, `BlueFalconPeripheral` for the
 * GATT server. One service, `rx` (write without response, centrals → us) and `tx` (notify, us → centrals),
 * architecture §5.2. Platform callbacks become [RadioEvent]s and nothing else; policy lives in the link manager.
 *
 * Logs carry reasons and sizes only, never a device identifier (architecture §9.2).
 */
class BlueFalconRadio(
    private val engine: BlueFalconEngine,
    private val peripheral: BlueFalconPeripheral,
    private val scope: CoroutineScope,
    /**
     * The engine discovers services by itself after connect (Blue Falcon's Android engine does, its Apple engine
     * does not). Then we wait for that discovery and never start a second one: a second discovery replaces the
     * characteristic objects under us (docs/drafts: the Blue Falcon issue).
     */
    private val engineDiscoversOnConnect: Boolean = false,
    /** The link manager's clock: it compares the times in our events with its own. */
    private val clock: MonotonicClock = SystemClocks.monotonic,
    /**
     * The platform reports a device once per scan (iOS in the background, ADR-041). Then every lost link and every
     * failed connect asks for a fresh scan, or the neighbor is never reported again, and the scan is never refreshed
     * on a timer. False (Android): reports repeat, and the scan is refreshed every 25 min.
     */
    private val reportsOncePerScan: Boolean = false,
    /** The scan follows it; advertising never does (see [PowerProfile.advertisePower]). */
    profiles: PowerProfiles = DefaultPowerProfiles(),
) : BleRadio {

    private val eventChannel = Channel<RadioEvent>(EVENT_BUFFER)
    override val events: Flow<RadioEvent> = eventChannel.consumeAsFlow()

    private val centrals = HashMap<String, CentralConnection>() // guarded by stateLock
    private val sessions = HashMap<String, ServerSession>() // guarded by stateLock
    private val stateLock = Mutex()
    private val peripheralLock = Mutex()
    private val sightings = Sightings(clock) // guarded by sightingsLock
    private val sightingsLock = Mutex()
    private val scanLoop = ScanLoop(
        scope = scope,
        clock = clock,
        profile = profiles.current,
        startEngine = { settings ->
            if (reportsOncePerScan) sightingsLock.withLock { sightings.onFreshScan() }
            runCatching { engine.scan(listOf(ServiceFilter(GattProfile.SERVICE)), settings.toScanConfig()) }
                .onFailure { Log.w(TAG, "scan failed: ${it::class.simpleName}") }
        },
        stopEngine = { runCatching { engine.stopScanning() } },
        refreshMs = if (reportsOncePerScan) null else ScanLoop.REFRESH_MS,
        windowMs = if (reportsOncePerScan) ScanLoop.IOS_WINDOW_MS else ScanLoop.WINDOW_MS,
    )

    @Volatile private var wantAdvertising = false

    /** Bluetooth went off since the server last started: whatever its state says, it must start again. */
    @Volatile private var serverGone = false
    private val restartGuard = Mutex()
    private var lastServerRestartMs: Long? = null // guarded by restartGuard
    private var restartDeferred = false // guarded by restartGuard

    /**
     * GATT server stops so far, and their count at the latest stuck lane (review R9, K8). Written under restartGuard;
     * read without it when a notify starts (review R9 finding 2), hence volatile.
     */
    @Volatile private var serverStops = 0
    private var stopsAtLastStuck = 0

    /** Orders a central's CentralReady before its notifications; taken before stateLock, never inside it. */
    private val centralEmitLock = Mutex()

    private class CentralConnection(var peripheral: BluetoothPeripheral) {
        var ready = false
        var setup: Job? = null

        /** Notifications that came before CentralReady was emitted; null once it was (guarded by centralEmitLock). */
        var early: ArrayList<ByteArray>? = ArrayList()

        // Connection priority (guarded by stateLock): see [traffic].
        var highPriority = false
        var burstStartMs = 0L
        var burstSegments = 0
        var lastTrafficMs = 0L
        var priorityWatch: Job? = null
    }

    private class ServerSession(val session: PeripheralSession) {
        var reportedReady = false

        /** Links reported Ready on this entry so far: a late hang-up answer acts only on the link it was for. */
        var links = 0
        var watch: Job? = null
    }

    init {
        scope.launch {
            var last: Boolean? = null
            engine.managerState.collect { state ->
                val on = state == BluetoothManagerState.Ready
                // Android drops every GATT server when Bluetooth goes off, and Blue Falcon's state still says Running.
                if (!on) serverGone = true
                if (on != last) emit(RadioEvent.AdapterChanged(on))
                last = on
            }
        }
        // Sightings: each advertisement (RSSI update), and each device newly added to Blue Falcon's set. The set
        // keeps devices from earlier scans, an iPhone's old private address included, so re-emitted members are
        // not sightings (device run 2026-12-01: 10 s lost connecting to a stale address after Bluetooth on).
        scope.launch {
            var before = emptySet<String>()
            engine.peripherals.collect { set ->
                val now = set.map { it.uuid }.toSet()
                (now - before).forEach { sighted(it) }
                before = now
            }
        }
        scope.launch { engine.rssiUpdates.collect { (uuid, _) -> sighted(uuid) } }
        scope.launch {
            engine.connectionStateUpdates.collect { update ->
                when (update.state) {
                    BluetoothPeripheralState.Disconnected -> centralGone(update.peripheral.uuid)
                    BluetoothPeripheralState.Connected -> hangUpUnwanted(update.peripheral)
                    else -> Unit
                }
            }
        }
        scope.launch {
            engine.characteristicNotifications.collect { n ->
                if (n.characteristic.uuid == GattProfile.TX) centralNotified(n.peripheral.uuid, n.value)
            }
        }
        scope.launch { peripheral.sessions.collect { onSessions(it) } }
        scope.launch { peripheral.requests.collect { onRequest(it) } }
        scope.launch {
            peripheral.state.collect { state ->
                if (state is PeripheralManagerState.Failed) {
                    Log.w(TAG, "GATT server failed: ${state.cause::class.simpleName}")
                }
            }
        }
    }

    // --- scanning and advertising -----------------------------------------------------------------

    /**
     * Scans for our service. Blue Falcon scans unfiltered at the Android platform level and filters in software (its
     * issue #222): Android may then stop the scan with the screen off and makes it opportunistic after 30 min.
     * [ScanLoop]'s refresh covers the second. For the first, the background profile turns on
     * `ScanConfig.platformServiceFilter` (3.8.2, #349), which adds a platform filter and keeps the one in software.
     * Every start goes through [ScanLoop], never straight to the engine.
     */
    override fun startScan() = scanLoop.start()

    override fun stopScan() = scanLoop.stop()

    override fun startAdvertising() {
        wantAdvertising = true
        scope.launch {
            peripheralLock.withLock {
                if (!wantAdvertising) return@withLock
                val state = peripheral.state.value
                val up = state == PeripheralManagerState.Running || state == PeripheralManagerState.Starting
                if (up && !serverGone) return@withLock
                if (state != PeripheralManagerState.Stopped) stopServer()
                runCatching { peripheral.start(PeripheralConfig(advertiseConfig = advertiseConfig())) }
                    // Only a start with Bluetooth on gives a server; one while it is off must be done again.
                    .onSuccess { if (engine.managerState.value == BluetoothManagerState.Ready) serverGone = false }
                    .onFailure { Log.w(TAG, "advertising failed: ${it::class.simpleName}") }
            }
        }
    }

    override fun stopAdvertising() {
        wantAdvertising = false
        scope.launch {
            peripheralLock.withLock {
                // A start asked for since may have run before this: two launches keep no order.
                if (wantAdvertising) return@withLock
                withTimeoutOrNull(STOP_HANG_UP_WAIT_MS.milliseconds) { hangUpEveryCentral() }
                if (!wantAdvertising) stopServer()
            }
        }
    }

    /**
     * Every stop of the GATT server goes through here, under peripheralLock: it retires the stuck lanes, so a restart
     * planned for them is dropped. It would end the links of the next server ([restartServerSoon]).
     */
    private suspend fun stopServer() {
        runCatching { peripheral.stop() }.onFailure { Log.w(TAG, "GATT server stop failed: ${it::class.simpleName}") }
        if (peripheral.state.value == PeripheralManagerState.Stopped) restartGuard.withLock { serverStops++ }
    }

    /**
     * Before the server stops: closing it does not end its connections, and a central left on it, linked or still
     * setting up, waits for its own timeout (45 s on a Ready link). Also those that connect meanwhile. Each is asked once.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun hangUpEveryCentral() {
        val asked = HashMap<PeripheralSession, Job>()
        peripheral.sessions.transformLatest { current ->
            withContext(NonCancellable) {
                current.filter { it.state.value == SessionState.Active && it !in asked }.forEach { asked[it] = hangUp(it) }
            }
            asked.values.joinAll() // a newer list starts this again, so a held hang-up does not hold back the next one
            emit(Unit)
        }.first()
    }

    private fun advertiseConfig() = AdvertiseConfig(
        serviceUuids = listOf(GattProfile.SERVICE.toString()),
        services = listOf(
            GattServiceConfig(
                uuid = GattProfile.SERVICE.toString(),
                characteristics = listOf(
                    GattCharacteristicConfig(
                        uuid = GattProfile.RX.toString(),
                        properties = setOf(CharacteristicProperty.WRITE_NO_RESPONSE, CharacteristicProperty.WRITE),
                    ),
                    GattCharacteristicConfig(
                        uuid = GattProfile.TX.toString(),
                        properties = setOf(CharacteristicProperty.NOTIFY),
                    ),
                ),
            ),
        ),
        advertiseMode = AdvertiseMode.LowLatency,
    )

    private suspend fun sighted(uuid: String) {
        sightingsLock.withLock { sightings.onAdvertisement(RadioDeviceRef.Remote(uuid)) }.forEach { emit(it) }
    }

    // --- central role ------------------------------------------------------------------------------

    override fun connect(ref: RadioDeviceRef.Remote) {
        scope.launch {
            val target = engine.peripherals.value.firstOrNull { it.uuid == ref.id } ?: engine.retrievePeripheral(ref.id)
            if (target == null) {
                emit(RadioEvent.GattFailed(ref, "unknown device"))
                return@launch
            }
            val connection = CentralConnection(target)
            stateLock.withLock { centrals[ref.id] = connection }
            connection.setup = scope.launch {
                try {
                    val maxSegment = setUpCentral(connection)
                    centralReady(ref, connection, maxSegment)
                } catch (e: Throwable) {
                    // A timeout is a failure; any other cancellation (the link went away) is not reported again.
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    val reason = if (e is ServiceMissing) RadioEvent.GattFailed.SERVICE_MISSING else e::class.simpleName ?: "setup"
                    // The type only: an exception's text can carry the device address (review R6, finding 6).
                    Log.w(TAG, "central setup failed: $reason")
                    stateLock.withLock { centrals.remove(ref.id) }
                    runCatching { engine.disconnect(target) }
                    emit(RadioEvent.GattFailed(ref, reason))
                }
            }
        }
    }

    /** All GATT work before the first frame (architecture §8.1): connect, services, MTU, CCCD. */
    private suspend fun setUpCentral(connection: CentralConnection): Int {
        val p = connection.peripheral
        withTimeout(CONNECT_TIMEOUT_MS.milliseconds) {
            awaitAfter(engine.connectionStateUpdates, trigger = { scope.launch { engine.connect(p, autoConnect = false) } }) {
                it.peripheral.uuid == p.uuid && it.state == BluetoothPeripheralState.Connected
            }
        }
        emit(RadioEvent.CentralConnected(RadioDeviceRef.Remote(p.uuid)))
        return withTimeout(SETUP_TIMEOUT_MS.milliseconds) {
            // Read services from the peripheral object the discovery event carries: the engine updates that one.
            var discovered: BluetoothPeripheral = p
            val finished: (ServiceDiscoveryUpdate) -> Boolean = {
                it.peripheral.uuid == p.uuid && it.phase == ServiceDiscoveryPhase.ServicesDiscovered
            }
            var searched = false
            if (engineDiscoversOnConnect && discovered.services.none { it.uuid == GattProfile.SERVICE }) {
                withTimeoutOrNull(AUTO_DISCOVERY_WAIT_MS.milliseconds) { engine.serviceDiscoveryUpdates.first(finished) }
                    ?.let { discovered = it.peripheral; searched = true }
            }
            if (!searched && discovered.services.none { it.uuid == GattProfile.SERVICE }) {
                discovered = awaitAfter(engine.serviceDiscoveryUpdates, trigger = { engine.discoverServices(p, listOf(GattProfile.SERVICE)) }, predicate = finished).peripheral
            }
            // A finished discovery without our service: the app on that device is not running (killed, not yet
            // relaunched), only its OS answers. Hang up at once; waiting for the setup timeout held the
            // connection 15 s and kept the relaunched app from connecting to us (device run V1 K2b, K7, K8).
            if (discovered.services.none { it.uuid == GattProfile.SERVICE }) throw ServiceMissing()
            var service = discovered.services.first { it.uuid == GattProfile.SERVICE }
            if (service.characteristics.none { it.uuid == GattProfile.TX } || service.characteristics.none { it.uuid == GattProfile.RX }) {
                service = awaitAfter(engine.serviceDiscoveryUpdates, trigger = {
                    engine.discoverCharacteristics(discovered, service, listOf(GattProfile.RX, GattProfile.TX))
                }) {
                    it.peripheral.uuid == p.uuid && it.phase == ServiceDiscoveryPhase.CharacteristicsDiscovered &&
                        it.service?.uuid == GattProfile.SERVICE
                }.service ?: discovered.services.first { it.uuid == GattProfile.SERVICE }
            }
            check(service.characteristics.any { it.uuid == GattProfile.RX } && service.characteristics.any { it.uuid == GattProfile.TX }) {
                "characteristics missing"
            }
            stateLock.withLock { connection.peripheral = discovered }

            // Android starts at 23 and needs a request; Apple negotiates on its own (the call is a query there).
            val key = CharacteristicWriteKey(p.uuid, CharacteristicWriteType.WithoutResponse)
            runCatching { engine.changeMTU(p, REQUESTED_MTU) }
            withTimeoutOrNull(MTU_WAIT_MS.milliseconds) {
                engine.characteristicWriteCapabilities.first { (it[key]?.maximumLength ?: 0) > DEFAULT_ATT_PAYLOAD }
            }

            subscribe(connection)
            stateLock.withLock { connection.ready = true }
            (engine.maximumWriteValueLength(p, CharacteristicWriteType.WithoutResponse) ?: DEFAULT_ATT_PAYLOAD)
                .coerceIn(DEFAULT_ATT_PAYLOAD, MAX_SEGMENT)
        }
    }

    /**
     * Enables notifications on TX. The characteristic is looked up at the moment of use: Android matches it by
     * native identity, and a rediscovery (the remote GATT database changed) replaces the native objects in place.
     * A stale or busy result is retried, the last time after a fresh service discovery.
     */
    private suspend fun subscribe(connection: CentralConnection) {
        var attempt = 0
        while (true) {
            val p = stateLock.withLock { connection.peripheral }
            val tx = current(p, GattProfile.TX) ?: error("tx missing")
            val failure = when (val sub = engine.setNotificationSubscription(p, tx, enabled = true)) {
                is NotificationSubscriptionResult.Updated -> if (sub.enabled) return else "notifications not enabled"
                is NotificationSubscriptionResult.Failed -> "subscription failed: ${sub.cause?.let { it::class.simpleName }}"
                NotificationSubscriptionResult.Disconnected -> error("disconnected")
                NotificationSubscriptionResult.Unsupported -> error("subscription unsupported")
            }
            if (++attempt >= SUBSCRIBE_ATTEMPTS) error(failure)
            Log.d(TAG, "retrying the subscription: $failure")
            if (attempt == SUBSCRIBE_ATTEMPTS - 1) {
                val fresh = awaitAfter(engine.serviceDiscoveryUpdates, trigger = { engine.discoverServices(p, listOf(GattProfile.SERVICE)) }) {
                    it.peripheral.uuid == p.uuid && it.phase == ServiceDiscoveryPhase.ServicesDiscovered &&
                        it.peripheral.services.any { s -> s.uuid == GattProfile.SERVICE }
                }.peripheral
                stateLock.withLock { connection.peripheral = fresh }
            } else {
                delay(SUBSCRIBE_RETRY_MS.milliseconds)
            }
        }
    }

    /**
     * The peer starts its LINK_HELLO when our subscription reaches it, which can be before our setup ends. The link
     * manager is still in GattSetup then and drops a frame (device run V1 B4: a one-sided hello, 8 s lost). So a
     * central's notifications are held until its CentralReady is out, then go in order.
     */
    private suspend fun centralNotified(uuid: String, bytes: ByteArray) = centralEmitLock.withLock {
        val connection = stateLock.withLock { centrals[uuid] } ?: return@withLock
        traffic(connection)
        val early = connection.early
        when {
            early == null -> emit(RadioEvent.SegmentReceived(RadioDeviceRef.Remote(uuid), bytes))
            early.size < MAX_EARLY_SEGMENTS -> early += bytes
            else -> Log.w(TAG, "more than $MAX_EARLY_SEGMENTS notifications before setup ended, dropped one")
        }
    }

    /** Emits CentralReady, then the notifications held until now. Nothing if the connection is already gone. */
    private suspend fun centralReady(ref: RadioDeviceRef.Remote, connection: CentralConnection, maxSegment: Int) =
        centralEmitLock.withLock {
            if (stateLock.withLock { centrals[ref.id] } !== connection) return@withLock
            emit(RadioEvent.CentralReady(ref, maxSegment, clock.nowMs()))
            val early = connection.early.orEmpty()
            connection.early = null
            early.forEach { emit(RadioEvent.SegmentReceived(ref, it)) }
        }

    /**
     * One segment to or from the central [connection]. Android starts a connection at BALANCED (an event every
     * 30-50 ms), which caps the segments per second; the central asks for HIGH (7.5-15 ms) once a burst runs,
     * [PRIORITY_BURST_SEGMENTS] segments within [PRIORITY_BURST_WINDOW_MS], and for BALANCED again after
     * [PRIORITY_IDLE_MS] without a segment (review 2026-12-09, finding 6). A lone keepalive is no burst, nor is the
     * handful of frames every link-up and reconnect sends. Apple
     * ignores the request (a no-op in Blue Falcon's Apple engine); a peripheral cannot ask on either platform.
     * The engine call does not suspend, so it is made under [stateLock], in the order the decisions are taken.
     */
    private suspend fun traffic(connection: CentralConnection) {
        val now = clock.nowMs()
        stateLock.withLock {
            // Only after setup: all GATT work ends before the first frame (architecture §8.1).
            if (!connection.ready || centrals[connection.peripheral.uuid] !== connection) return
            connection.lastTrafficMs = now
            if (connection.highPriority) return
            if (now - connection.burstStartMs > PRIORITY_BURST_WINDOW_MS) {
                connection.burstStartMs = now
                connection.burstSegments = 0
            }
            if (++connection.burstSegments < PRIORITY_BURST_SEGMENTS) return
            connection.highPriority = true
            requestPriority(connection, ConnectionPriority.High)
            connection.priorityWatch = scope.launch { lowerWhenIdle(connection) }
        }
    }

    private suspend fun lowerWhenIdle(connection: CentralConnection) {
        while (true) {
            val leftMs = stateLock.withLock {
                val left = connection.lastTrafficMs + PRIORITY_IDLE_MS - clock.nowMs()
                if (left <= 0) {
                    connection.highPriority = false
                    connection.burstSegments = 0
                    if (centrals[connection.peripheral.uuid] === connection) requestPriority(connection, ConnectionPriority.Balanced)
                }
                left
            }
            if (leftMs <= 0) return
            delay(leftMs.milliseconds)
        }
    }

    /**
     * Never throws: a refused request leaves the parameters as they are. Every request is logged, either way, as
     * [priorityRequestLine] for the device-run scripts (`report.py`).
     */
    private fun requestPriority(connection: CentralConnection, priority: ConnectionPriority) {
        runCatching { engine.requestConnectionPriority(connection.peripheral, priority) }
            .onSuccess { Log.i(TAG, priorityRequestLine(priority, failure = null)) }
            .onFailure { Log.w(TAG, priorityRequestLine(priority, it)) }
    }

    private fun current(p: BluetoothPeripheral, uuid: Uuid): BluetoothCharacteristic? =
        p.services.firstOrNull { it.uuid == GattProfile.SERVICE }?.characteristics?.firstOrNull { it.uuid == uuid }

    /**
     * The engine's connect runs on its own, so it can come up after [disconnect], which found nothing to end and
     * forgot the connection. Nobody waits for it then, and it would stay for as long as the neighbor holds it.
     */
    private suspend fun hangUpUnwanted(peripheral: BluetoothPeripheral) {
        if (stateLock.withLock { peripheral.uuid in centrals }) return
        Log.d(TAG, "a connection nobody waits for came up, hanging up")
        runCatching { engine.disconnect(peripheral) }
    }

    private suspend fun centralGone(uuid: String) {
        val connection = stateLock.withLock { centrals.remove(uuid) } ?: return
        connection.setup?.cancel()
        connection.priorityWatch?.cancel()
        emit(RadioEvent.Disconnected(RadioDeviceRef.Remote(uuid)))
    }

    // --- peripheral role ---------------------------------------------------------------------------

    private suspend fun onSessions(current: Set<PeripheralSession>) {
        val present = current.associateBy { it.id.value }
        val gone = stateLock.withLock { sessions.values.filter { present[it.session.id.value] !== it.session } }
        gone.forEach { serverSessionGone(it) }
        current.forEach { if (it.state.value == SessionState.Active) track(it) }
    }

    /**
     * The entry of [session], with its watch, created on first sight (a session list update or its first write).
     * Android names a session by the central's address, so a central that reconnects from the same address has
     * a new session with the old id: the entry of the old one is ended first, and only an entry's own watch may
     * remove it.
     */
    private suspend fun track(session: PeripheralSession): ServerSession {
        val id = session.id.value
        val entry = ServerSession(session)
        val stale = stateLock.withLock {
            val known = sessions[id]
            if (known?.session === session) return known
            sessions[id] = entry
            known
        }
        stale?.let { serverSessionGone(it) }
        entry.watch = scope.launch {
            // iOS keeps the session of a central across its reconnects and has no disconnect callback for a
            // peripheral: the unsubscribe is the only sign the central is gone, and a new subscribe on the
            // same session is a new link (device run 2026-12-01: no LINK_HELLO after a reconnect).
            launch {
                session.subscriptions.collect { subscribed ->
                    if (TX_ID in subscribed) reportReady(entry) else linkEnded(entry)
                }
            }
            session.state.first { it == SessionState.Closed }
            serverSessionGone(entry)
        }
        return entry
    }

    private suspend fun reportReady(entry: ServerSession) {
        val report = stateLock.withLock {
            !entry.reportedReady && true.also {
                entry.reportedReady = true
                entry.links++
            }
        }
        if (!report) return
        val max = (entry.session.maximumUpdateValueLength.value ?: DEFAULT_ATT_PAYLOAD).coerceIn(DEFAULT_ATT_PAYLOAD, MAX_SEGMENT)
        emit(RadioEvent.PeripheralReady(RadioDeviceRef.Session(entry.session.id.value), max, clock.nowMs()))
    }

    /** The central unsubscribed from TX: its link is over (the session may get a new one later). */
    private suspend fun linkEnded(entry: ServerSession) {
        val wasOpen = stateLock.withLock { entry.reportedReady.also { entry.reportedReady = false } }
        if (wasOpen) emit(RadioEvent.Disconnected(RadioDeviceRef.Session(entry.session.id.value)))
    }

    private suspend fun serverSessionGone(entry: ServerSession) {
        val id = entry.session.id.value
        stateLock.withLock { if (sessions[id] === entry) sessions.remove(id) }
        linkEnded(entry)
        entry.watch?.cancel() // last: this may be the watch itself
    }

    private suspend fun onRequest(request: GattServerRequest) {
        when (request) {
            is GattCharacteristicWriteRequest -> {
                if (request.characteristicId.uuid == GattProfile.RX && !request.preparedWrite) {
                    deliver(request.session, request.value)
                    request.response?.respond(GattResponseStatus.Success)
                } else {
                    request.response?.respond(GattResponseStatus.WriteNotPermitted)
                }
            }
            is GattCharacteristicWriteBatchRequest -> {
                val writes = request.writes
                if (writes.all { it.characteristicId.uuid == GattProfile.RX && it.offset == 0 }) {
                    writes.forEach { deliver(request.session, it.value) }
                    request.response.respond(GattResponseStatus.Success)
                } else {
                    request.response.respond(GattResponseStatus.WriteNotPermitted)
                }
            }
            // The CCCD of `tx`: Android commits the subscription only after a Success answer.
            is GattDescriptorWriteRequest -> request.response?.respond(GattResponseStatus.Success)
            else -> request.response?.respond(GattResponseStatus.RequestNotSupported)
        }
    }

    /** A write may arrive before the subscription update is observed: report Ready first, keep the order. */
    private suspend fun deliver(session: PeripheralSession, bytes: ByteArray) {
        // A write that raced the end of its session (we hung up) must not open a link on a dead session.
        if (session.state.value != SessionState.Active) return
        val entry = track(session)
        // A write from the central proves it is connected now. After a quick reconnect iOS may still show the
        // old subscription state (device run 2026-12-01: the HELLO arrived on a session with no link and got no
        // answer), so the write opens the link even when the subscription flag lags; if the central is not
        // subscribed after all, our HELLO notification fails and the link ends as before.
        reportReady(entry)
        emit(RadioEvent.SegmentReceived(RadioDeviceRef.Session(session.id.value), bytes))
    }

    // --- both roles --------------------------------------------------------------------------------

    override fun disconnect(ref: RadioDeviceRef) {
        scope.launch {
            when (ref) {
                is RadioDeviceRef.Remote -> {
                    val target = stateLock.withLock { centrals[ref.id]?.peripheral }
                        ?: engine.peripherals.value.firstOrNull { it.uuid == ref.id }
                    target?.let { runCatching { engine.disconnect(it) } }
                    // Some stacks never call back for a connect that did not complete.
                    centralGone(ref.id)
                }
                is RadioDeviceRef.Session -> {
                    // As hangUp: where the platform cannot hang up (iOS), keep watching the session.
                    stateLock.withLock { sessions[ref.id]?.session }?.let { hangUp(it) }
                }
            }
        }
    }

    override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult = when (ref) {
        is RadioDeviceRef.Remote -> writeCentral(ref, segment)
        is RadioDeviceRef.Session -> notifySession(ref, segment)
    }

    /** A failed write ends the link (the link manager drops it), so the connection is hung up too. */
    private suspend fun writeCentral(ref: RadioDeviceRef.Remote, segment: ByteArray): WriteResult {
        val connection = stateLock.withLock { centrals[ref.id] } ?: return WriteResult.Disconnected
        if (!stateLock.withLock { connection.ready }) return WriteResult.Disconnected
        traffic(connection)
        val result = tryWriteCentral(ref, connection, segment)
        if (result is WriteResult.Failed) {
            Log.w(TAG, "write failed, hanging up: ${result.reason}")
            val target = stateLock.withLock { connection.peripheral }
            runCatching { engine.disconnect(target) }
            if (stateLock.withLock { centrals[ref.id] === connection }) centralGone(ref.id)
        }
        return result
    }

    /**
     * Waits for write readiness at most [WRITE_WAIT_BUDGET_MS] in all for one segment, then gives up: the link layer
     * treats any result but Sent as the end of the link (review 2026-12-09, finding 4: 20 waits of 5 s held one
     * segment up to 100 s, long after the hop-ack and silence timers above had fired). The budget bounds the waits
     * between calls, not one engine call, which Blue Falcon may itself hold for up to 10 s.
     */
    private suspend fun tryWriteCentral(ref: RadioDeviceRef.Remote, connection: CentralConnection, segment: ByteArray): WriteResult {
        val key = CharacteristicWriteKey(ref.id, CharacteristicWriteType.WithoutResponse)
        val deadline = clock.nowMs() + WRITE_WAIT_BUDGET_MS
        repeat(MAX_WRITE_ATTEMPTS) {
            // Looked up per write for the same reason as in subscribe().
            val peripheral = stateLock.withLock { connection.peripheral }
            val rx = current(peripheral, GattProfile.RX) ?: return WriteResult.Disconnected
            val result = runCatching {
                engine.writeCharacteristic(peripheral, rx, segment, CharacteristicWriteType.WithoutResponse)
            }.getOrElse {
                // A cancelled writer (the link layer dropped the link) is no failed write: no hang-up, and no
                // Disconnected from the dropped writer for the ref its successor now uses (review R5-8). A cancel
                // that is not ours is a failed write.
                if (it is CancellationException) currentCoroutineContext().ensureActive()
                return WriteResult.Failed(it::class.simpleName ?: "write")
            }
            when (result) {
                CharacteristicWriteResult.Sent -> return WriteResult.Sent
                CharacteristicWriteResult.Backpressured -> {
                    val leftMs = deadline - clock.nowMs()
                    if (leftMs <= 0) return backpressured(WRITE_WAIT_BUDGET_MS)
                    // Wakes only when this link's own capability turns ready, so every attempt counts here: a
                    // write refused while the capability already reads ready would otherwise retry at once, hot.
                    withTimeoutOrNull(minOf(leftMs, READY_WAIT_MS).milliseconds) {
                        engine.characteristicWriteCapabilities.first { it[key]?.ready == true }
                    }
                }
                CharacteristicWriteResult.Disconnected -> return WriteResult.Disconnected
                is CharacteristicWriteResult.PayloadTooLarge -> return WriteResult.Failed("payload too large")
                CharacteristicWriteResult.Unsupported -> return WriteResult.Failed("unsupported")
                is CharacteristicWriteResult.Failed -> return WriteResult.Failed("write failed")
            }
        }
        return backpressured(clock.nowMs() - (deadline - WRITE_WAIT_BUDGET_MS))
    }

    private fun backpressured(waitedMs: Long): WriteResult {
        Log.w(TAG, "write not ready after $waitedMs ms, link given up")
        return WriteResult.Failed("backpressured")
    }

    /**
     * Busy waits share one budget per segment, as in [tryWriteCentral], but a longer one: [NOTIFY_WAIT_BUDGET_MS] is
     * above Blue Falcon's own 10 s notification deadline, so a lane that never completes ends in its own failure
     * ("notification lane stuck", server restart) on this connection, not in a plain Busy give-up that costs one
     * more reconnect (radio engineer's review of PR #3).
     */
    private suspend fun notifySession(ref: RadioDeviceRef.Session, segment: ByteArray): WriteResult {
        val session = stateLock.withLock { sessions[ref.id]?.session } ?: return WriteResult.Disconnected
        val stopsAtStart = serverStops // a stop after this retires the lane this notify may strand (review R9, finding 2)
        var waitedForSubscription = false
        val deadline = clock.nowMs() + NOTIFY_WAIT_BUDGET_MS
        var timeouts = 0
        while (timeouts < MAX_WRITE_ATTEMPTS) {
            val epoch = peripheral.notificationReadinessState.value
            when (val result = runCatching { session.notify(TX_ID, segment) }.getOrElse {
                if (it is CancellationException) currentCoroutineContext().ensureActive()
                Log.w(TAG, "notify threw, hung up: ${it::class.simpleName}")
                hangUp(session) // as for NotificationResult.Failed: the central reconnects (review R5-9)
                return WriteResult.Failed(it::class.simpleName ?: "notify")
            }) {
                NotificationResult.Sent -> return WriteResult.Sent
                NotificationResult.Busy -> {
                    val leftMs = deadline - clock.nowMs()
                    if (leftMs <= 0) {
                        Log.w(TAG, "notify busy for $NOTIFY_WAIT_BUDGET_MS ms, hung up")
                        hangUp(session)
                        return WriteResult.Failed("busy")
                    }
                    // Any connection's readiness change wakes this wait; only a real timeout counts toward the cap,
                    // so several connected centrals cannot use up the attempts of a busy one within a second or two.
                    val woke = withTimeoutOrNull(minOf(leftMs, READY_WAIT_MS).milliseconds) {
                        peripheral.notificationReadinessState.first { it != epoch }
                    } != null
                    if (!woke) timeouts++
                }
                NotificationResult.Disconnected -> return WriteResult.Disconnected
                NotificationResult.Unsupported -> {
                    // Not subscribed (yet): a write opened the link before the subscription reached us (deliver).
                    // iOS shows a central's subscription late after a quick reconnect (device run 2026-12-01), so
                    // wait for it once and try again. Without it, end the link; see hangUp for iOS.
                    val subscribed = !waitedForSubscription && withTimeoutOrNull(SUBSCRIPTION_WAIT_MS.milliseconds) {
                        session.subscriptions.first { TX_ID in it }
                    } != null
                    waitedForSubscription = true
                    if (!subscribed) {
                        Log.w(TAG, "notify unsupported, no subscription after ${SUBSCRIPTION_WAIT_MS} ms, hung up")
                        hangUp(session)
                        return WriteResult.Failed("unsupported")
                    }
                }
                is NotificationResult.Failed -> {
                    // Any failure ends the link: hang up, so the central reconnects instead of waiting for silence.
                    hangUp(session)
                    if (strandedNotification(result.cause)) {
                        Log.w(TAG, "notification lane stuck")
                        restartServerSoon(stopsAtStart)
                    } else {
                        Log.w(TAG, "notify failed, hung up: ${result.cause::class.simpleName}")
                    }
                    return WriteResult.Disconnected
                }
            }
        }
        Log.w(TAG, "notify timed out $MAX_WRITE_ATTEMPTS times, hung up")
        hangUp(session)
        return WriteResult.Failed("busy")
    }

    /**
     * Blue Falcon 3.8.1 on Android tracks one notification completion per central address and keeps it when the
     * connection drops before Android reports it sent. Every later notification to that address fails with
     * `AndroidNotificationCompletionAmbiguousException`, on every new connection from it, until the GATT server
     * stops (docs/drafts/blue-falcon-issue-stranded-notification.md). A central killed in the middle of our
     * notifications and relaunched keeps its address, so it got no LINK_HELLO from us on any reconnect
     * (device run V1 K3: 25 s, until its address rotated).
     */
    private fun strandedNotification(cause: Throwable): Boolean =
        cause::class.simpleName == "AndroidNotificationCompletionAmbiguousException" ||
            cause.message?.contains("retire the ambiguous native callback lane") == true

    /**
     * Ends our side of [session]'s link at once, and asks the platform to drop the connection so the central
     * reconnects. Blue Falcon 3.8.2 (#351) answers on Android only once the connection closed, or Failed after 5 s
     * when another GATT server (GMS) holds it; nothing waits for that answer, it runs in the radio scope (returned,
     * for [restartServer]). Apple cannot hang up (Unsupported): the entry and its watch stay with only the link
     * ended, so a later subscription on the same session opens a new link. The answer acts only on the link it was
     * issued for, compared by identity: a newer link on the same session, or a newer session from the same address,
     * is left alone (review R7; the connection generation in RadioDeviceRef is M3's).
     */
    private suspend fun hangUp(session: PeripheralSession): Job {
        val issued = stateLock.withLock { sessions[session.id.value]?.takeIf { it.session === session }?.let { it to it.links } }
        val request = scope.launch {
            val result = try {
                session.disconnect()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                DisconnectResult.Failed(e)
            }
            when (result) {
                is DisconnectResult.Failed -> Log.w(TAG, "hang-up not confirmed: ${result.cause::class.simpleName}")
                DisconnectResult.Disconnected, DisconnectResult.AlreadyDisconnected -> {
                    val (entry, links) = issued ?: return@launch
                    val same = stateLock.withLock { sessions[entry.session.id.value] === entry && entry.links == links }
                    if (same) serverSessionGone(entry)
                }
                DisconnectResult.Unsupported -> Unit
            }
        }
        issued?.let { linkEnded(it.first) }
        return request
    }

    /**
     * Restarts the GATT server, the only way Blue Falcon retires a stuck lane: at most one restart at a time and
     * one per [MIN_RESTART_INTERVAL_MS] (every restart ends every link). A stuck lane inside that window is hung up
     * now and gets one restart at the end of the window, so its central does not depend on its own backoff. That
     * planned restart is dropped when a stop since the latest stuck lane retired it: a lane that got stuck while the
     * previous restart was still hanging up is gone with that restart's stop, and the restart would only end the
     * links that recovered through it (device run V3 K8: two ends of a healthy session at +25.8 s and +30.8 s).
     */
    private suspend fun restartServerSoon(stopsAtStart: Int) {
        val now = clock.nowMs()
        val waitMs = restartGuard.withLock {
            // The lane got stuck on a server that has been stopped since: that stop retired it (review R9, finding 2).
            if (serverStops != stopsAtStart) return@withLock -1L
            stopsAtLastStuck = serverStops
            val last = lastServerRestartMs
            when {
                last == null || now - last >= MIN_RESTART_INTERVAL_MS -> 0L.also { lastServerRestartMs = now }
                restartDeferred -> null
                else -> (last + MIN_RESTART_INTERVAL_MS - now).also { restartDeferred = true }
            }
        }
        when (waitMs) {
            -1L -> Log.w(TAG, "notification lane stuck on a server stopped since, hung up only")
            null -> Log.w(TAG, "GATT server restart already planned, hung up only")
            0L -> scope.launch { restartServer() }
            else -> {
                Log.w(TAG, "GATT server restarted less than ${MIN_RESTART_INTERVAL_MS / 1_000} s ago, restart in $waitMs ms")
                scope.launch {
                    delay(waitMs.milliseconds)
                    val retired = restartGuard.withLock {
                        restartDeferred = false
                        (serverStops != stopsAtLastStuck).also { if (!it) lastServerRestartMs = clock.nowMs() }
                    }
                    if (retired) {
                        Log.w(TAG, "planned GATT server restart dropped: a stop since the last stuck lane retired it")
                    } else if (engine.managerState.value != BluetoothManagerState.Ready) {
                        // Bluetooth went off meanwhile: the restart would fail, and Bluetooth on starts the server anew.
                        Log.w(TAG, "Bluetooth is off, planned GATT server restart skipped")
                    } else {
                        restartServer()
                    }
                }
            }
        }
    }

    /**
     * Hangs up every central first: closing the server does not end their connections, and a central left on a
     * closed server keeps a dead Ready link until its silence timeout (45 s). Then stops and starts the server,
     * retrying: a failed stop leaves Blue Falcon Failed, and only a stop gets it back to Stopped.
     */
    private suspend fun restartServer() = peripheralLock.withLock {
        if (!wantAdvertising) return@withLock
        Log.w(TAG, "restarting the GATT server")
        // In parallel and capped: a held hang-up answers only after 5 s (Blue Falcon 3.8.2, #351).
        val hangUps = peripheral.sessions.value.filter { it.state.value == SessionState.Active }.map { hangUp(it) }
        withTimeoutOrNull(HANG_UP_WAIT_MS.milliseconds) { hangUps.joinAll() }
        repeat(RESTART_ATTEMPTS) {
            if (!wantAdvertising) return@withLock
            stopServer()
            if (peripheral.state.value == PeripheralManagerState.Stopped) {
                runCatching { peripheral.start(PeripheralConfig(advertiseConfig = advertiseConfig())) }
                    .onSuccess { return@withLock }
                    .onFailure { Log.w(TAG, "GATT server start failed: ${it::class.simpleName}") }
            }
            delay(RESTART_RETRY_MS.milliseconds)
        }
        Log.e(TAG, "GATT server restart failed $RESTART_ATTEMPTS times; advertising is off")
    }

    private suspend fun emit(event: RadioEvent) {
        eventChannel.send(event)
        // After the send, so the next Advertised follows the loss.
        when (event) {
            is RadioEvent.Disconnected -> sightingsLock.withLock { sightings.onLinkLost(event.ref) }
            is RadioEvent.GattFailed -> sightingsLock.withLock { sightings.onLinkLost(event.ref) }
            is RadioEvent.AdapterChanged -> sightingsLock.withLock { sightings.onAdapterChanged() }
            else -> Unit
        }
        // Also after the send: the link manager must know of the loss before the fresh scan reports the device.
        if (reportsOncePerScan && (event is RadioEvent.Disconnected || event is RadioEvent.GattFailed)) scanLoop.restart()
    }

    /** Subscribes to [flow] before [trigger] runs, so a fast callback cannot be missed. */
    private suspend fun <T> awaitAfter(flow: Flow<T>, trigger: suspend () -> Unit, predicate: (T) -> Boolean): T =
        coroutineScope {
            val waiter = async(start = CoroutineStart.UNDISPATCHED) { flow.first(predicate) }
            trigger()
            waiter.await()
        }

    /** The connected device's GATT database lacks our service: its app is not running. */
    private class ServiceMissing : IllegalStateException("service missing")

    private companion object {
        const val TAG = "BleRadio"
        const val EVENT_BUFFER = 1_024
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val SETUP_TIMEOUT_MS = 15_000L
        const val MTU_WAIT_MS = 2_000L
        const val AUTO_DISCOVERY_WAIT_MS = 5_000L
        const val SUBSCRIBE_ATTEMPTS = 4
        const val SUBSCRIBE_RETRY_MS = 300L
        const val READY_WAIT_MS = 5_000L
        /**
         * Attempts per segment: every attempt on a central write, only timed-out waits on a notification (whose wait
         * wakes on any connection's readiness). A backstop; the budgets below normally end the wait first.
         */
        const val MAX_WRITE_ATTEMPTS = 20

        /**
         * All the waiting one segment may do (tune; the review asked for 5-10 s). A connection event comes every
         * 7.5-50 ms, so a segment still not ready after 8 s means the link is stuck, not slow.
         */
        const val WRITE_WAIT_BUDGET_MS = 8_000L

        /** Above Blue Falcon 3.8.1's 10 s deadline for one notification on Android (`operationTimeout`). */
        const val NOTIFY_WAIT_BUDGET_MS = 10_500L
        const val REQUESTED_MTU = 517
        const val DEFAULT_ATT_PAYLOAD = 20
        const val MAX_SEGMENT = 512
        const val MIN_RESTART_INTERVAL_MS = 10_000L

        /** How long a GATT server restart waits for its hang-ups, all together (Blue Falcon's own cap is 5 s each). */
        const val HANG_UP_WAIT_MS = 5_000L

        /** A stop waits less than a restart: we go on advertising meanwhile. An answer that comes takes far less. */
        const val STOP_HANG_UP_WAIT_MS = 500L
        const val RESTART_ATTEMPTS = 3
        const val RESTART_RETRY_MS = 1_000L
        const val MAX_EARLY_SEGMENTS = 32
        const val SUBSCRIPTION_WAIT_MS = 1_000L
        /** Above what a link-up sends on its own (LINK_HELLO, a keepalive at link-up, the first acks). */
        const val PRIORITY_BURST_SEGMENTS = 6
        const val PRIORITY_BURST_WINDOW_MS = 1_000L
        const val PRIORITY_IDLE_MS = 5_000L
        val TX_ID = GattCharacteristicId(GattProfile.TX)
    }
}

internal fun ScanSettings.toScanConfig() = ScanConfig(
    mode = when (power) {
        RadioPower.LowLatency -> ScanMode.LowLatency
        RadioPower.Balanced -> ScanMode.Balanced
        RadioPower.LowPower -> ScanMode.LowPower
    },
    allowDuplicates = true,
    platformServiceFilter = platformFilter,
)

/**
 * The log line of one connection priority request, in a fixed format for the device-run scripts (`report.py`):
 * `priority request <HIGH|BALANCED|LOW> call=<ok|threw> [error=<class>]`. No device address: device identifiers are
 * never logged.
 * `call=ok` only says that Blue Falcon's call returned: 3.8.1 drops Android's own answer
 * (`BluetoothGatt.requestConnectionPriority`), so it says neither that Android took the request nor that the
 * connection interval changed. Android's own log, or the throughput, shows that.
 */
internal fun priorityRequestLine(priority: ConnectionPriority, failure: Throwable?): String {
    val call = if (failure == null) "call=ok" else "call=threw error=${failure::class.simpleName}"
    return "priority request ${priority.name.uppercase()} $call"
}

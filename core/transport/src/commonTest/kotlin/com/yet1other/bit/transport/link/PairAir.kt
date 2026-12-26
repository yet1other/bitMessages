package com.yet1other.bit.transport.link

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.InboundFrame
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.SendResult
import com.yet1other.bit.transport.TrafficClass
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel as KChannel

/**
 * Two phones on one simulated GATT connection, at the [com.yet1other.bit.transport.radio.BleRadio] level, each under
 * a real [DefaultLinkManager] (virtual time of [scope]). Only the central scans and only the peripheral advertises.
 * What the radios do on a hang-up is set per side ([Hold]), to model V2 D6 (Android's `cancelConnection` held by
 * another GATT server) and iOS (a peripheral cannot hang up and is not told that its central left).
 */
internal class PairAir(private val scope: CoroutineScope, private val now: () -> Long) {

    /** What a hang-up from this side does. */
    enum class Hold {
        /** The connection closes; both sides are told (the peripheral only if [Radio.toldOfCentralDisconnect]). */
        None,

        /**
         * Blue Falcon on Android when another GATT server holds the link (V2 D6): this side reports Disconnected,
         * the connection stays, and the central's next write opens the session again (PeripheralReady first).
         */
        Retrack,

        /** Nothing happens and nothing is reported (the worst case: a held hang-up the radio says nothing about). */
        Silent,
    }

    /** One-way delay of every write. */
    var latencyMs = 10L

    /** The connection is up and takes writes, but nothing arrives on either side (the PR #5 run, observation 2). */
    var stalled = false

    val central = Radio("central", isCentral = true)
    val peripheral = Radio("peripheral", isCentral = false)
    private var connection: Connection? = null

    /** New GATT connections the central opened (a reconnect over a held connection does not count). */
    var connects = 0
        private set

    private class Connection {
        var open = true
        var peripheralReported = true
        var lastToPeripheral = 0L
        var lastToCentral = 0L
    }

    inner class Radio(val name: String, private val isCentral: Boolean) : BleRadio {
        private val channel = KChannel<RadioEvent>(KChannel.UNLIMITED)
        override val events: Flow<RadioEvent> = channel.receiveAsFlow()
        var hold = Hold.None

        /** False = an iOS peripheral: not told when its central's connection drops. */
        var toldOfCentralDisconnect = true

        /** Time one write takes. */
        var writeMs = 8L

        /** Time the radio takes to report a write done after its segment left. */
        var reportMs = 0L
        private var advertising = false
        private var scan: Job? = null
        private val segment = 182

        init {
            deliver(RadioEvent.AdapterChanged(true))
        }

        fun deliver(event: RadioEvent) {
            channel.trySend(event)
        }

        private val sessionRef = RadioDeviceRef.Session("central-session")
        private val remoteRef = RadioDeviceRef.Remote("peripheral-address")

        override fun startScan() {
            if (!isCentral || scan?.isActive == true) return
            scan = scope.launch {
                while (isActive) {
                    if (peripheral.advertising) deliver(RadioEvent.Discovered(remoteRef))
                    delay(1_000)
                }
            }
        }

        override fun stopScan() {
            scan?.cancel()
        }

        override fun startAdvertising() {
            if (!isCentral) advertising = true
        }

        override fun stopAdvertising() {
            advertising = false
        }

        override fun connect(ref: RadioDeviceRef.Remote) {
            scope.launch {
                delay(50)
                val held = connection?.takeIf { it.open }
                if (held == null) {
                    connection = Connection()
                    connects++
                }
                deliver(RadioEvent.CentralConnected(ref))
                delay(100)
                if (held == null) peripheral.deliver(RadioEvent.PeripheralReady(sessionRef, segment))
                deliver(RadioEvent.CentralReady(ref, segment))
            }
        }

        override fun disconnect(ref: RadioDeviceRef) {
            scope.launch {
                delay(1)
                val c = connection?.takeIf { it.open } ?: return@launch
                when (hold) {
                    Hold.None -> close(c)
                    Hold.Silent -> Unit
                    Hold.Retrack -> if (!isCentral && c.peripheralReported) {
                        c.peripheralReported = false
                        deliver(RadioEvent.Disconnected(sessionRef))
                    }
                }
            }
        }

        private fun close(c: Connection) {
            c.open = false
            central.deliver(RadioEvent.Disconnected(remoteRef))
            if (peripheral.toldOfCentralDisconnect && c.peripheralReported) peripheral.deliver(RadioEvent.Disconnected(sessionRef))
        }

        /** A sleeping phone: the delay of each write, in turn, instead of [writeMs]. */
        var wakeDelays: List<Long>? = null

        /** Segments of this side that the air loses, though the write reports them sent. */
        var loses: (ByteArray) -> Boolean = { false }

        /** Segments this side wrote. */
        var writes = 0
            private set

        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult {
            writes++
            delay(wakeDelays?.let { it[writes % it.size] } ?: writeMs) // one connection event per write
            val c = connection?.takeIf { it.open }
                ?: return if (!isCentral && !toldOfCentralDisconnect) WriteResult.Sent else WriteResult.Disconnected
            val arrival: Long
            if (isCentral) {
                arrival = maxOf(now() + latencyMs, c.lastToPeripheral).also { c.lastToPeripheral = it }
            } else {
                arrival = maxOf(now() + latencyMs, c.lastToCentral).also { c.lastToCentral = it }
            }
            val bytes = segment.copyOf()
            scope.launch {
                delay(arrival - now())
                if (!c.open || stalled || loses(bytes)) return@launch
                if (isCentral) {
                    if (!c.peripheralReported) {
                        // Blue Falcon re-tracks a session that writes again (BlueFalconRadio.deliver).
                        c.peripheralReported = true
                        peripheral.deliver(RadioEvent.PeripheralReady(sessionRef, 182))
                    }
                    peripheral.deliver(RadioEvent.SegmentReceived(sessionRef, bytes))
                } else {
                    central.deliver(RadioEvent.SegmentReceived(remoteRef, bytes))
                }
            }
            delay(reportMs)
            return WriteResult.Sent
        }
    }

    /** A phone: [radio] under a link manager, with what it received. */
    inner class Phone(val radio: Radio, self: PeerId, limits: LinkLimits = LinkLimits()) {
        val links = DefaultLinkManager(self, radio, scope, MonotonicClock(now), counting(tag = self.value.toByte()), limits, bootClock = MonotonicClock(now))
        val inbound = ArrayList<Pair<Long, InboundFrame>>()

        init {
            scope.launch { links.inbound.collect { inbound += now() to it } }
            links.start()
        }

        fun ready(): LinkId? = links.links.value.keys.singleOrNull()

        /** Sends a mesh frame on the Ready link every [periodMs], numbering them from 0. Returns how many went out. */
        fun sendEvery(periodMs: Long): () -> Int {
            var sent = 0
            scope.launch {
                while (isActive) {
                    val link = ready()
                    if (link != null && links.send(link, Channel.Mesh, frame(sent), TrafficClass.Directed) == SendResult.Queued) sent++
                    delay(periodMs)
                }
            }
            return { sent }
        }
    }

    companion object {
        /** Frame number [n] in its first two bytes, [size] bytes in all. */
        fun frame(n: Int, size: Int = 60) = ByteArray(size) { (n shr 8).toByte() }.also { it[0] = n.toByte(); it[1] = (n shr 8).toByte() }

        /** Distinct nonces for each new link and phone (a constant source would make every HELLO look the same). */
        private fun counting(tag: Byte): RandomBytes {
            var n = 0
            return RandomBytes { size -> ByteArray(size) { i -> if (i < 4) (n shr (8 * i)).toByte() else tag }.also { n++ } }
        }
    }
}

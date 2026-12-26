package com.yet1other.bit.wipe

import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * The one platform radio, handed to the graph as a generation that the emergency wipe can switch off (step 1 of
 * architecture §6.6). The stop of the mesh cannot do that: it closes links in turn and does not say when the radio is
 * silent, so it only comes after ([MeshSwitch]).
 *
 * [fence] stops scanning and advertising, disconnects every link of the current generation, and from then on drops
 * its commands and events, so the runtime of the wiped identity can neither send nor receive. On iOS, [next] makes
 * a new generation for the graph built after the wipe; the platform radio's events are collected once (Blue Falcon's
 * flow allows one collector) and go to the current generation only.
 *
 * The platform radio is made on first use, as before: a launch over a newer database never makes one.
 */
internal class RadioSwitch(create: () -> BleRadio, private val scope: CoroutineScope) {

    private val platform = lazy {
        create().also { radio -> scope.launch { radio.events.collect { generation.value.deliver(it) } } }
    }
    private val generation = MutableStateFlow(Generation())

    /** What the graph gets as its [BleRadio]. */
    fun current(): BleRadio = generation.value

    /** Switches the current generation off for good. Safe to repeat. */
    fun fence() = generation.value.fence()

    /** The current generation is fenced and a new one takes its place. */
    fun next(): BleRadio {
        fence()
        return Generation().also { generation.value = it }
    }

    private inner class Generation : BleRadio {
        @Volatile
        private var fenced = false
        private val inbox = Channel<RadioEvent>(Channel.UNLIMITED)

        /** Links this generation opened or accepted and has not seen close: the ones a fence disconnects. */
        private val links = MutableStateFlow(emptySet<RadioDeviceRef>())

        override val events: Flow<RadioEvent> = flow {
            platform.value
            // An event the old runtime had already taken from the inbox when the fence came is not handed over either.
            emitAll(inbox.receiveAsFlow().filter { !fenced })
        }

        fun deliver(event: RadioEvent) {
            if (fenced) return
            val opened = when (event) {
                is RadioEvent.CentralConnected -> event.ref
                is RadioEvent.PeripheralReady -> event.ref
                else -> null
            }
            when {
                opened != null -> links.update { it + opened }
                event is RadioEvent.Disconnected -> links.update { it - event.ref }
            }
            // A link that opened while the fence ran, after it had disconnected the ones it knew: closed here.
            if (opened != null && fenced) runCatching { platform.value.disconnect(opened) }
            inbox.trySend(event)
        }

        fun fence() {
            if (fenced) return
            fenced = true
            // cancel, not close: the events already buffered for the old runtime are dropped, not handed over.
            inbox.cancel()
            if (!platform.isInitialized()) return
            val radio = platform.value
            runCatching { radio.stopScan() }
            runCatching { radio.stopAdvertising() }
            links.getAndUpdate { emptySet() }.forEach { runCatching { radio.disconnect(it) } }
        }

        /**
         * Runs [act] unless the generation is fenced, then [undo] if the fence came while [act] ran (another thread
         * can fence between the check and the act): a scan, an advert or a link that a racing command started does
         * not outlive the fence (review of PR 13, finding 2).
         */
        private inline fun command(act: BleRadio.() -> Unit, undo: BleRadio.() -> Unit = {}) {
            if (fenced) return
            val radio = platform.value
            radio.act()
            if (fenced) runCatching { radio.undo() }
        }

        override fun startScan() = command(act = { startScan() }, undo = { stopScan() })
        override fun stopScan() = command(act = { stopScan() })
        override fun startAdvertising() = command(act = { startAdvertising() }, undo = { stopAdvertising() })
        override fun stopAdvertising() = command(act = { stopAdvertising() })

        override fun connect(ref: RadioDeviceRef.Remote) {
            // Tracked before the act, so a fence that runs during it disconnects the link too.
            if (!fenced) links.update { it + ref }
            command(act = { connect(ref) }, undo = { disconnect(ref) })
        }

        override fun disconnect(ref: RadioDeviceRef) = command(act = { disconnect(ref) })

        /** A write that passed the check just before a fence sends at most one segment, on a link the fence closes. */
        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult =
            if (fenced) WriteResult.Disconnected else platform.value.write(ref, segment)
    }
}

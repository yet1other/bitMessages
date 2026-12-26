package com.yet1other.bit.transport.link

import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkRole
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.CloseReason
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.radio.RadioDeviceRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkReducerTest {

    private val low = PeerId(0x0100000000000000)
    private val high = PeerId(-0x0100000000000000) // 0xFF00…: above `low` in unsigned byte order
    private val remote = RadioDeviceRef.Remote("remote-1")
    private val session = RadioDeviceRef.Session("session-1")
    private val reducer = LinkReducer()

    private class Run(val reducer: LinkReducer, var state: LinkManagerState) {
        val effects = mutableListOf<LinkEffect>()
        fun on(vararg events: LinkEvent) = apply {
            events.forEach { e -> reducer.reduce(state, e).also { state = it.state; effects += it.effects } }
        }
        fun take(): List<LinkEffect> = effects.toList().also { effects.clear() }
    }

    private fun run(self: PeerId = low) = Run(reducer, LinkManagerState(self = self))

    /** The random bytes that come with the events. */
    private val own = List(16) { 0x40.toByte() }

    private fun centralReady(ref: RadioDeviceRef.Remote, maxSegment: Int) = LinkEvent.CentralReady(ref, maxSegment, own)
    private fun peripheralReady(ref: RadioDeviceRef.Session, maxSegment: Int) = LinkEvent.PeripheralReady(ref, maxSegment, own)
    private fun peerFrame(ref: RadioDeviceRef) = LinkEvent.PeerFrame(ref, own)
    private fun control(ref: RadioDeviceRef, frame: ControlFrame) = LinkEvent.Control(ref, frame, own)
    private fun openLink(link: LinkId, ref: RadioDeviceRef, maxSegment: Int) = LinkEffect.OpenLink(link, ref, maxSegment, own)

    private fun hello(from: PeerId, min: Int = 1, max: Int = 1, nonce: Byte = 0) =
        ControlFrame.Hello(min, max, from, ByteArray(16) { nonce }, 0, 2048)

    private fun Run.readyCentral(ref: RadioDeviceRef.Remote = remote, neighbor: PeerId = high) = on(
        LinkEvent.Discovered(ref, 0),
        LinkEvent.CentralConnected(ref),
        centralReady(ref, 180),
        control(ref, hello(neighbor)),
    )

    @Test
    fun startScansAndAdvertisesOnceTheAdapterIsOn() {
        val r = run().on(LinkEvent.Start)
        assertEquals(emptyList(), r.take(), "adapter still off")

        r.on(LinkEvent.AdapterChanged(true))
        assertEquals(listOf(LinkEffect.StartAdvertising, LinkEffect.StartScan), r.take())
    }

    @Test
    fun discoveredToReadyAsCentral() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).also { it.take() }

        r.on(LinkEvent.Discovered(remote, 0))
        val id = LinkId(1)
        assertEquals(LinkPhase.Connecting, r.state.links.getValue(id).phase)
        assertEquals(
            listOf(LinkEffect.Connect(remote), LinkEffect.StartTimer(LinkTimer.ConnectTimeout(id), 10_000)),
            r.take(),
        )

        r.on(LinkEvent.CentralConnected(remote))
        assertEquals(LinkPhase.GattSetup, r.state.links.getValue(id).phase)

        r.on(centralReady(remote, 180))
        assertEquals(LinkPhase.Hello, r.state.links.getValue(id).phase)
        assertTrue(openLink(id, remote, 180) in r.take(), "writer opens and sends our hello")

        r.on(control(remote, hello(high)))
        val link = r.state.links.getValue(id)
        assertEquals(LinkPhase.Ready, link.phase)
        assertEquals(high, link.neighbor)
        assertEquals(high, r.state.readyLinks.getValue(id).neighborHint)
        assertEquals(high, r.state.knownPeer[remote])
    }

    @Test
    fun peripheralLinkStartsAtHello() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).also { it.take() }

        r.on(peripheralReady(session, 100), control(session, hello(high)))

        val link = r.state.links.values.single()
        assertEquals(LinkRole.Peripheral, link.role)
        assertEquals(LinkPhase.Ready, link.phase)
    }

    @Test
    fun aDiscoveredDeviceIsNotConnectedTwice() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true))

        r.on(LinkEvent.Discovered(remote, 0), LinkEvent.Discovered(remote, 1))

        assertEquals(1, r.state.links.size)
    }

    @Test
    fun theCentralBudgetLimitsNewLinks() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true))

        r.on(LinkEvent.Discovered(remote, 0), LinkEvent.Discovered(RadioDeviceRef.Remote("other"), 0))

        assertEquals(1, r.state.links.size, "M1 budget: one central link")
    }

    @Test
    fun aNewHelloOnAReadyLinkIsANewLinkAndIsAnswered() {
        // The central reconnected over the same session before this peripheral saw it leave (iOS): its new
        // LINK_HELLO must get our HELLO back, or it hangs up after 5 s.
        val p = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        val session = RadioDeviceRef.Session("H-central")
        p.on(peripheralReady(session, 100), control(session, hello(high, nonce = 1))).take()
        val stale = p.state.linkFor(session)!!

        p.on(control(session, hello(high, nonce = 2)))

        val fresh = p.state.linkFor(session)!!
        assertTrue(fresh.id != stale.id)
        assertEquals(1, p.state.links.size, "the stale link is gone")
        val effects = p.take()
        assertTrue(LinkEffect.DropLink(stale.id) in effects)
        assertTrue(effects.any { it is LinkEffect.OpenLink && it.link == fresh.id }, "our HELLO goes out on the new link")

        p.on(control(session, hello(high, nonce = 2)))
        assertEquals(fresh.id, p.state.linkFor(session)!!.id, "the same HELLO again changes nothing")
    }

    // --- ADR-031, B1: the confirmed reopen ---------------------------------------------------------------------

    private fun reopenedPeripheral(): Pair<Run, LinkId> {
        val p = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        p.on(peripheralReady(session, 100), control(session, hello(high, nonce = 1)))
        p.on(control(session, hello(high, nonce = 2)))
        return p to p.state.linkFor(session)!!.id
    }

    @Test
    fun aReopenedLinkWaitsInHelloWithItsHelloTimeout() {
        val (p, fresh) = reopenedPeripheral()

        val link = p.state.links.getValue(fresh)
        assertEquals(LinkPhase.Hello, link.phase, "Ready only on the neighbor's next frame")
        assertEquals(high, link.neighbor)
        assertTrue(LinkEffect.StartTimer(LinkTimer.HelloTimeout(fresh), 5_000) in p.take())
        assertTrue(p.state.readyLinks.isEmpty())
    }

    @Test
    fun theNeighborsNextFrameMakesAReopenedLinkReady() {
        for (proof in listOf(control(session, ControlFrame.KeepAlive), peerFrame(session))) {
            val (p, fresh) = reopenedPeripheral()
            p.take()

            p.on(proof)

            assertEquals(LinkPhase.Ready, p.state.links.getValue(fresh).phase, "$proof")
            val effects = p.take()
            assertTrue(LinkEffect.CancelTimer(LinkTimer.HelloTimeout(fresh)) in effects, "$proof")
            assertTrue(LinkEffect.SendKeepAlive(fresh) in effects, "$proof: our KEEPALIVE at Ready")
        }
    }

    @Test
    fun aReopenedLinkWithoutProofTimesOutAndBacksOff() {
        val c = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        c.readyCentral(remote, neighbor = high)
        c.on(control(remote, hello(high, nonce = 5)))
        val fresh = c.state.linkFor(remote)!!.id
        c.take()

        c.on(LinkEvent.Timer(LinkTimer.HelloTimeout(fresh), 5_000))

        assertNull(c.state.linkFor(remote))
        val effects = c.take()
        assertTrue(LinkEffect.Disconnect(remote) in effects)
        assertTrue(effects.any { it is LinkEffect.StartTimer && it.timer is LinkTimer.BackoffDone }, "a central backs off: $effects")
    }

    @Test
    fun theDuplicateRuleRunsWhenAReopenedLinkGoesReady() {
        // Low (self) gets reopened by High on its peripheral link, and meanwhile its own central link to High is
        // Ready. When the reopened link is confirmed, the tie-break keeps the central link (Low is the central).
        val (q, _) = reopenedPeripheral()
        q.readyCentral(remote, neighbor = high)
        assertEquals(LinkPhase.Ready, q.state.linkFor(remote)!!.phase)
        q.take()

        q.on(peerFrame(session))

        assertEquals(LinkPhase.Closing, q.state.linkFor(session)!!.phase, "the reopened link loses the tie-break at Ready")
        assertTrue(q.take().any { it is LinkEffect.CloseLink && it.ref == session && it.reason == CloseReason.Duplicate })
    }

    @Test
    fun aFurtherNewHelloOnAReopenedLinkIsAnsweredAndKeepsTheFirstDeadline() {
        val (p, fresh) = reopenedPeripheral()
        p.on(LinkEvent.Timer(LinkTimer.ReopenQuiet(session), 2_000)) // past the damping window (review R5-6)
        p.take()

        p.on(control(session, hello(high, nonce = 3)))

        val link = p.state.linkFor(session)!!
        assertEquals(fresh, link.id)
        assertEquals(LinkPhase.Hello, link.phase)
        assertEquals(List(16) { 3.toByte() }, link.peerNonce)
        val effects = p.take()
        assertEquals(
            listOf(openLink(fresh, session, 100), LinkEffect.StartTimer(LinkTimer.ReopenQuiet(session), LinkTimeouts.REOPEN_QUIET_MS)),
            effects,
            "our new HELLO goes out and the damping window opens again; the hello timeout is not restarted",
        )
    }

    // --- review R5-6: reopen damping ---------------------------------------------------------------------------

    @Test
    fun aReopenOpensTheDampingWindowOfItsRef() {
        val (p, _) = reopenedPeripheral()

        assertEquals(setOf<RadioDeviceRef>(session), p.state.recentReopens)
        assertTrue(LinkEffect.StartTimer(LinkTimer.ReopenQuiet(session), LinkTimeouts.REOPEN_QUIET_MS) in p.take())
        p.on(LinkEvent.Timer(LinkTimer.ReopenQuiet(session), 2_000))
        assertTrue(p.state.recentReopens.isEmpty())
    }

    @Test
    fun aSecondReopenWithinTheWindowEndsTheLinkAsAHelloTimeoutDoes() {
        // Peripheral: the reopened link was proved (Ready), then the neighbor's answer brings yet another nonce.
        val (p, fresh) = reopenedPeripheral()
        p.on(peerFrame(session))
        assertEquals(LinkPhase.Ready, p.state.links.getValue(fresh).phase)
        p.take()
        p.on(control(session, hello(high, nonce = 3)))
        assertNull(p.state.linkFor(session), "no third link")
        assertTrue(LinkEffect.Disconnect(session) in p.take())
        assertEquals(100, p.state.deadSessions[session], "dead here as after a hello timeout")

        // Still waiting for proof: the same.
        val (w, _) = reopenedPeripheral()
        w.take()
        w.on(control(session, hello(high, nonce = 3)))
        assertNull(w.state.linkFor(session))
        assertTrue(w.take().none { it is LinkEffect.OpenLink }, "no new HELLO of ours")

        // Central: lost, back off, connect again.
        val c = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        c.readyCentral(remote, neighbor = high)
        c.on(control(remote, hello(high, nonce = 5)), peerFrame(remote))
        c.take()
        c.on(control(remote, hello(high, nonce = 6)))
        assertNull(c.state.linkFor(remote))
        val effects = c.take()
        assertTrue(LinkEffect.Disconnect(remote) in effects)
        assertTrue(effects.any { it is LinkEffect.StartTimer && it.timer is LinkTimer.BackoffDone }, "a central backs off: $effects")
    }

    @Test
    fun everyLinkSendsOneKeepAliveWhenItBecomesReady() {
        val c = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        c.readyCentral(remote, neighbor = high)
        assertTrue(LinkEffect.SendKeepAlive(c.state.linkFor(remote)!!.id) in c.take())
    }

    // --- ADR-031, decision item 2: a peripheral link is dead here whatever the radio does -------------------

    @Test
    fun aPeripheralConnectionWhoseLinkTimedOutOpensANewLinkOnItsNextFrame() {
        val p = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        p.on(peripheralReady(session, 100))
        val first = p.state.linkFor(session)!!.id
        p.on(LinkEvent.Timer(LinkTimer.HelloTimeout(first), 5_000))
        assertNull(p.state.linkFor(session))
        assertTrue(LinkEffect.Disconnect(session) in p.take())

        // The hang-up did not take and the radio said nothing: the central's next frame opens a link.
        p.on(peerFrame(session))
        val second = p.state.linkFor(session)!!
        assertEquals(LinkPhase.Hello, second.phase)
        assertEquals(100, second.maxSegment)
        assertTrue(openLink(second.id, session, 100) in p.take())

        // A LINK_HELLO on a dead connection is taken on the new link at once.
        p.on(LinkEvent.Timer(LinkTimer.HelloTimeout(second.id), 10_000), control(session, hello(high, nonce = 4)))
        assertEquals(LinkPhase.Ready, p.state.linkFor(session)!!.phase)

        // A silent Ready peripheral link is dead here as well.
        p.on(LinkEvent.Silent(session))
        assertNull(p.state.linkFor(session))
        p.on(peerFrame(session))
        assertEquals(LinkPhase.Hello, p.state.linkFor(session)?.phase, "a silent peripheral link: the next frame opens a new one")

        // The radio's Disconnected forgets the connection: a frame after it opens nothing.
        p.on(LinkEvent.Timer(LinkTimer.HelloTimeout(p.state.linkFor(session)!!.id), 60_000))
        assertTrue(session in p.state.deadSessions)
        p.on(LinkEvent.Disconnected(session))
        p.on(peerFrame(session))
        assertNull(p.state.linkFor(session))
    }

    @Test
    fun aNewLinkFromTheSameCentralReplacesTheStaleOne() {
        // An iOS peripheral is not told when its central disconnects: the old session still looks Ready when the
        // same central connects again. The newer link must win, or the central is refused until the old one goes
        // silent (45 s).
        val p = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        val old = RadioDeviceRef.Session("H-central-1")
        val new = RadioDeviceRef.Session("H-central-2")
        p.on(peripheralReady(old, 100), control(old, hello(high))).take()
        assertEquals(LinkPhase.Ready, p.state.linkFor(old)!!.phase)

        p.on(peripheralReady(new, 100), control(new, hello(high)))

        assertEquals(LinkPhase.Ready, p.state.linkFor(new)!!.phase)
        assertEquals(LinkPhase.Closing, p.state.linkFor(old)!!.phase)
        assertTrue(p.take().any { it is LinkEffect.CloseLink && it.ref == old && it.reason == CloseReason.Duplicate })
    }

    @Test
    fun aReadyLinkThatRefusedADuplicateGivesWayToTheNextOneForThirtySeconds() {
        val sessions = (1..3).map { RadioDeviceRef.Session("H-central-$it") }
        fun Run.neighborConnects(n: Int) = on(
            peripheralReady(sessions[n], 100),
            control(sessions[n], hello(high, nonce = (n + 1).toByte())),
        )
        val r = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral(neighbor = high)
        val kept = r.state.links.values.single().id
        r.neighborConnects(0)
        assertEquals(kept, r.state.readyLinks.keys.single(), "the first one is an ordinary duplicate")

        val late = Run(reducer, r.state).on(LinkEvent.Timer(LinkTimer.DuplicateRefused(kept), 30_000)).also { it.take() }
        late.neighborConnects(1)
        assertEquals(kept, late.state.readyLinks.keys.single(), "refused again once the window is over")

        r.take()
        r.neighborConnects(1)
        assertEquals(r.state.linkFor(sessions[1])!!.id, r.state.readyLinks.keys.single())
        assertTrue(r.take().any { it is LinkEffect.CloseLink && it.link == kept && it.reason == CloseReason.Duplicate })
    }

    @Test
    fun duplicateLinksKeepTheOneWhoseCentralIsTheLowerPeerIdOnBothPhones() {
        // Phone L (lower id) and phone H both connect as central to each other.
        val l = run(self = low).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        val h = run(self = high).on(LinkEvent.Start, LinkEvent.AdapterChanged(true))
        val lRemoteH = RadioDeviceRef.Remote("H")
        val hRemoteL = RadioDeviceRef.Remote("L")
        val lSessionH = RadioDeviceRef.Session("H-central")
        val hSessionL = RadioDeviceRef.Session("L-central")

        // On L: its own central link becomes Ready first, then H's central link arrives on L's server.
        l.readyCentral(lRemoteH, neighbor = high).take()
        l.on(peripheralReady(lSessionH, 100), control(lSessionH, hello(high)))
        // On H: the opposite order.
        h.on(peripheralReady(hSessionL, 100), control(hSessionL, hello(low))).take()
        h.readyCentral(hRemoteL, neighbor = low)

        // Both keep the link whose central is L (lower PeerId) and close the other.
        val lReady = l.state.links.values.single { it.phase == LinkPhase.Ready }
        val hReady = h.state.links.values.single { it.phase == LinkPhase.Ready }
        assertEquals(LinkRole.Central, lReady.role)
        assertEquals(LinkRole.Peripheral, hReady.role)
        assertTrue(l.take().any { it is LinkEffect.CloseLink && it.ref == lSessionH && it.reason == CloseReason.Duplicate })
        assertTrue(h.take().any { it is LinkEffect.CloseLink && it.ref == hRemoteL && it.reason == CloseReason.Duplicate })

        // H does not connect to L's advertisement again while the kept link lives.
        h.on(LinkEvent.Drained(h.state.links.values.single { it.phase == LinkPhase.Closing }.id))
        h.on(LinkEvent.Discovered(hRemoteL, 5))
        assertEquals(listOf(hReady), h.state.links.values.toList())
    }

    @Test
    fun aLostCentralLinkBacksOffThenReconnects() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral().also { it.take() }

        r.on(LinkEvent.Disconnected(remote))
        assertTrue(r.state.links.isEmpty())
        val key = BackoffKey.Peer(high)
        assertEquals(BackoffEntry(remote, attempt = 1, waiting = true), r.state.backoff[key])
        assertTrue(LinkEffect.StartTimer(LinkTimer.BackoffDone(key), 1_000, jitter = true) in r.take())

        r.on(LinkEvent.Discovered(remote, 500))
        assertTrue(r.state.links.isEmpty(), "no connect while the backoff timer runs")

        r.on(LinkEvent.Timer(LinkTimer.BackoffDone(key), 1_000))
        assertEquals(LinkPhase.Connecting, r.state.links.values.single().phase)
        assertTrue(LinkEffect.Connect(remote) in r.take())
    }

    @Test
    fun backoffGrowsAndIsResetAfterAHealthyMinute() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral()
        val key = BackoffKey.Peer(high)
        val delays = mutableListOf<Long>()
        repeat(7) { i ->
            r.on(LinkEvent.Disconnected(remote))
            delays += r.take().filterIsInstance<LinkEffect.StartTimer>().single { it.timer is LinkTimer.BackoffDone }.delayMs
            r.on(LinkEvent.Discovered(remote, i * 1000L), LinkEvent.Timer(LinkTimer.BackoffDone(key), i * 1000L))
            r.on(LinkEvent.CentralConnected(remote), centralReady(remote, 180), control(remote, hello(high)))
        }
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000), delays)

        r.on(LinkEvent.Timer(LinkTimer.Healthy(r.state.links.values.single().id), 99_000))
        assertNull(r.state.backoff[key])
    }

    @Test
    fun aDeviceWithoutOurServiceIsConnectedAgainOnlyAfterAFreshAdvertisement() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0))
        r.on(LinkEvent.CentralConnected(remote), LinkEvent.GattFailed(remote, serviceMissing = true))
        val key = BackoffKey.Ref(remote)
        assertEquals(BackoffEntry(remote, attempt = 1, waiting = true), r.state.backoff[key])
        assertNull(r.state.lastSeen[remote], "the old sighting is forgotten")
        r.take()

        r.on(LinkEvent.Timer(LinkTimer.BackoffDone(key), 1_000))
        assertTrue(r.state.links.isEmpty(), "no retry on the old sighting")
        assertTrue(r.state.backoff.isEmpty(), "and no escalation: the backoff ended")

        r.on(LinkEvent.Discovered(remote, 9_000))
        assertTrue(LinkEffect.Connect(remote) in r.take(), "a fresh advertisement connects at once")
    }

    @Test
    fun anOtherSetupFailureKeepsTheSightingAndRetries() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0))
        r.on(LinkEvent.CentralConnected(remote), LinkEvent.GattFailed(remote))
        r.take()

        r.on(LinkEvent.Timer(LinkTimer.BackoffDone(BackoffKey.Ref(remote)), 1_000))
        assertTrue(LinkEffect.Connect(remote) in r.take())
    }

    @Test
    fun backoffEndsWhenTheDeviceWasNotSeenFor60Seconds() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral()
        r.on(LinkEvent.Disconnected(remote))

        r.on(LinkEvent.Timer(LinkTimer.BackoffDone(BackoffKey.Peer(high)), 60_000))

        assertTrue(r.state.backoff.isEmpty())
        assertTrue(r.state.links.isEmpty())
    }

    @Test
    fun timeoutsInEachPhaseDisconnectAndBackOff() {
        for (phase in listOf(LinkPhase.Connecting, LinkPhase.GattSetup, LinkPhase.Hello)) {
            val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0))
            if (phase != LinkPhase.Connecting) r.on(LinkEvent.CentralConnected(remote))
            if (phase == LinkPhase.Hello) r.on(centralReady(remote, 180))
            r.take()
            val id = r.state.links.values.single().id
            val timer = when (phase) {
                LinkPhase.Connecting -> LinkTimer.ConnectTimeout(id)
                LinkPhase.GattSetup -> LinkTimer.SetupTimeout(id)
                else -> LinkTimer.HelloTimeout(id)
            }

            r.on(LinkEvent.Timer(timer, 20_000))

            assertTrue(r.state.links.isEmpty(), "$phase")
            assertTrue(LinkEffect.Disconnect(remote) in r.take(), "$phase")
            assertEquals(1, r.state.backoff[BackoffKey.Ref(remote)]?.attempt, "$phase: keyed by ref before a hello")
        }
    }

    @Test
    fun aStaleTimerIsIgnored() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral()
        val before = r.state

        r.on(LinkEvent.Timer(LinkTimer.HelloTimeout(LinkId(1)), 5_000))

        assertEquals(before, r.state)
    }

    @Test
    fun noVersionOverlapClosesWithReasonVersion() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0))
        r.on(LinkEvent.CentralConnected(remote), centralReady(remote, 180)).take()

        r.on(control(remote, hello(high, min = 2, max = 3)))

        assertEquals(LinkPhase.Closing, r.state.links.values.single().phase)
        assertTrue(r.take().any { it is LinkEffect.CloseLink && it.reason == CloseReason.Version })
        r.on(LinkEvent.Disconnected(remote))
        assertTrue(r.state.backoff.isEmpty(), "closed on purpose: no backoff")
    }

    @Test
    fun theNeighborsCloseEndsTheLinkWithoutBackoff() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral().also { it.take() }

        r.on(control(remote, ControlFrame.Close(CloseReason.Duplicate)))
        val id = r.state.links.values.single().id
        assertEquals(LinkEffect.CloseLink(id, remote, null), r.take().last())

        r.on(LinkEvent.Drained(id))
        assertTrue(r.state.links.isEmpty())
        assertTrue(r.state.backoff.isEmpty())
    }

    @Test
    fun silenceOnAReadyLinkCountsAsLost() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral().also { it.take() }

        r.on(LinkEvent.Silent(remote))

        assertTrue(r.state.links.isEmpty())
        assertTrue(LinkEffect.Disconnect(remote) in r.take())
        assertEquals(1, r.state.backoff[BackoffKey.Peer(high)]?.attempt)
    }

    @Test
    fun bluetoothOffDropsEverythingAndOnStartsAgain() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral()
        r.on(peripheralReady(session, 100)).take()

        r.on(LinkEvent.AdapterChanged(false))
        assertTrue(r.state.links.isEmpty())
        assertTrue(r.state.backoff.isEmpty())
        assertEquals(2, r.take().count { it is LinkEffect.DropLink })

        r.on(LinkEvent.Disconnected(remote)) // late callback after the adapter went off
        assertTrue(r.state.backoff.isEmpty())

        r.on(LinkEvent.AdapterChanged(true))
        assertEquals(listOf(LinkEffect.StartAdvertising, LinkEffect.StartScan), r.take())
        r.on(LinkEvent.Discovered(remote, 10))
        assertEquals(LinkPhase.Connecting, r.state.links.values.single().phase)
    }

    @Test
    fun stopClosesOpenLinksAndCancelsTheRest() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true)).readyCentral()
        r.on(LinkEvent.Discovered(RadioDeviceRef.Remote("late"), 0)).take()

        r.on(LinkEvent.Stop)

        val effects = r.take()
        assertTrue(LinkEffect.StopScan in effects)
        assertTrue(effects.any { it is LinkEffect.CloseLink && it.reason == CloseReason.Shutdown })
        assertFalse(r.state.running)
        r.on(LinkEvent.Discovered(remote, 1))
        assertTrue(r.state.links.values.all { it.phase == LinkPhase.Closing })
    }

    @Test
    fun aCentralConnectionWithoutALinkIsHungUp() {
        for (stopped in listOf(true, false)) for (late in listOf(LinkEvent.CentralConnected(remote), centralReady(remote, 180))) {
            val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0))
            val link = r.state.links.keys.single()
            r.on(if (stopped) LinkEvent.Stop else LinkEvent.Timer(LinkTimer.ConnectTimeout(link), 10_000)).take()

            r.on(late)

            assertEquals(listOf<LinkEffect>(LinkEffect.Disconnect(remote)), r.take(), "stopped: $stopped")
            assertTrue(r.state.links.isEmpty())
            assertEquals(1, r.state.unexpectedEvents)
        }
    }

    @Test
    fun eventsWithoutATransitionAreCountedNotThrown() {
        val r = run().on(LinkEvent.Start, LinkEvent.AdapterChanged(true))

        r.on(centralReady(remote, 180), control(remote, hello(high)), LinkEvent.Start)

        assertEquals(3, r.state.unexpectedEvents)
        assertTrue(r.state.links.isEmpty())
    }

    @Test
    fun replayingTheSameEventsGivesTheSameStateAndEffects() {
        val events = listOf(
            LinkEvent.Start, LinkEvent.AdapterChanged(true), LinkEvent.Discovered(remote, 0),
            LinkEvent.CentralConnected(remote), centralReady(remote, 180),
            control(remote, hello(high)), LinkEvent.Disconnected(remote),
            LinkEvent.Timer(LinkTimer.BackoffDone(BackoffKey.Peer(high)), 1_000),
        )
        val a = run().on(*events.toTypedArray())
        val b = run().on(*events.toTypedArray())

        assertEquals(a.state, b.state)
        assertEquals(a.take(), b.take())
    }
}

package com.yet1other.bit.messaging.verify

import com.yet1other.bit.common.state.ActorStateOwner
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.Timers
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.VerifyCode
import com.yet1other.bit.crypto.VerifyNumbers
import com.yet1other.bit.database.failure.UntilStored
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.verify.VerifyDao
import com.yet1other.bit.messaging.ScanProgress
import com.yet1other.bit.messaging.ShownCode
import com.yet1other.bit.messaging.Verification
import com.yet1other.bit.messaging.VerifyQuestion
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.inner.InnerPayload.OneTimeValue
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * [Verification] over the bound links of a run ([attach] to [detach]); the rules are in [VerifyReducer]. It lives as long as the process: a code can be
 * shown while the mesh is off, and all of it is only in memory. [scope] runs one coroutine at a time.
 */
internal class Verifier(
    private val scope: CoroutineScope,
    private val vault: KeyVault,
    private val rows: VerifyDao,
    private val isBlocked: (PeerId) -> Boolean,
    private val onVerified: (PeerId, Boolean) -> Unit,
    private val clock: MonotonicClock,
    private val wall: WallClock,
    private val random: RandomBytes,
) : Verification {
    /** The session of a run, and where its sends go: they end with it. */
    private class Run(val session: SessionLayer, val scope: CoroutineScope)

    @Volatile private var run: Run? = null

    /** The scan of [VerifyState.scan] waits here. Used only in [scope]. */
    private val scans = HashMap<Long, CompletableDeferred<ScanResult>>()
    private var lastScan = 0L

    /** Around every write of a mark, with [toForget]: a mark that the database did not take back yet, unless the user verified the peer anew since. */
    private val marks = Mutex()
    private val toForget = HashSet<PeerId>()
    private val forgets = UntilStored<PeerId, Unit>(scope, "unverify a peer") { peer, _ ->
        marks.withLock {
            if (peer in toForget) {
                rows.unverify(peer.toBytes())
                onVerified(peer, false)
            }
            toForget -= peer
        }
    }

    private val timers = Timers<VerifyTimer>(scope, clock) { surely(VerifyEvent.Fired(it, clock.nowMs())) }
    private val owner = ActorStateOwner(scope, VerifyState(), VerifyReducer, interpret = ::interpret)

    /** Requests over a neighbor's share, for the counters. */
    val limited: Long get() = owner.state.value.limited

    fun attach(session: SessionLayer, scope: CoroutineScope) {
        run = Run(session, scope)
    }

    suspend fun detach() {
        run = null
        take(VerifyEvent.MeshOff)
    }

    suspend fun blocked(peer: PeerId) = take(VerifyEvent.Blocked(peer))

    /** [payload] came over the proven link of [from]. A full mailbox drops it: the phone that scans asks again. */
    fun received(from: PeerId, payload: InnerPayload) {
        when (payload) {
            is InnerPayload.VerifyRequest -> {
                val keys = run?.session?.establishedPeer(from) ?: return
                owner.offer(VerifyEvent.Request(from, payload.value, keys.fingerprint, clock.nowMs()))
            }
            is InnerPayload.VerifyConfirm -> owner.offer(VerifyEvent.Reply(from, payload.value, ScanResult.Confirmed))
            is InnerPayload.VerifyReject ->
                owner.offer(VerifyEvent.Reply(from, payload.value, if (payload.different) ScanResult.Different else ScanResult.TooOld))
            else -> Unit
        }
    }

    /** For an event with no second chance: a full mailbox is asked again until it takes it. */
    private suspend fun take(event: VerifyEvent) {
        while (!owner.offer(event) && scope.isActive) delay(FULL_PAUSE_MS)
    }

    private fun surely(event: VerifyEvent) {
        if (!owner.offer(event)) scope.launch { take(event) }
    }

    private suspend fun own(): IdentityKeys? = (vault.identity() as? KeyVaultResult.Present)?.value

    // --- the phone that shows ----------------------------------------------------------------------------

    override val codes: Flow<ShownCode> = flow {
        val keys = own() ?: return@flow
        val fingerprint = VerifyNumbers.fingerprint(keys.fingerprint)
        take(VerifyEvent.ScreenOn)
        try {
            emitAll(
                owner.state.mapNotNull { it.current }.distinctUntilChanged()
                    .map { ShownCode(VerifyCode.text(keys.noiseStatic.publicKey, keys.signing, it.bytes), fingerprint) },
            )
        } finally {
            surely(VerifyEvent.ScreenOff)
        }
    }

    /** The check code is slow: only for the one question that is shown, which the reducer limits. One that is over by then is not shown any more. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override val question: Flow<VerifyQuestion?> = owner.state.map { it.asked.firstOrNull() }
        .distinctUntilChanged { old, new -> old?.id == new?.id }
        .mapLatest { asked ->
            val keys = asked?.let { own() } ?: return@mapLatest null
            VerifyQuestion(
                asked.id,
                asked.peer,
                VerifyNumbers.fingerprint(asked.fingerprint),
                VerifyNumbers.checkCode(asked.value.bytes, keys.fingerprint, asked.fingerprint),
            )
        }

    override suspend fun answer(questionId: Long, match: Boolean): Boolean {
        val reply = CompletableDeferred<Boolean>()
        take(VerifyEvent.Answer(questionId, match, clock.nowMs(), reply::complete))
        return reply.await()
    }

    override suspend fun confirm(peer: PeerId, fingerprint: ByteArray): Boolean {
        // The stored keys are the first ones of this id; a session with others is with somebody else.
        val now = run?.session?.establishedPeer(peer)
        if (now != null && !now.fingerprint.contentEquals(fingerprint)) return false
        return withContext(NonCancellable) { store(peer, fingerprint) }
    }

    override suspend fun unverify(peer: PeerId): Boolean = withContext(NonCancellable) { forget(peer) }

    private suspend fun store(peer: PeerId, fingerprint: ByteArray): Boolean = marks.withLock {
        val stored = databaseCall("verify a peer") { rows.verify(peer.toBytes(), fingerprint, wall.nowEpochMs()) }.getOrDefault(false)
        if (stored) {
            toForget -= peer
            onVerified(peer, true)
        }
        stored
    }

    private suspend fun forget(peer: PeerId): Boolean = marks.withLock {
        val gone = databaseCall("unverify a peer") { rows.unverify(peer.toBytes()) }.isSuccess
        if (gone) onVerified(peer, false)
        gone
    }

    // --- the phone that scans ----------------------------------------------------------------------------

    override fun scan(text: String, expected: PeerId?): Flow<ScanProgress> = flow {
        val code = VerifyCode.read(text) ?: return@flow emit(ScanProgress.Failed.NotACode)
        val own = own() ?: return@flow emit(ScanProgress.Failed.NotNear)
        if (code.fingerprint.contentEquals(own.fingerprint)) return@flow emit(ScanProgress.Failed.Yours)
        val peer = PeerId.of(code.fingerprint.copyOf(PeerId.SIZE))
        if (expected != null && expected != peer) return@flow emit(ScanProgress.OtherPerson(peer))
        if (isBlocked(peer)) return@flow emit(ScanProgress.Failed.Blocked)
        val session = run?.session ?: return@flow emit(ScanProgress.Failed.NotNear)
        val proven = session.establishedPeer(peer) ?: return@flow emit(ScanProgress.Failed.NotNear)
        // The id is only 8 bytes of it.
        if (!proven.fingerprint.contentEquals(code.fingerprint)) return@flow emit(ScanProgress.OtherPerson(peer))
        if (peer !in session.bound.value) return@flow emit(ScanProgress.Failed.NotNear)
        emit(ScanProgress.Waiting(peer, VerifyNumbers.checkCode(code.oneTimeValue, own.fingerprint, code.fingerprint)))
        result(peer, code)
    }

    private suspend fun FlowCollector<ScanProgress>.result(peer: PeerId, code: VerifyCode) {
        val answer = CompletableDeferred<ScanResult>()
        var id = 0L
        val over = try {
            // Set in there: whoever leaves on the way back is taken out again too.
            withContext(scope.coroutineContext.minusKey(Job)) { id = (++lastScan).also { scans[it] = answer } }
            take(VerifyEvent.ScanBegins(id, peer, OneTimeValue(code.oneTimeValue), clock.nowMs()))
            when (answer.await()) {
                // The other phone has stored it: this one does too, also when the user leaves right now.
                ScanResult.Confirmed -> withContext(NonCancellable) {
                    if (store(peer, code.fingerprint)) ScanProgress.Verified(peer) else ScanProgress.Failed.NotStored
                }
                ScanResult.Different -> withContext(NonCancellable) {
                    // The user is not asked, so nobody would do it again: a mark must not outlive what speaks against it.
                    marks.withLock { toForget += peer }
                    forgets.put(peer, Unit)
                    ScanProgress.SawDifferentCode(peer)
                }
                ScanResult.TooOld -> ScanProgress.Failed.TooOld
                ScanResult.NoAnswer -> ScanProgress.Failed.NoAnswer
                ScanResult.NotNear -> ScanProgress.Failed.NotNear
                ScanResult.Blocked -> ScanProgress.Failed.Blocked
            }
        } finally {
            scope.launch {
                scans.remove(id)
                take(VerifyEvent.ScanLeft(id))
            }
        }
        emit(over)
    }

    // --- effects -----------------------------------------------------------------------------------------

    private fun interpret(effect: VerifyEffect) {
        when (effect) {
            VerifyEffect.Draw -> surely(VerifyEvent.NewValue(OneTimeValue(random.next(VerifyCode.VALUE_SIZE)), clock.nowMs()))
            // One that does not go is asked for again by the phone that scans.
            is VerifyEffect.Send -> run?.let { it.scope.launch { it.session.sendBound(effect.to, InnerPayload.encode(effect.payload)) } }
            is VerifyEffect.Store -> scope.launch { storeAnswer(effect) }
            is VerifyEffect.Refuse -> effect.reply(false)
            is VerifyEffect.ScanEnds -> scans[effect.id]?.complete(effect.result)
            is VerifyEffect.Start -> timers.start(effect.timer, effect.atMs)
            is VerifyEffect.Cancel -> timers.cancel(effect.timer)
        }
    }

    private suspend fun storeAnswer(effect: VerifyEffect.Store) {
        val asked = effect.asked
        var ok = false
        try {
            ok = if (effect.match) store(asked.peer, asked.fingerprint) else forget(asked.peer)
        } finally {
            // Also when a wipe sealed the database: nobody is left waiting.
            surely(VerifyEvent.Stored(asked.id, effect.match, ok, clock.nowMs()))
            effect.reply(ok)
        }
    }

    private companion object {
        const val FULL_PAUSE_MS = 50L
    }
}

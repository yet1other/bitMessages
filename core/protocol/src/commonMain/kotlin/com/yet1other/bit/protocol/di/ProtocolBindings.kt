package com.yet1other.bit.protocol.di

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionLayerFactory
import com.yet1other.bit.protocol.SessionManager
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.vault.IdentityKeys
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope

@ContributesTo(AppScope::class)
@BindingContainer
abstract class ProtocolBindings {
    @Binds
    internal abstract val DefaultSessionLayerFactory.bindSessionLayerFactory: SessionLayerFactory
}

@Inject
internal class DefaultSessionLayerFactory(
    private val clock: MonotonicClock,
    private val random: RandomBytes,
) : SessionLayerFactory {
    override fun create(identity: IdentityKeys, mesh: MeshRouter, scope: CoroutineScope): SessionLayer =
        SessionManager(identity, mesh, scope, clock, random = random)

    override fun create(
        identity: IdentityKeys,
        mesh: MeshRouter,
        scope: CoroutineScope,
        directory: PeerDirectory,
        known: (PeerId) -> Boolean,
        nonces: (LinkId) -> LinkNonces?,
    ): SessionLayer = SessionManager(identity, mesh, scope, clock, directory = directory, known = known, nonces = nonces, random = random)
}

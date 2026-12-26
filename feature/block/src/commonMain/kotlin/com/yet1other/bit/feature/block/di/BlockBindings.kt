package com.yet1other.bit.feature.block.di

import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.DefaultBlockPeerComponentFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

@ContributesTo(AppScope::class)
@BindingContainer
abstract class BlockBindings {
    @Binds
    internal abstract val DefaultBlockPeerComponentFactory.bindBlockPeerComponentFactory: BlockPeerComponent.Factory
}

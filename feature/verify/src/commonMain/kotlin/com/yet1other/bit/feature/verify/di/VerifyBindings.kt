package com.yet1other.bit.feature.verify.di

import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.DefaultConfirmCodeComponentFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

@ContributesTo(AppScope::class)
@BindingContainer
abstract class VerifyBindings {
    @Binds
    internal abstract val DefaultConfirmCodeComponentFactory.bindConfirmCodeComponentFactory: ConfirmCodeComponent.Factory
}

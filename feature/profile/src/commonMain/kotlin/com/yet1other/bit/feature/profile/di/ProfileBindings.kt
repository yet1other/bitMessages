package com.yet1other.bit.feature.profile.di

import com.yet1other.bit.feature.profile.DefaultProfileComponentFactory
import com.yet1other.bit.feature.profile.ProfileComponent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

/** The menu and the verification page have no Default yet (M5, M10), so no binding. */
@ContributesTo(AppScope::class)
@BindingContainer
abstract class ProfileBindings {
    @Binds
    internal abstract val DefaultProfileComponentFactory.bindProfileComponentFactory: ProfileComponent.Factory
}

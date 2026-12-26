package com.yet1other.bit.feature.profile.di

import com.yet1other.bit.feature.profile.DefaultProfileComponentFactory
import com.yet1other.bit.feature.profile.ProfileComponent
import com.yet1other.bit.feature.profile.dialog.unverify.DefaultUnverifyComponentFactory
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.feature.profile.menu.more.DefaultProfileMenuComponentFactory
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.page.verify.DefaultVerifyComponentFactory
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo

@ContributesTo(AppScope::class)
@BindingContainer
abstract class ProfileBindings {
    @Binds
    internal abstract val DefaultProfileComponentFactory.bindProfileComponentFactory: ProfileComponent.Factory

    @Binds
    internal abstract val DefaultVerifyComponentFactory.bindVerifyComponentFactory: VerifyComponent.Factory

    @Binds
    internal abstract val DefaultProfileMenuComponentFactory.bindProfileMenuComponentFactory: ProfileMenuComponent.Factory

    @Binds
    internal abstract val DefaultUnverifyComponentFactory.bindUnverifyComponentFactory: UnverifyComponent.Factory
}

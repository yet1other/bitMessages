package com.yet1other.bit.feature.profile.menu.more

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.Output
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.ProfileMenuItem
import dev.zacsweers.metro.Inject

internal class DefaultProfileMenuComponent(
    componentContext: ComponentContext,
    items: List<ProfileMenuItem>,
    private val onOutput: (Output) -> Unit,
) : ProfileMenuComponent, ComponentContext by componentContext {

    override val model: Value<ProfileMenuComponent.Model> = MutableValue(ProfileMenuComponent.Model(items))

    override fun onItemClicked(item: ProfileMenuItem) = onOutput(Output.ItemClicked(item))

    override fun onDismissed() = onOutput(Output.Dismissed)
}

@Inject
internal class DefaultProfileMenuComponentFactory : ProfileMenuComponent.Factory {
    override fun invoke(componentContext: ComponentContext, items: List<ProfileMenuItem>, onOutput: (Output) -> Unit): ProfileMenuComponent =
        DefaultProfileMenuComponent(componentContext, items, onOutput)
}

package com.yet1other.bit.feature.profile.menu.more

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.Output
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.ProfileMenuItem

/** For Compose previews and UI tests. */
class PreviewProfileMenuComponent(
    items: List<ProfileMenuItem> = listOf(ProfileMenuItem.UnpairFastTransfer),
    private val onOutput: (Output) -> Unit = {},
) : ProfileMenuComponent {

    override val model: Value<ProfileMenuComponent.Model> =
        MutableValue(ProfileMenuComponent.Model(items))

    override fun onItemClicked(item: ProfileMenuItem) = onOutput(Output.ItemClicked(item))

    override fun onDismissed() = onOutput(Output.Dismissed)
}

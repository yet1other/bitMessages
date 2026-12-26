package com.yet1other.bit.feature.profile.menu.more

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value

/**
 * The profile's more-options menu (Profile.dc.html "menu-paired"): "Remove verification" for a verified peer, and link_off "Unpair fast
 * transfer" (M10, only in the Preview).
 */
interface ProfileMenuComponent {
    val model: Value<Model>

    fun onItemClicked(item: ProfileMenuItem)

    fun onDismissed()

    data class Model(val items: List<ProfileMenuItem>)

    enum class ProfileMenuItem { RemoveVerification, UnpairFastTransfer }

    sealed interface Output {
        data object Dismissed : Output

        data class ItemClicked(val item: ProfileMenuItem) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, items: List<ProfileMenuItem>, onOutput: (Output) -> Unit): ProfileMenuComponent
    }
}

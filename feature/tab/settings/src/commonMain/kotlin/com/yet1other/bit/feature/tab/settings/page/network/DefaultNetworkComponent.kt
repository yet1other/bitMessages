package com.yet1other.bit.feature.tab.settings.page.network

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent.Dialog
import com.yet1other.bit.feature.tab.settings.page.network.mapper.toModel
import com.yet1other.bit.feature.tab.settings.page.network.store.NetworkStore
import com.yet1other.bit.feature.tab.settings.page.network.store.NetworkStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Work in the background. The other rows are not shown, so their intents do nothing and no dialog opens. */
internal class DefaultNetworkComponent(
    componentContext: ComponentContext,
    storeFactory: NetworkStoreFactory,
    private val onOutput: (NetworkComponent.Output) -> Unit,
) : NetworkComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }

    override val model: Value<NetworkComponent.Model> = store.asValue().map { it.toModel() }

    override val notSaved: Flow<Unit> = store.labels.map { label ->
        when (label) {
            NetworkStore.Label.NotSaved -> Unit
        }
    }

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = MutableValue(ChildSlot<Unit, Dialog>())

    override fun onBluetoothMeshToggled() = Unit

    override fun onBackgroundToggled() = store.accept(NetworkStore.Intent.ToggleBackground)

    override fun onFastTransferToggled() = Unit

    override fun onBatteryModeClicked() = Unit

    override fun onUnpairClicked(chat: ChatId) = Unit

    override fun onBackClicked() = onOutput(NetworkComponent.Output.Back)

    override fun onDialogDismissed() = Unit
}

@Inject
internal class DefaultNetworkComponentFactory(private val storeFactory: NetworkStoreFactory) : NetworkComponent.Factory {
    override fun invoke(componentContext: ComponentContext, onOutput: (NetworkComponent.Output) -> Unit): NetworkComponent =
        DefaultNetworkComponent(componentContext, storeFactory, onOutput)
}

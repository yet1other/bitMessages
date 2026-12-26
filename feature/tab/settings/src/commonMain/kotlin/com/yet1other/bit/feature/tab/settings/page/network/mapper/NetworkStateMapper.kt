package com.yet1other.bit.feature.tab.settings.page.network.mapper

import com.yet1other.bit.feature.tab.settings.page.network.NetworkComponent
import com.yet1other.bit.feature.tab.settings.page.network.store.NetworkStore

/** Only what is built: no mesh switch, fast transfer, battery modes or paired devices yet. */
internal fun NetworkStore.State.toModel() = NetworkComponent.Model(
    bluetoothMesh = null,
    background = background,
    fastTransfer = null,
    battery = null,
    paired = emptyList(),
)

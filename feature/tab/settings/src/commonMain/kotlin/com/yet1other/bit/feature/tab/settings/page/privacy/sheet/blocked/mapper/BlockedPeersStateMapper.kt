package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.mapper

import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.store.BlockedPeersStore
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal fun BlockedPeersStore.State.toModel(zone: TimeZone) = BlockedPeersComponent.Model(
    peers = blocked?.map { (peer, since) ->
        BlockedPeersComponent.Item(
            peer = peer.id,
            name = peer.name,
            initial = peer.name.initial,
            avatar = peer.avatar,
            since = since.toLocalDateTime(zone).date,
        )
    },
)

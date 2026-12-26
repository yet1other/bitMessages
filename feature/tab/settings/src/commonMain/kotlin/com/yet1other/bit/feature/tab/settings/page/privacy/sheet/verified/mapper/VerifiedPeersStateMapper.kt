package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.mapper

import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.VerifiedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.store.VerifiedPeersStore
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal fun VerifiedPeersStore.State.toModel(zone: TimeZone) = VerifiedPeersComponent.Model(
    peers = verified?.map { (peer, since) ->
        VerifiedPeersComponent.Item(
            peer = peer.id,
            name = peer.name,
            initial = peer.name.initial,
            avatar = peer.avatar,
            since = since.toLocalDateTime(zone).date,
        )
    },
)

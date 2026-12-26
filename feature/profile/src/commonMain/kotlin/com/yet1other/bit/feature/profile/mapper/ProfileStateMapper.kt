package com.yet1other.bit.feature.profile.mapper

import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.profile.ProfileComponent
import com.yet1other.bit.feature.profile.ProfileComponent.ActionButton
import com.yet1other.bit.feature.profile.ProfileComponent.BlockRow
import com.yet1other.bit.feature.profile.ProfileComponent.ProfileAction
import com.yet1other.bit.feature.profile.ProfileComponent.Reach
import com.yet1other.bit.feature.profile.ProfileComponent.Trust
import com.yet1other.bit.feature.profile.store.ProfileStore

/**
 * Message is the only button (enabled once the chat has loaded): nobody can be made a favorite or verified here yet. Block needs a peer
 * whose identity is known. One who is blocked does not count as nearby.
 */
internal fun ProfileStore.State.toModel(): ProfileComponent.Model {
    val peer = header?.peer
    val name = peer?.name ?: PeerName(nickname = null, code = (header?.kind as? ChatKind.Private)?.peerCode.orEmpty())
    return ProfileComponent.Model(
        peer = ProfileComponent.Peer(
            name = name,
            initial = name.initial,
            colorIndex = identityColorOf(name.code),
            verified = peer?.verified == true,
            status = null,
            blocked = peer?.blocked == true,
            avatar = peer?.avatar,
        ),
        reach = if (header?.nearby == true && peer?.blocked != true) Reach.Nearby else Reach.OutOfRange(lastSeen = null),
        fingerprint = null,
        trust = peer.trust(),
        actions = listOf(ActionButton(ProfileAction.Message, enabled = header != null, on = false)),
        fastTransfer = null,
        block = peer?.let { if (it.blocked) BlockRow.Unblock else BlockRow.Block },
        hasMenu = false,
    )
}

/** Whether they have you as a favorite is not known here. */
private fun Peer?.trust(): Trust = when {
    this == null -> Trust.Unknown
    blocked -> Trust.Blocked
    verified -> Trust.Verified(mutualFavorite = false)
    favorite -> Trust.Favorite
    else -> Trust.Unknown
}

/**
 * The identity colour: the first fingerprint byte mod 8 (13-ui-coverage, C1). The peer code starts with that byte in
 * hex. Null when the code is not hex.
 */
internal fun identityColorOf(code: String): Int? = code.take(2).takeIf { it.length == 2 }?.toIntOrNull(16)?.rem(8)

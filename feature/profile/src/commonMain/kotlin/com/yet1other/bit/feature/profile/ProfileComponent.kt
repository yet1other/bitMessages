package com.yet1other.bit.feature.profile

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import kotlinx.coroutines.flow.Flow

/**
 * C7 peer profile (Profile.dc.html, Profile-states, Motion-profile): the hero (avatar, name, verified badge, status
 * line, reach), the Message / Favorite / Verify buttons, the fingerprint, the trust level, the fast transfer row and
 * Block. Shown in the chats panel's extra pane, opened from the chat's title.
 *
 * In the code (from `ChatRepository.chat(id)`): the peer's name, avatar and trust, nearby or out of range, Message, Block and Unblock
 * ([Dialog.Block], ADR-060), Verify and the verified badge ([Page.Verify], ADR-013), and the menu of a verified peer, Remove verification
 * ([Dialog.Unverify]). Beyond the code, filled only by [PreviewProfileComponent] (docs/architecture/12-milestones.md):
 * - M3: "via 2 hops", "seen 14:20".
 * - The fingerprint, the status line (PEER_STATE), Favorite and mutual favorite.
 * - M10: the fast transfer row and Unpair fast transfer in the menu ([Menu.More]).
 */
interface ProfileComponent : BackHandlerOwner {
    val model: Value<Model>

    /** A block, an unblock or a removed verification the phone could not store. */
    val notSaved: Flow<Unit>

    /** More options in the top bar: only when [Model.hasMenu]. */
    val menuSlot: Value<ChildSlot<*, Menu>>

    val dialogSlot: Value<ChildSlot<*, Dialog>>

    /** The verification flow, full screen over the profile. */
    val pageSlot: Value<ChildSlot<*, Page>>

    fun onBackClicked()

    /** Only the actions in [Model.actions] that are enabled. */
    fun onActionClicked(action: ProfileAction)

    /** The fast transfer row ([Model.fastTransfer]); [FastTransfer.NeedsPairing] starts pairing (C13). */
    fun onFastTransferClicked()

    /** The Block / Unblock row ([Model.block]): Block asks first, Unblock is at once. */
    fun onBlockClicked()

    fun onMoreClicked()

    data class Model(
        val peer: Peer,
        val reach: Reach,
        /** 8 groups of 4 hex ("7C41", "E0B2", …); null: not known (M5). */
        val fingerprint: List<String>?,
        /** The trust level row; null: no row. */
        val trust: Trust?,
        /** The button row in design order: Message, Favorite, Verify. */
        val actions: List<ActionButton>,
        /** Null: no row. */
        val fastTransfer: FastTransfer?,
        /** Null: no row. */
        val block: BlockRow?,
        val hasMenu: Boolean,
    )

    data class Peer(
        val name: PeerName,
        val initial: String,
        /** Identity colour (first fingerprint byte mod 8); null: neutral. */
        val colorIndex: Int?,
        /** The verified badge next to the name. */
        val verified: Boolean,
        /** "At camp B until Sunday" (PEER_STATE status text, 60 B, M5); null: no line. */
        val status: String?,
        /** Blocked: the avatar at 38 %. */
        val blocked: Boolean,
        /** Null when it is not known: [initial] on [colorIndex]. */
        val avatar: Avatar?,
    )

    /** With its icon: radar, route, link_off. */
    sealed interface Reach {
        data object Nearby : Reach

        data class ViaHops(val hops: Int) : Reach

        /** "Out of range · seen 14:20"; [lastSeen] null: "Out of range". */
        data class OutOfRange(val lastSeen: String?) : Reach
    }

    /** The trust level row with its icon: person, star, verified, block. */
    sealed interface Trust {
        data object Unknown : Trust

        data object Favorite : Trust

        /** "Verified · Mutual favorite" when [mutualFavorite]. */
        data class Verified(val mutualFavorite: Boolean) : Trust

        data object Blocked : Trust
    }

    /** [on]: Favorite is set (filled star). [enabled] false: drawn disabled (Verify when verified or blocked). */
    data class ActionButton(val action: ProfileAction, val enabled: Boolean, val on: Boolean)

    enum class ProfileAction { Message, Favorite, Verify }

    /** The wifi_tethering row. */
    enum class FastTransfer {
        /** "Pair for fast transfer", "Sam's phone needs a one-time pairing.", with a chevron. */
        NeedsPairing,

        /** "Fast transfer available", "Paired for fast transfer", primary colour. */
        Paired,

        /** "Pair for fast transfer", "Available when Sam is nearby". */
        NotNearby,
    }

    /** "Block Sam" / "Unblock Sam". */
    enum class BlockRow { Block, Unblock }

    sealed interface Menu {
        class More(val component: ProfileMenuComponent) : Menu
    }

    sealed interface Dialog {
        /** "Block Sam?" */
        class Block(val component: BlockPeerComponent) : Dialog

        /** "Remove verification?" */
        class Unverify(val component: UnverifyComponent) : Dialog
    }

    sealed interface Page {
        class Verify(val component: VerifyComponent) : Page
    }

    sealed interface Output {
        data object Back : Output

        /** Message: that chat (the panel closes the profile). */
        data class OpenChat(val chat: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, chat: ChatId, onOutput: (Output) -> Unit): ProfileComponent
    }
}

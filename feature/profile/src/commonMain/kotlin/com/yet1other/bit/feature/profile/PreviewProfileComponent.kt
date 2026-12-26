package com.yet1other.bit.feature.profile

import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.PreviewBlockPeerComponent
import com.yet1other.bit.feature.profile.ProfileComponent.ActionButton
import com.yet1other.bit.feature.profile.ProfileComponent.BlockRow
import com.yet1other.bit.feature.profile.ProfileComponent.Dialog
import com.yet1other.bit.feature.profile.ProfileComponent.FastTransfer
import com.yet1other.bit.feature.profile.ProfileComponent.Menu
import com.yet1other.bit.feature.profile.ProfileComponent.Output
import com.yet1other.bit.feature.profile.ProfileComponent.Page
import com.yet1other.bit.feature.profile.ProfileComponent.ProfileAction
import com.yet1other.bit.feature.profile.ProfileComponent.Reach
import com.yet1other.bit.feature.profile.ProfileComponent.Trust
import com.yet1other.bit.feature.profile.dialog.unverify.PreviewUnverifyComponent
import com.yet1other.bit.feature.profile.dialog.unverify.UnverifyComponent
import com.yet1other.bit.feature.profile.menu.more.PreviewProfileMenuComponent
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.page.verify.PreviewVerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * For Compose previews and UI tests: Sam K.'s profile from Profile.dc.html. [state] picks the profile frame,
 * [overlay] opens the menu or the block dialog, and [verify] opens the verification page at that step.
 * Favorite toggles, Verify opens the page, Block asks and blocks, Unblock and Unpair work in place.
 */
class PreviewProfileComponent(
    state: State = State.Unknown,
    overlay: Overlay? = null,
    verify: VerifyComponent.Step? = null,
    private val onOutput: (Output) -> Unit = {},
) : ProfileComponent {
    /** For tests: a `BackDispatcher`, which can play a gesture. */
    override val backHandler: BackDispatcher = BackDispatcher()

    /** The design's profile frames ("scrolled" is the UI's scroll position). */
    enum class State { Unknown, Favorite, FavoritePaired, Verified, OutOfRange, Blocked }

    enum class Overlay {
        /** "menu-paired" (opens only while paired). */
        Menu,

        /** "block-confirm". */
        BlockConfirm,
    }

    private val reach: Reach = when (state) {
        State.Verified -> Reach.ViaHops(2)
        State.OutOfRange -> Reach.OutOfRange(lastSeen = "14:20")
        else -> Reach.Nearby
    }
    private var favorite: Boolean = state in setOf(State.Favorite, State.FavoritePaired, State.Verified, State.OutOfRange)
    private var verified: Boolean = state == State.Verified
    private var blocked: Boolean = state == State.Blocked
    private var fastTransfer: FastTransfer? = when (state) {
        State.Favorite -> FastTransfer.NeedsPairing
        State.FavoritePaired, State.Verified -> FastTransfer.Paired
        State.OutOfRange -> FastTransfer.NotNearby
        State.Unknown, State.Blocked -> null
    }

    private val current = MutableValue(modelOf())
    override val model: Value<ProfileComponent.Model> = current

    override val notSaved: Flow<Unit> = emptyFlow()

    private val menus = MutableValue<ChildSlot<Any, Menu>>(ChildSlot())
    override val menuSlot: Value<ChildSlot<*, Menu>> = menus

    private val dialogs = MutableValue<ChildSlot<Any, Dialog>>(ChildSlot())
    override val dialogSlot: Value<ChildSlot<*, Dialog>> = dialogs

    private val pages = MutableValue<ChildSlot<Any, Page>>(ChildSlot())
    override val pageSlot: Value<ChildSlot<*, Page>> = pages

    init {
        when (overlay) {
            Overlay.Menu -> onMoreClicked()
            Overlay.BlockConfirm -> openBlock()
            null -> Unit
        }
        if (verify != null) openVerify(verify)
    }

    override fun onBackClicked() = onOutput(Output.Back)

    override fun onActionClicked(action: ProfileAction) {
        if (current.value.actions.none { it.action == action && it.enabled }) return
        when (action) {
            ProfileAction.Message -> onOutput(Output.OpenChat(CHAT))
            ProfileAction.Favorite -> {
                favorite = !favorite
                render()
            }
            ProfileAction.Verify -> openVerify(VerifyComponent.Step.Scan(VerifyComponent.Camera.Allowed))
        }
    }

    override fun onFastTransferClicked() = Unit

    override fun onBlockClicked() {
        if (blocked) {
            blocked = false
            render()
        } else {
            openBlock()
        }
    }

    override fun onMoreClicked() {
        if (!current.value.hasMenu) return
        val items = listOfNotNull(
            ProfileMenuComponent.ProfileMenuItem.RemoveVerification.takeIf { verified },
            ProfileMenuComponent.ProfileMenuItem.UnpairFastTransfer.takeIf { fastTransfer == FastTransfer.Paired },
        )
        val menu = PreviewProfileMenuComponent(items) { output ->
            menus.value = ChildSlot()
            if (output == ProfileMenuComponent.Output.ItemClicked(ProfileMenuComponent.ProfileMenuItem.RemoveVerification)) openUnverify()
            if (output == ProfileMenuComponent.Output.ItemClicked(ProfileMenuComponent.ProfileMenuItem.UnpairFastTransfer)) {
                fastTransfer = FastTransfer.NeedsPairing
                render()
            }
        }
        menus.value = previewSlot(Menu.More(menu))
    }

    private fun openBlock() {
        val dialog = PreviewBlockPeerComponent(PeerName("Sam", CODE)) { output ->
            dialogs.value = ChildSlot()
            if (output == BlockPeerComponent.Output.Blocked) {
                blocked = true
                render()
            }
        }
        dialogs.value = previewSlot(Dialog.Block(dialog))
    }

    private fun openUnverify() {
        val dialog = PreviewUnverifyComponent { output ->
            dialogs.value = ChildSlot()
            if (output == UnverifyComponent.Output.Removed) {
                verified = false
                render()
            }
        }
        dialogs.value = previewSlot(Dialog.Unverify(dialog))
    }

    private fun openVerify(step: VerifyComponent.Step) {
        val page = PreviewVerifyComponent(step) { output ->
            pages.value = ChildSlot()
            when (output) {
                VerifyComponent.Output.Closed -> Unit
                VerifyComponent.Output.OpenChat -> onOutput(Output.OpenChat(CHAT))
                is VerifyComponent.Output.Block -> openBlock()
            }
        }
        pages.value = previewSlot(Page.Verify(page))
    }

    private fun render() {
        current.value = modelOf()
    }

    private fun modelOf(): ProfileComponent.Model {
        val paired = fastTransfer == FastTransfer.Paired
        return ProfileComponent.Model(
            peer = ProfileComponent.Peer(
                name = PeerName("Sam K.", CODE),
                initial = "S",
                colorIndex = 5,
                verified = verified && !blocked,
                status = if (favorite && !blocked) "At camp B until Sunday" else null,
                blocked = blocked,
                avatar = Avatar.Emoji(index = 5, color = 13),
            ),
            reach = reach,
            fingerprint = FINGERPRINT,
            trust = when {
                blocked -> Trust.Blocked
                verified -> Trust.Verified(mutualFavorite = favorite)
                favorite -> Trust.Favorite
                else -> Trust.Unknown
            },
            actions = listOf(
                ActionButton(ProfileAction.Message, enabled = true, on = false),
                ActionButton(ProfileAction.Favorite, enabled = !blocked, on = favorite && !blocked),
                ActionButton(ProfileAction.Verify, enabled = !blocked && !verified, on = false),
            ),
            fastTransfer = fastTransfer.takeUnless { blocked },
            block = if (blocked) BlockRow.Unblock else BlockRow.Block,
            hasMenu = (paired || verified) && !blocked,
        )
    }
}

private val CHAT = ChatId(1)
private const val CODE = "7C41"
private val FINGERPRINT = listOf("7C41", "E0B2", "5A9D", "33F8", "C1E6", "08AB", "92D4", "6F17")

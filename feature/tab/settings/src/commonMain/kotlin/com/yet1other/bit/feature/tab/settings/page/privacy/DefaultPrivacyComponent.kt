package com.yet1other.bit.feature.tab.settings.page.privacy

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.BlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.mapper.toModel
import com.yet1other.bit.feature.tab.settings.page.privacy.store.PrivacyStore
import com.yet1other.bit.feature.tab.settings.page.privacy.store.PrivacyStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/** The Verified peers are not shown yet, so their intent does nothing. */
internal class DefaultPrivacyComponent(
    componentContext: ComponentContext,
    storeFactory: PrivacyStoreFactory,
    private val blockedPeers: BlockedPeersComponent.Factory,
    private val onOutput: (PrivacyComponent.Output) -> Unit,
) : PrivacyComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }

    override val model: Value<PrivacyComponent.Model> = store.asValue().map { it.toModel() }

    override val notSaved: Flow<Unit> = store.labels.map { label ->
        when (label) {
            PrivacyStore.Label.NotSaved -> Unit
        }
    }

    private val sheetNavigation = SlotNavigation<SheetConfig>()

    override val sheetSlot: Value<ChildSlot<*, PrivacyComponent.Sheet>> =
        childSlot(
            source = sheetNavigation,
            serializer = SheetConfig.serializer(),
            key = "sheet",
            handleBackButton = true,
            childFactory = ::sheet,
        )

    private fun sheet(config: SheetConfig, context: ComponentContext): PrivacyComponent.Sheet =
        when (config) {
            SheetConfig.Blocked -> PrivacyComponent.Sheet.Blocked(blockedPeers(context, ::onBlockedPeersOutput))
        }

    private fun onBlockedPeersOutput(output: BlockedPeersComponent.Output) {
        when (output) {
            BlockedPeersComponent.Output.Dismissed -> sheetNavigation.dismiss()
        }
    }

    override fun onReadReceiptsToggled() = store.accept(PrivacyStore.Intent.ToggleReadReceipts)

    override fun onTypingIndicatorToggled() = store.accept(PrivacyStore.Intent.ToggleTypingIndicator)

    override fun onEraseSavedToggled() = store.accept(PrivacyStore.Intent.ToggleEraseSaved)

    override fun onBlockedClicked() = sheetNavigation.activate(SheetConfig.Blocked)

    override fun onVerifiedPeerClicked(chat: ChatId) = Unit

    override fun onBackClicked() = onOutput(PrivacyComponent.Output.Back)

    @Serializable
    private sealed interface SheetConfig {
        @Serializable
        data object Blocked : SheetConfig
    }
}

@Inject
internal class DefaultPrivacyComponentFactory(
    private val storeFactory: PrivacyStoreFactory,
    private val blockedPeers: BlockedPeersComponent.Factory,
) : PrivacyComponent.Factory {
    override fun invoke(
        componentContext: ComponentContext,
        onOutput: (PrivacyComponent.Output) -> Unit,
    ): PrivacyComponent = DefaultPrivacyComponent(componentContext, storeFactory, blockedPeers, onOutput)
}

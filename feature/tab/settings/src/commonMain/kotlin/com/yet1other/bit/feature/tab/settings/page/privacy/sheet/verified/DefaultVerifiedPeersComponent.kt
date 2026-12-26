package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.VerifiedPeersComponent.Output
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.mapper.toModel
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.store.VerifiedPeersStoreFactory
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

internal class DefaultVerifiedPeersComponent(
    componentContext: ComponentContext,
    storeFactory: VerifiedPeersStoreFactory,
    private val chats: ChatRepository,
    private val onOutput: (Output) -> Unit,
) : VerifiedPeersComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create() }
    private val scope = coroutineScope()

    override val model: Value<VerifiedPeersComponent.Model> = store.asValue().map { it.toModel(TimeZone.currentSystemDefault()) }

    /** A profile is opened by its chat. Only you have none, and you are not on the list. */
    override fun onPeerClicked(peer: PeerId) {
        scope.launch { chats.privateChat(peer)?.let { onOutput(Output.OpenProfile(it)) } }
    }

    override fun onDismissed() = onOutput(Output.Dismissed)
}

@Inject
internal class DefaultVerifiedPeersComponentFactory(
    private val storeFactory: VerifiedPeersStoreFactory,
    private val chats: ChatRepository,
) : VerifiedPeersComponent.Factory {
    override fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): VerifiedPeersComponent =
        DefaultVerifiedPeersComponent(componentContext, storeFactory, chats, onOutput)
}

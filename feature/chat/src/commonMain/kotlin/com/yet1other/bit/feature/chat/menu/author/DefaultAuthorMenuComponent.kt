package com.yet1other.bit.feature.chat.menu.author

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent.Output
import dev.zacsweers.metro.Inject

internal class DefaultAuthorMenuComponent(
    componentContext: ComponentContext,
    name: PeerName,
    private val onOutput: (Output) -> Unit,
) : AuthorMenuComponent, ComponentContext by componentContext {

    override val model: Value<AuthorMenuComponent.Model> = MutableValue(AuthorMenuComponent.Model(name))

    override fun onMessagePrivatelyClicked() = onOutput(Output.MessagePrivately)

    override fun onBlockClicked() = onOutput(Output.Block)

    override fun onDismissed() = onOutput(Output.Dismissed)
}

@Inject
internal class DefaultAuthorMenuComponentFactory : AuthorMenuComponent.Factory {
    override fun invoke(componentContext: ComponentContext, name: PeerName, onOutput: (Output) -> Unit): AuthorMenuComponent =
        DefaultAuthorMenuComponent(componentContext, name, onOutput)
}

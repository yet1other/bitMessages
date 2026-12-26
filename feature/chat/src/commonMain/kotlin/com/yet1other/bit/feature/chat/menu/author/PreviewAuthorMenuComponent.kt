package com.yet1other.bit.feature.chat.menu.author

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.PeerName

/** For Compose previews and UI tests. */
class PreviewAuthorMenuComponent(
    name: PeerName = PeerName(nickname = "Alex", code = "B71C"),
    private val onOutput: (AuthorMenuComponent.Output) -> Unit = {},
) : AuthorMenuComponent {
    override val model: Value<AuthorMenuComponent.Model> = MutableValue(AuthorMenuComponent.Model(name))

    override fun onMessagePrivatelyClicked() = onOutput(AuthorMenuComponent.Output.MessagePrivately)
    override fun onBlockClicked() = onOutput(AuthorMenuComponent.Output.Block)
    override fun onDismissed() = onOutput(AuthorMenuComponent.Output.Dismissed)
}

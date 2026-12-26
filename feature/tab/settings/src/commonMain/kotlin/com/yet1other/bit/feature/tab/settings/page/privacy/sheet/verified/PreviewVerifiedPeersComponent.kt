package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import kotlinx.datetime.LocalDate

/** For Compose previews and UI tests: [count] people, Sam and Mariam first; 0: "No verified peers yet." */
class PreviewVerifiedPeersComponent(count: Int = 2, private val onOutput: (VerifiedPeersComponent.Output) -> Unit = {}) : VerifiedPeersComponent {
    override val model: Value<VerifiedPeersComponent.Model> = MutableValue(
        VerifiedPeersComponent.Model(
            List(count) { index ->
                val name = listOf("Sam K.", "Mariam", "Konstantin Alexandrovich", "Nino")[index % 4]
                VerifiedPeersComponent.Item(
                    peer = PeerId(index.toLong()),
                    name = PeerName(name, (0x7C41 + index).toString(16).uppercase()),
                    initial = name.take(1),
                    avatar = Avatar.Shape(index = index % 8, color = index % 8),
                    since = LocalDate(2026, 11, 12),
                )
            },
        ),
    )

    override fun onPeerClicked(peer: PeerId) = onOutput(VerifiedPeersComponent.Output.OpenProfile(ChatId(peer.value)))

    override fun onDismissed() = onOutput(VerifiedPeersComponent.Output.Dismissed)
}

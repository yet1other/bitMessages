package com.yet1other.bit.feature.tab.outbox

import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Item
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Preview
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Reason
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.Recipient
import com.yet1other.bit.feature.tab.outbox.OutboxComponent.TimeLeft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** For Compose previews and UI tests: the design's Outbox states. Cancel removes a card, Send again requeues it. */
class PreviewOutboxComponent(state: State = State.Normal) : OutboxComponent {

    enum class State {
        /** Levan out of range, Camp B delivered to 3 of 7, Sam's photo waiting for a direct link. */
        Normal,

        /** "Nothing waiting". */
        Empty,

        /** Nobody nearby since 14:40. */
        NoPeers,

        /** Two failed (time limit ended), two waiting. */
        Error,
    }

    private val mutableModel = MutableValue(buildModel(items(state)))
    override val model: Value<OutboxComponent.Model> = mutableModel
    override val notices: Flow<OutboxComponent.Notice> = emptyFlow()

    override fun onCancelClicked(key: MessageKey) {
        mutableModel.value = buildModel(mutableModel.value.items.filterNot { it.key == key })
    }

    override fun onRetryClicked(key: MessageKey) {
        mutableModel.value = buildModel(
            mutableModel.value.items.map {
                if (it.key == key && it.failed) {
                    it.copy(failed = false, reason = Reason.PeerOutOfRange("14:40"), timeLeft = TimeLeft.FailsIn(72))
                } else {
                    it
                }
            },
        )
    }

    private fun buildModel(items: List<Item>) = OutboxComponent.Model(
        items = items,
        waiting = items.count { !it.failed },
        failed = items.count { it.failed },
    )

    private companion object {
        val LEVAN = ChatId(3)
        val MARIAM = ChatId(1)
        val SAM = ChatId(2)
        val CAMP_B = ChatId(5)
        val CODES = mapOf(LEVAN to "0D44", MARIAM to "C7E1", SAM to "7C41")
        val AVATARS = mapOf(
            LEVAN to Avatar.Letter(color = 11),
            MARIAM to Avatar.Shape(index = 17, color = 0),
            SAM to Avatar.Emoji(index = 5, color = 13),
        )

        fun item(
            key: String,
            chat: ChatId,
            name: String,
            colorIndex: Int,
            preview: Preview,
            reason: Reason,
            timeLeft: TimeLeft?,
            group: Boolean = false,
            progress: Float? = null,
            failed: Boolean = false,
        ) = Item(
            key = MessageKey(key),
            chat = chat,
            recipient = if (group) Recipient.Group(name) else Recipient.Person(PeerName(name, CODES.getValue(chat))),
            initials = if (group) name.split(' ').joinToString("") { it.take(1) } else name.take(1),
            colorIndex = colorIndex,
            preview = preview,
            reason = reason,
            progress = progress,
            timeLeft = timeLeft,
            failed = failed,
            avatar = AVATARS[chat],
        )

        fun levan(reason: Reason, hours: Int) =
            item("01", LEVAN, "Levan", 2, Preview.Text("Did you get the map photo?"), reason, TimeLeft.FailsIn(hours))

        fun sam(preview: Preview, reason: Reason, hours: Int) =
            item("02", SAM, "Sam K.", 5, preview, reason, TimeLeft.FailsIn(hours))

        fun mariam(reason: Reason, timeLeft: TimeLeft?, failed: Boolean = false) = item(
            "03", MARIAM, "Mariam Beridze", 0, Preview.Text("See you at the north gate at 18:00"), reason, timeLeft,
            failed = failed,
        )

        fun campB(reason: Reason, progress: Float) = item(
            "04", CAMP_B, "Camp B", 6, Preview.Text("Fire moved to 19:30"), reason, TimeLeft.FailsIn(71),
            group = true, progress = progress,
        )

        fun items(state: State): List<Item> =
            when (state) {
                State.Normal -> listOf(
                    levan(Reason.PeerOutOfRange("13:05"), 70),
                    campB(Reason.DeliveredTo(3, 7), progress = 3 / 7f),
                    sam(Preview.Photo("Water point"), Reason.WaitsUntilNearby, 71),
                )
                State.Empty -> emptyList()
                State.NoPeers -> listOf(
                    mariam(Reason.NoPeersNearby("14:40"), TimeLeft.FailsIn(71)),
                    sam(Preview.Text("Reply when you are back in range"), Reason.NoPeersNearby("14:40"), 71),
                    levan(Reason.NoPeersNearby("14:40"), 70),
                    campB(Reason.WaitingForMembers(7), progress = 0f),
                )
                State.Error -> listOf(
                    mariam(Reason.NotDelivered, timeLeft = null, failed = true),
                    item(
                        "05", CAMP_B, "Camp B", 6, Preview.Text("Water point is closed tonight"),
                        Reason.NotDeliveredTo(4), TimeLeft.PartlyDelivered(3, 7), group = true, failed = true,
                    ),
                    sam(Preview.Text("Reply when you are back in range"), Reason.PeerOutOfRange("14:20"), 47),
                    levan(Reason.PeerOutOfRange("13:05"), 46),
                )
            }
    }
}

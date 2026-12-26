package com.yet1other.bit.feature.tab.chats

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.tab.chats.page.archive.ArchiveComponent
import com.yet1other.bit.feature.tab.chats.sheet.network.NetworkSheetComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/**
 * C2 Home: the title with the network chip, the Live area row, the chats in one flat list, the Archived row, the
 * FAB menu and the snackbars. The network details are a sheet in [sheetSlot]; the archive is a page over the list
 * in [pageSlot].
 *
 * The Model carries capabilities: [Model.actions] (swipe, long-press selection and the rows' custom actions),
 * [Model.fab], [Model.liveArea] and [Model.archived] hold only what the domain supports. The Default shows the
 * private chats, search, the network chip, the Live area row, and pin, mute and archive with the Archived page;
 * Delete chat, groups (M6) and the FAB items (New chat M3, New group M6, Scan QR code M5) come later.
 * [PreviewChatsComponent] draws every state of the design.
 *
 * A long press on the title starts the emergency wipe's countdown (ADR-039, amendment of 2026-12-22), which
 * [wipeCountdown] shows in a snackbar. The countdown itself runs in `WipeService`.
 */
interface ChatsComponent : BackHandlerOwner {
    val model: Value<Model>

    /** A change the phone could not store; [model] shows the stored one again. */
    val notSaved: Flow<Unit>

    val sheetSlot: Value<ChildSlot<*, Sheet>>

    val pageSlot: Value<ChildSlot<*, Page>>

    val wipeCountdown: Value<WipeCountdown>

    fun onSearchChanged(query: String)

    /** Opens the chat; in selection mode it selects or unselects the row instead. */
    fun onChatClicked(id: ChatId)

    /** Starts the selection when [Model.actions] is not empty. */
    fun onChatLongClicked(id: ChatId)

    /** A swipe (right = Pin, left = Archive) or a screen-reader custom action on one row. */
    fun onChatAction(id: ChatId, action: ChatAction)

    /** An action of the selection bar, on every selected row. */
    fun onSelectionAction(action: ChatAction)

    fun onSelectionCancelled()

    /** The network chip: opens the network details sheet. */
    fun onNetworkClicked()

    /** The button on the Bluetooth card: turn Bluetooth on, or allow it when it is not allowed. */
    fun onBluetoothActionClicked()

    fun onLiveAreaClicked()

    fun onArchivedClicked()

    fun onFabActionClicked(action: FabAction)

    /** Undo on the snackbar. */
    fun onSnackbarActionClicked()

    fun onSnackbarDismissed()

    /** Scrim tap or swipe down on the sheet. */
    fun onSheetDismissed()

    /** The title was pressed for half a second: the countdown to the wipe starts. The finger may lift. */
    fun onTitleLongPressed()

    /** Cancel on the countdown's snackbar, or a swipe on it: nothing is erased. */
    fun onWipeCancelled()

    /**
     * Another window took the focus while the app stays in front: the notification shade, a system dialog. On Android
     * that is not a pause, so only the UI sees it. A countdown that may be covered stops as if the list had left the screen.
     */
    fun onWindowFocusLost()

    /** "Nothing erased" was read or swiped away. */
    fun onWipeNoticeDismissed()

    data class Model(
        val query: String,
        val network: NetworkChip,
        /** The Live area row; null until the Live area reports its count. */
        val liveArea: LiveArea?,
        /**
         * One list, every kind of chat together: Saved messages (C16) and the pinned chats first, then the others,
         * each newest activity first.
         */
        val rows: List<Row>,
        /** The Archived row at the bottom with its count; null when nothing is archived. */
        val archived: Int?,
        /**
         * Unread messages in the archived chats, shown on the Archived row as a neutral badge (Ruslan, 2026-12-16).
         * Only muted chats stay archived when their peer writes, so these are always muted chats' messages.
         */
        val archivedUnread: Int = 0,
        /** Why the list is empty; null when it has rows. */
        val empty: Empty?,
        /** Long-press selection; null when not selecting. */
        val selection: Selection?,
        /** What a row can do: swipe (right = Pin, left = Archive, each only when present), bulk and custom actions. */
        val actions: Set<ChatAction>,
        /** The FAB menu items; no FAB when empty. */
        val fab: List<FabAction>,
        val snackbar: Snackbar?,
    )

    /** The chip at the end of the top bar: radar and the area count, or bluetooth_disabled in the error colour. */
    data class NetworkChip(
        val bluetooth: Bluetooth,
        /** Peers reachable now; null while unknown. */
        val inArea: Int?,
    )

    /**
     * [On]: the mesh can run. [Off]: the Bluetooth adapter is off (the design's error state; the domain cannot tell
     * this yet). [NotAllowed]: the Bluetooth permission is refused. [LocationOff]: Android 10 and 11 with location
     * services off, so scans find nothing.
     */
    enum class Bluetooth { On, Off, NotAllowed, LocationOff }

    /** "Live area · 12 in this area · Public". */
    data class LiveArea(val inArea: Int)

    data class Row(
        val id: ChatId,
        /** The nickname, else the code ("3F2A"); the group's name; empty for Saved messages. */
        val name: String,
        /** One letter for a person, two for a group ("CB"). */
        val initials: String,
        /** Identity colour 0..7; null when unknown. */
        val colorIndex: Int?,
        /**
         * What kind of chat this row is. [ChatKind.Saved] (C16): the bookmark avatar and its own name; always
         * [pinned], never selected, unpinned or archived. [ChatKind.Group]: the group icon. [ChatKind.Private]: a
         * peer, named by [peer].
         */
        val kind: ChatKind,
        val reach: Reach,
        val pinned: Boolean,
        val muted: Boolean,
        /** Unread messages; the badge is neutral when [muted]. */
        val unread: Int,
        /** Null when the chat has no message yet. */
        val preview: Preview?,
        val time: Time,
        /** Who the chat is with: drawn as the nickname and the code apart (ADR-055 §2). Null when it is not with one person. */
        val peer: PeerName? = null,
        /** Null when it is not known: [initials] on [colorIndex]. */
        val avatar: Avatar? = null,
        /** The peer is typing to you now: "typing…" takes the place of [preview], as in the chat's header. */
        val typing: Boolean = false,
        /**
         * What was written and not sent, on one line: "Draft: …" takes the place of [preview]. Null with unread messages: those
         * come first. The UI leaves it out of the chat that is open in the other pane.
         */
        val draft: String? = null,
        /** You blocked the peer: "Blocked" takes the place of [preview], and [reach] is [Reach.OutOfRange]. */
        val blocked: Boolean = false,
        /** The verified badge after the name; never of somebody you blocked. */
        val verified: Boolean = false,
    )

    /** Read in the row's label; the avatar has the radar badge for [Nearby] and [ViaHops]. */
    sealed interface Reach {
        data object Nearby : Reach
        data class ViaHops(val hops: Int) : Reach
        data object OutOfRange : Reach

        /** Saved messages: smartphone "Only on this phone". */
        data object OnThisPhone : Reach
    }

    sealed interface Preview {
        /**
         * [sender]: the group member who wrote it ("Ana: …"); [status]: own messages only. [voice]: the length of a voice
         * note ("0:12", "Voice message, 0:12"); [text] is empty then. [needsUpdate]: content this build cannot open
         * ("Update bitMessages to open this"); [text] is empty and [voice] null then. [photo]: "Photo", or "Photo · Water point" with
         * [text] as its caption. [file]: "trail-map.pdf" in the same way.
         */
        data class Message(
            val text: String,
            val mine: Boolean,
            val sender: String?,
            val status: Status?,
            val voice: String? = null,
            val needsUpdate: Boolean = false,
            val photo: Boolean = false,
            val file: String? = null,
        ) : Preview

        /** "Sam reacted 👍 to “Bring the power bank”": stays until the next message (pass 4). */
        data class Reaction(val reactor: String, val emoji: String, val quote: String) : Preview
    }

    /** The own last message. Read and Delivered share the done_all icon; the label tells them apart. */
    enum class Status { Queued, Sending, Sent, Delivered, Read, Failed }

    /** The row time: the clock today, the weekday this week, else the date. */
    sealed interface Time {
        /** "14:32". */
        data class Today(val clock: String) : Time
        data class ThisWeek(val day: DayOfWeek) : Time
        data class Earlier(val date: LocalDate) : Time
    }

    enum class Empty {
        /** "No chats yet": the peers in the area from [NetworkChip.inArea], "Open live area" when [Model.liveArea]. */
        NoChats,

        /** The search found nothing. */
        NoResults,
    }

    data class Selection(val ids: Set<ChatId>)

    enum class ChatAction { Pin, Mute, Archive, Delete }

    enum class FabAction { NewChat, NewGroup, ScanQrCode }

    sealed interface Snackbar {
        /** "2 chats deleted" with Undo. */
        data class Deleted(val count: Int) : Snackbar

        /** "You left the area. 2 groups are out of range." Shown once. */
        data class LeftArea(val groups: Int) : Snackbar
    }

    sealed interface WipeCountdown {
        data object Hidden : WipeCountdown

        /**
         * "Erasing all data in 4 s" with Cancel; the count started at [seconds]. [keepsSaved]: "Also erase Saved
         * messages" is off in Settings, so the wipe tries to keep them (ADR-052) and the text must not say that
         * everything goes.
         */
        data class Running(val secondsLeft: Int, val seconds: Int, val keepsSaved: Boolean) : WipeCountdown

        /** "Nothing erased". [leftScreen]: not the user's Cancel, the list left the screen or was covered (another app, the shade). */
        data class Stopped(val leftScreen: Boolean) : WipeCountdown
    }

    sealed interface Sheet {
        class Network(val component: NetworkSheetComponent) : Sheet
    }

    sealed interface Page {
        class Archive(val component: ArchiveComponent) : Page
    }

    sealed interface Output {
        data class OpenChat(val id: ChatId) : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): ChatsComponent
    }
}

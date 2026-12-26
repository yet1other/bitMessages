package com.yet1other.bit.ui.screens.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.resources.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BlockedChatTest {
    @Test
    fun reactionsAreOnlyShownWhereATapDoesNothing() = runComposeUiTest {
        val reactions = ChatComponent.Reactions(listOf(ChatComponent.ReactionChip("👍", count = 2, mine = true, pending = false)), more = 3)
        val onClick = mutableStateOf<((String) -> Unit)?>({})
        setContent {
            AppTheme(darkTheme = false, reduceMotion = true) { MessageReactions(reactions, "Sam", onClick.value, onMoreClick = {}) }
        }
        onAllNodes(hasClickAction()).assertCountEquals(2)

        onClick.value = null
        waitForIdle()
        onAllNodes(hasClickAction()).assertCountEquals(0)
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Role)).assertCountEquals(0)
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).assertCountEquals(2)
    }

    @Test
    fun theComposerComesInTheRoomThatWasKeptForIt() = runComposeUiTest {
        var kept = 0
        var composer = 0
        val empty = ChatComponent.Composer(
            text = "", canSend = false, counter = null, reply = null, toOutbox = false, canAttach = true, voice = ChatComponent.Voice.Available, blocked = false,
        )
        setContent {
            AppTheme(darkTheme = false, reduceMotion = true) {
                Column(Modifier.requiredWidth(360.dp)) {
                    Box(Modifier.onSizeChanged { kept = it.height }) { ComposerPlace() }
                    Box(Modifier.onSizeChanged { composer = it.height }) {
                        ChatComposer(
                            empty, composerWords(ChatKind.Private("3F2A"), empty, "Sam"), "Sam",
                            onTextChange = { _, _ -> }, onSendClick = {}, onAttachClick = {}, onMicClick = {}, onReplyCancel = {}, onEditCancel = {}, onEditedClick = {},
                            windowInsets = WindowInsets(0),
                        )
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(composer, kept)
    }
}

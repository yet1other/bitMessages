package com.yet1other.bit.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * How a person is named on screen: the nickname, then "#3F2A" as an element of its own, muted and monospaced (ADR-055 §2).
 * They are never one string: a nickname that ends in a code, or that turns the text around it, cannot pass for the code.
 * A long nickname is cut, the code never is. Without a nickname the code is the name ("Peer 3F2A"), or in a list of chats
 * the code alone ([codeAlone], "3F2A"). A search marks what it found in the nickname ([nicknameMark]) or the code ([codeMark]).
 */
@Composable
internal fun PeerNameLine(
    name: PeerName,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    maxLines: Int = 1,
    codeAlone: Boolean = false,
    nicknameMark: IntRange? = null,
    codeMark: IntRange? = null,
) {
    val nickname = name.nickname
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = when {
                nickname != null -> markedText(nickname, nicknameMark)
                codeAlone -> markedText(name.code, codeMark)
                else -> AnnotatedString(stringResource(Res.string.peer_name, name.code))
            },
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (nickname != null) PeerCode(name.code, mark = codeMark)
    }
}

/** "#3F2A", for a line that names somebody inside a sentence; else use [PeerNameLine]. */
@Composable
internal fun PeerCode(code: String, modifier: Modifier = Modifier, mark: IntRange? = null) {
    Text(
        text = markedText("#$code", mark?.let { it.first + 1..it.last + 1 }),
        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

/**
 * The name inside a sentence ("Alex joined the area"): the nickname, else "Peer 3F2A". The nickname is isolated (FSI, PDI),
 * so one in another direction leaves the words around it in order.
 */
@Composable
internal fun peerNameText(name: PeerName): String =
    name.nickname?.let { "\u2068$it\u2069" } ?: stringResource(Res.string.peer_name, name.code)

/** [peerNameText] with the code ("Alex #B71C"), for a sentence that may be about somebody with the same nickname. The code is always last. */
@Composable
internal fun peerNameWithCode(name: PeerName): String = if (name.nickname == null) peerNameText(name) else "${peerNameText(name)} #${name.code}"

/** What a screen reader says for [PeerNameLine]: "Alex, verified, fingerprint starts B71C". */
@Composable
internal fun peerNameSpoken(name: PeerName, verified: Boolean = false): String {
    val who = peerNameText(name).let { if (verified) stringResource(Res.string.live_nickname_verified, it) else it }
    return if (name.nickname == null) who else stringResource(Res.string.live_nickname_fingerprint, who, name.code)
}

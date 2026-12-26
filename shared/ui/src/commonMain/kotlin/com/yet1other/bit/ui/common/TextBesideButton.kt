package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * [content] is a text and its button: the button stands at the end of the row, or under the text when the text would have to wrap in
 * less than [minTextWidth]. A long name, a long word on the button, a narrow screen or a large font can each cause that.
 * [minTextWidth] is for font scale 1 and grows as body text does; as one large sp value it would hardly grow on Android.
 */
@Composable
internal fun TextBesideButton(minTextWidth: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (text, button), constraints ->
        val gap = 12.dp.roundToPx()
        val placedButton = button.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val room = constraints.maxWidth - placedButton.width - gap
        val beside = room >= minTextWidth.toPx() * (BodySize.sp.toPx() / BodySize.dp.toPx()) || text.maxIntrinsicWidth(Constraints.Infinity) <= room
        val placedText = text.measure(Constraints(maxWidth = if (beside) room else constraints.maxWidth))
        if (beside) {
            val height = maxOf(placedText.height, placedButton.height)
            layout(constraints.maxWidth, height) {
                placedText.placeRelative(0, (height - placedText.height) / 2)
                placedButton.placeRelative(constraints.maxWidth - placedButton.width, (height - placedButton.height) / 2)
            }
        } else {
            val top = placedText.height + 8.dp.roundToPx()
            layout(constraints.maxWidth, top + placedButton.height) {
                placedText.placeRelative(0, 0)
                placedButton.placeRelative(0, top)
            }
        }
    }
}

private const val BodySize = 14

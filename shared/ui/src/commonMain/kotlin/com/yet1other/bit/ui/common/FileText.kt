package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.home_preview_file
import com.yet1other.bit.resources.home_preview_file_label
import com.yet1other.bit.resources.home_preview_file_label_caption
import org.jetbrains.compose.resources.stringResource

/** A file in one line: "trail-map.pdf", or "trail-map.pdf · Water point" with a [caption]. */
@Composable
internal fun fileText(name: String, caption: String): String =
    if (caption.isEmpty()) name else stringResource(Res.string.home_preview_file, name, caption)

/** As [fileText], read "File, trail-map.pdf, Water point". */
@Composable
internal fun fileSpoken(name: String, caption: String): String =
    if (caption.isEmpty()) {
        stringResource(Res.string.home_preview_file_label, name)
    } else {
        stringResource(Res.string.home_preview_file_label_caption, name, caption)
    }

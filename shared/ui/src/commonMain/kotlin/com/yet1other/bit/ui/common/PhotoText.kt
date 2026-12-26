package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.chat_kind_photo
import com.yet1other.bit.resources.home_preview_photo
import com.yet1other.bit.resources.home_preview_photo_label
import org.jetbrains.compose.resources.stringResource

/** A photo in one line: "Photo", or "Photo · Water point" with a [caption]. */
@Composable
internal fun photoText(caption: String): String =
    if (caption.isEmpty()) stringResource(Res.string.chat_kind_photo) else stringResource(Res.string.home_preview_photo, caption)

/** As [photoText], read "Photo, Water point". */
@Composable
internal fun photoSpoken(caption: String): String =
    if (caption.isEmpty()) stringResource(Res.string.chat_kind_photo) else stringResource(Res.string.home_preview_photo_label, caption)

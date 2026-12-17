package com.yet1other.bit.ui.screens.tab.settings.page.backgrounds

import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.background_aurora
import com.yet1other.bit.resources.background_doodles
import com.yet1other.bit.resources.background_flow
import com.yet1other.bit.resources.background_mesh
import com.yet1other.bit.resources.background_none
import com.yet1other.bit.resources.background_ridges
import com.yet1other.bit.resources.background_signals
import com.yet1other.bit.resources.background_terrain
import org.jetbrains.compose.resources.StringResource

/** The name a chat background shows under its tile, in the preview and to screen readers. */
internal val ChatBackground.label: StringResource
    get() = when (this) {
        ChatBackground.None -> Res.string.background_none
        ChatBackground.Ridges -> Res.string.background_ridges
        ChatBackground.Flow -> Res.string.background_flow
        ChatBackground.Aurora -> Res.string.background_aurora
        ChatBackground.Terrain -> Res.string.background_terrain
        ChatBackground.Doodles -> Res.string.background_doodles
        ChatBackground.Mesh -> Res.string.background_mesh
        ChatBackground.Signals -> Res.string.background_signals
    }

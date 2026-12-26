package com.yet1other.bit.ui.screens.tab.main.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.feature.tab.main.search.PreviewSearchComponent
import com.yet1other.bit.feature.tab.main.search.SearchComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.chat_body_needs_update
import com.yet1other.bit.resources.home_preview_voice
import com.yet1other.bit.resources.ic_arrow_back
import com.yet1other.bit.resources.ic_block
import com.yet1other.bit.resources.ic_close
import com.yet1other.bit.resources.ic_history
import com.yet1other.bit.resources.ic_reach_nearby
import com.yet1other.bit.resources.ic_search
import com.yet1other.bit.resources.profile_trust_blocked
import com.yet1other.bit.resources.saved_title
import com.yet1other.bit.resources.search_all_chats
import com.yet1other.bit.resources.search_close
import com.yet1other.bit.resources.search_everyone
import com.yet1other.bit.resources.search_group_chats
import com.yet1other.bit.resources.search_group_people
import com.yet1other.bit.resources.search_no_results
import com.yet1other.bit.resources.search_no_results_hint
import com.yet1other.bit.resources.search_recent
import com.yet1other.bit.resources.search_recent_clear_all
import com.yet1other.bit.resources.search_recent_remove
import com.yet1other.bit.resources.search_results_count
import com.yet1other.bit.resources.tab_search_chats
import com.yet1other.bit.resources.tab_search_people
import com.yet1other.bit.ui.common.AvatarBadge
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.CompactSearchField
import com.yet1other.bit.ui.common.EmptyPage
import com.yet1other.bit.ui.common.EmptyState
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.SavedAvatar
import com.yet1other.bit.ui.common.SearchButton
import com.yet1other.bit.ui.common.SectionHeader
import com.yet1other.bit.ui.common.fileText
import com.yet1other.bit.ui.common.markedText
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.photoText
import com.yet1other.bit.ui.common.rememberAppMotion
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * [SearchComponent.backProgress] for drawing: it follows the finger at once, and a cancelled gesture (the value
 * dropping to 0) springs back on fast spatial instead of jumping.
 */
@Composable
internal fun SearchComponent.rememberBackProgress(): State<Float> {
    val raw by backProgress.subscribeAsState()
    val motion = rememberAppMotion()
    val shown = remember { Animatable(raw) }
    LaunchedEffect(raw) {
        if (raw == 0f) shown.animateTo(0f, motion.fastSpatial()) else shown.snapTo(raw)
    }
    return shown.asState()
}

/**
 * True where the tabs have no floating bar (the rail, N4): Chats and People then keep a search circle in their own
 * top row, which widens into the field in place. Provided by the tabs.
 */
internal val LocalSearchInTopRow = staticCompositionLocalOf { false }

/** "Search chats" or "Search people": what the closed field says and the open one hints. */
@Composable
internal fun searchPlaceholder(origin: SearchComponent.Origin): String = stringResource(
    when (origin) {
        SearchComponent.Origin.Chats -> Res.string.tab_search_chats
        SearchComponent.Origin.People -> Res.string.tab_search_people
    },
)

/**
 * N3 v3: the tab's list in its search state, drawn in the tab's place while search is open. Nothing typed: Recent
 * (up to five, removable), then the whole list ("All chats" or "Everyone"). Typing: the results grouped under
 * Chats or People with the match marked. No results: what was searched and where search looks. The result count
 * is announced politely once typing stops. A back gesture fades the list to 70 %.
 *
 * [contentPadding]: the system bars; [above] and [below]: the app's own bars inside them, which the list scrolls under;
 * [aboveList]: a top row outside this list.
 */
@Composable
internal fun SearchList(
    component: SearchComponent,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    above: Dp = 0.dp,
    below: Dp = 0.dp,
    aboveList: Dp = 0.dp,
) {
    val model by component.model.subscribeAsState()
    val backProgress by component.rememberBackProgress()
    val origin = component.origin
    Box(modifier.graphicsLayer { alpha = 1f - BackFade * backProgress }) {
        LazyColumn(
            state = rememberLazyListState(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding() + above,
                bottom = contentPadding.calculateBottomPadding() + below,
            ),
        ) {
            searchItems(model, component, origin, above = above + aboveList, below = below)
        }
        ResultCount(model)
    }
}

private const val BackFade = 0.3f

private fun LazyListScope.searchItems(
    model: SearchComponent.Model,
    component: SearchComponent,
    origin: SearchComponent.Origin,
    above: Dp,
    below: Dp,
) {
    val results = model.results
    when {
        model.query.isBlank() -> {
            if (model.recents.isNotEmpty()) {
                item(key = "recent-header", contentType = "header") {
                    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(stringResource(Res.string.search_recent), Modifier.weight(1f))
                        TextButton(onClick = component::onRecentsCleared) {
                            Text(stringResource(Res.string.search_recent_clear_all))
                        }
                    }
                }
                items(model.recents, key = { "recent-$it" }, contentType = { "recent" }) { query ->
                    RecentRow(
                        query = query,
                        onClick = { component.onRecentClicked(query) },
                        onRemove = { component.onRecentRemoved(query) },
                    )
                }
            }
            if (model.everyone.isNotEmpty()) {
                item(key = "everyone-header", contentType = "header") {
                    SectionHeader(
                        stringResource(
                            if (origin == SearchComponent.Origin.Chats) Res.string.search_all_chats else Res.string.search_everyone,
                        ),
                    )
                }
                items(model.everyone, key = { "all-${it.id.value}" }, contentType = { "hit" }) { hit ->
                    HitRow(hit, onClick = { component.onResultClicked(hit.id) })
                }
            }
        }
        results == null -> Unit
        results.count == 0 -> item(key = "none", contentType = "none") {
            EmptyPage(above, below) { NoResults(results.query) }
        }
        else -> {
            val hits = results.chats + results.people
            item(key = "group-header", contentType = "header") {
                SectionHeader(
                    stringResource(
                        if (results.chats.isNotEmpty()) Res.string.search_group_chats else Res.string.search_group_people,
                    ),
                )
            }
            items(hits, key = { "hit-${it.id.value}" }, contentType = { "hit" }) { hit ->
                HitRow(hit, onClick = { component.onResultClicked(hit.id) })
            }
        }
    }
}

@Composable
private fun RecentRow(query: String, onClick: () -> Unit, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = AppTokens.Size.touchTarget + 8.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_history),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Text(
            text = query,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onRemove) {
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = stringResource(Res.string.search_recent_remove, query),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

/** Avatar, the name and the code with the match marked, the last message under it (Chats). Read as the name, then the line. */
@Composable
private fun HitRow(hit: SearchComponent.ChatHit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (hit.line != null || hit.blocked) RowHeight else PersonRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hit.kind == ChatKind.Saved) {
            SavedAvatar(size = AvatarSize.Medium)
        } else {
            PeerAvatar(
                avatar = hit.avatar,
                initial = hit.initials,
                colorIndex = hit.colorIndex,
                size = AvatarSize.Medium,
                modifier = if (hit.blocked) Modifier.alpha(AppTokens.Opacity.disabledContent) else Modifier,
                badge = if (hit.nearby) {
                    { AvatarBadge(painterResource(Res.drawable.ic_reach_nearby), size = 18.dp) }
                } else {
                    null
                },
            )
        }
        Column(Modifier.weight(1f)) {
            val name = hit.name
            if (name == null) {
                Text(
                    text = stringResource(Res.string.saved_title),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                val spoken = if (name.nickname != null) peerNameSpoken(name) else name.code
                PeerNameLine(
                    name = name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                    codeAlone = true,
                    nicknameMark = hit.nicknameMatch,
                    codeMark = hit.codeMatch,
                )
            }
            if (hit.blocked) BlockedLine()
            hit.line?.takeUnless { hit.blocked }?.let { line ->
                Text(
                    // The same words as on the Chats row.
                    text = when {
                        hit.needsUpdate -> AnnotatedString(stringResource(Res.string.chat_body_needs_update))
                        hit.photo -> photoText(line).let { text ->
                            val before = text.length - line.length
                            markedText(text, hit.lineMatch?.let { it.first + before..it.last + before })
                        }
                        hit.file != null -> fileText(hit.file!!, line).let { text ->
                            val before = text.length - line.length
                            markedText(text, hit.fileMatch ?: hit.lineMatch?.let { it.first + before..it.last + before })
                        }
                        else -> hit.voice?.let { AnnotatedString(stringResource(Res.string.home_preview_voice, it)) }
                            ?: markedText(line, hit.lineMatch)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val RowHeight = 72.dp
private val PersonRowHeight = 56.dp

/** Says what was searched and where search looks, so nobody takes it for a fault or a lost message. */
@Composable
private fun NoResults(query: String) {
    EmptyState(
        title = stringResource(Res.string.search_no_results, query),
        icon = painterResource(Res.drawable.ic_search),
        body = stringResource(Res.string.search_no_results_hint),
        iconShape = null,
    )
}

@Composable
private fun BlockedLine() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space75), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(Res.drawable.ic_block), contentDescription = null, tint = color, modifier = Modifier.size(AppTokens.Size.iconMedium))
        Text(stringResource(Res.string.profile_trust_blocked), style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/** Announced politely once typing stops: "5 results", or the no-results line. Not drawn. */
@Composable
private fun ResultCount(model: SearchComponent.Model) {
    val results = model.results ?: return
    val text = if (results.count == 0) {
        stringResource(Res.string.search_no_results, results.query)
    } else {
        pluralStringResource(Res.plurals.search_results_count, results.count, results.count)
    }
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = text
        },
    )
}

/**
 * Search in the tab's own top row, for the rail (N4): the glass circle at the end of the row, which widens into
 * the compact field across the row while open, with a back arrow in front that closes it. No filter chips.
 */
@Composable
internal fun TopRowSearch(component: SearchComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val backProgress by component.rememberBackProgress()
    val motion = rememberAppMotion()
    val placeholder = searchPlaceholder(component.origin)
    val open by animateFloatAsState(if (model.active) 1f else 0f, motion.defaultSpatial())
    if (!model.active) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            SearchButton(onClick = component::onOpen, contentDescription = placeholder)
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { if (motion.reduceMotion) alpha = 1f - BackFade * backProgress },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = component::onCloseClicked) {
            Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.search_close))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            CompactSearchField(
                query = model.query,
                placeholder = placeholder,
                onQueryChange = component::onQueryChanged,
                onSubmit = component::onSearchSubmitted,
                onClose = component::onCloseClicked,
                startPadding = 12.dp,
                // Widens from the circle at the row's end, right edge fixed.
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val p = if (motion.reduceMotion) 1f else open * (1f - backProgress)
                        val width = lerp(SearchCircle.toPx(), constraints.maxWidth.toFloat(), p).toInt()
                        // At least the 48 dp circle; taller when a large font needs it.
                        val placeable = measurable.measure(
                            Constraints(width, width, SearchCircle.roundToPx(), constraints.maxHeight),
                        )
                        layout(width, placeable.height) { placeable.place(0, 0) }
                    }
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh),
            )
        }
    }
}

private val SearchCircle = 48.dp

@Preview
@Composable
private fun SearchEmptyPreview() {
    AppTheme { SearchList(PreviewSearchComponent(PreviewSearchComponent.empty()), PaddingValues()) }
}

@Preview
@Composable
private fun SearchResultsPreview() {
    AppTheme(darkTheme = true) { SearchList(PreviewSearchComponent(PreviewSearchComponent.results()), PaddingValues()) }
}

@Preview
@Composable
private fun SearchNoResultsPreview() {
    AppTheme { SearchList(PreviewSearchComponent(PreviewSearchComponent.none()), PaddingValues()) }
}

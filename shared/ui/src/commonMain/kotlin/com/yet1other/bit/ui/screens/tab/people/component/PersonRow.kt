package com.yet1other.bit.ui.screens.tab.people.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.yet1other.bit.feature.tab.people.PeopleComponent
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.home_row_hops
import com.yet1other.bit.resources.ic_radar
import com.yet1other.bit.resources.ic_star_filled
import com.yet1other.bit.resources.ic_verified
import com.yet1other.bit.resources.people_favorite
import com.yet1other.bit.resources.people_seen
import com.yet1other.bit.resources.profile_trust_blocked
import com.yet1other.bit.resources.reach_nearby
import com.yet1other.bit.resources.reach_not_nearby
import com.yet1other.bit.ui.common.AvatarBadge
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.screens.tab.main.dateText
import com.yet1other.bit.ui.screens.tab.main.weekdayText
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A person (design C6/C8, 64 dp): the avatar with the radar badge while reachable, the name with the verified
 * and favorite icons, and "Nearby", "Via 2 hops" or "Seen 14:32". One stop for screen readers ("Sam K.,
 * verified, favorite. Via 2 hops"). [clickModifier] replaces the click (New group's toggleable row); [trailing]
 * draws after the text (its checkbox); [highlighted] marks the profile open in the other pane.
 */
@Composable
internal fun PersonRow(
    person: PeopleComponent.Person,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    role: Role = Role.Button,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    clickModifier: Modifier? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (highlighted) colors.secondaryContainer else colors.surface
    val label = personLabel(person)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .then(clickModifier ?: Modifier.clickable(enabled = enabled, onClickLabel = onClickLabel, role = role, onClick = onClick))
            .clearAndSetSemantics { contentDescription = label }
            .heightIn(min = AppTokens.Spacing.space800)
            .padding(horizontal = AppTokens.Spacing.space200, vertical = AppTokens.Spacing.space100),
        horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space200),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonAvatar(person, ringColor = background)
        Column(Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppTokens.Spacing.space50),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PeerNameLine(
                    name = person.name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f, fill = false),
                    color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = AppTokens.Opacity.disabledContent),
                )
                if (person.verified) TrustIcon(Res.drawable.ic_verified)
                if (person.favorite) TrustIcon(Res.drawable.ic_star_filled)
            }
            Text(
                text = person.reach.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        trailing?.invoke(this)
    }
}

@Composable
internal fun PersonAvatar(person: PeopleComponent.Person, ringColor: Color = MaterialTheme.colorScheme.surface) {
    val radar = painterResource(Res.drawable.ic_radar)
    PeerAvatar(
        avatar = person.avatar,
        initial = person.initial,
        size = AvatarSize.Medium,
        modifier = if (person.reach == PeopleComponent.Reach.Blocked) Modifier.alpha(AppTokens.Opacity.disabledContent) else Modifier,
        badge = if (person.reach !is PeopleComponent.Reach.Seen && person.reach != PeopleComponent.Reach.Blocked) {
            { AvatarBadge(icon = radar, ringColor = ringColor) }
        } else {
            null
        },
    )
}

@Composable
private fun TrustIcon(icon: DrawableResource) {
    Icon(
        painter = painterResource(icon),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(AppTokens.Size.iconMedium),
    )
}

/** "Nearby", "Via 2 hops", "Seen 14:32" or "Blocked". */
@Composable
internal fun PeopleComponent.Reach.text(): String = when (this) {
    PeopleComponent.Reach.Nearby -> stringResource(Res.string.reach_nearby)
    is PeopleComponent.Reach.ViaHops -> pluralStringResource(Res.plurals.home_row_hops, hops, hops)
    is PeopleComponent.Reach.Seen -> at?.let { stringResource(Res.string.people_seen, it.text()) }
        ?: stringResource(Res.string.reach_not_nearby)
    PeopleComponent.Reach.Blocked -> stringResource(Res.string.profile_trust_blocked)
}

@Composable
private fun PeopleComponent.Time.text(): String = when (this) {
    is PeopleComponent.Time.Today -> clock
    is PeopleComponent.Time.ThisWeek -> weekdayText(day)
    is PeopleComponent.Time.Earlier -> dateText(date)
}

/** "Sam K., verified, favorite. Via 2 hops". */
@Composable
internal fun personLabel(person: PeopleComponent.Person): String {
    val name = buildList {
        add(peerNameSpoken(person.name, person.verified))
        if (person.favorite) add(stringResource(Res.string.people_favorite))
    }.joinToString(", ")
    return "$name. ${person.reach.text()}"
}

package com.yet1other.bit.feature.tab.people.mapper

import com.yet1other.bit.domain.peer.Person
import com.yet1other.bit.feature.tab.people.PeopleComponent
import com.yet1other.bit.feature.tab.people.PeopleComponent.Reach
import com.yet1other.bit.feature.tab.people.PeopleComponent.Section
import com.yet1other.bit.feature.tab.people.PeopleComponent.SectionKind
import com.yet1other.bit.feature.tab.people.PeopleComponent.Time
import com.yet1other.bit.feature.tab.people.store.PeopleStore
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * "In this area now" by name, so a row keeps its place while links come and go; "Recently seen" is the rest, the newest
 * first. Somebody who just left still stands in the area, but as "Seen". Blocked people are never in the area. Favorites and Verified come with M5.
 */
internal fun PeopleStore.State.toModel(zone: TimeZone, now: Instant): PeopleComponent.Model {
    val (here, away) = people.orEmpty().partition { it.chat in inArea }
    val sections = if (people.isNullOrEmpty()) {
        emptyList()
    } else {
        listOfNotNull(
            Section(SectionKind.InArea, here.sortedWith(ByName).map { it.toRow(zone, now) }),
            away.takeIf { it.isNotEmpty() }?.let { seen ->
                Section(SectionKind.RecentlySeen, seen.sortedWith(NewestSeenFirst).map { it.toRow(zone, now) })
            },
        )
    }
    return PeopleComponent.Model(
        query = "",
        sections = sections,
        empty = people?.isEmpty() == true,
        canShowMyQrCode = false,
        canScanQrCode = false,
        canRefresh = false,
        refreshing = false,
    )
}

/** People without a nickname after the others, by code. The chat's id makes the order the same every time. */
private val ByName: Comparator<Person> =
    compareBy({ it.peer.nickname == null }, { it.peer.nickname?.lowercase() }, { it.peer.id.code }, { it.chat.value })

/** Without a time last. */
private val NewestSeenFirst: Comparator<Person> =
    compareByDescending<Person> { it.peer.lastSeen ?: Instant.DISTANT_PAST }.then(ByName)

private fun Person.toRow(zone: TimeZone, now: Instant) = PeopleComponent.Person(
    chat = chat,
    name = peer.name,
    initial = peer.name.initial,
    avatar = peer.avatar,
    reach = when {
        peer.blocked -> Reach.Blocked
        nearby -> Reach.Nearby
        else -> Reach.Seen(peer.lastSeen?.toTime(zone, now))
    },
    verified = peer.verified && !peer.blocked,
    favorite = peer.favorite,
)

private fun Instant.toTime(zone: TimeZone, now: Instant): Time {
    val at = toLocalDateTime(zone)
    val days = at.date.daysUntil(now.toLocalDateTime(zone).date)
    return when {
        days <= 0 -> Time.Today("${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}")
        days < 7 -> Time.ThisWeek(at.date.dayOfWeek)
        else -> Time.Earlier(at.date)
    }
}

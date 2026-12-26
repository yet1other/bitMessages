package com.yet1other.bit.feature.tab.people

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.peer.PeopleRepository
import com.yet1other.bit.domain.peer.Person
import com.yet1other.bit.feature.tab.people.PeopleComponent.Reach
import com.yet1other.bit.feature.tab.people.PeopleComponent.SectionKind
import com.yet1other.bit.feature.tab.people.PeopleComponent.Time
import com.yet1other.bit.feature.tab.people.store.PeopleStoreFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PeopleComponentTest {

    private val all = MutableStateFlow<List<Person>?>(null)
    private val repository = object : PeopleRepository {
        override val people: Flow<List<Person>> = all.filterNotNull()
    }
    private val dispatcher = StandardTestDispatcher()
    private val outputs = mutableListOf<PeopleComponent.Output>()
    private val lifecycle = LifecycleRegistry()
    private lateinit var people: PeopleComponent

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(dispatcher)
        lifecycle.resume()
        people = DefaultPeopleComponentFactory(
            PeopleStoreFactory(DefaultStoreFactory(), repository),
            WallClock { NOW.toEpochMilliseconds() },
        )(DefaultComponentContext(lifecycle)) { outputs += it }
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun nearbyIsInTheAreaAndTheRestIsRecentlySeenNewestFirst() {
        show(
            person(1, "Sam", seen = NOW - 3.days),
            person(2, "Nino", nearby = true),
            person(3, "Levan", seen = NOW - 5.minutes),
            person(4, "Ana", nearby = true),
        )

        assertEquals(listOf(SectionKind.InArea to listOf(4L, 2L), SectionKind.RecentlySeen to listOf(3L, 1L)), sections())
        assertFalse(people.model.value.empty)
    }

    @Test
    fun aRowSaysWhoItIsAndWhetherTheyAreHere() {
        show(
            person(1, "sam", nearby = true),
            person(2, null, nearby = true),
            person(3, "\uD83D\uDC31 cat", seen = NOW - 30.days),
            person(4, "Dato", seen = null),
        )

        val (sam, unnamed) = people.model.value.sections[0].people
        assertEquals(PeerName("sam", "0100"), sam.name)
        assertEquals("S", sam.initial)
        assertEquals(Avatar.Shape(0, 0), sam.avatar)
        assertEquals(Reach.Nearby, sam.reach)
        assertEquals(PeerName(null, "0200"), unnamed.name)
        assertEquals("0", unnamed.initial)
        val (cat, dato) = people.model.value.sections[1].people
        assertEquals("\uD83D\uDC31", cat.initial, "an emoji is not cut in half")
        assertIs<Time.Earlier>(assertIs<Reach.Seen>(cat.reach).at)
        assertNull(assertIs<Reach.Seen>(dato.reach).at, "last, and no made-up time")
    }

    @Test
    fun somebodyWhoLeavesStaysInTheAreaFor10Seconds() {
        show(person(1, "Ana", nearby = true), person(2, "Nino", nearby = true))

        show(person(1, "Ana"), person(2, "Nino", nearby = true))
        advance(9_999)
        assertEquals(listOf(SectionKind.InArea to listOf(1L, 2L)), sections())
        assertIs<Reach.Seen>(people.model.value.sections[0].people[0].reach, "the row stays, but does not say Nearby")

        advance(1)
        assertEquals(listOf(SectionKind.InArea to listOf(2L), SectionKind.RecentlySeen to listOf(1L)), sections())
    }

    @Test
    fun somebodyWhoComesBackInTimeDoesNotMoveAndTheNextLeaveCountsAnew() {
        show(person(1, "Ana", nearby = true))
        show(person(1, "Ana"))
        advance(9_000)
        show(person(1, "Ana", nearby = true))
        advance(60_000)
        assertEquals(listOf(SectionKind.InArea to listOf(1L)), sections())

        show(person(1, "Ana"))
        advance(9_999)
        assertEquals(listOf(SectionKind.InArea to listOf(1L)), sections())
        advance(1)
        assertEquals(listOf(SectionKind.InArea to emptyList(), SectionKind.RecentlySeen to listOf(1L)), sections())
    }

    @Test
    fun aChangeWhileSomebodyLeavesDoesNotStartTheirTimeAgain() {
        show(person(1, "Ana", nearby = true))
        show(person(1, "Ana"))
        advance(6_000)
        show(person(1, "Ana"), person(2, "Nino", nearby = true))
        advance(4_000)

        assertEquals(listOf(SectionKind.InArea to listOf(2L), SectionKind.RecentlySeen to listOf(1L)), sections())
    }

    @Test
    fun somebodyWhoComesNearMovesAtOnceAndOneWhoIsGoneFromTheListGoesAtOnce() {
        show(person(1, "Ana"), person(2, "Nino", nearby = true))
        show(person(1, "Ana", nearby = true))

        assertEquals(listOf(SectionKind.InArea to listOf(1L)), sections())
    }

    @Test
    fun emptyIsOnlyWhenThereIsNobodyAtAll() {
        dispatcher.scheduler.runCurrent()
        assertFalse(people.model.value.empty, "not loaded yet")

        show()
        assertTrue(people.model.value.empty)
        assertEquals(emptyList(), sections())

        show(person(1, "Ana"))
        assertFalse(people.model.value.empty)
        assertEquals(listOf(SectionKind.InArea to emptyList(), SectionKind.RecentlySeen to listOf(1L)), sections())
    }

    @Test
    fun aBlockedPersonLeavesTheAreaAtOnceAndSaysBlocked() {
        show(person(1, "Ana", nearby = true), person(2, "Nino", nearby = true))
        show(person(1, "Ana", nearby = true, blocked = true), person(2, "Nino", nearby = true))

        assertEquals(listOf(SectionKind.InArea to listOf(2L), SectionKind.RecentlySeen to listOf(1L)), sections())
        assertEquals<PeopleComponent.Reach>(PeopleComponent.Reach.Blocked, people.model.value.sections.last().people.single().reach)
    }

    @Test
    fun aRowOpensTheProfileOfItsChat() {
        people.onPersonClicked(ChatId(4))

        assertEquals(listOf<PeopleComponent.Output>(PeopleComponent.Output.OpenProfile(ChatId(4))), outputs)
    }

    private fun show(vararg people: Person) {
        all.value = people.toList()
        dispatcher.scheduler.runCurrent()
    }

    private fun advance(ms: Long) {
        dispatcher.scheduler.advanceTimeBy(ms)
        dispatcher.scheduler.runCurrent()
    }

    private fun sections() = people.model.value.sections.map { section -> section.kind to section.people.map { it.chat.value } }

    /** The code of person 3 is "0300". */
    private fun person(id: Long, nickname: String?, nearby: Boolean = false, seen: Instant? = NOW, blocked: Boolean = false) =
        Person(
            peer = Peer(
                id = PeerId(id shl 56),
                nickname = nickname,
                avatar = Avatar.Shape(0, 0),
                verified = false,
                favorite = false,
                blocked = blocked,
                lastSeen = seen,
                known = false,
            ),
            chat = ChatId(id),
            nearby = nearby,
        )

    private companion object {
        val NOW = Instant.parse("2026-12-23T15:00:00Z")
    }
}

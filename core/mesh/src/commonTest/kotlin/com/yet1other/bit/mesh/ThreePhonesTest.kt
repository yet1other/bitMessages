package com.yet1other.bit.mesh

import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.LinkRole
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.transport.link.LinkBudget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Three phones in range of each other, by the number of links each one opens (`docs/drafts/adr-draft-central-budget.md`). */
@OptIn(ExperimentalCoroutinesApi::class)
class ThreePhonesTest {

    private class Phones(private val test: TestScope, val ids: List<PeerId>, central: Int, seed: Long) {
        val air = SimAir(test.backgroundScope, seed) { test.currentTime }
        val links = ids.mapIndexed { i, id ->
            val random = Random(seed * 31 + i)
            DefaultLinkManager(
                id, air.radio("$i"), test.backgroundScope, { test.currentTime }, RandomBytes { random.nextBytes(it) }, budget = LinkBudget(central = central),
            )
        }

        fun neighbors() = links.map { phone -> phone.links.value.values.map { it.neighborHint }.toSet() }
        fun full() = neighbors() == ids.map { ids.toSet() - it }

        /** The links that [phone] opened. */
        fun opened(phone: Int) = links[phone].links.value.values.filter { it.role == LinkRole.Central }.map { it.neighborHint }
    }

    /** The two lower phones linked the highest first, then came into range of each other. */
    private fun TestScope.bothOpenedToTheHighest(central: Int): Phones {
        val phones = Phones(this, listOf(PeerId(1), PeerId(2), PeerId(3)), central, seed = 1)
        phones.air.setInRange("0", "1", false)
        phones.links[0].start()
        phones.links[1].start()
        advanceTimeBy(1_000)
        phones.links[2].start()
        advanceTimeBy(20_000)
        assertEquals(listOf(listOf(PeerId(3)), listOf(PeerId(3))), listOf(phones.opened(0), phones.opened(1)))
        phones.air.setInRange("0", "1", true)
        return phones
    }

    /**
     * The limit of the app's budget of one, not a wish: neither has a slot for the other, and the third, whose slot is
     * free, cannot take a link over, since the lower PeerId keeps its own.
     */
    @Test
    fun withOneLinkToOpenTwoPhonesThatSpentItOnTheThirdNeverLink() = runTest {
        val phones = bothOpenedToTheHighest(central = 1)
        advanceTimeBy(600_000)
        assertEquals(listOf(setOf(PeerId(3)), setOf(PeerId(3)), setOf(PeerId(1), PeerId(2))), phones.neighbors())
    }

    @Test
    fun withTwoTheyLink() = runTest {
        val phones = bothOpenedToTheHighest(central = 2)
        advanceTimeBy(5_000)
        assertEquals(true, phones.full(), "${phones.neighbors()}")
    }

    @Test
    fun withTwoThreePhonesAlwaysLinkFully() {
        for (seed in 1L..150L) runTest {
            val random = Random(seed)
            val phones = Phones(this, List(3) { PeerId(random.nextLong()) }, central = 2, seed)
            phones.links.forEach {
                it.start()
                advanceTimeBy(random.nextLong(3_000))
            }
            advanceTimeBy(20_000)
            repeat(40) {
                assertEquals(true, phones.full(), "seed $seed: ${phones.neighbors()}")
                advanceTimeBy(1_000)
            }
        }
    }
}

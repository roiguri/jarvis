package com.jarvis.app.ui.chat

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure pick seam behind the thinking indicator's word. Everything else about the spell —
 * the per-character landing, the row holding its position, the entrance — is glass, not unit:
 * there is no `compose-ui-test` dependency in this module (see [com.jarvis.app.ui.components.OrbitCoreTest]'s
 * own note for why), so none of it is asserted here.
 */
class ThinkingSpellbookTest {

    @Test
    fun `the pool holds 84 words, seven short of the 91-row corpus`() {
        assertEquals(84, HarryPotterSpellbook.words.size)
    }

    @Test
    fun `the seven dropped rows are absent`() {
        // Avis and Flagrate are here on the owner's taste alone, with no rule behind them — which
        // is exactly why they need pinning: the other five can be re-derived from their reasons
        // if anyone ever wonders, and these two cannot.
        val dropped = listOf(
            "Pack", "Point Me", "Scruge", "Ennervate", "Prior Incantato", "Avis", "Flagrate",
        )
        dropped.forEach { word ->
            assertFalse(word, word in HarryPotterSpellbook.words)
        }
    }

    @Test
    fun `the two real-English spells that were ruled to stay are still in the pool`() {
        // Conjunctivitis and Stupefy look exactly like the pair that got cut for being ordinary
        // English (Pack, Point Me) — the owner ruled on these two explicitly, and this pins that
        // ruling so a future edit does not "fix" them to match the dropped pair.
        assertTrue("Conjunctivitis" in HarryPotterSpellbook.words)
        assertTrue("Stupefy" in HarryPotterSpellbook.words)
    }

    @Test
    fun `a 2x spell is drawn about twice as often as a 1x spell over a seeded run`() {
        val random = Random(42)
        var doubleWeightDraws = 0
        var singleWeightDraws = 0
        repeat(200_000) {
            when (HarryPotterSpellbook.pickWeighted(random)) {
                "Lumos" -> doubleWeightDraws++
                "Aguamenti" -> singleWeightDraws++
            }
        }
        val ratio = doubleWeightDraws.toDouble() / singleWeightDraws
        assertTrue("ratio was $ratio, expected close to 2.0", ratio in 1.85..2.15)
    }

    @Test
    fun `excluding the last spell means it never lands twice running`() {
        val random = Random(7)
        var previous = HarryPotterSpellbook.pickWeighted(random)
        repeat(5_000) {
            val next = HarryPotterSpellbook.pickWeighted(random, excluding = previous)
            assertFalse("$next repeated $previous", next == previous)
            previous = next
        }
    }
}

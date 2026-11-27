package com.jarvis.app.ui.chat

import kotlin.random.Random

/**
 * A pool of words for the thinking indicator to rotate through, bound to the draw that picks from
 * it. A second pool later is another instance rather than a fork of this file — but it carries no
 * label until something displays one, and nothing does.
 */
internal data class Spellbook(val words: List<String>)

/**
 * Source: `dariusk/corpora` `data/words/spells.json` — **CC0, no attribution required**. Only
 * the `incantation` field is taken; the corpus's own `effect` field is the gloss by another
 * name, and the gloss is deliberately not carried (a client cannot verify what an agent is
 * doing, only that it is still working — see the plan's own reasoning for why this feature has
 * no gloss at all).
 *
 * The corpus lists 91 rows. Seven are dropped, for four different reasons rather than one
 * blanket cut:
 * - `Pack` and `Point Me` are ordinary English — an incantation that reads as a UI label
 *   defeats the point of using incantations at all.
 * - `Scruge` is not a spell in anything — a corrupt row for `Scourgify`.
 * - `Ennervate` and `Prior Incantato` are the same two spells as `Rennervate` and
 *   `Priori Incantatem`, kept once each under the canonical spelling: the no-repeat rule below
 *   compares strings, and a near-duplicate pair landing back to back would read as a bug it
 *   cannot catch.
 * - `Avis` and `Flagrate` were cut by the owner on taste, having seen the pool running on a
 *   real device. No rule produced them and none is invented here: they are out because they
 *   were not wanted, which is reason enough and is the only honest thing to record.
 *
 * `Conjunctivitis` and `Stupefy` are real English words too, and they stay — a deliberate call,
 * not an oversight, so a later reader does not "fix" them to match the two above.
 */
private val SPELL_WORDS = listOf(
    "Accio",
    "Aguamenti",
    "Alohomora",
    "Anapneo",
    "Aparecium",
    "Avada Kedavra",
    "Avifors",
    "Cave Inimicum",
    "Colloportus",
    "Confringo",
    "Confundus",
    "Conjunctivitis",
    "Crucio",
    "Defodio",
    "Deletrius",
    "Densaugeo",
    "Deprimo",
    "Diffindo",
    "Dissendium",
    "Duro",
    "Engorgio",
    "Episkey",
    "Erecto",
    "Expecto Patronum",
    "Expelliarmus",
    "Expulso",
    "Ferula",
    "Fidelius",
    "Finite Incantatum",
    "Flipendo",
    "Furnunculus",
    "Geminio",
    "Glisseo",
    "Homenum Revelio",
    "Homorphus",
    "Immobulus",
    "Impedimenta",
    "Imperio",
    "Impervius",
    "Incarcerous",
    "Incendio",
    "Langlock",
    "Legilimens",
    "Levicorpus",
    "Liberacorpus",
    "Locomotor Mortis",
    "Lumos",
    "Meteolojinx Recanto",
    "Mobiliarbus",
    "Mobilicorpus",
    "Morsmorde",
    "Muffliato",
    "Nox",
    "Obliviate",
    "Obscuro",
    "Oppugno",
    "Orchideous",
    "Peskipiksi Pesternomi",
    "Petrificus Totalus",
    "Piertotum Locomotor",
    "Priori Incantatem",
    "Protego",
    "Protego Horribilis",
    "Protego Totalum",
    "Quietus",
    "Reducio",
    "Reducto",
    "Relashio",
    "Rennervate",
    "Reparo",
    "Repello Muggletum",
    "Rictusempra",
    "Riddikulus",
    "Salvio Hexia",
    "Sectumsempra",
    "Serpensortia",
    "Silencio",
    "Sonorus",
    "Specialis Revelio",
    "Stupefy",
    "Tarantallegra",
    "Tergeo",
    "Waddiwasi",
    "Wingardium Leviosa",
)

/**
 * Seventeen well-known spells draw at 2x the rest of the pool — a set membership test, not a
 * per-spell weight, so the pool above stays a plain list. At 2x, a familiar spell lands about a
 * third of the time: enough that the rotation reads as deliberate rather than as a dictionary
 * being sampled, without the long tail turning into filler nobody sees.
 *
 * The Unforgivables (`Avada Kedavra`, `Crucio`, `Imperio`) are in this set and stay in the pool
 * at all — both already settled by the owner, who saw the same list.
 */
private val DOUBLE_WEIGHT_SPELLS = setOf(
    "Lumos",
    "Nox",
    "Accio",
    "Alohomora",
    "Expelliarmus",
    "Expecto Patronum",
    "Wingardium Leviosa",
    "Riddikulus",
    "Obliviate",
    "Protego",
    "Reparo",
    "Sectumsempra",
    "Petrificus Totalus",
    "Incendio",
    "Avada Kedavra",
    "Crucio",
    "Imperio",
)

internal val HarryPotterSpellbook = Spellbook(words = SPELL_WORDS)

private fun weightOf(word: String): Int = if (word in DOUBLE_WEIGHT_SPELLS) 2 else 1

/**
 * Draws one word, weighted per [DOUBLE_WEIGHT_SPELLS], never [excluding] the word that just
 * landed — the same spell must never run twice in a row. [random] is a seam: a caller passes a
 * seeded [Random] to make the draw reproducible in a test, and the live indicator passes an
 * unseeded one.
 */
internal fun Spellbook.pickWeighted(random: Random, excluding: String? = null): String {
    val candidates = if (excluding == null) words else words.filter { it != excluding }
    val totalWeight = candidates.sumOf { weightOf(it) }
    var roll = random.nextInt(totalWeight)
    for (word in candidates) {
        val weight = weightOf(word)
        if (roll < weight) return word
        roll -= weight
    }
    // Unreachable: totalWeight is the sum of every candidate's own weight, so roll (always
    // < totalWeight) is consumed by the loop before it can run out of candidates.
    error("pickWeighted exhausted its candidates without a draw")
}

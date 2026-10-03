package com.jarvis.app.data.composer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/**
 * Time is advanced explicitly rather than with `advanceUntilIdle`, which stops once only
 * `backgroundScope` work remains — the delayed write would never run, and a test asserting that
 * nothing was written would pass whether or not the code dropped anything.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerDraftTest {

    private class RecordingDraftStore(var value: String = "") : DraftStore {
        val saves = mutableListOf<String>()
        override suspend fun read() = value
        override suspend fun save(text: String) {
            saves += text
            value = text
        }
        override suspend fun clear() { value = "" }
    }

    @Test
    fun `edits inside the delay collapse into one write of the newest text`() = runTest {
        val store = RecordingDraftStore()
        val draft = ComposerDraft(store, backgroundScope, saveDelay = 500.milliseconds)

        draft.edited("r")
        advanceTimeBy(100)
        draft.edited("re")
        advanceTimeBy(100)
        draft.edited("remind me")
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf("remind me"), store.saves)
    }

    @Test
    fun `nothing is written until the delay has passed`() = runTest {
        val store = RecordingDraftStore()
        val draft = ComposerDraft(store, backgroundScope, saveDelay = 500.milliseconds)

        draft.edited("remind me")
        advanceTimeBy(499)
        runCurrent()
        assertEquals(emptyList<String>(), store.saves)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("remind me"), store.saves)
    }

    /** Without dropping the waiting edit, a sign-out typed straight after a keystroke would be
     * followed by that keystroke's write, and the signed-out account's words would come back. */
    @Test
    fun `clearing drops an edit still waiting to be written`() = runTest {
        val store = RecordingDraftStore(value = "remind me")
        val draft = ComposerDraft(store, backgroundScope, saveDelay = 500.milliseconds)

        draft.edited("remind me about")
        draft.clear()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals("", store.read())
        assertEquals(emptyList<String>(), store.saves)
    }

    @Test
    fun `discarding clears the store and drops an edit still waiting to be written`() = runTest {
        val store = RecordingDraftStore(value = "remind me")
        val draft = ComposerDraft(store, backgroundScope, saveDelay = 500.milliseconds)

        draft.edited("remind me about")
        draft.discard()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals("", store.read())
        assertEquals(emptyList<String>(), store.saves)
    }

    @Test
    fun `saved reads back what the store holds`() = runTest {
        val draft = ComposerDraft(RecordingDraftStore(value = "remind me"), backgroundScope)

        assertEquals("remind me", draft.saved())
    }
}

package com.jarvis.app.data.composer

/**
 * Content handed to the composer by something that is not the composer — another app's share
 * today, and any surface that wants to start a message on the user's behalf.
 *
 * A request says what to compose and nothing about how the composer should behave. It cannot
 * send: only the user sends. It cannot replace what is already in the draft either — see
 * [appendedDraft], which is the one rule every producer's text goes through.
 */
data class ComposerRequest(val text: String)

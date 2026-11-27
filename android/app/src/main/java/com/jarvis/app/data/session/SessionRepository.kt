package com.jarvis.app.data.session

import com.jarvis.app.data.apps.AppQueryCache
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.auth.AuthApi
import com.jarvis.app.data.auth.SignInRequest
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.push.NotifiedCursorStore

/** What the app should show on launch, decided from persisted state alone. */
sealed interface StartupState {
    /** No connection stored → run the full onboarding flow. */
    data object NeedsOnboarding : StartupState

    /** Connection known but no token (post sign-out / interrupted pairing) → Sign in. */
    data class NeedsSignIn(val connection: Connection) : StartupState

    /** Connection and token both present → signed-in landing. */
    data class SignedIn(val connection: Connection) : StartupState
}

/**
 * The credentials for talking to the backend as this device: where, and as whom.
 *
 * Handed out as one object rather than two accessors because a connection without
 * its token, or a token without its connection, is never a legal thing to act on —
 * and the two are written separately (connection first, token last), so there is a
 * real window in which only one exists.
 */
data class ActiveSession(val connection: Connection, val token: String)

interface SessionRepository {
    suspend fun resolveStartup(): StartupState

    /**
     * The current session, or null if not signed in.
     *
     * The one place the device token leaves this repository. It goes no further
     * than the API layer that must put it in an `Authorization` header — never into
     * a ViewModel's state, never into a saved-state bundle, never into a log.
     */
    suspend fun currentSession(): ActiveSession?

    suspend fun signIn(
        baseUrl: String,
        username: String,
        password: String,
        deviceName: String,
    ): SignInResult

    suspend fun signOut()
}

class SessionRepositoryImpl(
    private val authApi: AuthApi,
    private val connectionStore: ConnectionStore,
    private val tokenStore: SecureTokenStore,
    private val messageCache: MessageCache,
    // A plain DataStore-backed store, unlike `Notifier` (which needs a live Context and
    // itself reads this repository for its base URL — depending on it here would be a
    // cycle). No such issue with this one, so it is a constructor collaborator like
    // `messageCache` rather than a callback threaded in from a ViewModel.
    private val notifiedCursorStore: NotifiedCursorStore,
    // The unsent draft is the user's own words in this thread, so it is wiped exactly where
    // the thread is and kept exactly where the thread is kept.
    private val composerDraft: ComposerDraft,
    private val appQueryCache: AppQueryCache,
    private val appsCache: AppsCache? = null,
) : SessionRepository {

    override suspend fun resolveStartup(): StartupState {
        val connection = connectionStore.read() ?: return StartupState.NeedsOnboarding
        return if (tokenStore.read() != null) {
            StartupState.SignedIn(connection)
        } else {
            StartupState.NeedsSignIn(connection)
        }
    }

    override suspend fun currentSession(): ActiveSession? {
        val connection = connectionStore.read() ?: return null
        val token = tokenStore.read() ?: return null
        return ActiveSession(connection, token)
    }

    override suspend fun signIn(
        baseUrl: String,
        username: String,
        password: String,
        deviceName: String,
    ): SignInResult {
        // Capture the session we are about to replace, while we still hold the token
        // that can revoke it. Nothing is torn down yet: if this sign-in fails, or the
        // user backs out, the existing session must survive untouched. That is also
        // what stops a hostile pairing link from signing anyone out of their real
        // server - it cannot destroy a session it never authenticates past.
        val previous = connectionStore.read()
        val previousToken = tokenStore.read()

        val result = authApi.signIn(
            baseUrl = baseUrl,
            request = SignInRequest(username = username, password = password, deviceName = deviceName),
        )
        if (result is SignInResult.Ok) {
            val session = result.session

            // Persist connection first, token LAST: a crash between the two writes
            // leaves a recoverable "needs sign-in", never a half-signed-in limbo.
            connectionStore.save(
                Connection(
                    baseUrl = baseUrl.trimEnd('/'),
                    userId = session.user.userId,
                    displayName = session.user.displayName,
                    deviceId = session.deviceId,
                ),
            )
            tokenStore.save(session.deviceToken)

            // Only now that the new session is safely stored, revoke the old device.
            // Best-effort: an unreachable old server must not fail a sign-in that has
            // already succeeded. Skipping this would strand a still-valid token on a
            // server the app has just forgotten and could never reach again.
            if (previous != null && previousToken != null) {
                runCatching { authApi.signOut(previous.baseUrl, previousToken) }
            }

            // Same (server, account) re-pairing a device is not a switch: the thread
            // belongs to the account, not the device, so it must survive a re-sign-in
            // after a token loss. Only a genuinely different identity invalidates it -
            // display name and deviceId are not part of that identity. The notified
            // cursor follows the thread it describes: kept when the thread is kept,
            // reset when the thread is wiped — a re-pair inherits ids the account has
            // already seen, but a genuine switch is a fresh id space, same as sign-out
            // and a rebuild.
            val previousIdentity = previous?.let { it.baseUrl.trimEnd('/') to it.userId }
            val newIdentity = baseUrl.trimEnd('/') to session.user.userId
            if (previousIdentity != null && previousIdentity != newIdentity) {
                messageCache.clear()
                notifiedCursorStore.reset()
                composerDraft.clear()
                appQueryCache.clear()
                appsCache?.clear()
            }
        }
        return result
    }

    override suspend fun signOut() {
        val connection = connectionStore.read()
        val token = tokenStore.read()
        if (connection != null && token != null) {
            // Best-effort: a network failure here must not block the local sign-out.
            runCatching { authApi.signOut(connection.baseUrl, token) }
        }
        tokenStore.clear()
        connectionStore.clear()
        messageCache.clear()
        notifiedCursorStore.reset()
        composerDraft.clear()
        appQueryCache.clear()
        appsCache?.clear()
    }
}

package com.jarvis.app.ui.onboarding.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.domain.RetryCountdown
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the last attempt failed. */
enum class SignInError { InvalidCredentials, Network, Busy }

/** The phase of the sign-in form. The username/password live outside it, so the
 *  fields survive an error. */
sealed interface SignInPhase {
    data object Editing : SignInPhase
    data object Submitting : SignInPhase
    data class Failed(val error: SignInError) : SignInPhase
    data class RateLimited(val secondsRemaining: Int) : SignInPhase
    data object Success : SignInPhase
}

data class SignInState(
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val phase: SignInPhase = SignInPhase.Editing,
) {
    /** Submitting IS the guard: a second tap can't fire because the button reads state. */
    val canSubmit: Boolean
        get() = username.isNotBlank() && password.isNotBlank() &&
            (phase is SignInPhase.Editing || phase is SignInPhase.Failed)

    val fieldsLocked: Boolean get() = phase is SignInPhase.Submitting
}

class SignInViewModel(
    private val sessionRepository: SessionRepository,
    private val baseUrl: String,
    private val deviceName: String,
) : ViewModel() {

    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()

    private var countdownJob: Job? = null

    fun onUsernameChange(value: String) = _state.update { it.copy(username = value) }

    fun onPasswordChange(value: String) = _state.update { it.copy(password = value) }

    fun togglePasswordVisible() = _state.update { it.copy(passwordVisible = !it.passwordVisible) }

    fun submit() {
        val current = _state.value
        if (!current.canSubmit) return
        countdownJob?.cancel()
        _state.update { it.copy(phase = SignInPhase.Submitting) }

        viewModelScope.launch {
            // Against a fast reject (a 401 returns in a few ms) the submitting state
            // would blink and the error banner would flash off and back on. Hold it
            // for a minimum beat, run concurrently, so a retry reads as a real attempt.
            val work = async {
                var result = attempt(current)
                // 503 is a transient argon2-throttle hiccup carrying Retry-After: 1.
                // Retry once quietly rather than flashing a one-second countdown.
                if (result is SignInResult.Busy) {
                    delay(BUSY_RETRY_DELAY_MS)
                    result = attempt(current)
                }
                result
            }
            delay(MIN_SUBMIT_VISIBLE_MS)
            val result = work.await()
            _state.update { it.copy(phase = result.toPhase()) }
            (result as? SignInResult.RateLimited)?.let { startCountdown(it.retryAfterSeconds) }
        }
    }

    private suspend fun attempt(from: SignInState): SignInResult = sessionRepository.signIn(
        baseUrl = baseUrl,
        username = from.username.trim(),
        password = from.password,
        deviceName = deviceName,
    )

    private fun SignInResult.toPhase(): SignInPhase = when (this) {
        is SignInResult.Ok -> SignInPhase.Success
        SignInResult.InvalidCredentials -> SignInPhase.Failed(SignInError.InvalidCredentials)
        SignInResult.NetworkError -> SignInPhase.Failed(SignInError.Network)
        SignInResult.Busy -> SignInPhase.Failed(SignInError.Busy)
        // Client-side validation means the server should never see a malformed body;
        // if it somehow does, say the same thing as a bad credential rather than
        // surfacing field internals.
        SignInResult.MalformedRequest -> SignInPhase.Failed(SignInError.InvalidCredentials)
        is SignInResult.RateLimited -> SignInPhase.RateLimited(retryAfterSeconds)
    }

    /** A second 429 restarts the clock from the new Retry-After; it never stacks. */
    private fun startCountdown(seconds: Int) {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            RetryCountdown.tick(seconds).collect { remaining ->
                _state.update {
                    if (remaining <= 0) {
                        it.copy(phase = SignInPhase.Editing)
                    } else {
                        it.copy(phase = SignInPhase.RateLimited(remaining))
                    }
                }
            }
        }
    }

    companion object {
        private const val BUSY_RETRY_DELAY_MS = 1_200L
        private const val MIN_SUBMIT_VISIBLE_MS = 500L

        fun factory(
            sessionRepository: SessionRepository,
            baseUrl: String,
            deviceName: String,
        ) = viewModelFactory {
            initializer { SignInViewModel(sessionRepository, baseUrl, deviceName) }
        }
    }
}

package com.jarvis.app.ui.onboarding.signin

import android.content.res.Configuration
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.components.BannerTone
import com.jarvis.app.ui.components.ConnectionHealth
import com.jarvis.app.ui.components.InlineBanner
import com.jarvis.app.ui.components.JarvisPrimaryButton
import com.jarvis.app.ui.components.JarvisTextField
import com.jarvis.app.ui.components.PasswordToggle
import com.jarvis.app.ui.components.RetryGlyph
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.ScreenContainer
import com.jarvis.app.ui.components.StatusChip
import com.jarvis.app.ui.theme.JarvisTheme

/**
 * The connection is already verified, so the chip shows green; it flips amber
 * only when the connection drops mid-request.
 *
 * One message for any bad credential (never "no such user"), a live countdown on
 * a rate-limit, and a submit that cannot be double-fired because the button reads
 * the phase rather than a separate boolean.
 */
@Composable
fun SignInScreen(
    state: SignInState,
    host: String,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePassword: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    ScreenContainer(modifier = modifier) {
        if (landscape) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                    Form(state, host, onUsernameChange, onPasswordChange, onTogglePassword, onSubmit)
                    Spacer(Modifier.height(24.dp))
                    SubmitButton(state, onSubmit)
                    Spacer(Modifier.height(16.dp))
                }
            }
        } else {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                    Form(state, host, onUsernameChange, onPasswordChange, onTogglePassword, onSubmit)
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SubmitButton(state, onSubmit)
            }
        }
    }
}

@Composable
private fun Form(
    state: SignInState,
    host: String,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePassword: () -> Unit,
    onSubmit: () -> Unit,
) {
    val lostConnection = (state.phase as? SignInPhase.Failed)?.error == SignInError.Network

    Spacer(Modifier.height(6.dp))
    StatusChip(
        label = stringResource(
            if (lostConnection) R.string.signin_lost_connection else R.string.signin_connected_to,
        ),
        host = host,
        health = if (lostConnection) ConnectionHealth.Lost else ConnectionHealth.Connected,
    )
    Spacer(Modifier.height(26.dp))
    Text(
        text = stringResource(R.string.signin_title),
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 30.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.5).sp,
    )
    Spacer(Modifier.height(24.dp))

    JarvisTextField(
        value = state.username,
        onValueChange = onUsernameChange,
        label = stringResource(R.string.signin_username),
        enabled = !state.fieldsLocked,
        // Autofill: without these content types a credential manager cannot see
        // the form at all. Password (not NewPassword) — this is a sign-in, not a
        // registration, so we don't want a strong-password suggestion.
        contentType = ContentType.Username,
        imeAction = ImeAction.Next,
    )
    Spacer(Modifier.height(16.dp))
    JarvisTextField(
        value = state.password,
        onValueChange = onPasswordChange,
        label = stringResource(R.string.signin_password),
        enabled = !state.fieldsLocked,
        keyboardType = KeyboardType.Password,
        contentType = ContentType.Password,
        imeAction = ImeAction.Done,
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        // Masking + the Show/Hide toggle are the component's job, not this screen's.
        passwordToggle = PasswordToggle(
            visible = state.passwordVisible,
            onToggle = onTogglePassword,
        ),
    )

    Banner(state.phase)
}

@Composable
private fun Banner(phase: SignInPhase) {
    val message: String
    val tone: BannerTone
    val glyph = "!"
    // Retry is DRAWN, not typed: the ↻ character isn't in Nunito Sans, so a font
    // fallback renders it off-centre in the badge.
    var icon: (@Composable (Color) -> Unit)? = null

    when (phase) {
        is SignInPhase.Failed -> when (phase.error) {
            SignInError.InvalidCredentials -> {
                message = stringResource(R.string.signin_error_invalid); tone = BannerTone.Error
            }
            SignInError.Network -> {
                message = stringResource(R.string.signin_error_network); tone = BannerTone.Warning
                icon = { tint -> RetryGlyph(tint) }
            }
            SignInError.Busy -> {
                message = stringResource(R.string.signin_error_busy); tone = BannerTone.Warning
                icon = { tint -> RetryGlyph(tint) }
            }
        }
        is SignInPhase.RateLimited -> {
            message = stringResource(
                R.string.signin_error_rate_limited,
                stringResource(R.string.signin_retry_in, phase.secondsRemaining),
            )
            tone = BannerTone.Warning
        }
        else -> return
    }
    Spacer(Modifier.height(14.dp))
    InlineBanner(
        message = message,
        tone = tone,
        glyph = glyph,
        icon = icon,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SubmitButton(state: SignInState, onSubmit: () -> Unit) {
    val phase = state.phase
    val label = when {
        phase is SignInPhase.Submitting -> stringResource(R.string.signin_submitting)
        phase is SignInPhase.RateLimited -> stringResource(R.string.signin_retry_in, phase.secondsRemaining)
        phase is SignInPhase.Failed && phase.error != SignInError.InvalidCredentials ->
            stringResource(R.string.signin_try_again)
        else -> stringResource(R.string.signin_cta)
    }
    JarvisPrimaryButton(
        text = label,
        onClick = onSubmit,
        enabled = state.canSubmit,
        loading = phase is SignInPhase.Submitting,
        modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH),
    )
}

@Preview(showBackground = true)
@Composable
private fun SignInIdlePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        SignInScreen(SignInState(), "jarvis.example.com", {}, {}, {}, {})
    }
}

@Preview(showBackground = true)
@Composable
private fun SignInInvalidPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        SignInScreen(
            SignInState(
                username = "alex",
                password = "wrong",
                phase = SignInPhase.Failed(SignInError.InvalidCredentials),
            ),
            "jarvis.example.com", {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SignInRateLimitedPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        SignInScreen(
            SignInState(username = "alex", password = "x", phase = SignInPhase.RateLimited(47)),
            "jarvis.example.com", {}, {}, {}, {},
        )
    }
}

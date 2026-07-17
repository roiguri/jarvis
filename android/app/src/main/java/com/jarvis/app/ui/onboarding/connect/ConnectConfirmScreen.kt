package com.jarvis.app.ui.onboarding.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.JarvisPrimaryButton
import com.jarvis.app.ui.components.JarvisTextButton
import com.jarvis.app.ui.components.ScreenContainer
import com.jarvis.app.ui.theme.JarvisTheme
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Shown when a pairing link, or a scanned QR (the same payload), points the app at
 * a server.
 *
 * The confirmation exists for a security reason, not a UX one. A payload can name
 * ANY host, and the very next thing the app does is ask for the user's password. An
 * attacker's link sails through the verify step, because anyone can serve a
 * conformant /v1/health. So the destination is surfaced explicitly and has to be
 * accepted. The host is the largest thing on screen, in monospace, because it is the
 * only thing worth reading here and a look-alike domain has to be possible to spot.
 *
 * A payload means three different things depending on the session already held, and
 * collapsing them into one prompt would be wrong:
 *  - [PairingTarget.AlreadyConnected]: nothing to do; re-running the flow would only
 *    mint a duplicate device.
 *  - [PairingTarget.Switch]: the server being LEFT is named, because losing it is the
 *    real consequence.
 *  - [PairingTarget.Fresh]: the ordinary first pairing.
 */
@Composable
fun ConnectConfirmScreen(
    target: PairingTarget,
    onConnect: () -> Unit,
    onCancel: () -> Unit,
    onContinueToLanding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (target) {
        PairingTarget.Loading -> ScreenContainer(modifier = modifier) {}

        is PairingTarget.AlreadyConnected -> Frame(
            modifier = modifier,
            tone = Tone.Neutral,
            glyph = "✓",
            title = stringResource(R.string.pairing_already_title),
            host = target.host,
            body = stringResource(R.string.pairing_already_body),
            primaryLabel = stringResource(R.string.pairing_already_continue),
            onPrimary = onContinueToLanding,
            secondaryLabel = null,
            onSecondary = onCancel,
        )

        is PairingTarget.Switch -> Frame(
            modifier = modifier,
            tone = Tone.Warning,
            glyph = "!",
            title = stringResource(R.string.pairing_switch_title),
            host = target.newHost,
            body = stringResource(R.string.pairing_switch_body, target.currentHost),
            primaryLabel = stringResource(R.string.pairing_switch_connect),
            onPrimary = onConnect,
            secondaryLabel = stringResource(R.string.deeplink_confirm_cancel),
            onSecondary = onCancel,
        )

        is PairingTarget.Fresh -> Frame(
            modifier = modifier,
            tone = Tone.Warning,
            glyph = "?",
            title = stringResource(R.string.deeplink_confirm_title),
            host = target.host,
            body = stringResource(R.string.deeplink_confirm_body),
            primaryLabel = stringResource(R.string.deeplink_confirm_connect),
            onPrimary = onConnect,
            secondaryLabel = stringResource(R.string.deeplink_confirm_cancel),
            onSecondary = onCancel,
        )
    }
}

private enum class Tone { Warning, Neutral }

@Composable
private fun Frame(
    modifier: Modifier,
    tone: Tone,
    glyph: String,
    title: String,
    host: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: () -> Unit,
) {
    val jarvis = LocalJarvisColors.current
    val colors = MaterialTheme.colorScheme
    val backdrop: Color
    val glyphTint: Color
    when (tone) {
        Tone.Warning -> {
            backdrop = jarvis.warningSurface; glyphTint = jarvis.warning
        }
        Tone.Neutral -> {
            backdrop = jarvis.successSurface; glyphTint = jarvis.success
        }
    }

    ScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(backdrop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(glyph, color = glyphTint, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(
                        text = title,
                        color = colors.onBackground,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.3).sp,
                    )

                    // The decision is the host. Give it the weight to match.
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = host,
                        color = colors.onBackground,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 27.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(jarvis.chipBackground)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    )

                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = body,
                        color = colors.onBackground.copy(alpha = 0.72f),
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                    )
                }

                JarvisPrimaryButton(text = primaryLabel, onClick = onPrimary)
                if (secondaryLabel != null) {
                    Spacer(Modifier.height(4.dp))
                    JarvisTextButton(text = secondaryLabel, onClick = onSecondary)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FreshPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        ConnectConfirmScreen(
            target = PairingTarget.Fresh("jarvis.example.com"),
            onConnect = {}, onCancel = {}, onContinueToLanding = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SwitchPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        ConnectConfirmScreen(
            target = PairingTarget.Switch(
                currentHost = "jarvis.example.com",
                newHost = "other.example.com",
            ),
            onConnect = {}, onCancel = {}, onContinueToLanding = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AlreadyConnectedPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        ConnectConfirmScreen(
            target = PairingTarget.AlreadyConnected("jarvis.example.com"),
            onConnect = {}, onCancel = {}, onContinueToLanding = {},
        )
    }
}

package com.jarvis.app.ui.onboarding.connect

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.IconTone
import com.jarvis.app.ui.components.InfoScreenScaffold
import com.jarvis.app.ui.components.MonoDetailChip
import com.jarvis.app.ui.components.ScaffoldAction
import com.jarvis.app.ui.components.ScreenContainer

/**
 * Verifying the server, and every way that can fail. Success
 * ([ConnectVerifyUiState.Verified]) advances to sign-in; the failure modes are
 * distinguished by cause because the fix differs each time.
 */
@Composable
fun ConnectVerifyScreen(
    state: ConnectVerifyUiState,
    displayUrl: String,
    onRetry: () -> Unit,
    onEditAddress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenContainer(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize()) {
                when (state) {
                    is ConnectVerifyUiState.Verifying -> Verifying(displayUrl)
                    is ConnectVerifyUiState.Failed -> Failure(
                        reason = state.reason,
                        host = displayUrl.substringAfter("://").ifBlank { displayUrl },
                        onRetry = onRetry,
                        onEditAddress = onEditAddress,
                    )
                    // Verified navigates away; the caller handles it via LaunchedEffect.
                    is ConnectVerifyUiState.Verified -> Verifying(displayUrl)
                }
            }
        }
    }
}

@Composable
private fun Verifying(url: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(52.dp),
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 4.dp,
        )
        Spacer(Modifier.height(26.dp))
        Text(
            text = stringResource(R.string.verify_title),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
        )
        Spacer(Modifier.height(14.dp))
        MonoDetailChip(text = url)
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.verify_body),
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
            fontSize = 15.sp,
            lineHeight = 22.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Failure(
    reason: ConnectResult,
    host: String,
    onRetry: () -> Unit,
    onEditAddress: () -> Unit,
) {
    val edit = ScaffoldAction(stringResource(R.string.verify_edit_address), onEditAddress)
    val again = ScaffoldAction(stringResource(R.string.verify_try_again), onRetry)
    when (reason) {
        ConnectResult.Unreachable -> InfoScreenScaffold(
            title = stringResource(R.string.verify_unreachable_title),
            body = stringResource(R.string.verify_unreachable_body),
            tone = IconTone.Warning,
            detail = "$host · connection refused",
            primaryAction = edit,
            secondaryAction = again,
            icon = { tint -> Glyph("?", tint) },
        )
        ConnectResult.Timeout -> InfoScreenScaffold(
            title = stringResource(R.string.verify_timeout_title),
            body = stringResource(R.string.verify_timeout_body),
            tone = IconTone.Warning,
            detail = "$host · request timed out",
            primaryAction = again,
            secondaryAction = edit,
            icon = { tint -> ClockGlyph(tint) },
        )
        ConnectResult.Offline -> InfoScreenScaffold(
            title = stringResource(R.string.verify_offline_title),
            body = stringResource(R.string.verify_offline_body),
            tone = IconTone.Neutral,
            detail = "no network connection",
            primaryAction = again,
            secondaryAction = null,
            icon = { tint -> WifiOffGlyph(tint) },
        )
        else -> InfoScreenScaffold( // NotJarvis (and any defensive fallback)
            title = stringResource(R.string.verify_not_jarvis_title),
            body = stringResource(R.string.verify_not_jarvis_body),
            tone = IconTone.Error,
            detail = "/v1/health · unexpected response",
            primaryAction = edit,
            secondaryAction = again,
            icon = { tint -> Glyph("{ }", tint, mono = true, size = 22) },
        )
    }
}

@Composable
private fun Glyph(text: String, tint: Color, mono: Boolean = false, size: Int = 28) {
    Text(
        text = text,
        color = tint,
        fontSize = size.sp,
        fontWeight = FontWeight.Black,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
    )
}

@Composable
private fun ClockGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val sw = 3.dp.toPx()
        val r = size.minDimension / 2f - sw
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(tint, radius = r, center = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw))
        drawLine(tint, c, Offset(c.x, c.y - r * 0.55f), strokeWidth = sw, cap = StrokeCap.Round) // minute
        drawLine(tint, c, Offset(c.x + r * 0.4f, c.y), strokeWidth = sw, cap = StrokeCap.Round) // hour
    }
}

@Composable
private fun WifiOffGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(26.dp)) {
        val sw = 3.dp.toPx()
        val w = size.width
        val h = size.height
        // a single arc suggestion (dome) + a slash through it
        drawArc(
            color = tint,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.15f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.7f, h * 0.7f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw, cap = StrokeCap.Round),
        )
        drawLine(tint, Offset(w * 0.12f, h * 0.18f), Offset(w * 0.88f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

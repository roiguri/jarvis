package com.jarvis.app.ui.onboarding.connect

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.domain.UrlValidator
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.JarvisPrimaryButton
import com.jarvis.app.ui.components.JarvisTextField
import com.jarvis.app.ui.components.ScreenContainer
import com.jarvis.app.ui.theme.JarvisTheme
import com.jarvis.app.ui.theme.LocalJarvisColors

/** The scheme is fixed in the UI; only the host is typed. */
private const val SCHEME = "https://"

/**
 * Manual server-address entry — with in-app scanning deferred, the front door of
 * the connect flow. It carries the flow's own question ("Where is your Jarvis?")
 * rather than a sub-step label, since no method-choice screen sits in front of it.
 *
 * No back chevron: this is the first screen of the flow, so the system back gesture
 * is the only "back" there is, and drawing a second one would be redundant.
 *
 * `https://` is a permanent, non-editable prefix inside the field, so the scheme
 * can't be typo'd or omitted and the user only types the host. The typed value is
 * kept in saveable state, so it survives a rotation and is still there when the
 * user comes back from a failed verify via "Edit address".
 *
 * Landscape scrolls the whole screen (button included) rather than pinning the
 * button, because with the keyboard up there isn't enough height left to show the
 * field otherwise.
 */
@Composable
fun ConnectUrlScreen(
    onContinue: (normalizedUrl: String) -> Unit,
    modifier: Modifier = Modifier,
    prefillUrl: String? = null,
) {
    var host by rememberSaveable { mutableStateOf(stripScheme(prefillUrl)) }

    val fullUrl = SCHEME + host.trim()
    val valid = (UrlValidator.validate(fullUrl) as? UrlValidator.Result.Valid)
        ?.takeIf { host.isNotBlank() }
    val showError = host.isNotBlank() && valid == null

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    ScreenContainer(modifier = modifier) {
        if (landscape) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                    ScreenTitle()
                    Spacer(Modifier.height(16.dp))
                    UrlField(host, { host = it }, showError)
                    Spacer(Modifier.height(9.dp))
                    HelperText(showError)
                    Spacer(Modifier.height(24.dp))
                    ContinueButton(enabled = valid != null) { valid?.let { onContinue(it.normalized) } }
                    Spacer(Modifier.height(16.dp))
                }
            }
        } else {
            ScreenTitle()
            Spacer(Modifier.height(20.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                    UrlField(host, { host = it }, showError)
                    Spacer(Modifier.height(9.dp))
                    HelperText(showError)
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ContinueButton(enabled = valid != null) { valid?.let { onContinue(it.normalized) } }
            }
        }
    }
}

/**
 * The flow's question and its lead-in (27sp / 800 / tight tracking, over a
 * 15.5sp secondary line). The subtitle's color is the same 60%-ink the Welcome
 * and verify screens already use, so it is spelled the same way here rather than
 * introduced as a new token.
 */
@Composable
private fun ScreenTitle() {
    Text(
        text = stringResource(R.string.connect_title),
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 27.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.4).sp,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.connect_subtitle),
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        fontSize = 15.5.sp,
        lineHeight = 23.sp,
    )
}

@Composable
private fun UrlField(host: String, onHostChange: (String) -> Unit, isError: Boolean) {
    JarvisTextField(
        value = host,
        // Tolerate a pasted full URL: strip the scheme rather than ending up with
        // "https://https://host".
        onValueChange = { onHostChange(stripScheme(it)) },
        label = stringResource(R.string.url_label),
        // No placeholder: the fixed https:// prefix is the only hint the field needs.
        mono = true,
        isError = isError,
        keyboardType = KeyboardType.Uri,
        prefix = stringResource(R.string.url_scheme_prefix),
    )
}

@Composable
private fun HelperText(showError: Boolean) {
    Text(
        text = if (showError) {
            stringResource(R.string.url_error_format)
        } else {
            stringResource(R.string.url_help)
        },
        color = if (showError) {
            LocalJarvisColors.current.onDestructiveSurface
        } else {
            LocalJarvisColors.current.textTertiary
        },
        fontSize = 13.sp,
        lineHeight = 20.sp,
        modifier = Modifier.padding(horizontal = 2.dp),
    )
}

@Composable
private fun ColumnScope.ContinueButton(enabled: Boolean, onClick: () -> Unit) {
    JarvisPrimaryButton(
        text = stringResource(R.string.url_continue),
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH),
    )
}

/** Accepts a pasted/prefilled full URL and returns just the host part. */
private fun stripScheme(raw: String?): String {
    val s = raw.orEmpty().trim()
    return s
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("HTTPS://")
        .removePrefix("HTTP://")
}

@Preview(showBackground = true)
@Composable
private fun ConnectUrlEmptyPreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        ConnectUrlScreen(onContinue = {})
    }
}

@Preview(showBackground = true, widthDp = 780, heightDp = 360)
@Composable
private fun ConnectUrlLandscapePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        ConnectUrlScreen(onContinue = {}, prefillUrl = "https://jarvis.example.com")
    }
}

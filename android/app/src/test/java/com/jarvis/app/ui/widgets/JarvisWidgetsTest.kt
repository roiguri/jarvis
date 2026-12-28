package com.jarvis.app.ui.widgets

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.LayoutInflater
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.testing.unit.assertHasStartActivityClickAction
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.R
import com.jarvis.app.data.navigation.DeepLinkRoute
import com.jarvis.app.ui.theme.Accent
import com.jarvis.app.ui.theme.DarkAccent
import com.jarvis.app.ui.theme.DarkCard
import com.jarvis.app.ui.theme.DarkDestructive
import com.jarvis.app.ui.theme.DarkInk
import com.jarvis.app.ui.theme.Destructive
import com.jarvis.app.ui.theme.Ink
import com.jarvis.app.ui.theme.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JarvisWidgetsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun widgetLaunchIntentPinsExplicitPackageForDebugAndRelease() {
        val debugLive = widgetLaunchIntent("com.jarvis.app.debug", DeepLinkRoute.Live)
        assertEquals(Intent.ACTION_VIEW, debugLive.action)
        assertEquals("jarvis://live", debugLive.dataString)
        assertEquals("com.jarvis.app.debug", debugLive.`package`)

        val releaseLive = widgetLaunchIntent("com.jarvis.app", DeepLinkRoute.Live)
        assertEquals(Intent.ACTION_VIEW, releaseLive.action)
        assertEquals("jarvis://live", releaseLive.dataString)
        assertEquals("com.jarvis.app", releaseLive.`package`)

        val debugVoice = widgetLaunchIntent("com.jarvis.app.debug", DeepLinkRoute.Voice)
        assertEquals(Intent.ACTION_VIEW, debugVoice.action)
        assertEquals("jarvis://voice", debugVoice.dataString)
        assertEquals("com.jarvis.app.debug", debugVoice.`package`)

        val releaseVoice = widgetLaunchIntent("com.jarvis.app", DeepLinkRoute.Voice)
        assertEquals(Intent.ACTION_VIEW, releaseVoice.action)
        assertEquals("jarvis://voice", releaseVoice.dataString)
        assertEquals("com.jarvis.app", releaseVoice.`package`)
    }

    @Test
    fun liveWidgetComposesTileAndLaunchesJarvisLiveDeepLink() = runGlanceAppWidgetUnitTest {
        setContext(context)
        setAppWidgetSize(DpSize(56.dp, 56.dp))

        provideComposable {
            JarvisLiveWidgetContent()
        }

        onNode(hasText("Live")).assertExists()
        onNode(hasContentDescription("Jarvis Live"))
            .assertExists()
            .assertHasStartActivityClickAction(
                widgetLaunchIntent(context.packageName, DeepLinkRoute.Live),
            )
    }

    @Test
    fun voiceWidgetComposesTileAndLaunchesJarvisVoiceDeepLink() = runGlanceAppWidgetUnitTest {
        setContext(context)
        setAppWidgetSize(DpSize(56.dp, 56.dp))

        provideComposable {
            JarvisVoiceWidgetContent()
        }

        onNode(hasText("Voice")).assertExists()
        onNode(hasContentDescription("Voice Message"))
            .assertExists()
            .assertHasStartActivityClickAction(
                widgetLaunchIntent(context.packageName, DeepLinkRoute.Voice),
            )
    }

    @Test
    fun widgetReceiversExposeMatchingGlanceAppWidgets() {
        assertTrue(JarvisLiveWidgetReceiver().glanceAppWidget is JarvisLiveWidget)
        assertTrue(JarvisVoiceWidgetReceiver().glanceAppWidget is JarvisVoiceWidget)
    }

    @Test
    fun manifestRegistersBothWidgetReceiversWithProviderMetadata() {
        val pm = context.packageManager

        val receivers = listOf(
            JarvisLiveWidgetReceiver::class.java to R.xml.jarvis_live_widget_info,
            JarvisVoiceWidgetReceiver::class.java to R.xml.jarvis_voice_widget_info,
        )

        for ((receiverClass, expectedXmlRes) in receivers) {
            val component = ComponentName(context, receiverClass)
            val info = pm.getReceiverInfo(component, PackageManager.GET_META_DATA)
            assertTrue("${receiverClass.simpleName} must be exported", info.exported)
            assertEquals(
                "Provider XML mismatch for ${receiverClass.simpleName}",
                expectedXmlRes,
                info.metaData?.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER),
            )

            val queryIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(component)
            val resolved = pm.queryBroadcastReceivers(queryIntent, 0)
            assertTrue(
                "${receiverClass.simpleName} must handle ACTION_APPWIDGET_UPDATE",
                resolved.isNotEmpty(),
            )
        }
    }

    @Test
    fun widgetPreviewLayoutsInflateCleanly() {
        val inflater = LayoutInflater.from(context)
        assertNotNull(inflater.inflate(R.layout.widget_preview_live, null))
        assertNotNull(inflater.inflate(R.layout.widget_preview_voice, null))
    }

    @Test
    fun widgetThemeTokensFollowColorKtInLightAndDarkModes() {
        val lightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        val darkConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val lightContext = context.createConfigurationContext(lightConfig)
        val darkContext = context.createConfigurationContext(darkConfig)

        assertEquals(Surface, JarvisWidgetColors.cardBackground.getColor(lightContext))
        assertEquals(DarkCard, JarvisWidgetColors.cardBackground.getColor(darkContext))
        assertEquals(Ink, JarvisWidgetColors.ink.getColor(lightContext))
        assertEquals(DarkInk, JarvisWidgetColors.ink.getColor(darkContext))
        assertEquals(Accent, JarvisWidgetColors.liveAccent.getColor(lightContext))
        assertEquals(DarkAccent, JarvisWidgetColors.liveAccent.getColor(darkContext))
        assertEquals(Destructive, JarvisWidgetColors.voiceAccent.getColor(lightContext))
        assertEquals(DarkDestructive, JarvisWidgetColors.voiceAccent.getColor(darkContext))
    }
}

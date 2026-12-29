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
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.R
import com.jarvis.app.data.navigation.DeepLinkRoute
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JarvisDockWidgetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun configSerializationRoundTripsAndFallsBackToDefaults() {
        val custom = listOf(
            JarvisDockSlot.Voice,
            JarvisDockSlot.MiniApp("fitness"),
            JarvisDockSlot.Collection(
                collectionId = 42,
                name = "Groceries",
                swatchId = "sage",
                glyphId = "cart",
            ),
            JarvisDockSlot.Live,
        )

        val encoded = JarvisDockConfig.encodeSlots(custom)
        assertEquals(custom, JarvisDockConfig.decodeSlots(encoded))
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, JarvisDockConfig.decodeSlots(null))
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, JarvisDockConfig.decodeSlots(""))
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, JarvisDockConfig.decodeSlots("not-json"))
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, JarvisDockConfig.decodeSlots("[]"))
    }

    @Test
    fun configSanitizesUnknownMiniAppsDuplicatesAndMaxSlots() {
        val messy = listOf(
            JarvisDockSlot.Live,
            JarvisDockSlot.Live,
            JarvisDockSlot.MiniApp("unknown_app"),
            JarvisDockSlot.Voice,
            JarvisDockSlot.MiniApp("memory"),
            JarvisDockSlot.MiniApp("travel"),
            JarvisDockSlot.MiniApp("fitness"),
            JarvisDockSlot.MiniApp("collections"),
        )

        val sanitized = JarvisDockConfig.sanitizeSlots(messy)
        assertEquals(
            listOf(
                JarvisDockSlot.Live,
                JarvisDockSlot.Voice,
                JarvisDockSlot.MiniApp("memory"),
                JarvisDockSlot.MiniApp("travel"),
                JarvisDockSlot.MiniApp("fitness"),
            ),
            sanitized,
        )
    }

    @Test
    fun configReorderingAddingAndRemovingRespectBounds() {
        val initial = listOf(
            JarvisDockSlot.Live,
            JarvisDockSlot.Voice,
            JarvisDockSlot.MiniApp("memory"),
        )

        val moved = JarvisDockConfig.moveSlot(initial, 0, 2)
        assertEquals(
            listOf(JarvisDockSlot.Voice, JarvisDockSlot.MiniApp("memory"), JarvisDockSlot.Live),
            moved,
        )
        assertEquals(initial, JarvisDockConfig.moveSlot(initial, -1, 1))
        assertEquals(initial, JarvisDockConfig.moveSlot(initial, 0, 99))

        val addedCollection = JarvisDockConfig.addSlot(
            initial,
            JarvisDockSlot.Collection(7, "Packing", "terracotta", "flight"),
        )
        assertEquals(4, addedCollection.size)

        // Re-adding the same collection updates its swatch/glyph in place.
        val restyled = JarvisDockConfig.addSlot(
            addedCollection,
            JarvisDockSlot.Collection(7, "Packing", "plum", "star"),
        )
        assertEquals(4, restyled.size)
        assertEquals("plum", (restyled.last() as JarvisDockSlot.Collection).swatchId)
        assertEquals("star", (restyled.last() as JarvisDockSlot.Collection).glyphId)

        // Removing stops at MIN_SLOTS (1) so the dock is never empty.
        val single = listOf(JarvisDockSlot.Live)
        assertEquals(single, JarvisDockConfig.removeSlot(single, 0))
    }

    @Test
    fun perAppWidgetIdStorePersistsIsolatesAndDeletesCleanly() = runTest {
        val store = InMemoryJarvisDockConfigStore()

        // Unconfigured widget returns defaults.
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, store.get(101))

        val widget101Slots = listOf(JarvisDockSlot.Voice, JarvisDockSlot.MiniApp("fitness"))
        val widget202Slots = listOf(
            JarvisDockSlot.Live,
            JarvisDockSlot.Collection(12, "Books", "violet", "book"),
        )
        store.save(101, widget101Slots)
        store.save(202, widget202Slots)

        assertEquals(widget101Slots, store.get(101))
        assertEquals(widget202Slots, store.get(202))

        store.delete(101)
        assertFalse(store.hasEntry(101))
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, store.get(101))
        assertEquals(widget202Slots, store.get(202))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun storeObserveEmitsUpdatesReactivelyAndIsolatesPerWidgetId() = runTest {
        val store = InMemoryJarvisDockConfigStore()
        val observed = mutableListOf<List<JarvisDockSlot>>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            store.observe(101).toList(observed)
        }

        val custom101 = listOf(
            JarvisDockSlot.MiniApp("fitness"),
            JarvisDockSlot.Collection(9, "Groceries", "sage", "cart"),
        )
        val custom202 = listOf(JarvisDockSlot.Voice)

        store.save(202, custom202)
        store.save(101, custom101)
        store.delete(101)
        collector.cancel()

        assertEquals(
            listOf(
                JarvisDockConfig.DEFAULT_SLOTS,
                custom101,
                JarvisDockConfig.DEFAULT_SLOTS,
            ),
            observed,
        )
    }

    @Test
    fun dockWidgetReactiveContentRendersObservedSlotsOverStaleInitialDefaults() {
        val store = InMemoryJarvisDockConfigStore()
        val widgetId = 77
        // Capture initialSlots before configuration completes (simulating provideGlance starting
        // before JarvisDockConfigActivity saves the user's selection).
        val initialSlots = runBlocking { store.get(widgetId) }
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, initialSlots)

        val customSlots = listOf(
            JarvisDockSlot.MiniApp("fitness"),
            JarvisDockSlot.Collection(9, "Groceries", "sage", "cart"),
        )
        runBlocking { store.save(widgetId, customSlots) }

        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(340.dp, 72.dp))
            provideComposable {
                JarvisDockWidgetReactiveContent(
                    store = store,
                    appWidgetId = widgetId,
                    initialSlots = initialSlots,
                )
            }
            awaitIdle()

            onNode(hasContentDescription("Fitness"))
                .assertExists()
                .assertHasStartActivityClickAction(
                    widgetLaunchIntent(context.packageName, DeepLinkRoute.MiniApp("fitness")),
                )
            onNode(hasContentDescription("Groceries"))
                .assertExists()
                .assertHasStartActivityClickAction(
                    widgetLaunchIntent(context.packageName, DeepLinkRoute.Collection(9)),
                )
            onNode(hasContentDescription("Jarvis Live")).assertDoesNotExist()
            onNode(hasContentDescription("Memory")).assertDoesNotExist()
        }
    }

    @Test
    fun dataStoreConfigStoreObserveEmitsSavedSlotsAndResetsOnDelete() = runTest {
        val store = DataStoreJarvisDockConfigStore(context)
        val widgetId = 9091
        store.delete(widgetId)

        val customSlots = listOf(
            JarvisDockSlot.MiniApp("fitness"),
            JarvisDockSlot.Voice,
        )
        store.save(widgetId, customSlots)
        assertEquals(customSlots, store.observe(widgetId).first())

        store.delete(widgetId)
        assertEquals(JarvisDockConfig.DEFAULT_SLOTS, store.observe(widgetId).first())
    }

    @Test
    fun widthToSlotCountMaps2x1Through5x1Cleanly() {
        assertEquals(2, JarvisDockConfig.slotCountForWidth(110f))
        assertEquals(2, JarvisDockConfig.slotCountForWidth(174f))
        assertEquals(3, JarvisDockConfig.slotCountForWidth(175f))
        assertEquals(3, JarvisDockConfig.slotCountForWidth(239f))
        assertEquals(4, JarvisDockConfig.slotCountForWidth(240f))
        assertEquals(4, JarvisDockConfig.slotCountForWidth(304f))
        assertEquals(5, JarvisDockConfig.slotCountForWidth(305f))
        assertEquals(5, JarvisDockConfig.slotCountForWidth(400f))
    }

    @Test
    fun dockWidgetAdaptsVisibleSlotsAndDeepLinksAcross2x1To5x1() {
        val slots = listOf(
            JarvisDockSlot.Live,
            JarvisDockSlot.Voice,
            JarvisDockSlot.MiniApp("memory"),
            JarvisDockSlot.MiniApp("travel"),
            JarvisDockSlot.Collection(9, "Groceries", "sage", "cart"),
        )

        // 2x1 -> 2 slots (Live, Voice)
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(130.dp, 56.dp))
            provideComposable { JarvisDockWidgetContent(slots = slots) }
            onNode(hasContentDescription("Jarvis Live"))
                .assertExists()
                .assertHasStartActivityClickAction(widgetLaunchIntent(context.packageName, DeepLinkRoute.Live))
            onNode(hasContentDescription("Voice Message"))
                .assertExists()
                .assertHasStartActivityClickAction(widgetLaunchIntent(context.packageName, DeepLinkRoute.Voice))
            onNode(hasContentDescription("Memory")).assertDoesNotExist()
        }

        // 3x1 -> 3 slots (Live, Voice, Memory)
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(200.dp, 56.dp))
            provideComposable { JarvisDockWidgetContent(slots = slots) }
            onNode(hasContentDescription("Memory"))
                .assertExists()
                .assertHasStartActivityClickAction(
                    widgetLaunchIntent(context.packageName, DeepLinkRoute.MiniApp("memory")),
                )
            onNode(hasContentDescription("Travel")).assertDoesNotExist()
        }

        // 4x1 -> 4 slots (Live, Voice, Memory, Travel)
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(270.dp, 56.dp))
            provideComposable { JarvisDockWidgetContent(slots = slots) }
            onNode(hasContentDescription("Travel"))
                .assertExists()
                .assertHasStartActivityClickAction(
                    widgetLaunchIntent(context.packageName, DeepLinkRoute.MiniApp("travel")),
                )
            onNode(hasContentDescription("Groceries")).assertDoesNotExist()
        }

        // 5x1 -> 5 slots (including custom Collection deep link)
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(DpSize(340.dp, 56.dp))
            provideComposable { JarvisDockWidgetContent(slots = slots) }
            onNode(hasContentDescription("Groceries"))
                .assertExists()
                .assertHasStartActivityClickAction(
                    widgetLaunchIntent(context.packageName, DeepLinkRoute.Collection(9)),
                )
        }
    }

    @Test
    fun dockReceiverConfigActivityAndReconfigurableProviderMetadataAreRegistered() {
        assertTrue(JarvisDockWidgetReceiver().glanceAppWidget is JarvisDockWidget)

        val pm = context.packageManager

        val receiverComponent = ComponentName(context, JarvisDockWidgetReceiver::class.java)
        val receiverInfo = pm.getReceiverInfo(receiverComponent, PackageManager.GET_META_DATA)
        assertTrue("JarvisDockWidgetReceiver must be exported", receiverInfo.exported)
        assertEquals(
            R.xml.jarvis_dock_widget_info,
            receiverInfo.metaData?.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER),
        )
        val updateResolved = pm.queryBroadcastReceivers(
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setComponent(receiverComponent),
            0,
        )
        assertTrue("JarvisDockWidgetReceiver must handle ACTION_APPWIDGET_UPDATE", updateResolved.isNotEmpty())

        val configComponent = ComponentName(context, JarvisDockConfigActivity::class.java)
        val activityInfo = pm.getActivityInfo(configComponent, 0)
        assertTrue("JarvisDockConfigActivity must be exported", activityInfo.exported)
        val configureResolved = pm.queryIntentActivities(
            Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).setComponent(configComponent),
            0,
        )
        assertTrue("JarvisDockConfigActivity must handle ACTION_APPWIDGET_CONFIGURE", configureResolved.isNotEmpty())

        // Verify key appwidget-provider XML attributes (horizontal resize, reconfigurable, configure).
        val attrs = readRootXmlAttributes(R.xml.jarvis_dock_widget_info)
        assertEquals("com.jarvis.app.ui.widgets.JarvisDockConfigActivity", attrs["configure"])
        assertEquals("4", attrs["targetCellWidth"])
        assertEquals("1", attrs["targetCellHeight"])
        assertEquals("250.0dip", attrs["minWidth"])
        assertEquals("110.0dip", attrs["minResizeWidth"])
        assertEquals(null, attrs["maxResizeWidth"])
        // android:resizeMode="horizontal" -> 0x1, android:widgetFeatures="reconfigurable" -> 0x1
        assertEquals("0x1", attrs["resizeMode"])
        assertEquals("0x1", attrs["widgetFeatures"])
    }

    @Test
    fun dockPreviewLayoutInflatesCleanlyInLightAndDarkModes() {
        val lightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
        }
        val darkConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val lightInflater = LayoutInflater.from(context.createConfigurationContext(lightConfig))
        val darkInflater = LayoutInflater.from(context.createConfigurationContext(darkConfig))

        assertNotNull(lightInflater.inflate(R.layout.widget_preview_dock, null))
        assertNotNull(darkInflater.inflate(R.layout.widget_preview_dock, null))
    }

    private fun readRootXmlAttributes(xmlRes: Int): Map<String, String> {
        val result = mutableMapOf<String, String>()
        context.resources.getXml(xmlRes).use { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    for (i in 0 until parser.attributeCount) {
                        result[parser.getAttributeName(i)] = parser.getAttributeValue(i)
                    }
                    break
                }
                event = parser.next()
            }
        }
        return result
    }
}

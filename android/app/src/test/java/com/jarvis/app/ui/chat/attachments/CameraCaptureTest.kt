package com.jarvis.app.ui.chat.attachments

import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Camera tile's own pieces: the capture file/URI a real `FileProvider` hands out (Robolectric,
 * same reasoning as `AttachmentFileCacheTest` — real `FileProvider`/`Intent` classes), the
 * `ACTION_IMAGE_CAPTURE` intent [ActivityResultContracts.TakePicture] builds from that URI, and the
 * denied-permission branch's own signal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraCaptureTest {

    /**
     * [FileProvider] resolves a URI against roots it caches in a process-static map, keyed only
     * by authority — built once, from whichever [android.content.Context.getCacheDir] was live
     * the first time this authority was resolved. Robolectric gives every test its own on-disk
     * cache dir, so once `AttachmentFileCacheTest` (this app's other real-`FileProvider` suite)
     * has resolved the same authority in this JVM, the cached roots point at ITS temp dir and any
     * later test's own files fail to resolve against them. Clearing it before each test is what
     * makes this suite's own `getUriForFile` calls resolve against ITS OWN [android.content.Context.getCacheDir], regardless
     * of what ran earlier.
     */
    @Before
    fun resetFileProviderCache() {
        val cacheField = FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    @Test
    fun `two captures never collide on the same cache file`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        val first = newCameraCaptureFile(context.cacheDir)
        val second = newCameraCaptureFile(context.cacheDir)

        assertNotEquals(first, second)
        assertEquals("camera_captures", first.parentFile?.name)
        assertTrue(first.parentFile?.isDirectory == true)
    }

    @Test
    fun `the FileProvider URI is a content URI and the capture intent resolves it`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = newCameraCaptureFile(context.cacheDir)

        val uri = attachmentFileProviderUri(context, file)
        assertEquals("content", uri.scheme)

        // What `rememberLauncherForActivityResult(ActivityResultContracts.TakePicture())` builds
        // under the hood — proves the real intent this app launches actually carries the URI and
        // the right action, not just that our own URI-building helper works in isolation.
        val intent = ActivityResultContracts.TakePicture().createIntent(context, uri)
        assertEquals(android.provider.MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
        assertEquals(uri, intent.getParcelableExtra<android.net.Uri>(android.provider.MediaStore.EXTRA_OUTPUT))
    }

    @Test
    fun `permission denied signals, never silently doing nothing`() {
        var grantedCalled = false
        var deniedCalled = false

        onCameraPermissionResult(granted = false, onGranted = { grantedCalled = true }, onDenied = { deniedCalled = true })

        assertFalse(grantedCalled)
        assertTrue(deniedCalled)
    }

    @Test
    fun `permission granted proceeds to capture, not the denial signal`() {
        var grantedCalled = false
        var deniedCalled = false

        onCameraPermissionResult(granted = true, onGranted = { grantedCalled = true }, onDenied = { deniedCalled = true })

        assertTrue(grantedCalled)
        assertFalse(deniedCalled)
    }
}

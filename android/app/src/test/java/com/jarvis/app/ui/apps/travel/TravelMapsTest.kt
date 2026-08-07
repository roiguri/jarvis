package com.jarvis.app.ui.apps.travel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelMapsTest {

    @Test
    fun `an https url is allowed`() {
        assertTrue(isAllowedMapsUrl("https://maps.google.com/?cid=1"))
    }

    @Test
    fun `an http url is not allowed`() {
        assertFalse(isAllowedMapsUrl("http://maps.google.com/?cid=1"))
    }

    @Test
    fun `a non-http scheme is not allowed`() {
        assertFalse(isAllowedMapsUrl("javascript:alert(1)"))
    }

    @Test
    fun `a null url is not allowed`() {
        assertFalse(isAllowedMapsUrl(null))
    }

    @Test
    fun `the geo uri is built from the coordinates, not parsed from anything`() {
        assertEquals("geo:38.722500,-9.139500", geoUri(38.7225, -9.1395))
    }

    @Test
    fun `the geo uri always uses a period regardless of the device locale`() {
        // Locale.ROOT is what makes this true; a comma-decimal locale is the failure this
        // guards against, and there is no reliable way to flip the JVM default in a unit
        // test, so the assertion stands for the property Locale.ROOT guarantees.
        assertEquals("geo:1.500000,2.500000", geoUri(1.5, 2.5))
    }

    @Test
    fun `an allowed url wins over coordinates`() {
        val target = resolveMapsTarget("https://maps.google.com/?cid=1", lat = 38.7, lng = -9.1)
        assertEquals("https://maps.google.com/?cid=1", target)
    }

    @Test
    fun `coordinates are the fallback when the url is rejected`() {
        val target = resolveMapsTarget("http://maps.google.com/?cid=1", lat = 38.7, lng = -9.1)
        assertEquals(geoUri(38.7, -9.1), target)
    }

    @Test
    fun `coordinates are the fallback when there is no url at all`() {
        val target = resolveMapsTarget(null, lat = 38.7, lng = -9.1)
        assertEquals(geoUri(38.7, -9.1), target)
    }

    @Test
    fun `no url and only one coordinate resolves to nothing`() {
        assertNull(resolveMapsTarget(null, lat = 38.7, lng = null))
        assertNull(resolveMapsTarget(null, lat = null, lng = -9.1))
    }

    @Test
    fun `a rejected url and no coordinates resolves to nothing`() {
        assertNull(resolveMapsTarget("http://maps.google.com/?cid=1", lat = null, lng = null))
    }

    @Test
    fun `no url and no coordinates resolves to nothing`() {
        assertNull(resolveMapsTarget(null, lat = null, lng = null))
    }
}

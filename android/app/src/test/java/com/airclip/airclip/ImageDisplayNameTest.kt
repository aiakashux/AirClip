package com.airclip.airclip

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageDisplayNameTest {
    @Test
    fun `uses shared image name instead of persisted cache filename`() {
        assertEquals(
            "Screenshot_20261027-201530.jpg",
            imageDisplayName("Screenshot_20261027-201530.jpg"),
        )
    }

    @Test
    fun `replaces generated dimension placeholder with neutral image title`() {
        assertEquals("Image", imageDisplayName("Image 1080×2280"))
    }

    @Test
    fun `uses generic image name without source name or dimensions`() {
        assertEquals("Image", imageDisplayName(""))
    }
}

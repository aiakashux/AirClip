package com.airclip.airclip.share

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareSourceAttributionTest {
    @Test
    fun `keeps third party app attribution`() {
        assertTrue(shouldShowShareSourceApp("com.example.editor", "Photo Editor", "com.airclip.airclip"))
    }

    @Test
    fun `omits system file manager and Airclip attribution`() {
        assertFalse(shouldShowShareSourceApp("com.android.documentsui", "Documents", "com.airclip.airclip"))
        assertFalse(shouldShowShareSourceApp("com.google.android.apps.nbu.files", "Files", "com.airclip.airclip"))
        assertFalse(shouldShowShareSourceApp("com.airclip.airclip", "Airclip", "com.airclip.airclip"))
    }
}

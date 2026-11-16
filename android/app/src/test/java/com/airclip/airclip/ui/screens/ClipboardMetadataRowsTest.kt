package com.airclip.airclip.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardMetadataRowsTest {
    @Test
    fun `color metadata exposes normalized hex rgb and css values`() {
        assertEquals(
            listOf("Hex" to "#336699", "RGB" to "51, 102, 153", "CSS" to "rgb(51, 102, 153)"),
            clipboardColorInformation("#369"),
        )
    }

    @Test
    fun `color metadata preserves alpha in hex and css`() {
        assertEquals(
            listOf("Hex" to "#33669988", "RGB" to "51, 102, 153", "CSS" to "rgba(51, 102, 153, 0.533)"),
            clipboardColorInformation("#3698"),
        )
    }
}

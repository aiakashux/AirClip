package com.airclip.airclip.ui.theme

import androidx.compose.ui.graphics.Color

/** Stable, varied backgrounds for Gallery cards without a media preview. */
object GalleryCardColors {
    val light = listOf(
        Color(0xFFF9E7E7), Color(0xFFF9F9E7), Color(0xFFE7F9ED),
        Color(0xFFE7F9F9), Color(0xFFE7EDF9), Color(0xFFF9E7F6),
    )
    val dark = listOf(
        Color(0xFF2B1C1C), Color(0xFF252518), Color(0xFF192A1E),
        Color(0xFF182A2A), Color(0xFF1D2534), Color(0xFF32202F),
    )

    fun forClip(messageId: String, isDark: Boolean): Color {
        val palette = if (isDark) dark else light
        return palette[(messageId.hashCode().toLong() and 0x7fffffffL).rem(palette.size).toInt()]
    }
}

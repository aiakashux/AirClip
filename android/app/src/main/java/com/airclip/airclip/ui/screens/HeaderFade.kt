package com.airclip.airclip.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Match the Mac gallery header's five opacity stops while following the active theme.
internal fun Modifier.airclipHeaderFade(color: Color): Modifier = background(
    Brush.verticalGradient(
        0f to color,
        0.25f to color.copy(alpha = 0.95f),
        0.5f to color.copy(alpha = 0.7f),
        0.75f to color.copy(alpha = 0.5f),
        1f to color.copy(alpha = 0f),
    ),
)

package com.airclip.airclip

/** Returns an actual user-facing name, or a neutral type label when the name is synthetic. */
internal fun imageDisplayName(displayText: String): String {
    val candidate = displayText.trim()
    val generatedPlaceholder = candidate.equals("Image", ignoreCase = true) ||
        candidate.matches(Regex("(?i)Image\\s+\\d+\\s*[×xX]\\s*\\d+"))
    if (candidate.isNotEmpty() && !generatedPlaceholder) return candidate
    return "Image"
}

package com.airclip.airclip

import java.security.MessageDigest

internal object ForegroundCapturePolicy {
    fun shouldCapture(text: String, history: List<ClipItemRecord>): Boolean {
        if (text.isBlank()) return false
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
        return history.none { record ->
            record.kind != ClipKind.IMAGE.name && record.kind != ClipKind.FILE.name &&
                (record.displayText == text || record.cipherHash == hash)
        }
    }
}

internal object HistoryTransferPolicy {
    const val MAX_INLINE_IMAGE_BYTES = 2L * 1024L * 1024L
    const val MAX_WIRE_MESSAGE_CHARS = 8 * 1024 * 1024
    const val MINIMUM_PUSH_INTERVAL_MS = 30_000L

    fun canInlineImage(byteCount: Long): Boolean =
        byteCount in 0L..MAX_INLINE_IMAGE_BYTES

    fun canParseMessage(charCount: Int): Boolean = charCount in 0..MAX_WIRE_MESSAGE_CHARS

    fun shouldStartPush(connectionId: String, lastConnectionId: String?, nowMs: Long, lastStartedMs: Long): Boolean =
        connectionId != lastConnectionId || nowMs - lastStartedMs >= MINIMUM_PUSH_INTERVAL_MS
}

package com.airclip.airclip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkPolicyTest {
    @Test
    fun `foregrounding does not recapture a clip already in history`() {
        val existing = clip("mac-clip", "Copied on Mac", "mac-device")

        assertFalse(ForegroundCapturePolicy.shouldCapture("Copied on Mac", listOf(existing)))
    }

    @Test
    fun `foregrounding captures clipboard content not yet in history`() {
        val existing = clip("old", "Earlier text", "this-device")

        assertTrue(ForegroundCapturePolicy.shouldCapture("New text", listOf(existing)))
    }

    @Test
    fun `empty clipboard content is not captured`() {
        assertFalse(ForegroundCapturePolicy.shouldCapture("  ", emptyList()))
    }

    @Test
    fun `history image payloads have a bounded inline size`() {
        assertTrue(HistoryTransferPolicy.canInlineImage(HistoryTransferPolicy.MAX_INLINE_IMAGE_BYTES))
        assertFalse(HistoryTransferPolicy.canInlineImage(HistoryTransferPolicy.MAX_INLINE_IMAGE_BYTES + 1L))
        assertFalse(HistoryTransferPolicy.canParseMessage(HistoryTransferPolicy.MAX_WIRE_MESSAGE_CHARS + 1))
    }

    @Test
    fun `history backfill is coalesced for one connection but allowed after reconnect`() {
        assertFalse(HistoryTransferPolicy.shouldStartPush("first", "first", 120L, 100L))
        assertTrue(HistoryTransferPolicy.shouldStartPush("second", "first", 120L, 100L))
        assertTrue(HistoryTransferPolicy.shouldStartPush("first", "first", 30_100L, 100L))
    }

    private fun clip(id: String, text: String, source: String) = ClipItemRecord(
        messageId = id,
        seq = 0L,
        fromDeviceId = source,
        timestampMs = 1_000L,
        cipherHash = "hash",
        preview = text,
        contentText = text,
        kind = ClipKind.TEXT.name,
    )
}

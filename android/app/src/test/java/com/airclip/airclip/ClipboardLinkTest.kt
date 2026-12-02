package com.airclip.airclip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardLinkTest {
    @Test
    fun recognizesBareDomainsAndKeepsCopiedTextUnchanged() {
        for (domain in listOf("akash.com", "service.gov", "site.bd", "example.in", "shop.co")) {
            assertEquals(ClipKind.URL, detectClipKind(domain))
            assertEquals("https://$domain", normalizedWebUrl(domain))
        }
        assertEquals("https://example.com/photo.png", normalizedWebUrl("example.com/photo.png"))
        assertEquals(ClipKind.URL, detectClipKind("example.com/photo.png"))
        assertEquals("http://akash.com", normalizedWebUrl("http://akash.com"))
    }

    @Test
    fun leavesSentencesEmailsAndFileNamesOutOfBareLinkDetection() {
        for (text in listOf("visit akash.com today", "user@akash.com", "photo.png", "report.pdf", "hello world")) {
            assertNull(normalizedWebUrl(text))
        }
        assertEquals(ClipKind.IMAGE, detectClipKind("photo.png"))
        assertEquals(ClipKind.TEXT, detectClipKind("visit akash.com today"))
    }
}

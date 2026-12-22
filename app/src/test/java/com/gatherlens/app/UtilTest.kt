package com.gatherlens.app

import com.gatherlens.app.data.PhotoProcessor
import com.gatherlens.app.util.formatBytes
import com.gatherlens.app.util.joinTokenFromQr
import com.gatherlens.app.util.parseIsoMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilTest {

    @Test fun joinTokenFromGatherLensUri() {
        assertEquals("abc123def456", joinTokenFromQr("blink://join?token=abc123def456"))
    }

    @Test fun joinTokenIgnoresExtraQueryAndFragment() {
        assertEquals("abc123def456", joinTokenFromQr("blink://join?token=abc123def456&ref=qr#top"))
        assertEquals("abc123def456", joinTokenFromQr("https://example.test/j?token=abc123def456&x=1"))
    }

    @Test fun joinTokenIsCaseInsensitiveForKey() {
        assertEquals("AbC123xYz", joinTokenFromQr("blink://join?TOKEN=AbC123xYz"))
    }

    @Test fun joinTokenFallsBackToPathOrRaw() {
        assertEquals("abc123", joinTokenFromQr("blink://join/abc123"))
        assertEquals("  rawtoken  ".trim(), joinTokenFromQr("  rawtoken  "))
        assertEquals("", joinTokenFromQr("   "))
    }

    @Test fun formatBytesScales() {
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("5.0 MB", formatBytes(5L * 1024 * 1024))
        assertEquals("2.50 GB", formatBytes(2684354560L))
    }

    @Test fun parseIsoHandlesValidAndInvalid() {
        assertEquals(1797934530000L, parseIsoMillis("2026-12-22T10:15:30Z"))
        assertNull(parseIsoMillis("not-a-date"))
        assertNull(parseIsoMillis(null))
        assertNull(parseIsoMillis(""))
    }

    @Test fun hammingMeasuresDHashBits() {
        assertEquals(0, PhotoProcessor.hamming("0000000000000000", "0000000000000000"))
        assertEquals(1, PhotoProcessor.hamming("0000000000000000", "0000000000000001"))
        assertEquals(1, PhotoProcessor.hamming("8000000000000000", "0000000000000000"))
        assertEquals(64, PhotoProcessor.hamming("ffffffffffffffff", "0000000000000000"))
        assertTrue(PhotoProcessor.hamming(null, "0000000000000000") == 64)
        assertTrue(PhotoProcessor.hamming("1234", "0000000000000000") == 64)
        assertTrue(PhotoProcessor.hamming("zzzzzzzzzzzzzzzz", "0000000000000000") == 64)
    }
}

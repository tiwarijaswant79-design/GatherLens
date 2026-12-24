package com.gatherlens.app

import com.gatherlens.app.data.PhotoProcessor
import com.gatherlens.app.data.local.PhotoStatus
import com.gatherlens.app.data.local.ROLE_GUEST
import com.gatherlens.app.data.local.ROLE_HOST
import com.gatherlens.app.data.remote.AccountRoleDto
import com.gatherlens.app.data.remote.accountRoleFromProfileRows
import com.gatherlens.app.data.remote.isMissingProfilesTableMessage
import com.gatherlens.app.data.remote.normalizeBackendUrl
import com.gatherlens.app.util.buildInviteUri
import com.gatherlens.app.util.formatBytes
import com.gatherlens.app.util.joinTokenFromQr
import com.gatherlens.app.util.parseInviteQr
import com.gatherlens.app.util.parseIsoMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun inviteRoundTripCarriesBackendForGuestQr() {
        val uri = buildInviteUri("AbC123xYz", "https://backend.example.test/rest/", "pk test/+?&")
        val parsed = parseInviteQr(uri)
        assertEquals("AbC123xYz", parsed.token)
        assertEquals("https://backend.example.test/rest", parsed.backendUrl)
        assertEquals("pk test/+?&", parsed.backendKey)
        assertTrue(parsed.hasBackend)
    }

    @Test fun parseInviteReadsLegacyUrlParamsAndRawToken() {
        val legacy = parseInviteQr("gatherlens://join?invite=abc123&supabase_url=https%3A%2F%2Flegacy.test&anon_key=key")
        assertEquals("abc123", legacy.token)
        assertEquals("https://legacy.test", legacy.backendUrl)
        assertEquals("key", legacy.backendKey)
        assertFalse(parseInviteQr("plain-code-123").hasBackend)
        assertEquals("plain-code-123", parseInviteQr("plain-code-123").token)
    }

    @Test fun backendUrlNormalizationStripsApiSuffixesAndRequiresHttps() {
        assertEquals("https://backend.example.test", normalizeBackendUrl(" https://backend.example.test/rest/ "))
        assertEquals("https://backend.example.test", normalizeBackendUrl("https://backend.example.test/auth"))
        assertNull(normalizeBackendUrl("http://backend.example.test"))
        assertNull(normalizeBackendUrl("https://backend.example.test/?query=1"))
        assertNull(normalizeBackendUrl("not a url"))
    }

    @Test fun existingProfileControlsAccountRole() {
        assertEquals(ROLE_GUEST, accountRoleFromProfileRows(listOf(AccountRoleDto("guest"))))
        assertEquals(ROLE_HOST, accountRoleFromProfileRows(listOf(AccountRoleDto("host"))))
    }

    @Test fun missingProfileKeepsLegacyHostButMalformedProfileDoesNot() {
        assertEquals(ROLE_HOST, accountRoleFromProfileRows(emptyList()))
        assertEquals(ROLE_GUEST, accountRoleFromProfileRows(listOf(AccountRoleDto())))
        assertEquals(ROLE_GUEST, accountRoleFromProfileRows(listOf(AccountRoleDto("unexpected"))))
    }

    @Test fun onlyMissingProfilesRelationUsesLegacyFallback() {
        assertTrue(isMissingProfilesTableMessage("relation \"public.profiles\" does not exist"))
        assertTrue(isMissingProfilesTableMessage("Could not find the table 'public.profiles' in the schema cache"))
        assertTrue(isMissingProfilesTableMessage("ERROR: undefined table profiles"))
        assertFalse(isMissingProfilesTableMessage("Network unavailable"))
        assertFalse(isMissingProfilesTableMessage("Request failed (503)"))
        assertFalse(isMissingProfilesTableMessage("permission denied for table profiles"))
        assertFalse(isMissingProfilesTableMessage("JWT expired"))
    }

    @Test fun pendingUploadStatesAreDistinctFromApprovalWait() {
        assertTrue(PhotoStatus.isPending(PhotoStatus.QUEUED))
        assertTrue(PhotoStatus.isPending(PhotoStatus.UPLOADING))
        assertTrue(PhotoStatus.isPending(PhotoStatus.UPLOADED))
        assertFalse(PhotoStatus.isPending(PhotoStatus.AWAITING_APPROVAL))
        assertFalse(PhotoStatus.isPending(PhotoStatus.CONFIRMED))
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

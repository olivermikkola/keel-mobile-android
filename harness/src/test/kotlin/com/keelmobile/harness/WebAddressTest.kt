package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebAddressTest {
    @Test
    fun matchesUserAuthoredUrlsWithCaseInsensitiveHostAndProsePunctuation() {
        val messages = listOf(
            "Check https://Example.COM/docs/guide?v=1.",
            "Also see (moesystems.com/keel) and [docs](https://keel.dev/a(b))."
        )
        assertTrue(WebAddress.containsAddress(messages))
        assertTrue(WebAddress.userWrote("https://example.com/docs/guide?v=1", messages))
        assertTrue(WebAddress.userWrote("https://moesystems.com/keel", messages))
        assertTrue(WebAddress.userWrote("http://moesystems.com/keel", messages))
        assertTrue(WebAddress.userWrote("https://keel.dev/a(b)", messages))
    }

    @Test
    fun rejectsUnauthoredUrlsQueryExfiltrationAndSchemeDowngrade() {
        val messages = listOf("Read https://example.com/page please")
        assertFalse(WebAddress.userWrote("https://example.com/page?secret=123", messages))
        assertFalse(WebAddress.userWrote("http://example.com/page", messages))
        assertFalse(WebAddress.userWrote("https://evil.example.com/page", messages))
        assertFalse(WebAddress.containsAddress(listOf("No links here, just hello@example.com")))
    }

    @Test
    fun rejectsCredentialsNonHttpSchemesAndOversizedUrls() {
        assertNull(WebAddress.validatedUri("https://user:pass@example.com/"))
        assertNull(WebAddress.validatedUri("file:///etc/passwd"))
        assertNull(WebAddress.validatedUri("javascript:alert(1)"))
        assertNull(WebAddress.validatedUri("https://example.com/" + "a".repeat(WebAddress.MAX_URL_BYTES)))
        assertNotNull(WebAddress.validatedUri("https://example.com:443/"))
    }
}

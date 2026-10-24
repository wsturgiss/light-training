package com.thelightphone.training.webhook

import com.thelightphone.training.webhook.CoachWebhookQr.ParseResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CoachWebhookQrTest {

    private fun success(raw: String): CoachWebhookQr.Config = assertIs<ParseResult.Success>(CoachWebhookQr.parse(raw)).config

    private fun failure(raw: String): String = assertIs<ParseResult.Failure>(CoachWebhookQr.parse(raw)).reason

    // --- JSON ---

    @Test
    fun `json with url and token`() {
        assertEquals(
            CoachWebhookQr.Config("https://coach.example.com/hook", "s3cret-token"),
            success("""{"url":"https://coach.example.com/hook","token":"s3cret-token"}"""),
        )
    }

    @Test
    fun `json token is optional`() {
        assertEquals(CoachWebhookQr.Config("https://coach.example.com/hook", null), success("""{"url":"https://coach.example.com/hook"}"""))
    }

    @Test
    fun `json null or blank token means no token`() {
        assertEquals(null, success("""{"url":"https://a.example/h","token":null}""").token)
        assertEquals(null, success("""{"url":"https://a.example/h","token":"   "}""").token)
    }

    @Test
    fun `json values and surrounding whitespace are trimmed, unknown keys ignored`() {
        assertEquals(
            CoachWebhookQr.Config("https://a.example/h", "tok"),
            success("""  { "url": " https://a.example/h ", "token": " tok ", "v": 2, "label": "Coach" }
"""),
        )
    }

    @Test
    fun `json without a url is rejected`() {
        assertTrue("url" in failure("""{"token":"tok"}"""))
        assertTrue("url" in failure("""{"url":42}"""))
    }

    @Test
    fun `json with a non-string token is rejected`() {
        assertTrue("token" in failure("""{"url":"https://a.example/h","token":123}"""))
        assertTrue("token" in failure("""{"url":"https://a.example/h","token":{"x":1}}"""))
    }

    @Test
    fun `malformed json and json arrays are rejected`() {
        failure("""{"url":"https://a.example/h",""")
        failure("""{url: https://a.example/h}""")
        failure("""["https://a.example/h"]""")
    }

    // --- Plain URL ---

    @Test
    fun `plain https url has no token`() {
        assertEquals(CoachWebhookQr.Config("https://coach.example.com/hook?x=1", null), success("https://coach.example.com/hook?x=1\n"))
    }

    @Test
    fun `scheme check is case-insensitive and http is allowed through the parser`() {
        // The parser only screens out non-web codes; CoachWebhookClient.validateUrl, applied
        // before saving, is what insists on https.
        success("HTTPS://coach.example.com/hook")
        success("http://coach.example.com/hook")
    }

    // --- Non-http(s) and junk ---

    @Test
    fun `non http schemes are rejected, in either format`() {
        listOf(
            "ftp://coach.example.com/hook",
            "javascript:alert(1)",
            "file:///sdcard/hook",
            "WIFI:S:home;T:WPA;P:pass;;",
            "mailto:coach@example.com",
            """{"url":"ftp://coach.example.com/hook","token":"t"}""",
        ).forEach { raw ->
            assertTrue("http" in failure(raw), raw)
        }
    }

    @Test
    fun `text without a scheme, a host, or anything at all is rejected`() {
        failure("coach.example.com/hook")
        failure("https:///no-host")
        failure("not a url at all")
        failure("   ")
    }

    // --- Masking ---

    @Test
    fun `long tokens show only their last four characters`() {
        val masked = CoachWebhookQr.maskToken("abcdefghijklmnop-WXYZ")
        assertTrue(masked.endsWith("WXYZ"))
        assertFalse("abcd" in masked)
    }

    @Test
    fun `short tokens are fully masked`() {
        val masked = CoachWebhookQr.maskToken("short-tok")
        assertFalse(masked.any { it.isLetterOrDigit() })
    }
}

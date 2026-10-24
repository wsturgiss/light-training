package com.thelightphone.training.webhook

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URISyntaxException

/**
 * Reads a webhook configuration out of a scanned QR code. Two formats:
 *
 * - JSON: `{"url": "https://...", "token": "..."}`. `token` is optional; absent, null, or blank
 *   all mean "no token". Other keys are ignored, so the format can grow.
 * - A bare URL: `https://...`, meaning a webhook with no token.
 *
 * Only http(s) URLs get through. That is a coarser check than [CoachWebhookClient.validateUrl],
 * which the caller still applies before saving (it also requires https); this one exists so a QR
 * code for something else entirely -- a Wi-Fi network, a contact, `javascript:` -- is reported as
 * "not a webhook code" rather than offered for confirmation.
 *
 * `scripts/make-webhook-qr.sh` generates codes in the JSON format.
 */
internal object CoachWebhookQr {

    data class Config(val url: String, val token: String?)

    sealed interface ParseResult {
        data class Success(val config: Config) : ParseResult
        data class Failure(val reason: String) : ParseResult
    }

    private val json = Json { isLenient = false }

    fun parse(raw: String): ParseResult {
        val text = raw.trim()
        if (text.isEmpty()) return ParseResult.Failure("The QR code was empty.")
        return if (text.startsWith("{")) parseJson(text) else parseUrl(text, token = null)
    }

    private fun parseJson(text: String): ParseResult {
        val obj = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return ParseResult.Failure("The QR code isn't valid webhook JSON.")

        val url = (obj["url"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return ParseResult.Failure("The QR code's JSON has no \"url\".")
        val token = when (val value = obj["token"]) {
            null, JsonNull -> null
            is JsonPrimitive -> if (value.isString) value.content.trim().ifEmpty { null }
                else return ParseResult.Failure("The QR code's \"token\" must be a string.")
            else -> return ParseResult.Failure("The QR code's \"token\" must be a string.")
        }
        return parseUrl(url.trim(), token)
    }

    private fun parseUrl(text: String, token: String?): ParseResult {
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return ParseResult.Failure("The QR code doesn't contain a webhook URL.")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return ParseResult.Failure("The QR code doesn't contain a web (http/https) URL.")
        }
        if (uri.host.isNullOrEmpty()) {
            return ParseResult.Failure("The QR code's URL has no host.")
        }
        return ParseResult.Success(Config(url = text, token = token))
    }

    /**
     * For the confirmation screen: enough to recognise the token, not enough to use it. The
     * last four characters are shown only for tokens long enough that four characters give
     * little away.
     */
    fun maskToken(token: String): String =
        if (token.length >= MIN_LENGTH_TO_REVEAL_TAIL) "${MASK.repeat(MASK_LENGTH)}${token.takeLast(TAIL_LENGTH)}"
        else MASK.repeat(MASK_LENGTH)

    private const val MASK = "•"
    private const val MASK_LENGTH = 8
    private const val TAIL_LENGTH = 4
    private const val MIN_LENGTH_TO_REVEAL_TAIL = 16
}

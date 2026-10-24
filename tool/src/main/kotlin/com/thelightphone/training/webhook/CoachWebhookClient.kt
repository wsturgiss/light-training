package com.thelightphone.training.webhook

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** How one delivery attempt ended. */
internal sealed interface DeliveryOutcome {
    /** The receiver accepted it (any 2xx). */
    data object Delivered : DeliveryOutcome

    /** Worth trying again later: offline, timed out, or the receiver is overloaded or down. */
    data class Transient(val reason: String) : DeliveryOutcome

    /** The receiver refused it and will keep refusing (bad URL, bad token, rejected body).
     * Retrying with backoff won't help; the user has to fix the configuration. */
    data class Rejected(val reason: String) : DeliveryOutcome

    companion object {
        fun forStatus(code: Int): DeliveryOutcome = when {
            code in 200..299 -> Delivered
            // 408 Request Timeout, 425 Too Early, 429 Too Many Requests: the receiver asking us
            // to come back later, which is exactly what the retry backoff does.
            code == 408 || code == 425 || code == 429 || code >= 500 -> Transient("HTTP $code")
            else -> Rejected("HTTP $code")
        }
    }
}

/**
 * POSTs one JSON body to the configured webhook.
 *
 * The bearer token goes into the Authorization header and nowhere else: it is never logged, and
 * it never appears in a [DeliveryOutcome] reason, which is shown in Settings.
 */
internal class CoachWebhookClient(
    private val url: String,
    private val bearerToken: String?,
) {
    fun post(body: String): DeliveryOutcome {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return DeliveryOutcome.Rejected("Invalid webhook URL")
        }
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.doOutput = true
            // A redirect would replay the Authorization header to wherever it points.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            if (!bearerToken.isNullOrEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            DeliveryOutcome.forStatus(connection.responseCode)
        } catch (e: IOException) {
            // Offline, DNS failure, refused connection, timeout, TLS failure.
            DeliveryOutcome.Transient(e.describe())
        } finally {
            connection.disconnect()
        }
    }

    // A fixed description rather than the exception message, which can be long, localized, or
    // echo the request URL back.
    private fun IOException.describe(): String = when (this) {
        is java.net.UnknownHostException -> "Offline or unknown host"
        is java.net.SocketTimeoutException -> "Timed out"
        is java.net.ConnectException -> "Connection refused"
        is javax.net.ssl.SSLException -> "TLS error"
        else -> "Network error"
    }

    companion object {
        private const val TIMEOUT_MILLIS = 15_000

        /**
         * Returns why [raw] can't be used as a webhook URL, or null if it can. Only https is
         * accepted: the request can carry a bearer token, and Android refuses cleartext HTTP
         * for this tool anyway (it doesn't declare the cleartext-http capability).
         */
        fun validateUrl(raw: String): String? {
            val uri = try {
                URI(raw.trim())
            } catch (e: java.net.URISyntaxException) {
                return "That doesn't look like a URL."
            }
            return when {
                !uri.scheme.equals("https", ignoreCase = true) -> "The webhook URL must start with https://"
                uri.host.isNullOrEmpty() -> "The webhook URL needs a host, e.g. https://example.com/hook"
                uri.userInfo != null -> "Put credentials in the bearer token, not the URL."
                else -> null
            }
        }
    }
}

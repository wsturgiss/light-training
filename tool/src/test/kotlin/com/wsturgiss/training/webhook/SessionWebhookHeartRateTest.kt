package com.wsturgiss.training.webhook

import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.cardioWindow
import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.HeartRateSummary
import com.wsturgiss.training.model.SessionHeartRate
import com.wsturgiss.training.model.sessionVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Heart rate in the webhook: the `heartRate` object's exact shape for every status, the
 * `deliveryType` / `previouslySentAt` fields, and the flow from a "pending" send to an "update"
 * once the heart rate is recorded.
 */
class SessionWebhookHeartRateTest {

    // A 30-minute elliptical saved at 2026-11-22T19:30:00Z (14:30 EST).
    private val saved = 1_795_375_800_000L
    private val elliptical = CardioSession(
        id = "811cf34b-0000-4000-8000-000000000000",
        exerciseId = "elliptical",
        date = LocalDate.of(2026, 11, 22),
        durationSeconds = 1_800,
        distanceKm = 4.1,
        pace = "7:19 /km",
        createdAt = saved,
        updatedAt = saved,
        completedAt = saved,
    )
    private val window: SessionWindow = cardioWindow(elliptical)!!
    private val summary = HeartRateSummary(
        "whoop-poc", null, window.startUnix, window.endUnix, 132, 151,
        mapOf("Z0" to 120, "Z1" to 180, "Z2" to 900, "Z3" to 600), peak5sBpm = 158,
    )

    private fun encode(payload: SessionWebhookPayload): JsonObject =
        Json.parseToJsonElement(SessionWebhookPayload.encode(payload)).jsonObject

    private fun heartRate(hr: WebhookHeartRateJson): JsonObject =
        encode(SessionWebhookPayload.forCardio(elliptical, "Elliptical", hr))["heartRate"]!!.jsonObject

    private val allKeys = setOf(
        "status", "final", "covered", "source", "sourceId", "matched", "windowStart", "windowEnd",
        "avgBpm", "maxBpm", "peak5sBpm", "zoneSeconds", "updatedAt",
    )

    @Test
    fun `attached heart rate carries avg, max, 5-second peak, every zone, source and coverage`() {
        val changed = saved + 3_600_000
        val hr = heartRate(WebhookHeartRateJson.from(SessionHeartRate.Attached(summary, auto = true), changed, window, true))
        assertEquals(allKeys, hr.keys)
        assertEquals("attached", hr["status"]!!.jsonPrimitive.content)
        assertTrue(hr["final"]!!.jsonPrimitive.boolean)
        assertTrue(hr["covered"]!!.jsonPrimitive.boolean)
        assertEquals("whoop-poc", hr["source"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, hr["sourceId"])
        assertEquals("auto", hr["matched"]!!.jsonPrimitive.content)
        assertEquals("2026-11-22T19:00:00.000Z", hr["windowStart"]!!.jsonPrimitive.content)
        assertEquals("2026-11-22T19:30:00.000Z", hr["windowEnd"]!!.jsonPrimitive.content)
        assertEquals(132, hr["avgBpm"]!!.jsonPrimitive.int)
        assertEquals(151, hr["maxBpm"]!!.jsonPrimitive.int)
        assertEquals(158, hr["peak5sBpm"]!!.jsonPrimitive.int)
        val zones = hr["zoneSeconds"]!!.jsonObject
        assertEquals(listOf("Z0", "Z1", "Z2", "Z3", "Z4", "Z5"), zones.keys.toList())
        assertEquals(listOf(120, 180, 900, 600, 0, 0), zones.values.map { it.jsonPrimitive.int })
        assertEquals("2026-11-22T20:30:00.000Z", hr["updatedAt"]!!.jsonPrimitive.content)
    }

    @Test
    fun `no heart rate yet with a source set up is pending, not final`() {
        val hr = heartRate(WebhookHeartRateJson.from(null, null, window, sourceConfigured = true, pendingSource = "chest-strap-bridge"))
        assertEquals(allKeys, hr.keys)
        assertEquals("pending", hr["status"]!!.jsonPrimitive.content)
        assertFalse(hr["final"]!!.jsonPrimitive.boolean)
        assertFalse(hr["covered"]!!.jsonPrimitive.boolean)
        assertEquals("chest-strap-bridge", hr["source"]!!.jsonPrimitive.content)
        assertEquals("2026-11-22T19:00:00.000Z", hr["windowStart"]!!.jsonPrimitive.content)
        listOf("avgBpm", "maxBpm", "peak5sBpm", "zoneSeconds", "matched", "updatedAt").forEach { assertEquals(JsonNull, hr[it], it) }
    }

    @Test
    fun `a live-only source reports stored heart rate as unavailable, not pending`() {
        // HeartRateRepository records a 404 from /v1/hr/range; storedHeartRateAvailable is then false.
        val hr = WebhookHeartRateJson.from(null, null, window, sourceConfigured = false, pendingSource = "live-only-bridge")
        assertEquals("unavailable", hr.status)
        assertTrue(hr.final)
    }

    @Test
    fun `final states without numbers - none, declined, unavailable`() {
        val none = heartRate(
            WebhookHeartRateJson.from(SessionHeartRate.NoData("whoop-poc", window.startUnix, window.endUnix), saved, window, true),
        )
        assertEquals("none", none["status"]!!.jsonPrimitive.content)
        assertTrue(none["final"]!!.jsonPrimitive.boolean)
        assertTrue(none["covered"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, none["avgBpm"])

        val declined = heartRate(WebhookHeartRateJson.from(SessionHeartRate.Declined, saved, window, true))
        assertEquals("declined", declined["status"]!!.jsonPrimitive.content)
        assertTrue(declined["final"]!!.jsonPrimitive.boolean)

        // No source set up, no recorded start time, or a zero-length session: nothing will come.
        val noSource = WebhookHeartRateJson.from(null, null, window, sourceConfigured = false)
        val noWindow = WebhookHeartRateJson.from(null, null, null, sourceConfigured = true)
        val empty = WebhookHeartRateJson.from(null, null, SessionWindow("x", 5, 5), sourceConfigured = true)
        for (hr in listOf(noSource, noWindow, empty)) {
            assertEquals("unavailable", hr.status)
            assertTrue(hr.final)
        }
    }

    @Test
    fun `strength sessions send heartRate as an explicit null`() {
        val workout = com.wsturgiss.training.model.WorkoutSession(
            id = "w", name = "Workout", date = LocalDate.of(2026, 11, 22), exercises = emptyList(),
        )
        val json = encode(SessionWebhookPayload.forWorkout(workout))
        assertTrue("heartRate" in json)
        assertEquals(JsonNull, json["heartRate"])
    }

    @Test
    fun `first delivery is new, later ones are updates with the previous send time`() {
        val pending = WebhookHeartRateJson.from(null, null, window, true)
        val first = encode(SessionWebhookPayload.forCardio(elliptical, "Elliptical", pending))
        assertEquals("new", first["deliveryType"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, first["previouslySentAt"])

        val again = encode(SessionWebhookPayload.forCardio(elliptical, "Elliptical", pending, previouslySentAt = saved + 2_000))
        assertEquals("update", again["deliveryType"]!!.jsonPrimitive.content)
        assertEquals("2026-11-22T19:30:02.000Z", again["previouslySentAt"]!!.jsonPrimitive.content)
        assertEquals(elliptical.id, again["sessionId"]!!.jsonPrimitive.content)
    }

    // --- The pending -> update flow, with the trigger deciding each step ---

    @Test
    fun `heart rate arriving after a pending send goes out as an update with a later lastEditedAt`() {
        val activeSince = saved - 86_400_000 // webhook set up the day before
        val sentAt = saved + 2_000

        // 1. Saved and sent at once, heart rate pending.
        val atSave = DeliveryState(elliptical.id, SessionKind.CARDIO, lastEditedAt = saved, completedAt = saved, sentEditedAt = null)
        assertTrue(SessionWebhookTrigger.isDue(atSave, activeSince))
        assertFalse(SessionWebhookTrigger.isUpdate(atSave, activeSince))
        val afterSend = atSave.copy(sentEditedAt = saved, lastSentAt = sentAt)
        assertFalse(SessionWebhookTrigger.isDue(afterSend, activeSince))

        // 2. An hour later the source has the heart rate and auto-match records it.
        val recordedAt = saved + 3_600_000
        val version = sessionVersion(elliptical.updatedAt, recordedAt)
        assertEquals(recordedAt, version)
        val withHr = afterSend.copy(lastEditedAt = version, sessionEditedAt = elliptical.updatedAt)
        assertTrue(SessionWebhookTrigger.isDue(withHr, activeSince))
        assertTrue(SessionWebhookTrigger.isUpdate(withHr, activeSince))

        // 3. The update: same sessionId, deliveryType "update", lastEditedAt moved, heart rate final.
        val json = encode(
            SessionWebhookPayload.forCardio(
                elliptical, "Elliptical",
                WebhookHeartRateJson.from(SessionHeartRate.Attached(summary, auto = true), recordedAt, window, true),
                version = version,
                previouslySentAt = withHr.lastSentAt,
            ),
        )
        assertEquals("update", json["deliveryType"]!!.jsonPrimitive.content)
        assertEquals("2026-11-22T20:30:00.000Z", json["lastEditedAt"]!!.jsonPrimitive.content)
        assertEquals("attached", json["heartRate"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        // The session's own fields are unchanged by the heart rate.
        assertEquals("4.1", json["session"]!!.jsonObject["distanceKm"]!!.jsonPrimitive.content)
    }

    @Test
    fun `back-filled heart rate does not post a session the receiver never had`() {
        val activeSince = saved + 86_400_000 // webhook set up the day after the session
        val recordedAt = activeSince + 3_600_000
        val old = DeliveryState(
            elliptical.id, SessionKind.CARDIO,
            lastEditedAt = sessionVersion(saved, recordedAt), sessionEditedAt = saved,
            completedAt = saved, sentEditedAt = null, lastSentAt = null,
        )
        assertFalse(SessionWebhookTrigger.isDue(old, activeSince))
    }

    @Test
    fun `the update example in WEBHOOK md is exactly what is sent`() {
        val recordedAt = saved + 3_600_000
        val payload = SessionWebhookPayload.forCardio(
            elliptical, "Elliptical",
            WebhookHeartRateJson.from(SessionHeartRate.Attached(summary, auto = true), recordedAt, window, true),
            version = sessionVersion(elliptical.updatedAt, recordedAt),
            previouslySentAt = saved + 2_000,
        )
        assertEquals(Json.parseToJsonElement(DOCUMENTED_UPDATE), Json.parseToJsonElement(SessionWebhookPayload.encode(payload)))
    }
}

/** Copied from tool/WEBHOOK.md, "Example: a cardio update with heart rate". */
private const val DOCUMENTED_UPDATE = """
{
  "schemaVersion": 1,
  "sessionId": "811cf34b-0000-4000-8000-000000000000",
  "lastEditedAt": "2026-11-22T20:30:00.000Z",
  "completedAt": "2026-11-22T19:30:00.000Z",
  "session": {
    "kind": "cardio",
    "id": "811cf34b-0000-4000-8000-000000000000",
    "exerciseId": "elliptical",
    "exercise": "Elliptical",
    "date": "2026-11-22",
    "createdAt": "2026-11-22T19:30:00.000Z",
    "durationSeconds": 1800,
    "distanceKm": 4.1,
    "pace": "7:19 /km"
  },
  "deliveryType": "update",
  "previouslySentAt": "2026-11-22T19:30:02.000Z",
  "heartRate": {
    "status": "attached",
    "final": true,
    "covered": true,
    "source": "whoop-poc",
    "sourceId": null,
    "matched": "auto",
    "windowStart": "2026-11-22T19:00:00.000Z",
    "windowEnd": "2026-11-22T19:30:00.000Z",
    "avgBpm": 132,
    "maxBpm": 151,
    "peak5sBpm": 158,
    "zoneSeconds": { "Z0": 120, "Z1": 180, "Z2": 900, "Z3": 600, "Z4": 0, "Z5": 0 },
    "updatedAt": "2026-11-22T20:30:00.000Z"
  }
}
"""

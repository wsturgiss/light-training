package com.wsturgiss.training.webhook

import com.wsturgiss.training.model.CardioSession
import com.wsturgiss.training.model.LoggedWeightExercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.SetStatus
import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WorkoutSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The webhook body is a contract with someone else's server, so these pin its exact shape:
 * field names, types, timestamp format, and explicit nulls.
 */
class SessionWebhookPayloadTest {
    private companion object {
        val UNAVAILABLE = WebhookHeartRateJson.from(null, null, null, sourceConfigured = false)
    }

    private val workout = WorkoutSession(
        id = "6f1c0e1a-2b3c-4d5e-8f90-1a2b3c4d5e6f",
        name = "Workout 2026-10-24",
        date = LocalDate.of(2026, 10, 24),
        createdAt = 1_792_848_000_000L, // 2026-10-24T13:20:00Z
        updatedAt = 1_792_851_845_100L, // 2026-10-24T14:24:05.100Z
        completedAt = 1_792_851_845_100L,
        exercises = listOf(
            LoggedWeightExercise(
                exerciseId = "bench-press",
                name = "Bench Press",
                muscleGroup = MuscleGroup("chest", "Chest"),
                secondaryMuscleGroups = listOf(MuscleGroup("triceps", "Triceps"), MuscleGroup("shoulders", "Shoulders")),
                sets = listOf(
                    WeightSet(reps = 8, weightKg = 80.0, status = SetStatus.LOGGED),
                    WeightSet(reps = 6, weightKg = 85.0, status = SetStatus.SUGGESTED),
                ),
            ),
            LoggedWeightExercise(
                exerciseId = "pull-up",
                name = "Pull-up",
                muscleGroup = MuscleGroup("back", "Back"),
                sets = listOf(WeightSet(reps = 10, weightKg = null)),
            ),
        ),
    )

    private fun encode(payload: SessionWebhookPayload): JsonObject =
        Json.parseToJsonElement(SessionWebhookPayload.encode(payload)).jsonObject

    @Test
    fun `envelope carries id, edit and completion times and schema version`() {
        val json = encode(SessionWebhookPayload.forWorkout(workout))
        assertEquals(1, json["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals(workout.id, json["sessionId"]!!.jsonPrimitive.content)
        assertEquals("2026-10-24T14:24:05.100Z", json["lastEditedAt"]!!.jsonPrimitive.content)
        assertEquals("2026-10-24T14:24:05.100Z", json["completedAt"]!!.jsonPrimitive.content)
        assertEquals(
            setOf("schemaVersion", "sessionId", "lastEditedAt", "completedAt", "session", "deliveryType", "previouslySentAt", "heartRate"),
            json.keys,
        )
    }

    @Test
    fun `in-progress session sends completedAt as an explicit null`() {
        val json = encode(SessionWebhookPayload.forWorkout(workout.copy(completedAt = null)))
        assertTrue("completedAt" in json)
        assertEquals(JsonNull, json["completedAt"])
    }

    @Test
    fun `weights session includes every set with its status`() {
        val session = encode(SessionWebhookPayload.forWorkout(workout))["session"]!!.jsonObject
        assertEquals("weights", session["kind"]!!.jsonPrimitive.content)
        assertEquals(workout.id, session["id"]!!.jsonPrimitive.content)
        assertEquals("2026-10-24", session["date"]!!.jsonPrimitive.content)
        assertEquals("2026-10-24T13:20:00.000Z", session["createdAt"]!!.jsonPrimitive.content)

        val exercises = session["exercises"]!!.jsonArray
        assertEquals(2, exercises.size)
        val bench = exercises[0].jsonObject
        assertEquals("bench-press", bench["exerciseId"]!!.jsonPrimitive.content)
        assertEquals("Chest", bench["muscleGroup"]!!.jsonPrimitive.content)
        assertEquals(listOf("Triceps", "Shoulders"), bench["secondaryMuscleGroups"]!!.jsonArray.map { it.jsonPrimitive.content })
        val sets = bench["sets"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("LOGGED", "SUGGESTED"), sets.map { it["status"]!!.jsonPrimitive.content })
        assertEquals("80.0", sets[0]["weightKg"]!!.jsonPrimitive.content)
    }

    @Test
    fun `bodyweight set has an explicit null weight`() {
        val session = encode(SessionWebhookPayload.forWorkout(workout))["session"]!!.jsonObject
        val pullUpSet = session["exercises"]!!.jsonArray[1].jsonObject["sets"]!!.jsonArray[0].jsonObject
        assertEquals(JsonNull, pullUpSet["weightKg"])
    }

    @Test
    fun `cardio session embeds the resolved exercise name`() {
        val cardio = CardioSession(
            id = "c-1",
            exerciseId = "running",
            date = LocalDate.of(2026, 10, 23),
            durationSeconds = 1_830,
            distanceKm = 5.2,
            pace = "5:52 /km",
            createdAt = 1_761_230_000_000L,
            updatedAt = 1_761_230_000_000L,
            completedAt = 1_761_230_000_000L,
        )
        val json = encode(SessionWebhookPayload.forCardio(cardio, exerciseName = "Running", heartRate = UNAVAILABLE))
        assertEquals("c-1", json["sessionId"]!!.jsonPrimitive.content)
        val session = json["session"]!!.jsonObject
        assertEquals("cardio", session["kind"]!!.jsonPrimitive.content)
        assertEquals("Running", session["exercise"]!!.jsonPrimitive.content)
        assertEquals("running", session["exerciseId"]!!.jsonPrimitive.content)
        assertEquals(1_830, session["durationSeconds"]!!.jsonPrimitive.int)
        assertFalse("exercises" in session)
    }

    @Test
    fun `cardio logged before completion tracking has a null completedAt`() {
        val legacy = CardioSession(id = "c-0", exerciseId = "rowing", date = LocalDate.of(2026, 1, 1), durationSeconds = 600)
        assertEquals(JsonNull, encode(SessionWebhookPayload.forCardio(legacy, "Rowing", UNAVAILABLE))["completedAt"])
    }

    @Test
    fun `timestamps always have three fractional digits so they sort as strings`() {
        assertEquals("2026-10-24T14:24:05.000Z", SessionWebhookPayload.isoTimestamp(1_792_851_845_000L))
        assertEquals("2026-10-24T14:24:05.100Z", SessionWebhookPayload.isoTimestamp(1_792_851_845_100L))
        assertTrue(SessionWebhookPayload.isoTimestamp(1_792_851_845_100L) < SessionWebhookPayload.isoTimestamp(1_792_851_845_123L))
    }

    @Test
    fun `payload never contains anything token-shaped`() {
        val body = SessionWebhookPayload.encode(SessionWebhookPayload.forWorkout(workout))
        assertFalse("token" in body.lowercase())
        assertFalse("bearer" in body.lowercase())
        assertFalse("authorization" in body.lowercase())
    }

    // --- Response handling and URL rules, which decide retries ---

    @Test
    fun `2xx is delivered, overload and server errors retry, other 4xx are rejected`() {
        assertEquals(DeliveryOutcome.Delivered, DeliveryOutcome.forStatus(200))
        assertEquals(DeliveryOutcome.Delivered, DeliveryOutcome.forStatus(204))
        listOf(408, 425, 429, 500, 503).forEach {
            assertTrue(DeliveryOutcome.forStatus(it) is DeliveryOutcome.Transient, "HTTP $it")
        }
        listOf(301, 400, 401, 403, 404, 422).forEach {
            assertTrue(DeliveryOutcome.forStatus(it) is DeliveryOutcome.Rejected, "HTTP $it")
        }
    }

    @Test
    fun `only https URLs with a host and no embedded credentials are accepted`() {
        assertNull(SessionWebhookClient.validateUrl("https://coach.example.com/hooks/training"))
        assertNull(SessionWebhookClient.validateUrl("  https://coach.example.com:8443/h?x=1  "))
        assertTrue(SessionWebhookClient.validateUrl("http://coach.example.com/h") != null)
        assertTrue(SessionWebhookClient.validateUrl("ftp://coach.example.com/h") != null)
        assertTrue(SessionWebhookClient.validateUrl("coach.example.com/h") != null)
        assertTrue(SessionWebhookClient.validateUrl("https:///nohost") != null)
        assertTrue(SessionWebhookClient.validateUrl("https://user:pass@coach.example.com/h") != null)
        assertTrue(SessionWebhookClient.validateUrl("https://exa mple.com") != null)
    }
}

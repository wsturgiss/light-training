package com.wsturgiss.training.webhook

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import com.wsturgiss.training.heartrate.cardioWindow
import com.wsturgiss.training.model.HeartRateRepository
import com.wsturgiss.training.model.TrainingPreferences
import com.wsturgiss.training.model.TrainingRepository
import com.wsturgiss.training.model.heartRateRepository
import com.wsturgiss.training.model.sessionVersion
import com.wsturgiss.training.model.storedHeartRateAvailable
import com.wsturgiss.training.model.trainingRepository
import com.wsturgiss.training.model.webhookDeliveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal const val SESSION_WEBHOOK_JOB = "session-webhook-send"

/**
 * Sends whatever [SessionWebhookTrigger] says is due. Runs under WorkManager via LightWork: as a
 * one-off when something should go out now, and on a periodic sweep while the webhook is on.
 */
@LightJob(SESSION_WEBHOOK_JOB)
val sessionWebhookJob: LightJobHandler = { ctx, _ -> SessionWebhook.deliverDue(ctx) }

/**
 * The session-complete webhook: settings, scheduling, and the delivery run itself.
 *
 * Scheduling goes through the SDK's [LightWork], which has no way to set a network constraint or
 * an initial delay. Instead:
 * - **Offline**: a failed connection returns [LightJobResult.Retry], which WorkManager reschedules
 *   with its default exponential backoff (30 s, doubling, capped at 5 h). That stands in for a
 *   network constraint -- the job wakes, fails fast, and backs off. Delivery state is in Room, so
 *   an unsent session is still due after the app restarts.
 * - **Sweep**: a periodic run every [SWEEP_INTERVAL] while the webhook is on. It retries a
 *   rejected send after the user fixes the settings, and runs heart-rate auto-match in the
 *   background so heart rate that arrives later goes out as an "update".
 * - **Heart rate**: each run first runs auto-match (throttled to every 5 min, whoever runs it).
 *   Heart rate it attaches makes the session due again, and it goes out in the same run as an
 *   "update". A cardio session saved before the source has its heart rate goes out at once with
 *   heart rate "pending", and again once a later run finds it.
 */
internal object SessionWebhook {
    val SWEEP_INTERVAL: Duration = 15.minutes

    /** The one-off and the sweep need separate uniqueness slots: a one-off enqueued under the
     * sweep's name would REPLACE, i.e. cancel, the periodic schedule. */
    private const val SWEEP_TAG = "session-webhook-sweep"
    private const val TAG = "SessionWebhook"

    data class Config(val url: String, val enabled: Boolean, val activeSince: Long) {
        val isActive: Boolean get() = enabled && url.isNotBlank()
    }

    data class Status(val config: Config, val lastResult: String?, val lastResultAt: Long?)

    fun status(dataStore: DataStore<Preferences>): Flow<Status> = dataStore.data.map { prefs ->
        Status(
            config = prefs.toConfig(),
            lastResult = prefs[TrainingPreferences.WEBHOOK_LAST_RESULT],
            lastResultAt = prefs[TrainingPreferences.WEBHOOK_LAST_RESULT_AT],
        )
    }

    suspend fun config(dataStore: DataStore<Preferences>): Config = dataStore.data.first().toConfig()

    private fun Preferences.toConfig() = Config(
        url = this[TrainingPreferences.WEBHOOK_URL].orEmpty(),
        enabled = this[TrainingPreferences.WEBHOOK_ENABLED] == true,
        activeSince = this[TrainingPreferences.WEBHOOK_ACTIVE_SINCE] ?: Long.MAX_VALUE,
    )

    fun tokenStore(ctx: SealedLightContext): SessionWebhookTokenStore =
        SessionWebhookTokenStore.inPrivateFiles(ctx.filesDir)

    /**
     * Saves the URL. Blank clears it and switches sending off. A different URL resets
     * `activeSince` to now, so pointing the webhook somewhere new doesn't post history there.
     * Call [validate][SessionWebhookClient.validateUrl] first.
     */
    suspend fun saveUrl(ctx: SealedLightContext, url: String) {
        val trimmed = url.trim()
        ctx.dataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(TrainingPreferences.WEBHOOK_URL)
                prefs.remove(TrainingPreferences.WEBHOOK_ENABLED)
                prefs.remove(TrainingPreferences.WEBHOOK_ACTIVE_SINCE)
            } else if (prefs[TrainingPreferences.WEBHOOK_URL] != trimmed) {
                prefs[TrainingPreferences.WEBHOOK_URL] = trimmed
                prefs[TrainingPreferences.WEBHOOK_ACTIVE_SINCE] = System.currentTimeMillis()
            }
            prefs.remove(TrainingPreferences.WEBHOOK_LAST_RESULT)
            prefs.remove(TrainingPreferences.WEBHOOK_LAST_RESULT_AT)
        }
        syncSchedule(ctx)
    }

    /**
     * Switches sending on or off. Switching on resets `activeSince` to now, so sessions completed
     * before then -- including any completed while it was off -- are never sent. A no-op without
     * a URL.
     */
    suspend fun setEnabled(ctx: SealedLightContext, enabled: Boolean) {
        ctx.dataStore.edit { prefs ->
            if (prefs[TrainingPreferences.WEBHOOK_URL].isNullOrBlank()) return@edit
            if (enabled && prefs[TrainingPreferences.WEBHOOK_ENABLED] != true) {
                prefs[TrainingPreferences.WEBHOOK_ACTIVE_SINCE] = System.currentTimeMillis()
            }
            prefs[TrainingPreferences.WEBHOOK_ENABLED] = enabled
        }
        syncSchedule(ctx)
    }

    /** Switches the webhook off and forgets the URL and token. */
    suspend fun remove(ctx: SealedLightContext) {
        withContext(Dispatchers.IO) { tokenStore(ctx).write(null) }
        saveUrl(ctx, "")
    }

    /** Schedules the sweep when the webhook is on and cancels every pending run when off. Safe
     * to call repeatedly: re-enqueuing the sweep keeps its existing schedule. */
    suspend fun syncSchedule(ctx: SealedLightContext) {
        if (config(ctx.dataStore).isActive) {
            LightWork.enqueuePeriodic(ctx, SESSION_WEBHOOK_JOB, SWEEP_INTERVAL, tag = SWEEP_TAG)
            LightWork.enqueue(ctx, SESSION_WEBHOOK_JOB)
        } else {
            LightWork.cancel(ctx, SWEEP_TAG)
            LightWork.cancel(ctx, SESSION_WEBHOOK_JOB)
        }
    }

    /** Asks for a delivery run now, e.g. after "Complete workout". A no-op while the webhook is
     * off. The run itself decides what is due, so calling this too often only costs a wakeup. */
    suspend fun requestSend(ctx: SealedLightContext) {
        if (config(ctx.dataStore).isActive) LightWork.enqueue(ctx, SESSION_WEBHOOK_JOB)
    }

    /** Serialises runs: the one-off and the sweep can overlap, and overlapping runs would post
     * the same session twice and race to record it as sent. */
    private val runLock = Mutex()

    suspend fun deliverDue(ctx: SealedLightContext): LightJobResult = runLock.withLock {
        withContext(Dispatchers.IO) {
            val config = config(ctx.dataStore)
            if (!config.isActive) return@withContext success("Webhook off")

            val repository = ctx.trainingRepository()
            val heartRates = ctx.heartRateRepository()
            val deliveries = ctx.webhookDeliveryRepository()
            // Failures (off the source's network) change nothing; sessions stay pending for a later run.
            heartRates.autoMatchIfDue()
            val due = SessionWebhookTrigger.dueSessions(deliveries.deliveryStates(config.activeSince), config.activeSince)
            if (due.isEmpty()) return@withContext success("Nothing due")

            val prefs = ctx.dataStore.data.first()
            val heartRateSource = PendingSource(
                available = storedHeartRateAvailable(prefs),
                name = prefs[TrainingPreferences.HEART_RATE_SOURCE_NAME],
            )
            val client = SessionWebhookClient(config.url, tokenStore(ctx).read())
            val run = deliverSessions(
                due,
                prepare = { prepare(repository, heartRates, it, config.activeSince, heartRateSource) },
                post = client::post,
                markDelivered = { state, prepared ->
                    deliveries.markDelivered(state.kind, state.sessionId, System.currentTimeMillis(), prepared.lastEditedAt)
                },
                stillActive = { config(ctx.dataStore).isActive },
            )
            val result = run.summary
            // Counts and status codes only: never the URL (it may embed a secret path) or headers.
            Log.i(TAG, "Delivered ${run.delivered} of ${due.size} due session(s); $result")
            ctx.dataStore.edit { prefs ->
                prefs[TrainingPreferences.WEBHOOK_LAST_RESULT] = result
                prefs[TrainingPreferences.WEBHOOK_LAST_RESULT_AT] = System.currentTimeMillis()
            }
            when (run.failure) {
                is DeliveryOutcome.Transient -> LightJobResult.Retry
                // Not retried with backoff: it won't fix itself. The sweep tries again in 15
                // minutes, which is gentle enough while the user fixes the settings.
                is DeliveryOutcome.Rejected -> LightJobResult.Error(reason = result)
                else -> success(result)
            }
        }
    }

    private fun success(message: String) = LightJobResult.Success(outputFilePath = null, message = message)

    /** [available]: stored heart rate can be read, so a session without it is pending. */
    private class PendingSource(val available: Boolean, val name: String?)

    /** Loads the session as it stands now. The payload and the recorded `sentEditedAt` both come
     * from this one read, so an edit landing mid-send leaves the session still due. */
    private suspend fun prepare(
        repository: TrainingRepository,
        heartRates: HeartRateRepository,
        state: DeliveryState,
        activeSince: Long,
        heartRateSource: PendingSource,
    ): PreparedDelivery? {
        val previouslySentAt = state.lastSentAt.takeIf { SessionWebhookTrigger.isUpdate(state, activeSince) }
        return when (state.kind) {
            SessionKind.WEIGHTS -> repository.getSession(state.sessionId)?.let {
                PreparedDelivery(SessionWebhookPayload.encode(SessionWebhookPayload.forWorkout(it, previouslySentAt)), it.updatedAt)
            }
            SessionKind.CARDIO -> repository.getCardioSession(state.sessionId)?.let { session ->
                val heartRate = heartRates.heartRateWithTime(session.id)
                val version = sessionVersion(session.updatedAt, heartRate?.second)
                val heartRateJson = WebhookHeartRateJson.from(
                    heartRate?.first, heartRate?.second, cardioWindow(session),
                    heartRateSource.available, heartRateSource.name,
                )
                val payload = SessionWebhookPayload.forCardio(
                    session, repository.exerciseName(session.exerciseId), heartRateJson, version, previouslySentAt,
                )
                PreparedDelivery(SessionWebhookPayload.encode(payload), version)
            }
        }
    }
}

package com.wsturgiss.training.model

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wsturgiss.training.heartrate.AutoMatchOutcome
import com.wsturgiss.training.heartrate.HeartRateAutoMatch
import com.wsturgiss.training.heartrate.HeartRateStore
import com.wsturgiss.training.heartrate.LastRun
import com.wsturgiss.training.heartrate.SessionWindow
import com.wsturgiss.training.heartrate.SourceFailure
import com.wsturgiss.training.heartrate.cardioWindow
import kotlinx.coroutines.flow.first

/**
 * Cardio sessions' stored heart rate (the `session_heart_rate` table), and what the app has
 * learned about the configured heart-rate source. Kept apart from [TrainingRepository], which
 * owns the sessions themselves.
 */
class HeartRateRepository internal constructor(
    database: TrainingDatabase,
    private val dataStore: DataStore<Preferences>,
    private val now: () -> Long = { System.currentTimeMillis() },
) : HeartRateStore {
    private val heartRateDao = database.sessionHeartRateDao()
    private val cardioSessionDao = database.cardioSessionDao()

    /** The session's heart rate, or null if none has been attached, found missing or declined yet. */
    suspend fun heartRate(sessionId: String): SessionHeartRate? = heartRateDao.get(sessionId)?.toModel()

    /** The session's heart rate and when it last changed (its row's `updated_at`), or null. */
    suspend fun heartRateWithTime(sessionId: String): Pair<SessionHeartRate, Long>? =
        heartRateDao.get(sessionId)?.let { row -> row.toModel()?.let { it to row.updatedAt } }

    /**
     * Attaches heart rate to a cardio session or records that it has none. The session row is
     * left alone: the heart-rate row's `updated_at` is what moves the session's version for the
     * webhook (see [sessionVersion]). A no-op for an id that isn't a cardio session.
     */
    suspend fun setHeartRate(sessionId: String, value: SessionHeartRate) {
        if (cardioSessionDao.getById(sessionId) == null) return
        heartRateDao.upsert(value.toEntity(sessionId, now()))
    }

    suspend fun sessionWindow(sessionId: String): SessionWindow? =
        cardioSessionDao.getById(sessionId)?.let { cardioWindow(it.toWindowSession()) }

    override suspend fun unmatchedWindows(): List<SessionWindow> {
        val decided = heartRateDao.sessionIds().toSet()
        return cardioSessionDao.getAll()
            .filter { it.id !in decided }
            .mapNotNull { cardioWindow(it.toWindowSession()) }
    }

    override suspend fun recordHeartRate(sessionId: String, value: SessionHeartRate) {
        setHeartRate(sessionId, value)
    }

    /**
     * Runs auto-match if a source is set and it last ran long enough ago ([lastRun]), and
     * records what the source said about itself. Failures change nothing; sessions stay pending.
     */
    suspend fun autoMatchIfDue(lastRun: LastRun = LastRun.process): AutoMatchOutcome {
        val config = heartRateConfigFrom(dataStore.data.first())
        val outcome = HeartRateAutoMatch(this).runIfDue(config, lastRun)
        if (outcome is AutoMatchOutcome.Done) recordSourceAnswer(outcome.source, outcome.failure)
        return outcome
    }

    /**
     * Remembers the source's [name] when it answered, and whether `/v1/hr/range` is missing
     * ([SourceFailure.NotSupported]) so the webhook reports stored heart rate as unavailable
     * rather than pending forever. Any other failure says nothing about the source.
     */
    suspend fun recordSourceAnswer(name: String?, failure: SourceFailure?) {
        if (name == null && failure != SourceFailure.NotSupported) return
        dataStore.edit { prefs ->
            if (name != null) {
                prefs[TrainingPreferences.HEART_RATE_SOURCE_NAME] = name
                prefs.remove(TrainingPreferences.HEART_RATE_RANGE_UNSUPPORTED)
            }
            if (failure == SourceFailure.NotSupported) prefs[TrainingPreferences.HEART_RATE_RANGE_UNSUPPORTED] = true
        }
    }
}

/** Only the fields [cardioWindow] reads. */
private fun CardioSessionEntity.toWindowSession(): CardioSession =
    CardioSession(
        id = id,
        exerciseId = exerciseId,
        date = java.time.LocalDate.parse(date),
        durationSeconds = durationSeconds,
        createdAt = createdAt,
    )

private const val HEART_RATE_AUTO = "AUTO"
private const val HEART_RATE_MANUAL = "MANUAL"
private const val HEART_RATE_DECLINED = "DECLINED"
private const val HEART_RATE_NO_DATA = "NO_DATA"

private fun SessionHeartRateEntity.toModel(): SessionHeartRate? = when (status) {
    HEART_RATE_DECLINED -> SessionHeartRate.Declined
    HEART_RATE_NO_DATA -> if (source == null || startUnix == null || endUnix == null) {
        null
    } else {
        SessionHeartRate.NoData(source, startUnix, endUnix)
    }
    HEART_RATE_AUTO, HEART_RATE_MANUAL -> {
        if (source == null || startUnix == null || endUnix == null || avgBpm == null || maxBpm == null) {
            null
        } else {
            SessionHeartRate.Attached(
                HeartRateSummary(source, sourceId, startUnix, endUnix, avgBpm, maxBpm, decodeZoneSeconds(zoneSeconds), peak5sBpm),
                auto = status == HEART_RATE_AUTO,
            )
        }
    }
    else -> null
}

private fun SessionHeartRate.toEntity(sessionId: String, updatedAt: Long): SessionHeartRateEntity = when (this) {
    SessionHeartRate.Declined -> SessionHeartRateEntity(
        sessionId, HEART_RATE_DECLINED, null, null, null, null, null, null, null, updatedAt,
    )
    is SessionHeartRate.NoData -> SessionHeartRateEntity(
        sessionId, HEART_RATE_NO_DATA, source, null, startUnix, endUnix, null, null, null, updatedAt,
    )
    is SessionHeartRate.Attached -> SessionHeartRateEntity(
        sessionId = sessionId,
        status = if (auto) HEART_RATE_AUTO else HEART_RATE_MANUAL,
        source = summary.source,
        sourceId = summary.sourceId,
        startUnix = summary.startUnix,
        endUnix = summary.endUnix,
        avgBpm = summary.avgBpm,
        maxBpm = summary.maxBpm,
        zoneSeconds = encodeZoneSeconds(summary.zoneSeconds),
        updatedAt = updatedAt,
        peak5sBpm = summary.peak5sBpm,
    )
}

package com.wsturgiss.training

import com.wsturgiss.training.model.WorkoutSession
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun newDraftWorkoutSession(
    id: String = UUID.randomUUID().toString(),
    date: LocalDate = LocalDate.now(),
    createdAt: Long = System.currentTimeMillis(),
): WorkoutSession = WorkoutSession(
    id = id,
    name = "Workout $date",
    date = date,
    exercises = emptyList(),
    createdAt = createdAt,
    updatedAt = createdAt,
)

/** Uncompleted sessions with no exercises stay in memory and aren't persisted to Room or backups. */
internal fun shouldPersistSession(session: WorkoutSession): Boolean =
    session.exercises.isNotEmpty() || session.isCompleted

internal interface SessionPersistenceSink {
    suspend fun insertSession(session: WorkoutSession)
    suspend fun updateSession(session: WorkoutSession)
    suspend fun completeSession(id: String)
    suspend fun deleteSession(id: String)
}

internal class SessionPersistenceCoordinator(
    initiallyPersisted: Boolean,
    private val sink: SessionPersistenceSink,
) {
    private data class PendingWrite(
        val revision: Long,
        val session: WorkoutSession,
    )

    private val stateLock = Any()
    private val writeLock = Mutex()
    private var nextRevision = 0L
    private var latestPending: PendingWrite? = null
    private var persistedRevision = 0L
    private var persisted = initiallyPersisted
    private var deleted = false

    val isPersisted: Boolean
        get() = persisted

    fun recordMutation(session: WorkoutSession) {
        synchronized(stateLock) {
            nextRevision += 1L
            latestPending = PendingWrite(revision = nextRevision, session = session)
        }
    }

    suspend fun flushPending() {
        writeLock.withLock {
            flushPendingLocked()
        }
    }

    suspend fun complete(sessionId: String) {
        writeLock.withLock {
            if (deleted) return@withLock
            flushPendingLocked()
            if (persisted) {
                sink.completeSession(sessionId)
            }
        }
    }

    suspend fun delete(sessionId: String) {
        writeLock.withLock {
            if (deleted) return@withLock
            deleted = true
            if (persisted) {
                sink.deleteSession(sessionId)
                persisted = false
            }
        }
    }

    private suspend fun flushPendingLocked() {
        while (!deleted) {
            val pending = synchronized(stateLock) { latestPending } ?: return
            if (pending.revision <= persistedRevision) return

            if (shouldPersistSession(pending.session)) {
                if (!persisted) {
                    sink.insertSession(pending.session)
                    persisted = true
                } else {
                    sink.updateSession(pending.session)
                }
            } else if (persisted) {
                sink.deleteSession(pending.session.id)
                persisted = false
            }
            persistedRevision = pending.revision
        }
    }
}

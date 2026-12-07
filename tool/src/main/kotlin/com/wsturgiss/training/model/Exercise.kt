package com.wsturgiss.training.model

/** [trackedFields] only apply to exercises in the Cardio muscle group. */
data class Exercise(
    val id: String,
    val name: String,
    val primaryMuscleGroupId: String,
    val secondaryMuscleGroupIds: List<String> = emptyList(),
    val trackedFields: Set<TrackedField> = emptySet(),
)

enum class TrackedField(val displayName: String) {
    DISTANCE("Distance"),
    PACE("Pace"),
}

/** Keeps [TrackedField.entries] order and ensures [TrackedField.PACE] includes [TrackedField.DISTANCE]. */
internal fun Set<TrackedField>.normalizeTrackedFields(): Set<TrackedField> {
    val normalized = if (TrackedField.PACE in this) this + TrackedField.DISTANCE else this
    return TrackedField.entries.filterTo(linkedSetOf()) { it in normalized }
}

/** Enabling Pace also enables Distance; disabling Distance also disables Pace. */
internal fun Set<TrackedField>.toggleTrackedField(field: TrackedField): Set<TrackedField> {
    val updated = when (field) {
        TrackedField.PACE -> if (field in this) this - field else this + TrackedField.DISTANCE + TrackedField.PACE
        TrackedField.DISTANCE -> if (field in this) this - TrackedField.DISTANCE - TrackedField.PACE else this + field
    }
    return updated.normalizeTrackedFields()
}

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

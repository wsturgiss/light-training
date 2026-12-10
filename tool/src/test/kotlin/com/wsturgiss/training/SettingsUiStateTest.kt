package com.wsturgiss.training

import com.wsturgiss.training.model.CARDIO_MUSCLE_GROUP_ID
import com.wsturgiss.training.model.Exercise
import com.wsturgiss.training.model.MuscleGroup
import com.wsturgiss.training.model.TrackedField
import com.wsturgiss.training.model.isCardio
import com.wsturgiss.training.model.isCardioExercise
import com.wsturgiss.training.model.normalizeTrackedFields
import com.wsturgiss.training.model.toggleTrackedField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsUiStateTest {

    private fun benchPressDetailState() = SettingsUiState(
        mode = SettingsMode.ExerciseDetail,
        draftExerciseId = "ex-bench",
        draftExerciseName = "Bench Press",
        draftPrimaryMuscleGroupId = "mg-chest",
        draftSecondaryMuscleGroupIds = setOf("mg-triceps", "mg-shoulders"),
    )

    @Test
    fun `cancelling primary muscle group edit preserves draft primary and secondary groups`() {
        val opened = benchPressDetailState().beginEditExerciseDetailPrimaryGroup()
        assertEquals(SettingsMode.ExerciseDetailEditPrimaryGroup, opened.mode)
        assertEquals("mg-chest", opened.pendingPrimaryMuscleGroupId)

        val selected = opened.selectPendingExerciseDetailPrimaryGroup("mg-back")
        assertEquals("mg-back", selected.pendingPrimaryMuscleGroupId)
        assertEquals("mg-chest", selected.draftPrimaryMuscleGroupId)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), selected.draftSecondaryMuscleGroupIds)

        val cancelled = selected.cancelEditExerciseDetailPrimaryGroup()
        assertEquals(SettingsMode.ExerciseDetail, cancelled.mode)
        assertNull(cancelled.pendingPrimaryMuscleGroupId)
        assertEquals("mg-chest", cancelled.draftPrimaryMuscleGroupId)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), cancelled.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `tapping a secondary group as primary and cancelling does not remove it from secondaries`() {
        val cancelled = benchPressDetailState()
            .beginEditExerciseDetailPrimaryGroup()
            .selectPendingExerciseDetailPrimaryGroup("mg-triceps")
            .cancelEditExerciseDetailPrimaryGroup()

        assertEquals(SettingsMode.ExerciseDetail, cancelled.mode)
        assertEquals("mg-chest", cancelled.draftPrimaryMuscleGroupId)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), cancelled.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `tapping a secondary group then reverting before confirming preserves secondaries`() {
        val confirmed = benchPressDetailState()
            .beginEditExerciseDetailPrimaryGroup()
            .selectPendingExerciseDetailPrimaryGroup("mg-triceps")
            .selectPendingExerciseDetailPrimaryGroup("mg-chest")
            .confirmEditExerciseDetailPrimaryGroup()

        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingPrimaryMuscleGroupId)
        assertEquals("mg-chest", confirmed.draftPrimaryMuscleGroupId)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), confirmed.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `confirming primary muscle group commits selection and removes it from secondaries`() {
        val confirmed = benchPressDetailState()
            .beginEditExerciseDetailPrimaryGroup()
            .selectPendingExerciseDetailPrimaryGroup("mg-triceps")
            .confirmEditExerciseDetailPrimaryGroup()

        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingPrimaryMuscleGroupId)
        assertEquals("mg-triceps", confirmed.draftPrimaryMuscleGroupId)
        assertEquals(setOf("mg-shoulders"), confirmed.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `confirming with no pending primary group shows error modal and stays in picker`() {
        val state = SettingsUiState(
            mode = SettingsMode.ExerciseDetailEditPrimaryGroup,
            draftExerciseId = "ex-bench",
            draftExerciseName = "Bench Press",
            draftPrimaryMuscleGroupId = null,
            pendingPrimaryMuscleGroupId = null,
        )

        val result = state.confirmEditExerciseDetailPrimaryGroup()
        assertEquals(SettingsMode.ExerciseDetailEditPrimaryGroup, result.mode)
        assertEquals("Please choose a primary muscle group.", result.errorModal)
    }

    @Test
    fun `cancelling secondary muscle groups edit preserves draft secondary groups`() {
        val opened = benchPressDetailState().beginEditExerciseDetailSecondaryGroups()
        assertEquals(SettingsMode.ExerciseDetailEditSecondaryGroups, opened.mode)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), opened.pendingSecondaryMuscleGroupIds)

        val toggled = opened
            .togglePendingExerciseDetailSecondaryGroup("mg-back")
            .togglePendingExerciseDetailSecondaryGroup("mg-triceps")
        assertEquals(setOf("mg-shoulders", "mg-back"), toggled.pendingSecondaryMuscleGroupIds)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), toggled.draftSecondaryMuscleGroupIds)

        val cancelled = toggled.cancelEditExerciseDetailSecondaryGroups()
        assertEquals(SettingsMode.ExerciseDetail, cancelled.mode)
        assertNull(cancelled.pendingSecondaryMuscleGroupIds)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), cancelled.draftSecondaryMuscleGroupIds)

        val reopened = cancelled.beginEditExerciseDetailSecondaryGroups()
        assertEquals(setOf("mg-triceps", "mg-shoulders"), reopened.pendingSecondaryMuscleGroupIds)
    }

    @Test
    fun `confirming secondary muscle groups commits staged additions and removals`() {
        val confirmed = benchPressDetailState()
            .beginEditExerciseDetailSecondaryGroups()
            .togglePendingExerciseDetailSecondaryGroup("mg-back")
            .togglePendingExerciseDetailSecondaryGroup("mg-triceps")
            .confirmEditExerciseDetailSecondaryGroups()

        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingSecondaryMuscleGroupIds)
        assertEquals(setOf("mg-shoulders", "mg-back"), confirmed.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `confirming empty secondary muscle groups clears draft while cancelling preserves it`() {
        val clearedPending = benchPressDetailState()
            .beginEditExerciseDetailSecondaryGroups()
            .togglePendingExerciseDetailSecondaryGroup("mg-triceps")
            .togglePendingExerciseDetailSecondaryGroup("mg-shoulders")
        assertEquals(emptySet(), clearedPending.pendingSecondaryMuscleGroupIds)
        assertEquals(setOf("mg-triceps", "mg-shoulders"), clearedPending.draftSecondaryMuscleGroupIds)

        val cancelled = clearedPending.cancelEditExerciseDetailSecondaryGroups()
        assertEquals(setOf("mg-triceps", "mg-shoulders"), cancelled.draftSecondaryMuscleGroupIds)

        val confirmed = clearedPending.confirmEditExerciseDetailSecondaryGroups()
        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingSecondaryMuscleGroupIds)
        assertEquals(emptySet(), confirmed.draftSecondaryMuscleGroupIds)
    }

    @Test
    fun `toggling primary muscle group as secondary is ignored`() {
        val toggled = benchPressDetailState()
            .beginEditExerciseDetailSecondaryGroups()
            .togglePendingExerciseDetailSecondaryGroup("mg-chest")

        assertEquals(setOf("mg-triceps", "mg-shoulders"), toggled.pendingSecondaryMuscleGroupIds)
    }

    @Test
    fun `cancelling tracked fields edit discards staged changes including pace-distance cascade`() {
        val initial = SettingsUiState(
            mode = SettingsMode.ExerciseDetail,
            draftExerciseId = "running",
            draftExerciseName = "Running",
            draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            draftTrackedFields = setOf(TrackedField.DISTANCE),
        )

        val toggledOn = initial
            .beginEditExerciseDetailTrackedFields()
            .togglePendingExerciseDetailTrackedField(TrackedField.PACE)
        assertEquals(SettingsMode.ExerciseDetailEditTrackedFields, toggledOn.mode)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), toggledOn.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE), toggledOn.draftTrackedFields)

        val cancelledOn = toggledOn.cancelEditExerciseDetailTrackedFields()
        assertEquals(SettingsMode.ExerciseDetail, cancelledOn.mode)
        assertNull(cancelledOn.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE), cancelledOn.draftTrackedFields)

        val withBoth = initial.copy(draftTrackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE))
        val toggledOff = withBoth
            .beginEditExerciseDetailTrackedFields()
            .togglePendingExerciseDetailTrackedField(TrackedField.DISTANCE)
        assertEquals(emptySet(), toggledOff.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), toggledOff.draftTrackedFields)

        val cancelledOff = toggledOff.cancelEditExerciseDetailTrackedFields()
        assertEquals(SettingsMode.ExerciseDetail, cancelledOff.mode)
        assertNull(cancelledOff.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), cancelledOff.draftTrackedFields)

        val reopened = cancelledOff.beginEditExerciseDetailTrackedFields()
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), reopened.pendingTrackedFields)
    }

    @Test
    fun `enabling pace automatically enables distance in canonical order and commits on confirm`() {
        val state = SettingsUiState(
            mode = SettingsMode.ExerciseDetail,
            draftExerciseId = "rowing",
            draftExerciseName = "Rowing",
            draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            draftTrackedFields = emptySet(),
        )

        val pending = state
            .beginEditExerciseDetailTrackedFields()
            .togglePendingExerciseDetailTrackedField(TrackedField.PACE)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), pending.pendingTrackedFields)
        assertEquals(listOf(TrackedField.DISTANCE, TrackedField.PACE), pending.pendingTrackedFields?.toList())
        assertEquals(emptySet(), pending.draftTrackedFields)

        val confirmed = pending.confirmEditExerciseDetailTrackedFields()
        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), confirmed.draftTrackedFields)
        assertEquals(listOf(TrackedField.DISTANCE, TrackedField.PACE), confirmed.draftTrackedFields.toList())
    }

    @Test
    fun `disabling distance automatically disables pace and commits on confirm`() {
        val state = SettingsUiState(
            mode = SettingsMode.ExerciseDetail,
            draftExerciseId = "running",
            draftExerciseName = "Running",
            draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            draftTrackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
        )

        val pending = state
            .beginEditExerciseDetailTrackedFields()
            .togglePendingExerciseDetailTrackedField(TrackedField.DISTANCE)
        assertEquals(emptySet(), pending.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), pending.draftTrackedFields)

        val confirmed = pending.confirmEditExerciseDetailTrackedFields()
        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingTrackedFields)
        assertEquals(emptySet(), confirmed.draftTrackedFields)
    }

    @Test
    fun `disabling pace keeps distance enabled and commits on confirm`() {
        val state = SettingsUiState(
            mode = SettingsMode.ExerciseDetail,
            draftExerciseId = "running",
            draftExerciseName = "Running",
            draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            draftTrackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
        )

        val pending = state
            .beginEditExerciseDetailTrackedFields()
            .togglePendingExerciseDetailTrackedField(TrackedField.PACE)
        assertEquals(setOf(TrackedField.DISTANCE), pending.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), pending.draftTrackedFields)

        val confirmed = pending.confirmEditExerciseDetailTrackedFields()
        assertEquals(SettingsMode.ExerciseDetail, confirmed.mode)
        assertNull(confirmed.pendingTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE), confirmed.draftTrackedFields)
    }

    @Test
    fun `toggling distance on enables only distance`() {
        val updated = emptySet<TrackedField>().toggleTrackedField(TrackedField.DISTANCE)
        assertEquals(setOf(TrackedField.DISTANCE), updated)
    }

    @Test
    fun `normalizeTrackedFields repairs stored pace-only set by adding distance`() {
        val normalized = setOf(TrackedField.PACE).normalizeTrackedFields()
        assertEquals(listOf(TrackedField.DISTANCE, TrackedField.PACE), normalized.toList())
    }

    @Test
    fun `renamed built-in Cardio group is still recognized as Cardio`() {
        val renamedCardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Endurance")
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val running = Exercise(id = "running", name = "Running", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID)
        val bench = Exercise(id = "bench", name = "Bench Press", primaryMuscleGroupId = "chest")

        assertTrue(renamedCardio.isCardio())
        assertFalse(chest.isCardio())
        assertTrue(isCardioExercise(running, listOf(renamedCardio, chest)))
        assertFalse(isCardioExercise(bench, listOf(renamedCardio, chest)))
    }

    @Test
    fun `cardio exercise identified by stable id even before muscle groups load`() {
        val running = Exercise(id = "running", name = "Running", primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID)
        assertTrue(isCardioExercise(running, emptyList()))
    }

    @Test
    fun `custom group named Cardio case-insensitively is recognized as Cardio`() {
        val customCardio = MuscleGroup(id = "custom-uuid", name = "cardio")
        val erg = Exercise(id = "erg", name = "SkiErg", primaryMuscleGroupId = "custom-uuid")
        assertTrue(customCardio.isCardio())
        assertTrue(isCardioExercise(erg, listOf(customCardio)))
    }

    @Test
    fun `validateRemoveMuscleGroup protects built-in Cardio even when renamed and unused`() {
        val renamedCardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Endurance")
        val state = SettingsUiState(
            muscleGroups = listOf(renamedCardio),
            exercises = emptyList(),
        )

        assertEquals(CARDIO_GROUP_PROTECTED_MESSAGE, state.validateRemoveMuscleGroup(renamedCardio))
    }

    @Test
    fun `validateRemoveMuscleGroup blocks group used as primary and allows unused or secondary-only groups`() {
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val triceps = MuscleGroup(id = "triceps", name = "Triceps")
        val calves = MuscleGroup(id = "calves", name = "Calves")
        val bench = Exercise(
            id = "bench",
            name = "Bench Press",
            primaryMuscleGroupId = "chest",
            secondaryMuscleGroupIds = listOf("triceps"),
        )
        val state = SettingsUiState(
            muscleGroups = listOf(chest, triceps, calves),
            exercises = listOf(bench),
        )

        assertEquals(MUSCLE_GROUP_PRIMARY_IN_USE_MESSAGE, state.validateRemoveMuscleGroup(chest))
        assertNull(state.validateRemoveMuscleGroup(triceps))
        assertNull(state.validateRemoveMuscleGroup(calves))
    }

    @Test
    fun `in-use exercise message covers cardio sessions and exercises without sets`() {
        assertFalse(EXERCISE_IN_USE_MESSAGE.contains("sets", ignoreCase = true))
        assertTrue(EXERCISE_IN_USE_MESSAGE.contains("sessions", ignoreCase = true))
    }

    @Test
    fun `new exercise is cardio only when its primary group is the Cardio group`() {
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val cardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Conditioning")
        val groups = listOf(chest, cardio)

        assertFalse(SettingsUiState(muscleGroups = groups).isDraftExerciseCardio())
        assertFalse(
            SettingsUiState(muscleGroups = groups, draftPrimaryMuscleGroupId = "chest").isDraftExerciseCardio(),
        )
        assertTrue(
            SettingsUiState(
                muscleGroups = groups,
                draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            ).isDraftExerciseCardio(),
        )
    }

    @Test
    fun `starting a new exercise clears draftTrackedFields and pendingTrackedFields from previously edited exercise`() {
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val cardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Cardio")
        val running = Exercise(
            id = "running",
            name = "Running",
            primaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            secondaryMuscleGroupIds = listOf("chest"),
            trackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
        )
        val edited = SettingsUiState(
            muscleGroups = listOf(chest, cardio),
            exercises = listOf(running),
        )
            .beginEditExercise(running)
            .beginEditExerciseDetailTrackedFields()

        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), edited.draftTrackedFields)
        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), edited.pendingTrackedFields)

        val freshDraft = edited.beginAddExercise()
        assertNull(freshDraft.draftExerciseId)
        assertEquals("", freshDraft.draftExerciseName)
        assertNull(freshDraft.draftPrimaryMuscleGroupId)
        assertNull(freshDraft.pendingPrimaryMuscleGroupId)
        assertEquals(emptySet(), freshDraft.draftSecondaryMuscleGroupIds)
        assertNull(freshDraft.pendingSecondaryMuscleGroupIds)
        assertEquals(emptySet(), freshDraft.draftTrackedFields)
        assertNull(freshDraft.pendingTrackedFields)
        assertEquals(listOf(chest, cardio), freshDraft.muscleGroups)
        assertEquals(listOf(running), freshDraft.exercises)
    }

    @Test
    fun `starting a new exercise clears draftTrackedFields left over from an abandoned new-exercise draft`() {
        val cardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Cardio")
        val abandoned = SettingsUiState(muscleGroups = listOf(cardio))
            .beginAddExercise()
            .selectAddExercisePrimaryGroup(CARDIO_MUSCLE_GROUP_ID)
            .toggleAddExerciseTrackedField(TrackedField.PACE)

        assertEquals(setOf(TrackedField.DISTANCE, TrackedField.PACE), abandoned.draftTrackedFields)

        val restarted = abandoned.beginAddExercise()
        assertEquals(emptySet(), restarted.draftTrackedFields)
        assertNull(restarted.draftPrimaryMuscleGroupId)
    }

    @Test
    fun `switching new-exercise primary group away from Cardio clears draftTrackedFields and resolves empty`() {
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val cardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Cardio")
        val cardioDraft = SettingsUiState(muscleGroups = listOf(chest, cardio))
            .beginAddExercise()
            .selectAddExercisePrimaryGroup(CARDIO_MUSCLE_GROUP_ID)
            .toggleAddExerciseTrackedField(TrackedField.PACE)

        assertEquals(listOf(TrackedField.DISTANCE, TrackedField.PACE), cardioDraft.resolvedDraftTrackedFields().toList())

        val switchedToStrength = cardioDraft.selectAddExercisePrimaryGroup("chest")
        assertEquals("chest", switchedToStrength.draftPrimaryMuscleGroupId)
        assertEquals(emptySet(), switchedToStrength.draftTrackedFields)
        assertEquals(emptySet(), switchedToStrength.resolvedDraftTrackedFields())
    }

    @Test
    fun `resolvedDraftTrackedFields ignores tracked fields on non-cardio drafts and normalizes cardio drafts`() {
        val chest = MuscleGroup(id = "chest", name = "Chest")
        val cardio = MuscleGroup(id = CARDIO_MUSCLE_GROUP_ID, name = "Cardio")
        val groups = listOf(chest, cardio)

        val nonCardioWithStale = SettingsUiState(
            muscleGroups = groups,
            draftPrimaryMuscleGroupId = "chest",
            draftTrackedFields = setOf(TrackedField.DISTANCE, TrackedField.PACE),
        )
        assertEquals(emptySet(), nonCardioWithStale.resolvedDraftTrackedFields())

        val cardioPaceOnly = SettingsUiState(
            muscleGroups = groups,
            draftPrimaryMuscleGroupId = CARDIO_MUSCLE_GROUP_ID,
            draftTrackedFields = setOf(TrackedField.PACE),
        )
        assertEquals(listOf(TrackedField.DISTANCE, TrackedField.PACE), cardioPaceOnly.resolvedDraftTrackedFields().toList())
    }
}

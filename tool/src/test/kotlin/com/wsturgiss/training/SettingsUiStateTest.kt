package com.wsturgiss.training

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}

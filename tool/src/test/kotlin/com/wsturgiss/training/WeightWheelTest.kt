package com.wsturgiss.training

import com.wsturgiss.training.model.WeightSet
import com.wsturgiss.training.model.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WeightWheelTest {

    @Test
    fun `unset initial weight defaults to first numeric step instead of BW in kg and lb`() {
        val kgOptions = WeightWheelOptions.forInitialWeight(initialWeightKg = null, unit = WeightUnit.KG)
        assertEquals(DEFAULT_WEIGHT_INDEX, kgOptions.initialIndex)
        assertEquals("2.5", kgOptions.formatAt(kgOptions.initialIndex))
        assertEquals(2.5, kgOptions.valueAt(kgOptions.initialIndex))
        assertEquals(
            2.5,
            kgOptions.resolveWeightKg(
                selectedIndex = kgOptions.initialIndex,
                initialWeightKg = null,
                unit = WeightUnit.KG,
            ),
        )

        val lbOptions = WeightWheelOptions.forInitialWeight(initialWeightKg = null, unit = WeightUnit.LB)
        assertEquals(DEFAULT_WEIGHT_INDEX, lbOptions.initialIndex)
        assertEquals("2.5", lbOptions.formatAt(lbOptions.initialIndex))
        val savedLbInKg = lbOptions.resolveWeightKg(
            selectedIndex = lbOptions.initialIndex,
            initialWeightKg = null,
            unit = WeightUnit.LB,
        )
        assertEquals("2.5", formatWeight(WeightUnit.LB.fromKg(requireNotNull(savedLbInKg))))

        // InitialWeight.Unset matches the unset null default.
        assertEquals(
            DEFAULT_WEIGHT_INDEX,
            WeightWheelOptions.forInitialWeight(InitialWeight.Unset, WeightUnit.KG).initialIndex,
        )
        assertEquals(
            DEFAULT_WEIGHT_INDEX,
            WeightWheelOptions.forInitialWeight(InitialWeight.Unset, WeightUnit.LB).initialIndex,
        )
    }

    @Test
    fun `explicit bodyweight defaults to index 0 BW in kg and lb`() {
        val kgOptions = WeightWheelOptions.forInitialWeight(
            initialWeightKg = null,
            unit = WeightUnit.KG,
            defaultToBodyweight = true,
        )
        assertEquals(BODYWEIGHT_INDEX, kgOptions.initialIndex)
        assertEquals("BW", kgOptions.formatAt(kgOptions.initialIndex))
        assertNull(kgOptions.valueAt(kgOptions.initialIndex))
        assertNull(
            kgOptions.resolveWeightKg(
                selectedIndex = kgOptions.initialIndex,
                initialWeightKg = null,
                unit = WeightUnit.KG,
            ),
        )

        val lbOptions = WeightWheelOptions.forInitialWeight(InitialWeight.Bodyweight, WeightUnit.LB)
        assertEquals(BODYWEIGHT_INDEX, lbOptions.initialIndex)
        assertEquals("BW", lbOptions.formatAt(lbOptions.initialIndex))
        assertNull(
            lbOptions.resolveWeightKg(
                selectedIndex = lbOptions.initialIndex,
                initialWeightKg = null,
                unit = WeightUnit.LB,
            ),
        )
    }

    @Test
    fun `wheel index 0 is labeled BW and resolves to null bodyweight`() {
        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = null, unit = WeightUnit.KG)

        assertEquals("BW", options.formatAt(BODYWEIGHT_INDEX))
        assertNull(options.valueAt(BODYWEIGHT_INDEX))
        assertNull(options.resolveWeightKg(selectedIndex = BODYWEIGHT_INDEX, initialWeightKg = null, unit = WeightUnit.KG))

        // Spinning away to 5 kg and back to index 0 still resolves to null bodyweight, never 0 kg.
        val fiveIndex = options.values.indexOf(5.0)
        assertEquals("5", options.formatAt(fiveIndex))
        assertEquals(5.0, options.resolveWeightKg(selectedIndex = fiveIndex, initialWeightKg = null, unit = WeightUnit.KG))
        assertNull(options.resolveWeightKg(selectedIndex = BODYWEIGHT_INDEX, initialWeightKg = null, unit = WeightUnit.KG))
    }

    @Test
    fun `initial weight fromSet distinguishes unset, explicit bodyweight, and weighted sets`() {
        assertEquals(InitialWeight.Unset, InitialWeight.fromSet(null))
        assertEquals(InitialWeight.Bodyweight, InitialWeight.fromSet(WeightSet(reps = 10, weightKg = null)))
        assertEquals(InitialWeight.Bodyweight, InitialWeight.fromSet(WeightSet(reps = 10, weightKg = 0.0)))
        assertEquals(InitialWeight.Bodyweight, InitialWeight.fromSet(WeightSet(reps = 10, weightKg = -2.5)))
        assertEquals(InitialWeight.Kilograms(60.0), InitialWeight.fromSet(WeightSet(reps = 8, weightKg = 60.0)))

        val weightedKg = WeightWheelOptions.forInitialWeight(InitialWeight.Kilograms(60.0), WeightUnit.KG)
        assertEquals("60", weightedKg.formatAt(weightedKg.initialIndex))

        val weightedLb = WeightWheelOptions.forInitialWeight(InitialWeight.Kilograms(15.0), WeightUnit.LB)
        assertEquals("33.1", weightedLb.formatAt(weightedLb.initialIndex))
    }

    @Test
    fun `legacy zero or negative weight normalizes to bodyweight`() {
        assertNull(normalizeWeightKg(null))
        assertNull(normalizeWeightKg(0.0))
        assertNull(normalizeWeightKg(-2.5))
        assertEquals(2.5, normalizeWeightKg(2.5))

        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = 0.0, unit = WeightUnit.KG)
        assertEquals(0, options.initialIndex)
        assertEquals("BW", options.formatAt(0))
        assertNull(options.resolveWeightKg(selectedIndex = 0, initialWeightKg = 0.0, unit = WeightUnit.KG))
    }

    @Test
    fun `wheel supports 2_5 increments in kg and lb`() {
        val kgOptions = WeightWheelOptions.forInitialWeight(initialWeightKg = null, unit = WeightUnit.KG)
        assertEquals("BW", kgOptions.formatAt(0))
        assertEquals("2.5", kgOptions.formatAt(1))
        assertEquals("5", kgOptions.formatAt(2))
        assertEquals("7.5", kgOptions.formatAt(3))
        assertEquals("10", kgOptions.formatAt(4))
        assertEquals("12.5", kgOptions.formatAt(5))
        assertEquals("1000", kgOptions.formatAt(kgOptions.values.lastIndex))

        val lbOptions = WeightWheelOptions.forInitialWeight(initialWeightKg = null, unit = WeightUnit.LB)
        val twelvePointFiveIndex = lbOptions.values.indexOf(12.5)
        val savedKg = lbOptions.resolveWeightKg(
            selectedIndex = twelvePointFiveIndex,
            initialWeightKg = null,
            unit = WeightUnit.LB,
        )
        assertEquals("12.5", formatWeight(WeightUnit.LB.fromKg(requireNotNull(savedKg))))
    }

    @Test
    fun `editing a weighted set can return to bodyweight`() {
        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = 60.0, unit = WeightUnit.KG)
        assertEquals("60", options.formatAt(options.initialIndex))

        assertNull(options.resolveWeightKg(selectedIndex = 0, initialWeightKg = 60.0, unit = WeightUnit.KG))
    }

    @Test
    fun `editing a converted lb set displays its exact rounded weight without snapping`() {
        // 15 kg converts to 33.069... lb -> 33.1 lb, which sits between 32.5 and 35.
        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = 15.0, unit = WeightUnit.LB)

        assertEquals("33.1", options.formatAt(options.initialIndex))
        assertEquals("32.5", options.formatAt(options.initialIndex - 1))
        assertEquals("35", options.formatAt(options.initialIndex + 1))

        // Confirming without changing weight preserves the original 15.0 kg without rounding drift.
        assertEquals(
            15.0,
            options.resolveWeightKg(
                selectedIndex = options.initialIndex,
                initialWeightKg = 15.0,
                unit = WeightUnit.LB,
            ),
        )

        // Turning the wheel to 35 lb saves the new weight.
        val nextWeightKg = options.resolveWeightKg(
            selectedIndex = options.initialIndex + 1,
            initialWeightKg = 15.0,
            unit = WeightUnit.LB,
        )
        assertEquals(WeightUnit.LB.toKg(35.0), nextWeightKg)
    }

    @Test
    fun `editing 5 kg in lb opens on 11 between 10 and 12_5`() {
        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = 5.0, unit = WeightUnit.LB)

        assertEquals("11", options.formatAt(options.initialIndex))
        assertEquals("10", options.formatAt(options.initialIndex - 1))
        assertEquals("12.5", options.formatAt(options.initialIndex + 1))
    }

    @Test
    fun `converted weight above 1000 appends at the end of the wheel`() {
        val options = WeightWheelOptions.forInitialWeight(initialWeightKg = 500.0, unit = WeightUnit.LB)

        assertEquals(options.values.lastIndex, options.initialIndex)
        assertEquals("1102.3", options.formatAt(options.initialIndex))
        assertEquals("1000", options.formatAt(options.initialIndex - 1))
    }

    @Test
    fun `formatWeight rounds to one decimal before stripping trailing zero`() {
        assertEquals("0", formatWeight(0.0))
        assertEquals("5", formatWeight(5.0))
        assertEquals("2.5", formatWeight(2.5))
        assertEquals("12.5", formatWeight(12.5))
        // 5 kg = 11.023113... lb -> rounds to 11.0 -> strips ".0" to "11".
        assertEquals("11", formatWeight(WeightUnit.LB.fromKg(5.0)))
        assertEquals("33.1", formatWeight(WeightUnit.LB.fromKg(15.0)))
        assertEquals("10", formatWeight(9.96))
        assertEquals("10", formatWeight(10.04))
    }

    @Test
    fun `setRowLabel formats bodyweight, legacy zero, and converted weights cleanly`() {
        assertEquals(
            "Set 1: 10 reps @ bodyweight",
            setRowLabel(1, WeightSet(reps = 10, weightKg = null), WeightUnit.KG),
        )
        assertEquals(
            "Set 2: 10 reps @ bodyweight",
            setRowLabel(2, WeightSet(reps = 10, weightKg = 0.0), WeightUnit.KG),
        )
        assertEquals(
            "Set 3: 10 reps @ 11 lb",
            setRowLabel(3, WeightSet(reps = 10, weightKg = 5.0), WeightUnit.LB),
        )
        assertEquals(
            "Set 4: 8 reps @ 33.1 lb",
            setRowLabel(4, WeightSet(reps = 8, weightKg = 15.0), WeightUnit.LB),
        )
        assertEquals(
            "Set 5: 5 reps @ 2.5 kg",
            setRowLabel(5, WeightSet(reps = 5, weightKg = 2.5), WeightUnit.KG),
        )
    }
}

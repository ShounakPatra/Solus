package com.shounak.localmeshai.advisor

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelFitLevelTest {

    private fun device(totalGiB: Double) = DeviceProfile(
        totalRamGiB = totalGiB,
        availableRamGiB = totalGiB / 2.0,
        cpuCores = 8,
        bigCores = 2,
        socName = "Test SoC",
        hasVulkan = false,
        freeStorageGiB = 20.0,
        batteryTempC = null,
        bandwidthGBs = 8.0,
        bandwidthMeasured = false
    )

    @Test
    fun smallModelOnRoomyPhoneIsIdeal() {
        // 16 GiB phone: budget 12.8 GiB. 1 GiB needed, 8 GB/s bandwidth gives about 9 tok/s.
        assertEquals(FitLevel.Ideal, ModelFitScorer.fitLevelFor(1.0, device(16.0)))
    }

    @Test
    fun requirementAboveBudgetDoesNotFit() {
        assertEquals(FitLevel.DoesNotFit, ModelFitScorer.fitLevelFor(20.0, device(16.0)))
    }

    @Test
    fun zeroBudgetDoesNotFit() {
        assertEquals(FitLevel.DoesNotFit, ModelFitScorer.fitLevelFor(0.5, device(0.0)))
    }

    @Test
    fun requirementNearBudgetIsTight() {
        // Budget 12.8 GiB; 12.5 GiB is about 98% of budget, above the 85% Works ceiling.
        assertEquals(FitLevel.Tight, ModelFitScorer.fitLevelFor(12.5, device(16.0)))
    }
}

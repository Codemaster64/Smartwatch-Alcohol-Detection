package com.soberflow.shared

import com.soberflow.shared.calc.BacCalculator
import com.soberflow.shared.model.*
import org.junit.Assert.*
import org.junit.Test

class BacCalculatorTest {

    private val profile = UserProfile(weightKg = 65.0, rFactor = 0.68, betaPromillePerHr = 0.15)
    private val t0 = 1_700_000_000_000L

    @Test
    fun singleBeerPeaksAndDecaysCorrectly() {
        val beer = DrinkTap("1", t0, "Beer", 500, 4.7, stomach = StomachState.LIGHT)
        val snapAt30m = BacCalculator.evaluate(profile, SessionState(isActive = true, isDrinkingActive = true), listOf(beer), emptyList(), t0 + 30 * 60_000L)
        assertTrue("Expected positive BAC at 30 min", snapAt30m.currentPromille > 0.20)
        assertTrue("Expected non-zero sober countdown", snapAt30m.minutesUntilSober > 60)

        val snapAt5h = BacCalculator.evaluate(profile, SessionState(isActive = true, isDrinkingActive = false), listOf(beer), emptyList(), t0 + 300 * 60_000L)
        assertEquals(0.0, snapAt5h.currentPromille, 0.005)
        assertEquals(BacTrend.SOBER, snapAt5h.trend)
    }

    @Test
    fun hangoverTailIsDetectedWhenCalcHitsZeroAndHrStaysHigh() {
        val beer = DrinkTap("1", t0, "Beer", 500, 4.7, stomach = StomachState.EMPTY)
        val now = t0 + 360 * 60_000L
        val highHrWindow = WatchWindowFeature(now - 60_000L, 74.0, 72.0, true, 0.02, 0.0, 0.05, hrDeltaVsT0 = 9.0)
        val snap = BacCalculator.evaluate(profile, SessionState(isActive = true, isDrinkingActive = false), listOf(beer), listOf(highHrWindow), now)
        assertEquals(DivergenceStatus.HANGOVER_TAIL, snap.divergence)
    }
}

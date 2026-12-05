package com.soberflow.shared.calc

import com.soberflow.shared.model.*
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Minute-by-minute two-compartment pharmacokinetic BAC simulator paired with
 * rolling Pixel Watch 3 biometric evaluation.
 *
 * Units: promille (‰), where 0.20‰ == 0.02% BAC.
 */
object BacCalculator {

    private const val MS_PER_MIN = 60_000L

    fun ethanolGrams(volumeMl: Int, abvPercent: Double): Double =
        volumeMl * (abvPercent / 100.0) * DrinkPreset.ETHANOL_DENSITY_G_PER_ML

    fun evaluate(
        profile: UserProfile,
        session: SessionState,
        drinks: List<DrinkTap>,
        recentWindows: List<WatchWindowFeature>,
        nowMs: Long = System.currentTimeMillis()
    ): CalcSnapshot {
        val (calcCurrent, calcPeak, minsLeft, unabsorbed, trend) =
            simulatePharmacokinetics(profile, drinks, nowMs)

        // Rolling 15-minute watch window summary (prefers stationary windows for HR)
        val cutoff = nowMs - 15 * MS_PER_MIN
        val recent = recentWindows.filter { it.timestampMs in cutoff..nowMs }
        val stationary = recent.filter { it.isStationary && it.hrBpmMean > 30.0 }
        val hrSource = if (stationary.isNotEmpty()) stationary else recent.filter { it.hrBpmMean > 30.0 }

        val avgHrDelta = if (hrSource.isNotEmpty()) {
            hrSource.map { it.hrDeltaVsT0 }.average()
        } else null

        val gaitWindows = recent.filter { it.gaitCadenceCv > 0.0 }
        val impairmentScore = if (recent.isNotEmpty()) {
            val hrComponent = max(0.0, (avgHrDelta ?: 0.0) / max(8.0, profile.hrBpmPerPromille))
            val gaitComponent = if (gaitWindows.isNotEmpty()) {
                (gaitWindows.map { it.gaitCadenceCv }.average() * 4.0).coerceIn(0.0, 1.0)
            } else 0.0
            val jerkComponent = (recent.map { it.gyroJerkRms }.average() * 0.25).coerceIn(0.0, 0.5)
            (hrComponent * 0.65 + gaitComponent * 0.25 + jerkComponent * 0.10).coerceIn(0.0, 2.5)
        } else null

        val watchEstPromille = avgHrDelta?.let { delta ->
            val fromHr = max(0.0, delta / max(6.0, profile.hrBpmPerPromille))
            val blended = if (impairmentScore != null) 0.7 * fromHr + 0.3 * impairmentScore else fromHr
            blended.coerceIn(0.0, 3.0)
        }

        val divergence = classifyDivergence(
            calcPromille = calcCurrent,
            watchPromille = watchEstPromille,
            watchHrDelta = avgHrDelta,
            session = session,
            drinks = drinks
        )

        return CalcSnapshot(
            currentPromille = calcCurrent,
            peakPromille = calcPeak,
            minutesUntilSober = minsLeft,
            unabsorbedGrams = unabsorbed,
            trend = trend,
            watchHrDeltaBpm = avgHrDelta,
            watchImpairmentScore = impairmentScore,
            watchEstimatedPromille = watchEstPromille,
            divergence = divergence,
            isActiveSession = session.isActive || calcCurrent > 0.005 || unabsorbed > 0.1,
            isDrinkingActive = session.isDrinkingActive
        )
    }

    private data class PkResult(
        val currentPromille: Double,
        val peakPromille: Double,
        val minutesUntilSober: Int,
        val unabsorbedGrams: Double,
        val trend: BacTrend
    )

    private fun simulatePharmacokinetics(
        profile: UserProfile,
        drinks: List<DrinkTap>,
        nowMs: Long
    ): PkResult {
        val valid = drinks.filter { it.timestampMs <= nowMs }.sortedBy { it.timestampMs }
        if (valid.isEmpty() || profile.weightKg <= 0.0 || profile.rFactor <= 0.0) {
            return PkResult(0.0, 0.0, 0, 0.0, BacTrend.SOBER)
        }

        val bodyWaterKg = profile.weightKg * profile.rFactor
        val elimPerMin = profile.betaPromillePerHr / 60.0

        val remainingGut = DoubleArray(valid.size)
        var nextIdx = 0
        var bac = 0.0
        var prevBac = 0.0
        var peakBac = 0.0

        val startMin = valid.first().timestampMs / MS_PER_MIN
        val nowMin = nowMs / MS_PER_MIN

        for (t in startMin..nowMin) {
            prevBac = bac
            while (nextIdx < valid.size && (valid[nextIdx].timestampMs / MS_PER_MIN) <= t) {
                remainingGut[nextIdx] = valid[nextIdx].ethanolGrams
                nextIdx++
            }
            var absorbedThisMin = 0.0
            for (i in 0 until nextIdx) {
                if (remainingGut[i] > 1e-4) {
                    val step = remainingGut[i] * (1.0 - exp(-valid[i].stomach.kaPerMin))
                    remainingGut[i] -= step
                    absorbedThisMin += step
                }
            }
            bac = max(0.0, bac + (absorbedThisMin / bodyWaterKg) - elimPerMin)
            if (bac > peakBac) peakBac = bac
        }

        val currentBac = bac
        val unabsorbedNow = remainingGut.sum()

        val slope = currentBac - prevBac
        val trend = when {
            currentBac < 0.005 && unabsorbedNow < 0.05 -> BacTrend.SOBER
            slope > 0.0015 -> BacTrend.RISING
            abs(slope) <= 0.0015 && unabsorbedNow > 0.5 -> BacTrend.PEAKING
            else -> BacTrend.FALLING
        }

        // Project forward to sober (0.00‰)
        var projBac = currentBac
        var projPeak = peakBac
        val projGut = remainingGut.copyOf()
        var minsLeft = 0
        while ((projBac > 0.005 || projGut.sum() > 0.05) && minsLeft < 24 * 60) {
            var absorbed = 0.0
            for (i in 0 until nextIdx) {
                if (projGut[i] > 1e-4) {
                    val step = projGut[i] * (1.0 - exp(-valid[i].stomach.kaPerMin))
                    projGut[i] -= step
                    absorbed += step
                }
            }
            projBac = max(0.0, projBac + (absorbed / bodyWaterKg) - elimPerMin)
            if (projBac > projPeak) projPeak = projBac
            minsLeft++
        }

        return PkResult(currentBac, projPeak, minsLeft, unabsorbedNow, trend)
    }

    /**
     * Generates timeline points (past + projected future) for the dual-curve chart.
     */
    fun generateCurve(
        profile: UserProfile,
        drinks: List<DrinkTap>,
        windows: List<WatchWindowFeature>,
        nowMs: Long = System.currentTimeMillis(),
        stepMinutes: Int = 5
    ): List<CurvePoint> {
        val valid = drinks.filter { it.timestampMs <= nowMs }.sortedBy { it.timestampMs }
        if (valid.isEmpty() || profile.weightKg <= 0.0) return emptyList()

        val bodyWaterKg = profile.weightKg * profile.rFactor
        val elimPerMin = profile.betaPromillePerHr / 60.0
        val startMin = valid.first().timestampMs / MS_PER_MIN
        val endMin = (nowMs / MS_PER_MIN) + 90 // include 90 min forward projection

        val windowByBucket = windows.groupBy { (it.timestampMs / MS_PER_MIN) / stepMinutes }
        val remainingGut = DoubleArray(valid.size)
        var nextIdx = 0
        var bac = 0.0
        val points = mutableListOf<CurvePoint>()

        for (t in startMin..endMin) {
            while (nextIdx < valid.size && (valid[nextIdx].timestampMs / MS_PER_MIN) <= t) {
                remainingGut[nextIdx] = valid[nextIdx].ethanolGrams
                nextIdx++
            }
            var absorbed = 0.0
            for (i in 0 until nextIdx) {
                if (remainingGut[i] > 1e-4) {
                    val s = remainingGut[i] * (1.0 - exp(-valid[i].stomach.kaPerMin))
                    remainingGut[i] -= s
                    absorbed += s
                }
            }
            bac = max(0.0, bac + (absorbed / bodyWaterKg) - elimPerMin)

            if ((t - startMin) % stepMinutes == 0L || t == nowMs / MS_PER_MIN) {
                val bucket = t / stepMinutes
                val hrDelta = if (t <= nowMs / MS_PER_MIN) {
                    windowByBucket[bucket]?.map { it.hrDeltaVsT0 }?.average()
                } else null
                points.add(CurvePoint(t * MS_PER_MIN, bac, hrDelta))
            }
        }
        return points
    }

    private fun classifyDivergence(
        calcPromille: Double,
        watchPromille: Double?,
        watchHrDelta: Double?,
        session: SessionState,
        drinks: List<DrinkTap>
    ): DivergenceStatus {
        if (watchPromille == null || watchHrDelta == null) return DivergenceStatus.NO_WATCH_DATA
        // Hangover tail: calculator hit 0.00‰ after drinks were consumed, but HR stays elevated
        if (calcPromille < 0.03 && drinks.isNotEmpty() && !session.isDrinkingActive && watchHrDelta >= 5.0) {
            return DivergenceStatus.HANGOVER_TAIL
        }
        val diff = watchPromille - calcPromille
        return when {
            diff >= 0.20 -> DivergenceStatus.WATCH_HIGHER
            diff <= -0.25 -> DivergenceStatus.WATCH_LOWER
            else -> DivergenceStatus.ALIGNED
        }
    }
}

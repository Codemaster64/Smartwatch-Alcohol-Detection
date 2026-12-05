package com.soberflow.shared.model

enum class StomachState(val kaPerMin: Double, val displayName: String) {
    EMPTY(0.090, "Empty"),
    LIGHT(0.045, "Light"),
    FULL(0.022, "Full")
}

enum class BacTrend {
    SOBER,
    RISING,
    PEAKING,
    FALLING
}

enum class DivergenceStatus(val label: String) {
    NO_WATCH_DATA("Calc Only"),
    ALIGNED("Aligned"),
    WATCH_HIGHER("Hitting Harder"),
    WATCH_LOWER("Mild Response"),
    HANGOVER_TAIL("Hangover Tail")
}

data class UserProfile(
    val weightKg: Double = 70.0,
    val rFactor: Double = 0.68,            // Widmark body-water ratio (calibrated or sex default)
    val betaPromillePerHr: Double = 0.15,  // Personal elimination slope in promille/hr
    val hrBpmPerPromille: Double = 14.0,   // Personal resting HR sensitivity (bpm per 1.0 promille)
    val defaultStomach: StomachState = StomachState.LIGHT,
    val backendUrl: String = "",
    val updatedAtMs: Long = 0L
)

data class DrinkPreset(
    val id: String,
    val label: String,
    val volumeMl: Int,
    val abvPercent: Double
) {
    val ethanolGrams: Double
        get() = volumeMl * (abvPercent / 100.0) * ETHANOL_DENSITY_G_PER_ML

    companion object {
        const val ETHANOL_DENSITY_G_PER_ML = 0.789

        val DEFAULTS = listOf(
            DrinkPreset(id = "BEER", label = "Beer", volumeMl = 500, abvPercent = 4.7),
            DrinkPreset(id = "WINE", label = "Wine", volumeMl = 150, abvPercent = 12.5),
            DrinkPreset(id = "SHOT", label = "Shot", volumeMl = 40, abvPercent = 40.0)
        )
    }
}

data class DrinkTap(
    val id: String,
    val timestampMs: Long,
    val label: String,
    val volumeMl: Int,
    val abvPercent: Double,
    val ethanolGrams: Double = volumeMl * (abvPercent / 100.0) * DrinkPreset.ETHANOL_DENSITY_G_PER_ML,
    val stomach: StomachState = StomachState.LIGHT,
    val presetId: String? = null
)

data class WatchWindowFeature(
    val timestampMs: Long,
    val hrBpmMean: Double,
    val hrBpmMin: Double,
    val isStationary: Boolean,
    val accelVar: Double,
    val gaitCadenceCv: Double,
    val gyroJerkRms: Double,
    val hrDeltaVsT0: Double
)

data class SessionState(
    val sessionId: String? = null,
    val isActive: Boolean = false,
    val isDrinkingActive: Boolean = false,
    val startedAtMs: Long = 0L,
    val doneDrinkingAtMs: Long? = null,
    val baselineHrBpm: Double? = null,
    val lastCustomVolumeMl: Int = 330,
    val lastCustomAbvPercent: Double = 4.5,
    val lastDrinkLoggedAtMs: Long = 0L,
    val lastDrinkLabel: String? = null
) {
    fun canShowUndo(nowMs: Long = System.currentTimeMillis()): Boolean =
        lastDrinkLabel != null && (nowMs - lastDrinkLoggedAtMs) in 0..12_000L
}

data class CurvePoint(
    val timestampMs: Long,
    val calcPromille: Double,
    val watchHrDelta: Double? = null
)

data class CalcSnapshot(
    val currentPromille: Double,
    val peakPromille: Double,
    val minutesUntilSober: Int,
    val unabsorbedGrams: Double,
    val trend: BacTrend,
    val watchHrDeltaBpm: Double?,
    val watchImpairmentScore: Double?,
    val watchEstimatedPromille: Double?,
    val divergence: DivergenceStatus,
    val isActiveSession: Boolean,
    val isDrinkingActive: Boolean
) {
    fun formattedPromille(): String = String.format("%.2f‰", currentPromille)

    fun formattedSoberCountdown(): String {
        if (minutesUntilSober <= 0) return "Sober"
        val h = minutesUntilSober / 60
        val m = minutesUntilSober % 60
        return if (h > 0) "~${h}h ${m}m" else "~${m}m"
    }

    fun formattedHrDelta(): String {
        val d = watchHrDeltaBpm ?: return "--"
        val sign = if (d >= 0.0) "+" else ""
        return "$sign${d.toInt()} bpm"
    }
}

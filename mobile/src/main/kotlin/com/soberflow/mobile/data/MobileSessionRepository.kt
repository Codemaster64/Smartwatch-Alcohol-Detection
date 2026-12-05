package com.soberflow.mobile.data

import android.content.Context
import com.soberflow.shared.calc.BacCalculator
import com.soberflow.shared.model.*
import com.soberflow.shared.sync.SyncCodec
import com.soberflow.mobile.sync.SurfaceSyncManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Single source of truth on the Android phone.
 * Coordinates Room database, profile/preset persistence, BacCalculator evaluation,
 * JSON dataset export for the Python ML backend, and SurfaceSyncManager refreshes.
 */
object MobileSessionRepository {
    private const val PREFS = "soberflow_mobile_prefs"
    private const val KEY_PROFILE = "profile_json"
    private const val KEY_PRESETS = "presets_json"
    private const val KEY_SESSION = "session_json"
    private const val SESSION_LOOKBACK_MS = 24 * 60 * 60_000L

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getProfile(context: Context): UserProfile {
        val raw = prefs(context).getString(KEY_PROFILE, null) ?: return UserProfile()
        return runCatching { SyncCodec.decodeProfile(raw) }.getOrDefault(UserProfile())
    }

    suspend fun saveProfile(context: Context, profile: UserProfile) {
        val stamped = profile.copy(updatedAtMs = System.currentTimeMillis())
        prefs(context).edit().putString(KEY_PROFILE, SyncCodec.encodeProfile(stamped)).apply()
        bumpAndSync(context, pushProfile = true)
    }

    fun getPresets(context: Context): List<DrinkPreset> {
        val raw = prefs(context).getString(KEY_PRESETS, null) ?: return DrinkPreset.DEFAULTS
        return runCatching { SyncCodec.decodePresets(raw) }.getOrDefault(DrinkPreset.DEFAULTS)
    }

    suspend fun savePresets(context: Context, presets: List<DrinkPreset>) {
        prefs(context).edit().putString(KEY_PRESETS, SyncCodec.encodePresets(presets)).apply()
        bumpAndSync(context, pushPresets = true)
    }

    fun getSession(context: Context): SessionState {
        val raw = prefs(context).getString(KEY_SESSION, null) ?: return SessionState()
        return runCatching { SyncCodec.decodeSession(raw) }.getOrDefault(SessionState())
    }

    suspend fun saveSessionLocalOnly(context: Context, session: SessionState) {
        prefs(context).edit().putString(KEY_SESSION, SyncCodec.encodeSession(session)).apply()
        _revision.value = System.currentTimeMillis()
        SurfaceSyncManager.refreshPhoneSurfacesOnly(context)
    }

    suspend fun startOrToggleSession(context: Context) {
        val now = System.currentTimeMillis()
        val cur = getSession(context)
        val next = when {
            !cur.isActive -> cur.copy(
                sessionId = UUID.randomUUID().toString(),
                isActive = true,
                isDrinkingActive = true,
                startedAtMs = now,
                doneDrinkingAtMs = null,
                baselineHrBpm = null
            )
            cur.isDrinkingActive -> cur.copy(
                isDrinkingActive = false,
                doneDrinkingAtMs = now
            )
            else -> cur.copy(isActive = false, isDrinkingActive = false)
        }
        prefs(context).edit().putString(KEY_SESSION, SyncCodec.encodeSession(next)).apply()
        bumpAndSync(context, pushSession = true)
    }

    suspend fun logPresetDrink(context: Context, presetId: String, backdateMinutes: Int = 0) {
        val preset = getPresets(context).firstOrNull { it.id == presetId } ?: DrinkPreset.DEFAULTS.first()
        logDrink(
            context = context,
            label = preset.label,
            volumeMl = preset.volumeMl,
            abvPercent = preset.abvPercent,
            stomach = getProfile(context).defaultStomach,
            timestampMs = System.currentTimeMillis() - backdateMinutes * 60_000L,
            presetId = preset.id
        )
    }

    suspend fun logDrink(
        context: Context,
        label: String,
        volumeMl: Int,
        abvPercent: Double,
        stomach: StomachState,
        timestampMs: Long = System.currentTimeMillis(),
        presetId: String? = null
    ) {
        val now = System.currentTimeMillis()
        val profile = getProfile(context)
        var session = getSession(context)
        if (!session.isActive) {
            session = session.copy(
                sessionId = UUID.randomUUID().toString(),
                isActive = true,
                isDrinkingActive = true,
                startedAtMs = now,
                doneDrinkingAtMs = null
            )
        } else if (!session.isDrinkingActive) {
            session = session.copy(isDrinkingActive = true, doneDrinkingAtMs = null)
        }

        val tap = DrinkTap(
            id = UUID.randomUUID().toString(),
            timestampMs = timestampMs,
            label = label,
            volumeMl = volumeMl,
            abvPercent = abvPercent,
            stomach = stomach,
            presetId = presetId
        )

        SoberFlowDatabase.get(context).dao().insertDrink(
            DrinkEventEntity(
                id = tap.id,
                sessionId = session.sessionId,
                tsMs = tap.timestampMs,
                label = tap.label,
                volumeMl = tap.volumeMl,
                abvPercent = tap.abvPercent,
                ethanolGrams = tap.ethanolGrams,
                stomachState = tap.stomach.name,
                presetId = tap.presetId,
                weightSnapshotKg = profile.weightKg
            )
        )

        val updatedSession = session.copy(
            lastDrinkLoggedAtMs = now,
            lastDrinkLabel = label,
            lastCustomVolumeMl = if (presetId == null) volumeMl else session.lastCustomVolumeMl,
            lastCustomAbvPercent = if (presetId == null) abvPercent else session.lastCustomAbvPercent
        )
        prefs(context).edit().putString(KEY_SESSION, SyncCodec.encodeSession(updatedSession)).apply()
        bumpAndSync(context, pushSession = true, pushDrinks = true)
    }

    suspend fun shiftDrinkTimestamp(context: Context, drinkId: String, deltaMinutes: Int) {
        val dao = SoberFlowDatabase.get(context).dao()
        val existing = dao.getRecentDrinks().firstOrNull { it.id == drinkId } ?: return
        dao.insertDrink(existing.copy(tsMs = existing.tsMs + deltaMinutes * 60_000L))
        bumpAndSync(context, pushDrinks = true)
    }

    suspend fun deleteDrink(context: Context, drinkId: String) {
        SoberFlowDatabase.get(context).dao().deleteDrinkById(drinkId)
        bumpAndSync(context, pushDrinks = true)
    }

    suspend fun ingestDrinksFromWatch(context: Context, watchDrinks: List<DrinkTap>) {
        val dao = SoberFlowDatabase.get(context).dao()
        val profile = getProfile(context)
        val sessionId = getSession(context).sessionId
        watchDrinks.forEach { tap ->
            dao.insertDrink(
                DrinkEventEntity(
                    id = tap.id,
                    sessionId = sessionId,
                    tsMs = tap.timestampMs,
                    label = tap.label,
                    volumeMl = tap.volumeMl,
                    abvPercent = tap.abvPercent,
                    ethanolGrams = tap.ethanolGrams,
                    stomachState = tap.stomach.name,
                    presetId = tap.presetId,
                    weightSnapshotKg = profile.weightKg
                )
            )
        }
        _revision.value = System.currentTimeMillis()
        SurfaceSyncManager.refreshPhoneSurfacesOnly(context)
    }

    suspend fun ingestWatchWindow(context: Context, window: WatchWindowFeature) {
        val sessionId = getSession(context).sessionId
        SoberFlowDatabase.get(context).dao().insertWindow(
            SensorWindowEntity(
                tsMs = window.timestampMs,
                sessionId = sessionId,
                hrBpmMean = window.hrBpmMean,
                hrBpmMin = window.hrBpmMin,
                isStationary = window.isStationary,
                accelVar = window.accelVar,
                gaitCadenceCv = window.gaitCadenceCv,
                gyroJerkRms = window.gyroJerkRms,
                hrDeltaVsT0 = window.hrDeltaVsT0
            )
        )
        _revision.value = System.currentTimeMillis()
        SurfaceSyncManager.refreshPhoneSurfacesOnly(context)
    }

    suspend fun logCalibration(
        context: Context,
        bacPromille: Double,
        phase: String,
        confounderTag: String?
    ) {
        SoberFlowDatabase.get(context).dao().insertCalibration(
            CalibrationLogEntity(
                sessionId = getSession(context).sessionId,
                tsMs = System.currentTimeMillis(),
                bacPromille = bacPromille,
                phase = phase,
                confounderTag = confounderTag?.ifBlank { null }
            )
        )
        _revision.value = System.currentTimeMillis()
    }

    suspend fun getActiveDrinks(context: Context, nowMs: Long = System.currentTimeMillis()): List<DrinkTap> {
        return SoberFlowDatabase.get(context).dao()
            .getDrinksSince(nowMs - SESSION_LOOKBACK_MS)
            .map {
                DrinkTap(
                    id = it.id,
                    timestampMs = it.tsMs,
                    label = it.label,
                    volumeMl = it.volumeMl,
                    abvPercent = it.abvPercent,
                    ethanolGrams = it.ethanolGrams,
                    stomach = runCatching { StomachState.valueOf(it.stomachState) }.getOrDefault(StomachState.LIGHT),
                    presetId = it.presetId
                )
            }
    }

    suspend fun getActiveWindows(context: Context, nowMs: Long = System.currentTimeMillis()): List<WatchWindowFeature> {
        return SoberFlowDatabase.get(context).dao()
            .getWindowsSince(nowMs - SESSION_LOOKBACK_MS)
            .map {
                WatchWindowFeature(
                    timestampMs = it.tsMs,
                    hrBpmMean = it.hrBpmMean,
                    hrBpmMin = it.hrBpmMin,
                    isStationary = it.isStationary,
                    accelVar = it.accelVar,
                    gaitCadenceCv = it.gaitCadenceCv,
                    gyroJerkRms = it.gyroJerkRms,
                    hrDeltaVsT0 = it.hrDeltaVsT0
                )
            }
    }

    suspend fun currentSnapshot(context: Context, nowMs: Long = System.currentTimeMillis()): CalcSnapshot {
        return BacCalculator.evaluate(
            profile = getProfile(context),
            session = getSession(context),
            drinks = getActiveDrinks(context, nowMs),
            recentWindows = getActiveWindows(context, nowMs),
            nowMs = nowMs
        )
    }

    suspend fun currentCurve(context: Context, nowMs: Long = System.currentTimeMillis()): List<CurvePoint> {
        return BacCalculator.generateCurve(
            profile = getProfile(context),
            drinks = getActiveDrinks(context, nowMs),
            windows = getActiveWindows(context, nowMs),
            nowMs = nowMs
        )
    }

    /**
     * Exports all Room tables as a single JSON file consumable directly by backend/calibrate.py.
     */
    suspend fun exportDatasetJson(context: Context): File {
        val dao = SoberFlowDatabase.get(context).dao()
        val root = JSONObject().apply {
            put("profile", JSONObject(SyncCodec.encodeProfile(getProfile(context))))
            put("drinks", JSONArray().apply {
                dao.getRecentDrinks().forEach { d ->
                    put(JSONObject().apply {
                        put("id", d.id); put("session_id", d.sessionId); put("ts_ms", d.tsMs)
                        put("ethanol_grams", d.ethanolGrams); put("stomach_state", d.stomachState)
                        put("weight_kg", d.weightSnapshotKg)
                    })
                }
            })
            put("windows", JSONArray().apply {
                dao.getWindowsSince(0L).forEach { w ->
                    put(JSONObject().apply {
                        put("ts_ms", w.tsMs); put("session_id", w.sessionId)
                        put("hr_bpm_mean", w.hrBpmMean); put("hr_bpm_min", w.hrBpmMin)
                        put("is_stationary", w.isStationary); put("accel_var", w.accelVar)
                        put("gait_cadence_cv", w.gaitCadenceCv); put("gyro_jerk_rms", w.gyroJerkRms)
                        put("hr_delta_vs_t0", w.hrDeltaVsT0)
                    })
                }
            })
            put("calibrations", JSONArray().apply {
                dao.getAllCalibrations().forEach { c ->
                    put(JSONObject().apply {
                        put("ts_ms", c.tsMs); put("session_id", c.sessionId)
                        put("bac_promille", c.bacPromille); put("phase", c.phase)
                        put("confounder_tag", c.confounderTag)
                    })
                }
            })
        }
        val outFile = File(context.getExternalFilesDir(null) ?: context.filesDir, "soberflow_export.json")
        outFile.writeText(root.toString(2))
        return outFile
    }

    private suspend fun bumpAndSync(
        context: Context,
        pushProfile: Boolean = false,
        pushPresets: Boolean = false,
        pushSession: Boolean = false,
        pushDrinks: Boolean = false
    ) {
        _revision.value = System.currentTimeMillis()
        SurfaceSyncManager.refreshAll(
            context = context,
            pushProfile = pushProfile,
            pushPresets = pushPresets,
            pushSession = pushSession,
            pushDrinks = pushDrinks
        )
    }
}

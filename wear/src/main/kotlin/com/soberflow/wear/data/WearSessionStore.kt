package com.soberflow.wear.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.soberflow.shared.calc.BacCalculator
import com.soberflow.shared.model.*
import com.soberflow.shared.sync.SyncCodec
import com.soberflow.shared.sync.SyncPaths
import com.soberflow.wear.complications.BacGaugeComplicationService
import com.soberflow.wear.complications.QuickAddComplicationService
import com.soberflow.wear.sensors.WatchSensorService
import com.soberflow.wear.tiles.BacMonitorTileService
import com.soberflow.wear.tiles.QuickAddTileService
import java.util.UUID

/**
 * Offline-first local repository on the Pixel Watch 3.
 * Keeps profile, presets, session state, drinks, and rolling watch windows cached
 * locally so tiles and complications update instantaneously even away from the phone.
 */
object WearSessionStore {
    private const val PREFS = "soberflow_wear_prefs"
    private const val KEY_PROFILE = "profile_json"
    private const val KEY_PRESETS = "presets_json"
    private const val KEY_SESSION = "session_json"
    private const val KEY_DRINKS = "drinks_json"
    private const val KEY_WINDOWS = "windows_json"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun getProfile(context: Context): UserProfile {
        val raw = prefs(context).getString(KEY_PROFILE, null) ?: return UserProfile()
        return runCatching { SyncCodec.decodeProfile(raw) }.getOrDefault(UserProfile())
    }

    @Synchronized
    fun saveProfile(context: Context, profile: UserProfile) {
        prefs(context).edit().putString(KEY_PROFILE, SyncCodec.encodeProfile(profile)).apply()
        refreshWatchSurfaces(context)
    }

    @Synchronized
    fun getPresets(context: Context): List<DrinkPreset> {
        val raw = prefs(context).getString(KEY_PRESETS, null) ?: return DrinkPreset.DEFAULTS
        return runCatching { SyncCodec.decodePresets(raw) }.getOrDefault(DrinkPreset.DEFAULTS)
    }

    @Synchronized
    fun savePresets(context: Context, presets: List<DrinkPreset>) {
        prefs(context).edit().putString(KEY_PRESETS, SyncCodec.encodePresets(presets)).apply()
        refreshWatchSurfaces(context)
    }

    @Synchronized
    fun getSession(context: Context): SessionState {
        val raw = prefs(context).getString(KEY_SESSION, null) ?: return SessionState()
        return runCatching { SyncCodec.decodeSession(raw) }.getOrDefault(SessionState())
    }

    @Synchronized
    fun saveSession(context: Context, session: SessionState, pushToPhone: Boolean = true) {
        prefs(context).edit().putString(KEY_SESSION, SyncCodec.encodeSession(session)).apply()
        if (pushToPhone) pushDataItem(context, SyncPaths.PATH_SESSION, SyncCodec.encodeSession(session))
        refreshWatchSurfaces(context)
    }

    @Synchronized
    fun getDrinks(context: Context): List<DrinkTap> {
        val raw = prefs(context).getString(KEY_DRINKS, null) ?: return emptyList()
        return runCatching { SyncCodec.decodeDrinks(raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveDrinks(context: Context, drinks: List<DrinkTap>, pushToPhone: Boolean = true) {
        prefs(context).edit().putString(KEY_DRINKS, SyncCodec.encodeDrinks(drinks)).apply()
        if (pushToPhone) pushDataItem(context, SyncPaths.PATH_DRINKS, SyncCodec.encodeDrinks(drinks))
        refreshWatchSurfaces(context)
    }

    @Synchronized
    fun getRecentWindows(context: Context): List<WatchWindowFeature> {
        val raw = prefs(context).getString(KEY_WINDOWS, null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        return List(arr.length()) { i -> SyncCodec.decodeWindow(arr.getJSONObject(i).toString()) }
    }

    @Synchronized
    fun appendWindow(context: Context, window: WatchWindowFeature) {
        val list = getRecentWindows(context).toMutableList()
        list.add(window)
        // Retain last 60 minutes on-watch for rolling averages
        val cutoff = window.timestampMs - 60 * 60_000L
        val pruned = list.filter { it.timestampMs >= cutoff }
        val arr = org.json.JSONArray()
        pruned.forEach { arr.put(org.json.JSONObject(SyncCodec.encodeWindow(it))) }
        prefs(context).edit().putString(KEY_WINDOWS, arr.toString()).apply()

        pushDataItem(context, "${SyncPaths.PATH_WINDOW_PREFIX}${window.timestampMs}", SyncCodec.encodeWindow(window))
        refreshWatchSurfaces(context)
    }

    @Synchronized
    fun startOrToggleSession(context: Context) {
        val now = System.currentTimeMillis()
        val cur = getSession(context)
        if (!cur.isActive) {
            val started = cur.copy(
                sessionId = UUID.randomUUID().toString(),
                isActive = true,
                isDrinkingActive = true,
                startedAtMs = now,
                doneDrinkingAtMs = null,
                baselineHrBpm = null
            )
            saveSession(context, started, pushToPhone = true)
            startSensorService(context, highRateImu = true)
        } else if (cur.isDrinkingActive) {
            // Transition into Wind-Down mode: drop 50 Hz IMU to save battery
            val windDown = cur.copy(
                isDrinkingActive = false,
                doneDrinkingAtMs = now
            )
            saveSession(context, windDown, pushToPhone = true)
            startSensorService(context, highRateImu = false)
        } else {
            // End session completely
            val ended = cur.copy(isActive = false, isDrinkingActive = false)
            saveSession(context, ended, pushToPhone = true)
            stopSensorService(context)
        }
        vibrateConfirm(context)
    }

    @Synchronized
    fun logPresetDrink(context: Context, presetId: String) {
        val preset = getPresets(context).firstOrNull { it.id == presetId }
            ?: DrinkPreset.DEFAULTS.first()
        logDrink(
            context = context,
            label = preset.label,
            volumeMl = preset.volumeMl,
            abvPercent = preset.abvPercent,
            stomach = getProfile(context).defaultStomach,
            timestampMs = System.currentTimeMillis(),
            presetId = preset.id
        )
    }

    @Synchronized
    fun logDrink(
        context: Context,
        label: String,
        volumeMl: Int,
        abvPercent: Double,
        stomach: StomachState,
        timestampMs: Long = System.currentTimeMillis(),
        presetId: String? = null
    ) {
        val now = System.currentTimeMillis()
        var session = getSession(context)
        if (!session.isActive) {
            session = session.copy(
                sessionId = UUID.randomUUID().toString(),
                isActive = true,
                isDrinkingActive = true,
                startedAtMs = now,
                doneDrinkingAtMs = null
            )
            startSensorService(context, highRateImu = true)
        } else if (!session.isDrinkingActive) {
            session = session.copy(isDrinkingActive = true, doneDrinkingAtMs = null)
            startSensorService(context, highRateImu = true)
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

        val updatedDrinks = getDrinks(context).toMutableList().apply { add(tap) }
        val updatedSession = session.copy(
            lastDrinkLoggedAtMs = now,
            lastDrinkLabel = label,
            lastCustomVolumeMl = if (presetId == null) volumeMl else session.lastCustomVolumeMl,
            lastCustomAbvPercent = if (presetId == null) abvPercent else session.lastCustomAbvPercent
        )
        saveSession(context, updatedSession, pushToPhone = true)
        saveDrinks(context, updatedDrinks, pushToPhone = true)
        vibrateConfirm(context)
    }

    @Synchronized
    fun undoLastDrink(context: Context) {
        val drinks = getDrinks(context).toMutableList()
        if (drinks.isEmpty()) return
        drinks.removeAt(drinks.lastIndex)
        val session = getSession(context).copy(lastDrinkLabel = null, lastDrinkLoggedAtMs = 0L)
        saveSession(context, session, pushToPhone = true)
        saveDrinks(context, drinks, pushToPhone = true)
        vibrateConfirm(context)
    }

    @Synchronized
    fun currentSnapshot(context: Context): CalcSnapshot {
        return BacCalculator.evaluate(
            profile = getProfile(context),
            session = getSession(context),
            drinks = getDrinks(context),
            recentWindows = getRecentWindows(context)
        )
    }

    private fun startSensorService(context: Context, highRateImu: Boolean) {
        val intent = Intent(context, WatchSensorService::class.java).apply {
            action = if (highRateImu) WatchSensorService.ACTION_START_ACTIVE else WatchSensorService.ACTION_WIND_DOWN
        }
        context.startForegroundService(intent)
    }

    private fun stopSensorService(context: Context) {
        context.stopService(Intent(context, WatchSensorService::class.java))
    }

    private fun pushDataItem(context: Context, path: String, json: String) {
        val req = PutDataMapRequest.create(path).apply {
            dataMap.putString(SyncPaths.KEY_JSON, json)
            dataMap.putLong(SyncPaths.KEY_TS, System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(req)
    }

    fun refreshWatchSurfaces(context: Context) {
        val updater = TileService.getUpdater(context)
        updater.requestUpdate(BacMonitorTileService::class.java)
        updater.requestUpdate(QuickAddTileService::class.java)

        ComplicationDataSourceUpdateRequester.create(
            context, ComponentName(context, BacGaugeComplicationService::class.java)
        ).requestUpdateAll()
        ComplicationDataSourceUpdateRequester.create(
            context, ComponentName(context, QuickAddComplicationService::class.java)
        ).requestUpdateAll()
    }

    private fun vibrateConfirm(context: Context) {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
    }
}

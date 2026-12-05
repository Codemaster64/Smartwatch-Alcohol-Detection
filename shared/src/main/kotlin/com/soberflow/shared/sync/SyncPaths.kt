package com.soberflow.shared.sync

import com.soberflow.shared.model.*
import org.json.JSONArray
import org.json.JSONObject

object SyncPaths {
    const val PATH_PROFILE = "/soberflow/profile"
    const val PATH_PRESETS = "/soberflow/presets"
    const val PATH_SESSION = "/soberflow/session"
    const val PATH_DRINKS = "/soberflow/drinks"
    const val PATH_WINDOW_PREFIX = "/soberflow/window/"
    const val MSG_LOG_DRINK = "/soberflow/msg/log_drink"
    const val MSG_TOGGLE_SESSION = "/soberflow/msg/toggle_session"
    const val MSG_UNDO_DRINK = "/soberflow/msg/undo_drink"
    const val KEY_JSON = "payload_json"
    const val KEY_TS = "updated_ts"
}

object SyncCodec {
    fun encodeProfile(p: UserProfile): String = JSONObject().apply {
        put("weightKg", p.weightKg)
        put("rFactor", p.rFactor)
        put("betaPromillePerHr", p.betaPromillePerHr)
        put("hrBpmPerPromille", p.hrBpmPerPromille)
        put("defaultStomach", p.defaultStomach.name)
        put("backendUrl", p.backendUrl)
        put("updatedAtMs", p.updatedAtMs)
    }.toString()

    fun decodeProfile(json: String): UserProfile {
        val o = JSONObject(json)
        return UserProfile(
            weightKg = o.optDouble("weightKg", 70.0),
            rFactor = o.optDouble("rFactor", 0.68),
            betaPromillePerHr = o.optDouble("betaPromillePerHr", 0.15),
            hrBpmPerPromille = o.optDouble("hrBpmPerPromille", 14.0),
            defaultStomach = runCatching {
                StomachState.valueOf(o.optString("defaultStomach", "LIGHT"))
            }.getOrDefault(StomachState.LIGHT),
            backendUrl = o.optString("backendUrl", ""),
            updatedAtMs = o.optLong("updatedAtMs", 0L)
        )
    }

    fun encodePresets(presets: List<DrinkPreset>): String {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("label", p.label)
                put("volumeMl", p.volumeMl)
                put("abvPercent", p.abvPercent)
            })
        }
        return arr.toString()
    }

    fun decodePresets(json: String): List<DrinkPreset> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            DrinkPreset(
                id = o.getString("id"),
                label = o.getString("label"),
                volumeMl = o.getInt("volumeMl"),
                abvPercent = o.getDouble("abvPercent")
            )
        }
    }

    fun encodeSession(s: SessionState): String = JSONObject().apply {
        put("sessionId", s.sessionId ?: "")
        put("isActive", s.isActive)
        put("isDrinkingActive", s.isDrinkingActive)
        put("startedAtMs", s.startedAtMs)
        put("doneDrinkingAtMs", s.doneDrinkingAtMs ?: -1L)
        put("baselineHrBpm", s.baselineHrBpm ?: Double.NaN)
        put("lastCustomVolumeMl", s.lastCustomVolumeMl)
        put("lastCustomAbvPercent", s.lastCustomAbvPercent)
        put("lastDrinkLoggedAtMs", s.lastDrinkLoggedAtMs)
        put("lastDrinkLabel", s.lastDrinkLabel ?: "")
    }.toString()

    fun decodeSession(json: String): SessionState {
        val o = JSONObject(json)
        val done = o.optLong("doneDrinkingAtMs", -1L).takeIf { it > 0L }
        val baseHr = o.optDouble("baselineHrBpm", Double.NaN).takeIf { !it.isNaN() }
        return SessionState(
            sessionId = o.optString("sessionId", "").ifEmpty { null },
            isActive = o.optBoolean("isActive", false),
            isDrinkingActive = o.optBoolean("isDrinkingActive", false),
            startedAtMs = o.optLong("startedAtMs", 0L),
            doneDrinkingAtMs = done,
            baselineHrBpm = baseHr,
            lastCustomVolumeMl = o.optInt("lastCustomVolumeMl", 330),
            lastCustomAbvPercent = o.optDouble("lastCustomAbvPercent", 4.5),
            lastDrinkLoggedAtMs = o.optLong("lastDrinkLoggedAtMs", 0L),
            lastDrinkLabel = o.optString("lastDrinkLabel", "").ifEmpty { null }
        )
    }

    fun encodeDrink(d: DrinkTap): String = JSONObject().apply {
        put("id", d.id)
        put("timestampMs", d.timestampMs)
        put("label", d.label)
        put("volumeMl", d.volumeMl)
        put("abvPercent", d.abvPercent)
        put("ethanolGrams", d.ethanolGrams)
        put("stomach", d.stomach.name)
        put("presetId", d.presetId ?: "")
    }.toString()

    fun decodeDrink(json: String): DrinkTap {
        val o = JSONObject(json)
        return DrinkTap(
            id = o.getString("id"),
            timestampMs = o.getLong("timestampMs"),
            label = o.getString("label"),
            volumeMl = o.getInt("volumeMl"),
            abvPercent = o.getDouble("abvPercent"),
            ethanolGrams = o.getDouble("ethanolGrams"),
            stomach = runCatching {
                StomachState.valueOf(o.optString("stomach", "LIGHT"))
            }.getOrDefault(StomachState.LIGHT),
            presetId = o.optString("presetId", "").ifEmpty { null }
        )
    }

    fun encodeDrinks(drinks: List<DrinkTap>): String {
        val arr = JSONArray()
        drinks.forEach { arr.put(JSONObject(encodeDrink(it))) }
        return arr.toString()
    }

    fun decodeDrinks(json: String): List<DrinkTap> {
        val arr = JSONArray(json)
        return List(arr.length()) { i -> decodeDrink(arr.getJSONObject(i).toString()) }
    }

    fun encodeWindow(w: WatchWindowFeature): String = JSONObject().apply {
        put("timestampMs", w.timestampMs)
        put("hrBpmMean", w.hrBpmMean)
        put("hrBpmMin", w.hrBpmMin)
        put("isStationary", w.isStationary)
        put("accelVar", w.accelVar)
        put("gaitCadenceCv", w.gaitCadenceCv)
        put("gyroJerkRms", w.gyroJerkRms)
        put("hrDeltaVsT0", w.hrDeltaVsT0)
    }.toString()

    fun decodeWindow(json: String): WatchWindowFeature {
        val o = JSONObject(json)
        return WatchWindowFeature(
            timestampMs = o.getLong("timestampMs"),
            hrBpmMean = o.optDouble("hrBpmMean", -1.0),
            hrBpmMin = o.optDouble("hrBpmMin", -1.0),
            isStationary = o.optBoolean("isStationary", true),
            accelVar = o.optDouble("accelVar", 0.0),
            gaitCadenceCv = o.optDouble("gaitCadenceCv", 0.0),
            gyroJerkRms = o.optDouble("gyroJerkRms", 0.0),
            hrDeltaVsT0 = o.optDouble("hrDeltaVsT0", 0.0)
        )
    }
}

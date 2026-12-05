package com.soberflow.mobile.sync

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import androidx.glance.appwidget.updateAll
import androidx.work.*
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.mobile.health.DecayTickerWorker
import com.soberflow.mobile.quicksettings.BacStatusQsTileService
import com.soberflow.mobile.widget.BacGlanceWidget
import com.soberflow.mobile.widget.QuickAddGlanceWidget
import com.soberflow.shared.sync.SyncCodec
import com.soberflow.shared.sync.SyncPaths
import java.util.concurrent.TimeUnit

object SurfaceSyncManager {

    suspend fun refreshPhoneSurfacesOnly(context: Context) {
        runCatching { BacGlanceWidget().updateAll(context) }
        runCatching { QuickAddGlanceWidget().updateAll(context) }
        runCatching {
            TileService.requestListeningState(
                context,
                ComponentName(context, BacStatusQsTileService::class.java)
            )
        }
        scheduleDecayTickerIfNeeded(context)
    }

    suspend fun refreshAll(
        context: Context,
        pushProfile: Boolean = false,
        pushPresets: Boolean = false,
        pushSession: Boolean = false,
        pushDrinks: Boolean = false
    ) {
        refreshPhoneSurfacesOnly(context)

        if (pushProfile) {
            pushToWatch(context, SyncPaths.PATH_PROFILE, SyncCodec.encodeProfile(MobileSessionRepository.getProfile(context)))
        }
        if (pushPresets) {
            pushToWatch(context, SyncPaths.PATH_PRESETS, SyncCodec.encodePresets(MobileSessionRepository.getPresets(context)))
        }
        if (pushSession) {
            pushToWatch(context, SyncPaths.PATH_SESSION, SyncCodec.encodeSession(MobileSessionRepository.getSession(context)))
        }
        if (pushDrinks) {
            val drinks = MobileSessionRepository.getActiveDrinks(context)
            pushToWatch(context, SyncPaths.PATH_DRINKS, SyncCodec.encodeDrinks(drinks))
        }
    }

    private fun pushToWatch(context: Context, path: String, json: String) {
        val req = PutDataMapRequest.create(path).apply {
            dataMap.putString(SyncPaths.KEY_JSON, json)
            dataMap.putLong(SyncPaths.KEY_TS, System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context).putDataItem(req)
    }

    private suspend fun scheduleDecayTickerIfNeeded(context: Context) {
        val snap = MobileSessionRepository.currentSnapshot(context)
        val wm = WorkManager.getInstance(context)
        if (snap.isActiveSession || snap.currentPromille > 0.005 || snap.unabsorbedGrams > 0.05) {
            val work = OneTimeWorkRequestBuilder<DecayTickerWorker>()
                .setInitialDelay(5, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniqueWork("soberflow_decay_tick", ExistingWorkPolicy.REPLACE, work)
        } else {
            wm.cancelUniqueWork("soberflow_decay_tick")
        }
    }
}

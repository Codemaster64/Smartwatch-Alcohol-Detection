package com.soberflow.mobile.sync

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.shared.sync.SyncCodec
import com.soberflow.shared.sync.SyncPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MobileDataSyncService : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val path = event.dataItem.uri.path ?: continue
            val json = DataMapItem.fromDataItem(event.dataItem)
                .dataMap.getString(SyncPaths.KEY_JSON) ?: continue

            scope.launch {
                when {
                    path.startsWith(SyncPaths.PATH_WINDOW_PREFIX) -> {
                        MobileSessionRepository.ingestWatchWindow(this@MobileDataSyncService, SyncCodec.decodeWindow(json))
                    }
                    path == SyncPaths.PATH_SESSION -> {
                        MobileSessionRepository.saveSessionLocalOnly(this@MobileDataSyncService, SyncCodec.decodeSession(json))
                    }
                    path == SyncPaths.PATH_DRINKS -> {
                        MobileSessionRepository.ingestDrinksFromWatch(this@MobileDataSyncService, SyncCodec.decodeDrinks(json))
                    }
                }
            }
        }
    }
}

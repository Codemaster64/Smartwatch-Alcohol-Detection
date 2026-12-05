package com.soberflow.wear.sync

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import com.soberflow.shared.sync.SyncCodec
import com.soberflow.shared.sync.SyncPaths
import com.soberflow.wear.data.WearSessionStore

class WearDataSyncService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val path = event.dataItem.uri.path ?: continue
            val json = DataMapItem.fromDataItem(event.dataItem)
                .dataMap.getString(SyncPaths.KEY_JSON) ?: continue

            when (path) {
                SyncPaths.PATH_PROFILE -> WearSessionStore.saveProfile(this, SyncCodec.decodeProfile(json))
                SyncPaths.PATH_PRESETS -> WearSessionStore.savePresets(this, SyncCodec.decodePresets(json))
                SyncPaths.PATH_SESSION -> WearSessionStore.saveSession(this, SyncCodec.decodeSession(json), pushToPhone = false)
                SyncPaths.PATH_DRINKS -> WearSessionStore.saveDrinks(this, SyncCodec.decodeDrinks(json), pushToPhone = false)
            }
        }
    }
}

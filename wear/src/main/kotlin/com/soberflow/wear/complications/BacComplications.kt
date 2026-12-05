package com.soberflow.wear.complications

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.*
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.soberflow.wear.R
import com.soberflow.wear.data.WearSessionStore
import com.soberflow.wear.ui.CustomDrinkActivity
import com.soberflow.wear.ui.WearMainActivity

/**
 * Watch Face Complication 1: Live BAC Gauge (0.0‰ to 1.5‰) with semantic color ramp.
 */
class BacGaugeComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData {
        return buildData(type, 0.45f, null)
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData {
        val snap = WearSessionStore.currentSnapshot(this)
        val openApp = PendingIntent.getActivity(
            this, 100, Intent(this, WearMainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return buildData(request.complicationType, snap.currentPromille.toFloat(), openApp)
    }

    private fun buildData(type: ComplicationType, promille: Float, tap: PendingIntent?): ComplicationData {
        val text = PlainComplicationText.Builder(String.format("%.2f‰", promille)).build()
        val desc = PlainComplicationText.Builder("Current BAC").build()
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = promille.coerceIn(0f, 1.5f),
                min = 0f,
                max = 1.5f,
                contentDescription = desc
            )
                .setText(text)
                .setColorRamp(
                    ColorRamp(
                        colors = intArrayOf(0xFF149A9B.toInt(), 0xFFF5A623.toInt(), 0xFFE53935.toInt()),
                        interpolated = true
                    )
                )
                .setTapAction(tap)
                .build()

            else -> ShortTextComplicationData.Builder(text, desc)
                .setTitle(PlainComplicationText.Builder("BAC").build())
                .setTapAction(tap)
                .build()
        }
    }
}

/**
 * Watch Face Complication 2: Dedicated "+ Add" shortcut directly on the watch face.
 */
class QuickAddComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData = buildData(type, null)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData {
        val launchAdd = PendingIntent.getActivity(
            this, 101, Intent(this, CustomDrinkActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return buildData(request.complicationType, launchAdd)
    }

    private fun buildData(type: ComplicationType, tap: PendingIntent?): ComplicationData {
        val desc = PlainComplicationText.Builder("Add alcohol").build()
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_add)).build()
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(icon, desc)
                .setTapAction(tap)
                .build()

            else -> ShortTextComplicationData.Builder(PlainComplicationText.Builder("+Add").build(), desc)
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
        }
    }
}

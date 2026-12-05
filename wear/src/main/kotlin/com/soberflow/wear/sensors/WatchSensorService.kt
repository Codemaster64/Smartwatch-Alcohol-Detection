package com.soberflow.wear.sensors

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import com.soberflow.shared.model.WatchWindowFeature
import com.soberflow.wear.R
import com.soberflow.wear.data.WearSessionStore
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Foreground Health Service running on the Pixel Watch 3.
 *
 * Uses the two sensors publicly exposed on Wear OS 6/7:
 * 1. Wear OS Health Services MeasureClient -> processed HEART_RATE_BPM
 * 2. SensorManager 50 Hz LINEAR_ACCELERATION & GYROSCOPE -> stationary detection,
 *    gait cadence variance (CV), and rotational micro-tremor (jerk RMS).
 *
 * Summarizes into compact 60-second WatchWindowFeature packets to preserve battery.
 */
class WatchSensorService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START_ACTIVE = "com.soberflow.wear.START_ACTIVE"
        const val ACTION_WIND_DOWN = "com.soberflow.wear.WIND_DOWN"
        private const val CHANNEL_ID = "soberflow_session"
        private const val NOTIF_ID = 4201
        private const val WINDOW_MS = 60_000L
        private const val IMU_PERIOD_US = 20_000 // 50 Hz
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sensorManager: SensorManager
    private var tickerJob: Job? = null
    private var highRateImuEnabled = false

    private val hrBuffer = mutableListOf<Double>()
    private val accelBuffer = mutableListOf<Float>()
    private val stepTimestampsMs = mutableListOf<Long>()
    private val gyroJerkBuffer = mutableListOf<Float>()
    private var lastGyroMag = 0f
    private var lastPeakMs = 0L

    private val baselineSamples = mutableListOf<Double>()
    private var baselineHr: Double? = null

    private val hrCallback = object : MeasureCallback {
        override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {}
        override fun onDataReceived(data: DataPointContainer) {
            val points = data.getData(DataType.HEART_RATE_BPM)
            synchronized(hrBuffer) {
                points.forEach { pt ->
                    if (pt.value in 35.0..220.0) hrBuffer.add(pt.value)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(SensorManager::class.java)
        createNotificationChannel()
        baselineHr = WearSessionStore.getSession(this).baselineHrBpm
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification(intent?.action != ACTION_WIND_DOWN))

        when (intent?.action) {
            ACTION_WIND_DOWN -> {
                unregisterImu()
                ensureHeartRateRegistered()
            }
            else -> {
                ensureHeartRateRegistered()
                registerImu()
            }
        }
        startWindowTicker()
        return START_STICKY
    }

    private fun ensureHeartRateRegistered() {
        val measureClient = HealthServices.getClient(this).measureClient
        measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, hrCallback)
    }

    private fun registerImu() {
        if (highRateImuEnabled) return
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        accel?.let { sensorManager.registerListener(this, it, IMU_PERIOD_US) }
        gyro?.let { sensorManager.registerListener(this, it, IMU_PERIOD_US) }
        highRateImuEnabled = true
    }

    private fun unregisterImu() {
        if (!highRateImuEnabled) return
        sensorManager.unregisterListener(this)
        highRateImuEnabled = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val mag = sqrt(
            event.values[0].pow(2) + event.values[1].pow(2) + event.values[2].pow(2)
        )
        when (event.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                synchronized(accelBuffer) {
                    accelBuffer.add(mag)
                    // Lightweight stride peak detector for walking bouts (300ms Refractory)
                    val nowMs = System.currentTimeMillis()
                    if (mag > 2.2f && (nowMs - lastPeakMs) > 300L) {
                        stepTimestampsMs.add(nowMs)
                        lastPeakMs = nowMs
                    }
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                synchronized(gyroJerkBuffer) {
                    gyroJerkBuffer.add(abs(mag - lastGyroMag))
                    lastGyroMag = mag
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun startWindowTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(WINDOW_MS)
                flushMinuteWindow()
            }
        }
    }

    private fun flushMinuteWindow() {
        val nowMs = System.currentTimeMillis()
        val hrs = synchronized(hrBuffer) { hrBuffer.toList().also { hrBuffer.clear() } }
        val accels = synchronized(accelBuffer) { accelBuffer.toList().also { accelBuffer.clear() } }
        val steps = synchronized(accelBuffer) { stepTimestampsMs.toList().also { stepTimestampsMs.clear() } }
        val jerks = synchronized(gyroJerkBuffer) { gyroJerkBuffer.toList().also { gyroJerkBuffer.clear() } }

        val hrMean = if (hrs.isNotEmpty()) hrs.average() else -1.0
        val hrMin = hrs.minOrNull() ?: -1.0
        val accelVar = variance(accels)
        val isStationary = if (accels.isNotEmpty()) accelVar < 0.12 else true
        val gaitCv = computeGaitCv(steps)
        val jerkRms = rms(jerks)

        // Lock t0 sober baseline from the first 3 stationary windows after session start
        if (baselineHr == null && hrMean > 35.0 && isStationary) {
            baselineSamples.add(hrMean)
            if (baselineSamples.size >= 2) {
                baselineHr = baselineSamples.average()
                val cur = WearSessionStore.getSession(this)
                WearSessionStore.saveSession(this, cur.copy(baselineHrBpm = baselineHr), pushToPhone = true)
            }
        }

        val refBaseline = baselineHr ?: baselineSamples.lastOrNull() ?: hrMean
        val hrDelta = if (hrMean > 35.0 && refBaseline > 35.0) hrMean - refBaseline else 0.0

        val window = WatchWindowFeature(
            timestampMs = nowMs,
            hrBpmMean = hrMean,
            hrBpmMin = hrMin,
            isStationary = isStationary,
            accelVar = accelVar,
            gaitCadenceCv = gaitCv,
            gyroJerkRms = jerkRms,
            hrDeltaVsT0 = hrDelta
        )
        WearSessionStore.appendWindow(this, window)
    }

    private fun variance(values: List<Float>): Double {
        if (values.size < 2) return 0.0
        val mean = values.map { it.toDouble() }.average()
        return values.map { (it - mean).pow(2) }.average()
    }

    private fun rms(values: List<Float>): Double {
        if (values.isEmpty()) return 0.0
        return sqrt(values.map { it.toDouble().pow(2) }.average())
    }

    private fun computeGaitCv(stepTimes: List<Long>): Double {
        if (stepTimes.size < 8) return 0.0
        val intervals = stepTimes.zipWithNext { a, b -> (b - a).toDouble() }
            .filter { it in 320.0..1200.0 }
        if (intervals.size < 6) return 0.0
        val mean = intervals.average()
        val std = sqrt(intervals.map { (it - mean).pow(2) }.average())
        return if (mean > 0.0) std / mean else 0.0
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Active BAC Session", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(activeImu: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bac_gauge)
            .setContentTitle("SoberFlow Session Active")
            .setContentText(if (activeImu) "Monitoring HR + gait" else "Wind-down (low power)")
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        tickerJob?.cancel()
        scope.cancel()
        unregisterImu()
        runCatching {
            HealthServices.getClient(this).measureClient
                .unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, hrCallback)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

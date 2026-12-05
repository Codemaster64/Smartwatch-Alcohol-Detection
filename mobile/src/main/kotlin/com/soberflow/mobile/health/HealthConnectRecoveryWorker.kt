package com.soberflow.mobile.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.soberflow.mobile.data.MobileSessionRepository
import com.soberflow.mobile.data.OvernightRecoveryEntity
import com.soberflow.mobile.data.SoberFlowDatabase
import com.soberflow.mobile.sync.SurfaceSyncManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Lightweight 5-minute decay ticker while a session is active so widgets and
 * Quick Settings tick downward smoothly toward 0.00‰.
 */
class DecayTickerWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        SurfaceSyncManager.refreshPhoneSurfacesOnly(applicationContext)
        return Result.success()
    }
}

/**
 * Next-morning Health Connect backfill worker.
 * Reads overnight SleepSessionRecord, HeartRateRecord, OxygenSaturationRecord, and RespiratoryRateRecord
 * and correlates them with last night's calculated peak promille.
 */
class HealthConnectRecoveryWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val status = HealthConnectClient.getSdkStatus(applicationContext)
        if (status != HealthConnectClient.SDK_AVAILABLE) return Result.success()

        return runCatching {
            val client = HealthConnectClient.getOrCreate(applicationContext)
            val end = Instant.now()
            val start = end.minus(16, ChronoUnit.HOURS)

            val sleeps = client.readRecords(
                ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(start, end))
            ).records
            val lastSleep = sleeps.maxByOrNull { it.endTime } ?: return Result.success()

            val sleepFilter = TimeRangeFilter.between(lastSleep.startTime, lastSleep.endTime)
            val hrs = client.readRecords(ReadRecordsRequest(HeartRateRecord::class, sleepFilter)).records
                .flatMap { it.samples }.map { it.beatsPerMinute.toDouble() }
            val spo2s = client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, sleepFilter)).records
                .map { it.percentage.value }
            val resp = client.readRecords(ReadRecordsRequest(RespiratoryRateRecord::class, sleepFilter)).records
                .map { it.rate }

            val snap = MobileSessionRepository.currentSnapshot(applicationContext, lastSleep.startTime.toEpochMilli())
            val sleepMins = ChronoUnit.MINUTES.between(lastSleep.startTime, lastSleep.endTime).toInt()
            val dateIso = LocalDate.ofInstant(lastSleep.endTime, ZoneId.systemDefault()).toString()

            SoberFlowDatabase.get(applicationContext).dao().upsertRecovery(
                OvernightRecoveryEntity(
                    sleepDateIso = dateIso,
                    peakCalcPromille = snap.peakPromille,
                    sleepRhrBpm = hrs.takeIf { it.isNotEmpty() }?.average(),
                    spo2MinPct = spo2s.minOrNull(),
                    respiratoryRate = resp.takeIf { it.isNotEmpty() }?.average(),
                    sleepMinutes = sleepMins
                )
            )
            Result.success()
        }.getOrElse { Result.retry() }
    }

    companion object {
        suspend fun readLatestWeightKg(context: Context): Double? {
            if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return null
            return runCatching {
                val client = HealthConnectClient.getOrCreate(context)
                val end = Instant.now()
                val start = end.minus(180, ChronoUnit.DAYS)
                client.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.between(start, end)))
                    .records.maxByOrNull { it.time }?.weight?.inKilograms
            }.getOrNull()
        }
    }
}

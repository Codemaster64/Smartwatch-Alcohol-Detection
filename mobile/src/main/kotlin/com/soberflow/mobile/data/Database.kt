package com.soberflow.mobile.data

import android.content.Context
import androidx.room.*

@Entity(tableName = "sensor_windows")
data class SensorWindowEntity(
    @PrimaryKey val tsMs: Long,
    val sessionId: String?,
    val hrBpmMean: Double,
    val hrBpmMin: Double,
    val isStationary: Boolean,
    val accelVar: Double,
    val gaitCadenceCv: Double,
    val gyroJerkRms: Double,
    val hrDeltaVsT0: Double
)

@Entity(tableName = "drink_events")
data class DrinkEventEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val tsMs: Long,
    val label: String,
    val volumeMl: Int,
    val abvPercent: Double,
    val ethanolGrams: Double,
    val stomachState: String,
    val presetId: String?,
    val weightSnapshotKg: Double
)

@Entity(tableName = "calibration_logs")
data class CalibrationLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String?,
    val tsMs: Long,
    val bacPromille: Double,     // Fuel-cell breathalyzer reading in promille (e.g., 0.45)
    val phase: String,           // sober | rising | peak | falling
    val confounderTag: String?   // null | post_workout | caffeine | sick | stress
)

@Entity(tableName = "overnight_recovery")
data class OvernightRecoveryEntity(
    @PrimaryKey val sleepDateIso: String, // YYYY-MM-DD
    val peakCalcPromille: Double,
    val sleepRhrBpm: Double?,
    val spo2MinPct: Double?,
    val respiratoryRate: Double?,
    val sleepMinutes: Int
)

@Dao
interface SoberFlowDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWindow(window: SensorWindowEntity)

    @Query("SELECT * FROM sensor_windows WHERE tsMs >= :sinceMs ORDER BY tsMs ASC")
    suspend fun getWindowsSince(sinceMs: Long): List<SensorWindowEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDrink(drink: DrinkEventEntity)

    @Query("DELETE FROM drink_events WHERE id = :id")
    suspend fun deleteDrinkById(id: String)

    @Query("SELECT * FROM drink_events WHERE tsMs >= :sinceMs ORDER BY tsMs ASC")
    suspend fun getDrinksSince(sinceMs: Long): List<DrinkEventEntity>

    @Query("SELECT * FROM drink_events ORDER BY tsMs DESC LIMIT 100")
    suspend fun getRecentDrinks(): List<DrinkEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCalibration(log: CalibrationLogEntity)

    @Query("SELECT * FROM calibration_logs ORDER BY tsMs DESC LIMIT 200")
    suspend fun getAllCalibrations(): List<CalibrationLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecovery(rec: OvernightRecoveryEntity)

    @Query("SELECT * FROM overnight_recovery ORDER BY sleepDateIso DESC LIMIT 30")
    suspend fun getRecentRecoveries(): List<OvernightRecoveryEntity>
}

@Database(
    entities = [
        SensorWindowEntity::class,
        DrinkEventEntity::class,
        CalibrationLogEntity::class,
        OvernightRecoveryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class SoberFlowDatabase : RoomDatabase() {
    abstract fun dao(): SoberFlowDao

    companion object {
        @Volatile private var INSTANCE: SoberFlowDatabase? = null

        fun get(context: Context): SoberFlowDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                SoberFlowDatabase::class.java,
                "soberflow.db"
            ).build().also { INSTANCE = it }
        }
    }
}

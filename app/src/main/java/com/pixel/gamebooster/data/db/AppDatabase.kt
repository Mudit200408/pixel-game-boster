package com.pixel.gamebooster.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.pixel.gamebooster.data.db.dao.GameProfileDao
import com.pixel.gamebooster.data.db.entity.GameProfileEntity

@Database(
    entities = [GameProfileEntity::class],
    version = 10,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gameProfileDao(): GameProfileDao

    companion object {
        const val DATABASE_NAME = "pixel_game_booster.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN lockBackGesture INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN pauseAirSync INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN restrictBackgroundApps INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN disableNearbyScanning INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN thermalRefreshStepping INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS game_profiles_new (
                        packageName TEXT NOT NULL PRIMARY KEY,
                        customized INTEGER NOT NULL DEFAULT 0,
                        fpsOverride INTEGER NOT NULL DEFAULT 0,
                        lockRefreshRate INTEGER NOT NULL DEFAULT 1,
                        fixedPerformanceMode INTEGER NOT NULL DEFAULT 0,
                        boostRam INTEGER NOT NULL DEFAULT 1,
                        cachedFreezer INTEGER NOT NULL DEFAULT 1,
                        disableAutoBrightness INTEGER NOT NULL DEFAULT 1,
                        disableQuickTap INTEGER NOT NULL DEFAULT 1,
                        lockBackGesture INTEGER NOT NULL DEFAULT 0,
                        interventionMode INTEGER NOT NULL DEFAULT 2,
                        stabilizeWifi INTEGER NOT NULL DEFAULT 1,
                        wifiLowLatency INTEGER NOT NULL DEFAULT 1,
                        wifiSuppressScans INTEGER NOT NULL DEFAULT 1,
                        wifiLockSufficiency INTEGER NOT NULL DEFAULT 1,
                        wifiPreventArp INTEGER NOT NULL DEFAULT 1,
                        disableNearbyScanning INTEGER NOT NULL DEFAULT 0,
                        blockBatterySaver INTEGER NOT NULL DEFAULT 1,
                        pauseAutoSync INTEGER NOT NULL DEFAULT 1,
                        pauseAirSync INTEGER NOT NULL DEFAULT 1,
                        disablePrivateDns INTEGER NOT NULL DEFAULT 1,
                        interruptionMode INTEGER NOT NULL DEFAULT 1,
                        callHandlingMode INTEGER NOT NULL DEFAULT 0,
                        suspendedApps TEXT NOT NULL,
                        restrictBackgroundApps INTEGER NOT NULL DEFAULT 0,
                        lastPlayedTimestamp INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO game_profiles_new (
                        packageName, customized, fpsOverride, lockRefreshRate, fixedPerformanceMode,
                        boostRam, cachedFreezer, disableAutoBrightness, disableQuickTap, lockBackGesture,
                        interventionMode, stabilizeWifi, wifiLowLatency, wifiSuppressScans, wifiLockSufficiency,
                        wifiPreventArp, disableNearbyScanning, blockBatterySaver, pauseAutoSync, pauseAirSync,
                        disablePrivateDns, interruptionMode, callHandlingMode, suspendedApps,
                        restrictBackgroundApps, lastPlayedTimestamp
                    )
                    SELECT
                        packageName, customized, fpsOverride, lockRefreshRate, 0,
                        boostRam, cachedFreezer, disableAutoBrightness, disableQuickTap, lockBackGesture,
                        interventionMode, stabilizeWifi, wifiLowLatency, wifiSuppressScans, wifiLockSufficiency,
                        wifiPreventArp, disableNearbyScanning, blockBatterySaver, pauseAutoSync, pauseAirSync,
                        disablePrivateDns, interruptionMode, callHandlingMode, suspendedApps,
                        restrictBackgroundApps, lastPlayedTimestamp
                    FROM game_profiles
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE game_profiles")
                db.execSQL("ALTER TABLE game_profiles_new RENAME TO game_profiles")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN restrictBackgroundNetwork INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN downscaleEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN downscaleFactor REAL NOT NULL DEFAULT 1.0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN cancelBgDexopt INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE game_profiles ADD COLUMN disableMobileDataAlwaysOn INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

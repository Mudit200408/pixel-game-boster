package com.pixel.gamebooster.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pixel.gamebooster.data.db.AppDatabase
import com.pixel.gamebooster.data.db.entity.GameProfileEntity
import com.pixel.gamebooster.data.repository.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConfigBackupManagerTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun exportAndImport_roundTripsAllPreferenceTypesAndGameProfiles() = runBlocking {
        val prefs = context.getSharedPreferences("backup_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean(SettingsRepository.KEY_PITCH_BLACK, true)
            .putInt(SettingsRepository.KEY_THEME_MODE, 2)
            .putLong("custom_long_key", 1234567890123L)
            .putFloat(SettingsRepository.KEY_DOWNSCALE_FACTOR, 0.85f)
            .putString(SettingsRepository.KEY_OVERLAY_DOUBLE_TAP_ACTION, "SCREENSHOT")
            .putStringSet(SettingsRepository.KEY_SUSPENDED_APPS, setOf("com.instagram.android", "com.google.android.apps.gcs"))
            .putStringSet(SettingsRepository.KEY_APPOPS_APPS, setOf("com.google.android.apps.gcs"))
            .commit()

        val dao = db.gameProfileDao()
        val profile = GameProfileEntity(
            packageName = "com.activision.callofduty.shooter",
            customized = true,
            fpsOverride = 120,
            downscaleEnabled = true,
            downscaleFactor = 0.85f,
            suspendedApps = setOf("com.instagram.android", "com.google.android.apps.gcs"),
            appOpsApps = setOf("com.google.android.apps.gcs"),
            lastPlayedTimestamp = 999_000L,
        )
        dao.upsertProfile(profile)

        val json = ConfigBackupManager.exportToJson(prefs, dao)

        // Wipe prefs and DB before restoring
        prefs.edit().clear().commit()
        dao.deleteAllProfiles()
        assertEquals(0, prefs.all.size)
        assertTrue(dao.getAllProfiles().isEmpty())

        val summary = ConfigBackupManager.importFromJson(json, prefs, dao, repo = null)
        assertEquals(7, summary.preferencesCount)
        assertEquals(1, summary.profilesCount)

        assertEquals(true, prefs.getBoolean(SettingsRepository.KEY_PITCH_BLACK, false))
        assertEquals(2, prefs.getInt(SettingsRepository.KEY_THEME_MODE, 0))
        assertEquals(1234567890123L, prefs.getLong("custom_long_key", 0L))
        assertEquals(0.85f, prefs.getFloat(SettingsRepository.KEY_DOWNSCALE_FACTOR, 1.0f), 0.001f)
        assertEquals("SCREENSHOT", prefs.getString(SettingsRepository.KEY_OVERLAY_DOUBLE_TAP_ACTION, null))
        assertEquals(
            setOf("com.instagram.android", "com.google.android.apps.gcs"),
            prefs.getStringSet(SettingsRepository.KEY_SUSPENDED_APPS, emptySet()),
        )
        assertEquals(
            setOf("com.google.android.apps.gcs"),
            prefs.getStringSet(SettingsRepository.KEY_APPOPS_APPS, emptySet()),
        )

        val restoredProfile = dao.getProfile("com.activision.callofduty.shooter")
        assertEquals(profile, restoredProfile)
    }

    @Test
    fun importFromJson_invalidJson_preservesExistingConfig() = runBlocking {
        val prefs = context.getSharedPreferences("backup_test_invalid_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean(SettingsRepository.KEY_PITCH_BLACK, true).commit()

        val dao = db.gameProfileDao()
        val existing = GameProfileEntity(packageName = "com.example.game", customized = true)
        dao.upsertProfile(existing)

        val result = runCatching {
            ConfigBackupManager.importFromJson("{not valid json", prefs, dao, repo = null)
        }
        assertTrue(result.isFailure)
        assertEquals(true, prefs.getBoolean(SettingsRepository.KEY_PITCH_BLACK, false))
        assertEquals(existing, dao.getProfile("com.example.game"))
    }

    @Test
    fun importFromJson_supportsObfuscatedR8BackupFormat() = runBlocking {
        val prefs = context.getSharedPreferences("backup_test_r8_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dao = db.gameProfileDao()

        val r8Json = """
            {
              "a": 1796887761329,
              "b": {
                "theme_mode": { "a": "int", "c": 0 },
                "overlay_opacity": { "a": "float", "d": 0.40610892 },
                "booster_enabled": { "a": "boolean", "b": true },
                "overlay_double_tap_action": { "a": "string", "e": "purge_ram" },
                "game_packages": { "a": "string_set", "f": ["com.activision.callofduty.shooter", "com.epicgames.portal"] }
              },
              "c": [
                {
                  "appOpsApps": ["com.google.android.googlequicksearchbox"],
                  "customized": true,
                  "downscaleEnabled": true,
                  "downscaleFactor": 0.85,
                  "packageName": "com.activision.callofduty.shooter",
                  "suspendedApps": ["com.instagram.android", "com.google.android.googlequicksearchbox"]
                }
              ]
            }
        """.trimIndent()

        val summary = ConfigBackupManager.importFromJson(r8Json, prefs, dao, repo = null)
        assertEquals(5, summary.preferencesCount)
        assertEquals(1, summary.profilesCount)
        assertEquals(0.40610892f, prefs.getFloat("overlay_opacity", 1.0f), 0.0001f)
        assertEquals("purge_ram", prefs.getString("overlay_double_tap_action", null))
        assertEquals(
            setOf("com.activision.callofduty.shooter", "com.epicgames.portal"),
            prefs.getStringSet("game_packages", emptySet()),
        )
        val restored = dao.getProfile("com.activision.callofduty.shooter")
        assertEquals(setOf("com.google.android.googlequicksearchbox"), restored?.appOpsApps)
        assertEquals(true, restored?.downscaleEnabled)
    }
}

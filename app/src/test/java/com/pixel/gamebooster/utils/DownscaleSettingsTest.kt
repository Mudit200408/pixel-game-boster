package com.pixel.gamebooster.utils

import android.content.SharedPreferences
import com.pixel.gamebooster.data.model.GameProfile
import com.pixel.gamebooster.data.model.toDomain
import com.pixel.gamebooster.data.model.toEntity
import com.pixel.gamebooster.data.repository.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DownscaleSettingsTest {

    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        repository = SettingsRepository(InMemorySharedPreferences())
    }

    @Test
    fun downscaleDefaultsToOffAndMaxScale() {
        assertFalse(repository.isDownscaleEnabled.value)
        assertEquals(1.0f, repository.downscaleFactor.value, 0.001f)

        val defaultProfile = repository.createDefaultEffectiveProfile("com.example.game")
        assertFalse(defaultProfile.downscaleEnabled)
        assertEquals(1.0f, defaultProfile.downscaleFactor, 0.001f)
    }

    @Test
    fun setDownscaleFactorClampsToValidRange() {
        repository.setDownscaleEnabled(true)
        assertTrue(repository.isDownscaleEnabled.value)

        repository.setDownscaleFactor(0.5f)
        assertEquals(0.7f, repository.downscaleFactor.value, 0.001f)

        repository.setDownscaleFactor(1.25f)
        assertEquals(1.0f, repository.downscaleFactor.value, 0.001f)

        repository.setDownscaleFactor(0.85f)
        assertEquals(0.85f, repository.downscaleFactor.value, 0.001f)
    }

    @Test
    fun formatDownscaleArgFormatsAndDisablesCorrectly() {
        assertEquals("disable", GameModeManager.formatDownscaleArg(null))
        assertEquals("disable", GameModeManager.formatDownscaleArg(1.0f))
        assertEquals("disable", GameModeManager.formatDownscaleArg(0.996f))
        assertEquals("0.7", GameModeManager.formatDownscaleArg(0.7f))
        assertEquals("0.7", GameModeManager.formatDownscaleArg(0.5f))
        assertEquals("0.75", GameModeManager.formatDownscaleArg(0.75f))
        assertEquals("0.8", GameModeManager.formatDownscaleArg(0.8f))
        assertEquals("0.85", GameModeManager.formatDownscaleArg(0.85f))
        assertEquals("0.9", GameModeManager.formatDownscaleArg(0.9f))
        assertEquals("0.95", GameModeManager.formatDownscaleArg(0.95f))
    }

    @Test
    fun gameProfileRoundTripsDownscaleFields() {
        val profile = GameProfile(
            packageName = "com.activision.callofduty.shooter",
            customized = true,
            downscaleEnabled = true,
            downscaleFactor = 0.8f,
        )
        val roundTripped = profile.toEntity().toDomain()
        assertTrue(roundTripped.downscaleEnabled)
        assertEquals(0.8f, roundTripped.downscaleFactor, 0.001f)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = this }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v === this) data.remove(k) else data[k] = v
                }
            }
        }
    }
}

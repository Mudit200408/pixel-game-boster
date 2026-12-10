package com.pixel.gamebooster.utils

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.pixel.gamebooster.data.repository.SettingsRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemSettingSnapshotManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        clearState()
    }

    @After
    fun tearDown() {
        clearState()
    }

    private fun clearState() {
        context.getSharedPreferences(SystemSettingSnapshotManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val cr = context.contentResolver
        for (setting in ManagedSettingsRegistry.ALL) {
            setting.namespace.writeLocal(cr, setting.key, null)
        }
    }

    @Test
    fun snapshotAndRestore_unsetKey_deletesKeyOnRestore() {
        val setting = ManagedSettingsRegistry.NEARBY_SCANNING_ENABLED
        assertNull(setting.namespace.read(context.contentResolver, setting.key))

        val applyCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.apply(
            context = context,
            settings = listOf(setting),
            commandRunner = { applyCmds.add(it) },
        )

        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, setting.id))
        assertEquals(
            SystemSettingSnapshotManager.UNSET_SENTINEL,
            SystemSettingSnapshotManager.getSnapshottedValue(context, setting.id),
        )
        assertEquals(listOf("settings put global nearby_scanning_enabled 0"), applyCmds)

        val restoreCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = setOf(setting.id),
            commandRunner = { restoreCmds.add(it) },
        )

        assertEquals(listOf("settings delete global nearby_scanning_enabled"), restoreCmds)
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, setting.id))
        assertTrue(SystemSettingSnapshotManager.getActiveIds(context).isEmpty())
    }

    @Test
    fun allRegistryKeys_snapshotApplyAndRestore_handlesUnsetAndExistingValues() {
        assertEquals(24, ManagedSettingsRegistry.ALL.size)
        val cr = context.contentResolver

        // 1. UNSET -> settings delete for every key
        for (setting in ManagedSettingsRegistry.ALL) {
            clearState()
            val applyCmds = mutableListOf<String>()
            val overrides = if (setting.targetValue == null) mapOf(setting.id to "dns.example.com") else emptyMap()
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(setting),
                overrides = overrides,
                commandRunner = { applyCmds.add(it) },
            )
            assertTrue("Expected ${setting.id} to be snapshotted", SystemSettingSnapshotManager.isSnapshotted(context, setting.id))
            assertEquals(SystemSettingSnapshotManager.UNSET_SENTINEL, SystemSettingSnapshotManager.getSnapshottedValue(context, setting.id))
            assertEquals(1, applyCmds.size)

            val restoreCmds = mutableListOf<String>()
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = setOf(setting.id),
                commandRunner = { restoreCmds.add(it) },
            )
            assertEquals(
                listOf("settings delete ${setting.namespace.cliName} ${setting.key}"),
                restoreCmds,
            )
            assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, setting.id))
        }

        // 2. Existing value -> settings put (with shellQuoteValue for private_dns_specifier)
        for (setting in ManagedSettingsRegistry.ALL) {
            clearState()
            val initial = if (setting.id == "private_dns_specifier") "one.one.one.one" else "42"
            setting.namespace.writeLocal(cr, setting.key, initial)
            val overrides = if (setting.targetValue == null) mapOf(setting.id to "dns.example.com") else emptyMap()
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(setting),
                overrides = overrides,
                commandRunner = {},
            )
            assertEquals(initial, SystemSettingSnapshotManager.getSnapshottedValue(context, setting.id))

            val restoreCmds = mutableListOf<String>()
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = setOf(setting.id),
                commandRunner = { restoreCmds.add(it) },
            )
            val expectedCliVal = if (setting.shellQuoteValue) "'$initial'" else initial
            assertEquals(
                listOf("settings put ${setting.namespace.cliName} ${setting.key} $expectedCliVal"),
                restoreCmds,
            )
        }

        // 3. treatValuesAsUnset (-1 on back gesture scales) -> snapshot UNSET and delete on restore
        for (backSetting in ManagedSettingsRegistry.BACK_GESTURE_GROUP) {
            clearState()
            backSetting.namespace.writeLocal(cr, backSetting.key, "-1")
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(backSetting),
                commandRunner = {},
            )
            assertEquals(SystemSettingSnapshotManager.UNSET_SENTINEL, SystemSettingSnapshotManager.getSnapshottedValue(context, backSetting.id))
            val restoreCmds = mutableListOf<String>()
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = setOf(backSetting.id),
                commandRunner = { restoreCmds.add(it) },
            )
            assertEquals(listOf("settings delete secure ${backSetting.key}"), restoreCmds)
        }
    }

    @Test
    fun snapshotAndRestore_existingValue_putsOriginalValueOnRestore() {
        val setting = ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE
        Settings.System.putString(context.contentResolver, setting.key, "1")

        val applyCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.apply(
            context = context,
            settings = listOf(setting),
            commandRunner = { applyCmds.add(it) },
        )

        assertEquals("0", Settings.System.getString(context.contentResolver, setting.key))
        assertEquals(listOf("settings put system screen_brightness_mode 0"), applyCmds)

        val restoreCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = setOf(setting.id),
            commandRunner = { restoreCmds.add(it) },
        )

        assertEquals("1", Settings.System.getString(context.contentResolver, setting.key))
        assertEquals(listOf("settings put system screen_brightness_mode 1"), restoreCmds)
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, setting.id))
    }

    @Test
    fun doubleSnapshot_isIdempotent_preservesOriginalValue() {
        val setting = ManagedSettingsRegistry.BACK_SCALE_LEFT
        Settings.Secure.putString(context.contentResolver, setting.key, "1.25")

        val applyCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.apply(
            context = context,
            settings = listOf(setting),
            commandRunner = { applyCmds.add(it) },
        )
        assertEquals(listOf("settings put secure back_gesture_inset_scale_left -1"), applyCmds)
        // Simulate shell having applied "-1" on device
        Settings.Secure.putString(context.contentResolver, setting.key, "-1")

        // Second snapshot while system holds "-1" must NOT overwrite original "1.25"
        val second = SystemSettingSnapshotManager.snapshotIfAbsent(context, listOf(setting))
        assertEquals("1.25", second[setting.id])
        assertEquals("1.25", SystemSettingSnapshotManager.getSnapshottedValue(context, setting.id))

        val restoreCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = setOf(setting.id),
            commandRunner = { restoreCmds.add(it) },
        )
        assertEquals(listOf("settings put secure back_gesture_inset_scale_left 1.25"), restoreCmds)
    }

    @Test
    fun privateDns_restoresSpecifierBeforeMode_andHandlesHostnameFallback() {
        Settings.Global.putString(context.contentResolver, "private_dns_mode", "off")
        Settings.Global.putString(context.contentResolver, "private_dns_specifier", "dns.quad9.net")

        SystemSettingSnapshotManager.apply(
            context = context,
            settings = ManagedSettingsRegistry.PRIVATE_DNS_GROUP,
            snapshotOverrides = mapOf(ManagedSettingsRegistry.PRIVATE_DNS_MODE.id to "hostname"),
            commandRunner = {},
        )

        val restoreCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = setOf(
                ManagedSettingsRegistry.PRIVATE_DNS_MODE.id,
                ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id,
            ),
            commandRunner = { restoreCmds.add(it) },
        )

        assertEquals(1, restoreCmds.size)
        val cmd = restoreCmds.single()
        val specIdx = cmd.indexOf("private_dns_specifier 'dns.quad9.net'")
        val modeIdx = cmd.indexOf("private_dns_mode hostname")
        assertTrue("Expected specifier before mode in: $cmd", specIdx in 0 until modeIdx)
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.PRIVATE_DNS_MODE.id))
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id))
    }

    @Test
    fun crashRecovery_restoresLeakedSettings_whenGameModeInactive() {
        assertFalse(GameModeManager.isGameModeActive)
        val prefs = context.getSharedPreferences(SystemSettingSnapshotManager.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("ss_active_ids", setOf("low_power", "wifi_scan_always_enabled", "nearby_scanning_enabled"))
            .putString("ss_val_low_power", "1")
            .putString("ss_val_wifi_scan_always_enabled", "1")
            .putString("ss_val_nearby_scanning_enabled", "UNSET")
            .commit()

        val leakedCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restoreAllLeaked(
            context = context,
            extraTailCommandsForIds = { values ->
                buildList {
                    if (values[ManagedSettingsRegistry.WIFI_SCAN_ALWAYS_ENABLED.id] == "1") {
                        add("cmd wifi set-scan-always-available enabled")
                    }
                    if (values[ManagedSettingsRegistry.LOW_POWER.id] == "1") {
                        add("cmd power set-mode 1")
                    }
                }
            },
            commandRunner = { leakedCmds.add(it) },
        )

        assertEquals(1, leakedCmds.size)
        val cmd = leakedCmds.single()
        assertTrue(cmd.contains("settings put global low_power 1"))
        assertTrue(cmd.contains("settings put global wifi_scan_always_enabled 1"))
        assertTrue(cmd.contains("settings delete global nearby_scanning_enabled"))
        assertTrue(cmd.contains("cmd wifi set-scan-always-available enabled"))
        assertTrue(cmd.contains("cmd power set-mode 1"))
        assertTrue(SystemSettingSnapshotManager.getActiveIds(context).isEmpty())

        // When low_power=0 and wifi_scan_always_enabled=0, conditional tail commands must NOT be emitted
        prefs.edit()
            .putStringSet("ss_active_ids", setOf("low_power", "wifi_scan_always_enabled"))
            .putString("ss_val_low_power", "0")
            .putString("ss_val_wifi_scan_always_enabled", "0")
            .commit()
        val zeroCmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restoreAllLeaked(
            context = context,
            extraTailCommandsForIds = { values ->
                buildList {
                    if (values[ManagedSettingsRegistry.WIFI_SCAN_ALWAYS_ENABLED.id] == "1") {
                        add("cmd wifi set-scan-always-available enabled")
                    }
                    if (values[ManagedSettingsRegistry.LOW_POWER.id] == "1") {
                        add("cmd power set-mode 1")
                    }
                }
            },
            commandRunner = { zeroCmds.add(it) },
        )
        assertEquals(1, zeroCmds.size)
        assertFalse(zeroCmds.single().contains("cmd wifi set-scan-always-available enabled"))
        assertFalse(zeroCmds.single().contains("cmd power set-mode 1"))
    }

    @Test
    fun liveToggles_persistSnapshot_andRestoreProperly() {
        Settings.Global.putString(context.contentResolver, "cached_apps_freezer", "default")
        Settings.Global.putString(context.contentResolver, "private_dns_mode", "hostname")
        Settings.Global.putString(context.contentResolver, "private_dns_specifier", "one.one.one.one")

        GameModeManager.setCachedFreezerLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.CACHED_APPS_FREEZER.id))
        assertEquals("default", SystemSettingSnapshotManager.getSnapshottedValue(context, ManagedSettingsRegistry.CACHED_APPS_FREEZER.id))

        GameModeManager.setWifiSuppressScansLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.WIFI_SCAN_THROTTLE_ENABLED.id))

        GameModeManager.setPrivateDnsBypassLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.PRIVATE_DNS_MODE.id))
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id))

        GameModeManager.setBlockBatterySaverLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.LOW_POWER.id))

        // Without Shizuku in Robolectric, writeLocalOnApplyRestore=false snapshots are preserved for recovery,
        // while writeLocalOnApplyRestore=true (only screen_brightness_mode) clears when WRITE_SETTINGS is granted.
        GameModeManager.setCachedFreezerLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.CACHED_APPS_FREEZER.id))

        GameModeManager.setWifiSuppressScansLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.WIFI_SCAN_THROTTLE_ENABLED.id))

        GameModeManager.setPrivateDnsBypassLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.PRIVATE_DNS_MODE.id))

        GameModeManager.setBlockBatterySaverLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.LOW_POWER.id))

        // Additional live toggles: QuickTap, AutoBrightness, WifiLowLatency, WifiLockSufficiency, BackGestureLock
        Settings.Secure.putString(context.contentResolver, "columbus_enabled", "1")
        Settings.System.putString(context.contentResolver, "screen_brightness_mode", "1")
        Settings.Secure.putString(context.contentResolver, "back_gesture_inset_scale_left", "1.0")
        Settings.Secure.putString(context.contentResolver, "back_gesture_inset_scale_right", "1.0")

        GameModeManager.setQuickTapLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.COLUMBUS_ENABLED.id))

        GameModeManager.setAutoBrightnessDisabledLive(context, true)
        assertEquals("0", Settings.System.getString(context.contentResolver, "screen_brightness_mode"))
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id))

        GameModeManager.setWifiLowLatencyLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.WIFI_POWER_SAVE.id))

        GameModeManager.setWifiLockSufficiencyLive(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.ADAPTIVE_CONNECTIVITY_ENABLED.id))

        GameModeManager.setBackGestureLock(context, true)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_LEFT.id))

        GameModeManager.setQuickTapLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.COLUMBUS_ENABLED.id))

        GameModeManager.setAutoBrightnessDisabledLive(context, false)
        assertEquals("1", Settings.System.getString(context.contentResolver, "screen_brightness_mode"))
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id))

        GameModeManager.setWifiLowLatencyLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.WIFI_POWER_SAVE.id))

        GameModeManager.setWifiLockSufficiencyLive(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.ADAPTIVE_CONNECTIVITY_ENABLED.id))

        GameModeManager.setBackGestureLock(context, false)
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_LEFT.id))

        // Confirm explicit commandRunner clears remaining shell-pending snapshots on success
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = SystemSettingSnapshotManager.getActiveIds(context),
            commandRunner = {},
        )
        assertTrue(SystemSettingSnapshotManager.getActiveIds(context).isEmpty())
    }

    @Test
    fun restoreGameMode_cleansUpMidGameLiveToggles() = runBlocking {
        val repo = SettingsRepository(context)
        repo.setBoosterEnabled(true)
        repo.addGame("com.example.game")
        repo.setDisableAutoBrightness(false)
        repo.setDisableQuickTap(false)
        repo.setLockRefreshRate(false)
        repo.setBoostRam(false)
        repo.setCachedFreezer(false)
        repo.setStabilizeWifi(false)
        repo.setDisablePrivateDns(false)
        repo.setBlockBatterySaver(false)
        repo.setPauseAutoSync(false)
        repo.setPauseAirSync(false)

        Settings.System.putString(context.contentResolver, "screen_brightness_mode", "1")
        Settings.Secure.putString(context.contentResolver, "columbus_enabled", "1")

        GameModeManager.onGameForeground(context, "com.example.game", repo)
        assertTrue(GameModeManager.isGameModeActive)

        // Simulate mid-game live toggles (e.g. brightness slider + quick tap)
        SystemSettingSnapshotManager.snapshotIfAbsent(
            context,
            listOf(ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE),
        )
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        GameModeManager.setQuickTapLive(context, true)

        assertTrue(SystemSettingSnapshotManager.getActiveIds(context).containsAll(listOf("screen_brightness_mode", "columbus_enabled")))

        GameModeManager.restoreGameMode(context, "com.example.game", repo)
        val deadline = System.currentTimeMillis() + 3000L
        while (
            (GameModeManager.isGameModeActive ||
                SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id)) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(25L)
        }

        assertFalse(GameModeManager.isGameModeActive)
        // SCREEN_BRIGHTNESS_MODE (writeLocalOnApplyRestore=true) restores locally and clears;
        // COLUMBUS_ENABLED (writeLocalOnApplyRestore=false) stays pending without Shizuku in Robolectric.
        assertFalse(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id))
        assertEquals("1", Settings.System.getString(context.contentResolver, "screen_brightness_mode"))
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.COLUMBUS_ENABLED.id))
    }

    @Test
    fun legacyMigration_upgradesOldPrefsAndRestores() {
        val prefs = context.getSharedPreferences(SystemSettingSnapshotManager.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("back_gesture_locked", true)
            .putString("back_scale_left", "1.0")
            .putString("back_scale_right", "UNSET")
            .putBoolean("battery_saver_suppressed", true)
            .putInt("low_power_prev", 1)
            .putInt("low_power_trigger_prev", 15)
            .putBoolean("private_dns_bypassed", true)
            .putString("private_dns_mode_prev", null)
            .putString("private_dns_specifier_prev", "dns.google")
            .putBoolean("auto_brightness_disabled", true)
            .putInt("auto_brightness_prev", 1)
            .putBoolean("logd_buffer_bumped", true)
            .putBoolean("display_mode_locked", true)
            .putStringSet("suspended_apps_snapshot", setOf("com.example.app"))
            .commit()

        val cmds = mutableListOf<String>()
        SystemSettingSnapshotManager.restoreAllLeaked(
            context = context,
            extraTailCommandsForIds = { values ->
                if (values[ManagedSettingsRegistry.LOW_POWER.id] == "1") listOf("cmd power set-mode 1") else emptyList()
            },
            commandRunner = { cmds.add(it) },
        )

        val batchCmd = cmds.single()
        assertTrue(batchCmd.contains("settings put secure back_gesture_inset_scale_left 1.0"))
        assertTrue(batchCmd.contains("settings delete secure back_gesture_inset_scale_right"))
        assertTrue(batchCmd.contains("settings put global private_dns_specifier 'dns.google'"))
        assertTrue(batchCmd.contains("settings put global private_dns_mode hostname"))
        assertEquals("1", Settings.System.getString(context.contentResolver, "screen_brightness_mode"))

        // Legacy keys removed, unrelated logd / display / suspended keys preserved
        assertFalse(prefs.contains("back_gesture_locked"))
        assertFalse(prefs.contains("battery_saver_suppressed"))
        assertFalse(prefs.contains("private_dns_bypassed"))
        assertFalse(prefs.contains("auto_brightness_disabled"))
        assertTrue(prefs.getBoolean("logd_buffer_bumped", false))
        assertTrue(prefs.getBoolean("display_mode_locked", false))
        assertEquals(setOf("com.example.app"), prefs.getStringSet("suspended_apps_snapshot", emptySet()))
        assertTrue(cmds.single().contains("cmd power set-mode 1"))
    }

    @Test
    fun managedSettingsRegistry_writeLocalOnApplyRestore_onlyTrueForScreenBrightnessMode() {
        for (setting in ManagedSettingsRegistry.ALL) {
            when (setting.namespace) {
                SettingNamespace.SECURE,
                SettingNamespace.GLOBAL -> assertFalse(
                    "Expected writeLocalOnApplyRestore=false for ${setting.id} (${setting.namespace})",
                    setting.writeLocalOnApplyRestore,
                )
                SettingNamespace.SYSTEM -> if (setting == ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE) {
                    assertTrue(
                        "Expected writeLocalOnApplyRestore=true for SCREEN_BRIGHTNESS_MODE",
                        setting.writeLocalOnApplyRestore,
                    )
                } else {
                    assertFalse(
                        "Expected writeLocalOnApplyRestore=false for ${setting.id}",
                        setting.writeLocalOnApplyRestore,
                    )
                }
            }
        }
    }

    @Test
    fun restoreAllLeaked_whenNoActiveSnapshots_doesNotInvokeCommandRunner() {
        assertTrue(SystemSettingSnapshotManager.getActiveIds(context).isEmpty())
        var invoked = false
        SystemSettingSnapshotManager.restoreAllLeaked(
            context = context,
            commandRunner = { invoked = true },
        )
        assertFalse(invoked)
    }

    @Test
    fun restore_withoutCommandRunnerAndWithoutShizuku_preservesShellPendingSnapshot() {
        val setting = ManagedSettingsRegistry.WIFI_SCAN_ALWAYS_ENABLED
        SystemSettingSnapshotManager.snapshotIfAbsent(context, listOf(setting))
        assertTrue(SystemSettingSnapshotManager.isSnapshotted(context, setting.id))

        SystemSettingSnapshotManager.restore(
            context = context,
            ids = setOf(setting.id),
        )
        // Give ShellUtils's single-thread executor a moment to run and fail without Shizuku
        Thread.sleep(100L)

        assertTrue(
            "Snapshot for shell-only setting should remain pending when Shizuku command fails",
            SystemSettingSnapshotManager.isSnapshotted(context, setting.id),
        )
    }
}

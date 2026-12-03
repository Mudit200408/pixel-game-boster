package com.pixel.gamebooster.utils

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log

enum class SettingNamespace(val cliName: String) {
    GLOBAL("global"),
    SECURE("secure"),
    SYSTEM("system"),
    ;

    fun read(cr: ContentResolver, key: String): String? =
        runCatching {
            when (this) {
                GLOBAL -> Settings.Global.getString(cr, key)
                SECURE -> Settings.Secure.getString(cr, key)
                SYSTEM -> Settings.System.getString(cr, key)
            }
        }.getOrNull()

    fun writeLocal(cr: ContentResolver, key: String, value: String?): Boolean =
        runCatching {
            when (this) {
                GLOBAL -> Settings.Global.putString(cr, key, value)
                SECURE -> Settings.Secure.putString(cr, key, value)
                SYSTEM -> Settings.System.putString(cr, key, value)
            }
        }.getOrDefault(false)
}

data class ManagedSetting(
    val id: String,
    val namespace: SettingNamespace,
    val key: String,
    val targetValue: String?,
    val treatValuesAsUnset: Set<String> = emptySet(),
    val writeLocalOnApplyRestore: Boolean = false,
    val shellQuoteValue: Boolean = false,
)

object ManagedSettingsRegistry {
    val SCREEN_BRIGHTNESS_MODE = ManagedSetting(
        id = "screen_brightness_mode",
        namespace = SettingNamespace.SYSTEM,
        key = Settings.System.SCREEN_BRIGHTNESS_MODE,
        targetValue = "0",
        writeLocalOnApplyRestore = true,
    )

    val COLUMBUS_ENABLED = ManagedSetting(
        id = "columbus_enabled",
        namespace = SettingNamespace.SECURE,
        key = "columbus_enabled",
        targetValue = "0",
        writeLocalOnApplyRestore = false,
    )

    val BACK_SCALE_LEFT = ManagedSetting(
        id = "back_scale_left",
        namespace = SettingNamespace.SECURE,
        key = "back_gesture_inset_scale_left",
        targetValue = "-1",
        treatValuesAsUnset = setOf("-1"),
        writeLocalOnApplyRestore = false,
    )

    val BACK_SCALE_RIGHT = ManagedSetting(
        id = "back_scale_right",
        namespace = SettingNamespace.SECURE,
        key = "back_gesture_inset_scale_right",
        targetValue = "-1",
        treatValuesAsUnset = setOf("-1"),
        writeLocalOnApplyRestore = false,
    )

    val CACHED_APPS_FREEZER = ManagedSetting(
        id = "cached_apps_freezer",
        namespace = SettingNamespace.GLOBAL,
        key = "cached_apps_freezer",
        targetValue = "enabled",
    )

    val WIFI_POWER_SAVE = ManagedSetting(
        id = "wifi_power_save",
        namespace = SettingNamespace.GLOBAL,
        key = "wifi_power_save",
        targetValue = "0",
    )

    val WIFI_SCAN_ALWAYS_ENABLED = ManagedSetting(
        id = "wifi_scan_always_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "wifi_scan_always_enabled",
        targetValue = "0",
    )

    val BLE_SCAN_ALWAYS_ENABLED = ManagedSetting(
        id = "ble_scan_always_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "ble_scan_always_enabled",
        targetValue = "0",
    )

    val WIFI_SCAN_THROTTLE_ENABLED = ManagedSetting(
        id = "wifi_scan_throttle_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "wifi_scan_throttle_enabled",
        targetValue = "1",
    )

    val WIFI_WAKEUP_ENABLED = ManagedSetting(
        id = "wifi_wakeup_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "wifi_wakeup_enabled",
        targetValue = "0",
    )

    val WIFI_NETWORKS_AVAILABLE_NOTIFICATION_ON = ManagedSetting(
        id = "wifi_networks_available_notification_on",
        namespace = SettingNamespace.GLOBAL,
        key = "wifi_networks_available_notification_on",
        targetValue = "0",
    )

    val ADAPTIVE_CONNECTIVITY_ENABLED = ManagedSetting(
        id = "adaptive_connectivity_enabled",
        namespace = SettingNamespace.SECURE,
        key = "adaptive_connectivity_enabled",
        targetValue = "0",
    )

    val NETWORK_RECOMMENDATIONS_ENABLED = ManagedSetting(
        id = "network_recommendations_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "network_recommendations_enabled",
        targetValue = "0",
    )

    val NETWORK_AVOID_BAD_WIFI = ManagedSetting(
        id = "network_avoid_bad_wifi",
        namespace = SettingNamespace.GLOBAL,
        key = "network_avoid_bad_wifi",
        targetValue = "0",
    )

    val MOBILE_DATA_ALWAYS_ON = ManagedSetting(
        id = "mobile_data_always_on",
        namespace = SettingNamespace.GLOBAL,
        key = "mobile_data_always_on",
        targetValue = "0",
    )

    val NEARBY_SCANNING_ENABLED = ManagedSetting(
        id = "nearby_scanning_enabled",
        namespace = SettingNamespace.GLOBAL,
        key = "nearby_scanning_enabled",
        targetValue = "0",
    )

    val PRIVATE_DNS_SPECIFIER = ManagedSetting(
        id = "private_dns_specifier",
        namespace = SettingNamespace.GLOBAL,
        key = "private_dns_specifier",
        targetValue = null,
        treatValuesAsUnset = setOf(""),
        writeLocalOnApplyRestore = false,
        shellQuoteValue = true,
    )

    val PRIVATE_DNS_MODE = ManagedSetting(
        id = "private_dns_mode",
        namespace = SettingNamespace.GLOBAL,
        key = "private_dns_mode",
        targetValue = "off",
        writeLocalOnApplyRestore = false,
    )

    val LOW_POWER_TRIGGER_LEVEL = ManagedSetting(
        id = "low_power_trigger_level",
        namespace = SettingNamespace.GLOBAL,
        key = "low_power_trigger_level",
        targetValue = "0",
    )

    val LOW_POWER = ManagedSetting(
        id = "low_power",
        namespace = SettingNamespace.GLOBAL,
        key = "low_power",
        targetValue = "0",
    )

    val SYS_MIN_REFRESH_RATE = ManagedSetting(
        id = "sys_min_refresh_rate",
        namespace = SettingNamespace.SYSTEM,
        key = "min_refresh_rate",
        targetValue = "120",
    )

    val SYS_PEAK_REFRESH_RATE = ManagedSetting(
        id = "sys_peak_refresh_rate",
        namespace = SettingNamespace.SYSTEM,
        key = "peak_refresh_rate",
        targetValue = "120",
    )

    val GLOBAL_MIN_REFRESH_RATE = ManagedSetting(
        id = "global_min_refresh_rate",
        namespace = SettingNamespace.GLOBAL,
        key = "min_refresh_rate",
        targetValue = "120",
    )

    val GLOBAL_PEAK_REFRESH_RATE = ManagedSetting(
        id = "global_peak_refresh_rate",
        namespace = SettingNamespace.GLOBAL,
        key = "peak_refresh_rate",
        targetValue = "120",
    )

    val REFRESH_RATE_GROUP = listOf(
        SYS_MIN_REFRESH_RATE,
        SYS_PEAK_REFRESH_RATE,
        GLOBAL_MIN_REFRESH_RATE,
        GLOBAL_PEAK_REFRESH_RATE,
    )

    val BACK_GESTURE_GROUP = listOf(BACK_SCALE_LEFT, BACK_SCALE_RIGHT)
    val WIFI_LOW_LATENCY_GROUP = listOf(WIFI_POWER_SAVE)
    val WIFI_SUPPRESS_SCANS_GROUP = listOf(
        WIFI_SCAN_ALWAYS_ENABLED,
        BLE_SCAN_ALWAYS_ENABLED,
        WIFI_SCAN_THROTTLE_ENABLED,
        WIFI_WAKEUP_ENABLED,
        WIFI_NETWORKS_AVAILABLE_NOTIFICATION_ON,
    )
    val WIFI_LOCK_SUFFICIENCY_GROUP = listOf(
        ADAPTIVE_CONNECTIVITY_ENABLED,
        NETWORK_RECOMMENDATIONS_ENABLED,
        NETWORK_AVOID_BAD_WIFI,
    )
    val PRIVATE_DNS_GROUP = listOf(PRIVATE_DNS_SPECIFIER, PRIVATE_DNS_MODE)
    val BATTERY_SAVER_GROUP = listOf(LOW_POWER_TRIGGER_LEVEL, LOW_POWER)

    val ALL: List<ManagedSetting> = listOf(
        SCREEN_BRIGHTNESS_MODE,
        COLUMBUS_ENABLED,
        BACK_SCALE_LEFT,
        BACK_SCALE_RIGHT,
        CACHED_APPS_FREEZER,
        WIFI_POWER_SAVE,
        WIFI_SCAN_ALWAYS_ENABLED,
        BLE_SCAN_ALWAYS_ENABLED,
        WIFI_SCAN_THROTTLE_ENABLED,
        WIFI_WAKEUP_ENABLED,
        WIFI_NETWORKS_AVAILABLE_NOTIFICATION_ON,
        ADAPTIVE_CONNECTIVITY_ENABLED,
        NETWORK_RECOMMENDATIONS_ENABLED,
        NETWORK_AVOID_BAD_WIFI,
        MOBILE_DATA_ALWAYS_ON,
        NEARBY_SCANNING_ENABLED,
        PRIVATE_DNS_SPECIFIER,
        PRIVATE_DNS_MODE,
        LOW_POWER_TRIGGER_LEVEL,
        LOW_POWER,
        SYS_MIN_REFRESH_RATE,
        SYS_PEAK_REFRESH_RATE,
        GLOBAL_MIN_REFRESH_RATE,
        GLOBAL_PEAK_REFRESH_RATE,
    )

    private val byId: Map<String, ManagedSetting> = ALL.associateBy { it.id }

    fun findById(id: String): ManagedSetting? = byId[id]
}

object SystemSettingSnapshotManager {
    private const val TAG = "PixelGameBooster:Settings"

    const val PREFS_NAME = "pixel_game_booster_system_snapshot"
    const val UNSET_SENTINEL = "UNSET"

    private const val KEY_ACTIVE_IDS = "ss_active_ids"
    private const val KEY_VAL_PREFIX = "ss_val_"

    // Legacy keys migrated by migrateLegacySnapshots()
    private const val LEGACY_BACK_GESTURE_LOCKED = "back_gesture_locked"
    private const val LEGACY_BACK_SCALE_LEFT = "back_scale_left"
    private const val LEGACY_BACK_SCALE_RIGHT = "back_scale_right"
    private const val LEGACY_BATTERY_SAVER_SUPPRESSED = "battery_saver_suppressed"
    private const val LEGACY_LOW_POWER_PREV = "low_power_prev"
    private const val LEGACY_LOW_POWER_TRIGGER_PREV = "low_power_trigger_prev"
    private const val LEGACY_PRIVATE_DNS_BYPASSED = "private_dns_bypassed"
    private const val LEGACY_PRIVATE_DNS_MODE_PREV = "private_dns_mode_prev"
    private const val LEGACY_PRIVATE_DNS_SPECIFIER_PREV = "private_dns_specifier_prev"
    private const val LEGACY_AUTO_BRIGHTNESS_DISABLED = "auto_brightness_disabled"
    private const val LEGACY_AUTO_BRIGHTNESS_PREV = "auto_brightness_prev"

    private val lock = Any()

    private fun getPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"

    private fun formatCliValue(setting: ManagedSetting, value: String): String =
        if (setting.shellQuoteValue) shellQuote(value) else value

    fun snapshotIfAbsent(
        context: Context,
        settings: List<ManagedSetting>,
        snapshotOverrides: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        if (settings.isEmpty()) return emptyMap()
        val cr = context.contentResolver
        synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toMutableSet() ?: mutableSetOf()
            var editor: SharedPreferences.Editor? = null
            val result = LinkedHashMap<String, String>(settings.size)

            for (setting in settings) {
                val valKey = "$KEY_VAL_PREFIX${setting.id}"
                if (activeIds.contains(setting.id) && prefs.contains(valKey)) {
                    result[setting.id] = prefs.getString(valKey, UNSET_SENTINEL) ?: UNSET_SENTINEL
                    continue
                }
                val rawValue = snapshotOverrides[setting.id] ?: setting.namespace.read(cr, setting.key)
                val stored = if (rawValue == null || setting.treatValuesAsUnset.contains(rawValue)) {
                    UNSET_SENTINEL
                } else {
                    rawValue
                }
                activeIds.add(setting.id)
                result[setting.id] = stored
                val ed = editor ?: prefs.edit().also { editor = it }
                ed.putString(valKey, stored)
            }

            editor?.putStringSet(KEY_ACTIVE_IDS, activeIds.toSet())?.apply()
            return result
        }
    }

    fun buildApplyCommands(
        context: Context,
        settings: List<ManagedSetting>,
        overrides: Map<String, String> = emptyMap(),
    ): List<String> {
        val cmds = mutableListOf<String>()
        for (setting in settings) {
            val target = overrides[setting.id] ?: setting.targetValue ?: continue
            cmds.add("settings put ${setting.namespace.cliName} ${setting.key} ${formatCliValue(setting, target)}")
        }
        return cmds
    }

    fun buildRestoreCommands(
        context: Context,
        ids: Set<String>,
    ): List<String> {
        if (ids.isEmpty()) return emptyList()
        val orderedIds = orderIdsForRestore(ids)
        val snapshotValues = synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
            orderedIds.mapNotNull { id ->
                val setting = ManagedSettingsRegistry.findById(id) ?: return@mapNotNull null
                if (!activeIds.contains(id)) return@mapNotNull null
                val stored = prefs.getString("$KEY_VAL_PREFIX$id", UNSET_SENTINEL) ?: UNSET_SENTINEL
                setting to stored
            }
        }
        return snapshotValues.map { (setting, stored) ->
            if (stored == UNSET_SENTINEL || setting.treatValuesAsUnset.contains(stored)) {
                "settings delete ${setting.namespace.cliName} ${setting.key}"
            } else {
                "settings put ${setting.namespace.cliName} ${setting.key} ${formatCliValue(setting, stored)}"
            }
        }
    }

    fun apply(
        context: Context,
        settings: List<ManagedSetting>,
        overrides: Map<String, String> = emptyMap(),
        extraTailCommands: List<String> = emptyList(),
        snapshotOverrides: Map<String, String> = emptyMap(),
        commandRunner: (String) -> Unit = { ShellUtils.runCommand(context, it) },
    ): Map<String, String> {
        if (settings.isEmpty() && extraTailCommands.isEmpty()) return emptyMap()
        val snapshots = snapshotIfAbsent(context, settings, snapshotOverrides)

        val cr = context.contentResolver
        val canWriteSystem = Settings.System.canWrite(context)
        for (setting in settings) {
            if (!setting.writeLocalOnApplyRestore) continue
            if (setting.namespace == SettingNamespace.SYSTEM && !canWriteSystem) continue
            val target = overrides[setting.id] ?: setting.targetValue ?: continue
            setting.namespace.writeLocal(cr, setting.key, target)
        }

        val cmds = buildApplyCommands(context, settings, overrides) + extraTailCommands
        if (cmds.isNotEmpty()) {
            commandRunner(cmds.joinToString(" && "))
        }
        return snapshots
    }

    fun restore(
        context: Context,
        ids: Set<String>,
        extraHeadCommands: List<String> = emptyList(),
        extraTailCommands: List<String> = emptyList(),
        commandRunner: ((String) -> Unit)? = null,
    ) {
        if (ids.isEmpty() && extraHeadCommands.isEmpty() && extraTailCommands.isEmpty()) return

        val orderedIds = orderIdsForRestore(ids)
        val toRestore: List<Pair<ManagedSetting, String>> = synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
            orderedIds.mapNotNull { id ->
                if (!activeIds.contains(id)) return@mapNotNull null
                val stored = prefs.getString("$KEY_VAL_PREFIX$id", UNSET_SENTINEL) ?: UNSET_SENTINEL
                val setting = ManagedSettingsRegistry.findById(id) ?: return@mapNotNull null
                setting to stored
            }
        }

        val cr = context.contentResolver
        val canWriteSystem = Settings.System.canWrite(context)
        val restoreCmds = mutableListOf<String>()
        val locallyClearedIds = mutableSetOf<String>()
        val shellPendingIds = mutableSetOf<String>()

        for ((setting, stored) in toRestore) {
            val isUnset = stored == UNSET_SENTINEL || setting.treatValuesAsUnset.contains(stored)
            val localOk = if (setting.writeLocalOnApplyRestore &&
                (setting.namespace != SettingNamespace.SYSTEM || canWriteSystem)
            ) {
                setting.namespace.writeLocal(cr, setting.key, if (isUnset) null else stored)
            } else {
                false
            }
            if (localOk || commandRunner != null) {
                locallyClearedIds.add(setting.id)
            } else {
                shellPendingIds.add(setting.id)
            }
            if (isUnset) {
                restoreCmds.add("settings delete ${setting.namespace.cliName} ${setting.key}")
            } else {
                restoreCmds.add("settings put ${setting.namespace.cliName} ${setting.key} ${formatCliValue(setting, stored)}")
            }
        }

        if (locallyClearedIds.isNotEmpty()) {
            removeSnapshotIds(context, locallyClearedIds)
        }

        val allCmds = extraHeadCommands + restoreCmds + extraTailCommands
        if (allCmds.isNotEmpty()) {
            val joined = allCmds.joinToString(" && ")
            if (commandRunner != null) {
                commandRunner(joined)
            } else {
                ShellUtils.runCommand(context, joined) { success ->
                    if (success && shellPendingIds.isNotEmpty()) {
                        removeSnapshotIds(context, shellPendingIds)
                    }
                }
            }
        } else if (shellPendingIds.isNotEmpty()) {
            removeSnapshotIds(context, shellPendingIds)
        }
    }

    private fun removeSnapshotIds(context: Context, idsToRemove: Set<String>) {
        if (idsToRemove.isEmpty()) return
        synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toMutableSet() ?: mutableSetOf()
            var editor: SharedPreferences.Editor? = null
            for (id in idsToRemove) {
                activeIds.remove(id)
                val valKey = "$KEY_VAL_PREFIX$id"
                if (prefs.contains(valKey)) {
                    editor = (editor ?: prefs.edit()).remove(valKey)
                }
            }
            val ed = editor ?: prefs.edit()
            if (activeIds.isEmpty()) {
                ed.remove(KEY_ACTIVE_IDS)
            } else {
                ed.putStringSet(KEY_ACTIVE_IDS, activeIds.toSet())
            }
            ed.apply()
        }
    }

    fun restoreAllLeaked(
        context: Context,
        extraTailCommandsForIds: (Map<String, String>) -> List<String> = { emptyList() },
        commandRunner: ((String) -> Unit)? = null,
    ) {
        migrateLegacySnapshots(context)
        if (GameModeManager.isGameModeActive) return

        val leakedValues: Map<String, String> = synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
            activeIds.associateWith { id ->
                prefs.getString("$KEY_VAL_PREFIX$id", UNSET_SENTINEL) ?: UNSET_SENTINEL
            }
        }
        if (leakedValues.isEmpty()) return

        Log.w(TAG, "Detected ${leakedValues.size} dangling setting snapshot(s): ${leakedValues.keys}. Recovering...")
        val extraTail = extraTailCommandsForIds(leakedValues)
        restore(
            context = context,
            ids = leakedValues.keys,
            extraTailCommands = extraTail,
            commandRunner = commandRunner,
        )
    }

    fun migrateLegacySnapshots(context: Context) {
        synchronized(lock) {
            val prefs = getPrefs(context)
            val hasBack = prefs.getBoolean(LEGACY_BACK_GESTURE_LOCKED, false)
            val hasBattery = prefs.getBoolean(LEGACY_BATTERY_SAVER_SUPPRESSED, false)
            val hasDns = prefs.getBoolean(LEGACY_PRIVATE_DNS_BYPASSED, false)
            val hasBrightness = prefs.getBoolean(LEGACY_AUTO_BRIGHTNESS_DISABLED, false)

            val hasAnyLegacyKey = hasBack || hasBattery || hasDns || hasBrightness ||
                prefs.contains(LEGACY_BACK_GESTURE_LOCKED) ||
                prefs.contains(LEGACY_BATTERY_SAVER_SUPPRESSED) ||
                prefs.contains(LEGACY_PRIVATE_DNS_BYPASSED) ||
                prefs.contains(LEGACY_AUTO_BRIGHTNESS_DISABLED)
            if (!hasAnyLegacyKey) return

            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toMutableSet() ?: mutableSetOf()
            val editor = prefs.edit()

            fun putIfAbsent(id: String, value: String) {
                val valKey = "$KEY_VAL_PREFIX$id"
                if (!activeIds.contains(id) || !prefs.contains(valKey)) {
                    activeIds.add(id)
                    editor.putString(valKey, value)
                }
            }

            if (hasBack) {
                val left = prefs.getString(LEGACY_BACK_SCALE_LEFT, null)
                val right = prefs.getString(LEGACY_BACK_SCALE_RIGHT, null)
                putIfAbsent(
                    ManagedSettingsRegistry.BACK_SCALE_LEFT.id,
                    if (left == null || left == "-1") UNSET_SENTINEL else left,
                )
                putIfAbsent(
                    ManagedSettingsRegistry.BACK_SCALE_RIGHT.id,
                    if (right == null || right == "-1") UNSET_SENTINEL else right,
                )
            }
            editor.remove(LEGACY_BACK_GESTURE_LOCKED)
                .remove(LEGACY_BACK_SCALE_LEFT)
                .remove(LEGACY_BACK_SCALE_RIGHT)

            if (hasBattery) {
                val prevLowPower = prefs.getInt(LEGACY_LOW_POWER_PREV, 0)
                val prevTrigger = prefs.getInt(LEGACY_LOW_POWER_TRIGGER_PREV, 0)
                putIfAbsent(ManagedSettingsRegistry.LOW_POWER.id, prevLowPower.toString())
                putIfAbsent(ManagedSettingsRegistry.LOW_POWER_TRIGGER_LEVEL.id, prevTrigger.toString())
            }
            editor.remove(LEGACY_BATTERY_SAVER_SUPPRESSED)
                .remove(LEGACY_LOW_POWER_PREV)
                .remove(LEGACY_LOW_POWER_TRIGGER_PREV)

            if (hasDns) {
                val prevMode = prefs.getString(LEGACY_PRIVATE_DNS_MODE_PREV, null)
                val prevSpecifier = prefs.getString(LEGACY_PRIVATE_DNS_SPECIFIER_PREV, null)
                val resolvedMode = when {
                    !prevMode.isNullOrEmpty() && prevMode != "off" -> prevMode
                    !prevSpecifier.isNullOrEmpty() -> "hostname"
                    else -> null
                }
                if (!prevSpecifier.isNullOrEmpty()) {
                    putIfAbsent(ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id, prevSpecifier)
                }
                if (resolvedMode != null) {
                    putIfAbsent(ManagedSettingsRegistry.PRIVATE_DNS_MODE.id, resolvedMode)
                }
            }
            editor.remove(LEGACY_PRIVATE_DNS_BYPASSED)
                .remove(LEGACY_PRIVATE_DNS_MODE_PREV)
                .remove(LEGACY_PRIVATE_DNS_SPECIFIER_PREV)

            if (hasBrightness) {
                val prevBrightness = prefs.getInt(
                    LEGACY_AUTO_BRIGHTNESS_PREV,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
                )
                putIfAbsent(ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id, prevBrightness.toString())
            }
            editor.remove(LEGACY_AUTO_BRIGHTNESS_DISABLED)
                .remove(LEGACY_AUTO_BRIGHTNESS_PREV)

            if (activeIds.isNotEmpty()) {
                editor.putStringSet(KEY_ACTIVE_IDS, activeIds.toSet())
            }
            editor.apply()
        }
    }

    fun getActiveIds(context: Context): Set<String> =
        synchronized(lock) {
            getPrefs(context).getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
        }

    fun isSnapshotted(context: Context, id: String): Boolean =
        synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
            activeIds.contains(id) && prefs.contains("$KEY_VAL_PREFIX$id")
        }

    fun getSnapshottedValue(context: Context, id: String): String? =
        synchronized(lock) {
            val prefs = getPrefs(context)
            val activeIds = prefs.getStringSet(KEY_ACTIVE_IDS, null)?.toSet().orEmpty()
            if (!activeIds.contains(id)) return null
            prefs.getString("$KEY_VAL_PREFIX$id", null)
        }

    private fun orderIdsForRestore(ids: Set<String>): List<String> {
        val specifierId = ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id
        val modeId = ManagedSettingsRegistry.PRIVATE_DNS_MODE.id
        if (!ids.contains(specifierId) || !ids.contains(modeId)) {
            return ids.toList()
        }
        // Always restore private_dns_specifier before private_dns_mode
        return buildList(ids.size) {
            add(specifierId)
            for (id in ids) {
                if (id != specifierId && id != modeId) add(id)
            }
            add(modeId)
        }
    }
}

package com.pixel.gamebooster.utils

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.diagnostics.SessionDiagnosticsManager
import com.pixel.gamebooster.interruption.DNDManager
import com.pixel.gamebooster.overlay.GameOverlayManager
import com.pixel.gamebooster.services.AppDetectionService
import com.pixel.gamebooster.services.GameBoosterAccessibilityService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

object GameModeManager {
    private const val TAG = "PixelGameBooster:Manager"

    @Volatile
    var isGameModeActive: Boolean = false
        private set

    @Volatile
    var activeGamePackage: String? = null
        private set

    private var snapshottedAutoSync: Boolean? = null

    @Volatile
    var isBackGestureLocked: Boolean = false
        private set

    private var didLockDisplayPreferredMode = false
    private var didApplyGameIntervention = false
    private var didEnableFixedPerformanceMode = false
    private var didLockWifiNetworkSelection = false
    private var didDisableIpReachDisconnect = false
    private var didDisableAirSync = false

    private var activeGameSuspendedApps: Set<String> = emptySet()
    private var activeGameRestrictedBgApps: Set<String> = emptySet()

    private var wifiHighPerfLock: WifiManager.WifiLock? = null
    private var wifiLowLatencyLock: WifiManager.WifiLock? = null

    private var batterySaverReceiver: BroadcastReceiver? = null
    private var mobileDataNetworkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var notifiedBattery20 = false
    private var notifiedBattery10 = false
    private var notifiedBattery5 = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val transitionDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gamebooster-transition").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val transitionMutex = Mutex()
    private var pendingRestoreJob: Job? = null
    private var gameWakeLock: PowerManager.WakeLock? = null

    private suspend fun awaitPendingShellQueue(context: Context) {
        val deferred = CompletableDeferred<Unit>()
        ShellUtils.runCommand(context, ":") { deferred.complete(Unit) }
        deferred.await()
    }

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"

    private data class SystemServiceRule(
        val key: String,
        val suspendCmd: String,
        val restoreCmd: String,
    )

    private val systemServiceRules = listOf(
        SystemServiceRule(
            key = "com.google.android.aicore",
            suspendCmd = "pm disable-user --user 0 com.google.android.aicore",
            restoreCmd = "pm enable com.google.android.aicore",
        ),
        SystemServiceRule(
            key = "com.google.android.apps.turbo",
            suspendCmd = "pm disable-user --user 0 com.google.android.apps.turbo && pm disable-user --user 0 com.google.android.turboadapter",
            restoreCmd = "pm enable com.google.android.apps.turbo && pm enable com.google.android.turboadapter",
        ),
        SystemServiceRule(
            key = "com.google.android.settings.intelligence",
            suspendCmd = "pm disable-user --user 0 com.google.android.settings.intelligence",
            restoreCmd = "pm enable com.google.android.settings.intelligence",
        ),
        SystemServiceRule(
            key = "com.google.android.apps.scone",
            suspendCmd = "pm disable-user --user 0 com.google.android.apps.scone",
            restoreCmd = "pm enable com.google.android.apps.scone",
        ),
        SystemServiceRule(
            key = "com.google.android.apps.carrier.carrierwifi",
            suspendCmd = "cmd package suspend --user 0 com.google.android.apps.carrier.carrierwifi && am force-stop com.google.android.apps.carrier.carrierwifi",
            restoreCmd = "cmd package unsuspend --user 0 com.google.android.apps.carrier.carrierwifi && cmd package unstop --user 0 com.google.android.apps.carrier.carrierwifi",
        ),
        SystemServiceRule(
            key = "com.google.android.projection.gearhead",
            suspendCmd = "cmd package suspend --user 0 com.google.android.projection.gearhead && am force-stop com.google.android.projection.gearhead",
            restoreCmd = "cmd package unsuspend --user 0 com.google.android.projection.gearhead && cmd package unstop --user 0 com.google.android.projection.gearhead",
        ),
        SystemServiceRule(
            key = "com.google.android.as",
            suspendCmd = "pm disable-user --user 0 com.google.android.as",
            restoreCmd = "pm enable com.google.android.as",
        ),
        SystemServiceRule(
            key = "com.google.android.apps.privacy.wildlife",
            suspendCmd = "pm disable-user --user 0 com.google.android.apps.privacy.wildlife",
            restoreCmd = "pm enable com.google.android.apps.privacy.wildlife",
        ),
    )

    private fun buildSystemServiceCommands(services: Set<String>, suspend: Boolean): List<String> {
        return systemServiceRules.mapNotNull { rule ->
            if (services.contains(rule.key)) {
                if (suspend) rule.suspendCmd else rule.restoreCmd
            } else {
                null
            }
        }
    }

    private const val AIRSYNC_PACKAGE = "com.sameerasw.airsync"
    private const val AIRSYNC_ACTION_PAUSE = "com.sameerasw.airsync.action.PAUSE_SYNC"
    private const val AIRSYNC_ACTION_RESUME = "com.sameerasw.airsync.action.RESUME_SYNC"
    private const val AIRSYNC_EXTRA_TOKEN = "token"

    private const val PREFS_NAME = SystemSettingSnapshotManager.PREFS_NAME
    private const val KEY_DISPLAY_MODE_LOCKED = "display_mode_locked"
    private const val KEY_SUSPENDED_APPS = "suspended_apps_snapshot"
    private const val KEY_SUSPENDED_SERVICES = "suspended_services_snapshot"
    private const val KEY_RESTRICTED_BG_APPS = "restricted_bg_apps_snapshot"
    private const val KEY_INTERVENED_GAME_PKG = "intervened_game_pkg"
    private const val KEY_INTERVENED_GAME_PREV_MODE = "intervened_game_prev_mode"
    private const val KEY_WIFI_NETWORK_SELECTION_LOCKED = "wifi_network_selection_locked"
    private const val KEY_IPREACH_PREV_ENABLED = "ipreach_prev_enabled"
    private const val KEY_AUTO_SYNC_PREV = "auto_sync_prev"
    private const val KEY_AIRSYNC_PAUSED = "airsync_paused"
    private const val KEY_NETPOLICY_PREV_RESTRICTED = "netpolicy_prev_restricted"
    private const val KEY_NETPOLICY_ADDED_WHITELIST_UIDS = "netpolicy_added_whitelist_uids"
    private const val KEY_STANDBY_BUCKETS_SNAPSHOT = "standby_buckets_snapshot"
    private const val KEY_FIXED_PERF_MODE_ACTIVE = "fixed_perf_mode_active"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun persistDisplayModeSnapshot(context: Context) {
        getPrefs(context).edit().putBoolean(KEY_DISPLAY_MODE_LOCKED, true).apply()
    }

    private fun clearDisplayModeSnapshot(context: Context) {
        getPrefs(context).edit().remove(KEY_DISPLAY_MODE_LOCKED).apply()
    }

    private fun persistSuspendedPackagesSnapshot(
        context: Context,
        apps: Set<String>,
        services: Set<String>,
        restrictedBgApps: Set<String>,
    ) {
        getPrefs(context).edit()
            .putStringSet(KEY_SUSPENDED_APPS, apps.toSet())
            .putStringSet(KEY_SUSPENDED_SERVICES, services.toSet())
            .putStringSet(KEY_RESTRICTED_BG_APPS, restrictedBgApps.toSet())
            .apply()
    }

    private fun clearSuspendedPackagesSnapshot(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_SUSPENDED_APPS)
            .remove(KEY_SUSPENDED_SERVICES)
            .remove(KEY_RESTRICTED_BG_APPS)
            .remove(KEY_STANDBY_BUCKETS_SNAPSHOT)
            .apply()
    }

    private fun bucketIntToName(bucket: Int): String? = when (bucket) {
        10 -> "active"
        20 -> "working_set"
        30 -> "frequent"
        40 -> "rare"
        45 -> "restricted"
        else -> null
    }

    private fun readStandbyBucketsSnapshot(context: Context): Map<String, Int> {
        val raw = getPrefs(context).getStringSet(KEY_STANDBY_BUCKETS_SNAPSHOT, emptySet()).orEmpty()
        return raw.mapNotNull { entry ->
            val idx = entry.lastIndexOf(':')
            if (idx <= 0 || idx >= entry.lastIndex) return@mapNotNull null
            val pkg = entry.substring(0, idx)
            val bucket = entry.substring(idx + 1).toIntOrNull() ?: return@mapNotNull null
            pkg to bucket
        }.toMap()
    }

    private fun buildStandbyBucketRestoreCommands(context: Context): List<String> {
        return readStandbyBucketsSnapshot(context).mapNotNull { (pkg, bucket) ->
            val name = bucketIntToName(bucket) ?: return@mapNotNull null
            "am set-standby-bucket ${shellQuote(pkg)} $name"
        }
    }

    private fun snapshotAndRestrictStandbyBuckets(context: Context, packages: Set<String>): List<String> {
        if (packages.isEmpty()) return emptyList()
        val existing = readStandbyBucketsSnapshot(context).toMutableMap()
        val missing = packages.filter { it !in existing }
        if (missing.isNotEmpty()) {
            val queryCmd = missing.joinToString("; ") { pkg ->
                val q = shellQuote(pkg)
                "echo $q=\$(am get-standby-bucket $q 2>/dev/null)"
            }
            val output = ShellUtils.runCommandWithOutput(context, queryCmd)
            output?.lineSequence()?.forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val pkg = line.substring(0, eq).trim()
                    val bucket = line.substring(eq + 1).trim().toIntOrNull()
                    if (bucket != null && bucket in 10..40) {
                        existing[pkg] = bucket
                    }
                }
            }
            if (existing.isNotEmpty()) {
                val encoded = existing.entries.mapTo(mutableSetOf()) { (k, v) -> "$k:$v" }
                getPrefs(context).edit().putStringSet(KEY_STANDBY_BUCKETS_SNAPSHOT, encoded).apply()
            }
        }
        return existing.keys
            .filter { it in packages }
            .map { pkg -> "am set-standby-bucket ${shellQuote(pkg)} restricted" }
    }

    private fun buildRestoreTailCommands(snapshottedValues: Map<String, String>): List<String> {
        val cmds = mutableListOf<String>()
        if (snapshottedValues[ManagedSettingsRegistry.WIFI_SCAN_ALWAYS_ENABLED.id] == "1") {
            cmds.add("cmd wifi set-scan-always-available enabled")
        }
        if (snapshottedValues[ManagedSettingsRegistry.LOW_POWER.id] == "1") {
            cmds.add("cmd power set-mode 1")
        }
        return cmds
    }

    fun isBackGestureSystemLocked(context: Context): Boolean {
        if (isBackGestureLocked) return true
        val left = runCatching {
            Settings.Secure.getString(context.contentResolver, "back_gesture_inset_scale_left")
        }.getOrNull()
        val right = runCatching {
            Settings.Secure.getString(context.contentResolver, "back_gesture_inset_scale_right")
        }.getOrNull()
        return left == "-1" || right == "-1"
    }

    fun recoverLeakedBackGestureLock(context: Context) {
        val wasPersistedLocked = SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_LEFT.id) ||
            SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_RIGHT.id)
        val isSysLocked = isBackGestureSystemLocked(context)

        if ((wasPersistedLocked || isSysLocked) && !isGameModeActive) {
            Log.w(
                TAG,
                "Detected dangling back gesture lock state (persisted=$wasPersistedLocked, sysLocked=$isSysLocked). Recovering...",
            )
            restoreBackGestureLock(context)
        }
    }

    fun recoverLeakedDisplayMode(context: Context) {
        val prefs = getPrefs(context)
        if (prefs.getBoolean(KEY_DISPLAY_MODE_LOCKED, false) && !isGameModeActive) {
            Log.w(TAG, "Detected dangling display preferred mode lock. Recovering...")
            RefreshRateUtils.resetPreferredDisplayMode(context) { success ->
                if (success) clearDisplayModeSnapshot(context)
            }
        }
    }

    fun recoverLeakedSuspendedPackages(context: Context) {
        val prefs = getPrefs(context)
        val apps = prefs.getStringSet(KEY_SUSPENDED_APPS, emptySet())?.toSet().orEmpty()
        val services = prefs.getStringSet(KEY_SUSPENDED_SERVICES, emptySet())?.toSet().orEmpty()
        val restrictedBgApps = prefs.getStringSet(KEY_RESTRICTED_BG_APPS, emptySet())?.toSet().orEmpty()
        val standbyBucketRestoreCmds = buildStandbyBucketRestoreCommands(context)
        if ((apps.isNotEmpty() || services.isNotEmpty() || restrictedBgApps.isNotEmpty() || standbyBucketRestoreCmds.isNotEmpty()) && !isGameModeActive) {
            Log.w(TAG, "Detected dangling suspended apps/services (${apps.size} apps, ${services.size} services, ${restrictedBgApps.size} bg-restricted). Recovering...")
            val cmds = mutableListOf<String>()
            apps.forEach { pkg ->
                val q = shellQuote(pkg)
                cmds.add("cmd package unsuspend --user 0 $q")
                cmds.add("cmd package unstop --user 0 $q")
            }
            restrictedBgApps.forEach { pkg ->
                cmds.add("cmd appops set ${shellQuote(pkg)} RUN_ANY_IN_BACKGROUND allow")
            }
            cmds.addAll(standbyBucketRestoreCmds)
            cmds.addAll(buildSystemServiceCommands(services, suspend = false))
            if (cmds.isNotEmpty()) {
                ShellUtils.runCommand(context, "${cmds.joinToString("; ")}; true") { success ->
                    if (success) clearSuspendedPackagesSnapshot(context)
                }
            } else {
                clearSuspendedPackagesSnapshot(context)
            }
        }
    }

    fun recoverLeakedGameIntervention(context: Context) {
        val prefs = getPrefs(context)
        val pkg = prefs.getString(KEY_INTERVENED_GAME_PKG, null) ?: return
        if (isGameModeActive) return
        val prevMode = prefs.getString(KEY_INTERVENED_GAME_PREV_MODE, "standard") ?: "standard"
        Log.w(TAG, "Detected dangling game intervention ($pkg, prevMode=$prevMode). Recovering...")
        val qPkg = shellQuote(pkg)
        ShellUtils.runCommand(context, "cmd game reset $qPkg; cmd game mode $prevMode $qPkg; true") { success ->
            if (success) {
                prefs.edit().remove(KEY_INTERVENED_GAME_PKG).remove(KEY_INTERVENED_GAME_PREV_MODE).apply()
            }
        }
    }

    fun recoverLeakedWifiCli(context: Context) {
        if (isGameModeActive) return
        val prefs = getPrefs(context)
        val netSelectionLocked = prefs.getBoolean(KEY_WIFI_NETWORK_SELECTION_LOCKED, false)
        val hasIpreach = prefs.contains(KEY_IPREACH_PREV_ENABLED)
        if (!netSelectionLocked && !hasIpreach) return

        val cmds = mutableListOf<String>()
        if (netSelectionLocked) {
            cmds.add("cmd wifi set-network-selection-config enabled enabled -a 0")
        }
        if (hasIpreach && prefs.getBoolean(KEY_IPREACH_PREV_ENABLED, true)) {
            cmds.add("cmd wifi set-ipreach-disconnect enabled")
        }
        if (cmds.isNotEmpty()) {
            ShellUtils.runCommand(context, cmds.joinToString(" && ")) { success ->
                if (success) {
                    prefs.edit().remove(KEY_WIFI_NETWORK_SELECTION_LOCKED).remove(KEY_IPREACH_PREV_ENABLED).apply()
                }
            }
        } else {
            prefs.edit().remove(KEY_WIFI_NETWORK_SELECTION_LOCKED).remove(KEY_IPREACH_PREV_ENABLED).apply()
        }
    }

    fun recoverLeakedAutoSync(context: Context) {
        if (isGameModeActive) return
        val prefs = getPrefs(context)
        if (!prefs.contains(KEY_AUTO_SYNC_PREV)) return
        val prevSync = prefs.getBoolean(KEY_AUTO_SYNC_PREV, true)
        runCatching {
            ContentResolver.setMasterSyncAutomatically(prevSync)
        }
        prefs.edit().remove(KEY_AUTO_SYNC_PREV).apply()
    }

    fun recoverLeakedAirSync(context: Context) {
        if (isGameModeActive) return
        val prefs = getPrefs(context)
        if (!prefs.getBoolean(KEY_AIRSYNC_PAUSED, false)) return
        resumeAirSync(context)
    }

    fun recoverLeakedNetPolicy(context: Context) {
        if (isGameModeActive) return
        val prefs = getPrefs(context)
        if (!prefs.contains(KEY_NETPOLICY_PREV_RESTRICTED) &&
            prefs.getStringSet(KEY_NETPOLICY_ADDED_WHITELIST_UIDS, null).isNullOrEmpty()
        ) {
            return
        }
        restoreNetPolicyRestriction(context)
    }

    fun recoverLeakedFixedPerformanceMode(context: Context) {
        if (isGameModeActive) return
        val prefs = getPrefs(context)
        if (!prefs.getBoolean(KEY_FIXED_PERF_MODE_ACTIVE, false)) return
        Log.w(TAG, "Detected dangling fixed performance mode. Recovering...")
        setFixedPerformanceMode(context, enabled = false)
    }

    private fun setFixedPerformanceMode(context: Context, enabled: Boolean) {
        val prefs = getPrefs(context)
        if (enabled) {
            prefs.edit().putBoolean(KEY_FIXED_PERF_MODE_ACTIVE, true).apply()
            didEnableFixedPerformanceMode = true
            ShellUtils.runCommand(context, "cmd power set-fixed-performance-mode-enabled true")
        } else {
            didEnableFixedPerformanceMode = false
            ShellUtils.runCommand(context, "cmd power set-fixed-performance-mode-enabled false") { success ->
                if (success) {
                    prefs.edit().remove(KEY_FIXED_PERF_MODE_ACTIVE).apply()
                }
            }
        }
    }

    private suspend fun setFixedPerformanceModeSuspend(context: Context, enabled: Boolean) {
        val prefs = getPrefs(context)
        if (enabled) {
            prefs.edit().putBoolean(KEY_FIXED_PERF_MODE_ACTIVE, true).apply()
            didEnableFixedPerformanceMode = true
            ShellUtils.execute("cmd power set-fixed-performance-mode-enabled true")
        } else {
            didEnableFixedPerformanceMode = false
            val success = ShellUtils.execute("cmd power set-fixed-performance-mode-enabled false")
            if (success) {
                prefs.edit().remove(KEY_FIXED_PERF_MODE_ACTIVE).apply()
            }
        }
    }

    private fun prepareNetPolicyApplyCommand(context: Context, gamePackage: String): Pair<String, List<String>>? {
        val prefs = getPrefs(context)
        if (!prefs.contains(KEY_NETPOLICY_PREV_RESTRICTED)) {
            val out = ShellUtils.runCommandWithOutput(context, "cmd netpolicy get restrict-background")
            if (out == null) {
                Log.w(TAG, "Skipping netpolicy restrict-background: could not read prior state")
                return null
            }
            val prevRestricted = out.contains("enabled", ignoreCase = true)
            prefs.edit().putBoolean(KEY_NETPOLICY_PREV_RESTRICTED, prevRestricted).apply()
        }

        val existingWhitelistOut = ShellUtils.runCommandWithOutput(
            context,
            "cmd netpolicy list restrict-background-whitelist",
        )
        val existingUids = existingWhitelistOut
            ?.split(Regex("\\s+"))
            ?.filter { it.all(Char::isDigit) && it.isNotEmpty() }
            ?.toSet()
            .orEmpty()

        val targetUids = buildSet {
            add(context.applicationInfo.uid.toString())
            runCatching {
                context.packageManager.getPackageUid(gamePackage, 0).toString()
            }.getOrNull()?.let { add(it) }
        }
        val uidsToAdd = targetUids.filter { it !in existingUids }
        if (uidsToAdd.isNotEmpty()) {
            val prevAdded = prefs.getStringSet(KEY_NETPOLICY_ADDED_WHITELIST_UIDS, emptySet())
                ?.toMutableSet()
                ?: mutableSetOf()
            prevAdded.addAll(uidsToAdd)
            prefs.edit().putStringSet(KEY_NETPOLICY_ADDED_WHITELIST_UIDS, prevAdded).apply()
        }

        val cmds = buildList {
            uidsToAdd.forEach { uid ->
                add("cmd netpolicy add restrict-background-whitelist $uid")
            }
            add("cmd netpolicy set restrict-background true")
        }
        return cmds.joinToString("; ") to uidsToAdd
    }

    private suspend fun applyNetPolicyRestrictionSuspend(context: Context, gamePackage: String) {
        val prepared = prepareNetPolicyApplyCommand(context, gamePackage) ?: return
        val (cmd, uidsToAdd) = prepared
        if (ShellUtils.hasShizukuPermission()) {
            ShellUtils.execute(cmd)
            Log.d(TAG, "Applied netpolicy restrict-background=true (whitelisted=$uidsToAdd)")
        }
    }

    private fun prepareNetPolicyRestore(context: Context): Triple<String, Boolean, Set<String>>? {
        val prefs = getPrefs(context)
        val hasPrev = prefs.contains(KEY_NETPOLICY_PREV_RESTRICTED)
        val prevRestricted = prefs.getBoolean(KEY_NETPOLICY_PREV_RESTRICTED, false)
        val addedUids = prefs.getStringSet(KEY_NETPOLICY_ADDED_WHITELIST_UIDS, emptySet())
            ?.toSet()
            .orEmpty()
        if (!hasPrev && addedUids.isEmpty()) return null

        val cmds = buildList {
            if (hasPrev) {
                add("cmd netpolicy set restrict-background $prevRestricted")
            }
            addedUids.forEach { uid ->
                add("cmd netpolicy remove restrict-background-whitelist $uid")
            }
        }
        return Triple(cmds.joinToString("; "), prevRestricted, addedUids)
    }

    private fun restoreNetPolicyRestriction(context: Context) {
        val prepared = prepareNetPolicyRestore(context) ?: return
        val (cmd, prevRestricted, addedUids) = prepared
        if (ShellUtils.hasShizukuPermission()) {
            val prefs = getPrefs(context)
            ShellUtils.runCommand(context, cmd) { success ->
                if (success) {
                    prefs.edit()
                        .remove(KEY_NETPOLICY_PREV_RESTRICTED)
                        .remove(KEY_NETPOLICY_ADDED_WHITELIST_UIDS)
                        .apply()
                    Log.d(TAG, "Restored netpolicy restrict-background=$prevRestricted (removed whitelist=$addedUids)")
                }
            }
        }
    }

    private suspend fun restoreNetPolicyRestrictionSuspend(context: Context) {
        val prepared = prepareNetPolicyRestore(context) ?: return
        val (cmd, prevRestricted, addedUids) = prepared
        if (ShellUtils.hasShizukuPermission()) {
            val prefs = getPrefs(context)
            val success = ShellUtils.execute(cmd)
            if (success) {
                prefs.edit()
                    .remove(KEY_NETPOLICY_PREV_RESTRICTED)
                    .remove(KEY_NETPOLICY_ADDED_WHITELIST_UIDS)
                    .apply()
                Log.d(TAG, "Restored netpolicy restrict-background=$prevRestricted (removed whitelist=$addedUids)")
            }
        }
    }

    fun init(context: Context) {
        if (isGameModeActive || activeGamePackage != null) {
            Log.d(TAG, "Skipping init() recovery: game mode is active for $activeGamePackage")
            return
        }
        DNDManager.recoverLeakedDndState(context)
        SystemSettingSnapshotManager.restoreAllLeaked(
            context = context,
            extraTailCommandsForIds = ::buildRestoreTailCommands,
        )
        recoverLeakedBackGestureLock(context)
        recoverLeakedDisplayMode(context)
        recoverLeakedGameIntervention(context)
        recoverLeakedWifiCli(context)
        recoverLeakedAutoSync(context)
        recoverLeakedAirSync(context)
        recoverLeakedNetPolicy(context)
        recoverLeakedFixedPerformanceMode(context)
        recoverLeakedSuspendedPackages(context)
        runCatching { SessionDiagnosticsManager.recoverLeakedLogdBuffer(context) }
    }

    fun onGameForeground(context: Context, packageName: String, repo: SettingsRepository) {
        if (!repo.isBoosterEnabled.value) return
        if (!GameDetectionUtils.isGame(context, packageName, repo.gameApps.value)) return

        if (repo.isOverlayEnabled.value && PermissionHelper.hasOverlayPermission(context)) {
            ContextCompat.getMainExecutor(context).execute {
                GameOverlayManager.show(context, packageName, repo)
            }
        }

        pendingRestoreJob?.cancel()
        pendingRestoreJob = null

        runCatching {
            if (repo.isSessionDiagnosticsEnabled.value) {
                SessionDiagnosticsManager.onGameSessionStart(context, packageName, repo)
            }
        }

        if (isGameModeActive && activeGamePackage == packageName) return

        activeGamePackage = packageName
        isGameModeActive = true
        Log.d(TAG, "Entering Game Mode for $packageName")

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null) {
            runCatching {
                if (gameWakeLock == null) {
                    @Suppress("DEPRECATION")
                    gameWakeLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                        "pixelgamebooster:game_mode_wake_lock",
                    ).apply {
                        setReferenceCounted(false)
                    }
                }
                gameWakeLock?.acquire(2 * 60 * 60 * 1000L) // Safety timeout: 2 hours max
                Log.d(TAG, "Acquired game mode screen wake lock")
            }
        }

        scope.launch(transitionDispatcher) {
            transitionMutex.withLock {
            if (!isGameModeActive || activeGamePackage != packageName) return@withLock
            val profile = try {
                repo.getEffectiveProfile(packageName)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load effective profile for $packageName", e)
                repo.createDefaultEffectiveProfile(packageName)
            }

            // 0. Interruption Policy (DND)
            if (profile.interruptionMode != 0) {
                try {
                    DNDManager.applyInterruptionPolicy(context, true)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to apply interruption policy for $packageName", e)
                }
            }

            // 1. Auto-Brightness: Fast-path ContentResolver write with shell fallback
            if (profile.disableAutoBrightness) {
                try {
                    val snapshots = SystemSettingSnapshotManager.apply(
                        context = context,
                        settings = listOf(ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE),
                    )
                    Log.d(TAG, "Disabled Auto Brightness (prev=${snapshots[ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id]})")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed auto-brightness toggle", e)
                }
            }

            // 2. Quick Tap (Columbus): Fast-path ContentResolver write with shell fallback
            if (profile.disableQuickTap) {
                try {
                    val currentColumbus = ManagedSettingsRegistry.COLUMBUS_ENABLED.namespace.read(
                        context.contentResolver,
                        ManagedSettingsRegistry.COLUMBUS_ENABLED.key,
                    )
                    if (currentColumbus == "1") {
                        SystemSettingSnapshotManager.apply(
                            context = context,
                            settings = listOf(ManagedSettingsRegistry.COLUMBUS_ENABLED),
                        )
                        Log.d(TAG, "Disabled Quick Tap (columbus_enabled=0)")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed quick tap disable", e)
                }
            }

            // 2b. Edge Back-Gesture Lock
            if (profile.lockBackGesture) {
                setBackGestureLock(context, true)
            } else if (isBackGestureLocked) {
                restoreBackGestureLock(context)
            }

            // 3. Refresh Rate Lock (highest supported refresh rate)
            if (profile.lockRefreshRate) {
                try {
                    val maxSupportedHz = RefreshRateUtils.getMaxSupportedRefreshRate(context)
                    RefreshRateUtils.applyFixedRefreshRate(context, maxSupportedHz.toFloat())
                    RefreshRateUtils.lockPreferredDisplayMode(context, maxSupportedHz)
                    didLockDisplayPreferredMode = true
                    persistDisplayModeSnapshot(context)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed refresh rate lock", e)
                }
            } else if (didLockDisplayPreferredMode || ManagedSettingsRegistry.REFRESH_RATE_GROUP.any { SystemSettingSnapshotManager.isSnapshotted(context, it.id) }) {
                try {
                    RefreshRateUtils.restoreRefreshRate(context, includePreferredDisplayReset = didLockDisplayPreferredMode)
                    didLockDisplayPreferredMode = false
                    clearDisplayModeSnapshot(context)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed refresh rate unlock on game switch", e)
                }
            }

            // 4. Memory Purge
            if (profile.boostRam) {
                ShellUtils.execute("am kill-all")
            }

            // 4b. Cancel active background ART/dexopt compilation
            if (profile.cancelBgDexopt) {
                ShellUtils.execute("cmd package bg-dexopt-job --cancel")
            }

            // 5. Kernel Cached Apps Freezer
            if (profile.cachedFreezer) {
                SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = listOf(ManagedSettingsRegistry.CACHED_APPS_FREEZER),
                )
            }

            // 6. Freeze user-selected background apps (Force Stop + Suspend or AppOps) and freeze system services
            val suspendCmds = prepareAppSuspension(
                context = context,
                gamePackage = packageName,
                apps = profile.suspendedApps,
                appOpsApps = profile.appOpsApps,
                services = repo.suspendedServices.value,
            )
            if (suspendCmds.isNotEmpty()) {
                ShellUtils.execute(suspendCmds.joinToString("; "))
            }

            // 8. Game Manager intervention + Fixed Performance Mode (opt-in under Performance mode)
            val effectiveDownscale = if (profile.downscaleEnabled && profile.downscaleFactor < 0.995f) {
                profile.downscaleFactor
            } else {
                null
            }
            applyGameInterventionSuspend(
                context = context,
                packageName = packageName,
                mode = profile.interventionMode,
                fps = profile.fpsOverride,
                downscaleFactor = effectiveDownscale,
            )
            didApplyGameIntervention = true
            val fixedPerfRequested = profile.interventionMode == 2 && profile.fixedPerformanceMode
            if (fixedPerfRequested) {
                setFixedPerformanceModeSuspend(context, enabled = true)
            } else if (didEnableFixedPerformanceMode || getPrefs(context).getBoolean(KEY_FIXED_PERF_MODE_ACTIVE, false)) {
                setFixedPerformanceModeSuspend(context, enabled = false)
            }

            // 9. Wi-Fi Latency Stabilization & Dual WifiLocks
            if (!profile.stabilizeWifi || !profile.wifiLowLatency) {
                wifiHighPerfLock?.let { runCatching { if (it.isHeld) it.release() } }
                wifiHighPerfLock = null
                wifiLowLatencyLock?.let { runCatching { if (it.isHeld) it.release() } }
                wifiLowLatencyLock = null
            }
            if (profile.stabilizeWifi) {
                try {
                    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val wifiSettings = mutableListOf<ManagedSetting>()
                    val wifiTailCmds = mutableListOf<String>()

                    // 9a. Low-Latency Wi-Fi lock & power save bypass
                    if (profile.wifiLowLatency) {
                        if (wifiHighPerfLock == null) {
                            @Suppress("DEPRECATION")
                            val highPerf = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PixelGameBooster:HighPerf")
                            highPerf?.setReferenceCounted(false)
                            highPerf?.acquire()
                            wifiHighPerfLock = highPerf
                        }
                        if (wifiLowLatencyLock == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val lowLatency = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "PixelGameBooster:LowLatency")
                            lowLatency?.setReferenceCounted(false)
                            lowLatency?.acquire()
                            wifiLowLatencyLock = lowLatency
                        }
                        wifiSettings.addAll(ManagedSettingsRegistry.WIFI_LOW_LATENCY_GROUP)
                    }

                    // 9b. Suppress background Wi-Fi and BLE scans
                    if (profile.wifiSuppressScans) {
                        wifiSettings.addAll(ManagedSettingsRegistry.WIFI_SUPPRESS_SCANS_GROUP)
                        wifiTailCmds.add("cmd wifi set-scan-always-available disabled")
                    }

                    // 9c. Lock network sufficiency & disable network scoring ping churn
                    if (profile.wifiLockSufficiency) {
                        wifiSettings.addAll(ManagedSettingsRegistry.WIFI_LOCK_SUFFICIENCY_GROUP)
                        wifiTailCmds.add("cmd wifi set-network-selection-config enabled enabled -a 0")
                        didLockWifiNetworkSelection = true
                        getPrefs(context).edit().putBoolean(KEY_WIFI_NETWORK_SELECTION_LOCKED, true).apply()
                    }

                    // 9d. Prevent ARP disconnects
                    if (profile.wifiPreventArp) {
                        val prefs = getPrefs(context)
                        if (!prefs.contains(KEY_IPREACH_PREV_ENABLED)) {
                            val out = ShellUtils.runCommandWithOutput(context, "cmd wifi get-ipreach-disconnect")
                            val prevEnabled = out == null || !out.contains("false", ignoreCase = true)
                            prefs.edit().putBoolean(KEY_IPREACH_PREV_ENABLED, prevEnabled).apply()
                        }
                        wifiTailCmds.add("cmd wifi set-ipreach-disconnect disabled")
                        didDisableIpReachDisconnect = true
                    }

                    SystemSettingSnapshotManager.apply(
                        context = context,
                        settings = wifiSettings,
                        extraTailCommands = wifiTailCmds,
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed Wi-Fi stabilization", e)
                }
            }

            // 9d-2. Restrict background network via Data Saver (opt-in)
            if (profile.restrictBackgroundNetwork) {
                try {
                    applyNetPolicyRestrictionSuspend(context, packageName)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed netpolicy background restriction", e)
                }
            } else if (getPrefs(context).contains(KEY_NETPOLICY_PREV_RESTRICTED)) {
                restoreNetPolicyRestrictionSuspend(context)
            }

            // 9e. Disable Nearby device scanning (Google Play Services NearbyMediums)
            if (profile.disableNearbyScanning) {
                try {
                    SystemSettingSnapshotManager.apply(
                        context = context,
                        settings = listOf(ManagedSettingsRegistry.NEARBY_SCANNING_ENABLED),
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to disable nearby scanning", e)
                }
            }

            // 9f. Disable mobile_data_always_on while on Wi-Fi (opt-in, independent of stabilizeWifi)
            if (profile.disableMobileDataAlwaysOn) {
                registerMobileDataNetworkCallback(context)
                if (isWifiConnected(context)) {
                    try {
                        SystemSettingSnapshotManager.apply(
                            context = context,
                            settings = listOf(ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON),
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to disable mobile_data_always_on", e)
                    }
                } else if (SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON.id)) {
                    SystemSettingSnapshotManager.restore(
                        context = context,
                        ids = setOf(ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON.id),
                    )
                }
            } else {
                unregisterMobileDataNetworkCallback(context)
                if (SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON.id)) {
                    SystemSettingSnapshotManager.restore(
                        context = context,
                        ids = setOf(ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON.id),
                    )
                }
            }

            // 10. Disable Private DNS (DoT) while gaming to avoid DNS query latency stalls
            if (profile.disablePrivateDns) {
                try {
                    applyPrivateDnsBypass(context)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to disable private DNS", e)
                }
            }

            // 11. Battery Saver Suppress & Continuous Defensive Receiver
            if (profile.blockBatterySaver) {
                try {
                    notifiedBattery20 = false
                    notifiedBattery10 = false
                    notifiedBattery5 = false

                    SystemSettingSnapshotManager.apply(
                        context = context,
                        settings = ManagedSettingsRegistry.BATTERY_SAVER_GROUP,
                        extraTailCommands = listOf("cmd power set-mode 0"),
                    )

                    if (batterySaverReceiver == null) {
                        val filter = IntentFilter().apply {
                            addAction(Intent.ACTION_BATTERY_CHANGED)
                            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                        }
                        val receiver = object : BroadcastReceiver() {
                            override fun onReceive(c: Context?, intent: Intent?) {
                                if (!isGameModeActive) return
                                when (intent?.action) {
                                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                                        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                                        if (pm?.isPowerSaveMode == true) {
                                            ShellUtils.runCommand(
                                                context,
                                                "settings put global low_power 0 && cmd power set-mode 0",
                                            )
                                        }
                                    }
                                    Intent.ACTION_BATTERY_CHANGED -> {
                                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                                        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                                            status == BatteryManager.BATTERY_STATUS_FULL
                                        if (isCharging) {
                                            notifiedBattery20 = false
                                            notifiedBattery10 = false
                                            notifiedBattery5 = false
                                        } else if (level >= 0 && scale > 0) {
                                            val pct = (level * 100) / scale
                                            if (pct > 20) {
                                                notifiedBattery20 = false
                                                notifiedBattery10 = false
                                                notifiedBattery5 = false
                                            } else if (pct in 11..20 && !notifiedBattery20) {
                                                notifiedBattery20 = true
                                                showToast(context, context.getString(R.string.game_mode_battery_low_20))
                                            } else if (pct in 6..10 && !notifiedBattery10) {
                                                notifiedBattery10 = true
                                                showToast(context, context.getString(R.string.game_mode_battery_low_10))
                                            } else if (pct in 1..5 && !notifiedBattery5) {
                                                notifiedBattery5 = true
                                                showToast(context, context.getString(R.string.game_mode_battery_low_5))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ContextCompat.registerReceiver(
                            context.applicationContext,
                            receiver,
                            filter,
                            ContextCompat.RECEIVER_NOT_EXPORTED,
                        )
                        batterySaverReceiver = receiver
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to suppress battery saver", e)
                }
            } else {
                batterySaverReceiver?.let {
                    runCatching { context.applicationContext.unregisterReceiver(it) }
                }
                batterySaverReceiver = null
            }

            // 12. Pause Master Auto-Sync
            if (profile.pauseAutoSync) {
                try {
                    val sync = ContentResolver.getMasterSyncAutomatically()
                    if (snapshottedAutoSync == null) snapshottedAutoSync = sync
                    val prefs = getPrefs(context)
                    if (!prefs.contains(KEY_AUTO_SYNC_PREV)) {
                        prefs.edit().putBoolean(KEY_AUTO_SYNC_PREV, sync).apply()
                    }
                    if (sync) ContentResolver.setMasterSyncAutomatically(false)
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException pausing auto-sync", e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed auto-sync pause", e)
                }
            }

            // 12b. Pause AirSync background sync & WebDAV transfers
            if (profile.pauseAirSync) {
                pauseAirSync(context)
            }

            awaitPendingShellQueue(context)
            }
            if (isGameModeActive && activeGamePackage == packageName) {
                withContext(Dispatchers.Main) {
                    if (repo.isGameModeToastEnabled.value) {
                        Toast.makeText(context, context.getString(R.string.game_mode_toast_activated), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    internal fun formatDownscaleArg(downscaleFactor: Float?): String {
        if (downscaleFactor == null || downscaleFactor >= 0.995f) return "disable"
        val clamped = downscaleFactor.coerceIn(0.7f, 0.99f)
        return String.format(java.util.Locale.US, "%.2f", clamped).trimEnd('0').trimEnd('.')
    }

    private fun buildGameInterventionCommand(
        context: Context,
        packageName: String,
        mode: Int,
        fps: Int = 0,
        downscaleFactor: Float? = null,
    ): String {
        val prefs = getPrefs(context)
        val prevPkg = prefs.getString(KEY_INTERVENED_GAME_PKG, null)
        val resetOldCmd = if (prevPkg != null && prevPkg != packageName) {
            val prevModeOld = prefs.getString(KEY_INTERVENED_GAME_PREV_MODE, "standard") ?: "standard"
            val qOld = shellQuote(prevPkg)
            "cmd game reset $qOld; cmd game mode $prevModeOld $qOld; "
        } else {
            ""
        }
        val qPkg = shellQuote(packageName)
        if (prevPkg != packageName) {
            val modesOut = ShellUtils.runCommandWithOutput(context, "cmd game list-modes $qPkg")
            val parsedPrev = modesOut?.let {
                Regex("""current mode:\s*([a-zA-Z0-9_]+)""").find(it)?.groupValues?.getOrNull(1)
            } ?: "standard"
            prefs.edit()
                .putString(KEY_INTERVENED_GAME_PKG, packageName)
                .putString(KEY_INTERVENED_GAME_PREV_MODE, parsedPrev)
                .apply()
        }

        val modeName = when (mode) {
            1 -> "standard"
            3 -> "battery"
            else -> "performance"
        }
        val downscaleArg = formatDownscaleArg(downscaleFactor)
        return if (fps > 0) {
            "${resetOldCmd}cmd game set --downscale $downscaleArg --fps $fps --mode $mode $qPkg && cmd game mode $modeName $qPkg"
        } else {
            "${resetOldCmd}cmd game set --downscale $downscaleArg --mode $mode $qPkg && cmd game mode $modeName $qPkg"
        }
    }

    fun applyGameIntervention(
        context: Context,
        packageName: String,
        mode: Int,
        fps: Int = 0,
        downscaleFactor: Float? = null,
    ) {
        val gameCmd = buildGameInterventionCommand(context, packageName, mode, fps, downscaleFactor)
        ShellUtils.runCommand(context, gameCmd)
    }

    private suspend fun applyGameInterventionSuspend(
        context: Context,
        packageName: String,
        mode: Int,
        fps: Int = 0,
        downscaleFactor: Float? = null,
    ) {
        val gameCmd = buildGameInterventionCommand(context, packageName, mode, fps, downscaleFactor)
        ShellUtils.execute(gameCmd)
    }

    private fun registerMobileDataNetworkCallback(context: Context) {
        if (mobileDataNetworkCallback != null) return
        val appCtx = context.applicationContext
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                networkCapabilities: android.net.NetworkCapabilities,
            ) {
                syncMobileDataAlwaysOnForTransport(appCtx, networkCapabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))
            }

            override fun onLost(network: android.net.Network) {
                syncMobileDataAlwaysOnForTransport(appCtx, isWifiConnected(appCtx))
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            mobileDataNetworkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register default network callback", e)
        }
    }

    private fun unregisterMobileDataNetworkCallback(context: Context) {
        val callback = mobileDataNetworkCallback ?: return
        mobileDataNetworkCallback = null
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun syncMobileDataAlwaysOnForTransport(context: Context, onWifi: Boolean) {
        if (!isGameModeActive) return
        val id = ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON.id
        if (onWifi) {
            if (!SystemSettingSnapshotManager.isSnapshotted(context, id)) {
                runCatching {
                    SystemSettingSnapshotManager.apply(
                        context = context,
                        settings = listOf(ManagedSettingsRegistry.MOBILE_DATA_ALWAYS_ON),
                    )
                }
            }
        } else if (SystemSettingSnapshotManager.isSnapshotted(context, id)) {
            runCatching {
                SystemSettingSnapshotManager.restore(
                    context = context,
                    ids = setOf(id),
                )
            }
        }
    }

    private fun isWifiConnected(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check Wi-Fi transport state", e)
            false
        }
    }

    private fun isAppInForeground(context: Context, packageName: String): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val processes = am?.runningAppProcesses ?: return false
            for (proc in processes) {
                if (proc.processName == packageName) {
                    return proc.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                }
            }
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check process importance for $packageName", e)
            false
        }
    }

    fun onGameBackground(context: Context) {
        DNDManager.restoreInterruptionPolicy(context)
        ContextCompat.getMainExecutor(context).execute {
            GameOverlayManager.hide()
        }
    }

    fun onGameBackground(
        context: Context,
        oldPackage: String?,
        newPackage: String?,
        repo: SettingsRepository,
    ) {
        Log.d(TAG, "onGameBackground: old=$oldPackage, new=$newPackage, active=$isGameModeActive, activePkg=$activeGamePackage")
        if (!isGameModeActive) return
        if (newPackage == "com.google.android.gms" ||
            newPackage == "com.android.vending" ||
            newPackage == "android" ||
            newPackage?.startsWith("android.service.games") == true
        ) return

        val gameApps = repo.gameApps.value
        if (newPackage != null && GameDetectionUtils.isGame(context, newPackage, gameApps)) {
            // Switched directly between two games in the game list
            return
        }

        if (pendingRestoreJob?.isActive == true) {
            return
        }

        pendingRestoreJob?.cancel()
        pendingRestoreJob = scope.launch {
            // Settle window exit transition animation before checking shell topResumedActivity
            delay(350L)
            val currentPkg = activeGamePackage ?: oldPackage
            if (currentPkg != null) {
                // 1. Verify with topResumedActivity and mCurrentFocus in shell
                var topResumed = ShellUtils.runCommandWithOutput(context, "dumpsys activity activities | grep topResumedActivity", notifyOnError = false)
                var currentFocus = if (topResumed.isNullOrBlank() || !topResumed.contains(currentPkg)) {
                    ShellUtils.runCommandWithOutput(context, "dumpsys window | grep mCurrentFocus", notifyOnError = false)
                } else null

                // If window transition is still finishing, retry once after an extra 300ms
                if ((!topResumed.isNullOrBlank() && (topResumed.contains(currentPkg) || gameApps.any { topResumed.contains(it) })) ||
                    (!currentFocus.isNullOrBlank() && (currentFocus.contains(currentPkg) || gameApps.any { currentFocus.contains(it) }))
                ) {
                    delay(300L)
                    topResumed = ShellUtils.runCommandWithOutput(context, "dumpsys activity activities | grep topResumedActivity", notifyOnError = false)
                    currentFocus = ShellUtils.runCommandWithOutput(context, "dumpsys window | grep mCurrentFocus", notifyOnError = false)
                }

                if ((!topResumed.isNullOrBlank() && (topResumed.contains(currentPkg) || gameApps.any { topResumed.contains(it) })) ||
                    (!currentFocus.isNullOrBlank() && (currentFocus.contains(currentPkg) || gameApps.any { currentFocus.contains(it) }))
                ) {
                    Log.d(TAG, "Restore aborted: Shell indicates game is still topResumed/focused: topResumed=$topResumed, focus=$currentFocus")
                    return@launch
                }

                // 2. Secondary fallback check via ActivityManager process importance
                if (isAppInForeground(context, currentPkg)) {
                    Log.d(TAG, "Restore aborted: $currentPkg is still in foreground")
                    return@launch
                }

                restoreGameMode(context, currentPkg, repo)
            }
        }
    }

    fun restoreGameMode(context: Context, gamePackage: String, repo: SettingsRepository) {
        if (!isGameModeActive) return
        Log.d(TAG, "Exiting Game Mode for $gamePackage")
        isGameModeActive = false
        activeGamePackage = null
        pendingRestoreJob?.cancel()
        pendingRestoreJob = null
        GameBoosterAccessibilityService.instance?.resetLastPackage()
        AppDetectionService.instance?.resetLastPackage()

        runCatching {
            SessionDiagnosticsManager.scheduleGracePeriodStop(context)
        }

        gameWakeLock?.let { lock ->
            runCatching {
                if (lock.isHeld) {
                    lock.release()
                    Log.d(TAG, "Released game mode screen wake lock")
                }
            }
        }
        gameWakeLock = null

        ContextCompat.getMainExecutor(context).execute {
            GameOverlayManager.hide()
        }

        scope.launch(transitionDispatcher) {
            transitionMutex.withLock {
            // 0. Restore DND interruption policy
            try {
                DNDManager.restoreInterruptionPolicy(context)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to restore DND interruption policy", e)
            }

            // 1. Reset Game Manager intervention & Fixed Performance Mode
            if (didEnableFixedPerformanceMode || getPrefs(context).getBoolean(KEY_FIXED_PERF_MODE_ACTIVE, false)) {
                setFixedPerformanceModeSuspend(context, enabled = false)
            }
            if (didApplyGameIntervention || getPrefs(context).contains(KEY_INTERVENED_GAME_PKG)) {
                val prefs = getPrefs(context)
                val pkgToReset = prefs.getString(KEY_INTERVENED_GAME_PKG, gamePackage) ?: gamePackage
                val prevMode = prefs.getString(KEY_INTERVENED_GAME_PREV_MODE, "standard") ?: "standard"
                val qPkg = shellQuote(pkgToReset)
                val success = ShellUtils.execute("cmd game reset $qPkg; cmd game mode $prevMode $qPkg; true")
                if (success) {
                    prefs.edit().remove(KEY_INTERVENED_GAME_PKG).remove(KEY_INTERVENED_GAME_PREV_MODE).apply()
                }
                didApplyGameIntervention = false
            }

            // 2. Unsuspend user apps, restore AppOps, and re-enable snapshotted system services
            val prefs = getPrefs(context)
            val suspended = activeGameSuspendedApps.ifEmpty {
                prefs.getStringSet(KEY_SUSPENDED_APPS, emptySet())?.toSet().orEmpty()
            }
            val restrictedBg = activeGameRestrictedBgApps.ifEmpty {
                prefs.getStringSet(KEY_RESTRICTED_BG_APPS, emptySet())?.toSet().orEmpty()
            }
            val servicesToRestore = prefs.getStringSet(KEY_SUSPENDED_SERVICES, emptySet())?.toSet().orEmpty()

            val pkgRestoreCmds = mutableListOf<String>()
            suspended.forEach { pkg ->
                val q = shellQuote(pkg)
                pkgRestoreCmds.add("cmd package unsuspend --user 0 $q")
                pkgRestoreCmds.add("cmd package unstop --user 0 $q")
            }
            restrictedBg.forEach { pkg ->
                pkgRestoreCmds.add("cmd appops set ${shellQuote(pkg)} RUN_ANY_IN_BACKGROUND allow")
            }
            pkgRestoreCmds.addAll(buildStandbyBucketRestoreCommands(context))
            pkgRestoreCmds.addAll(buildSystemServiceCommands(servicesToRestore, suspend = false))

            activeGameSuspendedApps = emptySet()
            activeGameRestrictedBgApps = emptySet()

            if (pkgRestoreCmds.isNotEmpty()) {
                val success = ShellUtils.execute("${pkgRestoreCmds.joinToString("; ")}; true")
                if (success) clearSuspendedPackagesSnapshot(context)
            } else {
                clearSuspendedPackagesSnapshot(context)
            }

            // 4. Restore Display Preferred Mode (refresh rate Settings.* keys are restored in step 6 below)
            if (didLockDisplayPreferredMode) {
                val displayReset = CompletableDeferred<Boolean>()
                RefreshRateUtils.resetPreferredDisplayMode(context) { success ->
                    displayReset.complete(success)
                }
                if (displayReset.await()) {
                    clearDisplayModeSnapshot(context)
                }
                didLockDisplayPreferredMode = false
            } else {
                clearDisplayModeSnapshot(context)
            }

            // 5. Release Wi-Fi Locks & Unregister Battery Saver Receiver
            wifiHighPerfLock?.let {
                try {
                    if (it.isHeld) it.release()
                } catch (_: Exception) { }
            }
            wifiHighPerfLock = null

            wifiLowLatencyLock?.let {
                try {
                    if (it.isHeld) it.release()
                } catch (_: Exception) { }
            }
            wifiLowLatencyLock = null

            batterySaverReceiver?.let {
                runCatching { context.applicationContext.unregisterReceiver(it) }
            }
            batterySaverReceiver = null
            unregisterMobileDataNetworkCallback(context)
            notifiedBattery20 = false
            notifiedBattery10 = false
            notifiedBattery5 = false

            // 6. Restore all snapshotted Settings.* keys (including any toggled live mid-game)
            val activeIds = SystemSettingSnapshotManager.getActiveIds(context)
            val snapshottedValues = activeIds.associateWith { id ->
                SystemSettingSnapshotManager.getSnapshottedValue(context, id) ?: SystemSettingSnapshotManager.UNSET_SENTINEL
            }
            val shouldRestoreNetSelection = didLockWifiNetworkSelection || prefs.getBoolean(KEY_WIFI_NETWORK_SELECTION_LOCKED, false)
            val shouldRestoreIpreach = didDisableIpReachDisconnect && prefs.getBoolean(KEY_IPREACH_PREV_ENABLED, true)
            val clearIpreachPref = didDisableIpReachDisconnect || prefs.contains(KEY_IPREACH_PREV_ENABLED)
            val extraTailCmds = buildList {
                addAll(buildRestoreTailCommands(snapshottedValues))
                if (shouldRestoreNetSelection) {
                    add("cmd wifi set-network-selection-config enabled enabled -a 0")
                    didLockWifiNetworkSelection = false
                }
                if (shouldRestoreIpreach) {
                    add("cmd wifi set-ipreach-disconnect enabled")
                }
                didDisableIpReachDisconnect = false
            }
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = activeIds,
                extraTailCommands = extraTailCmds,
            )
            if (shouldRestoreNetSelection || clearIpreachPref) {
                prefs.edit().remove(KEY_WIFI_NETWORK_SELECTION_LOCKED).remove(KEY_IPREACH_PREV_ENABLED).apply()
            }
            restoreNetPolicyRestrictionSuspend(context)

            // Fallback if back gesture was stuck at -1 without a snapshot
            restoreBackGestureLock(context)

            // 10. Restore Master Auto-Sync
            val hasPersistedSync = prefs.contains(KEY_AUTO_SYNC_PREV)
            val targetSync = snapshottedAutoSync ?: if (hasPersistedSync) prefs.getBoolean(KEY_AUTO_SYNC_PREV, true) else null
            targetSync?.let { wasActive ->
                try {
                    if (ContentResolver.getMasterSyncAutomatically() != wasActive) {
                        ContentResolver.setMasterSyncAutomatically(wasActive)
                        Log.d(TAG, "Master auto-sync restored to $wasActive")
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException restoring auto-sync", e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to restore auto-sync", e)
                }
            }
            snapshottedAutoSync = null
            if (hasPersistedSync) {
                prefs.edit().remove(KEY_AUTO_SYNC_PREV).apply()
            }

            // 10b. Resume AirSync
            resumeAirSync(context)

            awaitPendingShellQueue(context)
            }
            if (!isGameModeActive) {
                withContext(Dispatchers.Main) {
                    if (repo.isGameModeToastEnabled.value) {
                        Toast.makeText(context, context.getString(R.string.game_mode_toast_deactivated), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun setBackGestureLock(context: Context, locked: Boolean) {
        if (locked) {
            try {
                val snapshots = SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = ManagedSettingsRegistry.BACK_GESTURE_GROUP,
                )
                isBackGestureLocked = true
                Log.d(
                    TAG,
                    "Locked back gestures (-1) (prev left=${snapshots[ManagedSettingsRegistry.BACK_SCALE_LEFT.id]}, right=${snapshots[ManagedSettingsRegistry.BACK_SCALE_RIGHT.id]})",
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to lock back gestures", e)
            }
        } else {
            restoreBackGestureLock(context)
        }
    }

    fun restoreBackGestureLock(context: Context) {
        val hasPersisted = SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_LEFT.id) ||
            SystemSettingSnapshotManager.isSnapshotted(context, ManagedSettingsRegistry.BACK_SCALE_RIGHT.id)
        val currentLeft = ManagedSettingsRegistry.BACK_SCALE_LEFT.namespace.read(
            context.contentResolver,
            ManagedSettingsRegistry.BACK_SCALE_LEFT.key,
        )
        val currentRight = ManagedSettingsRegistry.BACK_SCALE_RIGHT.namespace.read(
            context.contentResolver,
            ManagedSettingsRegistry.BACK_SCALE_RIGHT.key,
        )
        val isSystemLocked = currentLeft == "-1" || currentRight == "-1"

        if (!isBackGestureLocked && !hasPersisted && !isSystemLocked) {
            return
        }

        try {
            val backIds = setOf(
                ManagedSettingsRegistry.BACK_SCALE_LEFT.id,
                ManagedSettingsRegistry.BACK_SCALE_RIGHT.id,
            )
            if (hasPersisted) {
                SystemSettingSnapshotManager.restore(context = context, ids = backIds)
            } else {
                // Stuck at -1 with no prior snapshot: delete the locked keys
                val deleteCmds = mutableListOf<String>()
                if (currentLeft == "-1") {
                    ManagedSettingsRegistry.BACK_SCALE_LEFT.namespace.writeLocal(
                        context.contentResolver,
                        ManagedSettingsRegistry.BACK_SCALE_LEFT.key,
                        null,
                    )
                    deleteCmds.add("settings delete secure back_gesture_inset_scale_left")
                }
                if (currentRight == "-1") {
                    ManagedSettingsRegistry.BACK_SCALE_RIGHT.namespace.writeLocal(
                        context.contentResolver,
                        ManagedSettingsRegistry.BACK_SCALE_RIGHT.key,
                        null,
                    )
                    deleteCmds.add("settings delete secure back_gesture_inset_scale_right")
                }
                if (deleteCmds.isNotEmpty()) {
                    ShellUtils.runCommand(context, deleteCmds.joinToString(" && "))
                }
            }
            Log.d(TAG, "Restored back gestures")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore back gestures", e)
        } finally {
            isBackGestureLocked = false
        }
    }

    private fun showToast(context: Context, text: String) {
        scope.launch(Dispatchers.Main) {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyPrivateDnsBypass(context: Context) {
        val currentMode = ManagedSettingsRegistry.PRIVATE_DNS_MODE.namespace.read(
            context.contentResolver,
            ManagedSettingsRegistry.PRIVATE_DNS_MODE.key,
        )
        val currentSpecifier = ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.namespace.read(
            context.contentResolver,
            ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.key,
        )

        if (!currentMode.isNullOrEmpty() && currentMode != "off") {
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = ManagedSettingsRegistry.PRIVATE_DNS_GROUP,
            )
            Log.d(TAG, "Disabled Private DNS (was mode=$currentMode, specifier=$currentSpecifier)")
        } else if (!currentSpecifier.isNullOrEmpty()) {
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = ManagedSettingsRegistry.PRIVATE_DNS_GROUP,
                snapshotOverrides = mapOf(ManagedSettingsRegistry.PRIVATE_DNS_MODE.id to "hostname"),
            )
            Log.d(TAG, "Disabled Private DNS (was hostname with specifier=$currentSpecifier)")
        }
    }

    private fun restorePrivateDns(context: Context) {
        try {
            val dnsIds = setOf(
                ManagedSettingsRegistry.PRIVATE_DNS_SPECIFIER.id,
                ManagedSettingsRegistry.PRIVATE_DNS_MODE.id,
            )
            SystemSettingSnapshotManager.restore(context = context, ids = dnsIds)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore Private DNS", e)
        }
    }

    fun restorePrivateDnsIfDisabled(context: Context) {
        scope.launch {
            restorePrivateDns(context)
        }

        resumeAirSync(context)
    }

    private fun pauseAirSync(context: Context) {
        val token = SettingsRepository.getInstance(context).airSyncToken.value.trim()
        if (token.isEmpty()) {
            Log.w(TAG, "AirSync external control token not set; skipping pause broadcast")
            return
        }
        runCatching {
            val pauseIntent = Intent(AIRSYNC_ACTION_PAUSE).apply {
                setPackage(AIRSYNC_PACKAGE)
                putExtra(AIRSYNC_EXTRA_TOKEN, token)
            }
            context.sendBroadcast(pauseIntent)
            didDisableAirSync = true
            getPrefs(context).edit().putBoolean(KEY_AIRSYNC_PAUSED, true).apply()
            Log.d(TAG, "Sent AirSync pause broadcast")
        }.onFailure { e ->
            Log.e(TAG, "Failed to pause AirSync", e)
        }
    }

    private fun resumeAirSync(context: Context) {
        val prefs = getPrefs(context)
        if (!didDisableAirSync && !prefs.getBoolean(KEY_AIRSYNC_PAUSED, false)) return
        val token = SettingsRepository.getInstance(context).airSyncToken.value.trim()
        if (token.isNotEmpty()) {
            runCatching {
                val resumeIntent = Intent(AIRSYNC_ACTION_RESUME).apply {
                    setPackage(AIRSYNC_PACKAGE)
                    putExtra(AIRSYNC_EXTRA_TOKEN, token)
                }
                context.sendBroadcast(resumeIntent)
                Log.d(TAG, "Sent AirSync resume broadcast")
            }.onFailure { e ->
                Log.e(TAG, "Failed to resume AirSync", e)
            }
        } else {
            Log.w(TAG, "AirSync external control token not set; skipping resume broadcast")
        }
        didDisableAirSync = false
        prefs.edit().remove(KEY_AIRSYNC_PAUSED).apply()
    }

    // --- Live Mid-Game Overlay Tile Helpers ---

    fun purgeRamNow(context: Context) {
        ShellUtils.runCommand(context, "am kill-all")
        showToast(context, context.getString(R.string.overlay_tile_boost_ram_toast))
    }

    fun setCachedFreezerLive(context: Context, enabled: Boolean) {
        if (enabled) {
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(ManagedSettingsRegistry.CACHED_APPS_FREEZER),
            )
        } else {
            val freezerId = ManagedSettingsRegistry.CACHED_APPS_FREEZER.id
            if (SystemSettingSnapshotManager.isSnapshotted(context, freezerId)) {
                SystemSettingSnapshotManager.restore(context = context, ids = setOf(freezerId))
            } else {
                ShellUtils.runCommand(context, "settings put global cached_apps_freezer default")
            }
        }
    }

    fun setQuickTapLive(context: Context, locked: Boolean) {
        val id = ManagedSettingsRegistry.COLUMBUS_ENABLED.id
        if (locked) {
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(ManagedSettingsRegistry.COLUMBUS_ENABLED),
            )
        } else if (SystemSettingSnapshotManager.isSnapshotted(context, id)) {
            SystemSettingSnapshotManager.restore(context = context, ids = setOf(id))
        } else {
            ManagedSettingsRegistry.COLUMBUS_ENABLED.namespace.writeLocal(
                context.contentResolver,
                ManagedSettingsRegistry.COLUMBUS_ENABLED.key,
                "1",
            )
            ShellUtils.runCommand(context, "settings put secure columbus_enabled 1")
        }
    }

    fun setAutoBrightnessDisabledLive(context: Context, disabled: Boolean) {
        val id = ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.id
        if (disabled) {
            SystemSettingSnapshotManager.apply(
                context = context,
                settings = listOf(ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE),
            )
        } else if (SystemSettingSnapshotManager.isSnapshotted(context, id)) {
            SystemSettingSnapshotManager.restore(context = context, ids = setOf(id))
        } else {
            ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.namespace.writeLocal(
                context.contentResolver,
                ManagedSettingsRegistry.SCREEN_BRIGHTNESS_MODE.key,
                "1",
            )
            ShellUtils.runCommand(context, "settings put system screen_brightness_mode 1")
        }
    }

    fun setWifiLowLatencyLive(context: Context, enabled: Boolean) {
        if (enabled) {
            runCatching {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wifiHighPerfLock == null) {
                    @Suppress("DEPRECATION")
                    val highPerf = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PixelGameBooster:HighPerf")
                    highPerf?.setReferenceCounted(false)
                    highPerf?.acquire()
                    wifiHighPerfLock = highPerf
                }
                if (wifiLowLatencyLock == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val lowLatency = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "PixelGameBooster:LowLatency")
                    lowLatency?.setReferenceCounted(false)
                    lowLatency?.acquire()
                    wifiLowLatencyLock = lowLatency
                }
                SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = ManagedSettingsRegistry.WIFI_LOW_LATENCY_GROUP,
                )
            }
        } else {
            wifiHighPerfLock?.let { runCatching { if (it.isHeld) it.release() } }
            wifiHighPerfLock = null
            wifiLowLatencyLock?.let { runCatching { if (it.isHeld) it.release() } }
            wifiLowLatencyLock = null
            val ids = ManagedSettingsRegistry.WIFI_LOW_LATENCY_GROUP.map { it.id }.toSet()
            if (ids.any { SystemSettingSnapshotManager.isSnapshotted(context, it) }) {
                SystemSettingSnapshotManager.restore(context = context, ids = ids)
            } else {
                ShellUtils.runCommand(context, "settings delete global wifi_power_save")
            }
        }
    }

    fun setWifiSuppressScansLive(context: Context, enabled: Boolean) {
        if (enabled) {
            runCatching {
                SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = ManagedSettingsRegistry.WIFI_SUPPRESS_SCANS_GROUP,
                    extraTailCommands = listOf("cmd wifi set-scan-always-available disabled"),
                )
            }
        } else {
            val ids = ManagedSettingsRegistry.WIFI_SUPPRESS_SCANS_GROUP.map { it.id }.toSet()
            val snapshottedValues = ids.associateWith { id ->
                SystemSettingSnapshotManager.getSnapshottedValue(context, id) ?: SystemSettingSnapshotManager.UNSET_SENTINEL
            }
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = ids,
                extraTailCommands = buildRestoreTailCommands(snapshottedValues),
            )
        }
    }

    fun setWifiLockSufficiencyLive(context: Context, enabled: Boolean) {
        val prefs = getPrefs(context)
        if (enabled) {
            runCatching {
                SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = ManagedSettingsRegistry.WIFI_LOCK_SUFFICIENCY_GROUP,
                    extraTailCommands = listOf("cmd wifi set-network-selection-config enabled enabled -a 0"),
                )
                didLockWifiNetworkSelection = true
                prefs.edit().putBoolean(KEY_WIFI_NETWORK_SELECTION_LOCKED, true).apply()
            }
        } else {
            val ids = ManagedSettingsRegistry.WIFI_LOCK_SUFFICIENCY_GROUP.map { it.id }.toSet()
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = ids,
                extraTailCommands = listOf("cmd wifi set-network-selection-config enabled enabled -a 0"),
            )
            didLockWifiNetworkSelection = false
            prefs.edit().remove(KEY_WIFI_NETWORK_SELECTION_LOCKED).apply()
        }
    }

    fun setWifiPreventArpLive(context: Context, enabled: Boolean) {
        val prefs = getPrefs(context)
        if (enabled) {
            if (!prefs.contains(KEY_IPREACH_PREV_ENABLED)) {
                val out = ShellUtils.runCommandWithOutput(context, "cmd wifi get-ipreach-disconnect")
                val prevEnabled = out == null || !out.contains("false", ignoreCase = true)
                prefs.edit().putBoolean(KEY_IPREACH_PREV_ENABLED, prevEnabled).apply()
            }
            ShellUtils.runCommand(context, "cmd wifi set-ipreach-disconnect disabled")
            didDisableIpReachDisconnect = true
        } else {
            val prevEnabled = prefs.getBoolean(KEY_IPREACH_PREV_ENABLED, true)
            if (prevEnabled) {
                ShellUtils.runCommand(context, "cmd wifi set-ipreach-disconnect enabled") { success ->
                    if (success) prefs.edit().remove(KEY_IPREACH_PREV_ENABLED).apply()
                }
            } else {
                prefs.edit().remove(KEY_IPREACH_PREV_ENABLED).apply()
            }
            didDisableIpReachDisconnect = false
        }
    }

    fun setPrivateDnsBypassLive(context: Context, enabled: Boolean) {
        if (enabled) {
            runCatching { applyPrivateDnsBypass(context) }
        } else {
            restorePrivateDns(context)
        }
    }

    fun setPauseAutoSyncLive(context: Context, enabled: Boolean) {
        runCatching {
            val prefs = getPrefs(context)
            if (enabled) {
                val sync = ContentResolver.getMasterSyncAutomatically()
                if (snapshottedAutoSync == null) snapshottedAutoSync = sync
                if (!prefs.contains(KEY_AUTO_SYNC_PREV)) {
                    prefs.edit().putBoolean(KEY_AUTO_SYNC_PREV, sync).apply()
                }
                if (sync) ContentResolver.setMasterSyncAutomatically(false)
            } else {
                val restoreTarget = snapshottedAutoSync ?: if (prefs.contains(KEY_AUTO_SYNC_PREV)) {
                    prefs.getBoolean(KEY_AUTO_SYNC_PREV, true)
                } else {
                    null
                }
                if (restoreTarget != null) {
                    ContentResolver.setMasterSyncAutomatically(restoreTarget)
                }
                snapshottedAutoSync = null
                prefs.edit().remove(KEY_AUTO_SYNC_PREV).apply()
            }
        }
    }

    fun setPauseAirSyncLive(context: Context, enabled: Boolean) {
        if (enabled) {
            pauseAirSync(context)
        } else {
            didDisableAirSync = true
            resumeAirSync(context)
        }
    }

    fun setBlockBatterySaverLive(context: Context, enabled: Boolean) {
        if (enabled) {
            runCatching {
                SystemSettingSnapshotManager.apply(
                    context = context,
                    settings = ManagedSettingsRegistry.BATTERY_SAVER_GROUP,
                    extraTailCommands = listOf("cmd power set-mode 0"),
                )
            }
        } else {
            val ids = ManagedSettingsRegistry.BATTERY_SAVER_GROUP.map { it.id }.toSet()
            val snapshottedValues = ids.associateWith { id ->
                SystemSettingSnapshotManager.getSnapshottedValue(context, id) ?: SystemSettingSnapshotManager.UNSET_SENTINEL
            }
            SystemSettingSnapshotManager.restore(
                context = context,
                ids = ids,
                extraTailCommands = buildRestoreTailCommands(snapshottedValues),
            )
        }
    }

    fun setRefreshRateLockLive(context: Context, enabled: Boolean) {
        if (enabled) {
            try {
                val maxSupportedHz = RefreshRateUtils.getMaxSupportedRefreshRate(context)
                RefreshRateUtils.applyFixedRefreshRate(context, maxSupportedHz.toFloat())
                val locked = RefreshRateUtils.lockPreferredDisplayMode(context, maxSupportedHz)
                if (locked) {
                    didLockDisplayPreferredMode = true
                    persistDisplayModeSnapshot(context)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed live refresh rate lock", e)
            }
        } else {
            try {
                RefreshRateUtils.restoreRefreshRate(context, includePreferredDisplayReset = true)
                didLockDisplayPreferredMode = false
                clearDisplayModeSnapshot(context)
            } catch (e: Exception) {
                Log.e(TAG, "Failed live refresh rate unlock", e)
            }
        }
    }

    private fun filterAlreadyDisabledServices(context: Context, services: Set<String>): Set<String> {
        if (services.isEmpty()) return emptySet()
        val alreadyDisabledOutput = ShellUtils.runCommandWithOutput(context, "pm list packages -d")
        val alreadyDisabledPkgs = alreadyDisabledOutput
            ?.lineSequence()
            ?.mapNotNull { it.trim().removePrefix("package:").takeIf { p -> p.isNotEmpty() } }
            ?.toSet()
            ?: emptySet()
        return services.filterTo(mutableSetOf()) { key ->
            !alreadyDisabledPkgs.contains(key) &&
                !(key == "com.google.android.apps.turbo" && alreadyDisabledPkgs.contains("com.google.android.turboadapter"))
        }
    }

    private fun prepareAppSuspension(
        context: Context,
        gamePackage: String,
        apps: Set<String>,
        appOpsApps: Set<String>,
        services: Set<String>,
    ): List<String> {
        val safeApps = apps.filterTo(mutableSetOf()) { it != gamePackage }
        val appsToForceStopSuspend = safeApps.filterTo(mutableSetOf()) { it !in appOpsApps }
        val appsToRestrictBg = safeApps.filterTo(mutableSetOf()) { it in appOpsApps }
        activeGameSuspendedApps = appsToForceStopSuspend
        activeGameRestrictedBgApps = appsToRestrictBg

        val servicesToSuspend = filterAlreadyDisabledServices(context, services)
        persistSuspendedPackagesSnapshot(context, appsToForceStopSuspend, servicesToSuspend, appsToRestrictBg)

        val cmds = mutableListOf<String>()
        appsToForceStopSuspend.forEach { pkg ->
            val q = shellQuote(pkg)
            cmds.add("cmd package suspend --user 0 $q")
            cmds.add("am force-stop $q")
        }
        if (appsToRestrictBg.isNotEmpty()) {
            appsToRestrictBg.forEach { pkg ->
                cmds.add("cmd appops set ${shellQuote(pkg)} RUN_ANY_IN_BACKGROUND ignore")
            }
            cmds.addAll(snapshotAndRestrictStandbyBuckets(context, appsToRestrictBg))
            Log.d(TAG, "Restricted background execution & standby buckets for ${appsToRestrictBg.size} apps")
        }
        cmds.addAll(buildSystemServiceCommands(servicesToSuspend, suspend = true))
        return cmds
    }

    fun setAppSuspensionLive(
        context: Context,
        gamePackage: String,
        apps: Set<String>,
        services: Set<String>,
        suspended: Boolean,
        appOpsApps: Set<String> = emptySet(),
    ) {
        val safeApps = apps.filterTo(mutableSetOf()) { it != gamePackage }
        if (suspended) {
            val cmds = prepareAppSuspension(
                context = context,
                gamePackage = gamePackage,
                apps = safeApps,
                appOpsApps = appOpsApps,
                services = services,
            )
            if (cmds.isNotEmpty()) {
                ShellUtils.runCommand(context, cmds.joinToString("; "))
            }
        } else {
            val cmds = mutableListOf<String>()
            val prefs = getPrefs(context)
            val toUnsuspend = activeGameSuspendedApps.ifEmpty {
                prefs.getStringSet(KEY_SUSPENDED_APPS, emptySet())?.toSet().orEmpty().ifEmpty { safeApps }
            }
            val toAllowBg = activeGameRestrictedBgApps.ifEmpty {
                prefs.getStringSet(KEY_RESTRICTED_BG_APPS, emptySet())?.toSet().orEmpty()
            }
            val servicesToRestore = prefs.getStringSet(KEY_SUSPENDED_SERVICES, emptySet())?.toSet().orEmpty().ifEmpty { services }

            toUnsuspend.forEach { pkg ->
                val q = shellQuote(pkg)
                cmds.add("cmd package unsuspend --user 0 $q")
                cmds.add("cmd package unstop --user 0 $q")
            }
            toAllowBg.forEach { pkg ->
                cmds.add("cmd appops set ${shellQuote(pkg)} RUN_ANY_IN_BACKGROUND allow")
            }
            cmds.addAll(buildStandbyBucketRestoreCommands(context))
            cmds.addAll(buildSystemServiceCommands(servicesToRestore, suspend = false))
            activeGameSuspendedApps = emptySet()
            activeGameRestrictedBgApps = emptySet()
            if (cmds.isNotEmpty()) {
                ShellUtils.runCommand(context, "${cmds.joinToString("; ")}; true") { success ->
                    if (success) clearSuspendedPackagesSnapshot(context)
                }
            } else {
                clearSuspendedPackagesSnapshot(context)
            }
        }
    }
}

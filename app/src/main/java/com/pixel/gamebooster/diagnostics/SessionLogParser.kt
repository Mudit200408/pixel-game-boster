package com.pixel.gamebooster.diagnostics

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.pixel.gamebooster.data.model.CulpritAppSummary
import com.pixel.gamebooster.data.model.SessionDiagnosticReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class AiPromptLabels(
    val headerTemplate: String,
    val systemSummaryTemplate: String,
    val culpritsHeader: String,
    val culpritLineTemplate: String,
    val noCulpritsText: String,
    val footerInstruction: String,
    val managedHeader: String = "Already Managed by Pixel Game Booster (do NOT recommend adding these again, but you MAY suggest switching an app between Suspend and AppOps if appropriate):",
    val managedSuspendedLine: String = "- Already Suspended (force-stop + suspend): %1\$s",
    val managedAppOpsLine: String = "- Already Restricted via AppOps: %1\$s",
    val managedServicesLine: String = "- Already Disabled System Services: %1\$s",
)

object SessionLogParser {
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    private const val CANCELLATION_CHECK_INTERVAL = 5_000
    private const val MAX_CULPRITS = 20

    private const val WEIGHT_PROC_START = 3
    private const val WEIGHT_JOB = 2
    private const val WEIGHT_SYNC = 2
    private const val WEIGHT_ALARM = 2
    private const val WEIGHT_LMK_KILL = 4

    private val CORE_IGNORED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
    )

    private val STACK_TRACE_PREFIXES = listOf(
        "java.",
        "javax.",
        "kotlin.",
        "kotlinx.",
        "dalvik.",
        "sun.",
        "android.os.",
        "android.view.",
        "android.app.",
        "android.content.",
        "android.util.",
        "com.android.internal.",
    )

    private val gson = Gson()

    // Precompiled regexes, invoked only when tag matches
    private val START_PROC_REGEX = Regex(
        """Start proc (\d+):([^\s/]+)/\S+(?:.*\{([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/)?"""
    )
    private val AM_PROC_START_REGEX = Regex(
        """\[[^,]*,(\d+),[^,]*,([^,\]]+)"""
    )
    private val LMKD_KILL_REGEX = Regex(
        """Kill\s+'([^']+)'\s+\((\d+)\)"""
    )
    private val AM_KILL_REGEX = Regex(
        """\[[^,]*,(\d+),([^,\]]+)"""
    )
    private val BRACED_COMPONENT_REGEX = Regex(
        """\{([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/"""
    )
    private val SLASH_COMPONENT_REGEX = Regex(
        """([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)/[a-zA-Z0-9_.$\-]+"""
    )
    private val PACKAGE_TOKEN_REGEX = Regex(
        """\b([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+){2,})\b"""
    )

    private data class PackageAccumulator(
        var startCount: Int = 0,
        var jobCount: Int = 0,
        var syncCount: Int = 0,
        var alarmCount: Int = 0,
        var lmkKillCount: Int = 0,
    ) {
        fun score(): Int =
            (startCount * WEIGHT_PROC_START) +
                (jobCount * WEIGHT_JOB) +
                (syncCount * WEIGHT_SYNC) +
                (alarmCount * WEIGHT_ALARM) +
                (lmkKillCount * WEIGHT_LMK_KILL)

        fun rawEvents(): Int = startCount + jobCount + syncCount + alarmCount + lmkKillCount
    }

    private data class ParsedLine(
        val pid: Int,
        val tag: String,
        val message: String,
    )

    fun sidecarFileFor(logFile: File): File =
        File(logFile.parentFile, "${logFile.nameWithoutExtension}.diag.json")

    suspend fun parseOrLoadCached(
        logFile: File,
        gamePackage: String,
        selfPackage: String,
    ): SessionDiagnosticReport = withContext(Dispatchers.IO) {
        val lastModified = logFile.lastModified()
        val sidecar = sidecarFileFor(logFile)

        if (sidecar.isFile) {
            val cached = runCatching {
                sidecar.bufferedReader(Charsets.UTF_8).use { reader ->
                    gson.fromJson(reader, SessionDiagnosticReport::class.java)
                }
            }.getOrNull()
            if (cached != null &&
                cached.logLastModified == lastModified &&
                cached.logFileName == logFile.name &&
                cached.gamePackage == gamePackage
            ) {
                return@withContext cached
            }
        }

        val report = parseStreaming(
            logFile = logFile,
            lastModified = lastModified,
            gamePackage = gamePackage,
            selfPackage = selfPackage,
        )

        runCatching {
            sidecar.bufferedWriter(Charsets.UTF_8).use { writer ->
                gson.toJson(report, writer)
            }
        }

        report
    }

    private suspend fun parseStreaming(
        logFile: File,
        lastModified: Long,
        gamePackage: String,
        selfPackage: String,
    ): SessionDiagnosticReport {
        if (!logFile.isFile) {
            return SessionDiagnosticReport(
                logFileName = logFile.name,
                logLastModified = lastModified,
                gamePackage = gamePackage,
                totalEvents = 0,
                networkDropCount = 0,
                thermalWarningCount = 0,
                lmkKillCount = 0,
                culprits = emptyList(),
            )
        }

        val pidToPackage = HashMap<Int, String>(256)
        val startedPids = HashSet<Int>(256)
        val pkgStats = HashMap<String, PackageAccumulator>(64)
        var networkDropCount = 0
        var thermalWarningCount = 0
        var globalLmkKillCount = 0
        var lineCounter = 0
        var isGameInForeground = true

        val coroutineContext = currentCoroutineContext()

        logFile.bufferedReader(Charsets.UTF_8, STREAM_BUFFER_BYTES).useLines { lines ->
            for (line in lines) {
                lineCounter++
                if (lineCounter % CANCELLATION_CHECK_INTERVAL == 0) {
                    coroutineContext.ensureActive()
                }

                if (line.startsWith(SessionDiagnosticsManager.MARKER_GAME_BACKGROUND)) {
                    isGameInForeground = false
                    continue
                }
                if (line.startsWith(SessionDiagnosticsManager.MARKER_GAME_FOREGROUND)) {
                    isGameInForeground = true
                    continue
                }
                if (!isGameInForeground) continue

                val parsed = parseThreadTimeLine(line) ?: continue
                val tag = parsed.tag
                val msg = parsed.message

                when {
                    tag == "ActivityManager" -> {
                        if (msg.contains("Start proc ")) {
                            START_PROC_REGEX.find(msg)?.let { match ->
                                val pid = match.groupValues[1].toIntOrNull()
                                val rawProc = match.groupValues[2]
                                val bracedPkg = match.groupValues[3]
                                val pkg = normalizePackage(bracedPkg.ifEmpty { rawProc })
                                if (pkg != null) {
                                    if (pid != null) {
                                        pidToPackage[pid] = pkg
                                        if (startedPids.add(pid) && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                            pkgStats.getOrPut(pkg) { PackageAccumulator() }.startCount++
                                        }
                                    } else if (isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                        pkgStats.getOrPut(pkg) { PackageAccumulator() }.startCount++
                                    }
                                }
                            }
                        }
                    }

                    tag == "am_proc_start" -> {
                        AM_PROC_START_REGEX.find(msg)?.let { match ->
                            val pid = match.groupValues[1].toIntOrNull()
                            val pkg = normalizePackage(match.groupValues[2])
                            if (pkg != null) {
                                if (pid != null) {
                                    pidToPackage[pid] = pkg
                                    if (startedPids.add(pid) && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                        pkgStats.getOrPut(pkg) { PackageAccumulator() }.startCount++
                                    }
                                } else if (isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                    pkgStats.getOrPut(pkg) { PackageAccumulator() }.startCount++
                                }
                            }
                        }
                    }

                    tag == "JobScheduler" ||
                        tag == "JobServiceContext" -> {
                        val pkg = extractPackageFromMessage(msg) ?: pidToPackage[parsed.pid]
                        if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                            pkgStats.getOrPut(pkg) { PackageAccumulator() }.jobCount++
                        }
                    }

                    tag == "WorkManager" ||
                        tag.startsWith("WM-") -> {
                        val pkg = pidToPackage[parsed.pid]
                            ?: extractPackageFromMessage(msg)?.takeUnless {
                                it.startsWith("com.google.apps.tiktok.") ||
                                    it.startsWith("androidx.work.")
                            }
                        if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                            pkgStats.getOrPut(pkg) { PackageAccumulator() }.jobCount++
                        }
                    }

                    tag == "SyncManager" -> {
                        val pkg = extractPackageFromMessage(msg) ?: pidToPackage[parsed.pid]
                        if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                            pkgStats.getOrPut(pkg) { PackageAccumulator() }.syncCount++
                        }
                    }

                    tag == "AlarmManager" -> {
                        val pkg = extractPackageFromMessage(msg) ?: pidToPackage[parsed.pid]
                        if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                            pkgStats.getOrPut(pkg) { PackageAccumulator() }.alarmCount++
                        }
                    }

                    tag == "PowerManagerService" -> {
                        if (msg.contains("acquireWakeLock", ignoreCase = true) ||
                            msg.contains("Wakelock", ignoreCase = true)
                        ) {
                            val pkg = extractPackageFromMessage(msg) ?: pidToPackage[parsed.pid]
                            if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                pkgStats.getOrPut(pkg) { PackageAccumulator() }.alarmCount++
                            }
                        }
                    }

                    tag == "lmkd" || tag == "lowmemorykiller" -> {
                        if (msg.contains("Kill ")) {
                            globalLmkKillCount++
                            LMKD_KILL_REGEX.find(msg)?.let { match ->
                                val proc = match.groupValues[1]
                                val killedPid = match.groupValues[2].toIntOrNull()
                                val pkg = normalizePackage(proc)
                                    ?: killedPid?.let { pidToPackage[it] }
                                if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                    pkgStats.getOrPut(pkg) { PackageAccumulator() }.lmkKillCount++
                                }
                            }
                        }
                    }

                    tag == "am_kill" -> {
                        if (isMemoryPressureKill(msg)) {
                            globalLmkKillCount++
                            AM_KILL_REGEX.find(msg)?.let { match ->
                                val killedPid = match.groupValues[1].toIntOrNull()
                                val proc = match.groupValues[2]
                                val pkg = normalizePackage(proc)
                                    ?: killedPid?.let { pidToPackage[it] }
                                if (pkg != null && isTrackedPackage(pkg, gamePackage, selfPackage)) {
                                    pkgStats.getOrPut(pkg) { PackageAccumulator() }.lmkKillCount++
                                }
                            }
                        }
                    }

                    tag == "ConnectivityService" ||
                        tag == "WifiClientModeImpl" ||
                        tag == "WifiStateMachine" -> {
                        if (msg.contains("DISCONNECTED", ignoreCase = true) ||
                            msg.contains("LOST", ignoreCase = true) ||
                            msg.contains("roaming", ignoreCase = true) ||
                            msg.contains("deauth", ignoreCase = true)
                        ) {
                            networkDropCount++
                        }
                    }

                    tag == "ThermalManagerService" ||
                        tag == "ThermalEngine" ||
                        tag == "thermal-engine" ||
                        msg.contains("onThermalStatusChanged") -> {
                        if (msg.contains("SEVERE", ignoreCase = true) ||
                            msg.contains("CRITICAL", ignoreCase = true) ||
                            msg.contains("EMERGENCY", ignoreCase = true) ||
                            msg.contains("THROTTLING", ignoreCase = true) ||
                            msg.contains("SHUTDOWN", ignoreCase = true)
                        ) {
                            thermalWarningCount++
                        }
                    }
                }
            }
        }

        val sorted = pkgStats.entries
            .map { (pkg, acc) -> pkg to acc }
            .filter { (_, acc) -> acc.score() > 0 }
            .sortedWith(
                compareByDescending<Pair<String, PackageAccumulator>> { it.second.score() }
                    .thenBy { it.first }
            )
            .take(MAX_CULPRITS)

        val maxScore = sorted.firstOrNull()?.second?.score()?.coerceAtLeast(1) ?: 1
        val culprits = sorted.map { (pkg, acc) ->
            val score = acc.score()
            CulpritAppSummary(
                packageName = pkg,
                score = score,
                relativeImpact = (score.toFloat() / maxScore.toFloat()).coerceIn(0f, 1f),
                startCount = acc.startCount,
                jobCount = acc.jobCount,
                syncCount = acc.syncCount,
                alarmCount = acc.alarmCount,
                lmkKillCount = acc.lmkKillCount,
            )
        }

        val totalEvents = pkgStats.values.sumOf { it.rawEvents() } +
            networkDropCount +
            thermalWarningCount

        return SessionDiagnosticReport(
            logFileName = logFile.name,
            logLastModified = lastModified,
            gamePackage = gamePackage,
            totalEvents = totalEvents,
            networkDropCount = networkDropCount,
            thermalWarningCount = thermalWarningCount,
            lmkKillCount = globalLmkKillCount,
            culprits = culprits,
        )
    }

    /**
     * Fast indexOf-based parser for `logcat -v threadtime` lines:
     * `MM-DD HH:MM:SS.mmm  PID  TID LEVEL TAG: MESSAGE`
     */
    private fun parseThreadTimeLine(line: String): ParsedLine? {
        val len = line.length
        if (len < 24) return null
        // Quick check for threadtime date/time delimiters: "MM-DD HH:MM:SS.mmm"
        if (line[2] != '-' || line[5] != ' ' || line[8] != ':' || line[11] != ':' || line[14] != '.') {
            return null
        }

        var idx = 18
        // Skip whitespace before PID
        while (idx < len && line[idx] == ' ') idx++
        if (idx >= len) return null

        val pidStart = idx
        while (idx < len && line[idx].isDigit()) idx++
        if (idx == pidStart) return null
        val pid = line.substring(pidStart, idx).toIntOrNull() ?: return null

        // Skip whitespace before TID
        while (idx < len && line[idx] == ' ') idx++
        // Skip TID
        while (idx < len && line[idx] != ' ') idx++
        // Skip whitespace before LEVEL
        while (idx < len && line[idx] == ' ') idx++
        if (idx >= len) return null
        // Skip single-char level
        idx++
        while (idx < len && line[idx] == ' ') idx++
        if (idx >= len) return null

        val colonIdx = line.indexOf(':', startIndex = idx)
        if (colonIdx <= idx) return null

        val tag = line.substring(idx, colonIdx).trim()
        val msgStart = if (colonIdx + 1 < len && line[colonIdx + 1] == ' ') colonIdx + 2 else colonIdx + 1
        val message = if (msgStart <= len) line.substring(msgStart) else ""

        return ParsedLine(pid = pid, tag = tag, message = message)
    }

    private fun extractPackageFromMessage(msg: String): String? {
        BRACED_COMPONENT_REGEX.find(msg)?.let { match ->
            normalizePackage(match.groupValues[1])?.let { return it }
        }
        SLASH_COMPONENT_REGEX.find(msg)?.let { match ->
            normalizePackage(match.groupValues[1])?.let { return it }
        }
        PACKAGE_TOKEN_REGEX.find(msg)?.let { match ->
            normalizePackage(match.groupValues[1])?.let { return it }
        }
        return null
    }

    internal fun normalizePackage(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val colonIdx = trimmed.indexOf(':')
        val base = if (colonIdx > 0) trimmed.substring(0, colonIdx) else trimmed
        if (!base.contains('.') || base.contains(' ') || base.contains('/')) return null
        return base
    }

    private fun isTrackedPackage(
        pkg: String,
        gamePackage: String,
        selfPackage: String,
    ): Boolean {
        if (pkg == gamePackage || pkg == selfPackage) return false
        if (pkg in CORE_IGNORED_PACKAGES) return false
        if (STACK_TRACE_PREFIXES.any { pkg.startsWith(it) }) return false
        if (pkg.split('.').any { it.isNotEmpty() && it[0].isUpperCase() }) return false
        return true
    }

    private fun isMemoryPressureKill(msg: String): Boolean {
        return msg.contains("lmk", ignoreCase = true) ||
            msg.contains("lowmemory", ignoreCase = true) ||
            msg.contains("oom", ignoreCase = true) ||
            msg.contains("memory", ignoreCase = true) ||
            msg.contains("minfree", ignoreCase = true)
    }

    fun buildAiPrompt(
        report: SessionDiagnosticReport,
        fileSizeBytes: Long,
        labels: AiPromptLabels,
        alreadySuspendedApps: List<String> = emptyList(),
        alreadyAppOpsApps: List<String> = emptyList(),
        alreadyDisabledServices: List<String> = emptyList(),
    ): String {
        val sizeStr = formatFileSize(fileSizeBytes)
        val sb = StringBuilder()
        sb.appendLine(String.format(Locale.US, labels.headerTemplate, report.gamePackage, sizeStr))
        sb.appendLine(
            String.format(
                Locale.US,
                labels.systemSummaryTemplate,
                report.thermalWarningCount,
                report.networkDropCount,
                report.lmkKillCount,
            )
        )
        sb.appendLine()
        if (report.culprits.isEmpty()) {
            sb.appendLine(labels.noCulpritsText)
        } else {
            sb.appendLine(labels.culpritsHeader)
            for (culprit in report.culprits) {
                sb.appendLine(
                    String.format(
                        Locale.US,
                        labels.culpritLineTemplate,
                        culprit.packageName,
                        culprit.score,
                        culprit.startCount,
                        culprit.jobCount,
                        culprit.syncCount,
                        culprit.alarmCount,
                        culprit.lmkKillCount,
                    )
                )
            }
        }
        if (alreadySuspendedApps.isNotEmpty() ||
            alreadyAppOpsApps.isNotEmpty() ||
            alreadyDisabledServices.isNotEmpty()
        ) {
            sb.appendLine()
            sb.appendLine(labels.managedHeader)
            if (alreadySuspendedApps.isNotEmpty()) {
                sb.appendLine(String.format(Locale.US, labels.managedSuspendedLine, alreadySuspendedApps.joinToString(", ")))
            }
            if (alreadyAppOpsApps.isNotEmpty()) {
                sb.appendLine(String.format(Locale.US, labels.managedAppOpsLine, alreadyAppOpsApps.joinToString(", ")))
            }
            if (alreadyDisabledServices.isNotEmpty()) {
                sb.appendLine(String.format(Locale.US, labels.managedServicesLine, alreadyDisabledServices.joinToString(", ")))
            }
        }
        sb.appendLine()
        sb.append(labels.footerInstruction)
        return sb.toString()
    }

    fun createShareLogIntent(context: Context, logFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            logFile,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun formatFileSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = (bytes / 1024.0).coerceAtLeast(1.0)
            String.format(Locale.US, "%.0f KB", kb)
        }
    }
}

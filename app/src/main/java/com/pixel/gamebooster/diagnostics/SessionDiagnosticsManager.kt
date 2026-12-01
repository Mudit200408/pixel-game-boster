package com.pixel.gamebooster.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.shizuku.ShizukuProcessHelper
import com.pixel.gamebooster.utils.ShellUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter

data class DiagnosticSessionFile(
    val file: File,
    val gamePackage: String,
    val startedAtMillis: Long,
    val sizeBytes: Long,
    val isRecording: Boolean,
)

/**
 * Records full Shizuku-privileged `logcat` session `.log` files while gaming,
 * with a 25s app-switch grace period, `logd` buffer bumping (`16M` + snapshot/restore),
 * and a `-T <last_timestamp>` watchdog loop.
 */
object SessionDiagnosticsManager {
    private const val TAG = "PixelGameBooster:Diag"
    private const val LOGS_DIR_NAME = "diagnostics_logs"
    private const val LOG_FILE_PREFIX = "diag_"
    private const val LOG_FILE_EXT = ".log"
    private const val SIDECAR_EXT = ".diag.json"

    private const val SNAPSHOT_PREFS_NAME = "pixel_game_booster_system_snapshot"
    private const val KEY_LOGD_BUFFER_BUMPED = "logd_buffer_bumped"
    private const val KEY_LOGD_PREV_SIZE = "logd_prev_size"
    private const val DEFAULT_LOGD_RESTORE_SIZE = "256K"
    private const val TARGET_LOGD_SIZE = "16M"

    private const val MAX_TOTAL_BYTES = 250L * 1024L * 1024L
    private const val WATCHDOG_RETRY_DELAY_MS = 500L
    private const val MAX_FAST_FAILURES = 5
    private const val FAST_FAILURE_THRESHOLD_MS = 2_000L

    const val MARKER_GAME_FOREGROUND = "--------- [PGB_GAME_FOREGROUND]"
    const val MARKER_GAME_BACKGROUND = "--------- [PGB_GAME_BACKGROUND]"

    private val THREADTIME_TS_REGEX = Regex("^(\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+.*")
    private val LOGCAT_G_SIZE_REGEX = Regex("ring buffer is (\\d+[KkMm])", RegexOption.IGNORE_CASE)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val writerLock = Any()

    private val _activeRecordingFileName = MutableStateFlow<String?>(null)
    val activeRecordingFileName: StateFlow<String?> = _activeRecordingFileName.asStateFlow()

    @Volatile
    private var recordingJob: Job? = null

    @Volatile
    private var graceStopJob: Job? = null

    @Volatile
    private var autoStopJob: Job? = null

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var activeWriter: BufferedWriter? = null

    @Volatile
    private var shouldKeepRecording = false

    fun getLogsDir(context: Context): File {
        val dir = File(context.filesDir, LOGS_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun listSessions(context: Context): List<DiagnosticSessionFile> {
        val dir = getLogsDir(context)
        val activeName = _activeRecordingFileName.value
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(LOG_FILE_EXT) }
            ?: return emptyList()

        return files.map { file ->
            val (startedAt, pkg) = parseFileMetadata(file)
            DiagnosticSessionFile(
                file = file,
                gamePackage = pkg,
                startedAtMillis = startedAt,
                sizeBytes = file.length(),
                isRecording = (file.name == activeName),
            )
        }.sortedByDescending { it.startedAtMillis }
    }

    fun deleteSession(context: Context, file: File): Boolean {
        if (file.name == _activeRecordingFileName.value) {
            return false
        }
        val sidecar = sidecarFor(file)
        runCatching { if (sidecar.exists()) sidecar.delete() }
        return if (file.exists()) file.delete() else true
    }

    fun clearCompletedSessions(context: Context): Int {
        val dir = getLogsDir(context)
        val activeName = _activeRecordingFileName.value
        val logFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(LOG_FILE_EXT) }
            ?: return 0

        var deletedCount = 0
        for (file in logFiles) {
            if (file.name == activeName) continue
            val sidecar = sidecarFor(file)
            runCatching { if (sidecar.exists()) sidecar.delete() }
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deletedCount++
            }
        }

        // Clean up any orphaned sidecar files
        val sidecars = dir.listFiles { file -> file.isFile && file.name.endsWith(SIDECAR_EXT) }.orEmpty()
        for (sidecar in sidecars) {
            val baseName = sidecar.name.removeSuffix(SIDECAR_EXT)
            val parentLog = File(dir, "$baseName$LOG_FILE_EXT")
            if (!parentLog.exists()) {
                runCatching { sidecar.delete() }
            }
        }
        return deletedCount
    }

    fun onGameSessionStart(context: Context, gamePackage: String, repo: SettingsRepository) {
        if (!repo.isSessionDiagnosticsEnabled.value) return
        if (!ShellUtils.hasShizukuPermission()) {
            Log.w(TAG, "Cannot start session diagnostics: Shizuku permission not granted")
            return
        }

        val appContext = context.applicationContext
        synchronized(stateLock) {
            graceStopJob?.cancel()
            graceStopJob = null

            if (recordingJob?.isActive == true && _activeRecordingFileName.value != null) {
                // Already recording (e.g. returned within grace period or switched Game A -> Game B)
                writeMarker(MARKER_GAME_FOREGROUND)
                return
            }

            val startedAt = System.currentTimeMillis()
            val sanitizedPkg = gamePackage.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val logFile = File(getLogsDir(appContext), "${LOG_FILE_PREFIX}${startedAt}_${sanitizedPkg}$LOG_FILE_EXT")
            _activeRecordingFileName.value = logFile.name
            shouldKeepRecording = true

            autoStopJob?.cancel()
            autoStopJob = if (repo.isDiagnosticsAutoStopEnabled.value) {
                val minutes = repo.diagnosticsAutoStopMinutes.value.coerceIn(20, 60)
                scope.launch {
                    delay(minutes * 60_000L)
                    Log.i(TAG, "Diagnostics auto-stop timer ($minutes min) reached; stopping session")
                    stopImmediately(appContext)
                }
            } else {
                null
            }

            recordingJob = scope.launch {
                runSessionLoop(appContext, logFile)
            }
        }
    }

    fun scheduleGracePeriodStop(context: Context) {
        val appContext = context.applicationContext
        val gracePeriodMinutes = SettingsRepository.getInstance(appContext)
            .diagnosticsGracePeriodMinutes.value.coerceIn(1, 5)
        val gracePeriodMs = gracePeriodMinutes * 60_000L
        synchronized(stateLock) {
            if (_activeRecordingFileName.value == null && recordingJob?.isActive != true) {
                return
            }
            writeMarker(MARKER_GAME_BACKGROUND)
            graceStopJob?.cancel()
            graceStopJob = scope.launch {
                delay(gracePeriodMs)
                Log.d(TAG, "Diagnostics grace period ($gracePeriodMinutes min) elapsed; stopping session")
                stopImmediately(appContext)
            }
        }
    }

    fun stopImmediately(context: Context) {
        val appContext = context.applicationContext
        val jobToCancel: Job?
        val processToDestroy: Process?
        synchronized(stateLock) {
            shouldKeepRecording = false
            graceStopJob?.cancel()
            graceStopJob = null
            autoStopJob?.cancel()
            autoStopJob = null
            processToDestroy = activeProcess
            activeProcess = null
            jobToCancel = recordingJob
            recordingJob = null
        }

        runCatching { processToDestroy?.destroy() }
        jobToCancel?.cancel()

        if (jobToCancel == null) {
            _activeRecordingFileName.value = null
            scope.launch {
                restoreLogdBuffer(appContext)
            }
        }
    }

    fun recoverLeakedLogdBuffer(context: Context) {
        val appContext = context.applicationContext
        val prefs = getSnapshotPrefs(appContext)
        if (!prefs.getBoolean(KEY_LOGD_BUFFER_BUMPED, false)) return
        if (_activeRecordingFileName.value != null) return

        scope.launch {
            restoreLogdBuffer(appContext)
        }
    }

    private suspend fun runSessionLoop(context: Context, logFile: File) {
        var writer: BufferedWriter? = null
        var lastTimestamp: String? = null
        var fastFailureCount = 0

        try {
            pruneOldSessions(context, activeFileName = logFile.name)
            snapshotAndBumpLogdBuffer(context)

            writer = BufferedWriter(FileWriter(logFile, true), 32 * 1024)
            synchronized(writerLock) {
                activeWriter = writer
            }
            writeMarker(MARKER_GAME_FOREGROUND)

            while (scope.isActive && shouldKeepRecording) {
                if (!ShellUtils.hasShizukuPermission()) {
                    Log.w(TAG, "Shizuku permission lost during diagnostics; stopping")
                    break
                }

                val cmd = buildLogcatCommand(lastTimestamp)
                val attemptStartMs = System.currentTimeMillis()
                val process = ShizukuProcessHelper.newProcess(arrayOf("sh", "-c", cmd), null, "/")
                if (process == null) {
                    Log.w(TAG, "ShizukuProcessHelper.newProcess returned null for logcat")
                    fastFailureCount++
                    if (fastFailureCount >= MAX_FAST_FAILURES) break
                    delay(WATCHDOG_RETRY_DELAY_MS)
                    continue
                }

                synchronized(stateLock) {
                    if (!shouldKeepRecording) {
                        runCatching { process.destroy() }
                        break
                    }
                    activeProcess = process
                }

                val stderrJob = scope.launch {
                    runCatching {
                        process.errorStream.bufferedReader().use { reader ->
                            while (reader.readLine() != null) {
                                // Drain stderr so pipe buffers never deadlock
                            }
                        }
                    }
                }

                var linesSinceFlush = 0
                try {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (shouldKeepRecording) {
                            val line = reader.readLine() ?: break
                            synchronized(writerLock) {
                                writer.write(line)
                                writer.newLine()
                                linesSinceFlush++
                                if (linesSinceFlush >= 50) {
                                    writer.flush()
                                    linesSinceFlush = 0
                                }
                            }

                            extractThreadtimeTimestamp(line)?.let { ts ->
                                lastTimestamp = ts
                            }
                        }
                    }
                    synchronized(writerLock) {
                        writer.flush()
                    }
                } finally {
                    stderrJob.cancel()
                    synchronized(stateLock) {
                        if (activeProcess === process) {
                            activeProcess = null
                        }
                    }
                    runCatching { process.destroy() }
                    runCatching { process.waitFor() }
                }

                if (!shouldKeepRecording) break

                val runDuration = System.currentTimeMillis() - attemptStartMs
                if (runDuration < FAST_FAILURE_THRESHOLD_MS) {
                    fastFailureCount++
                    if (fastFailureCount >= MAX_FAST_FAILURES) {
                        Log.e(TAG, "Logcat watchdog hit $MAX_FAST_FAILURES consecutive fast failures; stopping")
                        break
                    }
                } else {
                    fastFailureCount = 0
                }

                Log.w(TAG, "Logcat exited unexpectedly; restarting watchdog at -T ${lastTimestamp ?: "start"}")
                delay(WATCHDOG_RETRY_DELAY_MS)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Session diagnostics recording loop failed", e)
        } finally {
            synchronized(writerLock) {
                activeWriter = null
                runCatching { writer?.flush() }
                runCatching { writer?.close() }
            }
            synchronized(stateLock) {
                shouldKeepRecording = false
                autoStopJob?.cancel()
                autoStopJob = null
                activeProcess = null
                recordingJob = null
                _activeRecordingFileName.value = null
            }
            restoreLogdBuffer(context)
            pruneOldSessions(context, activeFileName = null)
        }
    }

    private fun writeMarker(marker: String) {
        synchronized(writerLock) {
            runCatching {
                activeWriter?.apply {
                    write("$marker ${System.currentTimeMillis()}")
                    newLine()
                    flush()
                }
            }
        }
    }

    private fun buildLogcatCommand(lastTimestamp: String?): String {
        val base = "exec logcat -v threadtime -b main,system,events,crash"
        return if (lastTimestamp.isNullOrBlank()) {
            "$base -T 1"
        } else {
            "$base -T ${shellQuote(lastTimestamp)}"
        }
    }

    private fun extractThreadtimeTimestamp(line: String): String? {
        if (line.length < 18) return null
        val match = THREADTIME_TS_REGEX.matchEntire(line) ?: return null
        return match.groupValues.getOrNull(1)
    }

    private fun snapshotAndBumpLogdBuffer(context: Context) {
        if (!ShellUtils.hasShizukuPermission()) return
        val prefs = getSnapshotPrefs(context)
        if (!prefs.getBoolean(KEY_LOGD_BUFFER_BUMPED, false)) {
            val currentSizeOutput = runQuickShizukuCommand("logcat -g")
            val prevSize = parseLogdSize(currentSizeOutput) ?: DEFAULT_LOGD_RESTORE_SIZE
            prefs.edit()
                .putBoolean(KEY_LOGD_BUFFER_BUMPED, true)
                .putString(KEY_LOGD_PREV_SIZE, prevSize)
                .apply()
            Log.d(TAG, "Snapshotted logd buffer size: $prevSize")
        }
        runQuickShizukuCommand("logcat -G $TARGET_LOGD_SIZE")
    }

    private fun restoreLogdBuffer(context: Context) {
        val prefs = getSnapshotPrefs(context)
        if (!prefs.getBoolean(KEY_LOGD_BUFFER_BUMPED, false)) return
        val prevSize = prefs.getString(KEY_LOGD_PREV_SIZE, DEFAULT_LOGD_RESTORE_SIZE)
            ?: DEFAULT_LOGD_RESTORE_SIZE

        if (ShellUtils.hasShizukuPermission()) {
            runQuickShizukuCommand("logcat -G ${shellQuote(prevSize)}")
            Log.d(TAG, "Restored logd buffer size to $prevSize")
            prefs.edit()
                .remove(KEY_LOGD_BUFFER_BUMPED)
                .remove(KEY_LOGD_PREV_SIZE)
                .apply()
        } else {
            Log.w(TAG, "Cannot restore logd buffer ($prevSize): Shizuku permission unavailable")
        }
    }

    private fun parseLogdSize(output: String?): String? {
        if (output.isNullOrBlank()) return null
        val firstLine = output.lineSequence().firstOrNull { it.contains("main", ignoreCase = true) }
            ?: output.lineSequence().firstOrNull()
            ?: return null
        val raw = LOGCAT_G_SIZE_REGEX.find(firstLine)?.groupValues?.getOrNull(1) ?: return null
        return raw.uppercase().removeSuffix("B")
    }

    private fun runQuickShizukuCommand(command: String): String? {
        if (!ShellUtils.hasShizukuPermission()) return null
        return runCatching {
            val process = ShizukuProcessHelper.newProcess(arrayOf("sh", "-c", command), null, "/")
                ?: return@runCatching null
            try {
                val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
                runCatching { process.errorStream.close() }
                process.waitFor()
                out
            } finally {
                process.destroy()
            }
        }.getOrNull()
    }

    private fun pruneOldSessions(context: Context, activeFileName: String?) {
        val dir = getLogsDir(context)
        val logFiles = dir.listFiles { file -> file.isFile && file.name.endsWith(LOG_FILE_EXT) }
            ?: return

        var totalBytes = logFiles.sumOf { it.length() }
        if (totalBytes <= MAX_TOTAL_BYTES) return

        val oldestFirst = logFiles.sortedBy { parseFileMetadata(it).first }
        for (file in oldestFirst) {
            if (totalBytes <= MAX_TOTAL_BYTES) break
            if (file.name == activeFileName) continue
            val size = file.length()
            val sidecar = sidecarFor(file)
            runCatching { if (sidecar.exists()) sidecar.delete() }
            if (runCatching { file.delete() }.getOrDefault(false)) {
                totalBytes -= size
            }
        }
    }

    private fun parseFileMetadata(file: File): Pair<Long, String> {
        val stem = file.name.removePrefix(LOG_FILE_PREFIX).removeSuffix(LOG_FILE_EXT)
        val sepIndex = stem.indexOf('_')
        if (sepIndex <= 0) {
            return file.lastModified() to "unknown"
        }
        val ts = stem.substring(0, sepIndex).toLongOrNull() ?: file.lastModified()
        val pkg = stem.substring(sepIndex + 1).ifBlank { "unknown" }
        return ts to pkg
    }

    private fun sidecarFor(logFile: File): File {
        val base = logFile.name.removeSuffix(LOG_FILE_EXT)
        return File(logFile.parentFile, "$base$SIDECAR_EXT")
    }

    private fun getSnapshotPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(SNAPSHOT_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"
}

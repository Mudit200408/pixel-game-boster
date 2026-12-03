package com.pixel.gamebooster.utils

import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import kotlin.math.roundToInt

object RefreshRateUtils {
    private const val TAG = "PixelGameBooster:RR"

    data class RefreshRateSnapshot(
        val minRate: Float,
        val peakRate: Float,
    )

    fun getCurrentSnapshot(context: Context): RefreshRateSnapshot {
        val min = runCatching {
            Settings.System.getFloat(context.contentResolver, "min_refresh_rate")
        }.getOrDefault(60f)
        val peak = runCatching {
            Settings.System.getFloat(context.contentResolver, "peak_refresh_rate")
        }.getOrDefault(getMaxSupportedRefreshRate(context).toFloat())
        return RefreshRateSnapshot(min, peak)
    }

    fun applyFixedRefreshRate(context: Context, rate: Float = getMaxSupportedRefreshRate(context).toFloat()) {
        val formatted = if (rate % 1f == 0f) rate.toInt().toString() else rate.toString()
        val overrides = ManagedSettingsRegistry.REFRESH_RATE_GROUP.associate { it.id to formatted }
        SystemSettingSnapshotManager.apply(
            context = context,
            settings = ManagedSettingsRegistry.REFRESH_RATE_GROUP,
            overrides = overrides,
        )
    }

    internal fun selectMaxRefreshRate(rates: List<Int>, fallbackHz: Int = 120): Int {
        return rates.filter { it > 0 }.maxOrNull() ?: fallbackHz
    }

    fun getMaxSupportedRefreshRate(context: Context): Int {
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching 120
            val activeMode = display.mode
            val allModes = display.supportedModes.orEmpty().toList()
            val sameResModes = if (activeMode != null) {
                allModes.filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
            } else {
                emptyList()
            }
            val rates = (sameResModes.ifEmpty { allModes })
                .map { it.refreshRate.roundToInt() }
            selectMaxRefreshRate(rates)
        }.getOrDefault(120)
    }

    fun resolveSupportedRefreshRate(context: Context, desiredHz: Int): Int {
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching desiredHz
            val activeMode = display.mode
            val allModes = display.supportedModes.orEmpty().toList()
            val sameResModes = if (activeMode != null) {
                allModes.filter {
                    it.physicalWidth == activeMode.physicalWidth &&
                        it.physicalHeight == activeMode.physicalHeight
                }
            } else {
                emptyList()
            }
            val rates = (sameResModes.ifEmpty { allModes })
                .map { it.refreshRate.roundToInt() }
                .filter { it > 0 }
                .distinct()
                .sorted()
            if (rates.isEmpty()) return@runCatching desiredHz
            if (desiredHz in rates) return@runCatching desiredHz
            rates.lastOrNull { it <= desiredHz } ?: rates.first()
        }.getOrDefault(desiredHz)
    }

    fun lockPreferredDisplayMode(context: Context, rate: Int = getMaxSupportedRefreshRate(context)): Boolean {
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            val mode = display?.mode
            val width = mode?.physicalWidth ?: 1080
            val height = mode?.physicalHeight ?: 2400
            val resolvedRate = resolveSupportedRefreshRate(context, rate)

            // cmd display set-user-preferred-display-mode <width> <height> <refreshRate> <displayId>
            val cmd = "cmd display set-user-preferred-display-mode $width $height $resolvedRate 0"
            ShellUtils.runCommand(context, cmd)
            Log.d(TAG, "Locked physical display mode to ${width}x${height}@${resolvedRate}Hz (requested=${rate}Hz)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to lock physical display mode", e)
            false
        }
    }

    fun resetPreferredDisplayMode(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        ShellUtils.runCommand(context, "cmd display clear-user-preferred-display-mode 0", onComplete)
        Log.d(TAG, "Cleared user preferred display mode")
    }

    fun restoreRefreshRate(context: Context, includePreferredDisplayReset: Boolean = true) {
        val ids = ManagedSettingsRegistry.REFRESH_RATE_GROUP.map { it.id }.toSet()
        val extraTail = if (includePreferredDisplayReset) {
            listOf("cmd display clear-user-preferred-display-mode 0")
        } else {
            emptyList()
        }
        SystemSettingSnapshotManager.restore(
            context = context,
            ids = ids,
            extraTailCommands = extraTail,
        )
    }
}

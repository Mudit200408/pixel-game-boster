package com.pixel.gamebooster.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.model.GameProfile
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.ui.components.PullTitleHeader
import com.pixel.gamebooster.ui.components.rememberPullTitleHeaderState
import com.pixel.gamebooster.ui.core.cards.IconToggleItem
import com.pixel.gamebooster.ui.core.containers.RoundedCardContainer
import com.pixel.gamebooster.ui.core.sliders.ConfigSliderItem
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import com.pixel.gamebooster.utils.GameModeManager
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun DisplayScreen(
    repo: SettingsRepository,
    scopedPackage: String? = null,
    scopedProfile: GameProfile? = null,
    modifier: Modifier = Modifier,
) {
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val isScoped = scopedPackage != null

    val currentProfileState = if (scopedPackage != null) {
        val initial = scopedProfile ?: repo.createDefaultEffectiveProfile(scopedPackage)
        repo.observeEffectiveProfile(scopedPackage).collectAsState(initial = initial)
    } else null
    val currentProfile = currentProfileState?.value

    val globalLockRefresh by repo.isLockRefreshRate.collectAsState()
    val globalDisableBrightness by repo.isDisableAutoBrightness.collectAsState()
    val globalLockBackGesture by repo.isLockBackGesture.collectAsState()
    val globalDownscaleEnabled by repo.isDownscaleEnabled.collectAsState()
    val globalDownscaleFactor by repo.downscaleFactor.collectAsState()

    val lockRefresh = currentProfile?.lockRefreshRate ?: globalLockRefresh
    val disableBrightness = currentProfile?.disableAutoBrightness ?: globalDisableBrightness
    val lockBackGesture = currentProfile?.lockBackGesture ?: globalLockBackGesture
    val downscaleEnabled = currentProfile?.downscaleEnabled ?: globalDownscaleEnabled
    val downscaleFactor = currentProfile?.downscaleFactor ?: globalDownscaleFactor

    fun updateScoped(transform: (GameProfile) -> GameProfile) {
        if (isScoped && currentProfile != null) {
            coroutineScope.launch {
                repo.saveProfile(transform(currentProfile).copy(customized = true))
            }
        }
    }

    val headerState = rememberPullTitleHeaderState()
    val adaptive = rememberAdaptiveLayoutInfo()
    val bottomPadding = if (adaptive.isCompactHeight) 68.dp else 96.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(headerState.nestedScrollConnection)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Gestural Pull Title Header
        PullTitleHeader(
            title = stringResource(R.string.display_header_title),
            state = headerState,
        )

        // Display & Refresh section
        DisplayRefreshSection(
            lockRefresh = lockRefresh,
            disableBrightness = disableBrightness,
            lockBackGesture = lockBackGesture,
            onLockRefreshChange = {
                if (isScoped) updateScoped { p -> p.copy(lockRefreshRate = it) }
                else repo.setLockRefreshRate(it)
            },
            onDisableBrightnessChange = {
                if (isScoped) updateScoped { p -> p.copy(disableAutoBrightness = it) }
                else repo.setDisableAutoBrightness(it)
            },
            onLockBackGestureChange = {
                if (isScoped) {
                    updateScoped { p -> p.copy(lockBackGesture = it) }
                    if (GameModeManager.isGameModeActive && GameModeManager.activeGamePackage == scopedPackage) {
                        GameModeManager.setBackGestureLock(context, it)
                    }
                } else {
                    repo.setLockBackGesture(it)
                    if (GameModeManager.isGameModeActive) {
                        GameModeManager.setBackGestureLock(context, it)
                    }
                }
            },
        )

        ResolutionScalingSection(
            downscaleEnabled = downscaleEnabled,
            downscaleFactor = downscaleFactor,
            onDownscaleEnabledChange = {
                if (isScoped) updateScoped { p -> p.copy(downscaleEnabled = it) }
                else repo.setDownscaleEnabled(it)
            },
            onDownscaleFactorChange = {
                if (isScoped) updateScoped { p -> p.copy(downscaleFactor = it) }
                else repo.setDownscaleFactor(it)
            },
        )

        // Notifications / DND section (moved from DashboardScreen)
        if (isScoped) {
            InterruptionControlScreen(
                repo = repo,
                scopedPackage = scopedPackage,
                scopedProfile = currentProfile ?: scopedProfile,
            )
        }
    }
}

@Composable
private fun DisplayRefreshSection(
    lockRefresh: Boolean,
    disableBrightness: Boolean,
    lockBackGesture: Boolean,
    onLockRefreshChange: (Boolean) -> Unit,
    onDisableBrightnessChange: (Boolean) -> Unit,
    onLockBackGestureChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val maxRefreshRateHz = remember(context) {
        com.pixel.gamebooster.utils.RefreshRateUtils.getMaxSupportedRefreshRate(context)
    }
    androidx.compose.material3.Text(
        text = stringResource(R.string.perf_section_display_refresh),
        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.perf_force_120hz_title, maxRefreshRateHz),
            subtitle = stringResource(R.string.perf_force_120hz_desc, maxRefreshRateHz),
            command = stringResource(R.string.perf_force_120hz_cmd, maxRefreshRateHz),
            icon = ImageVector.vectorResource(R.drawable.ic_hz_lock),
            isChecked = lockRefresh,
            onCheckedChange = onLockRefreshChange,
            index = 0,
            count = 2,
        )
          IconToggleItem(
            title = stringResource(R.string.perf_disable_auto_brightness_title),
            subtitle = stringResource(R.string.perf_disable_auto_brightness_desc),
            command = stringResource(R.string.perf_disable_auto_brightness_cmd),
            icon = Icons.Rounded.BrightnessAuto,
            isChecked = disableBrightness,
            onCheckedChange = onDisableBrightnessChange,
            index = 1,
            count = 2,
        )
    }

    androidx.compose.material3.Text(
        text = stringResource(R.string.perf_section_display_navigation),
        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
        color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
      
        IconToggleItem(
            title = stringResource(R.string.perf_lock_back_gesture_title),
            subtitle = stringResource(R.string.perf_lock_back_gesture_desc),
            command = stringResource(R.string.perf_lock_back_gesture_cmd),
            icon = Icons.Rounded.TouchApp,
            isChecked = lockBackGesture,
            onCheckedChange = onLockBackGestureChange,
            index = 0,
            count = 1,
        )
    }
}

@Composable
private fun ResolutionScalingSection(
    downscaleEnabled: Boolean,
    downscaleFactor: Float,
    onDownscaleEnabledChange: (Boolean) -> Unit,
    onDownscaleFactorChange: (Float) -> Unit,
) {
    val defaultLabel = stringResource(R.string.perf_downscale_value_default)

    Text(
        text = stringResource(R.string.perf_section_resolution_scaling),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    val itemCount = if (downscaleEnabled) 2 else 1
    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.perf_downscale_title),
            subtitle = stringResource(R.string.perf_downscale_desc),
            command = stringResource(R.string.perf_downscale_cmd),
            icon = Icons.Rounded.AspectRatio,
            isChecked = downscaleEnabled,
            onCheckedChange = onDownscaleEnabledChange,
            index = 0,
            count = itemCount,
        )
        if (downscaleEnabled) {
            val formattedScale = if (downscaleFactor >= 0.995f) {
                defaultLabel
            } else {
                val number = String.format(Locale.US, "%.2f", downscaleFactor).trimEnd('0').trimEnd('.')
                stringResource(R.string.perf_downscale_value_format, number)
            }
            ConfigSliderItem(
                title = stringResource(R.string.perf_downscale_factor_title),
                subtitle = stringResource(R.string.perf_downscale_factor_desc),
                value = downscaleFactor,
                onValueChange = { raw ->
                    val rounded = ((raw * 100f).roundToInt() / 100f).coerceIn(0.7f, 1.0f)
                    onDownscaleFactorChange(rounded)
                },
                valueRange = 0.7f..1.0f,
                steps = 5,
                increment = 0.05f,
                valueFormatter = { formattedScale },
                index = 1,
                count = itemCount,
            )
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                text = stringResource(R.string.perf_downscale_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 3,
            )
        }
    }
}

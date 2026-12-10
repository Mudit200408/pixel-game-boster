package com.pixel.gamebooster.ui.screens

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTetheringOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.model.GameProfile
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.ui.components.PullTitleHeader
import com.pixel.gamebooster.ui.components.rememberPullTitleHeaderState
import com.pixel.gamebooster.ui.core.cards.IconToggleItem
import com.pixel.gamebooster.ui.core.containers.RoundedCardContainer
import com.pixel.gamebooster.ui.theme.GoogleSansFlexRounded
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import com.pixel.gamebooster.utils.HapticUtil
import kotlinx.coroutines.launch

private const val AIRSYNC_PACKAGE = "com.sameerasw.airsync"

private fun isPackageInstalled(context: Context, packageName: String): Boolean {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

@Composable
fun NetworkSyncScreen(
    repo: SettingsRepository,
    scopedPackage: String? = null,
    scopedProfile: GameProfile? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isAirSyncInstalled = remember(context) { isPackageInstalled(context, AIRSYNC_PACKAGE) }
    val coroutineScope = rememberCoroutineScope()
    val isScoped = scopedPackage != null

    val currentProfileState = if (scopedPackage != null) {
        val initial = scopedProfile ?: repo.createDefaultEffectiveProfile(scopedPackage)
        repo.observeEffectiveProfile(scopedPackage).collectAsState(initial = initial)
    } else null
    val currentProfile = currentProfileState?.value

    val globalLowLatency by repo.isWifiLowLatency.collectAsState()
    val globalSuppressScans by repo.isWifiSuppressScans.collectAsState()
    val globalLockSufficiency by repo.isWifiLockSufficiency.collectAsState()
    val globalPreventArp by repo.isWifiPreventArp.collectAsState()
    val globalRestrictBgNetwork by repo.isRestrictBgNetwork.collectAsState()
    val globalDisablePrivateDns by repo.isDisablePrivateDns.collectAsState()
    val globalDisableNearbyScanning by repo.isDisableNearbyScanning.collectAsState()
    val globalDisableMobileDataAlwaysOn by repo.isDisableMobileDataAlwaysOn.collectAsState()
    val globalPauseSync by repo.isPauseAutoSync.collectAsState()
    val globalPauseAirSync by repo.isPauseAirSync.collectAsState()
    val airSyncToken by repo.airSyncToken.collectAsState()
    val globalBlockBatterySaver by repo.isBlockBatterySaver.collectAsState()

    val lowLatency = currentProfile?.wifiLowLatency ?: globalLowLatency
    val suppressScans = currentProfile?.wifiSuppressScans ?: globalSuppressScans
    val lockSufficiency = currentProfile?.wifiLockSufficiency ?: globalLockSufficiency
    val preventArp = currentProfile?.wifiPreventArp ?: globalPreventArp
    val restrictBgNetwork = currentProfile?.restrictBackgroundNetwork ?: globalRestrictBgNetwork
    val disablePrivateDns = currentProfile?.disablePrivateDns ?: globalDisablePrivateDns
    val disableNearbyScanning = currentProfile?.disableNearbyScanning ?: globalDisableNearbyScanning
    val disableMobileDataAlwaysOn = currentProfile?.disableMobileDataAlwaysOn ?: globalDisableMobileDataAlwaysOn
    val pauseSync = currentProfile?.pauseAutoSync ?: globalPauseSync
    val pauseAirSync = currentProfile?.pauseAirSync ?: globalPauseAirSync
    val blockBatterySaver = currentProfile?.blockBatterySaver ?: globalBlockBatterySaver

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
            .imePadding()
            .nestedScroll(headerState.nestedScrollConnection)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Gestural Pull Title Header (wraps to 2 lines, left aligned)
        PullTitleHeader(
            title = stringResource(R.string.net_header_title),
            state = headerState,
        )

        if (adaptive.isWideScreen) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Column 1: Wi-Fi Latency & Packet Loss Optimization cards
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NetworkWifiLatencySection(
                        lowLatency = lowLatency,
                        suppressScans = suppressScans,
                        lockSufficiency = lockSufficiency,
                        preventArp = preventArp,
                        restrictBgNetwork = restrictBgNetwork,
                        disablePrivateDns = disablePrivateDns,
                        disableNearbyScanning = disableNearbyScanning,
                        disableMobileDataAlwaysOn = disableMobileDataAlwaysOn,
                        onLowLatencyChange = {
                            if (isScoped) updateScoped { p -> p.copy(wifiLowLatency = it) }
                            else repo.setWifiLowLatency(it)
                        },
                        onSuppressScansChange = {
                            if (isScoped) updateScoped { p -> p.copy(wifiSuppressScans = it) }
                            else repo.setWifiSuppressScans(it)
                        },
                        onLockSufficiencyChange = {
                            if (isScoped) updateScoped { p -> p.copy(wifiLockSufficiency = it) }
                            else repo.setWifiLockSufficiency(it)
                        },
                        onPreventArpChange = {
                            if (isScoped) updateScoped { p -> p.copy(wifiPreventArp = it) }
                            else repo.setWifiPreventArp(it)
                        },
                        onRestrictBgNetworkChange = {
                            if (isScoped) updateScoped { p -> p.copy(restrictBackgroundNetwork = it) }
                            else repo.setRestrictBgNetwork(it)
                        },
                        onDisablePrivateDnsChange = {
                            if (isScoped) updateScoped { p -> p.copy(disablePrivateDns = it) }
                            else repo.setDisablePrivateDns(it)
                        },
                        onDisableNearbyScanningChange = {
                            if (isScoped) updateScoped { p -> p.copy(disableNearbyScanning = it) }
                            else repo.setDisableNearbyScanning(it)
                        },
                        onDisableMobileDataAlwaysOnChange = {
                            if (isScoped) updateScoped { p -> p.copy(disableMobileDataAlwaysOn = it) }
                            else repo.setDisableMobileDataAlwaysOn(it)
                        },
                    )
                }

                // Column 2: Background Sync, Power & AirSync cards
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NetworkBackgroundSyncSection(
                        pauseSync = pauseSync,
                        onPauseSyncChange = {
                            if (isScoped) updateScoped { p -> p.copy(pauseAutoSync = it) }
                            else repo.setPauseAutoSync(it)
                        },
                    )
                    NetworkPowerSection(
                        blockBatterySaver = blockBatterySaver,
                        onBlockBatterySaverChange = {
                            if (isScoped) updateScoped { p -> p.copy(blockBatterySaver = it) }
                            else repo.setBlockBatterySaver(it)
                        },
                    )
                    NetworkAirSyncSection(
                        isInstalled = isAirSyncInstalled,
                        pauseAirSync = pauseAirSync,
                        airSyncToken = airSyncToken,
                        onPauseAirSyncChange = {
                            if (isScoped) updateScoped { p -> p.copy(pauseAirSync = it) }
                            else repo.setPauseAirSync(it)
                        },
                        onAirSyncTokenChange = { repo.setAirSyncToken(it) },
                    )
                }
            }
        } else {
            // Single-column portrait layout
            NetworkWifiLatencySection(
                lowLatency = lowLatency,
                suppressScans = suppressScans,
                lockSufficiency = lockSufficiency,
                preventArp = preventArp,
                restrictBgNetwork = restrictBgNetwork,
                disablePrivateDns = disablePrivateDns,
                disableNearbyScanning = disableNearbyScanning,
                disableMobileDataAlwaysOn = disableMobileDataAlwaysOn,
                onLowLatencyChange = {
                    if (isScoped) updateScoped { p -> p.copy(wifiLowLatency = it) }
                    else repo.setWifiLowLatency(it)
                },
                onSuppressScansChange = {
                    if (isScoped) updateScoped { p -> p.copy(wifiSuppressScans = it) }
                    else repo.setWifiSuppressScans(it)
                },
                onLockSufficiencyChange = {
                    if (isScoped) updateScoped { p -> p.copy(wifiLockSufficiency = it) }
                    else repo.setWifiLockSufficiency(it)
                },
                onPreventArpChange = {
                    if (isScoped) updateScoped { p -> p.copy(wifiPreventArp = it) }
                    else repo.setWifiPreventArp(it)
                },
                onRestrictBgNetworkChange = {
                    if (isScoped) updateScoped { p -> p.copy(restrictBackgroundNetwork = it) }
                    else repo.setRestrictBgNetwork(it)
                },
                onDisablePrivateDnsChange = {
                    if (isScoped) updateScoped { p -> p.copy(disablePrivateDns = it) }
                    else repo.setDisablePrivateDns(it)
                },
                onDisableNearbyScanningChange = {
                    if (isScoped) updateScoped { p -> p.copy(disableNearbyScanning = it) }
                    else repo.setDisableNearbyScanning(it)
                },
                onDisableMobileDataAlwaysOnChange = {
                    if (isScoped) updateScoped { p -> p.copy(disableMobileDataAlwaysOn = it) }
                    else repo.setDisableMobileDataAlwaysOn(it)
                },
            )

            NetworkBackgroundSyncSection(
                pauseSync = pauseSync,
                onPauseSyncChange = {
                    if (isScoped) updateScoped { p -> p.copy(pauseAutoSync = it) }
                    else repo.setPauseAutoSync(it)
                },
            )
            NetworkPowerSection(
                blockBatterySaver = blockBatterySaver,
                onBlockBatterySaverChange = {
                    if (isScoped) updateScoped { p -> p.copy(blockBatterySaver = it) }
                    else repo.setBlockBatterySaver(it)
                },
            )
            NetworkAirSyncSection(
                isInstalled = isAirSyncInstalled,
                pauseAirSync = pauseAirSync,
                airSyncToken = airSyncToken,
                onPauseAirSyncChange = {
                    if (isScoped) updateScoped { p -> p.copy(pauseAirSync = it) }
                    else repo.setPauseAirSync(it)
                },
                onAirSyncTokenChange = { repo.setAirSyncToken(it) },
            )
        }
    }
}

@Composable
private fun NetworkWifiLatencySection(
    lowLatency: Boolean,
    suppressScans: Boolean,
    lockSufficiency: Boolean,
    preventArp: Boolean,
    restrictBgNetwork: Boolean,
    disablePrivateDns: Boolean,
    disableNearbyScanning: Boolean,
    disableMobileDataAlwaysOn: Boolean,
    onLowLatencyChange: (Boolean) -> Unit,
    onSuppressScansChange: (Boolean) -> Unit,
    onLockSufficiencyChange: (Boolean) -> Unit,
    onPreventArpChange: (Boolean) -> Unit,
    onRestrictBgNetworkChange: (Boolean) -> Unit,
    onDisablePrivateDnsChange: (Boolean) -> Unit,
    onDisableNearbyScanningChange: (Boolean) -> Unit,
    onDisableMobileDataAlwaysOnChange: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.net_section_wifi_latency),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.net_low_latency_title),
            subtitle = stringResource(R.string.net_low_latency_desc),
            command = stringResource(R.string.net_low_latency_cmd),
            icon = Icons.Rounded.Wifi,
            isChecked = lowLatency,
            onCheckedChange = onLowLatencyChange,
            index = 0,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_suppress_scans_title),
            subtitle = stringResource(R.string.net_suppress_scans_desc),
            command = stringResource(R.string.net_suppress_scans_cmd),
            icon = Icons.Rounded.Radar,
            isChecked = suppressScans,
            onCheckedChange = onSuppressScansChange,
            index = 1,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_lock_sufficiency_title),
            subtitle = stringResource(R.string.net_lock_sufficiency_desc),
            command = stringResource(R.string.net_lock_sufficiency_cmd),
            icon = Icons.Rounded.NetworkCheck,
            isChecked = lockSufficiency,
            onCheckedChange = onLockSufficiencyChange,
            index = 2,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_prevent_arp_title),
            subtitle = stringResource(R.string.net_prevent_arp_desc),
            command = stringResource(R.string.net_prevent_arp_cmd),
            icon = Icons.Rounded.WifiTetheringOff,
            isChecked = preventArp,
            onCheckedChange = onPreventArpChange,
            index = 3,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_restrict_bg_network_title),
            subtitle = stringResource(R.string.net_restrict_bg_network_desc),
            command = stringResource(R.string.net_restrict_bg_network_cmd),
            icon = Icons.Rounded.NetworkCheck,
            isChecked = restrictBgNetwork,
            onCheckedChange = onRestrictBgNetworkChange,
            index = 4,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_disable_private_dns_title),
            subtitle = stringResource(R.string.net_disable_private_dns_desc),
            command = stringResource(R.string.net_disable_private_dns_cmd),
            icon = Icons.Rounded.Dns,
            isChecked = disablePrivateDns,
            onCheckedChange = onDisablePrivateDnsChange,
            index = 5,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_disable_nearby_scanning_title),
            subtitle = stringResource(R.string.net_disable_nearby_scanning_desc),
            command = stringResource(R.string.net_disable_nearby_scanning_cmd),
            icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
            isChecked = disableNearbyScanning,
            onCheckedChange = onDisableNearbyScanningChange,
            index = 6,
            count = 8,
        )
        IconToggleItem(
            title = stringResource(R.string.net_disable_mobile_data_always_on_title),
            subtitle = stringResource(R.string.net_disable_mobile_data_always_on_desc),
            command = stringResource(R.string.net_disable_mobile_data_always_on_cmd),
            icon = Icons.Rounded.SignalCellularOff,
            isChecked = disableMobileDataAlwaysOn,
            onCheckedChange = onDisableMobileDataAlwaysOnChange,
            index = 7,
            count = 8,
        )
    }
}

@Composable
private fun NetworkBackgroundSyncSection(
    pauseSync: Boolean,
    onPauseSyncChange: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.net_section_sync),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.net_pause_sync_title),
            subtitle = stringResource(R.string.net_pause_sync_desc),
            command = stringResource(R.string.net_pause_sync_cmd),
            icon = Icons.Rounded.SyncDisabled,
            isChecked = pauseSync,
            onCheckedChange = onPauseSyncChange,
            index = 0,
            count = 1,
        )
    }
}

@Composable
private fun NetworkAirSyncSection(
    isInstalled: Boolean,
    pauseAirSync: Boolean,
    airSyncToken: String,
    onPauseAirSyncChange: (Boolean) -> Unit,
    onAirSyncTokenChange: (String) -> Unit,
) {
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    var tokenVisible by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    var draftToken by remember { mutableStateOf(airSyncToken) }

    LaunchedEffect(airSyncToken, isFocused) {
        if (!isFocused && draftToken != airSyncToken) {
            draftToken = airSyncToken
        }
    }

    val effectiveChecked = isInstalled && pauseAirSync
    val cardContainerColor = if (effectiveChecked) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }

    Text(
        text = stringResource(R.string.net_section_airsync),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cardContainerColor,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!isInstalled) Modifier.alpha(0.5f) else Modifier),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            IconToggleItem(
                title = stringResource(R.string.net_pause_airsync_title),
                subtitle = stringResource(
                    if (isInstalled) {
                        R.string.net_pause_airsync_desc
                    } else {
                        R.string.net_airsync_not_installed
                    },
                ),
                command = stringResource(R.string.net_pause_airsync_cmd),
                icon = ImageVector.vectorResource(R.drawable.ic_airsync),
                isChecked = effectiveChecked,
                onCheckedChange = onPauseAirSyncChange,
                enabled = isInstalled,
                index = 0,
                count = 1,
            )

            AnimatedVisibility(
                visible = effectiveChecked,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.net_airsync_token_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    OutlinedTextField(
                        value = draftToken,
                        onValueChange = { draftToken = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.net_airsync_token_placeholder),
                                style = TextStyle(fontFamily = GoogleSansFlexRounded),
                            )
                        },
                        supportingText = {
                            Text(
                                text = stringResource(R.string.net_airsync_token_helper),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                            )
                        },
                        visualTransformation = if (tokenVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onAirSyncTokenChange(draftToken.trim())
                                focusManager.clearFocus()
                            },
                        ),
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        tokenVisible = !tokenVisible
                                    },
                                ) {
                                    Icon(
                                        imageVector = if (tokenVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (tokenVisible) {
                                                R.string.net_airsync_token_hide
                                            } else {
                                                R.string.net_airsync_token_show
                                            },
                                        ),
                                    )
                                }
                                if (isFocused) {
                                    IconButton(
                                        onClick = {
                                            HapticUtil.performVirtualKeyHaptic(view)
                                            onAirSyncTokenChange(draftToken.trim())
                                            focusManager.clearFocus()
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = stringResource(R.string.net_airsync_token_save),
                                        )
                                    }
                                } else if (draftToken.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            HapticUtil.performVirtualKeyHaptic(view)
                                            draftToken = ""
                                            onAirSyncTokenChange("")
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Clear,
                                            contentDescription = stringResource(R.string.net_airsync_token_clear),
                                        )
                                    }
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                isFocused = focusState.isFocused
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkPowerSection(
    blockBatterySaver: Boolean,
    onBlockBatterySaverChange: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.net_section_power),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
       
        IconToggleItem(
            title = stringResource(R.string.net_block_battery_saver_title),
            subtitle = stringResource(R.string.net_block_battery_saver_desc),
            command = stringResource(R.string.net_block_battery_saver_cmd),
            icon = Icons.Rounded.BatteryAlert,
            isChecked = blockBatterySaver,
            onCheckedChange = onBlockBatterySaverChange,
            index = 0,
            count = 1,
        )
    }
}

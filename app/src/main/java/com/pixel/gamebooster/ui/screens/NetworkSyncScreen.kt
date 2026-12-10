package com.pixel.gamebooster.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTetheringOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import kotlinx.coroutines.launch

@Composable
fun NetworkSyncScreen(
    repo: SettingsRepository,
    scopedPackage: String? = null,
    scopedProfile: GameProfile? = null,
    modifier: Modifier = Modifier,
) {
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

                // Column 2: Background Sync & Power cards
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NetworkBackgroundSyncSection(
                        pauseSync = pauseSync,
                        pauseAirSync = pauseAirSync,
                        onPauseSyncChange = {
                            if (isScoped) updateScoped { p -> p.copy(pauseAutoSync = it) }
                            else repo.setPauseAutoSync(it)
                        },
                        onPauseAirSyncChange = {
                            if (isScoped) updateScoped { p -> p.copy(pauseAirSync = it) }
                            else repo.setPauseAirSync(it)
                        },
                    )
                    NetworkPowerSection(
                        blockBatterySaver = blockBatterySaver,
                        onBlockBatterySaverChange = {
                            if (isScoped) updateScoped { p -> p.copy(blockBatterySaver = it) }
                            else repo.setBlockBatterySaver(it)
                        },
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
                pauseAirSync = pauseAirSync,
                onPauseSyncChange = {
                    if (isScoped) updateScoped { p -> p.copy(pauseAutoSync = it) }
                    else repo.setPauseAutoSync(it)
                },
                onPauseAirSyncChange = {
                    if (isScoped) updateScoped { p -> p.copy(pauseAirSync = it) }
                    else repo.setPauseAirSync(it)
                },
            )
            NetworkPowerSection(
                blockBatterySaver = blockBatterySaver,
                onBlockBatterySaverChange = {
                    if (isScoped) updateScoped { p -> p.copy(blockBatterySaver = it) }
                    else repo.setBlockBatterySaver(it)
                },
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
    pauseAirSync: Boolean,
    onPauseSyncChange: (Boolean) -> Unit,
    onPauseAirSyncChange: (Boolean) -> Unit,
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
            count = 2,
        )
        IconToggleItem(
            title = stringResource(R.string.net_pause_airsync_title),
            subtitle = stringResource(R.string.net_pause_airsync_desc),
            command = stringResource(R.string.net_pause_airsync_cmd),
            icon = ImageVector.vectorResource(R.drawable.ic_airsync),
            isChecked = pauseAirSync,
            onCheckedChange = onPauseAirSyncChange,
            index = 1,
            count = 2,
        )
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

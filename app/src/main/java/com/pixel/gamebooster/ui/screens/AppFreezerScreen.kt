package com.pixel.gamebooster.ui.screens

import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import com.pixel.gamebooster.utils.GameModeManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.model.GameProfile
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.ui.components.PullTitleHeader
import com.pixel.gamebooster.ui.components.rememberPullTitleHeaderState
import com.pixel.gamebooster.ui.core.cards.IconToggleItem
import com.pixel.gamebooster.ui.core.containers.RoundedCardContainer
import com.pixel.gamebooster.ui.core.pickers.SegmentedPicker
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import com.pixel.gamebooster.ui.util.rememberAppInfo
import com.pixel.gamebooster.utils.HapticUtil
import com.pixel.gamebooster.utils.ShellUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun AppFreezerScreen(
    repo: SettingsRepository,
    onOpenAppSelectionSheet: () -> Unit,
    onOpenServicesSheet: () -> Unit,
    scopedPackage: String? = null,
    scopedProfile: GameProfile? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val pm = context.packageManager

    val isScoped = scopedPackage != null
    val currentProfileState = if (scopedPackage != null) {
        val initial = scopedProfile ?: repo.createDefaultEffectiveProfile(scopedPackage)
        repo.observeEffectiveProfile(scopedPackage).collectAsState(initial = initial)
    } else null
    val currentProfile = currentProfileState?.value

    val globalSuspendedApps by repo.suspendedApps.collectAsState()
    val globalAppOpsApps by repo.appOpsApps.collectAsState()
    val suspendedServices by repo.suspendedServices.collectAsState()
    val globalDisableQuickTap by repo.isDisableQuickTap.collectAsState()

    val suspendedApps = currentProfile?.suspendedApps ?: globalSuspendedApps
    val appOpsApps = currentProfile?.appOpsApps ?: globalAppOpsApps
    val disableQuickTap = currentProfile?.disableQuickTap ?: globalDisableQuickTap

    val onRemoveApp: (String) -> Unit = { pkg ->
        if (isScoped && currentProfile != null) {
            val updated = currentProfile.copy(
                customized = true,
                suspendedApps = currentProfile.suspendedApps - pkg,
                appOpsApps = currentProfile.appOpsApps - pkg,
            )
            scope.launch {
                if (GameModeManager.isGameModeActive) {
                    ShellUtils.runCommand(context, "cmd package unsuspend --user 0 $pkg && cmd package unstop --user 0 $pkg && cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
                }
                repo.saveProfile(updated)
            }
        } else {
            scope.launch {
                if (GameModeManager.isGameModeActive) {
                    ShellUtils.runCommand(context, "cmd package unsuspend --user 0 $pkg && cmd package unstop --user 0 $pkg && cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
                }
                repo.setSuspendedApps(suspendedApps - pkg)
            }
        }
    }

    val onFreezeModeChange: (String, Boolean) -> Unit = { pkg, useAppOps ->
        if (isScoped && currentProfile != null) {
            val nextAppOps = if (useAppOps) {
                currentProfile.appOpsApps + pkg
            } else {
                currentProfile.appOpsApps - pkg
            }
            scope.launch {
                repo.saveProfile(currentProfile.copy(customized = true, appOpsApps = nextAppOps))
            }
        } else {
            repo.setAppFreezeMode(pkg, useAppOps)
        }
    }

    val onDisableQuickTapChange: (Boolean) -> Unit = { value ->
        if (isScoped && currentProfile != null) {
            scope.launch {
                repo.saveProfile(currentProfile.copy(customized = true, disableQuickTap = value))
            }
        } else {
            repo.setDisableQuickTap(value)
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
            title = stringResource(R.string.freezer_header_title),
            state = headerState,
        )

        if (adaptive.isWideScreen) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // Column 1: Available Process Management options & warning note
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FreezerProcessManagementSection(
                        suspendedAppsCount = suspendedApps.size,
                        suspendedServicesCount = suspendedServices.size,
                        onOpenAppSelectionSheet = onOpenAppSelectionSheet,
                        onOpenServicesSheet = onOpenServicesSheet,
                        disableQuickTap = disableQuickTap,
                        onDisableQuickTapChange = onDisableQuickTapChange,
                    )
                    FreezerWarningNote()
                }

                // Column 2: Configured Applications List
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FreezerConfiguredAppsSection(
                        suspendedApps = suspendedApps,
                        appOpsApps = appOpsApps,
                        pm = pm,
                        view = view,
                        onFreezeModeChange = onFreezeModeChange,
                        onRemoveApp = onRemoveApp,
                    )
                }
            }
        } else {
            // Single-column portrait layout: options first, then configured apps list at bottom
            FreezerProcessManagementSection(
                suspendedAppsCount = suspendedApps.size,
                suspendedServicesCount = suspendedServices.size,
                onOpenAppSelectionSheet = onOpenAppSelectionSheet,
                onOpenServicesSheet = onOpenServicesSheet,
                disableQuickTap = disableQuickTap,
                onDisableQuickTapChange = onDisableQuickTapChange,
            )

            FreezerConfiguredAppsSection(
                suspendedApps = suspendedApps,
                appOpsApps = appOpsApps,
                pm = pm,
                view = view,
                onFreezeModeChange = onFreezeModeChange,
                onRemoveApp = onRemoveApp,
            )

            // Suspension Disclaimer / Warning Note at end of screen
            FreezerWarningNote()
        }
    }
}

@Composable
private fun FreezerConfiguredAppsSection(
    suspendedApps: Set<String>,
    appOpsApps: Set<String>,
    pm: PackageManager,
    view: View,
    onFreezeModeChange: (String, Boolean) -> Unit,
    onRemoveApp: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.freezer_section_configured_apps, suspendedApps.size),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    if (suspendedApps.isEmpty()) {
        RoundedCardContainer {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.freezer_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.freezer_empty_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        RoundedCardContainer {
            suspendedApps.toList().forEach { pkg ->
                val appInfo = rememberAppInfo(pkg, iconSizePx = 96)
                val label = appInfo?.label ?: pkg
                val iconBitmap = appInfo?.icon

                val suspendLabel = stringResource(R.string.freezer_mode_force_stop_suspend)
                val appOpsLabel = stringResource(R.string.freezer_mode_appops)
                val useAppOps = pkg in appOpsApps
                var isExpanded by remember(pkg) { mutableStateOf(false) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable {
                            HapticUtil.performVirtualKeyHaptic(view)
                            isExpanded = !isExpanded
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            if (iconBitmap != null) {
                                Image(
                                    bitmap = iconBitmap,
                                    contentDescription = label,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Apps,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            Column {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = pkg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (useAppOps) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                            ) {
                                Text(
                                    text = if (useAppOps) appOpsLabel else suspendLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (useAppOps) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }

                            IconButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    isExpanded = !isExpanded
                                },
                            ) {
                                Icon(
                                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = stringResource(R.string.freezer_cd_expand_mode, label),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            IconButton(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    onRemoveApp(pkg)
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.freezer_cd_unfreeze, label),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 2.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SegmentedPicker(
                                    options = listOf(false, true),
                                    selectedOption = useAppOps,
                                    onOptionSelected = { selectedAppOps ->
                                        onFreezeModeChange(pkg, selectedAppOps)
                                    },
                                    labelProvider = { isAppOps ->
                                        if (isAppOps) appOpsLabel else suspendLabel
                                    },
                                )
                                Text(
                                    text = stringResource(
                                        if (useAppOps) R.string.freezer_mode_appops_desc else R.string.freezer_mode_suspend_desc,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FreezerProcessManagementSection(
    suspendedAppsCount: Int,
    suspendedServicesCount: Int,
    onOpenAppSelectionSheet: () -> Unit,
    onOpenServicesSheet: () -> Unit,
    disableQuickTap: Boolean,
    onDisableQuickTapChange: (Boolean) -> Unit,
) {
    Text(
        text = stringResource(R.string.freezer_section_process_management),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp),
    )

    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.freezer_user_apps_title),
            subtitle = stringResource(R.string.freezer_user_apps_desc, suspendedAppsCount),
            command = stringResource(R.string.freezer_user_apps_cmd),
            icon = Icons.Rounded.Apps,
            showToggle = false,
            onClick = onOpenAppSelectionSheet,
            trailingContent = {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            index = 0,
            count = 2,
        )
        IconToggleItem(
            title = stringResource(R.string.freezer_google_services_title),
            subtitle = stringResource(R.string.freezer_google_services_desc, suspendedServicesCount),
            command = stringResource(R.string.freezer_google_services_cmd),
            icon = Icons.Rounded.SettingsSuggest,
            showToggle = false,
            onClick = onOpenServicesSheet,
            trailingContent = {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            index = 1,
            count = 2,
        )
    }

    RoundedCardContainer {
        IconToggleItem(
            title = stringResource(R.string.freezer_disable_quick_tap_title),
            subtitle = stringResource(R.string.freezer_disable_quick_tap_desc),
            command = stringResource(R.string.freezer_disable_quick_tap_cmd),
            icon = Icons.Rounded.TouchApp,
            isChecked = disableQuickTap,
            onCheckedChange = onDisableQuickTapChange,
            index = 0,
            count = 1,
        )
    }
}

@Composable
private fun FreezerWarningNote() {
    val warningDesc = stringResource(R.string.freezer_warning_desc)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(16.dp)
                .padding(top = 2.dp),
        )
        val warningPrefix = stringResource(R.string.freezer_warning_prefix)
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                    append(warningPrefix)
                }
                append(warningDesc)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

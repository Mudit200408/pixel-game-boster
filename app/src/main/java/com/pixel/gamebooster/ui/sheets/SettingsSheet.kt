package com.pixel.gamebooster.ui.sheets

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.backup.ConfigBackupManager
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.update.OtaUpdater
import com.pixel.gamebooster.interruption.DNDManager
import com.pixel.gamebooster.ui.core.cards.IconToggleItem
import com.pixel.gamebooster.ui.core.containers.RoundedCardContainer
import com.pixel.gamebooster.ui.core.dialogs.ShizukuPairingDialog
import com.pixel.gamebooster.ui.core.pickers.SegmentedPicker
import com.pixel.gamebooster.ui.theme.GrantedGreen
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import com.pixel.gamebooster.utils.HapticUtil
import com.pixel.gamebooster.utils.PermissionHelper
import com.pixel.gamebooster.utils.ShellUtils
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PermissionItem(
    val id: String,
    val title: String,
    val description: String,
    val isGranted: Boolean,
    val icon: ImageVector,
    val onFix: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    repo: SettingsRepository,
    onDismissRequest: () -> Unit,
    onNavigateToDiagnostics: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val themeMode by repo.themeMode.collectAsState()
    val isTactileHaptics by repo.isTactileHaptics.collectAsState()
    val isGameModeToastEnabled by repo.isGameModeToastEnabled.collectAsState()

    var isShizukuGranted by remember { mutableStateOf(ShellUtils.hasPermission(context)) }
    var isDndGranted by remember { mutableStateOf(PermissionHelper.hasDndAccess(context)) }
    var isAccessibilityGranted by remember { mutableStateOf(PermissionHelper.isAccessibilityServiceEnabled(context)) }
    var isUsageStatsGranted by remember { mutableStateOf(PermissionHelper.hasUsageStatsPermission(context)) }
    var isNotificationGranted by remember { mutableStateOf(PermissionHelper.hasNotificationPermission(context)) }
    var isOverlayGranted by remember { mutableStateOf(PermissionHelper.hasOverlayPermission(context)) }
    var isWriteSettingsGranted by remember { mutableStateOf(PermissionHelper.hasWriteSettingsPermission(context)) }
    var showPairingDialog by remember { mutableStateOf(false) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<OtaUpdater.OtaReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()

    val currentVersionName = remember(context) { OtaUpdater.getCurrentVersionName(context) }
    val upToDateTemplate = stringResource(R.string.settings_ota_up_to_date)
    val checkErrorText = stringResource(R.string.settings_ota_check_error)
    val downloadErrorText = stringResource(R.string.settings_ota_download_error)
    val installPermissionText = stringResource(R.string.settings_ota_install_permission)

    val exportSuccessTemplate = stringResource(R.string.settings_backup_export_success)
    val exportErrorText = stringResource(R.string.settings_backup_export_error)
    val importSuccessTemplate = stringResource(R.string.settings_backup_import_success)
    val importErrorText = stringResource(R.string.settings_backup_import_error)

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = ConfigBackupManager.exportToUri(context, uri)
                val msg = result.fold(
                    onSuccess = { String.format(Locale.getDefault(), exportSuccessTemplate, it.preferencesCount, it.profilesCount) },
                    onFailure = { exportErrorText },
                )
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
        }
    }

    fun refreshPermissions() {
        isShizukuGranted = ShellUtils.hasPermission(context)
        isDndGranted = PermissionHelper.hasDndAccess(context)
        isAccessibilityGranted = PermissionHelper.isAccessibilityServiceEnabled(context)
        isUsageStatsGranted = PermissionHelper.hasUsageStatsPermission(context)
        isNotificationGranted = PermissionHelper.hasNotificationPermission(context)
        isOverlayGranted = PermissionHelper.hasOverlayPermission(context)
        isWriteSettingsGranted = PermissionHelper.hasWriteSettingsPermission(context)
    }

    DisposableEffect(lifecycleOwner) {
        val shizukuHandle = PermissionHelper.registerShizukuListeners {
            refreshPermissions()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            PermissionHelper.unregisterShizukuListeners(shizukuHandle)
        }
    }

    val maxRefreshRateHz = remember(context) {
        com.pixel.gamebooster.utils.RefreshRateUtils.getMaxSupportedRefreshRate(context)
    }
    val permissionItems = listOf(
        PermissionItem(
            id = "shizuku",
            title = stringResource(R.string.settings_perm_shizuku_title),
            description = stringResource(R.string.settings_perm_shizuku_desc, maxRefreshRateHz),
            isGranted = isShizukuGranted,
            icon = Icons.Rounded.Terminal,
            onFix = {
                if (ShellUtils.isShizukuAvailable()) {
                    PermissionHelper.requestShizukuPermission()
                } else {
                    showPairingDialog = true
                }
            },
        ),
        PermissionItem(
            id = "dnd",
            title = stringResource(R.string.perm_dnd_title),
            description = stringResource(R.string.perm_dnd_desc),
            isGranted = isDndGranted,
            icon = Icons.Rounded.DoNotDisturbOn,
            onFix = {
                if (isShizukuGranted) {
                    PermissionHelper.grantDndAccessViaShizuku(context) { granted ->
                        if (granted) {
                            DNDManager.getOrCreateGamingZenRuleId(context)
                        }
                        refreshPermissions()
                    }
                } else {
                    PermissionHelper.openDndSettings(context)
                }
            },
        ),
        PermissionItem(
            id = "accessibility",
            title = stringResource(R.string.settings_perm_accessibility_title),
            description = stringResource(R.string.settings_perm_accessibility_desc),
            isGranted = isAccessibilityGranted,
            icon = Icons.Rounded.AccessibilityNew,
            onFix = { PermissionHelper.openAccessibilitySettings(context) },
        ),
        PermissionItem(
            id = "usage",
            title = stringResource(R.string.settings_perm_usage_title),
            description = stringResource(R.string.settings_perm_usage_desc),
            isGranted = isUsageStatsGranted,
            icon = Icons.Rounded.QueryStats,
            onFix = { PermissionHelper.openUsageStatsSettings(context) },
        ),
        PermissionItem(
            id = "notification",
            title = stringResource(R.string.settings_perm_notification_title),
            description = stringResource(R.string.settings_perm_notification_desc),
            isGranted = isNotificationGranted,
            icon = Icons.Rounded.Notifications,
            onFix = { PermissionHelper.openNotificationSettings(context) },
        ),
        PermissionItem(
            id = "overlay",
            title = stringResource(R.string.perm_overlay_title),
            description = stringResource(R.string.perm_overlay_desc),
            isGranted = isOverlayGranted,
            icon = Icons.Rounded.Layers,
            onFix = {
                if (isShizukuGranted) {
                    PermissionHelper.grantOverlayPermissionViaShizuku(context) {
                        refreshPermissions()
                    }
                } else {
                    PermissionHelper.openOverlaySettings(context)
                }
            },
        ),
        PermissionItem(
            id = "write_settings",
            title = stringResource(R.string.perm_write_settings_title),
            description = stringResource(R.string.perm_write_settings_desc),
            isGranted = isWriteSettingsGranted,
            icon = Icons.Rounded.Tune,
            onFix = {
                if (isShizukuGranted) {
                    PermissionHelper.grantWriteSettingsViaShizuku(context) {
                        refreshPermissions()
                    }
                } else {
                    PermissionHelper.openWriteSettings(context)
                }
            },
        ),
    )

    val (grantedList, missingList) = permissionItems.partition { it.isGranted }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val configuration = LocalConfiguration.current
    val adaptive = rememberAdaptiveLayoutInfo()
    val maxHeight = when {
        adaptive.isCompactHeight -> 260.dp
        adaptive.isTablet -> (configuration.screenHeightDp * 0.70f).dp
        else -> (configuration.screenHeightDp * 0.85f).dp
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetMaxWidth = 600.dp,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                // Header - Clean "Settings" title only
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconButton(
                        onClick = {
                            HapticUtil.performUIHaptic(view)
                            onDismissRequest()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.settings_cd_close),
                        )
                    }
                }
            }

            item {
                // Appearance Section
                Text(
                    text = stringResource(R.string.settings_section_appearance),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_theme_mode),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val lightLabel = stringResource(R.string.settings_theme_light)
                        val darkLabel = stringResource(R.string.settings_theme_dark)
                        val systemLabel = stringResource(R.string.settings_theme_system)
                        SegmentedPicker(
                            items = listOf(0, 1, 2),
                            selectedItem = themeMode,
                            onItemSelected = { repo.setThemeMode(it) },
                            labelProvider = {
                                when (it) {
                                    1 -> lightLabel
                                    2 -> darkLabel
                                    else -> systemLabel
                                }
                            },
                            iconProvider = {
                                when (it) {
                                    1 -> Icons.Rounded.LightMode
                                    2 -> Icons.Rounded.DarkMode
                                    else -> Icons.Rounded.BrightnessAuto
                                }
                            },
                        )
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.settings_section_preferences),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            item {
                RoundedCardContainer {
                    IconToggleItem(
                        title = stringResource(R.string.settings_tactile_haptics_title),
                        subtitle = stringResource(R.string.settings_tactile_haptics_desc),
                        icon = Icons.Rounded.Vibration,
                        checked = isTactileHaptics,
                        onCheckedChange = { repo.setTactileHaptics(it) },
                        index = 0,
                        count = 2,
                    )
                    IconToggleItem(
                        title = stringResource(R.string.settings_game_mode_toast_title),
                        subtitle = stringResource(R.string.settings_game_mode_toast_desc),
                        icon = Icons.Rounded.Notifications,
                        checked = isGameModeToastEnabled,
                        onCheckedChange = { repo.setGameModeToastEnabled(it) },
                        index = 1,
                        count = 2,
                    )
                }
            }

            item {
                Text(
                    text = stringResource(R.string.settings_section_updates),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                RoundedCardContainer {
                    IconToggleItem(
                        title = stringResource(R.string.settings_diagnostics_title),
                        subtitle = stringResource(R.string.settings_diagnostics_desc),
                        icon = Icons.Rounded.BugReport,
                        showToggle = false,
                        onClick = {
                            onDismissRequest()
                            onNavigateToDiagnostics()
                        },
                        trailingContent = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.diagnostics_beta_tag),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        index = 0,
                        count = 1,
                    )
                }
            }

            item {
                Text(
                    text = stringResource(R.string.settings_section_backup),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                RoundedCardContainer {
                    IconToggleItem(
                        title = stringResource(R.string.settings_backup_export_title),
                        subtitle = stringResource(R.string.settings_backup_export_desc),
                        icon = Icons.Rounded.UploadFile,
                        showToggle = false,
                        onClick = {
                            val dateStamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                            exportLauncher.launch("pixel-game-booster-backup-$dateStamp.json")
                        },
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
                        title = stringResource(R.string.settings_backup_import_title),
                        subtitle = stringResource(R.string.settings_backup_import_desc),
                        icon = Icons.Rounded.Download,
                        showToggle = false,
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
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
            }

            item {
                Text(
                    text = stringResource(R.string.settings_section_updates),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                RoundedCardContainer {
                    IconToggleItem(
                        title = stringResource(R.string.settings_ota_title),
                        subtitle = if (isCheckingUpdate) {
                            stringResource(R.string.settings_ota_checking)
                        } else {
                            stringResource(R.string.settings_ota_desc, currentVersionName)
                        },
                        icon = Icons.Rounded.SystemUpdate,
                        showToggle = false,
                        enabled = !isCheckingUpdate,
                        onClick = {
                            isCheckingUpdate = true
                            scope.launch {
                                val result = OtaUpdater.checkForUpdate(context)
                                isCheckingUpdate = false
                                result.fold(
                                    onSuccess = { checkResult ->
                                        when (checkResult) {
                                            is OtaUpdater.UpdateCheckResult.UpdateAvailable -> {
                                                availableUpdate = checkResult.release
                                            }
                                            is OtaUpdater.UpdateCheckResult.UpToDate -> {
                                                Toast.makeText(
                                                    context,
                                                    String.format(Locale.getDefault(), upToDateTemplate, checkResult.currentVersion),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    },
                                    onFailure = {
                                        Toast.makeText(context, checkErrorText, Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                        },
                        trailingContent = {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        index = 0,
                        count = 1,
                    )
                }
            }

            item {
                // Permissions Section - Clean "Permissions" title only
                Text(
                    text = stringResource(R.string.settings_section_permissions),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }

            if (missingList.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = stringResource(R.string.settings_cd_all_perms_granted),
                                tint = GrantedGreen,
                                modifier = Modifier.size(32.dp),
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.settings_all_perms_granted),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.settings_all_perms_granted_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
                item {
                    Text(
                        text = stringResource(R.string.settings_action_required, missingList.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }

                items(missingList, key = { it.id }) { perm ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.errorContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = perm.icon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Text(
                                    text = perm.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                text = perm.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    perm.onFix()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.align(Alignment.End),
                            ) {
                                Text(stringResource(R.string.settings_grant_permission))
                            }
                        }
                    }
                }

                if (grantedList.isNotEmpty()) {
                    item {
                        RoundedCardContainer {
                            grantedList.forEachIndexed { index, perm ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceContainer)
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = stringResource(R.string.settings_cd_granted),
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = perm.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = perm.description,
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

            item {
                // About Footer - Clean minimal text without background card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_app_name),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    val fallbackVersion = stringResource(R.string.settings_version_fallback)
                    val appVersion = remember(context, fallbackVersion) {
                        runCatching {
                            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                        }.getOrNull().orEmpty().ifBlank { fallbackVersion }
                    }
                    Text(
                        text = stringResource(R.string.settings_version, appVersion),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    if (showPairingDialog) {
        ShizukuPairingDialog(
            onDismissRequest = {
                showPairingDialog = false
                refreshPermissions()
            },
        )
    }

    pendingRestoreUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestoreUri = null },
            title = { Text(stringResource(R.string.settings_backup_restore_dialog_title)) },
            text = { Text(stringResource(R.string.settings_backup_restore_dialog_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        pendingRestoreUri = null
                        scope.launch {
                            val result = ConfigBackupManager.importFromUri(context, uri)
                            val msg = result.fold(
                                onSuccess = { String.format(Locale.getDefault(), importSuccessTemplate, it.preferencesCount, it.profilesCount) },
                                onFailure = { importErrorText },
                            )
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_backup_restore_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        pendingRestoreUri = null
                    },
                ) {
                    Text(stringResource(R.string.settings_backup_restore_cancel))
                }
            },
        )
    }

    availableUpdate?.let { release ->
        AlertDialog(
            onDismissRequest = {
                if (!isDownloadingUpdate) availableUpdate = null
            },
            title = { Text(stringResource(R.string.settings_ota_dialog_title, release.tagName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (release.apkSizeBytes > 0) {
                        val sizeMb = String.format(Locale.US, "%.1f MB", release.apkSizeBytes / (1024.0 * 1024.0))
                        Text(
                            text = stringResource(R.string.settings_ota_size, sizeMb),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (release.releaseNotes.isNotBlank()) {
                        Text(
                            text = release.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isDownloadingUpdate) {
                        val pct = (downloadProgress * 100).toInt().coerceIn(0, 100)
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.settings_ota_downloading, pct),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isDownloadingUpdate,
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        if (!OtaUpdater.canRequestPackageInstalls(context)) {
                            Toast.makeText(context, installPermissionText, Toast.LENGTH_LONG).show()
                            context.startActivity(OtaUpdater.createInstallPermissionIntent(context))
                            return@TextButton
                        }
                        isDownloadingUpdate = true
                        downloadProgress = 0f
                        scope.launch {
                            val downloadResult = OtaUpdater.downloadApk(context, release) { progress ->
                                downloadProgress = progress
                            }
                            isDownloadingUpdate = false
                            downloadResult.fold(
                                onSuccess = { apkFile ->
                                    availableUpdate = null
                                    OtaUpdater.launchApkInstaller(context, apkFile)
                                },
                                onFailure = {
                                    Toast.makeText(context, downloadErrorText, Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_ota_download_install))
                }
            },
            dismissButton = {
                if (!isDownloadingUpdate) {
                    TextButton(
                        onClick = {
                            HapticUtil.performVirtualKeyHaptic(view)
                            availableUpdate = null
                        },
                    ) {
                        Text(stringResource(R.string.settings_ota_later))
                    }
                }
            },
        )
    }
}

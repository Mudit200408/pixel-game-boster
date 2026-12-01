package com.pixel.gamebooster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.model.CulpritAppSummary
import com.pixel.gamebooster.data.model.SessionDiagnosticReport
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.diagnostics.AiPromptLabels
import com.pixel.gamebooster.diagnostics.DiagnosticSessionFile
import com.pixel.gamebooster.diagnostics.SessionDiagnosticsManager
import com.pixel.gamebooster.diagnostics.SessionLogParser
import com.pixel.gamebooster.ui.components.FloatingBackTitleToolbar
import com.pixel.gamebooster.ui.core.cards.IconToggleItem
import com.pixel.gamebooster.ui.core.containers.RoundedCardContainer
import com.pixel.gamebooster.ui.core.dialogs.ShizukuPairingDialog
import com.pixel.gamebooster.ui.core.sliders.ConfigSliderItem
import com.pixel.gamebooster.ui.theme.GoogleSansFlexRounded
import com.pixel.gamebooster.ui.util.rememberAdaptiveLayoutInfo
import com.pixel.gamebooster.ui.util.rememberAppInfo
import com.pixel.gamebooster.utils.HapticUtil
import com.pixel.gamebooster.utils.PermissionHelper
import com.pixel.gamebooster.utils.ShellUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

private const val LOGCAT_INFO_COMMAND = "logcat -G 16M && logcat -v threadtime -b main,system,events,crash"

@Composable
fun DiagnosticsScreen(
    repo: SettingsRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val adaptive = rememberAdaptiveLayoutInfo()

    val isLoggingEnabled by repo.isSessionDiagnosticsEnabled.collectAsState()
    val isAutoStopEnabled by repo.isDiagnosticsAutoStopEnabled.collectAsState()
    val autoStopMinutes by repo.diagnosticsAutoStopMinutes.collectAsState()
    val gracePeriodMinutes by repo.diagnosticsGracePeriodMinutes.collectAsState()
    val activeRecordingFileName by SessionDiagnosticsManager.activeRecordingFileName.collectAsState()
    val gamePackages by repo.gameApps.collectAsState()
    val globalSuspendedApps by repo.suspendedApps.collectAsState()
    val suspendedServices by repo.suspendedServices.collectAsState()
    val allProfiles by repo.getAllProfilesFlow().collectAsState(initial = emptyList())

    var isShizukuGranted by remember { mutableStateOf(ShellUtils.hasShizukuPermission()) }
    var showShizukuDialog by remember { mutableStateOf(false) }

    var sessions by remember { mutableStateOf<List<DiagnosticSessionFile>>(emptyList()) }
    var selectedSessionPath by remember { mutableStateOf<String?>(null) }
    val parsedReports = remember { mutableStateMapOf<String, SessionDiagnosticReport>() }
    val parsingPaths = remember { mutableStateMapOf<String, Boolean>() }

    var pendingDeleteSession by remember { mutableStateOf<DiagnosticSessionFile?>(null) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var suspendTargetCulprit by remember { mutableStateOf<CulpritAppSummary?>(null) }

    fun refreshSessions() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                SessionDiagnosticsManager.listSessions(context)
            }
            sessions = loaded
            if (adaptive.isWideScreen && selectedSessionPath == null && loaded.isNotEmpty()) {
                selectedSessionPath = loaded.first().file.absolutePath
            } else if (selectedSessionPath != null && loaded.none { it.file.absolutePath == selectedSessionPath }) {
                selectedSessionPath = loaded.firstOrNull()?.file?.absolutePath
            }
        }
    }

    fun requestParse(session: DiagnosticSessionFile) {
        val path = session.file.absolutePath
        val existing = parsedReports[path]
        val currentMod = session.file.lastModified()
        if ((existing != null && existing.logLastModified == currentMod) || parsingPaths[path] == true) {
            return
        }
        parsingPaths[path] = true
        scope.launch {
            val report = runCatching {
                SessionLogParser.parseOrLoadCached(
                    logFile = session.file,
                    gamePackage = session.gamePackage,
                    selfPackage = context.packageName,
                )
            }.getOrNull()
            if (report != null) {
                parsedReports[path] = report
            }
            parsingPaths[path] = false
        }
    }

    LaunchedEffect(activeRecordingFileName) {
        refreshSessions()
    }

    DisposableEffect(lifecycleOwner) {
        val shizukuHandle = PermissionHelper.registerShizukuListeners {
            isShizukuGranted = ShellUtils.hasShizukuPermission()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isShizukuGranted = ShellUtils.hasShizukuPermission()
                refreshSessions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            PermissionHelper.unregisterShizukuListeners(shizukuHandle)
        }
    }

    val promptLabels = AiPromptLabels(
        headerTemplate = stringResource(R.string.diagnostics_ai_prompt_header),
        systemSummaryTemplate = stringResource(R.string.diagnostics_ai_prompt_system),
        culpritsHeader = stringResource(R.string.diagnostics_culprits_header),
        culpritLineTemplate = stringResource(R.string.diagnostics_ai_culprit_line),
        noCulpritsText = stringResource(R.string.diagnostics_no_culprits),
        footerInstruction = stringResource(R.string.diagnostics_ai_prompt_footer),
        managedHeader = stringResource(R.string.diagnostics_ai_managed_header),
        managedSuspendedLine = stringResource(R.string.diagnostics_ai_managed_suspended),
        managedAppOpsLine = stringResource(R.string.diagnostics_ai_managed_appops),
        managedServicesLine = stringResource(R.string.diagnostics_ai_managed_services),
    )
    val copiedToastText = stringResource(R.string.diagnostics_copied_prompt_toast)
    val shareChooserTitle = stringResource(R.string.diagnostics_share_chooser_title)
    val shareErrorText = stringResource(R.string.diagnostics_share_error_toast)

    fun copyAiPrompt(session: DiagnosticSessionFile) {
        scope.launch {
            val path = session.file.absolutePath
            val report = parsedReports[path] ?: run {
                parsingPaths[path] = true
                val parsed = runCatching {
                    SessionLogParser.parseOrLoadCached(
                        logFile = session.file,
                        gamePackage = session.gamePackage,
                        selfPackage = context.packageName,
                    )
                }.getOrNull()
                parsingPaths[path] = false
                if (parsed != null) parsedReports[path] = parsed
                parsed
            } ?: return@launch

            val profile = withContext(Dispatchers.IO) {
                repo.getEffectiveProfile(session.gamePackage)
            }
            val filteredCulprits = report.culprits.filter { culprit ->
                culprit.packageName !in suspendedServices && runCatching {
                    context.packageManager.getApplicationInfo(culprit.packageName, 0).enabled
                }.getOrDefault(true)
            }
            val filteredReport = report.copy(culprits = filteredCulprits)
            val alreadySuspendedApps = (profile.suspendedApps - profile.appOpsApps).sorted()
            val alreadyAppOpsApps = profile.appOpsApps.intersect(profile.suspendedApps).sorted()
            val alreadyDisabledServices = suspendedServices.sorted()

            val prompt = SessionLogParser.buildAiPrompt(
                report = filteredReport,
                fileSizeBytes = session.sizeBytes,
                labels = promptLabels,
                alreadySuspendedApps = alreadySuspendedApps,
                alreadyAppOpsApps = alreadyAppOpsApps,
                alreadyDisabledServices = alreadyDisabledServices,
            )
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("diagnostics_ai_prompt", prompt))
            Toast.makeText(context, copiedToastText, Toast.LENGTH_SHORT).show()
        }
    }

    fun shareLogFile(session: DiagnosticSessionFile) {
        runCatching {
            val intent = SessionLogParser.createShareLogIntent(context, session.file)
            context.startActivity(Intent.createChooser(intent, shareChooserTitle))
        }.onFailure {
            Toast.makeText(context, shareErrorText, Toast.LENGTH_SHORT).show()
        }
    }

    val bottomPadding = if (adaptive.isCompactHeight) 80.dp else 104.dp
    val hasCompletedSessions = sessions.any { !it.isRecording }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (adaptive.isWideScreen) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp, bottom = bottomPadding),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(0.46f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    if (!isShizukuGranted) {
                        item(key = "shizuku_banner") {
                            ShizukuRequiredCard(
                                onGrantClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    if (ShellUtils.isShizukuAvailable()) {
                                        PermissionHelper.requestShizukuPermission()
                                    } else {
                                        showShizukuDialog = true
                                    }
                                },
                            )
                        }
                    }

                    item(key = "logging_controls") {
                        LoggingControlsSection(
                            isShizukuGranted = isShizukuGranted,
                            isLoggingEnabled = isLoggingEnabled,
                            isAutoStopEnabled = isAutoStopEnabled,
                            autoStopMinutes = autoStopMinutes,
                            gracePeriodMinutes = gracePeriodMinutes,
                            onToggleLogging = { enabled ->
                                repo.setSessionDiagnosticsEnabled(enabled)
                                if (!enabled) {
                                    SessionDiagnosticsManager.stopImmediately(context)
                                }
                            },
                            onToggleAutoStop = { repo.setDiagnosticsAutoStopEnabled(it) },
                            onAutoStopMinutesChange = { repo.setDiagnosticsAutoStopMinutes(it) },
                            onGracePeriodMinutesChange = { repo.setDiagnosticsGracePeriodMinutes(it) },
                        )
                    }

                    if (isLoggingEnabled) {
                        item(key = "sessions_header") {
                            SessionsSectionHeader(
                                hasCompletedSessions = hasCompletedSessions,
                                onClearAll = {
                                    HapticUtil.performUIHaptic(view)
                                    showClearAllDialog = true
                                },
                            )
                        }

                        if (sessions.isEmpty()) {
                            item(key = "empty_sessions") {
                                EmptySessionsCard()
                            }
                        } else {
                            items(sessions, key = { it.file.absolutePath }) { session ->
                                val isSelected = session.file.absolutePath == selectedSessionPath
                                LaunchedEffect(isSelected) {
                                    if (isSelected) requestParse(session)
                                }
                                SessionCard(
                                    session = session,
                                    isExpanded = isSelected,
                                    showInlineBreakdown = false,
                                    report = parsedReports[session.file.absolutePath],
                                    isParsing = parsingPaths[session.file.absolutePath] == true,
                                    globalSuspendedApps = globalSuspendedApps,
                                    suspendedServices = suspendedServices,
                                    onToggleExpand = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        selectedSessionPath = session.file.absolutePath
                                        requestParse(session)
                                    },
                                    onShare = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        shareLogFile(session)
                                    },
                                    onCopyPrompt = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        copyAiPrompt(session)
                                    },
                                    onDelete = {
                                        HapticUtil.performUIHaptic(view)
                                        pendingDeleteSession = session
                                    },
                                    onStopRecording = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        SessionDiagnosticsManager.stopImmediately(context)
                                    },
                                    onSuspendCulprit = { culprit ->
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        suspendTargetCulprit = culprit
                                    },
                                )
                            }
                        }
                    }
                }

                if (isLoggingEnabled) {
                    // Right pane: Selected session culprit breakdown
                    val selectedSession = sessions.firstOrNull { it.file.absolutePath == selectedSessionPath }
                    Card(
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        if (selectedSession == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.diagnostics_select_session_prompt),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            LaunchedEffect(selectedSession.file.absolutePath) {
                                requestParse(selectedSession)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CulpritBreakdownContent(
                                    report = parsedReports[selectedSession.file.absolutePath],
                                    isParsing = parsingPaths[selectedSession.file.absolutePath] == true,
                                    globalSuspendedApps = globalSuspendedApps,
                                    suspendedServices = suspendedServices,
                                    onSuspendCulprit = { culprit ->
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        suspendTargetCulprit = culprit
                                    },
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 16.dp,
                    bottom = bottomPadding,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!isShizukuGranted) {
                    item(key = "shizuku_banner") {
                        ShizukuRequiredCard(
                            onGrantClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                if (ShellUtils.isShizukuAvailable()) {
                                    PermissionHelper.requestShizukuPermission()
                                } else {
                                    showShizukuDialog = true
                                }
                            },
                        )
                    }
                }

                item(key = "logging_controls") {
                    LoggingControlsSection(
                        isShizukuGranted = isShizukuGranted,
                        isLoggingEnabled = isLoggingEnabled,
                        isAutoStopEnabled = isAutoStopEnabled,
                        autoStopMinutes = autoStopMinutes,
                        gracePeriodMinutes = gracePeriodMinutes,
                        onToggleLogging = { enabled ->
                            repo.setSessionDiagnosticsEnabled(enabled)
                            if (!enabled) {
                                SessionDiagnosticsManager.stopImmediately(context)
                            }
                        },
                        onToggleAutoStop = { repo.setDiagnosticsAutoStopEnabled(it) },
                        onAutoStopMinutesChange = { repo.setDiagnosticsAutoStopMinutes(it) },
                        onGracePeriodMinutesChange = { repo.setDiagnosticsGracePeriodMinutes(it) },
                    )
                }

                if (isLoggingEnabled) {
                    item(key = "sessions_header") {
                        SessionsSectionHeader(
                            hasCompletedSessions = hasCompletedSessions,
                            onClearAll = {
                                HapticUtil.performUIHaptic(view)
                                showClearAllDialog = true
                            },
                        )
                    }

                    if (sessions.isEmpty()) {
                        item(key = "empty_sessions") {
                            EmptySessionsCard()
                        }
                    } else {
                        items(sessions, key = { it.file.absolutePath }) { session ->
                            val isExpanded = session.file.absolutePath == selectedSessionPath
                            SessionCard(
                                session = session,
                                isExpanded = isExpanded,
                                showInlineBreakdown = true,
                                report = parsedReports[session.file.absolutePath],
                                isParsing = parsingPaths[session.file.absolutePath] == true,
                                globalSuspendedApps = globalSuspendedApps,
                                suspendedServices = suspendedServices,
                                onToggleExpand = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    val nextPath = if (isExpanded) null else session.file.absolutePath
                                    selectedSessionPath = nextPath
                                    if (nextPath != null) {
                                        requestParse(session)
                                    }
                                },
                                onShare = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    shareLogFile(session)
                                },
                                onCopyPrompt = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    copyAiPrompt(session)
                                },
                                onDelete = {
                                    HapticUtil.performUIHaptic(view)
                                    pendingDeleteSession = session
                                },
                                onStopRecording = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    SessionDiagnosticsManager.stopImmediately(context)
                                },
                                onSuspendCulprit = { culprit ->
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    suspendTargetCulprit = culprit
                                },
                            )
                        }
                    }
                }
            }
        }

        FloatingBackTitleToolbar(
            title = stringResource(R.string.diagnostics_title),
            onBack = onBack,
            modifier = Modifier.align(Alignment.BottomCenter),
            trailingContent = {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.padding(end = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_beta_tag),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            },
        )
    }

    if (showShizukuDialog) {
        ShizukuPairingDialog(
            onDismissRequest = {
                showShizukuDialog = false
                isShizukuGranted = ShellUtils.hasShizukuPermission()
            },
        )
    }

    pendingDeleteSession?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSession = null },
            title = { Text(stringResource(R.string.diagnostics_delete_title)) },
            text = { Text(stringResource(R.string.diagnostics_delete_message, target.file.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        val fileToDelete = target.file
                        pendingDeleteSession = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                SessionDiagnosticsManager.deleteSession(context, fileToDelete)
                            }
                            parsedReports.remove(fileToDelete.absolutePath)
                            refreshSessions()
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_confirm_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        pendingDeleteSession = null
                    },
                ) {
                    Text(stringResource(R.string.diagnostics_cancel))
                }
            },
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text(stringResource(R.string.diagnostics_clear_all_title)) },
            text = { Text(stringResource(R.string.diagnostics_clear_all_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performUIHaptic(view)
                        showClearAllDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                SessionDiagnosticsManager.clearCompletedSessions(context)
                            }
                            parsedReports.clear()
                            refreshSessions()
                        }
                    },
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_confirm_clear),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        showClearAllDialog = false
                    },
                ) {
                    Text(stringResource(R.string.diagnostics_cancel))
                }
            },
        )
    }

    suspendTargetCulprit?.let { culprit ->
        SuspendForGamesDialog(
            culpritPackage = culprit.packageName,
            gamePackages = gamePackages.filter { it != culprit.packageName }.sorted(),
            initialGlobal = culprit.packageName in globalSuspendedApps,
            initialPerGame = allProfiles
                .filter { culprit.packageName in it.suspendedApps }
                .map { it.packageName }
                .toSet(),
            onDismiss = { suspendTargetCulprit = null },
            onApply = { applyGlobal, selectedGames ->
                suspendTargetCulprit = null
                scope.launch {
                    val updatedGlobal = if (applyGlobal) {
                        globalSuspendedApps + culprit.packageName
                    } else {
                        globalSuspendedApps - culprit.packageName
                    }
                    repo.setSuspendedApps(updatedGlobal)

                    val allRelevantGames = (gamePackages + allProfiles.map { it.packageName })
                        .filter { it != culprit.packageName }
                        .toSet()
                    withContext(Dispatchers.IO) {
                        for (gamePkg in allRelevantGames) {
                            val profile = repo.getEffectiveProfile(gamePkg)
                            if (applyGlobal) {
                                if (profile.customized && culprit.packageName !in profile.suspendedApps) {
                                    repo.saveProfile(
                                        profile.copy(
                                            suspendedApps = profile.suspendedApps + culprit.packageName,
                                        ),
                                    )
                                }
                            } else {
                                val shouldSuspend = gamePkg in selectedGames
                                val hasPkg = culprit.packageName in profile.suspendedApps
                                if (shouldSuspend != hasPkg) {
                                    val nextApps = if (shouldSuspend) {
                                        profile.suspendedApps + culprit.packageName
                                    } else {
                                        profile.suspendedApps - culprit.packageName
                                    }
                                    repo.saveProfile(
                                        profile.copy(
                                            customized = true,
                                            suspendedApps = nextApps,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ShizukuRequiredCard(
    onGrantClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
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
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.diagnostics_shizuku_required_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = stringResource(R.string.diagnostics_shizuku_required_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onGrantClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.diagnostics_shizuku_grant))
            }
        }
    }
}

@Composable
private fun LoggingControlsSection(
    isShizukuGranted: Boolean,
    isLoggingEnabled: Boolean,
    isAutoStopEnabled: Boolean,
    autoStopMinutes: Int,
    gracePeriodMinutes: Int,
    onToggleLogging: (Boolean) -> Unit,
    onToggleAutoStop: (Boolean) -> Unit,
    onAutoStopMinutesChange: (Int) -> Unit,
    onGracePeriodMinutesChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.diagnostics_section_logging),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp),
        )

        val itemCount = when {
            !isLoggingEnabled -> 1
            isAutoStopEnabled -> 4
            else -> 3
        }
        RoundedCardContainer {
            IconToggleItem(
                title = stringResource(R.string.diagnostics_logging_title),
                subtitle = stringResource(R.string.diagnostics_logging_desc),
                icon = Icons.Rounded.BugReport,
                checked = isLoggingEnabled,
                enabled = isShizukuGranted,
                onCheckedChange = onToggleLogging,
                command = LOGCAT_INFO_COMMAND,
                index = 0,
                count = itemCount,
            )
            if (isLoggingEnabled) {
                val graceSuffix = stringResource(R.string.diagnostics_auto_stop_duration_value, gracePeriodMinutes)
                ConfigSliderItem(
                    title = stringResource(R.string.diagnostics_grace_period_title),
                    value = gracePeriodMinutes.toFloat(),
                    onValueChange = { onGracePeriodMinutesChange(it.toInt().coerceIn(1, 5)) },
                    valueRange = 1f..5f,
                    steps = 3,
                    increment = 1f,
                    valueFormatter = { graceSuffix },
                    index = 1,
                    count = itemCount,
                )
                IconToggleItem(
                    title = stringResource(R.string.diagnostics_auto_stop_title),
                    subtitle = stringResource(R.string.diagnostics_auto_stop_desc, autoStopMinutes),
                    icon = Icons.Rounded.Timer,
                    checked = isAutoStopEnabled,
                    onCheckedChange = onToggleAutoStop,
                    index = 2,
                    count = itemCount,
                )
                if (isAutoStopEnabled) {
                    val minSuffix = stringResource(R.string.diagnostics_auto_stop_duration_value, autoStopMinutes)
                    ConfigSliderItem(
                        title = stringResource(R.string.diagnostics_auto_stop_duration_title),
                        value = autoStopMinutes.toFloat(),
                        onValueChange = { onAutoStopMinutesChange(it.toInt().coerceIn(20, 60)) },
                        valueRange = 20f..60f,
                        steps = 7,
                        increment = 5f,
                        valueFormatter = { minSuffix },
                        index = 3,
                        count = itemCount,
                    )
                }
            }
        }

        if (isLoggingEnabled) {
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
                        text = stringResource(R.string.diagnostics_perf_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionsSectionHeader(
    hasCompletedSessions: Boolean,
    onClearAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.diagnostics_section_sessions),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp),
        )
        if (hasCompletedSessions) {
            TextButton(onClick = onClearAll) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.diagnostics_clear_previous))
            }
        }
    }
}

@Composable
private fun EmptySessionsCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BugReport,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = stringResource(R.string.diagnostics_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.diagnostics_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SessionCard(
    session: DiagnosticSessionFile,
    isExpanded: Boolean,
    showInlineBreakdown: Boolean,
    report: SessionDiagnosticReport?,
    isParsing: Boolean,
    globalSuspendedApps: Set<String>,
    suspendedServices: Set<String>,
    onToggleExpand: () -> Unit,
    onShare: () -> Unit,
    onCopyPrompt: () -> Unit,
    onDelete: () -> Unit,
    onStopRecording: () -> Unit,
    onSuspendCulprit: (CulpritAppSummary) -> Unit,
) {
    val context = LocalContext.current
    val appInfo = rememberAppInfo(session.gamePackage)
    val formattedDate = remember(session.startedAtMillis) {
        val date = Date(session.startedAtMillis)
        "${DateFormat.getMediumDateFormat(context).format(date)} ${DateFormat.getTimeFormat(context).format(date)}"
    }
    val formattedSize = remember(session.sizeBytes) {
        Formatter.formatShortFileSize(context, session.sizeBytes)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isExpanded && !showInlineBreakdown) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (appInfo?.icon != null) {
                    Image(
                        bitmap = appInfo.icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Android,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = appInfo?.label ?: session.gamePackage,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = GoogleSansFlexRounded,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (session.isRecording) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = stringResource(R.string.diagnostics_recording_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.diagnostics_session_meta, formattedDate, formattedSize),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (showInlineBreakdown) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(
                            if (isExpanded) R.string.diagnostics_cd_collapse else R.string.diagnostics_cd_expand,
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (session.isRecording) {
                    Button(
                        onClick = onStopRecording,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.diagnostics_action_stop),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                } else {
                    FilledTonalButton(
                        onClick = onShare,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.diagnostics_action_share),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                OutlinedButton(
                    onClick = onCopyPrompt,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.diagnostics_action_copy_prompt),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(
                    onClick = onDelete,
                    enabled = !session.isRecording,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.diagnostics_action_delete),
                        tint = if (session.isRecording) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }

            if (showInlineBreakdown) {
                AnimatedVisibility(visible = isExpanded) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        CulpritBreakdownContent(
                            report = report,
                            isParsing = isParsing,
                            globalSuspendedApps = globalSuspendedApps,
                            suspendedServices = suspendedServices,
                            onSuspendCulprit = onSuspendCulprit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CulpritBreakdownContent(
    report: SessionDiagnosticReport?,
    isParsing: Boolean,
    globalSuspendedApps: Set<String>,
    suspendedServices: Set<String>,
    onSuspendCulprit: (CulpritAppSummary) -> Unit,
) {
    if (isParsing || report == null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                text = stringResource(R.string.diagnostics_parsing),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    Text(
        text = stringResource(
            R.string.diagnostics_system_summary,
            report.networkDropCount,
            report.thermalWarningCount,
            report.lmkKillCount,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    val context = LocalContext.current
    val visibleCulprits = remember(report.culprits, suspendedServices, context) {
        report.culprits.filter { culprit ->
            culprit.packageName !in suspendedServices && runCatching {
                context.packageManager.getApplicationInfo(culprit.packageName, 0).enabled
            }.getOrDefault(true)
        }
    }

    if (visibleCulprits.isEmpty()) {
        Text(
            text = stringResource(R.string.diagnostics_no_culprits),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Text(
        text = stringResource(R.string.diagnostics_culprits_header),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )

    Text(
        text = stringResource(R.string.diagnostics_culprits_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        visibleCulprits.forEach { culprit ->
            CulpritRow(
                culprit = culprit,
                isGloballySuspended = culprit.packageName in globalSuspendedApps,
                onSuspendClick = { onSuspendCulprit(culprit) },
            )
        }
    }
}

@Composable
private fun CulpritRow(
    culprit: CulpritAppSummary,
    isGloballySuspended: Boolean,
    onSuspendClick: () -> Unit,
) {
    val appInfo = rememberAppInfo(culprit.packageName)
    val activitySummary = formatCulpritActivity(culprit)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (appInfo?.icon != null) {
            Image(
                bitmap = appInfo.icon,
                contentDescription = null,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp)),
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
                    imageVector = Icons.Rounded.Android,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = appInfo?.label ?: culprit.packageName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { culprit.relativeImpact.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = if (culprit.relativeImpact >= 0.75f) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
            )
            Text(
                text = activitySummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        FilledTonalButton(
            onClick = onSuspendClick,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = if (isGloballySuspended) Icons.Rounded.CheckCircle else Icons.Rounded.AcUnit,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(
                    if (isGloballySuspended) R.string.diagnostics_action_suspended else R.string.diagnostics_action_suspend,
                ),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun formatCulpritActivity(culprit: CulpritAppSummary): String {
    val parts = buildList {
        if (culprit.startCount > 0) add(stringResource(R.string.diagnostics_culprit_starts, culprit.startCount))
        if (culprit.jobCount > 0) add(stringResource(R.string.diagnostics_culprit_jobs, culprit.jobCount))
        if (culprit.syncCount > 0) add(stringResource(R.string.diagnostics_culprit_syncs, culprit.syncCount))
        if (culprit.alarmCount > 0) add(stringResource(R.string.diagnostics_culprit_alarms, culprit.alarmCount))
        if (culprit.lmkKillCount > 0) add(stringResource(R.string.diagnostics_culprit_lmkd, culprit.lmkKillCount))
    }
    return if (parts.isEmpty()) {
        stringResource(R.string.diagnostics_culprit_minimal)
    } else {
        parts.joinToString(" • ")
    }
}

@Composable
private fun SuspendForGamesDialog(
    culpritPackage: String,
    gamePackages: List<String>,
    initialGlobal: Boolean,
    initialPerGame: Set<String>,
    onDismiss: () -> Unit,
    onApply: (applyGlobal: Boolean, selectedGames: Set<String>) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val appInfo = rememberAppInfo(culpritPackage)
    val isSystemApp = remember(culpritPackage) {
        runCatching {
            val info = context.packageManager.getApplicationInfo(culpritPackage, 0)
            (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        }.getOrDefault(false)
    }
    val installedGamePackages = remember(gamePackages, culpritPackage) {
        gamePackages.filter { pkg ->
            pkg != culpritPackage && runCatching {
                context.packageManager.getApplicationInfo(pkg, 0)
                true
            }.getOrDefault(false)
        }.sorted()
    }

    var applyGlobal by remember { mutableStateOf(initialGlobal) }
    var selectedGames by remember { mutableStateOf(initialPerGame.intersect(installedGamePackages.toSet())) }

    val globalContainerColor by animateColorAsState(
        targetValue = if (applyGlobal) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        label = "globalSuspendContainer",
    )
    val globalCorner by animateDpAsState(
        targetValue = if (applyGlobal) 24.dp else 16.dp,
        label = "globalSuspendCorner",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (appInfo?.icon != null) {
                    Image(
                        bitmap = appInfo.icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.diagnostics_suspend_dialog_title, appInfo?.label ?: culpritPackage),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = GoogleSansFlexRounded,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.diagnostics_suspend_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (isSystemApp) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.diagnostics_suspend_system_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(globalCorner))
                        .background(globalContainerColor)
                        .clickable {
                            HapticUtil.performVirtualKeyHaptic(view)
                            applyGlobal = !applyGlobal
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AcUnit,
                        contentDescription = null,
                        tint = if (applyGlobal) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(24.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.diagnostics_suspend_all_games),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (applyGlobal) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = stringResource(R.string.diagnostics_suspend_all_games_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (applyGlobal) {
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = applyGlobal,
                        onCheckedChange = {
                            HapticUtil.performVirtualKeyHaptic(view)
                            applyGlobal = it
                        },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (installedGamePackages.isEmpty()) {
                    Text(
                        text = stringResource(R.string.diagnostics_suspend_no_games),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        installedGamePackages.forEach { gamePkg ->
                            val gameInfo = rememberAppInfo(gamePkg)
                            val checked = applyGlobal || (gamePkg in selectedGames)
                            val itemContainerColor by animateColorAsState(
                                targetValue = if (checked) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                label = "gameItemContainer",
                            )
                            val itemCorner by animateDpAsState(
                                targetValue = if (checked) 24.dp else 16.dp,
                                label = "gameItemCorner",
                            )
                            val toggleGame = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                if (applyGlobal) {
                                    applyGlobal = false
                                    selectedGames = installedGamePackages.toSet() - gamePkg
                                } else {
                                    selectedGames = if (checked) {
                                        selectedGames - gamePkg
                                    } else {
                                        selectedGames + gamePkg
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(itemCorner))
                                    .background(itemContainerColor)
                                    .clickable { toggleGame() }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (gameInfo?.icon != null) {
                                    Image(
                                        bitmap = gameInfo.icon,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp)),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Android,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(36.dp),
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = gameInfo?.label ?: gamePkg,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (checked) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = gamePkg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (checked) {
                                            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                RadioButton(
                                    selected = checked,
                                    onClick = { toggleGame() },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    HapticUtil.performUIHaptic(view)
                    onApply(applyGlobal, selectedGames)
                },
            ) {
                Text(stringResource(R.string.diagnostics_suspend_apply))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    HapticUtil.performVirtualKeyHaptic(view)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.diagnostics_cancel))
            }
        },
    )
}

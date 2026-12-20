package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.model.AppTab
import com.example.ui.PatchGuardViewModel
import com.example.ui.screens.AdvisorScreen
import com.example.ui.screens.AppDetailScreen
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.OverviewScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.TerminalScreen
import com.example.ui.screens.onGoogleSignInClicked
import com.example.ui.screens.signOutFromApp
import com.example.ui.theme.PatchGuardTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            PatchGuardTheme {
                PatchGuardRoot()
            }
        }
    }
}

@Composable
private fun PatchGuardRoot() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val uid = currentUser?.uid
    val scopeKey = uid ?: "local_device_mode"
    key(scopeKey) {
        PatchGuardApp(
            currentUserId = uid,
            userEmail = currentUser?.email
        )
    }
}

@Composable
private fun PatchGuardApp(
    currentUserId: String?,
    userEmail: String?
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: PatchGuardViewModel = viewModel(
        key = currentUserId ?: "local_device_mode",
        factory = viewModelFactory {
            initializer {
                PatchGuardViewModel(
                    appContext = appContext,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val snackbarHostState = remember { SnackbarHostState() }

    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val deviceProfile by viewModel.deviceProfile.collectAsStateWithLifecycle()
    val shizukuStatus by viewModel.shizukuStatus.collectAsStateWithLifecycle()
    val allApps by viewModel.allApps.collectAsStateWithLifecycle()
    val filteredApps by viewModel.filteredApps.collectAsStateWithLifecycle()
    val savedProfiles by viewModel.savedProfiles.collectAsStateWithLifecycle()
    val profileItems by viewModel.profileItems.collectAsStateWithLifecycle()
    val localOnlyCount by viewModel.localOnlyCount.collectAsStateWithLifecycle()
    val isSyncingCloud by viewModel.isSyncingCloud.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val activeFilter by viewModel.activeFilter.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val batchAuditState by viewModel.batchAuditState.collectAsStateWithLifecycle()
    val selectedApp by viewModel.selectedApp.collectAsStateWithLifecycle()
    val auditState by viewModel.auditState.collectAsStateWithLifecycle()
    val selectedAppHistory by viewModel.selectedAppHistory.collectAsStateWithLifecycle()
    val liveDiagState by viewModel.liveDiagState.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val pendingExport by viewModel.pendingExport.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val isChatBusy by viewModel.isChatBusy.collectAsStateWithLifecycle()
    val chatError by viewModel.chatError.collectAsStateWithLifecycle()
    val terminalEntries by viewModel.terminalEntries.collectAsStateWithLifecycle()
    val cloudTerminalLogs by viewModel.cloudTerminalLogs.collectAsStateWithLifecycle()
    val isTerminalRunning by viewModel.isTerminalRunning.collectAsStateWithLifecycle()

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importApk(uri)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pending = viewModel.consumePendingExport()
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && pending != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(pending.content.toByteArray(Charsets.UTF_8))
                }
                viewModel.notifyExportResult(true, "Exported ${pending.fileName}")
            } catch (e: Exception) {
                viewModel.notifyExportResult(false, e.localizedMessage ?: "write error")
            }
        }
    }

    LaunchedEffect(pendingExport) {
        pendingExport?.let { req ->
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = req.mimeType
                putExtra(Intent.EXTRA_TITLE, req.fileName)
            }
            exportLauncher.launch(intent)
        }
    }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val openApkPicker = {
        apkPickerLauncher.launch(
            arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")
        )
    }

    val onSignIn = {
        onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                viewModel.notifyMessage("Signed in — Cloud Firestore sync enabled")
            },
            onAuthError = { msg ->
                viewModel.notifyMessage(msg)
            },
            scope = scope,
            onAuthCancelled = {
                viewModel.notifyMessage("Sign-in cancelled — continuing in Local Mode")
            }
        )
    }

    val onSignOut = {
        signOutFromApp(
            credentialManager = credentialManager,
            scope = scope
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useRail && selectedApp == null) {
                    PatchGuardNavigationBar(
                        activeTab = activeTab,
                        onTabSelect = viewModel::selectTab
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail && selectedApp == null) {
                    PatchGuardNavigationRail(
                        activeTab = activeTab,
                        onTabSelect = viewModel::selectTab
                    )
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val contentModifier = Modifier.widthIn(max = 760.dp)
                    val appDetail = selectedApp

                    if (appDetail != null) {
                        AppDetailScreen(
                            app = appDetail,
                            deviceProfile = deviceProfile,
                            shizukuStatus = shizukuStatus,
                            liveDiagState = liveDiagState,
                            auditState = auditState,
                            auditHistory = selectedAppHistory,
                            canRemoveImportedApk = appDetail.isImportedApk &&
                                allApps.any { it.packageName == appDetail.packageName && it.isImportedApk },
                            onBack = viewModel::closeAppDetail,
                            onRunAiAudit = viewModel::runAiAuditForSelected,
                            onRunLiveShizukuCheck = viewModel::runLiveShizukuCheckForSelected,
                            onOpenSettings = { openAppSettings(context, appDetail.packageName) },
                            onOpenStore = { openStoreListing(context, appDetail.packageName) },
                            onRemoveImportedApk = viewModel::removeImportedApk,
                            onExportJson = viewModel::requestExportJson,
                            onExportMarkdown = viewModel::requestExportMarkdown,
                            onExportScript = viewModel::requestExportShellScript,
                            onAskAdvisorFollowUp = viewModel::askAdvisorAboutSelected,
                            onOpenTerminalScript = viewModel::openTerminalWithAdbScript,
                            onOpenTerminalLiveCheck = viewModel::openTerminalWithLiveCheck,
                            modifier = contentModifier
                        )
                    } else {
                        when (activeTab) {
                            AppTab.OVERVIEW -> OverviewScreen(
                                deviceProfile = deviceProfile,
                                shizukuStatus = shizukuStatus,
                                userLabel = userEmail,
                                allApps = allApps,
                                savedProfiles = savedProfiles,
                                isScanning = isScanning,
                                onScanClick = viewModel::refreshScan,
                                onImportApkClick = openApkPicker,
                                onOpenAdvisorClick = { viewModel.selectTab(AppTab.ADVISOR) },
                                onOpenTerminalClick = { viewModel.selectTab(AppTab.TERMINAL) },
                                onAppClick = viewModel::openAppDetail,
                                onSeeAllAppsClick = { viewModel.selectTab(AppTab.APPS) },
                                onSignInClick = onSignIn,
                                onSignOutClick = onSignOut,
                                modifier = contentModifier
                            )
                            AppTab.APPS -> AppsScreen(
                                allApps = allApps,
                                apps = filteredApps,
                                savedProfiles = savedProfiles,
                                searchQuery = searchQuery,
                                activeFilter = activeFilter,
                                isScanning = isScanning,
                                batchAuditState = batchAuditState,
                                onSearchChange = viewModel::updateSearchQuery,
                                onFilterSelect = viewModel::selectFilter,
                                onRefreshClick = viewModel::refreshScan,
                                onImportApkClick = openApkPicker,
                                onStartBatchAudit = viewModel::startBatchAudit,
                                onCancelBatchAudit = viewModel::cancelBatchAudit,
                                onAppClick = viewModel::openAppDetail,
                                modifier = contentModifier
                            )
                            AppTab.TERMINAL -> TerminalScreen(
                                shizukuStatus = shizukuStatus,
                                isCloudSignedIn = viewModel.isCloudSignedIn,
                                entries = terminalEntries,
                                cloudLogs = cloudTerminalLogs,
                                isRunning = isTerminalRunning,
                                onRunCommand = viewModel::runTerminalCommand,
                                onClearSession = viewModel::clearTerminalSession,
                                onSaveEntryToCloud = viewModel::saveTerminalEntryToCloud,
                                onDeleteCloudLog = viewModel::deleteCloudTerminalLog,
                                onRefreshShizuku = viewModel::refreshShizuku,
                                onRequestShizukuPermission = viewModel::requestShizukuPermission,
                                onOpenShizuku = viewModel::openShizukuApp,
                                onOpenShizukuGuide = viewModel::openShizukuGuide,
                                onSignInClick = onSignIn,
                                onCopiedNotice = viewModel::notifyMessage,
                                modifier = contentModifier
                            )
                            AppTab.ADVISOR -> AdvisorScreen(
                                deviceProfile = deviceProfile,
                                messages = chatMessages,
                                isBusy = isChatBusy,
                                errorMessage = chatError,
                                onSendMessage = viewModel::sendChatMessage,
                                onClearChat = viewModel::clearChat,
                                modifier = contentModifier
                            )
                            AppTab.PROFILES -> ProfilesScreen(
                                profileItems = profileItems,
                                isCloudSignedIn = viewModel.isCloudSignedIn,
                                localOnlyCount = localOnlyCount,
                                isSyncingCloud = isSyncingCloud,
                                onSignInClick = onSignIn,
                                onSyncLocalToCloud = { viewModel.syncLocalProfilesToCloud(silentIfEmpty = false) },
                                onOpenProfile = viewModel::openProfileReport,
                                onExportJson = viewModel::requestExportJson,
                                onExportMarkdown = { item ->
                                    viewModel.requestExportMarkdown(item.report, item.versionName)
                                },
                                onExportScript = { item ->
                                    viewModel.requestExportShellScript(
                                        appName = item.report.appName,
                                        packageName = item.report.packageName,
                                        report = item.report
                                    )
                                },
                                onDeleteProfile = viewModel::deleteProfile,
                                onBrowseAppsClick = { viewModel.selectTab(AppTab.APPS) },
                                modifier = contentModifier
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PatchGuardNavigationBar(
    activeTab: AppTab,
    onTabSelect: (AppTab) -> Unit
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp
    ) {
        AppTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationBarItem(
                selected = selected,
                onClick = { onTabSelect(tab) },
                icon = {
                    Icon(
                        imageVector = tabIcon(tab, selected),
                        contentDescription = tab.label
                    )
                },
                label = {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun PatchGuardNavigationRail(
    activeTab: AppTab,
    onTabSelect: (AppTab) -> Unit
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        AppTab.entries.forEach { tab ->
            val selected = tab == activeTab
            NavigationRailItem(
                selected = selected,
                onClick = { onTabSelect(tab) },
                icon = {
                    Icon(
                        imageVector = tabIcon(tab, selected),
                        contentDescription = tab.label
                    )
                },
                label = {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                ),
                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
            )
        }
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.OVERVIEW -> if (selected) Icons.Rounded.Dashboard else Icons.Outlined.Dashboard
    AppTab.APPS -> if (selected) Icons.Rounded.Apps else Icons.Outlined.Apps
    AppTab.TERMINAL -> if (selected) Icons.Rounded.Terminal else Icons.Outlined.Terminal
    AppTab.ADVISOR -> if (selected) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome
    AppTab.PROFILES -> if (selected) Icons.Rounded.Bookmarks else Icons.Outlined.Bookmarks
}

private fun openAppSettings(context: Context, packageName: String) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openStoreListing(context: Context, packageName: String) {
    val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val webIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(marketIntent) }
        .onFailure { runCatching { context.startActivity(webIntent) } }
}

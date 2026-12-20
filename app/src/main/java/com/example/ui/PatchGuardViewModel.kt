package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiAdvisorRepository
import com.example.data.AppInspector
import com.example.data.DeviceProfiler
import com.example.data.DiagnosticTerminal
import com.example.data.ImportedApkRepository
import com.example.data.PatchProfileRepository
import com.example.data.ReportExporter
import com.example.data.ShizukuManager
import com.example.data.ShizukuStatus
import com.example.data.TerminalEntry
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudTerminalLog
import com.example.data.local.PatchGuardDatabase
import com.example.model.AiAuditReport
import com.example.model.AppFilter
import com.example.model.AppTab
import com.example.model.AuditSnapshot
import com.example.model.AuditUiState
import com.example.model.BatchAuditState
import com.example.model.ChatMessage
import com.example.model.DeviceProfile
import com.example.model.ExportRequest
import com.example.model.InspectedApp
import com.example.model.LiveDiagUiState
import com.example.model.LocalProfileRecord
import com.example.model.ProfileListItem
import com.example.model.ProfileSyncStatus
import com.example.model.RiskLevel
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "PatchGuardVM"

/**
 * Merges Room local records, optional Firestore cloud records, and history snapshot counts
 * into a sorted list with accurate LOCAL vs SYNCED badges.
 */
internal fun computeProfileItems(
    localRecords: List<LocalProfileRecord>,
    cloudReports: List<AiAuditReport>,
    historyCounts: Map<String, Int>,
    isCloudSignedIn: Boolean
): List<ProfileListItem> {
    val cloudByPkg = cloudReports.associateBy { it.packageName }
    val localByPkg = localRecords.associateBy { it.report.packageName }
    val allPkgs = linkedSetOf<String>().apply {
        addAll(localByPkg.keys)
        addAll(cloudByPkg.keys)
    }

    return allPkgs.map { pkg ->
        val localRec = localByPkg[pkg]
        val cloudRep = cloudByPkg[pkg]
        val chosenReport = when {
            cloudRep != null && localRec != null ->
                if (localRec.report.generatedAtMillis > cloudRep.generatedAtMillis) localRec.report else cloudRep
            cloudRep != null -> cloudRep
            else -> localRec!!.report
        }
        val status = when {
            !isCloudSignedIn -> ProfileSyncStatus.LOCAL_ONLY
            cloudRep == null -> ProfileSyncStatus.LOCAL_ONLY
            localRec != null && localRec.report.generatedAtMillis > cloudRep.generatedAtMillis + 5_000L ->
                ProfileSyncStatus.LOCAL_ONLY
            else -> ProfileSyncStatus.SYNCED
        }
        ProfileListItem(
            report = chosenReport,
            syncStatus = status,
            versionName = localRec?.versionName?.ifBlank { "1.0" } ?: "Synced",
            historyCount = historyCounts[pkg] ?: 0
        )
    }.sortedByDescending { it.report.generatedAtMillis }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PatchGuardViewModel(
    private val appContext: Context,
    private val currentUserId: String?
) : ViewModel() {

    val isCloudSignedIn: Boolean = !currentUserId.isNullOrBlank()

    private val database = PatchGuardDatabase.getInstance(appContext)
    private val localProfileRepository = PatchProfileRepository(
        dao = database.patchProfileDao(),
        historyDao = database.auditHistoryDao()
    )
    private val importedApkRepository = ImportedApkRepository(database.importedApkDao())
    private val cloudRepository = CloudSyncRepository(appContext)
    private val aiRepository = AiAdvisorRepository()
    private val shizukuManager = ShizukuManager(appContext)

    val shizukuStatus: StateFlow<ShizukuStatus> = shizukuManager.status

    private val _activeTab = MutableStateFlow(AppTab.OVERVIEW)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    private val _deviceProfile = MutableStateFlow(DeviceProfiler.collect(appContext))
    val deviceProfile: StateFlow<DeviceProfile> = _deviceProfile.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InspectedApp>>(emptyList())
    private val persistedImportedApks: StateFlow<List<InspectedApp>> =
        importedApkRepository.allImportedApks.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeFilter = MutableStateFlow(AppFilter.ALL)
    val activeFilter: StateFlow<AppFilter> = _activeFilter.asStateFlow()

    private val _selectedApp = MutableStateFlow<InspectedApp?>(null)
    val selectedApp: StateFlow<InspectedApp?> = _selectedApp.asStateFlow()

    private val _auditState = MutableStateFlow<AuditUiState>(AuditUiState.Idle)
    val auditState: StateFlow<AuditUiState> = _auditState.asStateFlow()

    private val _liveDiagState = MutableStateFlow<LiveDiagUiState>(LiveDiagUiState.Idle)
    val liveDiagState: StateFlow<LiveDiagUiState> = _liveDiagState.asStateFlow()

    private val _batchAuditState = MutableStateFlow(BatchAuditState())
    val batchAuditState: StateFlow<BatchAuditState> = _batchAuditState.asStateFlow()
    private var batchAuditJob: Job? = null

    private val _isSyncingCloud = MutableStateFlow(false)
    val isSyncingCloud: StateFlow<Boolean> = _isSyncingCloud.asStateFlow()
    private var autoBackfillAttempted = false

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _pendingExport = MutableStateFlow<ExportRequest?>(null)
    val pendingExport: StateFlow<ExportRequest?> = _pendingExport.asStateFlow()

    // Terminal state
    private val _terminalEntries = MutableStateFlow<List<TerminalEntry>>(emptyList())
    val terminalEntries: StateFlow<List<TerminalEntry>> = _terminalEntries.asStateFlow()

    private val _isTerminalRunning = MutableStateFlow(false)
    val isTerminalRunning: StateFlow<Boolean> = _isTerminalRunning.asStateFlow()

    // Multi-turn AI chat state
    private val chatHistory = mutableListOf<Content>()
    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _isChatBusy = MutableStateFlow(false)
    val isChatBusy: StateFlow<Boolean> = _isChatBusy.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val localRecords: StateFlow<List<LocalProfileRecord>> =
        localProfileRepository.allLocalRecords.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    private val historyCounts: StateFlow<Map<String, Int>> =
        localProfileRepository.observeHistoryCounts().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyMap()
        )

    private val cloudProfiles: StateFlow<List<AiAuditReport>> = if (isCloudSignedIn) {
        cloudRepository.observeProfiles()
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                Log.w(TAG, "Cloud profile listener warning: ${(firestoreError ?: error).message}")
                _statusMessage.value = "Cloud sync paused: ${(firestoreError ?: error).localizedMessage ?: "offline"}"
                emit(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )
    } else {
        flowOf(emptyList<AiAuditReport>())
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )
    }

    val profileItems: StateFlow<List<ProfileListItem>> = combine(
        localRecords,
        cloudProfiles,
        historyCounts
    ) { local, cloud, counts ->
        computeProfileItems(local, cloud, counts, isCloudSignedIn)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    val savedProfiles: StateFlow<List<AiAuditReport>> = profileItems
        .map { items -> items.map { it.report } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    val localOnlyCount: StateFlow<Int> = profileItems
        .map { items -> items.count { it.syncStatus == ProfileSyncStatus.LOCAL_ONLY } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = 0
        )

    val selectedAppHistory: StateFlow<List<AuditSnapshot>> = _selectedApp
        .flatMapLatest { app ->
            if (app == null) flowOf(emptyList())
            else localProfileRepository.observeHistory(app.packageName)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = emptyList()
        )

    val cloudTerminalLogs: StateFlow<List<CloudTerminalLog>> = if (isCloudSignedIn) {
        cloudRepository.observeTerminalLogs()
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                Log.w(TAG, "Cloud terminal logs listener warning: ${(firestoreError ?: error).message}")
                emit(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )
    } else {
        flowOf(emptyList<CloudTerminalLog>())
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList()
            )
    }

    val allApps: StateFlow<List<InspectedApp>> = combine(
        persistedImportedApks,
        _installedApps
    ) { imported, installed ->
        val importedPkgs = imported.map { it.packageName }.toSet()
        imported + installed.filterNot { it.packageName in importedPkgs }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    val filteredApps: StateFlow<List<InspectedApp>> = combine(
        allApps,
        _searchQuery,
        _activeFilter
    ) { apps, query, filter ->
        val trimmed = query.trim().lowercase()
        apps.filter { app ->
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.REVIEW -> app.riskLevel != RiskLevel.SAFE
                AppFilter.OPTIMAL -> app.riskLevel == RiskLevel.SAFE
                AppFilter.IMPORTED -> app.isImportedApk
            }
            val matchesQuery = trimmed.isEmpty() ||
                app.appName.lowercase().contains(trimmed) ||
                app.packageName.lowercase().contains(trimmed)
            matchesFilter && matchesQuery
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    init {
        shizukuManager.startListening()
        refreshScan()
        runTerminalCommand("shizuku")
        if (isCloudSignedIn && !autoBackfillAttempted) {
            autoBackfillAttempted = true
            viewModelScope.launch {
                // Give Firestore snapshot listener a brief moment to emit existing cloud docs
                delay(1200L)
                val local = localProfileRepository.allLocalRecords.first()
                val cloudByPkg = cloudProfiles.value.associateBy { it.packageName }
                val unsynced = local.filter { rec ->
                    val existing = cloudByPkg[rec.report.packageName]
                    existing == null || rec.report.generatedAtMillis > existing.generatedAtMillis + 5_000L
                }
                if (unsynced.isNotEmpty()) {
                    syncLocalProfilesToCloud(silentIfEmpty = true)
                }
            }
        }
    }

    override fun onCleared() {
        batchAuditJob?.cancel()
        shizukuManager.stopListening()
        super.onCleared()
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFilter(filter: AppFilter) {
        _activeFilter.value = filter
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun notifyMessage(message: String) {
        _statusMessage.value = message
    }

    fun refreshShizuku() {
        shizukuManager.refresh()
        _statusMessage.value = shizukuManager.status.value.privilegeMode
    }

    fun requestShizukuPermission() {
        val started = shizukuManager.requestPermission()
        if (!started) {
            _statusMessage.value = "Start the Shizuku service first to grant permission."
        }
    }

    fun openShizukuApp() {
        shizukuManager.openShizukuApp()
    }

    fun openShizukuGuide() {
        shizukuManager.openShizukuGuide()
    }

    fun runLiveShizukuCheckForSelected() {
        val app = _selectedApp.value ?: return
        viewModelScope.launch {
            _liveDiagState.value = LiveDiagUiState.Loading
            val res = shizukuManager.inspectAppLive(app.packageName)
            _liveDiagState.value = res.fold(
                onSuccess = { LiveDiagUiState.Success(it) },
                onFailure = { LiveDiagUiState.Error(it.localizedMessage ?: "Live check failed.") }
            )
        }
    }

    fun runTerminalCommand(rawCommand: String) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.equals("clear", ignoreCase = true)) {
            _terminalEntries.value = emptyList()
            return
        }
        if (_isTerminalRunning.value) return
        viewModelScope.launch {
            _isTerminalRunning.value = true
            try {
                shizukuManager.refresh()
                val entry = DiagnosticTerminal.execute(
                    rawCommand = trimmed,
                    deviceProfile = _deviceProfile.value,
                    shizukuStatus = shizukuManager.status.value,
                    liveAppInspector = { pkg -> shizukuManager.inspectAppLive(pkg) },
                    shizukuRunner = { args -> shizukuManager.runReadOnlyCommand(args) }
                )
                _terminalEntries.value = _terminalEntries.value + entry
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusMessage.value = "Terminal error: ${e.localizedMessage ?: "failed"}"
            } finally {
                _isTerminalRunning.value = false
            }
        }
    }

    fun clearTerminalSession() {
        _terminalEntries.value = emptyList()
    }

    fun saveTerminalEntryToCloud(entry: TerminalEntry) {
        if (!isCloudSignedIn) {
            _statusMessage.value = "Sign in with Google from Overview or Terminal History to sync logs."
            return
        }
        viewModelScope.launch {
            cloudRepository.saveTerminalLog(
                command = entry.command,
                output = entry.output,
                mode = entry.mode,
                exitCode = entry.exitCode
            ).onSuccess {
                _statusMessage.value = "Synced terminal log to Cloud Firestore"
            }.onFailure { err ->
                _statusMessage.value = "Cloud sync failed: ${err.localizedMessage ?: "error"}"
            }
        }
    }

    fun deleteCloudTerminalLog(logId: String) {
        if (!isCloudSignedIn) return
        viewModelScope.launch {
            cloudRepository.deleteTerminalLog(logId)
                .onSuccess { _statusMessage.value = "Deleted cloud terminal log" }
                .onFailure { err ->
                    _statusMessage.value = "Delete failed: ${err.localizedMessage ?: "error"}"
                }
        }
    }

    fun openTerminalWithAdbScript(packageName: String) {
        _selectedApp.value = null
        _activeTab.value = AppTab.TERMINAL
        runTerminalCommand("shizuku-script $packageName")
    }

    fun openTerminalWithLiveCheck(packageName: String) {
        _selectedApp.value = null
        _activeTab.value = AppTab.TERMINAL
        runTerminalCommand("live-check $packageName")
    }

    fun refreshScan() {
        if (_isScanning.value) return
        viewModelScope.launch {
            _isScanning.value = true
            try {
                val profile = DeviceProfiler.collect(appContext)
                _deviceProfile.value = profile
                val apps = AppInspector.scanLaunchableApps(appContext, profile)
                _installedApps.value = apps
                _statusMessage.value = "Scanned ${apps.size} launchable apps for ${profile.model}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Scan failed", e)
                _statusMessage.value = "Scan error: ${e.localizedMessage ?: "unable to read apps"}"
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun importApk(uri: Uri) {
        viewModelScope.launch {
            _isScanning.value = true
            try {
                val result = AppInspector.inspectApkFromUri(appContext, uri, _deviceProfile.value)
                result.onSuccess { inspected ->
                    importedApkRepository.saveImportedApk(inspected)
                    openAppDetail(inspected)
                    _statusMessage.value = "Inspected & saved APK: ${inspected.appName} (v${inspected.versionName})"
                }.onFailure { err ->
                    _statusMessage.value = err.localizedMessage ?: "Could not inspect selected APK."
                }
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun removeImportedApk(packageName: String) {
        viewModelScope.launch {
            importedApkRepository.deleteImportedApk(packageName)
            if (_selectedApp.value?.packageName == packageName) {
                _selectedApp.value = null
            }
            _statusMessage.value = "Removed imported APK record"
        }
    }

    fun openAppDetail(app: InspectedApp) {
        _selectedApp.value = app
        _liveDiagState.value = LiveDiagUiState.Idle
        val cached = savedProfiles.value.firstOrNull { it.packageName == app.packageName }
        _auditState.value = if (cached != null) AuditUiState.Success(cached) else AuditUiState.Idle
    }

    fun openProfileReport(report: AiAuditReport) {
        _liveDiagState.value = LiveDiagUiState.Idle
        val matchedApp = allApps.value.firstOrNull { it.packageName == report.packageName }
        if (matchedApp != null) {
            _selectedApp.value = matchedApp
            _auditState.value = AuditUiState.Success(report)
        } else {
            val item = profileItems.value.firstOrNull { it.report.packageName == report.packageName }
            val placeholder = InspectedApp(
                packageName = report.packageName,
                appName = report.appName,
                versionName = item?.versionName ?: "Saved Profile",
                versionCode = 0L,
                targetSdk = _deviceProfile.value.sdkInt,
                minSdk = 24,
                sizeBytes = 0L,
                lastUpdatedMillis = report.generatedAtMillis,
                isSystemApp = false,
                isImportedApk = true,
                permissions = emptyList(),
                sensitivePermissions = emptyList(),
                dexCount = 0,
                nativeAbis = emptyList(),
                sha256Checksum = "",
                staticSafetyScore = report.overallScore,
                riskLevel = when {
                    report.overallScore >= 80 -> RiskLevel.SAFE
                    report.overallScore >= 60 -> RiskLevel.CAUTION
                    else -> RiskLevel.HIGH
                },
                staticFindings = report.riskFlags,
                abiCompatible = true,
                installerPackage = if (item?.syncStatus == ProfileSyncStatus.SYNCED) {
                    "Synced Cloud Profile"
                } else {
                    "Local Audit Profile"
                }
            )
            _selectedApp.value = placeholder
            _auditState.value = AuditUiState.Success(report)
        }
    }

    fun closeAppDetail() {
        _selectedApp.value = null
        _liveDiagState.value = LiveDiagUiState.Idle
    }

    fun startBatchAudit(onlyNeedsReview: Boolean = false) {
        if (_batchAuditState.value.isRunning) return
        val existingPkgs = savedProfiles.value.map { it.packageName }.toSet()
        val candidates = allApps.value
            .filter { app -> !onlyNeedsReview || app.riskLevel != RiskLevel.SAFE }
            .filter { app -> app.packageName !in existingPkgs }
            .take(8)

        if (candidates.isEmpty()) {
            _statusMessage.value = if (onlyNeedsReview) {
                "All apps needing review already have saved AI audits."
            } else {
                "No unaudited apps remaining in the current scan."
            }
            return
        }

        val device = _deviceProfile.value
        val deviceSummary = "${device.displayName} (API ${device.sdkInt})"
        batchAuditJob?.cancel()
        batchAuditJob = viewModelScope.launch {
            var completed = 0
            var failed = 0
            var lastErr: String? = null
            _batchAuditState.value = BatchAuditState(
                isRunning = true,
                totalCount = candidates.size,
                completedCount = 0,
                failedCount = 0,
                currentAppName = candidates.first().appName
            )
            try {
                for (app in candidates) {
                    _batchAuditState.value = _batchAuditState.value.copy(
                        currentAppName = app.appName,
                        completedCount = completed,
                        failedCount = failed
                    )
                    try {
                        val report = aiRepository.generateAuditReport(
                            app = app,
                            device = device,
                            onStatus = {}
                        )
                        localProfileRepository.saveReport(
                            report = report,
                            versionName = app.versionName,
                            deviceSummary = deviceSummary
                        )
                        if (isCloudSignedIn) {
                            cloudRepository.saveProfile(
                                report = report,
                                versionName = app.versionName,
                                deviceSummary = deviceSummary
                            )
                        }
                        completed++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        lastErr = e.localizedMessage ?: "Audit failed for ${app.appName}"
                        Log.w(TAG, "Batch audit error for ${app.packageName}", e)
                    }
                    _batchAuditState.value = _batchAuditState.value.copy(
                        completedCount = completed,
                        failedCount = failed,
                        lastError = lastErr
                    )
                    delay(450L)
                }
                _statusMessage.value = "Batch audit finished: $completed saved" +
                    if (failed > 0) ", $failed failed" else ""
            } catch (_: CancellationException) {
                _statusMessage.value = "Batch audit paused ($completed of ${candidates.size} saved)"
            } finally {
                _batchAuditState.value = BatchAuditState(
                    isRunning = false,
                    totalCount = candidates.size,
                    completedCount = completed,
                    failedCount = failed,
                    lastError = lastErr
                )
            }
        }
    }

    fun cancelBatchAudit() {
        batchAuditJob?.cancel()
        batchAuditJob = null
    }

    fun syncLocalProfilesToCloud(silentIfEmpty: Boolean = false) {
        if (!isCloudSignedIn) {
            if (!silentIfEmpty) {
                _statusMessage.value = "Sign in with Google first to sync local reports to the cloud."
            }
            return
        }
        if (_isSyncingCloud.value) return
        viewModelScope.launch {
            _isSyncingCloud.value = true
            try {
                val local = localProfileRepository.allLocalRecords.first()
                val cloudByPkg = cloudProfiles.value.associateBy { it.packageName }
                val unsynced = local.filter { rec ->
                    val existing = cloudByPkg[rec.report.packageName]
                    existing == null || rec.report.generatedAtMillis > existing.generatedAtMillis + 5_000L
                }
                if (unsynced.isEmpty()) {
                    if (!silentIfEmpty) _statusMessage.value = "All local profiles are already synced."
                    return@launch
                }
                var synced = 0
                var failed = 0
                unsynced.forEach { rec ->
                    val res = cloudRepository.saveProfile(
                        report = rec.report,
                        versionName = rec.versionName,
                        deviceSummary = rec.deviceSummary
                    )
                    if (res.isSuccess) synced++ else failed++
                }
                _statusMessage.value = "Synced $synced local report(s) to Cloud Firestore" +
                    if (failed > 0) " ($failed failed)" else ""
            } finally {
                _isSyncingCloud.value = false
            }
        }
    }

    fun runAiAuditForSelected() {
        val app = _selectedApp.value ?: return
        val device = _deviceProfile.value
        viewModelScope.launch {
            _auditState.value = AuditUiState.Streaming("Connecting to PatchGuard AI…")
            try {
                val report = aiRepository.generateAuditReport(
                    app = app,
                    device = device,
                    onStatus = { status ->
                        _auditState.value = AuditUiState.Streaming(status)
                    }
                )
                val deviceSummary = "${device.displayName} (API ${device.sdkInt})"
                localProfileRepository.saveReport(
                    report = report,
                    versionName = app.versionName,
                    deviceSummary = deviceSummary
                )
                val cloudStatus = if (isCloudSignedIn) {
                    val res = cloudRepository.saveProfile(
                        report = report,
                        versionName = app.versionName,
                        deviceSummary = deviceSummary
                    )
                    if (res.isSuccess) {
                        "Saved & synced AI profile for ${app.appName}"
                    } else {
                        "Saved locally (cloud sync retry needed for ${app.appName})"
                    }
                } else {
                    "Saved AI profile locally for ${app.appName}"
                }
                _auditState.value = AuditUiState.Success(report)
                _statusMessage.value = cloudStatus
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI audit timed out", e)
                _auditState.value = AuditUiState.Error(
                    "Audit timed out waiting for AI analysis. Please retry."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI audit failed", e)
                _auditState.value = AuditUiState.Error(
                    e.localizedMessage ?: "AI safety audit failed. Check network and retry."
                )
            }
        }
    }

    fun askAdvisorAboutSelected(prompt: String) {
        _activeTab.value = AppTab.ADVISOR
        _selectedApp.value = null
        sendChatMessage(prompt)
    }

    fun sendChatMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _isChatBusy.value) return

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = text
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val assistantPlaceholder = ChatMessage(
            id = assistantMsgId,
            isUser = false,
            text = "",
            isStreaming = true
        )

        _chatMessages.value = _chatMessages.value + userMsg + assistantPlaceholder
        _isChatBusy.value = true
        _chatError.value = null

        val focusedApp = _selectedApp.value ?: allApps.value.firstOrNull { it.riskLevel != RiskLevel.SAFE }

        viewModelScope.launch {
            try {
                val reply = aiRepository.sendChatMessageStream(
                    history = chatHistory.toList(),
                    userMessage = text,
                    device = _deviceProfile.value,
                    focusedApp = focusedApp,
                    onDelta = { accumulated ->
                        _chatMessages.value = _chatMessages.value.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(text = accumulated, isStreaming = true)
                            } else {
                                msg
                            }
                        }
                    }
                )

                if (reply.isNotBlank()) {
                    chatHistory.add(content("user") { text(text) })
                    chatHistory.add(content("model") { text(reply) })
                    _chatMessages.value = _chatMessages.value.map { msg ->
                        if (msg.id == assistantMsgId) {
                            msg.copy(text = reply, isStreaming = false)
                        } else {
                            msg
                        }
                    }
                } else {
                    _chatMessages.value = _chatMessages.value.filterNot { it.id == assistantMsgId }
                    _chatError.value = "AI advisor returned an empty response."
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat request timed out", e)
                _chatMessages.value = _chatMessages.value.filterNot { it.id == assistantMsgId }
                _chatError.value = "Response timed out. Please try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat generation failed", e)
                _chatMessages.value = _chatMessages.value.filterNot { it.id == assistantMsgId }
                _chatError.value = e.localizedMessage ?: "Could not reach AI advisor."
            } finally {
                _isChatBusy.value = false
            }
        }
    }

    fun clearChat() {
        chatHistory.clear()
        _chatMessages.value = emptyList()
        _chatError.value = null
    }

    fun deleteProfile(packageName: String) {
        viewModelScope.launch {
            localProfileRepository.deleteProfile(packageName)
            if (isCloudSignedIn) {
                cloudRepository.deleteProfile(packageName)
                    .onSuccess { _statusMessage.value = "Removed profile from local & cloud storage" }
                    .onFailure { _statusMessage.value = "Removed locally (cloud delete failed)" }
            } else {
                _statusMessage.value = "Removed saved profile"
            }
        }
    }

    fun requestExportJson(appName: String, specJson: String) {
        _pendingExport.value = ReportExporter.formatJsonSpec(appName, specJson)
    }

    fun requestExportMarkdown(
        report: AiAuditReport,
        versionName: String,
        previousSnapshot: AuditSnapshot? = null
    ) {
        _pendingExport.value = ReportExporter.formatMarkdownReport(
            report = report,
            versionName = versionName,
            deviceProfile = _deviceProfile.value,
            previousSnapshot = previousSnapshot
        )
    }

    fun requestExportShellScript(
        appName: String,
        packageName: String,
        report: AiAuditReport? = null
    ) {
        _pendingExport.value = ReportExporter.formatShellScript(
            appName = appName,
            packageName = packageName,
            deviceProfile = _deviceProfile.value,
            report = report
        )
    }

    fun consumePendingExport(): ExportRequest? {
        val current = _pendingExport.value
        _pendingExport.value = null
        return current
    }

    fun notifyExportResult(success: Boolean, message: String) {
        _statusMessage.value = if (success) message else "Export failed: $message"
    }
}

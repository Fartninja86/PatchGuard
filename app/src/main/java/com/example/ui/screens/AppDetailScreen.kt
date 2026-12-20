package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ShizukuStatus
import com.example.model.AiAuditReport
import com.example.model.AuditSnapshot
import com.example.model.AuditUiState
import com.example.model.DeviceProfile
import com.example.model.InspectedApp
import com.example.model.LiveDiagUiState
import com.example.ui.components.AppBadgeIcon
import com.example.ui.components.RiskBadge
import com.example.ui.components.ScoreGauge
import com.example.ui.components.StatusPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.CautionAmberContainer
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.RiskCoral
import com.example.ui.theme.RiskCoralContainer
import com.example.ui.theme.VoltLime
import com.example.ui.theme.VoltLimeContainer

@Composable
fun AppDetailScreen(
    app: InspectedApp,
    deviceProfile: DeviceProfile,
    shizukuStatus: ShizukuStatus,
    liveDiagState: LiveDiagUiState,
    auditState: AuditUiState,
    auditHistory: List<AuditSnapshot>,
    canRemoveImportedApk: Boolean,
    onBack: () -> Unit,
    onRunAiAudit: () -> Unit,
    onRunLiveShizukuCheck: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenStore: () -> Unit,
    onRemoveImportedApk: (String) -> Unit,
    onExportJson: (String, String) -> Unit,
    onExportMarkdown: (AiAuditReport, String, AuditSnapshot?) -> Unit,
    onExportScript: (String, String, AiAuditReport?) -> Unit,
    onAskAdvisorFollowUp: (String) -> Unit,
    onOpenTerminalScript: (String) -> Unit,
    onOpenTerminalLiveCheck: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canRemoveImportedApk) {
                IconButton(
                    onClick = { onRemoveImportedApk(app.packageName) },
                    modifier = Modifier.testTag("detail_remove_apk_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove imported APK",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            RiskBadge(riskLevel = app.riskLevel, modifier = Modifier.padding(end = 8.dp))
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Identity & Score Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(20.dp)
                            )
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        AppBadgeIcon(packageName = app.packageName, size = 56.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "v${app.versionName} (${app.versionCode})",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (app.isImportedApk) "Imported Local APK" else if (app.isSystemApp) "Pre-installed App" else "Installed User App",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            StatusPill(
                                text = if (app.abiCompatible) "ABI Matched (${deviceProfile.primaryAbi})" else "ABI Mismatch",
                                tint = if (app.abiCompatible) VoltLime else RiskCoral,
                                containerColor = if (app.abiCompatible) VoltLimeContainer else RiskCoralContainer
                            )
                        }
                        ScoreGauge(
                            score = app.staticSafetyScore,
                            label = "STATIC",
                            size = 82.dp,
                            strokeWidth = 7.dp
                        )
                    }
                }
            }

            // Safe System Handoff & Terminal Script Actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!app.isImportedApk) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenSettings,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("detail_settings_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_open_settings), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOpenStore,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("detail_store_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Store Update", maxLines = 1)
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { onOpenTerminalScript(app.packageName) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("detail_terminal_script_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open ADB / Shizuku Script in Terminal", maxLines = 1)
                    }
                }
            }

            // Primary AI Audit Action Button
            item {
                Button(
                    onClick = onRunAiAudit,
                    enabled = auditState !is AuditUiState.Loading && auditState !is AuditUiState.Streaming,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("run_ai_audit_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (auditState is AuditUiState.Loading || auditState is AuditUiState.Streaming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        val statusLabel = (auditState as? AuditUiState.Streaming)?.statusText
                            ?: "Analyzing app & device…"
                        Text(statusLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (auditState is AuditUiState.Success) "Re-Run AI Safety & Tuning Audit" else stringResource(R.string.action_run_ai_audit),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // AI Audit Result / Error State
            when (auditState) {
                is AuditUiState.Error -> {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = RiskCoralContainer,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = RiskCoral
                                )
                                Text(
                                    text = auditState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                is AuditUiState.Success -> {
                    item {
                        AiAuditReportSection(
                            report = auditState.report,
                            onExportJson = { onExportJson(app.appName, auditState.report.configSpecJson) },
                            onExportMarkdown = {
                                onExportMarkdown(
                                    auditState.report,
                                    app.versionName,
                                    auditHistory.getOrNull(1)
                                )
                            },
                            onExportScript = {
                                onExportScript(app.appName, app.packageName, auditState.report)
                            },
                            onFollowUp = {
                                onAskAdvisorFollowUp(
                                    "Give me a step-by-step non-root stability and battery tuning checklist for ${app.appName} (${app.packageName}) on my ${deviceProfile.displayName}."
                                )
                            }
                        )
                    }
                }
                else -> Unit
            }

            // Versioned Audit Score History & Diff
            if (auditHistory.isNotEmpty()) {
                item {
                    AuditHistoryCard(history = auditHistory)
                }
            }

            // Live Read-Only Shizuku Diagnostics
            item {
                LiveShizukuCard(
                    shizukuStatus = shizukuStatus,
                    liveDiagState = liveDiagState,
                    onRunLiveCheck = onRunLiveShizukuCheck,
                    onOpenTerminalCheck = { onOpenTerminalLiveCheck(app.packageName) }
                )
            }

            // Technical Metrics Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(18.dp)
                            )
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "APK & Runtime Inspection",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        MetricRow("Target / Min SDK", "API ${app.targetSdk} / API ${app.minSdk}")
                        MetricRow("Archive Footprint", app.formattedSize)
                        MetricRow("DEX Count", if (app.dexCount > 0) "${app.dexCount} dex file(s)" else "System protected")
                        MetricRow(
                            "Native ABIs",
                            app.nativeAbis.ifEmpty { listOf("Universal / JVM") }.joinToString(", ")
                        )
                        MetricRow("Installer Source", app.installerPackage ?: "Direct / Unknown")
                        if (app.sha256Checksum.isNotBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "SHA-256 Digest",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = app.sha256Checksum,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            // Static Findings
            if (app.staticFindings.isNotEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = CautionAmberContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .border(
                                    width = 1.dp,
                                    color = CautionAmber.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = CautionAmber,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Static Safety Findings",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CautionAmber
                                )
                            }
                            app.staticFindings.forEach { finding ->
                                Text(
                                    text = "• $finding",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // Permissions Summary
            if (app.permissions.isNotEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Declared Permissions (${app.permissions.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (app.sensitivePermissions.isNotEmpty()) {
                                Text(
                                    text = "Sensitive (${app.sensitivePermissions.size}):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CautionAmber
                                )
                                app.sensitivePermissions.forEach { perm ->
                                    Text(
                                        text = perm.substringAfterLast('.'),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            }
                            val others = app.permissions.filterNot { it in app.sensitivePermissions }.take(12)
                            others.forEach { perm ->
                                Text(
                                    text = perm.substringAfterLast('.'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val hidden = app.permissions.size - app.sensitivePermissions.size - others.size
                            if (hidden > 0) {
                                Text(
                                    text = "+ $hidden additional standard permissions",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun AiAuditReportSection(
    report: AiAuditReport,
    onExportJson: () -> Unit,
    onExportMarkdown: () -> Unit,
    onExportScript: () -> Unit,
    onFollowUp: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = ElectricCyanContainer.copy(alpha = 0.42f),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .border(
                        width = 1.dp,
                        color = ElectricCyan.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ScoreGauge(
                        score = report.overallScore,
                        label = "AI SCORE",
                        size = 84.dp,
                        strokeWidth = 7.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        StatusPill(
                            text = report.safetyVerdict,
                            tint = ElectricCyan,
                            containerColor = ElectricCyanContainer
                        )
                        Text(
                            text = report.stabilityEstimate,
                            style = MaterialTheme.typography.titleSmall,
                            color = VoltLime
                        )
                        Text(
                            text = report.performanceEstimate,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (report.executiveSummary.isNotBlank()) {
                    Text(
                        text = report.executiveSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (report.deviceCompatibilityNote.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = report.deviceCompatibilityNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (report.riskFlags.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Key Safety Checks",
                            style = MaterialTheme.typography.labelLarge,
                            color = CautionAmber
                        )
                        report.riskFlags.forEach { flag ->
                            Text(
                                text = "• $flag",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Actionable Optimization Cards
        if (report.actions.isNotEmpty()) {
            Text(
                text = "Recommended Safe Optimizations",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            report.actions.forEach { action ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (action.isSafeAutomatic) VoltLime else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = action.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(
                                text = "${action.impact} • ${action.category}",
                                tint = MaterialTheme.colorScheme.primary,
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            )
                        }
                        Text(
                            text = action.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Exportable Custom Patch Config Spec (JSON)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline,
                        shape = RoundedCornerShape(16.dp)
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Generated Patch Tuning Spec (JSON)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = report.configSpecJson,
                        style = MaterialTheme.typography.labelSmall,
                        color = VoltLime
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onExportJson,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("export_spec_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("JSON", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onExportMarkdown,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("export_md_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(".md", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onExportScript,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("export_sh_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(".sh", maxLines = 1)
                    }
                }
                Button(
                    onClick = onFollowUp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advisor_followup_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Ask AI Advisor", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

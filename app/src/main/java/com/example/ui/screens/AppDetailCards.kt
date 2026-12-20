package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ShizukuStatus
import com.example.model.AuditSnapshot
import com.example.model.LiveDiagUiState
import com.example.ui.components.StatusPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.CautionAmberContainer
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.RiskCoral
import com.example.ui.theme.RiskCoralContainer
import com.example.ui.theme.VoltLime
import com.example.ui.theme.VoltLimeContainer
import java.text.DateFormat
import java.util.Date

@Composable
internal fun LiveShizukuCard(
    shizukuStatus: ShizukuStatus,
    liveDiagState: LiveDiagUiState,
    onRunLiveCheck: () -> Unit,
    onOpenTerminalCheck: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("detail_live_shizuku_card"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .border(
                    width = 1.dp,
                    color = (if (shizukuStatus.canRunDiagnostics) VoltLime else ElectricCyan).copy(alpha = 0.4f),
                    shape = RoundedCornerShape(18.dp)
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = if (shizukuStatus.canRunDiagnostics) VoltLime else ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Live Shizuku Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPill(
                    text = if (shizukuStatus.canRunDiagnostics) "READY" else "STANDBY",
                    tint = if (shizukuStatus.canRunDiagnostics) VoltLime else CautionAmber,
                    containerColor = if (shizukuStatus.canRunDiagnostics) VoltLimeContainer else CautionAmberContainer
                )
            }

            when (liveDiagState) {
                LiveDiagUiState.Idle -> {
                    Text(
                        text = if (shizukuStatus.canRunDiagnostics) {
                            "Query read-only ART compiler filter, app standby bucket, and live PSS memory for this package."
                        } else {
                            "Optional: connect Shizuku in the Terminal tab to read live ART compilation status, standby bucket, and memory usage."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LiveDiagUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = VoltLime
                        )
                        Text(
                            text = "Reading live diagnostics via Shizuku…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is LiveDiagUiState.Success -> {
                    val diag = liveDiagState.diagnostics
                    DiagKeyValueRow("ART Compiler Filter", diag.compilerFilter)
                    DiagKeyValueRow("Compile Reason", diag.compilationReason)
                    DiagKeyValueRow("Standby Bucket", diag.standbyBucket)
                    DiagKeyValueRow("Memory (TOTAL PSS)", diag.pssMemoryMb)
                    DiagKeyValueRow("Source", diag.source)
                }
                is LiveDiagUiState.Error -> {
                    Text(
                        text = liveDiagState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = RiskCoral
                    )
                }
            }

            if (shizukuStatus.canRunDiagnostics) {
                Button(
                    onClick = onRunLiveCheck,
                    enabled = liveDiagState !is LiveDiagUiState.Loading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_run_live_shizuku_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (liveDiagState is LiveDiagUiState.Success) "Refresh Live Metrics" else "Fetch Live Metrics")
                }
            } else {
                OutlinedButton(
                    onClick = onOpenTerminalCheck,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_open_shizuku_terminal_button")
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Configure Shizuku in Terminal")
                }
            }
        }
    }
}

@Composable
internal fun AuditHistoryCard(
    history: List<AuditSnapshot>,
    modifier: Modifier = Modifier
) {
    if (history.isEmpty()) return

    val newest = history.first()
    val previous = history.getOrNull(1)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("detail_audit_history_card"),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Audit Score History (${history.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (previous != null) {
                    val delta = newest.report.overallScore - previous.report.overallScore
                    val sign = if (delta >= 0) "+" else ""
                    StatusPill(
                        text = "$sign$delta pts",
                        tint = when {
                            delta > 0 -> VoltLime
                            delta < 0 -> RiskCoral
                            else -> ElectricCyan
                        },
                        containerColor = when {
                            delta > 0 -> VoltLimeContainer
                            delta < 0 -> RiskCoralContainer
                            else -> ElectricCyanContainer
                        }
                    )
                }
            }

            history.take(5).forEachIndexed { index, snapshot ->
                val dateLabel = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(snapshot.createdAtMillis))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "v${snapshot.versionName} • ${snapshot.report.safetyVerdict}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${snapshot.report.overallScore}/100",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (index == 0) VoltLime else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (index < history.take(5).lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                }
            }
        }
    }
}

@Composable
private fun DiagKeyValueRow(label: String, value: String) {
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

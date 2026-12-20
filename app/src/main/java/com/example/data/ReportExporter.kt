package com.example.data

import com.example.model.AiAuditReport
import com.example.model.AuditSnapshot
import com.example.model.DeviceProfile
import com.example.model.ExportRequest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportExporter {

    private fun slug(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "app" }

    fun formatJsonSpec(appName: String, specJson: String): ExportRequest =
        ExportRequest(
            fileName = "patchguard_${slug(appName)}_spec.json",
            content = specJson,
            mimeType = "application/json"
        )

    fun formatMarkdownReport(
        report: AiAuditReport,
        versionName: String,
        deviceProfile: DeviceProfile,
        previousSnapshot: AuditSnapshot? = null
    ): ExportRequest {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            .format(Date(report.generatedAtMillis))
        val deltaLine = previousSnapshot?.let { prev ->
            val delta = report.overallScore - prev.report.overallScore
            val sign = if (delta >= 0) "+" else ""
            "**Score Change vs Previous:** $sign$delta pts (from ${prev.report.overallScore} on v${prev.versionName})"
        }

        val md = buildString {
            appendLine("# PatchGuard Safety & Tuning Report — ${report.appName}")
            appendLine()
            appendLine("- **Package:** `${report.packageName}`")
            appendLine("- **Version:** $versionName")
            appendLine("- **Device:** ${deviceProfile.displayName} (Android ${deviceProfile.androidVersion}, API ${deviceProfile.sdkInt}, ${deviceProfile.primaryAbi})")
            appendLine("- **Generated:** $dateStr")
            appendLine("- **AI Score:** ${report.overallScore}/100 (${report.safetyVerdict})")
            if (deltaLine != null) appendLine("- $deltaLine")
            appendLine("- **Stability Estimate:** ${report.stabilityEstimate}")
            appendLine("- **Performance Estimate:** ${report.performanceEstimate}")
            appendLine()
            if (report.executiveSummary.isNotBlank()) {
                appendLine("## Executive Summary")
                appendLine(report.executiveSummary)
                appendLine()
            }
            if (report.deviceCompatibilityNote.isNotBlank()) {
                appendLine("## Device Compatibility Note")
                appendLine(report.deviceCompatibilityNote)
                appendLine()
            }
            if (report.riskFlags.isNotEmpty()) {
                appendLine("## Key Safety Checks")
                report.riskFlags.forEach { flag -> appendLine("- $flag") }
                appendLine()
            }
            if (report.actions.isNotEmpty()) {
                appendLine("## Recommended Safe Optimizations")
                report.actions.forEach { action ->
                    val tag = if (action.isSafeAutomatic) "Safe Auto" else "Manual Review"
                    appendLine("### ${action.title} (${action.impact} • ${action.category} • $tag)")
                    appendLine(action.description)
                    appendLine()
                }
            }
            if (report.configSpecJson.isNotBlank()) {
                appendLine("## Tuning Spec (JSON)")
                appendLine("```json")
                appendLine(report.configSpecJson)
                appendLine("```")
            }
        }.trimEnd()

        return ExportRequest(
            fileName = "patchguard_${slug(report.appName)}_report.md",
            content = md,
            mimeType = "text/markdown"
        )
    }

    fun formatShellScript(
        appName: String,
        packageName: String,
        deviceProfile: DeviceProfile,
        report: AiAuditReport? = null
    ): ExportRequest {
        val base = DiagnosticTerminal.buildAdbScript(packageName, deviceProfile)
        val extra = if (report != null) {
            buildString {
                appendLine()
                appendLine("# --- AI Audit Context ---")
                appendLine("# App: ${report.appName} | Score: ${report.overallScore}/100 | Verdict: ${report.safetyVerdict}")
                report.actions.take(5).forEachIndexed { index, action ->
                    appendLine("# Action ${index + 1} [${action.impact}/${action.category}]: ${action.title}")
                }
            }.trimEnd()
        } else {
            ""
        }

        return ExportRequest(
            fileName = "patchguard_${slug(appName)}_tuning.sh",
            content = (base + if (extra.isNotEmpty()) "\n$extra" else "") + "\n",
            mimeType = "text/x-shellscript"
        )
    }
}

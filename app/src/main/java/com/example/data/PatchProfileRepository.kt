package com.example.data

import com.example.data.local.AuditHistoryDao
import com.example.data.local.AuditHistoryEntity
import com.example.data.local.PatchProfileDao
import com.example.data.local.PatchProfileEntity
import com.example.model.AiAuditReport
import com.example.model.AuditSnapshot
import com.example.model.LocalProfileRecord
import com.example.model.OptimizationAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class PatchProfileRepository(
    private val dao: PatchProfileDao,
    private val historyDao: AuditHistoryDao? = null
) {

    val allProfiles: Flow<List<AiAuditReport>> = dao.getAllProfiles().map { list ->
        list.map { it.toDomain() }
    }

    val allLocalRecords: Flow<List<LocalProfileRecord>> = dao.getAllProfiles().map { list ->
        list.map { entity ->
            LocalProfileRecord(
                report = entity.toDomain(),
                versionName = entity.versionName,
                deviceSummary = entity.deviceSummary
            )
        }
    }

    fun observeHistoryCounts(): Flow<Map<String, Int>> {
        val hd = historyDao ?: return flowOf(emptyMap())
        return hd.observeHistoryCounts().map { rows ->
            rows.associate { it.packageName to it.count }
        }
    }

    fun observeHistory(packageName: String): Flow<List<AuditSnapshot>> {
        val hd = historyDao ?: return flowOf(emptyList())
        return hd.observeHistoryForPackage(packageName).map { list ->
            list.map { it.toSnapshot() }
        }
    }

    suspend fun saveReport(
        report: AiAuditReport,
        versionName: String,
        deviceSummary: String
    ) {
        val riskFlagsJson = serializeRiskFlags(report.riskFlags)
        val actionsJson = serializeActions(report.actions)

        dao.upsertProfile(
            PatchProfileEntity(
                packageName = report.packageName,
                appName = report.appName,
                versionName = versionName,
                overallScore = report.overallScore,
                safetyVerdict = report.safetyVerdict,
                stabilityEstimate = report.stabilityEstimate,
                performanceEstimate = report.performanceEstimate,
                executiveSummary = report.executiveSummary,
                deviceCompatibilityNote = report.deviceCompatibilityNote,
                riskFlagsJson = riskFlagsJson,
                actionsJson = actionsJson,
                configSpecJson = report.configSpecJson,
                deviceSummary = deviceSummary,
                createdAtMillis = report.generatedAtMillis
            )
        )

        historyDao?.insertSnapshot(
            AuditHistoryEntity(
                packageName = report.packageName,
                appName = report.appName,
                versionName = versionName,
                overallScore = report.overallScore,
                safetyVerdict = report.safetyVerdict,
                stabilityEstimate = report.stabilityEstimate,
                performanceEstimate = report.performanceEstimate,
                executiveSummary = report.executiveSummary,
                deviceCompatibilityNote = report.deviceCompatibilityNote,
                riskFlagsJson = riskFlagsJson,
                actionsJson = actionsJson,
                configSpecJson = report.configSpecJson,
                deviceSummary = deviceSummary,
                createdAtMillis = report.generatedAtMillis
            )
        )
    }

    suspend fun deleteProfile(packageName: String) {
        dao.deleteByPackage(packageName)
        historyDao?.deleteHistoryForPackage(packageName)
    }

    private fun serializeRiskFlags(riskFlags: List<String>): String =
        JSONArray().apply { riskFlags.forEach { put(it) } }.toString()

    private fun serializeActions(actions: List<OptimizationAction>): String =
        JSONArray().apply {
            actions.forEach { action ->
                put(JSONObject().apply {
                    put("title", action.title)
                    put("category", action.category)
                    put("impact", action.impact)
                    put("description", action.description)
                    put("isSafeAutomatic", action.isSafeAutomatic)
                })
            }
        }.toString()

    private fun parseRiskFlags(raw: String): List<String> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun parseActions(raw: String): List<OptimizationAction> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { idx ->
            val obj = arr.getJSONObject(idx)
            OptimizationAction(
                title = obj.optString("title"),
                category = obj.optString("category"),
                impact = obj.optString("impact"),
                description = obj.optString("description"),
                isSafeAutomatic = obj.optBoolean("isSafeAutomatic", false)
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun PatchProfileEntity.toDomain(): AiAuditReport = AiAuditReport(
        packageName = packageName,
        appName = appName,
        overallScore = overallScore,
        safetyVerdict = safetyVerdict,
        stabilityEstimate = stabilityEstimate,
        performanceEstimate = performanceEstimate,
        executiveSummary = executiveSummary,
        deviceCompatibilityNote = deviceCompatibilityNote,
        riskFlags = parseRiskFlags(riskFlagsJson),
        actions = parseActions(actionsJson),
        configSpecJson = configSpecJson,
        generatedAtMillis = createdAtMillis
    )

    private fun AuditHistoryEntity.toSnapshot(): AuditSnapshot = AuditSnapshot(
        id = id,
        report = AiAuditReport(
            packageName = packageName,
            appName = appName,
            overallScore = overallScore,
            safetyVerdict = safetyVerdict,
            stabilityEstimate = stabilityEstimate,
            performanceEstimate = performanceEstimate,
            executiveSummary = executiveSummary,
            deviceCompatibilityNote = deviceCompatibilityNote,
            riskFlags = parseRiskFlags(riskFlagsJson),
            actions = parseActions(actionsJson),
            configSpecJson = configSpecJson,
            generatedAtMillis = createdAtMillis
        ),
        versionName = versionName,
        deviceSummary = deviceSummary,
        createdAtMillis = createdAtMillis
    )
}

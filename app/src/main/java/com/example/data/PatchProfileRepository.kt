package com.example.data

import com.example.data.local.PatchProfileDao
import com.example.data.local.PatchProfileEntity
import com.example.model.AiAuditReport
import com.example.model.OptimizationAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class PatchProfileRepository(private val dao: PatchProfileDao) {

    val allProfiles: Flow<List<AiAuditReport>> = dao.getAllProfiles().map { list ->
        list.map { it.toDomain() }
    }

    suspend fun saveReport(
        report: AiAuditReport,
        versionName: String,
        deviceSummary: String
    ) {
        val riskFlagsJson = JSONArray().apply {
            report.riskFlags.forEach { put(it) }
        }.toString()

        val actionsJson = JSONArray().apply {
            report.actions.forEach { action ->
                put(JSONObject().apply {
                    put("title", action.title)
                    put("category", action.category)
                    put("impact", action.impact)
                    put("description", action.description)
                    put("isSafeAutomatic", action.isSafeAutomatic)
                })
            }
        }.toString()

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
    }

    suspend fun deleteProfile(packageName: String) {
        dao.deleteByPackage(packageName)
    }

    private fun PatchProfileEntity.toDomain(): AiAuditReport {
        val riskFlags = try {
            val arr = JSONArray(riskFlagsJson)
            (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }

        val actions = try {
            val arr = JSONArray(actionsJson)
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

        return AiAuditReport(
            packageName = packageName,
            appName = appName,
            overallScore = overallScore,
            safetyVerdict = safetyVerdict,
            stabilityEstimate = stabilityEstimate,
            performanceEstimate = performanceEstimate,
            executiveSummary = executiveSummary,
            deviceCompatibilityNote = deviceCompatibilityNote,
            riskFlags = riskFlags,
            actions = actions,
            configSpecJson = configSpecJson,
            generatedAtMillis = createdAtMillis
        )
    }
}

package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.model.AiAuditReport
import com.example.model.OptimizationAction
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private val VALID_TERMINAL_MODES = setOf("LOCAL_SHELL", "SHIZUKU_READY", "ADB_SCRIPT")

class CloudSyncRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("Please sign in with Google before syncing with Cloud Firestore.")
        }
        return uid
    }

    fun observeProfiles(): Flow<List<AiAuditReport>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/profiles"
        emitAll(
            db.collection("users").document(uid).collection("profiles")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudPatchProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }
                        .sortedByDescending { it.generatedAtMillis }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeTerminalLogs(): Flow<List<CloudTerminalLog>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/terminal_logs"
        emitAll(
            db.collection("users").document(uid).collection("terminal_logs")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudTerminalLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveProfile(
        report: AiAuditReport,
        versionName: String,
        deviceSummary: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/profiles"
        return try {
            val uid = requireUserId()
            val safeDocId = report.packageName
                .replace(Regex("[^a-zA-Z0-9_\\-\\.]"), "_")
                .take(128)
                .ifBlank { "profile_${System.currentTimeMillis()}" }
            val docRef = db.collection("users").document(uid).collection("profiles").document(safeDocId)
            docPath = docRef.path

            val boundedRiskFlags = report.riskFlags.take(20)
            val boundedActions = report.actions.take(15).map { action ->
                mapOf(
                    "title" to action.title.take(120),
                    "category" to action.category.take(40),
                    "impact" to action.impact.take(20),
                    "description" to action.description.take(500),
                    "isSafeAutomatic" to action.isSafeAutomatic
                )
            }

            val existing = docRef.get().await()
            if (existing.exists()) {
                // Partial update preserves immutable userId, packageName, createdAt
                docRef.update(
                    mapOf(
                        "appName" to report.appName.take(120).ifBlank { safeDocId },
                        "versionName" to versionName.take(60).ifBlank { "1.0" },
                        "overallScore" to report.overallScore.coerceIn(0, 100),
                        "safetyVerdict" to report.safetyVerdict.take(60).ifBlank { "Safe — Tunable" },
                        "stabilityEstimate" to report.stabilityEstimate.take(120),
                        "performanceEstimate" to report.performanceEstimate.take(120),
                        "executiveSummary" to report.executiveSummary.take(2000),
                        "deviceCompatibilityNote" to report.deviceCompatibilityNote.take(1000),
                        "riskFlags" to boundedRiskFlags,
                        "actions" to boundedActions,
                        "configSpecJson" to report.configSpecJson.take(12000),
                        "deviceSummary" to deviceSummary.take(300),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "packageName" to report.packageName.take(200).ifBlank { safeDocId },
                        "appName" to report.appName.take(120).ifBlank { safeDocId },
                        "versionName" to versionName.take(60).ifBlank { "1.0" },
                        "overallScore" to report.overallScore.coerceIn(0, 100),
                        "safetyVerdict" to report.safetyVerdict.take(60).ifBlank { "Safe — Tunable" },
                        "stabilityEstimate" to report.stabilityEstimate.take(120),
                        "performanceEstimate" to report.performanceEstimate.take(120),
                        "executiveSummary" to report.executiveSummary.take(2000),
                        "deviceCompatibilityNote" to report.deviceCompatibilityNote.take(1000),
                        "riskFlags" to boundedRiskFlags,
                        "actions" to boundedActions,
                        "configSpecJson" to report.configSpecJson.take(12000),
                        "deviceSummary" to deviceSummary.take(300),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProfile(packageName: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/profiles/$packageName"
        return try {
            val uid = requireUserId()
            val safeDocId = packageName
                .replace(Regex("[^a-zA-Z0-9_\\-\\.]"), "_")
                .take(128)
            val docRef = db.collection("users").document(uid).collection("profiles").document(safeDocId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveTerminalLog(
        command: String,
        output: String,
        mode: String,
        exitCode: Int
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/terminal_logs"
        return try {
            val uid = requireUserId()
            val safeMode = if (mode in VALID_TERMINAL_MODES) mode else "LOCAL_SHELL"
            val docRef = db.collection("users").document(uid).collection("terminal_logs").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "command" to command.take(500).ifBlank { "(empty)" },
                    "output" to output.take(16000),
                    "mode" to safeMode,
                    "exitCode" to exitCode.coerceIn(-9999, 9999),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTerminalLog(logId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/terminal_logs/$logId"
        return try {
            val uid = requireUserId()
            require(logId.isNotBlank()) { "Log ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("terminal_logs").document(logId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun CloudPatchProfile.toDomain(): AiAuditReport = AiAuditReport(
        packageName = packageName,
        appName = appName,
        overallScore = overallScore.toInt().coerceIn(0, 100),
        safetyVerdict = safetyVerdict,
        stabilityEstimate = stabilityEstimate,
        performanceEstimate = performanceEstimate,
        executiveSummary = executiveSummary,
        deviceCompatibilityNote = deviceCompatibilityNote,
        riskFlags = riskFlags,
        actions = actions.map {
            OptimizationAction(
                title = it.title,
                category = it.category,
                impact = it.impact,
                description = it.description,
                isSafeAutomatic = it.isSafeAutomatic
            )
        },
        configSpecJson = configSpecJson,
        generatedAtMillis = updatedAt?.toDate()?.time
            ?: createdAt?.toDate()?.time
            ?: System.currentTimeMillis()
    )
}

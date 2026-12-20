package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudOptimizationAction(
    val title: String = "",
    val category: String = "Stability",
    val impact: String = "Medium",
    val description: String = "",
    @get:PropertyName("isSafeAutomatic")
    @PropertyName("isSafeAutomatic")
    val isSafeAutomatic: Boolean = false
)

@Keep
@IgnoreExtraProperties
data class CloudPatchProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val packageName: String = "",
    val appName: String = "",
    val versionName: String = "1.0",
    val overallScore: Long = 0L,
    val safetyVerdict: String = "Safe — Tunable",
    val stabilityEstimate: String = "",
    val performanceEstimate: String = "",
    val executiveSummary: String = "",
    val deviceCompatibilityNote: String = "",
    val riskFlags: List<String> = emptyList(),
    val actions: List<CloudOptimizationAction> = emptyList(),
    val configSpecJson: String = "{}",
    val deviceSummary: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudTerminalLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val command: String = "",
    val output: String = "",
    val mode: String = "LOCAL_SHELL",
    val exitCode: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

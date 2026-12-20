package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "audit_history",
    indices = [Index(value = ["packageName"])]
)
data class AuditHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val packageName: String,
    val appName: String,
    val versionName: String,
    val overallScore: Int,
    val safetyVerdict: String,
    val stabilityEstimate: String,
    val performanceEstimate: String,
    val executiveSummary: String,
    val deviceCompatibilityNote: String,
    val riskFlagsJson: String,
    val actionsJson: String,
    val configSpecJson: String,
    val deviceSummary: String,
    val createdAtMillis: Long = System.currentTimeMillis()
)

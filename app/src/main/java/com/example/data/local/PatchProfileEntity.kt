package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "patch_profiles")
data class PatchProfileEntity(
    @PrimaryKey val packageName: String,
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

package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `imported_apks` (
                `packageName` TEXT NOT NULL,
                `appName` TEXT NOT NULL,
                `versionName` TEXT NOT NULL,
                `versionCode` INTEGER NOT NULL,
                `targetSdk` INTEGER NOT NULL,
                `minSdk` INTEGER NOT NULL,
                `sizeBytes` INTEGER NOT NULL,
                `lastUpdatedMillis` INTEGER NOT NULL,
                `permissionsJson` TEXT NOT NULL,
                `sensitivePermissionsJson` TEXT NOT NULL,
                `dexCount` INTEGER NOT NULL,
                `nativeAbisJson` TEXT NOT NULL,
                `sha256Checksum` TEXT NOT NULL,
                `staticSafetyScore` INTEGER NOT NULL,
                `riskLevel` TEXT NOT NULL,
                `staticFindingsJson` TEXT NOT NULL,
                `abiCompatible` INTEGER NOT NULL,
                `installerPackage` TEXT,
                `importedAtMillis` INTEGER NOT NULL,
                PRIMARY KEY(`packageName`)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `audit_history` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `packageName` TEXT NOT NULL,
                `appName` TEXT NOT NULL,
                `versionName` TEXT NOT NULL,
                `overallScore` INTEGER NOT NULL,
                `safetyVerdict` TEXT NOT NULL,
                `stabilityEstimate` TEXT NOT NULL,
                `performanceEstimate` TEXT NOT NULL,
                `executiveSummary` TEXT NOT NULL,
                `deviceCompatibilityNote` TEXT NOT NULL,
                `riskFlagsJson` TEXT NOT NULL,
                `actionsJson` TEXT NOT NULL,
                `configSpecJson` TEXT NOT NULL,
                `deviceSummary` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_audit_history_packageName` ON `audit_history` (`packageName`)"
        )
    }
}

@Database(
    entities = [
        PatchProfileEntity::class,
        ImportedApkEntity::class,
        AuditHistoryEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class PatchGuardDatabase : RoomDatabase() {
    abstract fun patchProfileDao(): PatchProfileDao
    abstract fun importedApkDao(): ImportedApkDao
    abstract fun auditHistoryDao(): AuditHistoryDao

    companion object {
        @Volatile
        private var INSTANCE: PatchGuardDatabase? = null

        fun getInstance(context: Context): PatchGuardDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PatchGuardDatabase::class.java,
                    "patchguard_local.db"
                ).addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

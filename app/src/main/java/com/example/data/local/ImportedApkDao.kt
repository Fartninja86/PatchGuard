package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ImportedApkDao {
    @Query("SELECT * FROM imported_apks ORDER BY importedAtMillis DESC")
    fun getAllImportedApks(): Flow<List<ImportedApkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertImportedApk(entity: ImportedApkEntity)

    @Query("DELETE FROM imported_apks WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}

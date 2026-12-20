package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PatchProfileDao {
    @Query("SELECT * FROM patch_profiles ORDER BY createdAtMillis DESC")
    fun getAllProfiles(): Flow<List<PatchProfileEntity>>

    @Query("SELECT * FROM patch_profiles WHERE packageName = :packageName LIMIT 1")
    fun observeProfile(packageName: String): Flow<PatchProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: PatchProfileEntity)

    @Query("DELETE FROM patch_profiles WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}

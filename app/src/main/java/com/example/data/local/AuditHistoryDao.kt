package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class PackageHistoryCount(
    val packageName: String,
    val count: Int
)

@Dao
interface AuditHistoryDao {
    @Query("SELECT * FROM audit_history WHERE packageName = :packageName ORDER BY createdAtMillis DESC, id DESC")
    fun observeHistoryForPackage(packageName: String): Flow<List<AuditHistoryEntity>>

    @Query("SELECT packageName, COUNT(*) AS count FROM audit_history GROUP BY packageName")
    fun observeHistoryCounts(): Flow<List<PackageHistoryCount>>

    @Insert
    suspend fun insertSnapshot(snapshot: AuditHistoryEntity): Long

    @Query("DELETE FROM audit_history WHERE packageName = :packageName")
    suspend fun deleteHistoryForPackage(packageName: String)
}

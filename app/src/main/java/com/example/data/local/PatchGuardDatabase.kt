package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [PatchProfileEntity::class], version = 1, exportSchema = false)
abstract class PatchGuardDatabase : RoomDatabase() {
    abstract fun patchProfileDao(): PatchProfileDao

    companion object {
        @Volatile
        private var INSTANCE: PatchGuardDatabase? = null

        fun getInstance(context: Context): PatchGuardDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PatchGuardDatabase::class.java,
                    "patchguard_local.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

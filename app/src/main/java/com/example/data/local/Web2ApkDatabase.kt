package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.BuildEntity
import com.example.data.model.ProjectEntity

@Database(
    entities = [ProjectEntity::class, BuildEntity::class],
    version = 1,
    exportSchema = false
)
abstract class Web2ApkDatabase : RoomDatabase() {
    abstract fun dao(): Web2ApkDao

    companion object {
        @Volatile
        private var INSTANCE: Web2ApkDatabase? = null

        fun getInstance(context: Context): Web2ApkDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    Web2ApkDatabase::class.java,
                    "web2apk_studio.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

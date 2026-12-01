package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "builds")
data class BuildEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val projectName: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val exportFormat: String,
    val apkPath: String?,
    val apkSizeBytes: Long,
    val aabPath: String?,
    val aabSizeBytes: Long,
    val assetCount: Int,
    val buildDurationMs: Long,
    val iconColorHex: String,
    val customIconPath: String?,
    val certSha256: String,
    val createdAt: Long = System.currentTimeMillis()
)

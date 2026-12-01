package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val template: String = ProjectTemplate.BASE_TEMPLATE.name,
    val iconColorHex: String = "#DC2626",
    val customIconPath: String? = null,
    val appName: String = name,
    val packageName: String,
    val versionName: String = "1.0.0",
    val versionCode: Int = 1,
    val titleBarColorHex: String = "#3F51B5",
    val screenRotation: String = ScreenRotation.AUTO_ROTATE.name,
    val homepage: String = "index.html",
    val exportFormat: String = ExportFormat.APK_AND_AAB.name,
    val fullscreenMode: Boolean = false,
    val hideTitleBar: Boolean = false,
    val allowLongPress: Boolean = true,
    val showLoadingUi: Boolean = true,
    val allowZoom: Boolean = true,
    val pcMode: Boolean = false,
    val mediaAutoplay: Boolean = false,
    val swipeToRefresh: Boolean = true,
    val externalLinksInBrowser: Boolean = true,
    val enableJavaScript: Boolean = true,
    val sourceUrl: String? = null,
    val offlineSnapshot: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

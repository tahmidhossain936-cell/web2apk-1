package com.example.data.model

enum class ExportFormat(val label: String, val shortLabel: String) {
    APK_ONLY("APK Only", "APK Only"),
    AAB_ONLY("AAB Only", "AAB Only"),
    APK_AND_AAB("APK + AAB", "APK + AAB")
}

enum class ScreenRotation(val label: String, val manifestValue: Int) {
    AUTO_ROTATE("Auto Rotate", -1), // SCREEN_ORIENTATION_UNSPECIFIED
    PORTRAIT("Portrait", 1),        // SCREEN_ORIENTATION_PORTRAIT
    LANDSCAPE("Landscape", 0)       // SCREEN_ORIENTATION_LANDSCAPE
}

enum class ProjectTemplate(val title: String, val subtitle: String) {
    HTML_ONLY("HTML Only", "Single HTML file"),
    HTML_CSS("HTML + CSS", "HTML & stylesheet"),
    BASE_TEMPLATE("HTML + CSS + JS", "Full web starter"),
    IMAGE_GALLERY("Image Gallery", "Responsive photo grid"),
    LANDING_PAGE("Landing Page", "Modern app showcase")
}

enum class ProjectFileCategory(val label: String) {
    ALL("All"),
    HTML_JS("HTML/JS"),
    IMAGE("Image"),
    MEDIA("Media"),
    PDF("PDF")
}

data class ProjectFileItem(
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val category: ProjectFileCategory,
    val isEditableText: Boolean,
    val isHtml: Boolean
)

data class UrlCheckResult(
    val url: String,
    val isReachable: Boolean,
    val statusCode: Int,
    val title: String?,
    val contentType: String?,
    val responseTimeMs: Long,
    val errorMessage: String? = null
)

data class InspectionEntry(
    val path: String,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val crc32: Long,
    val category: String
)

data class PackageInspectionResult(
    val fileName: String,
    val fileSizeBytes: Long,
    val packageType: String, // "Android APK" or "Android App Bundle (AAB)"
    val packageName: String?,
    val versionName: String?,
    val versionCode: String?,
    val minSdk: String?,
    val targetSdk: String?,
    val hasJarSignature: Boolean,
    val hasApkV2Signature: Boolean,
    val signerSha256: String?,
    val signerSubject: String?,
    val totalEntries: Int,
    val dexCount: Int,
    val assetCount: Int,
    val resourceCount: Int,
    val entries: List<InspectionEntry>,
    val error: String? = null
)

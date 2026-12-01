package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ProjectStorageManager
import com.example.data.local.UserPreferencesRepository
import com.example.data.local.Web2ApkDatabase
import com.example.data.model.BuildEntity
import com.example.data.model.ExportFormat
import com.example.data.model.PackageInspectionResult
import com.example.data.model.ProjectEntity
import com.example.data.model.ProjectFileItem
import com.example.data.model.ProjectTemplate
import com.example.data.model.UrlCheckResult
import com.example.engine.PackageBuilder
import com.example.engine.PackageInspector
import com.example.engine.SigningKeyManager
import com.example.engine.UrlFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface UrlCheckUiState {
    data object Idle : UrlCheckUiState
    data object Checking : UrlCheckUiState
    data class Result(val data: UrlCheckResult) : UrlCheckUiState
}

class Web2ApkViewModel(application: Application) : AndroidViewModel(application) {

    private val db = Web2ApkDatabase.getInstance(application)
    private val dao = db.dao()
    val prefs = UserPreferencesRepository(application)
    val storage = ProjectStorageManager(application)
    private val keyManager = SigningKeyManager(application)
    private val packageBuilder = PackageBuilder(application, storage, keyManager)
    private val urlFetcher = UrlFetcher()
    private val packageInspector = PackageInspector(application)

    val projects: StateFlow<List<ProjectEntity>> = dao.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val builds: StateFlow<List<BuildEntity>> = dao.observeBuilds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val buildCount: StateFlow<Int> = dao.observeBuildCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val darkMode: StateFlow<Boolean> = prefs.darkMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val defaultExportFormat: StateFlow<ExportFormat> = prefs.defaultExportFormat
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ExportFormat.APK_AND_AAB)

    private val _signingFingerprint = MutableStateFlow("Loading...")
    val signingFingerprint: StateFlow<String> = _signingFingerprint.asStateFlow()

    private val _urlCheckState = MutableStateFlow<UrlCheckUiState>(UrlCheckUiState.Idle)
    val urlCheckState: StateFlow<UrlCheckUiState> = _urlCheckState.asStateFlow()

    private val _isBuilding = MutableStateFlow(false)
    val isBuilding: StateFlow<Boolean> = _isBuilding.asStateFlow()

    private val _latestBuildResult = MutableStateFlow<BuildEntity?>(null)
    val latestBuildResult: StateFlow<BuildEntity?> = _latestBuildResult.asStateFlow()

    private val _projectFiles = MutableStateFlow<List<ProjectFileItem>>(emptyList())
    val projectFiles: StateFlow<List<ProjectFileItem>> = _projectFiles.asStateFlow()

    private val _inspectionResult = MutableStateFlow<PackageInspectionResult?>(null)
    val inspectionResult: StateFlow<PackageInspectionResult?> = _inspectionResult.asStateFlow()

    private val _isInspecting = MutableStateFlow(false)
    val isInspecting: StateFlow<Boolean> = _isInspecting.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    init {
        viewModelScope.launch {
            val mat = keyManager.getOrCreateKeyMaterial()
            _signingFingerprint.value = mat.sha256Fingerprint
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = msg
    }

    fun dismissBuildComplete() {
        _latestBuildResult.value = null
    }

    fun observeProject(projectId: String): Flow<ProjectEntity?> = dao.observeProjectById(projectId)

    suspend fun getProjectOnce(projectId: String): ProjectEntity? = dao.getProjectById(projectId)

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch { prefs.setDarkMode(enabled) }
    }

    fun setDefaultExportFormat(format: ExportFormat) {
        viewModelScope.launch { prefs.setDefaultExportFormat(format) }
    }

    fun rotateSigningKey() {
        viewModelScope.launch {
            val mat = keyManager.rotateKey()
            _signingFingerprint.value = mat.sha256Fingerprint
            _toastMessage.value = "Generated new RSA-2048 signing key"
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            val freed = storage.clearCaches()
            val kb = freed / 1024
            _toastMessage.value = if (kb > 0) "Cleared ${kb} KB of cache & WebView data" else "WebView data & temp files cleared"
        }
    }

    fun checkUrl(rawUrl: String) {
        if (rawUrl.isBlank()) {
            _toastMessage.value = "Enter a valid website URL"
            return
        }
        viewModelScope.launch {
            _urlCheckState.value = UrlCheckUiState.Checking
            prefs.setLastUrl(rawUrl.trim())
            val res = urlFetcher.checkUrl(rawUrl)
            _urlCheckState.value = UrlCheckUiState.Result(res)
        }
    }

    fun clearUrlCheck() {
        _urlCheckState.value = UrlCheckUiState.Idle
    }

    fun createProject(
        rawName: String,
        template: ProjectTemplate,
        iconColorHex: String,
        customIconUri: Uri?,
        importedUris: List<Uri>,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            val name = rawName.trim().ifBlank { "MyWebsite" }
            val id = UUID.randomUUID().toString()
            val pkgSeg = ProjectStorageManager.sanitizePackageSegment(name)
            val format = defaultExportFormat.value
            val customIconPath = customIconUri?.let { storage.importCustomIcon(id, it) }

            val entity = ProjectEntity(
                id = id,
                name = name,
                appName = name,
                template = template.name,
                iconColorHex = iconColorHex,
                customIconPath = customIconPath,
                packageName = "com.mycompany.$pkgSeg",
                exportFormat = format.name
            )
            storage.getProjectDir(id)
            var homepage = "index.html"
            if (importedUris.isEmpty()) {
                storage.populateTemplate(id, name, template)
            } else {
                val importedItems = importedUris.flatMap { storage.importUriIntoProject(id, it) }
                val preferredHtml = importedItems.firstOrNull { it.name.equals("index.html", ignoreCase = true) }
                    ?: importedItems.firstOrNull { it.isHtml }
                homepage = preferredHtml?.relativePath ?: storage.ensureEntryHtmlIfMissing(id, name)
            }
            dao.upsertProject(entity.copy(homepage = homepage))
            loadProjectFiles(id)
            onCreated(id)
        }
    }

    fun buildUrlProject(rawUrl: String, offlineSnapshot: Boolean) {
        if (rawUrl.isBlank()) {
            _toastMessage.value = "Please enter a website URL"
            return
        }
        viewModelScope.launch {
            _isBuilding.value = true
            try {
                val normalized = urlFetcher.normalizeUrl(rawUrl)
                prefs.setLastUrl(normalized)
                val host = runCatching { Uri.parse(normalized).host.orEmpty() }.getOrDefault("")
                    .removePrefix("www.")
                val projectName = host.substringBefore('.').ifBlank { "WebSiteApp" }
                    .replaceFirstChar { it.uppercaseChar() }
                val id = UUID.randomUUID().toString()
                val pkgSeg = ProjectStorageManager.sanitizePackageSegment(projectName)
                val projectDir = storage.getProjectDir(id)

                var resolvedTitle = projectName
                if (offlineSnapshot) {
                    val snap = urlFetcher.snapshotToDir(normalized, projectDir)
                    snap.onSuccess { title ->
                        if (title.isNotBlank()) resolvedTitle = title.take(28)
                    }.onFailure { err ->
                        _toastMessage.value = "Snapshot failed (${err.message}); falling back to live URL"
                    }
                } else {
                    storage.writeTextFile(
                        id,
                        "index.html",
                        "<!DOCTYPE html><html><head><meta http-equiv=\"refresh\" content=\"0;url=$normalized\" /></head><body>Redirecting to $normalized...</body></html>"
                    )
                }

                val format = defaultExportFormat.value
                val project = ProjectEntity(
                    id = id,
                    name = resolvedTitle,
                    appName = resolvedTitle,
                    packageName = "com.mycompany.$pkgSeg",
                    exportFormat = format.name,
                    sourceUrl = normalized,
                    offlineSnapshot = offlineSnapshot && File(projectDir, "index.html").exists()
                )
                dao.upsertProject(project)
                compileProjectInternal(project)
            } finally {
                _isBuilding.value = false
            }
        }
    }

    fun loadProjectFiles(projectId: String) {
        viewModelScope.launch {
            _projectFiles.value = storage.listProjectFiles(projectId)
        }
    }

    fun createNewFile(projectId: String, fileName: String) {
        if (fileName.isBlank()) return
        viewModelScope.launch {
            storage.createStarterFile(projectId, fileName)
            _projectFiles.value = storage.listProjectFiles(projectId)
            _toastMessage.value = "Created $fileName"
        }
    }

    fun importFilesIntoProject(projectId: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val imported = uris.flatMap { uri -> storage.importUriIntoProject(projectId, uri) }
            val current = dao.getProjectById(projectId)
            if (current != null && imported.isNotEmpty()) {
                val projectDir = storage.getProjectDir(projectId)
                val currentHomeExists = File(projectDir, current.homepage.trimStart('/')).isFile
                val newHome = if (!currentHomeExists) {
                    imported.firstOrNull { it.name.equals("index.html", ignoreCase = true) }?.relativePath
                        ?: imported.firstOrNull { it.isHtml }?.relativePath
                        ?: storage.ensureEntryHtmlIfMissing(projectId, current.name)
                } else {
                    current.homepage
                }
                dao.updateProject(current.copy(homepage = newHome, updatedAt = System.currentTimeMillis()))
            }
            _projectFiles.value = storage.listProjectFiles(projectId)
            if (imported.isNotEmpty()) _toastMessage.value = "Imported ${imported.size} file(s)"
        }
    }

    fun deleteFileFromProject(projectId: String, relativePath: String) {
        viewModelScope.launch {
            storage.deleteProjectFile(projectId, relativePath)
            val current = dao.getProjectById(projectId)
            if (current != null) {
                val resolvedHome = storage.resolveHomepage(projectId, current.homepage)
                if (resolvedHome != current.homepage) {
                    dao.updateProject(current.copy(homepage = resolvedHome, updatedAt = System.currentTimeMillis()))
                }
            }
            _projectFiles.value = storage.listProjectFiles(projectId)
        }
    }

    fun setHomepage(projectId: String, relativePath: String) {
        viewModelScope.launch {
            val current = dao.getProjectById(projectId) ?: return@launch
            dao.updateProject(current.copy(homepage = relativePath, updatedAt = System.currentTimeMillis()))
            _toastMessage.value = "Homepage set to $relativePath"
        }
    }

    suspend fun readCodeFile(projectId: String, relativePath: String): String {
        return storage.readTextFile(projectId, relativePath)
    }

    fun saveCodeFile(projectId: String, relativePath: String, content: String, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            storage.writeTextFile(projectId, relativePath, content)
            val current = dao.getProjectById(projectId)
            if (current != null) {
                dao.updateProject(current.copy(updatedAt = System.currentTimeMillis()))
            }
            _projectFiles.value = storage.listProjectFiles(projectId)
            _toastMessage.value = "Saved $relativePath"
            onSaved()
        }
    }

    fun updateProject(project: ProjectEntity) {
        viewModelScope.launch {
            dao.updateProject(project.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    fun updateCustomIcon(projectId: String, uri: Uri) {
        viewModelScope.launch {
            val path = storage.importCustomIcon(projectId, uri) ?: return@launch
            val current = dao.getProjectById(projectId) ?: return@launch
            dao.updateProject(current.copy(customIconPath = path, updatedAt = System.currentTimeMillis()))
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            dao.deleteProjectById(project.id)
            storage.deleteProjectDirectory(project.id)
            _toastMessage.value = "Deleted ${project.name}"
        }
    }

    fun buildProject(project: ProjectEntity) {
        viewModelScope.launch {
            _isBuilding.value = true
            try {
                val normalizedHome = if (!project.sourceUrl.isNullOrBlank() && !project.offlineSnapshot) {
                    project.homepage
                } else {
                    storage.resolveHomepage(project.id, project.homepage)
                }
                val normalized = project.copy(
                    appName = project.appName.trim().ifBlank { project.name.trim() }.ifBlank { "WebApp" },
                    packageName = ProjectStorageManager.sanitizePackageName(project.packageName),
                    versionName = project.versionName.trim().ifBlank { "1.0.0" },
                    versionCode = project.versionCode.coerceAtLeast(1),
                    homepage = normalizedHome,
                    updatedAt = System.currentTimeMillis()
                )
                dao.upsertProject(normalized)
                compileProjectInternal(normalized)
            } finally {
                _isBuilding.value = false
            }
        }
    }

    private suspend fun compileProjectInternal(project: ProjectEntity) {
        val artifacts = packageBuilder.build(project)
        val buildEntity = BuildEntity(
            id = UUID.randomUUID().toString(),
            projectId = project.id,
            projectName = project.name,
            appName = project.appName.ifBlank { project.name },
            packageName = project.packageName,
            versionName = project.versionName,
            versionCode = project.versionCode,
            exportFormat = project.exportFormat,
            apkPath = artifacts.apkFile?.absolutePath,
            apkSizeBytes = artifacts.apkFile?.length() ?: 0L,
            aabPath = artifacts.aabFile?.absolutePath,
            aabSizeBytes = artifacts.aabFile?.length() ?: 0L,
            assetCount = artifacts.assetCount,
            buildDurationMs = artifacts.durationMs,
            iconColorHex = project.iconColorHex,
            customIconPath = project.customIconPath,
            certSha256 = artifacts.certSha256
        )
        dao.insertBuild(buildEntity)
        _latestBuildResult.value = buildEntity
    }

    fun deleteBuild(build: BuildEntity) {
        viewModelScope.launch {
            dao.deleteBuildById(build.id)
            storage.deleteBuildFiles(build.apkPath, build.aabPath)
            _toastMessage.value = "Deleted build ${build.appName} v${build.versionName}"
        }
    }

    fun inspectArtifactPath(path: String) {
        viewModelScope.launch {
            _isInspecting.value = true
            try {
                _inspectionResult.value = packageInspector.inspectFile(File(path))
            } finally {
                _isInspecting.value = false
            }
        }
    }

    fun inspectPackageUri(uri: Uri) {
        viewModelScope.launch {
            _isInspecting.value = true
            try {
                _inspectionResult.value = packageInspector.inspectUri(uri)
            } finally {
                _isInspecting.value = false
            }
        }
    }

    fun saveArtifactToUri(sourcePath: String, destinationUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(sourcePath)
            if (!file.exists()) {
                _toastMessage.value = "Package file not found"
                return@launch
            }
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(destinationUri)?.use { out ->
                    file.inputStream().use { input -> input.copyTo(out) }
                }
            }.onSuccess {
                _toastMessage.value = "Exported ${file.name}"
            }.onFailure { err ->
                _toastMessage.value = "Export failed: ${err.message}"
            }
        }
    }

    fun shareArtifact(filePath: String) {
        val ctx = getApplication<Application>()
        val file = File(filePath)
        if (!file.exists()) {
            _toastMessage.value = "Package file not found"
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val mime = if (file.extension.equals("apk", ignoreCase = true)) {
            "application/vnd.android.package-archive"
        } else {
            "application/octet-stream"
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Share ${file.name}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(chooser)
    }

    fun getStartUrlForPreview(project: ProjectEntity): String {
        return if (!project.sourceUrl.isNullOrBlank() && !project.offlineSnapshot) {
            project.sourceUrl
        } else {
            val dir = storage.getProjectDir(project.id)
            val file = File(dir, project.homepage.trimStart('/'))
            "file://${file.absolutePath}"
        }
    }
}

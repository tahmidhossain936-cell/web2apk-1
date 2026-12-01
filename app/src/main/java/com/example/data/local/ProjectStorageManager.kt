package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.example.data.model.ProjectFileCategory
import com.example.data.model.ProjectFileItem
import com.example.data.model.ProjectTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class ProjectStorageManager(private val context: Context) {

    private val projectsRoot: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    val buildsRoot: File
        get() = File(context.filesDir, "builds").apply { mkdirs() }

    private val iconsRoot: File
        get() = File(context.filesDir, "icons").apply { mkdirs() }

    fun getProjectDir(projectId: String): File {
        return File(projectsRoot, projectId).apply { mkdirs() }
    }

    suspend fun populateTemplate(
        projectId: String,
        projectName: String,
        template: ProjectTemplate
    ) = withContext(Dispatchers.IO) {
        val dir = getProjectDir(projectId)
        when (template) {
            ProjectTemplate.HTML_ONLY -> {
                File(dir, "index.html").writeText(htmlOnly(projectName))
            }
            ProjectTemplate.HTML_CSS -> {
                File(dir, "index.html").writeText(htmlCssHtml(projectName))
                File(dir, "style.css").writeText(baseCss())
            }
            ProjectTemplate.BASE_TEMPLATE -> {
                File(dir, "index.html").writeText(baseHtml(projectName))
                File(dir, "style.css").writeText(baseCss())
                File(dir, "app.js").writeText(baseJs(projectName))
            }
            ProjectTemplate.IMAGE_GALLERY -> {
                File(dir, "index.html").writeText(galleryHtml(projectName))
                File(dir, "gallery.css").writeText(galleryCss())
                File(dir, "gallery.js").writeText(galleryJs())
            }
            ProjectTemplate.LANDING_PAGE -> {
                File(dir, "index.html").writeText(landingHtml(projectName))
                File(dir, "landing.css").writeText(landingCss())
                File(dir, "main.js").writeText(landingJs())
            }
        }
    }

    suspend fun listProjectFiles(projectId: String): List<ProjectFileItem> = withContext(Dispatchers.IO) {
        val dir = getProjectDir(projectId)
        if (!dir.exists()) return@withContext emptyList()
        dir.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val rel = file.relativeTo(dir).path.replace(File.separatorChar, '/')
                val ext = file.extension.lowercase(Locale.ROOT)
                val cat = categorizeExtension(ext)
                ProjectFileItem(
                    name = file.name,
                    relativePath = rel,
                    absolutePath = file.absolutePath,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                    category = cat,
                    isEditableText = ext in EDITABLE_EXTENSIONS,
                    isHtml = ext == "html" || ext == "htm"
                )
            }
            .sortedWith(
                compareByDescending<ProjectFileItem> { it.name.equals("index.html", ignoreCase = true) }
                    .thenBy { !it.isHtml }
                    .thenBy { it.relativePath.lowercase(Locale.ROOT) }
            )
            .toList()
    }

    suspend fun readTextFile(projectId: String, relativePath: String): String = withContext(Dispatchers.IO) {
        val file = resolveSafe(projectId, relativePath)
        if (file.exists() && file.isFile) file.readText() else ""
    }

    suspend fun writeTextFile(projectId: String, relativePath: String, content: String): File =
        withContext(Dispatchers.IO) {
            val file = resolveSafe(projectId, relativePath)
            file.parentFile?.mkdirs()
            file.writeText(content)
            file
        }

    suspend fun createStarterFile(projectId: String, fileName: String): ProjectFileItem =
        withContext(Dispatchers.IO) {
            val sanitized = fileName.trim().replace("..", "").trimStart('/')
            val file = resolveSafe(projectId, sanitized)
            file.parentFile?.mkdirs()
            val ext = file.extension.lowercase(Locale.ROOT)
            if (!file.exists()) {
                val existingFiles = listProjectFiles(projectId)
                val firstCss = existingFiles.firstOrNull { it.name.endsWith(".css", ignoreCase = true) }?.relativePath
                val firstJs = existingFiles.firstOrNull { it.name.endsWith(".js", ignoreCase = true) }?.relativePath
                val starter = when (ext) {
                    "html", "htm" -> buildStarterHtml(file.nameWithoutExtension, firstCss, firstJs)
                    "css" -> "/* Stylesheet: ${file.name} */\nbody {\n  font-family: system-ui, sans-serif;\n  margin: 0;\n  padding: 20px;\n}\n"
                    "js" -> "// Script: ${file.name}\ndocument.addEventListener('DOMContentLoaded', () => {\n  console.log('${file.name} loaded');\n});\n"
                    else -> ""
                }
                file.writeText(starter)
            }
            toProjectFileItem(file, sanitized)
        }

    suspend fun importUriIntoProject(projectId: String, uri: Uri): List<ProjectFileItem> =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val displayName = queryDisplayName(uri) ?: "imported_${System.currentTimeMillis()}"
            val cleanName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            if (cleanName.endsWith(".zip", ignoreCase = true)) {
                val imported = mutableListOf<ProjectFileItem>()
                resolver.openInputStream(uri)?.use { rawIn ->
                    java.util.zip.ZipInputStream(rawIn).use { zis ->
                        val rawEntries = mutableListOf<Pair<String, ByteArray>>()
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory && !entry.name.startsWith("__MACOSX/")) {
                                val normalized = entry.name.replace('\\', '/').trimStart('/')
                                if (normalized.isNotBlank() && !normalized.contains("..")) {
                                    rawEntries.add(normalized to zis.readBytes())
                                }
                            }
                            entry = zis.nextEntry
                        }
                        // Strip common single root directory (e.g. "my-site/index.html" -> "index.html")
                        val topFolders = rawEntries.map { it.first.substringBefore('/', "") }.filter { it.isNotEmpty() }.toSet()
                        val stripPrefix = if (topFolders.size == 1 && rawEntries.all { it.first.contains('/') }) {
                            topFolders.first() + "/"
                        } else ""
                        rawEntries.forEach { (relRaw, data) ->
                            val rel = if (stripPrefix.isNotEmpty()) relRaw.removePrefix(stripPrefix) else relRaw
                            if (rel.isNotBlank()) {
                                val dest = resolveSafe(projectId, rel)
                                dest.parentFile?.mkdirs()
                                dest.writeBytes(data)
                                imported.add(toProjectFileItem(dest, rel))
                            }
                        }
                    }
                }
                return@withContext imported
            }

            val dest = resolveSafe(projectId, cleanName)
            dest.parentFile?.mkdirs()
            resolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext emptyList()

            listOf(toProjectFileItem(dest, cleanName))
        }

    suspend fun ensureEntryHtmlIfMissing(projectId: String, projectName: String): String =
        withContext(Dispatchers.IO) {
            val files = listProjectFiles(projectId)
            val existingHtml = files.firstOrNull { it.isHtml }
            if (existingHtml != null) return@withContext existingHtml.relativePath

            val cssFiles = files.filter { it.name.endsWith(".css", ignoreCase = true) }
            val jsFiles = files.filter { it.name.endsWith(".js", ignoreCase = true) }
            val cssLinks = cssFiles.joinToString("\n") { "  <link rel=\"stylesheet\" href=\"${it.relativePath}\" />" }
            val jsScripts = jsFiles.joinToString("\n") { "  <script src=\"${it.relativePath}\"></script>" }

            val generatedHtml = buildString {
                appendLine("<!DOCTYPE html>")
                appendLine("<html lang=\"en\">")
                appendLine("<head>")
                appendLine("  <meta charset=\"UTF-8\" />")
                appendLine("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\" />")
                appendLine("  <title>$projectName</title>")
                if (cssLinks.isNotEmpty()) appendLine(cssLinks) else {
                    appendLine("  <style>body{font-family:system-ui,sans-serif;margin:0;padding:24px;background:#f8fafc;color:#0f172a;}</style>")
                }
                appendLine("</head>")
                appendLine("<body>")
                appendLine("  <main class=\"shell\">")
                appendLine("    <h1>$projectName</h1>")
                appendLine("    <p>Entry page generated automatically for your project assets.</p>")
                appendLine("  </main>")
                if (jsScripts.isNotEmpty()) appendLine(jsScripts)
                appendLine("</body>")
                appendLine("</html>")
            }
            writeTextFile(projectId, "index.html", generatedHtml)
            "index.html"
        }

    suspend fun resolveHomepage(projectId: String, currentHomepage: String): String =
        withContext(Dispatchers.IO) {
            val dir = getProjectDir(projectId)
            val clean = currentHomepage.trimStart('/')
            if (clean.isNotBlank() && File(dir, clean).isFile) {
                return@withContext clean
            }
            val files = listProjectFiles(projectId)
            files.firstOrNull { it.name.equals("index.html", ignoreCase = true) }?.relativePath
                ?: files.firstOrNull { it.isHtml }?.relativePath
                ?: "index.html"
        }

    private fun toProjectFileItem(file: File, relativePath: String): ProjectFileItem {
        val ext = file.extension.lowercase(Locale.ROOT)
        return ProjectFileItem(
            name = file.name,
            relativePath = relativePath,
            absolutePath = file.absolutePath,
            sizeBytes = file.length(),
            lastModified = file.lastModified(),
            category = categorizeExtension(ext),
            isEditableText = ext in EDITABLE_EXTENSIONS,
            isHtml = ext == "html" || ext == "htm"
        )
    }

    suspend fun importCustomIcon(projectId: String, uri: Uri): String? =
        withContext(Dispatchers.IO) {
            val dest = File(iconsRoot, "${projectId}_${System.currentTimeMillis()}.png")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext null
            dest.absolutePath
        }

    suspend fun deleteProjectFile(projectId: String, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val file = resolveSafe(projectId, relativePath)
            file.exists() && file.delete()
        }

    suspend fun deleteProjectDirectory(projectId: String) = withContext(Dispatchers.IO) {
        val dir = File(projectsRoot, projectId)
        if (dir.exists()) dir.deleteRecursively()
    }

    suspend fun deleteBuildFiles(apkPath: String?, aabPath: String?) = withContext(Dispatchers.IO) {
        apkPath?.let { File(it).takeIf(File::exists)?.delete() }
        aabPath?.let { File(it).takeIf(File::exists)?.delete() }
    }

    suspend fun clearCaches(): Long = withContext(Dispatchers.IO) {
        var cleared = 0L
        context.cacheDir.walkTopDown().forEach { f ->
            if (f.isFile) {
                cleared += f.length()
                f.delete()
            }
        }
        withContext(Dispatchers.Main) {
            runCatching {
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
        }
        cleared
    }

    private fun resolveSafe(projectId: String, relativePath: String): File {
        val root = getProjectDir(projectId).canonicalFile
        val target = File(root, relativePath.trimStart('/')).canonicalFile
        require(target.path.startsWith(root.path)) { "Invalid path traversal" }
        return target
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun categorizeExtension(ext: String): ProjectFileCategory = when (ext) {
        "html", "htm", "css", "js", "mjs", "json", "txt", "xml", "svg" -> ProjectFileCategory.HTML_JS
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "ico" -> ProjectFileCategory.IMAGE
        "mp3", "wav", "ogg", "m4a", "mp4", "webm" -> ProjectFileCategory.MEDIA
        "pdf" -> ProjectFileCategory.PDF
        else -> ProjectFileCategory.HTML_JS
    }

    companion object {
        private val EDITABLE_EXTENSIONS = setOf(
            "html", "htm", "css", "js", "mjs", "json", "txt", "xml", "svg", "md"
        )

        fun sanitizePackageSegment(raw: String): String {
            val cleaned = raw.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]"), "")
                .take(24)
            return when {
                cleaned.isEmpty() -> "webapp"
                cleaned.first().isDigit() -> "app$cleaned"
                cleaned in JAVA_KEYWORDS -> "${cleaned}app"
                else -> cleaned
            }
        }

        fun sanitizePackageName(raw: String): String {
            val segments = raw.trim()
                .lowercase(Locale.ROOT)
                .split('.')
                .mapNotNull { part ->
                    val cleaned = part.replace(Regex("[^a-z0-9_]"), "")
                    if (cleaned.isEmpty()) null
                    else {
                        val fixedStart = if (cleaned.first().isDigit()) "a$cleaned" else cleaned
                        if (fixedStart in JAVA_KEYWORDS) "${fixedStart}_app" else fixedStart
                    }
                }
            return when {
                segments.isEmpty() -> "com.mycompany.webapp"
                segments.size == 1 -> "com.mycompany.${segments.first()}"
                else -> segments.joinToString(".")
            }
        }

        private val JAVA_KEYWORDS = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
            "class", "const", "continue", "default", "do", "double", "else", "enum",
            "extends", "final", "finally", "float", "for", "goto", "if", "implements",
            "import", "instanceof", "int", "interface", "long", "native", "new", "package",
            "private", "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws", "transient",
            "try", "void", "volatile", "while", "true", "false", "null"
        )

        private fun buildStarterHtml(title: String, cssPath: String?, jsPath: String?): String = buildString {
            appendLine("<!DOCTYPE html>")
            appendLine("<html lang=\"en\">")
            appendLine("<head>")
            appendLine("  <meta charset=\"UTF-8\" />")
            appendLine("  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\" />")
            appendLine("  <title>$title</title>")
            if (cssPath != null) {
                appendLine("  <link rel=\"stylesheet\" href=\"$cssPath\" />")
            } else {
                appendLine("  <style>body{font-family:system-ui,sans-serif;margin:0;padding:24px;background:#f8fafc;color:#0f172a;}</style>")
            }
            appendLine("</head>")
            appendLine("<body>")
            appendLine("  <main class=\"card\">")
            appendLine("    <h1>$title</h1>")
            appendLine("    <p>Edit this page inside Web2APK Studio.</p>")
            appendLine("  </main>")
            if (jsPath != null) {
                appendLine("  <script src=\"$jsPath\"></script>")
            }
            appendLine("</body>")
            appendLine("</html>")
        }

        private fun htmlOnly(appName: String) = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>$appName</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      display: grid;
      place-items: center;
      padding: 24px;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: #f4f7fb;
      color: #0f172a;
    }
    .shell {
      width: 100%;
      max-width: 420px;
      background: #ffffff;
      border-radius: 24px;
      padding: 28px;
      box-shadow: 0 12px 32px rgba(15, 23, 42, 0.08);
    }
    .badge {
      display: inline-block;
      padding: 6px 12px;
      border-radius: 999px;
      background: #e0edff;
      color: #0b66ff;
      font-size: 12px;
      font-weight: 600;
    }
    h1 { margin: 16px 0 8px; font-size: 28px; }
    p { color: #64748b; line-height: 1.5; }
  </style>
</head>
<body>
  <main class="shell">
    <span class="badge">HTML Only App</span>
    <h1>$appName</h1>
    <p>Your standalone HTML5 page is ready to preview, customize, and package into an Android APK & AAB.</p>
  </main>
</body>
</html>
""".trimIndent()

        private fun htmlCssHtml(appName: String) = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>$appName</title>
  <link rel="stylesheet" href="style.css" />
</head>
<body>
  <main class="shell">
    <span class="badge">HTML + CSS App</span>
    <h1>$appName</h1>
    <p class="lead">Styled with an external stylesheet and bundled offline inside your APK & AAB.</p>
    <div class="stats">
      <div class="stat">
        <strong>HTML5</strong>
        <span>Structure</span>
      </div>
      <div class="stat">
        <strong>CSS3</strong>
        <span>Responsive</span>
      </div>
    </div>
  </main>
</body>
</html>
""".trimIndent()

        private fun baseHtml(appName: String) = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>$appName</title>
  <link rel="stylesheet" href="style.css" />
</head>
<body>
  <main class="shell">
    <span class="badge">Built with Web2APK</span>
    <h1>$appName</h1>
    <p class="lead">Your mobile-ready HTML5 application is packaged and running smoothly.</p>
    <div class="stats">
      <div class="stat">
        <strong id="tapCount">0</strong>
        <span>Interactions</span>
      </div>
      <div class="stat">
        <strong>Offline</strong>
        <span>Ready</span>
      </div>
    </div>
    <button id="actionBtn" class="btn">Test Interaction</button>
    <p id="status" class="status">Tap the button to verify JavaScript execution.</p>
  </main>
  <script src="app.js"></script>
</body>
</html>
""".trimIndent()

        private fun baseCss() = """
:root {
  --bg: #f4f7fb;
  --card: #ffffff;
  --primary: #0b66ff;
  --text: #0f172a;
  --muted: #64748b;
}
* { box-sizing: border-box; }
body {
  margin: 0;
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
  background: var(--bg);
  color: var(--text);
}
.shell {
  width: 100%;
  max-width: 420px;
  background: var(--card);
  border-radius: 24px;
  padding: 28px;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.08);
}
.badge {
  display: inline-block;
  padding: 6px 12px;
  border-radius: 999px;
  background: #e0edff;
  color: var(--primary);
  font-size: 12px;
  font-weight: 600;
}
h1 { margin: 16px 0 8px; font-size: 28px; }
.lead { color: var(--muted); line-height: 1.5; margin-bottom: 20px; }
.stats { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-bottom: 20px; }
.stat {
  background: var(--bg);
  border-radius: 16px;
  padding: 14px;
  text-align: center;
}
.stat strong { display: block; font-size: 20px; }
.stat span { font-size: 12px; color: var(--muted); }
.btn {
  width: 100%;
  border: none;
  border-radius: 14px;
  padding: 14px 18px;
  background: var(--primary);
  color: #fff;
  font-size: 16px;
  font-weight: 600;
}
.status { margin-top: 14px; font-size: 13px; color: var(--muted); text-align: center; }
""".trimIndent()

        private fun baseJs(appName: String) = """
let count = 0;
const btn = document.getElementById('actionBtn');
const tapEl = document.getElementById('tapCount');
const statusEl = document.getElementById('status');

if (btn) {
  btn.addEventListener('click', () => {
    count += 1;
    tapEl.textContent = String(count);
    statusEl.textContent = '$appName responded in ' + Math.round(performance.now()) + 'ms';
  });
}
""".trimIndent()

        private fun galleryHtml(appName: String) = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>$appName Gallery</title>
  <link rel="stylesheet" href="gallery.css" />
</head>
<body>
  <header class="topbar">
    <h1>$appName</h1>
    <span class="pill">Gallery</span>
  </header>
  <section id="grid" class="grid"></section>
  <div id="modal" class="modal hidden">
    <div class="modal-card">
      <div id="preview" class="preview-box"></div>
      <h2 id="modalTitle"></h2>
      <button id="closeModal">Close</button>
    </div>
  </div>
  <script src="gallery.js"></script>
</body>
</html>
""".trimIndent()

        private fun galleryCss() = """
body { margin: 0; font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; }
.topbar { display: flex; justify-content: space-between; align-items: center; padding: 20px; }
.pill { background: #1e293b; color: #38bdf8; padding: 6px 12px; border-radius: 999px; font-size: 12px; }
.grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 14px; padding: 0 20px 24px; }
.tile { border-radius: 18px; padding: 18px; min-height: 130px; display: flex; align-items: flex-end; font-weight: 600; }
.modal { position: fixed; inset: 0; background: rgba(2,6,23,0.8); display: grid; place-items: center; padding: 24px; }
.hidden { display: none; }
.modal-card { width: 100%; max-width: 340px; background: #1e293b; border-radius: 22px; padding: 20px; text-align: center; }
.preview-box { height: 180px; border-radius: 16px; margin-bottom: 14px; }
button { width: 100%; padding: 12px; border: none; border-radius: 12px; background: #38bdf8; color: #0f172a; font-weight: 700; }
""".trimIndent()

        private fun galleryJs() = """
const cards = [
  { title: 'Ocean Mist', gradient: 'linear-gradient(135deg, #0ea5e9, #2563eb)' },
  { title: 'Mint Horizon', gradient: 'linear-gradient(135deg, #10b981, #059669)' },
  { title: 'Sunset Ember', gradient: 'linear-gradient(135deg, #f59e0b, #dc2626)' },
  { title: 'Violet Dusk', gradient: 'linear-gradient(135deg, #8b5cf6, #ec4899)' }
];
const grid = document.getElementById('grid');
const modal = document.getElementById('modal');
const preview = document.getElementById('preview');
const modalTitle = document.getElementById('modalTitle');
cards.forEach(c => {
  const el = document.createElement('div');
  el.className = 'tile';
  el.style.background = c.gradient;
  el.textContent = c.title;
  el.onclick = () => {
    preview.style.background = c.gradient;
    modalTitle.textContent = c.title;
    modal.classList.remove('hidden');
  };
  grid.appendChild(el);
});
document.getElementById('closeModal').onclick = () => modal.classList.add('hidden');
""".trimIndent()

        private fun landingHtml(appName: String) = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>$appName</title>
  <link rel="stylesheet" href="landing.css" />
</head>
<body>
  <section class="hero">
    <h1>$appName</h1>
    <p>Fast, responsive mobile experience built directly from HTML, CSS, and JS.</p>
    <button id="ctaBtn">Get Started</button>
    <p id="ctaMsg" class="msg"></p>
  </section>
  <section class="features">
    <div class="feature"><h3>Native Shell</h3><p>Packaged with WebView acceleration.</p></div>
    <div class="feature"><h3>Offline Ready</h3><p>All assets bundled inside APK & AAB.</p></div>
  </section>
  <script src="main.js"></script>
</body>
</html>
""".trimIndent()

        private fun landingCss() = """
body { margin: 0; font-family: system-ui, sans-serif; background: #fafbfd; color: #111827; }
.hero { padding: 48px 24px 36px; background: linear-gradient(145deg, #0b66ff, #0640a3); color: #fff; border-radius: 0 0 28px 28px; }
.hero h1 { margin: 0 0 10px; font-size: 32px; }
.hero p { opacity: 0.9; line-height: 1.5; }
.hero button { margin-top: 16px; border: none; border-radius: 999px; padding: 12px 24px; background: #fff; color: #0b66ff; font-weight: 700; }
.msg { margin-top: 10px; font-size: 13px; }
.features { padding: 24px; display: grid; gap: 14px; }
.feature { background: #fff; border-radius: 18px; padding: 18px; box-shadow: 0 6px 20px rgba(15,23,42,0.06); }
.feature h3 { margin: 0 0 6px; }
.feature p { margin: 0; color: #64748b; }
""".trimIndent()

        private fun landingJs() = """
document.getElementById('ctaBtn').addEventListener('click', () => {
  document.getElementById('ctaMsg').textContent = 'Ready to launch!';
});
""".trimIndent()
    }
}

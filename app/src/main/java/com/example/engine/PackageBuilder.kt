package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.example.data.local.ProjectStorageManager
import com.example.data.model.ExportFormat
import com.example.data.model.ProjectEntity
import com.example.data.model.ScreenRotation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackageBuilder(
    private val context: Context,
    private val storageManager: ProjectStorageManager,
    private val keyManager: SigningKeyManager
) {
    data class BuildArtifacts(
        val apkFile: File?,
        val aabFile: File?,
        val assetCount: Int,
        val durationMs: Long,
        val certSha256: String
    )

    suspend fun build(project: ProjectEntity): BuildArtifacts = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val keyMaterial = keyManager.getOrCreateKeyMaterial()
        val format = runCatching { ExportFormat.valueOf(project.exportFormat) }
            .getOrDefault(ExportFormat.APK_AND_AAB)
        val rotation = runCatching { ScreenRotation.valueOf(project.screenRotation) }
            .getOrDefault(ScreenRotation.AUTO_ROTATE)

        val projectDir = storageManager.getProjectDir(project.id)
        val projectFiles = projectDir.walkTopDown().filter { it.isFile }.toList()
        val iconPng = renderAppIconPng(project.iconColorHex, project.customIconPath)

        val validPackageName = ProjectStorageManager.sanitizePackageName(project.packageName)
        val validAppName = project.appName.trim().ifBlank { project.name.trim() }.ifBlank { "WebApp" }
        val validVersionCode = project.versionCode.coerceAtLeast(1)
        val validVersionName = project.versionName.trim().ifBlank { "1.0.0" }

        val resolvedHome = storageManager.resolveHomepage(project.id, project.homepage)
        val startUrl = if (!project.sourceUrl.isNullOrBlank() && !project.offlineSnapshot) {
            project.sourceUrl
        } else {
            val cleanHome = resolvedHome.trimStart('/')
            "file:///android_asset/www/$cleanHome"
        }

        val manifestConfig = AxmlEncoder.ManifestConfig(
            packageName = validPackageName,
            versionCode = validVersionCode,
            versionName = validVersionName,
            appName = validAppName,
            screenOrientation = rotation.manifestValue,
            fullscreen = project.fullscreenMode
        )

        val dexBytes = DexBuilder.buildMainActivityDex(
            packageName = validPackageName,
            startUrl = startUrl,
            enableJavaScript = project.enableJavaScript,
            allowZoom = project.allowZoom
        )

        val configJson = JSONObject().apply {
            put("appName", validAppName)
            put("packageName", validPackageName)
            put("versionName", validVersionName)
            put("versionCode", validVersionCode)
            put("titleBarColor", project.titleBarColorHex)
            put("homepage", resolvedHome)
            put("fullscreenMode", project.fullscreenMode)
            put("hideTitleBar", project.hideTitleBar)
            put("allowLongPress", project.allowLongPress)
            put("showLoadingUi", project.showLoadingUi)
            put("allowZoom", project.allowZoom)
            put("pcMode", project.pcMode)
            put("mediaAutoplay", project.mediaAutoplay)
            put("swipeToRefresh", project.swipeToRefresh)
            put("externalLinksInBrowser", project.externalLinksInBrowser)
            put("enableJavaScript", project.enableJavaScript)
            put("startUrl", startUrl)
        }.toString(2).toByteArray(Charsets.UTF_8)

        val safeFilePrefix = "${ProjectStorageManager.sanitizePackageSegment(validAppName)}_v$validVersionName"
        val buildsDir = storageManager.buildsRoot
        val timestampSuffix = System.currentTimeMillis()

        val apkFile = if (format == ExportFormat.APK_ONLY || format == ExportFormat.APK_AND_AAB) {
            val entries = linkedMapOf<String, ByteArray>()
            entries["AndroidManifest.xml"] = AxmlEncoder.encodeManifest(manifestConfig)
            entries["resources.arsc"] = ResourcesArscEncoder.encode(validPackageName, manifestConfig.appName)
            entries["classes.dex"] = dexBytes
            entries["res/mipmap-xxhdpi-v4/ic_launcher.png"] = iconPng
            entries["assets/web2apk_config.json"] = configJson
            projectFiles.forEach { file ->
                val rel = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                entries["assets/www/$rel"] = file.readBytes()
            }

            val signedJarBytes = buildSignedJarZip(entries, keyMaterial)
            val v2SignedBytes = keyManager.applyApkV2Signature(signedJarBytes, keyMaterial)
            File(buildsDir, "${safeFilePrefix}_$timestampSuffix.apk").apply {
                writeBytes(v2SignedBytes)
            }
        } else null

        val aabFile = if (format == ExportFormat.AAB_ONLY || format == ExportFormat.APK_AND_AAB) {
            val entries = linkedMapOf<String, ByteArray>()
            entries["BundleConfig.pb"] = ProtoWriter.encodeBundleConfig()
            entries["base/manifest/AndroidManifest.xml"] = ProtoWriter.encodeProtoManifest(manifestConfig)
            entries["base/resources.pb"] = ProtoWriter.encodeProtoResourceTable(validPackageName, manifestConfig.appName)
            entries["base/dex/classes.dex"] = dexBytes
            entries["base/res/mipmap-xxhdpi-v4/ic_launcher.png"] = iconPng
            entries["base/assets/web2apk_config.json"] = configJson
            projectFiles.forEach { file ->
                val rel = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                entries["base/assets/www/$rel"] = file.readBytes()
            }

            val signedBundleBytes = buildSignedJarZip(entries, keyMaterial)
            File(buildsDir, "${safeFilePrefix}_$timestampSuffix.aab").apply {
                writeBytes(signedBundleBytes)
            }
        } else null

        val elapsed = maxOf(1L, System.currentTimeMillis() - startMs)
        BuildArtifacts(
            apkFile = apkFile,
            aabFile = aabFile,
            assetCount = projectFiles.size.coerceAtLeast(1),
            durationMs = elapsed,
            certSha256 = keyMaterial.sha256Fingerprint
        )
    }

    private fun buildSignedJarZip(
        payloadEntries: Map<String, ByteArray>,
        keyMaterial: SigningKeyManager.KeyMaterial
    ): ByteArray {
        val sha256 = MessageDigest.getInstance("SHA-256")
        val b64 = Base64.getEncoder()

        val manifestSb = StringBuilder().apply {
            append("Manifest-Version: 1.0\r\n")
            append("Created-By: Web2APK Studio 1.0\r\n\r\n")
        }
        val sfEntriesSb = StringBuilder()

        payloadEntries.forEach { (path, data) ->
            val digest = b64.encodeToString(sha256.digest(data))
            val entryBlock = "Name: $path\r\nSHA-256-Digest: $digest\r\n\r\n"
            manifestSb.append(entryBlock)
            val sectionDigest = b64.encodeToString(sha256.digest(entryBlock.toByteArray(Charsets.UTF_8)))
            sfEntriesSb.append("Name: $path\r\nSHA-256-Digest: $sectionDigest\r\n\r\n")
        }

        val manifestBytes = manifestSb.toString().toByteArray(Charsets.UTF_8)
        val manifestDigest = b64.encodeToString(sha256.digest(manifestBytes))
        val sfHeader = "Signature-Version: 1.0\r\nCreated-By: Web2APK Studio 1.0\r\nSHA-256-Digest-Manifest: $manifestDigest\r\n\r\n"
        val sfBytes = (sfHeader + sfEntriesSb.toString()).toByteArray(Charsets.UTF_8)
        val rsaBytes = keyManager.buildPkcs7SignedData(keyMaterial, sfBytes)

        val out = ByteArrayOutputStream()
        var bytesWritten = 0L
        val countingOut = object : java.io.FilterOutputStream(out) {
            override fun write(b: Int) {
                out.write(b)
                bytesWritten++
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
                bytesWritten += len
            }
        }
        ZipOutputStream(countingOut).use { zos ->
            writeZipEntry(zos, "META-INF/MANIFEST.MF", manifestBytes, stored = false) { bytesWritten }
            writeZipEntry(zos, "META-INF/WEB2APK.SF", sfBytes, stored = false) { bytesWritten }
            writeZipEntry(zos, "META-INF/WEB2APK.RSA", rsaBytes, stored = false) { bytesWritten }
            payloadEntries.forEach { (path, bytes) ->
                val isStored = path == "resources.arsc" || path.endsWith(".png")
                writeZipEntry(zos, path, bytes, stored = isStored, currentOffset = { bytesWritten })
            }
        }
        return out.toByteArray()
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        name: String,
        data: ByteArray,
        stored: Boolean,
        currentOffset: () -> Long
    ) {
        val entry = ZipEntry(name)
        if (stored) {
            entry.method = ZipEntry.STORED
            entry.size = data.size.toLong()
            entry.compressedSize = data.size.toLong()
            entry.crc = CRC32().apply { update(data) }.value
            zos.flush()
            val nameLen = name.toByteArray(Charsets.UTF_8).size
            val headerWithoutExtra = currentOffset() + 30L + nameLen
            val mod = (headerWithoutExtra % 4L).toInt()
            if (mod != 0) {
                // Valid ZIP extra field (2-byte ID + 2-byte size + N-byte payload) totals 4 + payloadLen bytes
                val extraPayloadLen = (4 - ((headerWithoutExtra + 4L) % 4L).toInt()) % 4
                val extra = ByteArray(4 + extraPayloadLen)
                extra[0] = 0x35
                extra[1] = 0xD9.toByte()
                extra[2] = extraPayloadLen.toByte()
                extra[3] = 0x00
                entry.extra = extra
            }
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun renderAppIconPng(colorHex: String, customIconPath: String?): ByteArray {
        if (!customIconPath.isNullOrBlank()) {
            val file = File(customIconPath)
            if (file.exists()) {
                val decoded = BitmapFactory.decodeFile(file.absolutePath)
                if (decoded != null) {
                    val scaled = Bitmap.createScaledBitmap(decoded, 192, 192, true)
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                    return out.toByteArray()
                }
            }
        }
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val baseColor = runCatching { Color.parseColor(colorHex) }.getOrDefault(Color.parseColor("#DC2626"))
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor }
        canvas.drawRoundRect(RectF(16f, 16f, 152f, 168f), 28f, 28f, bgPaint)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#10B981") }
        canvas.drawCircle(148f, 144f, 34f, dotPaint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}

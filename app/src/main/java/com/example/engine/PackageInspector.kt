package com.example.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.model.InspectionEntry
import com.example.data.model.PackageInspectionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.zip.ZipInputStream

class PackageInspector(private val context: Context) {

    suspend fun inspectFile(file: File): PackageInspectionResult = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            return@withContext errorResult(file.name, "Package file not found on disk")
        }
        inspectBytes(file.name, file.readBytes())
    }

    suspend fun inspectUri(uri: Uri): PackageInspectionResult = withContext(Dispatchers.IO) {
        val displayName = queryName(uri) ?: "package.apk"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withContext errorResult(displayName, "Could not open selected package")
        inspectBytes(displayName, bytes)
    }

    private fun inspectBytes(fileName: String, bytes: ByteArray): PackageInspectionResult {
        return runCatching {
            val entries = mutableListOf<InspectionEntry>()
            var hasAndroidManifest = false
            var hasBundleConfig = false
            var hasJarSigMf = false
            var hasJarSigSf = false
            var certBytes: ByteArray? = null
            var configJsonBytes: ByteArray? = null
            var axmlBytes: ByteArray? = null
            var dexCount = 0
            var assetCount = 0
            var resourceCount = 0

            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory) {
                        val content = zis.readBytes()
                        val category = when {
                            name.endsWith(".dex") -> {
                                dexCount++
                                "DEX"
                            }
                            name.startsWith("assets/") || name.startsWith("base/assets/") -> {
                                assetCount++
                                "Asset"
                            }
                            name.startsWith("res/") || name.startsWith("base/res/") ||
                                name == "resources.arsc" || name == "base/resources.pb" -> {
                                resourceCount++
                                "Resource"
                            }
                            name.startsWith("META-INF/") -> "Signature"
                            name.startsWith("lib/") || name.startsWith("base/lib/") -> "Native"
                            else -> "Manifest/Config"
                        }
                        entries.add(
                            InspectionEntry(
                                path = name,
                                compressedSize = entry.compressedSize.coerceAtLeast(0L),
                                uncompressedSize = content.size.toLong(),
                                crc32 = entry.crc.coerceAtLeast(0L),
                                category = category
                            )
                        )
                        when {
                            name == "AndroidManifest.xml" -> {
                                hasAndroidManifest = true
                                axmlBytes = content
                            }
                            name == "BundleConfig.pb" || name == "base/manifest/AndroidManifest.xml" -> {
                                hasBundleConfig = true
                            }
                            name == "assets/web2apk_config.json" || name == "base/assets/web2apk_config.json" -> {
                                configJsonBytes = content
                            }
                            name == "META-INF/MANIFEST.MF" -> hasJarSigMf = true
                            name.startsWith("META-INF/") && name.endsWith(".SF") -> hasJarSigSf = true
                            name.startsWith("META-INF/") && (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC")) -> {
                                certBytes = content
                            }
                        }
                    }
                    entry = zis.nextEntry
                }
            }

            val packageType = when {
                hasBundleConfig || fileName.endsWith(".aab", ignoreCase = true) -> "Android App Bundle (AAB)"
                hasAndroidManifest || fileName.endsWith(".apk", ignoreCase = true) -> "Android APK"
                else -> "ZIP Archive"
            }

            var pkgName: String? = null
            var verName: String? = null
            var verCode: String? = null

            configJsonBytes?.let { raw ->
                runCatching {
                    val json = JSONObject(String(raw, Charsets.UTF_8))
                    pkgName = json.optString("packageName").takeIf { it.isNotBlank() }
                    verName = json.optString("versionName").takeIf { it.isNotBlank() }
                    verCode = json.optInt("versionCode", 0).takeIf { it > 0 }?.toString()
                }
            }

            if (pkgName == null && axmlBytes != null) {
                val strings = extractAxmlStrings(axmlBytes!!)
                pkgName = strings.firstOrNull { it.contains('.') && !it.startsWith("http") && !it.startsWith("android.") && !it.endsWith("MainActivity") }
                verName = strings.firstOrNull { it.matches(Regex("\\d+\\.\\d+.*")) }
            }

            val hasApkV2 = containsAscii(bytes, "APK Sig Block 42")
            val (sha256, subject) = extractCertInfo(certBytes)

            PackageInspectionResult(
                fileName = fileName,
                fileSizeBytes = bytes.size.toLong(),
                packageType = packageType,
                packageName = pkgName,
                versionName = verName,
                versionCode = verCode,
                minSdk = if (hasAndroidManifest || hasBundleConfig) "24" else null,
                targetSdk = if (hasAndroidManifest || hasBundleConfig) "34" else null,
                hasJarSignature = hasJarSigMf && hasJarSigSf && certBytes != null,
                hasApkV2Signature = hasApkV2,
                signerSha256 = sha256,
                signerSubject = subject,
                totalEntries = entries.size,
                dexCount = dexCount,
                assetCount = assetCount,
                resourceCount = resourceCount,
                entries = entries.sortedBy { it.path }
            )
        }.getOrElse { err ->
            errorResult(fileName, err.message ?: "Failed to parse package archive")
        }
    }

    private fun extractCertInfo(pkcs7Bytes: ByteArray?): Pair<String?, String?> {
        if (pkcs7Bytes == null) return null to null
        return runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            val certs = cf.generateCertificates(ByteArrayInputStream(pkcs7Bytes))
            val first = certs.firstOrNull() as? X509Certificate
            if (first != null) {
                SigningKeyManager.formatFingerprint(first.encoded) to first.subjectX500Principal.name
            } else null to null
        }.getOrDefault(null to null)
    }

    private fun extractAxmlStrings(axml: ByteArray): List<String> {
        if (axml.size < 36) return emptyList()
        val buf = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        val type = buf.getShort(0).toInt() and 0xFFFF
        if (type != 0x0003) return emptyList()
        val poolType = buf.getShort(8).toInt() and 0xFFFF
        if (poolType != 0x0001) return emptyList()
        val stringCount = buf.getInt(16)
        val flags = buf.getInt(24)
        val stringsStart = 8 + buf.getInt(28)
        val isUtf8 = (flags and (1 shl 8)) != 0
        val out = mutableListOf<String>()
        for (i in 0 until minOf(stringCount, 128)) {
            val strOff = stringsStart + buf.getInt(36 + i * 4)
            if (strOff < 0 || strOff + 2 >= axml.size) continue
            if (isUtf8) {
                var p = strOff
                if ((axml[p].toInt() and 0x80) != 0) p += 2 else p += 1
                val byteLen = axml[p].toInt() and 0x7F
                p += if ((axml[p].toInt() and 0x80) != 0) 2 else 1
                if (p + byteLen <= axml.size) {
                    out.add(String(axml, p, byteLen, Charsets.UTF_8))
                }
            } else {
                val charLen = buf.getShort(strOff).toInt() and 0xFFFF
                val byteLen = charLen * 2
                val start = strOff + 2
                if (start + byteLen <= axml.size) {
                    out.add(String(axml, start, byteLen, Charsets.UTF_16LE))
                }
            }
        }
        return out
    }

    private fun containsAscii(haystack: ByteArray, needle: String): Boolean {
        val target = needle.toByteArray(Charsets.US_ASCII)
        if (haystack.size < target.size) return false
        outer@ for (i in 0..haystack.size - target.size) {
            for (j in target.indices) {
                if (haystack[i + j] != target[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun queryName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return c.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun errorResult(fileName: String, message: String) = PackageInspectionResult(
        fileName = fileName,
        fileSizeBytes = 0,
        packageType = "Unknown",
        packageName = null,
        versionName = null,
        versionCode = null,
        minSdk = null,
        targetSdk = null,
        hasJarSignature = false,
        hasApkV2Signature = false,
        signerSha256 = null,
        signerSubject = null,
        totalEntries = 0,
        dexCount = 0,
        assetCount = 0,
        resourceCount = 0,
        entries = emptyList(),
        error = message
    )
}

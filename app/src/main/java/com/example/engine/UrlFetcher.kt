package com.example.engine

import com.example.data.model.UrlCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class UrlFetcher {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) trimmed else "https://$trimmed"
    }

    suspend fun checkUrl(rawUrl: String): UrlCheckResult = withContext(Dispatchers.IO) {
        val url = normalizeUrl(rawUrl)
        val start = System.currentTimeMillis()
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val contentType = resp.header("Content-Type")
                val bodySample = resp.body?.string()?.take(16384).orEmpty()
                val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(bodySample)
                    ?.groupValues?.getOrNull(1)
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                UrlCheckResult(
                    url = resp.request.url.toString(),
                    isReachable = resp.isSuccessful,
                    statusCode = resp.code,
                    title = title,
                    contentType = contentType,
                    responseTimeMs = elapsed
                )
            }
        }.getOrElse { err ->
            UrlCheckResult(
                url = url,
                isReachable = false,
                statusCode = 0,
                title = null,
                contentType = null,
                responseTimeMs = System.currentTimeMillis() - start,
                errorMessage = err.message ?: "Connection failed"
            )
        }
    }

    /**
     * Fetches the live webpage HTML (plus base href rewrite for relative assets)
     * into the project directory when Offline Snapshot is enabled.
     */
    suspend fun snapshotToDir(rawUrl: String, projectDir: File): Result<String> = withContext(Dispatchers.IO) {
        val url = normalizeUrl(rawUrl)
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${resp.message}")
                }
                val html = resp.body?.string() ?: error("Empty response body")
                val finalUrl = resp.request.url.toString()
                val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(html)?.groupValues?.getOrNull(1)?.trim()

                val withBase = if (html.contains("<base", ignoreCase = true)) {
                    html
                } else {
                    html.replaceFirst(
                        Regex("<head[^>]*>", RegexOption.IGNORE_CASE),
                        "<head><base href=\"$finalUrl\" />"
                    )
                }
                projectDir.mkdirs()
                File(projectDir, "index.html").writeText(withBase)
                title ?: resp.request.url.host
            }
        }
    }
}

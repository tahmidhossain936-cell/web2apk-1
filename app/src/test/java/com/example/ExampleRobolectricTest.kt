package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProjectStorageManager
import com.example.data.model.ExportFormat
import com.example.data.model.ProjectEntity
import com.example.data.model.ProjectTemplate
import com.example.engine.PackageBuilder
import com.example.engine.PackageInspector
import com.example.engine.SigningKeyManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Web2APK", appName)
    }

    @Test
    fun `build and inspect signed apk and aab for html css js template`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = ProjectStorageManager(context)
        val keyManager = SigningKeyManager(context)
        val builder = PackageBuilder(context, storage, keyManager)
        val inspector = PackageInspector(context)

        val projectId = "test_proj_full"
        storage.populateTemplate(projectId, "DemoWebApp", ProjectTemplate.BASE_TEMPLATE)

        val project = ProjectEntity(
            id = projectId,
            name = "DemoWebApp",
            appName = "DemoWebApp",
            packageName = "com.mycompany.demowebapp",
            versionName = "1.0.0",
            versionCode = 1,
            exportFormat = ExportFormat.APK_AND_AAB.name
        )

        val artifacts = builder.build(project)
        val apkFile = artifacts.apkFile
        val aabFile = artifacts.aabFile
        assertNotNull(apkFile)
        assertNotNull(aabFile)
        assertTrue(apkFile!!.length() > 1000L)
        assertTrue(aabFile!!.length() > 1000L)

        val apkInspection = inspector.inspectFile(apkFile)
        assertEquals("Android APK", apkInspection.packageType)
        assertEquals("com.mycompany.demowebapp", apkInspection.packageName)
        assertEquals("1.0.0", apkInspection.versionName)
        assertTrue(apkInspection.hasJarSignature)
        assertTrue(apkInspection.hasApkV2Signature)
        assertEquals(artifacts.certSha256, apkInspection.signerSha256)
        assertEquals(1, apkInspection.dexCount)
        java.util.zip.ZipFile(apkFile).use { zip ->
            val dexBytes = zip.getInputStream(zip.getEntry("classes.dex")).readBytes()
            val buf = java.nio.ByteBuffer.wrap(dexBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            assertEquals("dex\n035\u0000", String(dexBytes, 0, 8, Charsets.US_ASCII))
            // Verify initCode uses 0x1070 (1-arg invoke-direct) and NOT 0x2070 (2-arg VerifyError)
            var found1070 = false
            var found2070 = false
            for (i in 0 until dexBytes.size - 1 step 2) {
                val u = buf.getShort(i)
                if (u == 0x1070.toShort() && i + 4 < dexBytes.size && buf.getShort(i + 2) == 0.toShort() && buf.getShort(i + 4) == 0.toShort()) {
                    found1070 = true
                }
                if (u == 0x2070.toShort() && i + 4 < dexBytes.size && buf.getShort(i + 2) == 0.toShort() && buf.getShort(i + 4) == 0.toShort()) {
                    found2070 = true
                }
            }
            assertTrue("Expected 1-arg invoke-direct 0x1070 in <init>", found1070)
            assertFalse("Unexpected 2-arg invoke-direct 0x2070 in <init>", found2070)
        }
        assertTrue(apkInspection.entries.any { it.path == "assets/www/index.html" })
        assertTrue(apkInspection.entries.any { it.path == "assets/www/style.css" })
        assertTrue(apkInspection.entries.any { it.path == "assets/www/app.js" })

        val aabInspection = inspector.inspectFile(aabFile)
        assertEquals("Android App Bundle (AAB)", aabInspection.packageType)
        assertEquals("com.mycompany.demowebapp", aabInspection.packageName)
        assertTrue(aabInspection.hasJarSignature)
        assertEquals(artifacts.certSha256, aabInspection.signerSha256)
    }

    @Test
    fun `build html only and html css projects cleanly without extra template files`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = ProjectStorageManager(context)
        val keyManager = SigningKeyManager(context)
        val builder = PackageBuilder(context, storage, keyManager)
        val inspector = PackageInspector(context)

        // 1. HTML only
        val htmlOnlyId = "test_proj_html_only"
        storage.populateTemplate(htmlOnlyId, "SoloHtml", ProjectTemplate.HTML_ONLY)
        val htmlOnlyFiles = storage.listProjectFiles(htmlOnlyId)
        assertEquals(listOf("index.html"), htmlOnlyFiles.map { it.relativePath })

        val htmlOnlyArtifacts = builder.build(
            ProjectEntity(
                id = htmlOnlyId,
                name = "SoloHtml",
                appName = "SoloHtml",
                packageName = "My Invalid Package",
                versionCode = 0,
                exportFormat = ExportFormat.APK_ONLY.name
            )
        )
        val htmlOnlyInspection = inspector.inspectFile(htmlOnlyArtifacts.apkFile!!)
        assertEquals("com.mycompany.myinvalidpackage", htmlOnlyInspection.packageName)
        assertTrue(htmlOnlyInspection.hasApkV2Signature)
        assertTrue(htmlOnlyInspection.entries.any { it.path == "assets/www/index.html" })
        assertFalse(htmlOnlyInspection.entries.any { it.path == "assets/www/style.css" })
        assertFalse(htmlOnlyInspection.entries.any { it.path == "assets/www/app.js" })

        // 2. HTML + CSS
        val htmlCssId = "test_proj_html_css"
        storage.populateTemplate(htmlCssId, "StyledHtml", ProjectTemplate.HTML_CSS)
        val htmlCssFiles = storage.listProjectFiles(htmlCssId)
        assertEquals(setOf("index.html", "style.css"), htmlCssFiles.map { it.relativePath }.toSet())

        val htmlCssArtifacts = builder.build(
            ProjectEntity(
                id = htmlCssId,
                name = "StyledHtml",
                appName = "StyledHtml",
                packageName = "com.example.styled",
                exportFormat = ExportFormat.APK_AND_AAB.name
            )
        )
        val htmlCssInspection = inspector.inspectFile(htmlCssArtifacts.apkFile!!)
        assertTrue(htmlCssInspection.entries.any { it.path == "assets/www/index.html" })
        assertTrue(htmlCssInspection.entries.any { it.path == "assets/www/style.css" })
        assertFalse(htmlCssInspection.entries.any { it.path == "assets/www/app.js" })
    }
}

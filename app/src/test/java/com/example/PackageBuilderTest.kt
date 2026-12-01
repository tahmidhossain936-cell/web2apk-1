package com.example

import com.example.engine.AxmlEncoder
import com.example.engine.DexBuilder
import com.example.engine.ProtoWriter
import com.example.engine.ResourcesArscEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Adler32

class PackageBuilderTest {

    @Test
    fun axmlManifest_hasValidBinaryHeaderAndPackage() {
        val bytes = AxmlEncoder.encodeManifest(
            AxmlEncoder.ManifestConfig(
                packageName = "com.mycompany.demoapp",
                versionCode = 3,
                versionName = "1.2.0",
                appName = "DemoApp",
                screenOrientation = -1,
                fullscreen = false
            )
        )
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x0003, buf.getShort(0).toInt() and 0xFFFF) // RES_XML_TYPE
        assertEquals(bytes.size, buf.getInt(4))
        assertEquals(0x0001, buf.getShort(8).toInt() and 0xFFFF) // RES_STRING_POOL_TYPE
    }

    @Test
    fun resourcesArsc_hasValidTableHeader() {
        val bytes = ResourcesArscEncoder.encode("com.mycompany.demoapp", "DemoApp")
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x0002, buf.getShort(0).toInt() and 0xFFFF) // RES_TABLE_TYPE
        assertEquals(bytes.size, buf.getInt(4))
        assertEquals(1, buf.getInt(8)) // packageCount
    }

    @Test
    fun dexBuilder_producesValidMagicChecksumAndSignature() {
        val dex = DexBuilder.buildMainActivityDex(
            packageName = "com.mycompany.demoapp",
            startUrl = "file:///android_asset/www/index.html",
            enableJavaScript = true,
            allowZoom = true
        )
        assertArrayEquals("dex\n035\u0000".toByteArray(Charsets.US_ASCII), dex.copyOfRange(0, 8))
        val buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(dex.size, buf.getInt(32)) // file_size

        val expectedSha1 = MessageDigest.getInstance("SHA-1").digest(dex.copyOfRange(32, dex.size))
        assertArrayEquals(expectedSha1, dex.copyOfRange(12, 32))

        val expectedAdler = Adler32().apply { update(dex, 12, dex.size - 12) }.value.toInt()
        assertEquals(expectedAdler, buf.getInt(8))
    }

    @Test
    fun protoWriter_generatesNonEmptyBundleDescriptors() {
        val bundleCfg = ProtoWriter.encodeBundleConfig()
        val protoManifest = ProtoWriter.encodeProtoManifest(
            AxmlEncoder.ManifestConfig("com.mycompany.demoapp", 1, "1.0.0", "DemoApp", -1, false)
        )
        val protoRes = ProtoWriter.encodeProtoResourceTable("com.mycompany.demoapp", "DemoApp")
        assertTrue(bundleCfg.isNotEmpty())
        assertTrue(protoManifest.isNotEmpty())
        assertTrue(protoRes.isNotEmpty())
    }
}

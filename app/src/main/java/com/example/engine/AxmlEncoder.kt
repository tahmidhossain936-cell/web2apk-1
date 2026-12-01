package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes an Android Binary XML (AXML) AndroidManifest.xml chunk tree.
 */
object AxmlEncoder {

    private const val RES_XML_TYPE = 0x0003
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_BOOLEAN = 0x12

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    data class ManifestConfig(
        val packageName: String,
        val versionCode: Int,
        val versionName: String,
        val appName: String,
        val screenOrientation: Int,
        val fullscreen: Boolean
    )

    private data class Attr(
        val namespace: String?,
        val name: String,
        val resourceId: Int?,
        val type: Int,
        val data: Int,
        val stringValue: String? = null
    )

    fun encodeManifest(config: ManifestConfig): ByteArray {
        val strings = mutableListOf<String>()
        val resIds = mutableListOf<Int>()

        fun intern(s: String): Int {
            val idx = strings.indexOf(s)
            return if (idx >= 0) idx else {
                strings.add(s)
                strings.size - 1
            }
        }

        // Reserve resource-mapped attribute names first so indices 0..N-1 match RES_XML_RESOURCE_MAP_TYPE
        val attrIdMap = linkedMapOf(
            "versionCode" to 0x0101021b,
            "versionName" to 0x0101021c,
            "minSdkVersion" to 0x0101020c,
            "targetSdkVersion" to 0x01010270,
            "name" to 0x01010003,
            "label" to 0x01010001,
            "icon" to 0x01010002,
            "exported" to 0x01010010,
            "screenOrientation" to 0x0101001e,
            "theme" to 0x01010000,
            "usesCleartextTraffic" to 0x010104ec
        )
        attrIdMap.forEach { (attrName, resId) ->
            intern(attrName)
            resIds.add(resId)
        }

        val nsPrefixIdx = intern("android")
        val nsUriIdx = intern(ANDROID_NS)

        val xmlBody = ByteArrayOutputStream()

        fun writeStartNs() {
            val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(RES_XML_START_NAMESPACE_TYPE.toShort())
            b.putShort(16)
            b.putInt(24)
            b.putInt(1) // lineNumber
            b.putInt(-1) // comment
            b.putInt(nsPrefixIdx)
            b.putInt(nsUriIdx)
            xmlBody.write(b.array())
        }

        fun writeEndNs() {
            val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(RES_XML_END_NAMESPACE_TYPE.toShort())
            b.putShort(16)
            b.putInt(24)
            b.putInt(1)
            b.putInt(-1)
            b.putInt(nsPrefixIdx)
            b.putInt(nsUriIdx)
            xmlBody.write(b.array())
        }

        fun writeStartElement(tag: String, attrs: List<Attr>, line: Int) {
            val tagIdx = intern(tag)
            val sortedAttrs = attrs.sortedWith(
                compareBy<Attr> { it.resourceId ?: Int.MAX_VALUE }.thenBy { it.name }
            )
            val attrBytes = ByteArrayOutputStream()
            sortedAttrs.forEach { attr ->
                val nsIdx = if (attr.namespace != null) intern(attr.namespace) else -1
                val nameIdx = intern(attr.name)
                val rawValueIdx = if (attr.type == TYPE_STRING && attr.stringValue != null) {
                    intern(attr.stringValue)
                } else -1
                val dataValue = if (attr.type == TYPE_STRING && attr.stringValue != null) {
                    rawValueIdx
                } else attr.data

                val ab = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                ab.putInt(nsIdx)
                ab.putInt(nameIdx)
                ab.putInt(rawValueIdx)
                ab.putShort(8) // Res_value.size
                ab.put(0)      // res0
                ab.put(attr.type.toByte())
                ab.putInt(dataValue)
                attrBytes.write(ab.array())
            }
            val chunkSize = 36 + attrs.size * 20
            val b = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(RES_XML_START_ELEMENT_TYPE.toShort())
            b.putShort(16)
            b.putInt(chunkSize)
            b.putInt(line)
            b.putInt(-1)
            b.putInt(-1) // ns
            b.putInt(tagIdx)
            b.putShort(0x14) // attributeStart
            b.putShort(0x14) // attributeSize
            b.putShort(attrs.size.toShort())
            b.putShort(0) // idIndex
            b.putShort(0) // classIndex
            b.putShort(0) // styleIndex
            xmlBody.write(b.array())
            xmlBody.write(attrBytes.toByteArray())
        }

        fun writeEndElement(tag: String, line: Int) {
            val tagIdx = intern(tag)
            val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(RES_XML_END_ELEMENT_TYPE.toShort())
            b.putShort(16)
            b.putInt(24)
            b.putInt(line)
            b.putInt(-1)
            b.putInt(-1)
            b.putInt(tagIdx)
            xmlBody.write(b.array())
        }

        writeStartNs()
        writeStartElement(
            "manifest",
            listOf(
                Attr(ANDROID_NS, "versionCode", 0x0101021b, TYPE_INT_DEC, config.versionCode),
                Attr(ANDROID_NS, "versionName", 0x0101021c, TYPE_STRING, 0, config.versionName),
                Attr(null, "package", null, TYPE_STRING, 0, config.packageName)
            ),
            line = 2
        )

        writeStartElement(
            "uses-sdk",
            listOf(
                Attr(ANDROID_NS, "minSdkVersion", 0x0101020c, TYPE_INT_DEC, 24),
                Attr(ANDROID_NS, "targetSdkVersion", 0x01010270, TYPE_INT_DEC, 34)
            ),
            line = 4
        )
        writeEndElement("uses-sdk", 4)

        writeStartElement(
            "uses-permission",
            listOf(
                Attr(ANDROID_NS, "name", 0x01010003, TYPE_STRING, 0, "android.permission.INTERNET")
            ),
            line = 5
        )
        writeEndElement("uses-permission", 5)

        val themeResId = if (config.fullscreen) 0x01030007 else 0x01030006 // Theme.NoTitleBar.Fullscreen / NoTitleBar
        writeStartElement(
            "application",
            listOf(
                Attr(ANDROID_NS, "label", 0x01010001, TYPE_REFERENCE, 0x7f010000),
                Attr(ANDROID_NS, "icon", 0x01010002, TYPE_REFERENCE, 0x7f020000),
                Attr(ANDROID_NS, "theme", 0x01010000, TYPE_REFERENCE, themeResId),
                Attr(ANDROID_NS, "usesCleartextTraffic", 0x010104ec, TYPE_INT_BOOLEAN, -1)
            ),
            line = 7
        )

        val actAttrs = mutableListOf(
            Attr(ANDROID_NS, "name", 0x01010003, TYPE_STRING, 0, "${config.packageName}.MainActivity"),
            Attr(ANDROID_NS, "exported", 0x01010010, TYPE_INT_BOOLEAN, -1),
            Attr(ANDROID_NS, "label", 0x01010001, TYPE_STRING, 0, config.appName)
        )
        if (config.screenOrientation != -1) {
            actAttrs.add(
                Attr(ANDROID_NS, "screenOrientation", 0x0101001e, TYPE_INT_DEC, config.screenOrientation)
            )
        }
        writeStartElement("activity", actAttrs, line = 9)

        writeStartElement("intent-filter", emptyList(), line = 10)
        writeStartElement(
            "action",
            listOf(Attr(ANDROID_NS, "name", 0x01010003, TYPE_STRING, 0, "android.intent.action.MAIN")),
            line = 11
        )
        writeEndElement("action", 11)
        writeStartElement(
            "category",
            listOf(Attr(ANDROID_NS, "name", 0x01010003, TYPE_STRING, 0, "android.intent.category.LAUNCHER")),
            line = 12
        )
        writeEndElement("category", 12)
        writeEndElement("intent-filter", 13)

        writeEndElement("activity", 14)
        writeEndElement("application", 15)
        writeEndElement("manifest", 16)
        writeEndNs()

        val stringPool = encodeStringPoolUtf16(strings)
        val resMap = encodeResourceMap(resIds)
        val bodyBytes = xmlBody.toByteArray()

        val totalSize = 8 + stringPool.size + resMap.size + bodyBytes.size
        return ByteArrayOutputStream().apply {
            val hdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putShort(RES_XML_TYPE.toShort())
            hdr.putShort(8)
            hdr.putInt(totalSize)
            write(hdr.array())
            write(stringPool)
            write(resMap)
            write(bodyBytes)
        }.toByteArray()
    }

    private fun encodeResourceMap(resIds: List<Int>): ByteArray {
        val size = 8 + resIds.size * 4
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(RES_XML_RESOURCE_MAP_TYPE.toShort())
        b.putShort(8)
        b.putInt(size)
        resIds.forEach { b.putInt(it) }
        return b.array()
    }

    fun encodeStringPoolUtf16(strings: List<String>): ByteArray {
        val offsets = IntArray(strings.size)
        val strData = ByteArrayOutputStream()
        strings.forEachIndexed { idx, s ->
            offsets[idx] = strData.size()
            val len = s.length
            strData.write(len and 0xFF)
            strData.write((len ushr 8) and 0xFF)
            s.forEach { ch ->
                val c = ch.code
                strData.write(c and 0xFF)
                strData.write((c ushr 8) and 0xFF)
            }
            strData.write(0)
            strData.write(0)
        }
        while (strData.size() % 4 != 0) strData.write(0)

        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val totalSize = stringsStart + strData.size()

        return ByteArrayOutputStream().apply {
            val h = ByteBuffer.allocate(headerSize).order(ByteOrder.LITTLE_ENDIAN)
            h.putShort(RES_STRING_POOL_TYPE.toShort())
            h.putShort(headerSize.toShort())
            h.putInt(totalSize)
            h.putInt(strings.size) // stringCount
            h.putInt(0)            // styleCount
            h.putInt(0)            // flags (UTF-16)
            h.putInt(stringsStart)
            h.putInt(0)            // stylesStart
            write(h.array())
            val ob = ByteBuffer.allocate(offsets.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            offsets.forEach { ob.putInt(it) }
            write(ob.array())
            write(strData.toByteArray())
        }.toByteArray()
    }
}

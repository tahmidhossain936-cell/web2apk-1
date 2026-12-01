package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes a valid Android binary resources.arsc table with:
 * - 0x7f010000: string/app_name
 * - 0x7f020000: mipmap/ic_launcher -> res/mipmap-xxhdpi-v4/ic_launcher.png
 */
object ResourcesArscEncoder {

    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val RES_TABLE_TYPE_SPEC_TYPE = 0x0202
    private const val RES_TABLE_TYPE_TYPE = 0x0201

    private const val UTF8_FLAG = 1 shl 8

    fun encode(packageName: String, appName: String): ByteArray {
        val iconPath = "res/mipmap-xxhdpi-v4/ic_launcher.png"
        val globalPool = encodeStringPoolUtf8(listOf(appName, iconPath))

        val typePool = encodeStringPoolUtf8(listOf("string", "mipmap"))
        val keyPool = encodeStringPoolUtf8(listOf("app_name", "ic_launcher"))

        val type1Spec = encodeTypeSpec(typeId = 1, entryCount = 1)
        val type1Data = encodeType(typeId = 1, keyIdx = 0, strPoolIdx = 0)

        val type2Spec = encodeTypeSpec(typeId = 2, entryCount = 1)
        val type2Data = encodeType(typeId = 2, keyIdx = 1, strPoolIdx = 1)

        val pkgHeaderSize = 288
        val typeStringsOffset = pkgHeaderSize
        val keyStringsOffset = typeStringsOffset + typePool.size
        val pkgBody = ByteArrayOutputStream().apply {
            write(typePool)
            write(keyPool)
            write(type1Spec)
            write(type1Data)
            write(type2Spec)
            write(type2Data)
        }.toByteArray()
        val pkgTotalSize = pkgHeaderSize + pkgBody.size

        val pkgHeader = ByteBuffer.allocate(pkgHeaderSize).order(ByteOrder.LITTLE_ENDIAN)
        pkgHeader.putShort(RES_TABLE_PACKAGE_TYPE.toShort())
        pkgHeader.putShort(pkgHeaderSize.toShort())
        pkgHeader.putInt(pkgTotalSize)
        pkgHeader.putInt(0x7f) // package id
        val nameBytes = ByteArray(256)
        val truncated = packageName.take(127)
        truncated.forEachIndexed { idx, ch ->
            nameBytes[idx * 2] = (ch.code and 0xFF).toByte()
            nameBytes[idx * 2 + 1] = ((ch.code ushr 8) and 0xFF).toByte()
        }
        pkgHeader.put(nameBytes)
        pkgHeader.putInt(typeStringsOffset)
        pkgHeader.putInt(2) // lastPublicType
        pkgHeader.putInt(keyStringsOffset)
        pkgHeader.putInt(2) // lastPublicKey
        pkgHeader.putInt(0) // typeIdOffset

        val totalTableSize = 12 + globalPool.size + pkgTotalSize
        return ByteArrayOutputStream().apply {
            val tableHeader = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            tableHeader.putShort(RES_TABLE_TYPE.toShort())
            tableHeader.putShort(12)
            tableHeader.putInt(totalTableSize)
            tableHeader.putInt(1) // packageCount
            write(tableHeader.array())
            write(globalPool)
            write(pkgHeader.array())
            write(pkgBody)
        }.toByteArray()
    }

    private fun encodeTypeSpec(typeId: Int, entryCount: Int): ByteArray {
        val headerSize = 16
        val totalSize = headerSize + entryCount * 4
        val b = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(RES_TABLE_TYPE_SPEC_TYPE.toShort())
        b.putShort(headerSize.toShort())
        b.putInt(totalSize)
        b.put(typeId.toByte())
        b.put(0)
        b.putShort(0)
        b.putInt(entryCount)
        for (i in 0 until entryCount) b.putInt(0)
        return b.array()
    }

    private fun encodeType(typeId: Int, keyIdx: Int, strPoolIdx: Int): ByteArray {
        val headerSize = 84 // ResTable_type header with ResTable_config(64 bytes)
        val entryOffsetsSize = 4
        val entrySize = 16 // ResTable_entry(8) + Res_value(8)
        val entriesStart = headerSize + entryOffsetsSize
        val totalSize = entriesStart + entrySize

        val b = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(RES_TABLE_TYPE_TYPE.toShort())
        b.putShort(headerSize.toShort())
        b.putInt(totalSize)
        b.put(typeId.toByte())
        b.put(0)
        b.putShort(0)
        b.putInt(1) // entryCount
        b.putInt(entriesStart)
        // ResTable_config (64 bytes, starting with size = 64)
        b.putInt(64)
        for (i in 0 until 60) b.put(0)
        // entry offset[0] = 0
        b.putInt(0)
        // ResTable_entry
        b.putShort(8) // size
        b.putShort(0) // flags
        b.putInt(keyIdx)
        // Res_value
        b.putShort(8)
        b.put(0)
        b.put(0x03) // TYPE_STRING
        b.putInt(strPoolIdx)
        return b.array()
    }

    private fun encodeStringPoolUtf8(strings: List<String>): ByteArray {
        val offsets = IntArray(strings.size)
        val data = ByteArrayOutputStream()
        strings.forEachIndexed { idx, s ->
            offsets[idx] = data.size()
            val utf8 = s.toByteArray(Charsets.UTF_8)
            writeVarLen(data, s.length)
            writeVarLen(data, utf8.size)
            data.write(utf8)
            data.write(0)
        }
        while (data.size() % 4 != 0) data.write(0)

        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val totalSize = stringsStart + data.size()

        return ByteArrayOutputStream().apply {
            val h = ByteBuffer.allocate(headerSize).order(ByteOrder.LITTLE_ENDIAN)
            h.putShort(RES_STRING_POOL_TYPE.toShort())
            h.putShort(headerSize.toShort())
            h.putInt(totalSize)
            h.putInt(strings.size)
            h.putInt(0)
            h.putInt(UTF8_FLAG)
            h.putInt(stringsStart)
            h.putInt(0)
            write(h.array())
            val ob = ByteBuffer.allocate(offsets.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            offsets.forEach { ob.putInt(it) }
            write(ob.array())
            write(data.toByteArray())
        }.toByteArray()
    }

    private fun writeVarLen(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len ushr 8) or 0x80) and 0xFF)
        }
        out.write(len and 0xFF)
    }
}

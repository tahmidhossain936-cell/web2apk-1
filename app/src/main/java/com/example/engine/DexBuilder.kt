package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Adler32

/**
 * Pure-Kotlin DEX (Dalvik Executable 035) builder generating a valid classes.dex
 * containing <package>.MainActivity extending android.app.Activity with an embedded
 * WebView configured according to the user's build options.
 */
object DexBuilder {

    fun buildMainActivityDex(
        packageName: String,
        startUrl: String,
        enableJavaScript: Boolean,
        allowZoom: Boolean
    ): ByteArray {
        val mainDescriptor = "L${packageName.replace('.', '/')}/MainActivity;"

        val typesNeeded = listOf(
            mainDescriptor,
            "Landroid/app/Activity;",
            "Landroid/content/Context;",
            "Landroid/os/Bundle;",
            "Landroid/view/View;",
            "Landroid/webkit/WebChromeClient;",
            "Landroid/webkit/WebSettings;",
            "Landroid/webkit/WebView;",
            "Landroid/webkit/WebViewClient;",
            "Ljava/lang/String;",
            "V",
            "Z"
        )

        data class ProtoSpec(val ret: String, val params: List<String>)
        val protosNeeded = listOf(
            ProtoSpec("V", emptyList()),
            ProtoSpec("V", listOf("Landroid/os/Bundle;")),
            ProtoSpec("V", listOf("Landroid/content/Context;")),
            ProtoSpec("Landroid/webkit/WebSettings;", emptyList()),
            ProtoSpec("V", listOf("Z")),
            ProtoSpec("V", listOf("Landroid/webkit/WebViewClient;")),
            ProtoSpec("V", listOf("Landroid/webkit/WebChromeClient;")),
            ProtoSpec("V", listOf("Ljava/lang/String;")),
            ProtoSpec("V", listOf("Landroid/view/View;"))
        )

        data class MethodSpec(val cls: String, val name: String, val proto: ProtoSpec)
        val methodsNeeded = listOf(
            MethodSpec("Landroid/app/Activity;", "<init>", ProtoSpec("V", emptyList())),
            MethodSpec("Landroid/app/Activity;", "onCreate", ProtoSpec("V", listOf("Landroid/os/Bundle;"))),
            MethodSpec("Landroid/app/Activity;", "setContentView", ProtoSpec("V", listOf("Landroid/view/View;"))),
            MethodSpec("Landroid/webkit/WebView;", "<init>", ProtoSpec("V", listOf("Landroid/content/Context;"))),
            MethodSpec("Landroid/webkit/WebView;", "getSettings", ProtoSpec("Landroid/webkit/WebSettings;", emptyList())),
            MethodSpec("Landroid/webkit/WebView;", "setWebViewClient", ProtoSpec("V", listOf("Landroid/webkit/WebViewClient;"))),
            MethodSpec("Landroid/webkit/WebView;", "setWebChromeClient", ProtoSpec("V", listOf("Landroid/webkit/WebChromeClient;"))),
            MethodSpec("Landroid/webkit/WebView;", "loadUrl", ProtoSpec("V", listOf("Ljava/lang/String;"))),
            MethodSpec("Landroid/webkit/WebSettings;", "setJavaScriptEnabled", ProtoSpec("V", listOf("Z"))),
            MethodSpec("Landroid/webkit/WebSettings;", "setDomStorageEnabled", ProtoSpec("V", listOf("Z"))),
            MethodSpec("Landroid/webkit/WebSettings;", "setAllowFileAccess", ProtoSpec("V", listOf("Z"))),
            MethodSpec("Landroid/webkit/WebSettings;", "setAllowFileAccessFromFileURLs", ProtoSpec("V", listOf("Z"))),
            MethodSpec("Landroid/webkit/WebSettings;", "setBuiltInZoomControls", ProtoSpec("V", listOf("Z"))),
            MethodSpec("Landroid/webkit/WebChromeClient;", "<init>", ProtoSpec("V", emptyList())),
            MethodSpec("Landroid/webkit/WebViewClient;", "<init>", ProtoSpec("V", emptyList())),
            MethodSpec(mainDescriptor, "<init>", ProtoSpec("V", emptyList())),
            MethodSpec(mainDescriptor, "onCreate", ProtoSpec("V", listOf("Landroid/os/Bundle;")))
        )

        // Collect all strings and sort by UTF-8 bytes lexicographically (DEX spec requirement)
        val allStrings = sortedSetOf(Comparator<String> { a, b ->
            compareUnsignedBytes(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
        })
        allStrings.addAll(typesNeeded)
        allStrings.addAll(methodsNeeded.map { it.name })
        allStrings.add(startUrl)
        allStrings.add("MainActivity.java")
        protosNeeded.forEach { p ->
            allStrings.add(buildShorty(p.ret, p.params))
        }

        val stringList = allStrings.toList()
        val stringIdx = stringList.withIndex().associate { it.value to it.index }

        val typeList = typesNeeded.sortedBy { stringIdx.getValue(it) }
        val typeIdx = typeList.withIndex().associate { it.value to it.index }

        val protoList = protosNeeded.sortedWith { a, b ->
            val rCmp = typeIdx.getValue(a.ret).compareTo(typeIdx.getValue(b.ret))
            if (rCmp != 0) rCmp else compareLists(
                a.params.map { typeIdx.getValue(it) },
                b.params.map { typeIdx.getValue(it) }
            )
        }
        val protoIdx = protoList.withIndex().associate { it.value to it.index }

        val methodList = methodsNeeded.sortedWith { a, b ->
            val cCmp = typeIdx.getValue(a.cls).compareTo(typeIdx.getValue(b.cls))
            if (cCmp != 0) cCmp else {
                val nCmp = stringIdx.getValue(a.name).compareTo(stringIdx.getValue(b.name))
                if (nCmp != 0) nCmp else protoIdx.getValue(a.proto).compareTo(protoIdx.getValue(b.proto))
            }
        }
        val methodIdx = methodList.withIndex().associate { it.value to it.index }

        // Layout fixed-size ID tables starting at 0x70 (112 bytes)
        val headerSize = 112
        val stringIdsOff = headerSize
        val typeIdsOff = stringIdsOff + stringList.size * 4
        val protoIdsOff = typeIdsOff + typeList.size * 4
        val methodIdsOff = protoIdsOff + protoList.size * 12
        val classDefsOff = methodIdsOff + methodList.size * 8
        val dataStartOff = classDefsOff + 32 // 1 class_def

        val dataStream = ByteArrayOutputStream()
        fun currentDataOff(): Int = dataStartOff + dataStream.size()
        fun align4() {
            while (currentDataOff() % 4 != 0) dataStream.write(0)
        }

        // 1. Type lists for protos with parameters
        val protoParamOffsets = mutableMapOf<ProtoSpec, Int>()
        protoList.filter { it.params.isNotEmpty() }.forEach { proto ->
            align4()
            protoParamOffsets[proto] = currentDataOff()
            dataStream.write(intLe(proto.params.size))
            proto.params.forEach { p -> dataStream.write(shortLe(typeIdx.getValue(p))) }
        }

        // 2. String data items
        val stringDataOffsets = IntArray(stringList.size)
        stringList.forEachIndexed { idx, str ->
            stringDataOffsets[idx] = currentDataOff()
            writeUleb128(dataStream, str.length)
            dataStream.write(str.toByteArray(Charsets.UTF_8))
            dataStream.write(0)
        }

        // 3. Code items (4-byte aligned)
        align4()
        val initCodeOff = currentDataOff()
        val initInsns = shortArrayOf(
            0x1070.toShort(), // invoke-direct {p0} (A=1 arg)
            methodIdx.getValue(MethodSpec("Landroid/app/Activity;", "<init>", ProtoSpec("V", emptyList()))).toShort(),
            0x0000,           // arg = p0 (reg 0)
            0x000e            // return-void
        )
        writeCodeItem(dataStream, registersSize = 1, insSize = 1, outsSize = 1, insns = initInsns)

        align4()
        val onCreateCodeOff = currentDataOff()
        val jsConst: Short = (0x0212 or ((if (enableJavaScript) 1 else 0) shl 12)).toShort()
        val zoomConst: Short = (0x0212 or ((if (allowZoom) 1 else 0) shl 12)).toShort()
        // Registers: v0=WebView, v1=WebSettings, v2=tmp, v3=p0(this), v4=p1(Bundle)
        val onCreateInsns = shortArrayOf(
            // invoke-super {v3, v4}, Activity.onCreate(Bundle)
            0x206f.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/app/Activity;", "onCreate", ProtoSpec("V", listOf("Landroid/os/Bundle;")))).toShort(),
            0x0043.toShort(),
            // new-instance v0, WebView
            0x0022.toShort(),
            typeIdx.getValue("Landroid/webkit/WebView;").toShort(),
            // invoke-direct {v0, v3}, WebView.<init>(Context)
            0x2070.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebView;", "<init>", ProtoSpec("V", listOf("Landroid/content/Context;")))).toShort(),
            0x0030.toShort(),
            // invoke-virtual {v0}, WebView.getSettings()
            0x106e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebView;", "getSettings", ProtoSpec("Landroid/webkit/WebSettings;", emptyList()))).toShort(),
            0x0000.toShort(),
            // move-result-object v1
            0x010c.toShort(),
            // const/4 v2, jsEnabled
            jsConst,
            // invoke-virtual {v1, v2}, WebSettings.setJavaScriptEnabled(Z)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebSettings;", "setJavaScriptEnabled", ProtoSpec("V", listOf("Z")))).toShort(),
            0x0021.toShort(),
            // const/4 v2, 1
            0x1212.toShort(),
            // invoke-virtual {v1, v2}, WebSettings.setDomStorageEnabled(Z)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebSettings;", "setDomStorageEnabled", ProtoSpec("V", listOf("Z")))).toShort(),
            0x0021.toShort(),
            // const/4 v2, 1
            0x1212.toShort(),
            // invoke-virtual {v1, v2}, WebSettings.setAllowFileAccess(Z)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebSettings;", "setAllowFileAccess", ProtoSpec("V", listOf("Z")))).toShort(),
            0x0021.toShort(),
            // const/4 v2, 1
            0x1212.toShort(),
            // invoke-virtual {v1, v2}, WebSettings.setAllowFileAccessFromFileURLs(Z)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebSettings;", "setAllowFileAccessFromFileURLs", ProtoSpec("V", listOf("Z")))).toShort(),
            0x0021.toShort(),
            // const/4 v2, allowZoom
            zoomConst,
            // invoke-virtual {v1, v2}, WebSettings.setBuiltInZoomControls(Z)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebSettings;", "setBuiltInZoomControls", ProtoSpec("V", listOf("Z")))).toShort(),
            0x0021.toShort(),
            // new-instance v2, WebViewClient
            0x0222.toShort(),
            typeIdx.getValue("Landroid/webkit/WebViewClient;").toShort(),
            // invoke-direct {v2}, WebViewClient.<init>()
            0x1070.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebViewClient;", "<init>", ProtoSpec("V", emptyList()))).toShort(),
            0x0002.toShort(),
            // invoke-virtual {v0, v2}, WebView.setWebViewClient(WebViewClient)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebView;", "setWebViewClient", ProtoSpec("V", listOf("Landroid/webkit/WebViewClient;")))).toShort(),
            0x0020.toShort(),
            // new-instance v2, WebChromeClient
            0x0222.toShort(),
            typeIdx.getValue("Landroid/webkit/WebChromeClient;").toShort(),
            // invoke-direct {v2}, WebChromeClient.<init>()
            0x1070.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebChromeClient;", "<init>", ProtoSpec("V", emptyList()))).toShort(),
            0x0002.toShort(),
            // invoke-virtual {v0, v2}, WebView.setWebChromeClient(WebChromeClient)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebView;", "setWebChromeClient", ProtoSpec("V", listOf("Landroid/webkit/WebChromeClient;")))).toShort(),
            0x0020.toShort(),
            // const-string v2, startUrl
            0x021a.toShort(),
            stringIdx.getValue(startUrl).toShort(),
            // invoke-virtual {v0, v2}, WebView.loadUrl(String)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/webkit/WebView;", "loadUrl", ProtoSpec("V", listOf("Ljava/lang/String;")))).toShort(),
            0x0020.toShort(),
            // invoke-virtual {v3, v0}, Activity.setContentView(View)
            0x206e.toShort(),
            methodIdx.getValue(MethodSpec("Landroid/app/Activity;", "setContentView", ProtoSpec("V", listOf("Landroid/view/View;")))).toShort(),
            0x0003.toShort(),
            // return-void
            0x000e.toShort()
        )
        writeCodeItem(dataStream, registersSize = 5, insSize = 2, outsSize = 2, insns = onCreateInsns)

        // 4. class_data_item
        val classDataOff = currentDataOff()
        writeUleb128(dataStream, 0) // static_fields_size
        writeUleb128(dataStream, 0) // instance_fields_size
        writeUleb128(dataStream, 1) // direct_methods_size
        writeUleb128(dataStream, 1) // virtual_methods_size
        // direct method: <init>
        val mainInitIdx = methodIdx.getValue(MethodSpec(mainDescriptor, "<init>", ProtoSpec("V", emptyList())))
        writeUleb128(dataStream, mainInitIdx)
        writeUleb128(dataStream, 0x10001) // ACC_PUBLIC | ACC_CONSTRUCTOR
        writeUleb128(dataStream, initCodeOff)
        // virtual method: onCreate
        val mainOnCreateIdx = methodIdx.getValue(MethodSpec(mainDescriptor, "onCreate", ProtoSpec("V", listOf("Landroid/os/Bundle;"))))
        writeUleb128(dataStream, mainOnCreateIdx)
        writeUleb128(dataStream, 0x0001) // ACC_PUBLIC
        writeUleb128(dataStream, onCreateCodeOff)

        // 5. map_list (4-byte aligned)
        align4()
        val mapOff = currentDataOff()
        val mapItems = listOf(
            Triple(0x0000, 1, 0),                                   // TYPE_HEADER_ITEM
            Triple(0x0001, stringList.size, stringIdsOff),           // TYPE_STRING_ID_ITEM
            Triple(0x0002, typeList.size, typeIdsOff),               // TYPE_TYPE_ID_ITEM
            Triple(0x0003, protoList.size, protoIdsOff),             // TYPE_PROTO_ID_ITEM
            Triple(0x0005, methodList.size, methodIdsOff),           // TYPE_METHOD_ID_ITEM
            Triple(0x0006, 1, classDefsOff),                         // TYPE_CLASS_DEF_ITEM
            Triple(0x1001, protoParamOffsets.size, protoParamOffsets.values.min()), // TYPE_TYPE_LIST
            Triple(0x2002, stringList.size, stringDataOffsets[0]),   // TYPE_STRING_DATA_ITEM
            Triple(0x2001, 2, initCodeOff),                          // TYPE_CODE_ITEM
            Triple(0x2000, 1, classDataOff),                         // TYPE_CLASS_DATA_ITEM
            Triple(0x1000, 1, mapOff)                                // TYPE_MAP_LIST
        ).sortedBy { it.third }
        dataStream.write(intLe(mapItems.size))
        mapItems.forEach { (type, count, offset) ->
            dataStream.write(shortLe(type))
            dataStream.write(shortLe(0))
            dataStream.write(intLe(count))
            dataStream.write(intLe(offset))
        }

        val dataBytes = dataStream.toByteArray()
        val totalFileSize = dataStartOff + dataBytes.size

        val fullDex = ByteBuffer.allocate(totalFileSize).order(ByteOrder.LITTLE_ENDIAN)
        // Header (112 bytes)
        fullDex.put("dex\n035\u0000".toByteArray(Charsets.US_ASCII))
        fullDex.putInt(0) // checksum placeholder
        fullDex.put(ByteArray(20)) // sha1 placeholder
        fullDex.putInt(totalFileSize)
        fullDex.putInt(headerSize)
        fullDex.putInt(0x12345678) // endian_tag
        fullDex.putInt(0) // link_size
        fullDex.putInt(0) // link_off
        fullDex.putInt(mapOff)
        fullDex.putInt(stringList.size)
        fullDex.putInt(stringIdsOff)
        fullDex.putInt(typeList.size)
        fullDex.putInt(typeIdsOff)
        fullDex.putInt(protoList.size)
        fullDex.putInt(protoIdsOff)
        fullDex.putInt(0) // field_ids_size
        fullDex.putInt(0) // field_ids_off
        fullDex.putInt(methodList.size)
        fullDex.putInt(methodIdsOff)
        fullDex.putInt(1) // class_defs_size
        fullDex.putInt(classDefsOff)
        fullDex.putInt(dataBytes.size)
        fullDex.putInt(dataStartOff)

        // string_ids
        stringDataOffsets.forEach { fullDex.putInt(it) }
        // type_ids
        typeList.forEach { fullDex.putInt(stringIdx.getValue(it)) }
        // proto_ids
        protoList.forEach { p ->
            fullDex.putInt(stringIdx.getValue(buildShorty(p.ret, p.params)))
            fullDex.putInt(typeIdx.getValue(p.ret))
            fullDex.putInt(protoParamOffsets[p] ?: 0)
        }
        // method_ids
        methodList.forEach { m ->
            fullDex.putShort(typeIdx.getValue(m.cls).toShort())
            fullDex.putShort(protoIdx.getValue(m.proto).toShort())
            fullDex.putInt(stringIdx.getValue(m.name))
        }
        // class_def
        fullDex.putInt(typeIdx.getValue(mainDescriptor))
        fullDex.putInt(0x0001) // ACC_PUBLIC
        fullDex.putInt(typeIdx.getValue("Landroid/app/Activity;"))
        fullDex.putInt(0) // interfaces_off
        fullDex.putInt(stringIdx.getValue("MainActivity.java"))
        fullDex.putInt(0) // annotations_off
        fullDex.putInt(classDataOff)
        fullDex.putInt(0) // static_values_off

        // data
        fullDex.put(dataBytes)

        val result = fullDex.array()
        // Compute SHA-1 over bytes [32..end)
        val sha1 = MessageDigest.getInstance("SHA-1").digest(result.copyOfRange(32, result.size))
        System.arraycopy(sha1, 0, result, 12, 20)
        // Compute Adler-32 over bytes [12..end)
        val adler = Adler32().apply { update(result, 12, result.size - 12) }.value.toInt()
        ByteBuffer.wrap(result, 8, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(adler)
        return result
    }

    private fun writeCodeItem(
        out: ByteArrayOutputStream,
        registersSize: Int,
        insSize: Int,
        outsSize: Int,
        insns: ShortArray
    ) {
        out.write(shortLe(registersSize))
        out.write(shortLe(insSize))
        out.write(shortLe(outsSize))
        out.write(shortLe(0)) // tries_size
        out.write(intLe(0))   // debug_info_off
        out.write(intLe(insns.size))
        insns.forEach { out.write(shortLe(it.toInt())) }
    }

    private fun buildShorty(ret: String, params: List<String>): String = buildString {
        append(shortyChar(ret))
        params.forEach { append(shortyChar(it)) }
    }

    private fun shortyChar(desc: String): Char = when {
        desc.length == 1 -> desc[0]
        else -> 'L'
    }

    private fun writeUleb128(out: ByteArrayOutputStream, value: Int) {
        var v = value
        do {
            var b = v and 0x7F
            v = v ushr 7
            if (v != 0) b = b or 0x80
            out.write(b)
        } while (v != 0)
    }

    private fun intLe(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun shortLe(v: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            val av = a[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            if (av != bv) return av.compareTo(bv)
        }
        return a.size.compareTo(b.size)
    }

    private fun compareLists(a: List<Int>, b: List<Int>): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            if (a[i] != b[i]) return a[i].compareTo(b[i])
        }
        return a.size.compareTo(b.size)
    }
}

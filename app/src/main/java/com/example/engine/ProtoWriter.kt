package com.example.engine

import java.io.ByteArrayOutputStream

/**
 * Minimal Protobuf wire-format encoder generating Android App Bundle (.aab) descriptors:
 * - BundleConfig.pb
 * - base/manifest/AndroidManifest.xml (aapt.pb.XmlNode)
 * - base/resources.pb (aapt.pb.ResourceTable)
 */
object ProtoWriter {

    private class PbBuilder {
        private val out = ByteArrayOutputStream()

        fun varintField(fieldNumber: Int, value: Long) {
            writeTag(fieldNumber, 0)
            writeVarint(value)
        }

        fun boolField(fieldNumber: Int, value: Boolean) {
            varintField(fieldNumber, if (value) 1L else 0L)
        }

        fun stringField(fieldNumber: Int, value: String) {
            bytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))
        }

        fun bytesField(fieldNumber: Int, bytes: ByteArray) {
            writeTag(fieldNumber, 2)
            writeVarint(bytes.size.toLong())
            out.write(bytes)
        }

        fun messageField(fieldNumber: Int, block: PbBuilder.() -> Unit) {
            val child = PbBuilder().apply(block).toByteArray()
            bytesField(fieldNumber, child)
        }

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun writeTag(fieldNumber: Int, wireType: Int) {
            writeVarint(((fieldNumber shl 3) or wireType).toLong())
        }

        private fun writeVarint(v: Long) {
            var value = v
            while (true) {
                if ((value and 0x7FL.inv()) == 0L) {
                    out.write(value.toInt())
                    return
                }
                out.write(((value.toInt() and 0x7F) or 0x80))
                value = value ushr 7
            }
        }
    }

    fun encodeBundleConfig(): ByteArray = PbBuilder().apply {
        // BundleConfig.bundletool (field 1)
        messageField(1) {
            stringField(2, "1.18.3") // version
        }
        // BundleConfig.optimizations (field 2)
        messageField(2) {
            messageField(1) { // splits_config
                messageField(1) { // split_dimension ABI = 1
                    varintField(1, 1)
                    boolField(2, true)
                }
                messageField(1) { // split_dimension SCREEN_DENSITY = 2
                    varintField(1, 2)
                    boolField(2, true)
                }
                messageField(1) { // split_dimension LANGUAGE = 3
                    varintField(1, 3)
                    boolField(2, true)
                }
            }
        }
        // BundleConfig.type (field 5) = REGULAR (0)
        varintField(5, 0)
    }.toByteArray()

    fun encodeProtoManifest(config: AxmlEncoder.ManifestConfig): ByteArray {
        val ns = "http://schemas.android.com/apk/res/android"
        val themeValue = if (config.fullscreen) {
            "@android:style/Theme.NoTitleBar.Fullscreen"
        } else {
            "@android:style/Theme.NoTitleBar"
        }
        return PbBuilder().apply {
            // aapt.pb.XmlNode -> element (field 1)
            messageField(1) {
                // xmlns:android declaration (field 1)
                messageField(1) {
                    stringField(1, "android")
                    stringField(2, ns)
                }
                // XmlElement.name (field 3)
                stringField(3, "manifest")
                // attributes (field 4)
                attr("", "package", 0, config.packageName)
                attr(ns, "versionCode", 0x0101021b, config.versionCode.toString())
                attr(ns, "versionName", 0x0101021c, config.versionName)

                // <uses-sdk>
                childElement("uses-sdk") {
                    attr(ns, "minSdkVersion", 0x0101020c, "24")
                    attr(ns, "targetSdkVersion", 0x01010270, "34")
                }
                // <uses-permission>
                childElement("uses-permission") {
                    attr(ns, "name", 0x01010003, "android.permission.INTERNET")
                }
                // <application>
                childElement("application") {
                    attr(ns, "theme", 0x01010000, themeValue)
                    attr(ns, "label", 0x01010001, config.appName)
                    attr(ns, "icon", 0x01010002, "@mipmap/ic_launcher")
                    attr(ns, "usesCleartextTraffic", 0x010104ec, "true")
                    childElement("activity") {
                        attr(ns, "label", 0x01010001, config.appName)
                        attr(ns, "name", 0x01010003, "${config.packageName}.MainActivity")
                        attr(ns, "exported", 0x01010010, "true")
                        if (config.screenOrientation != -1) {
                            attr(ns, "screenOrientation", 0x0101001e, config.screenOrientation.toString())
                        }
                        childElement("intent-filter") {
                            childElement("action") {
                                attr(ns, "name", 0x01010003, "android.intent.action.MAIN")
                            }
                            childElement("category") {
                                attr(ns, "name", 0x01010003, "android.intent.category.LAUNCHER")
                            }
                        }
                    }
                }
            }
        }.toByteArray()
    }

    fun encodeProtoResourceTable(packageName: String, appName: String): ByteArray = PbBuilder().apply {
        // aapt.pb.ResourceTable.package (field 2)
        messageField(2) {
            messageField(1) { varintField(1, 0x7f) } // package_id
            stringField(2, packageName)
            // type: string (id = 1)
            messageField(3) {
                messageField(1) { varintField(1, 1) }
                stringField(2, "string")
                messageField(3) { // entry
                    messageField(1) { varintField(1, 0) }
                    stringField(2, "app_name")
                    messageField(6) { // config_value (field 6)
                        messageField(1) {} // ConfigDescription
                        messageField(2) { // Value
                            messageField(4) { // item (field 4) -> str (field 2)
                                messageField(2) { stringField(1, appName) }
                            }
                        }
                    }
                }
            }
            // type: mipmap (id = 2)
            messageField(3) {
                messageField(1) { varintField(1, 2) }
                stringField(2, "mipmap")
                messageField(3) { // entry
                    messageField(1) { varintField(1, 0) }
                    stringField(2, "ic_launcher")
                    messageField(6) { // config_value (field 6)
                        messageField(1) {} // ConfigDescription
                        messageField(2) { // Value
                            messageField(4) { // item (field 4) -> file (field 5)
                                messageField(5) {
                                    stringField(1, "res/mipmap-xxhdpi-v4/ic_launcher.png")
                                }
                            }
                        }
                    }
                }
            }
        }
    }.toByteArray()

    private fun PbBuilder.childElement(name: String, block: PbBuilder.() -> Unit) {
        // XmlElement.child (field 5) -> XmlNode.element (field 1)
        messageField(5) {
            messageField(1) {
                stringField(3, name)
                block()
            }
        }
    }

    private fun PbBuilder.attr(nsUri: String, name: String, resId: Int, value: String) {
        // XmlElement.attribute (field 4)
        messageField(4) {
            if (nsUri.isNotEmpty()) stringField(1, nsUri)
            stringField(2, name)
            stringField(3, value)
            if (resId != 0) varintField(5, resId.toLong())
        }
    }
}

package com.example.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SigningKeyManager(private val context: Context) {

    private val keyDir: File
        get() = File(context.filesDir, "keystore").apply { mkdirs() }

    private val privateKeyFile: File
        get() = File(keyDir, "web2apk_rsa2048.pk8")

    private val certFile: File
        get() = File(keyDir, "web2apk_cert.der")

    data class KeyMaterial(
        val privateKey: PrivateKey,
        val certificate: X509Certificate,
        val certDer: ByteArray,
        val sha256Fingerprint: String,
        val subject: String
    )

    suspend fun getOrCreateKeyMaterial(): KeyMaterial = withContext(Dispatchers.IO) {
        if (privateKeyFile.exists() && certFile.exists()) {
            runCatching {
                val privBytes = privateKeyFile.readBytes()
                val certBytes = certFile.readBytes()
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
                val now = Date()
                if (cert.notAfter.after(cert.notBefore) && cert.notAfter.after(now)) {
                    return@withContext KeyMaterial(
                        privateKey = priv,
                        certificate = cert,
                        certDer = certBytes,
                        sha256Fingerprint = formatFingerprint(certBytes),
                        subject = cert.subjectX500Principal.name
                    )
                }
            }
        }
        generateAndSaveNewKey()
    }

    suspend fun rotateKey(): KeyMaterial = withContext(Dispatchers.IO) {
        generateAndSaveNewKey()
    }

    private fun generateAndSaveNewKey(): KeyMaterial {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()
        val certDer = buildSelfSignedX509Certificate(keyPair)
        privateKeyFile.writeBytes(keyPair.private.encoded)
        certFile.writeBytes(certDer)
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        return KeyMaterial(
            privateKey = keyPair.private,
            certificate = cert,
            certDer = certDer,
            sha256Fingerprint = formatFingerprint(certDer),
            subject = cert.subjectX500Principal.name
        )
    }

    fun signSha256WithRsa(privateKey: PrivateKey, data: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(data)
        return sig.sign()
    }

    /**
     * Builds a DER-encoded PKCS#7 ContentInfo wrapping SignedData for JAR v1 signing (CERT.RSA).
     */
    fun buildPkcs7SignedData(keyMaterial: KeyMaterial, sfBytes: ByteArray): ByteArray {
        val signatureBytes = signSha256WithRsa(keyMaterial.privateKey, sfBytes)
        val cert = keyMaterial.certificate

        // OIDs
        val oidSignedData = oid("1.2.840.113549.1.7.2")
        val oidData = oid("1.2.840.113549.1.7.1")
        val oidSha256 = oid("2.16.840.1.101.3.4.2.1")
        val oidRsaEncryption = oid("1.2.840.113549.1.1.1")

        val sha256AlgId = sequence(oidSha256, derNull())
        val rsaAlgId = sequence(oidRsaEncryption, derNull())

        val issuerAndSerial = sequence(
            cert.issuerX500Principal.encoded,
            derInteger(cert.serialNumber)
        )

        val signerInfo = sequence(
            derInteger(BigInteger.ONE), // version = 1
            issuerAndSerial,
            sha256AlgId,
            rsaAlgId,
            derOctetString(signatureBytes)
        )

        val signedData = sequence(
            derInteger(BigInteger.ONE),          // version = 1
            derSet(sha256AlgId),                 // digestAlgorithms
            sequence(oidData),                   // encapContentInfo (detached)
            derContextConstructed(0, keyMaterial.certDer), // certificates [0] IMPLICIT
            derSet(signerInfo)                   // signerInfos
        )

        return sequence(
            oidSignedData,
            derContextConstructed(0, signedData)
        )
    }

    /**
     * Signs an already-built ZIP archive with APK Signature Scheme v2 ("APK Sig Block 42")
     * inserted immediately before the ZIP Central Directory.
     */
    fun applyApkV2Signature(apkBytes: ByteArray, keyMaterial: KeyMaterial): ByteArray {
        val eocdOffset = findEocdOffset(apkBytes)
        if (eocdOffset < 0) return apkBytes

        val cdSize = ByteBuffer.wrap(apkBytes, eocdOffset + 12, 4)
            .order(ByteOrder.LITTLE_ENDIAN).int
        val cdOffset = ByteBuffer.wrap(apkBytes, eocdOffset + 16, 4)
            .order(ByteOrder.LITTLE_ENDIAN).int
        if (cdOffset < 0 || cdOffset + cdSize > eocdOffset) return apkBytes

        val section1 = apkBytes.copyOfRange(0, cdOffset)
        val section3 = apkBytes.copyOfRange(cdOffset, eocdOffset)
        val eocdCopy = apkBytes.copyOfRange(eocdOffset, apkBytes.size)

        // APK v2 content digest: chunked 1MB SHA-256 over section1, section3, and modified EOCD (cdOffset placeholder)
        val digest1 = chunkedSha256(section1)
        val digest3 = chunkedSha256(section3)
        val digest4 = chunkedSha256(eocdCopy)

        val totalChunks = digest1.size + digest3.size + digest4.size
        val topLevelInput = ByteArrayOutputStream().apply {
            write(0x5a)
            write(intLe(totalChunks))
            digest1.forEach { write(it) }
            digest3.forEach { write(it) }
            digest4.forEach { write(it) }
        }.toByteArray()
        val rootDigest = MessageDigest.getInstance("SHA-256").digest(topLevelInput)

        val digestPair = lengthPrefixed(
            intLe(0x0103) + lengthPrefixed(rootDigest)
        )
        val digestsList = lengthPrefixed(digestPair)
        val certsList = lengthPrefixed(lengthPrefixed(keyMaterial.certDer))
        val additionalAttrs = ByteArray(0)

        val signedData = ByteArrayOutputStream().apply {
            write(digestsList)
            write(certsList)
            write(lengthPrefixed(additionalAttrs))
        }.toByteArray()

        val sigBytes = signSha256WithRsa(keyMaterial.privateKey, signedData)
        val signaturePair = lengthPrefixed(
            intLe(0x0103) + lengthPrefixed(sigBytes)
        )
        val signaturesList = lengthPrefixed(signaturePair)
        val publicKeyEncoded = keyMaterial.certificate.publicKey.encoded

        val signer = ByteArrayOutputStream().apply {
            write(lengthPrefixed(signedData))
            write(signaturesList)
            write(lengthPrefixed(publicKeyEncoded))
        }.toByteArray()

        val v2SchemeValue = lengthPrefixed(lengthPrefixed(signer))

        // Pair: uint64 size-of-id-and-value + uint32 ID (0x7109871a) + value
        val pairPayloadSize = 4L + v2SchemeValue.size.toLong()
        val pairBlock = ByteArrayOutputStream().apply {
            write(longLe(pairPayloadSize))
            write(intLe(0x7109871a))
            write(v2SchemeValue)
        }.toByteArray()

        val blockSizeAfterHeader = pairBlock.size.toLong() + 8L + 16L // pairs + size2 + magic
        val signingBlock = ByteArrayOutputStream().apply {
            write(longLe(blockSizeAfterHeader))
            write(pairBlock)
            write(longLe(blockSizeAfterHeader))
            write("APK Sig Block 42".toByteArray(Charsets.US_ASCII))
        }.toByteArray()

        val newCdOffset = cdOffset + signingBlock.size
        val patchedEocd = eocdCopy.copyOf()
        ByteBuffer.wrap(patchedEocd, 16, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(newCdOffset)

        return ByteArrayOutputStream().apply {
            write(section1)
            write(signingBlock)
            write(section3)
            write(patchedEocd)
        }.toByteArray()
    }

    private fun chunkedSha256(data: ByteArray): List<ByteArray> {
        val chunkSize = 1024 * 1024
        val md = MessageDigest.getInstance("SHA-256")
        val chunks = mutableListOf<ByteArray>()
        if (data.isEmpty()) {
            md.update(0xa5.toByte())
            md.update(intLe(0))
            chunks.add(md.digest())
            return chunks
        }
        var offset = 0
        while (offset < data.size) {
            val len = minOf(chunkSize, data.size - offset)
            md.reset()
            md.update(0xa5.toByte())
            md.update(intLe(len))
            md.update(data, offset, len)
            chunks.add(md.digest())
            offset += len
        }
        return chunks
    }

    private fun findEocdOffset(bytes: ByteArray): Int {
        val minOffset = maxOf(0, bytes.size - 65557)
        for (i in bytes.size - 22 downTo minOffset) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4b.toByte() &&
                bytes[i + 2] == 0x05.toByte() &&
                bytes[i + 3] == 0x06.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    private fun buildSelfSignedX509Certificate(keyPair: KeyPair): ByteArray {
        val now = Date()
        val notBefore = Date(now.time - 24L * 3600L * 1000L)
        val notAfter = Date(now.time + 20L * 365L * 24L * 3600L * 1000L)
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)

        val sha256WithRsaAlgId = sequence(oid("1.2.840.113549.1.1.11"), derNull())
        val dnName = sequence(
            rdn("2.5.4.3", "Web2APK Builder"),   // CN
            rdn("2.5.4.10", "Web2APK Studio"),   // O
            rdn("2.5.4.6", "US")                 // C
        )
        val validity = sequence(
            derTime(notBefore),
            derTime(notAfter)
        )

        val tbsCertificate = sequence(
            derContextConstructed(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            sha256WithRsaAlgId,
            dnName, // issuer
            validity,
            dnName, // subject
            keyPair.public.encoded
        )

        val signature = signSha256WithRsa(keyPair.private, tbsCertificate)
        return sequence(
            tbsCertificate,
            sha256WithRsaAlgId,
            derBitString(signature)
        )
    }

    companion object {
        fun formatFingerprint(certDer: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(certDer)
            return digest.joinToString(":") { "%02X".format(it) }
        }

        private fun intLe(v: Int): ByteArray =
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

        private fun longLe(v: Long): ByteArray =
            ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

        private fun lengthPrefixed(data: ByteArray): ByteArray =
            intLe(data.size) + data

        private fun derTag(tag: Int, content: ByteArray): ByteArray {
            val lenBytes = encodeDerLength(content.size)
            return byteArrayOf(tag.toByte()) + lenBytes + content
        }

        private fun encodeDerLength(length: Int): ByteArray {
            if (length < 128) return byteArrayOf(length.toByte())
            val tmp = ByteArrayOutputStream()
            var n = length
            while (n > 0) {
                tmp.write(n and 0xFF)
                n = n ushr 8
            }
            val reversed = tmp.toByteArray().reversedArray()
            return byteArrayOf((0x80 or reversed.size).toByte()) + reversed
        }

        private fun sequence(vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            parts.forEach { out.write(it) }
            return derTag(0x30, out.toByteArray())
        }

        private fun derSet(vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            parts.forEach { out.write(it) }
            return derTag(0x31, out.toByteArray())
        }

        private fun derContextConstructed(index: Int, content: ByteArray): ByteArray =
            derTag(0xA0 or index, content)

        private fun derInteger(value: BigInteger): ByteArray =
            derTag(0x02, value.toByteArray())

        private fun derOctetString(bytes: ByteArray): ByteArray =
            derTag(0x04, bytes)

        private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

        private fun derBitString(bytes: ByteArray): ByteArray =
            derTag(0x03, byteArrayOf(0x00) + bytes)

        private fun derUtf8String(str: String): ByteArray =
            derTag(0x0C, str.toByteArray(Charsets.UTF_8))

        private fun derPrintableString(str: String): ByteArray =
            derTag(0x13, str.toByteArray(Charsets.US_ASCII))

        private fun derTime(date: Date): ByteArray {
            val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = date }
            val year = cal.get(java.util.Calendar.YEAR)
            return if (year < 2050) {
                val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
            } else {
                val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                derTag(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
            }
        }

        private fun rdn(oidStr: String, value: String): ByteArray {
            val strTag = if (oidStr == "2.5.4.6") derPrintableString(value) else derUtf8String(value)
            return derSet(sequence(oid(oidStr), strTag))
        }

        private fun oid(dotString: String): ByteArray {
            val parts = dotString.split(".").map { it.toInt() }
            val out = ByteArrayOutputStream()
            out.write(parts[0] * 40 + parts[1])
            for (i in 2 until parts.size) {
                var v = parts[i]
                val enc = mutableListOf<Int>()
                enc.add(v and 0x7F)
                v = v ushr 7
                while (v > 0) {
                    enc.add((v and 0x7F) or 0x80)
                    v = v ushr 7
                }
                for (j in enc.size - 1 downTo 0) out.write(enc[j])
            }
            return derTag(0x06, out.toByteArray())
        }
    }
}

package com.firepay.app.core

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64

/**
 * ECDSA P-256, wire-compatible with the web app's WebCrypto keys: public keys travel as the
 * raw uncompressed point (65 bytes) and signatures as IEEE P1363 r||s (64 bytes), both base64url.
 * Java's Signature API speaks DER, so signatures are converted at the edges.
 */
object Crypto {
    private const val SIGN_ALG = "SHA256withECDSA"

    private val p256: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC")
            .apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    fun b64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun unb64url(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    fun exportPublicKey(key: PublicKey): String {
        val point = (key as ECPublicKey).w
        return b64url(byteArrayOf(0x04) + unsigned32(point.affineX) + unsigned32(point.affineY))
    }

    fun importPublicKey(raw: String): PublicKey {
        val b = unb64url(raw)
        require(b.size == 65 && b[0] == 0x04.toByte()) { "Not an uncompressed P-256 point" }
        val point = ECPoint(BigInteger(1, b.copyOfRange(1, 33)), BigInteger(1, b.copyOfRange(33, 65)))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, p256))
    }

    fun sign(privateKey: PrivateKey, message: ByteArray): String {
        val der = Signature.getInstance(SIGN_ALG).run {
            initSign(privateKey)
            update(message)
            sign()
        }
        return b64url(derToP1363(der))
    }

    fun verify(publicKeyRaw: String, message: ByteArray, signature: String): Boolean = try {
        val sig = unb64url(signature)
        sig.size == 64 && Signature.getInstance(SIGN_ALG).run {
            initVerify(importPublicKey(publicKeyRaw))
            update(message)
            verify(p1363ToDer(sig))
        }
    } catch (e: Exception) {
        false
    }

    fun sha256(message: ByteArray): String = b64url(MessageDigest.getInstance("SHA-256").digest(message))

    fun randomId(bytes: Int = 12): String = b64url(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

    /** DER `SEQUENCE { INTEGER r, INTEGER s }` to fixed-width r||s. */
    fun derToP1363(der: ByteArray): ByteArray {
        var i = 0
        require(der[i++] == 0x30.toByte()) { "Not a DER sequence" }
        i += readLength(der, i).second
        val out = ByteArray(64)
        for (part in 0..1) {
            require(der[i++] == 0x02.toByte()) { "Not a DER integer" }
            val (len, used) = readLength(der, i)
            i += used
            unsigned32(BigInteger(1, der.copyOfRange(i, i + len))).copyInto(out, part * 32)
            i += len
        }
        return out
    }

    fun p1363ToDer(sig: ByteArray): ByteArray {
        fun integer(bytes: ByteArray): ByteArray {
            var v = bytes.dropWhile { it == 0.toByte() }.toByteArray()
            if (v.isEmpty()) v = byteArrayOf(0)
            if (v[0] < 0) v = byteArrayOf(0) + v // keep it positive
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = integer(sig.copyOfRange(0, 32)) + integer(sig.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    /** Returns (length, octets used by the length field). */
    private fun readLength(b: ByteArray, at: Int): Pair<Int, Int> {
        val first = b[at].toInt() and 0xff
        if (first < 0x80) return first to 1
        val n = first and 0x7f
        var len = 0
        for (k in 1..n) len = (len shl 8) or (b[at + k].toInt() and 0xff)
        return len to 1 + n
    }

    private fun unsigned32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }
}

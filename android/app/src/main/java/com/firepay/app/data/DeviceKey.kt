package com.firepay.app.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec

/**
 * The voucher signing key lives in the Android Keystore (StrongBox when the phone has one).
 * The private half can sign but can never be exported, the same guarantee the web app gets
 * from a non-extractable WebCrypto key.
 */
object DeviceKey {
    private const val ALIAS = "firepay-voucher-signing"

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun ensure(): PublicKey {
        keyStore().getCertificate(ALIAS)?.let { return it.publicKey }
        return generate(strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    }

    fun privateKey(): PrivateKey =
        keyStore().getKey(ALIAS, null) as? PrivateKey ?: error("No signing key on this phone")

    private fun generate(strongBox: Boolean): PublicKey = try {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .apply { initialize(spec) }
            .generateKeyPair()
            .public
    } catch (e: Exception) {
        if (strongBox) generate(strongBox = false) else throw e
    }
}

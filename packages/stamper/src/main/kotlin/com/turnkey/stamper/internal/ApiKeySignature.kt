package com.turnkey.stamper.internal

import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toBase64Url
import com.turnkey.encoding.toHexString
import com.turnkey.stamper.ApiKeyAlgorithm
import java.security.MessageDigest

internal interface ApiKeySignature {
    val algorithm: ApiKeyAlgorithm
    val publicKeyHex: String
    val bytes: ByteArray

    fun stampPublicKey(): String

    fun stampSignature(): String
}

internal data class P256Signature(
    override val publicKeyHex: String,
    override val bytes: ByteArray,
) : ApiKeySignature {
    override val algorithm = ApiKeyAlgorithm.P256

    override fun stampPublicKey(): String = publicKeyHex.lowercase()

    override fun stampSignature(): String = bytes.toHexString()
}

internal data class MlDsaSignature(
    override val publicKeyHex: String,
    override val bytes: ByteArray,
) : ApiKeySignature {
    override val algorithm = ApiKeyAlgorithm.ML_DSA_44

    override fun stampPublicKey(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(decodeHex(publicKeyHex))
            .toHexString()

    override fun stampSignature(): String = bytes.toBase64Url()
}

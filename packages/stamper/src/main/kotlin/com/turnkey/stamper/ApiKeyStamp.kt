package com.turnkey.stamper

import com.turnkey.crypto.ML_DSA_44_PUBLIC_KEY_SIZE
import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toBase64Url
import com.turnkey.stamper.internal.ApiKeySignature
import com.turnkey.stamper.internal.MlDsaSignature
import com.turnkey.stamper.internal.P256Signature

/**
 * Builds the `X-Stamp` header for a request signed with an API key.
 *
 * Use this from a [RequestStamper] that signs outside the SDK.
 *
 * P-256 signatures must be ECDSA over the SHA-256 digest of the request body,
 * DER-encoded. `Signature.getInstance("SHA256withECDSA")` produces this format.
 *
 * ML-DSA-44 signatures must be the raw signature over the request body.
 * The stamp's `publicKey` is the hex SHA-256 of the raw public key.
 */
object ApiKeyStamp {
    /** The header name for API key stamps. */
    const val HEADER_NAME = "X-Stamp"

    /** The signature scheme for P-256 API keys. */
    const val SCHEME = "SIGNATURE_SCHEME_TK_API_P256"

    /** The signature scheme for ML-DSA-44 API keys. */
    const val ML_DSA_44_SCHEME = "SIGNATURE_SCHEME_TK_API_ML_DSA_44"

    /**
     * Returns the header value: the stamp JSON, base64url-encoded without padding.
     *
     * @param publicKeyHex the compressed SEC1 public key, in hex
     * @param signatureDerHex the DER-encoded ECDSA signature, in hex
     */
    fun value(
        publicKeyHex: String,
        signatureDerHex: String,
    ): String = value(ApiKeyAlgorithm.P256, publicKeyHex, decodeP256Signature(signatureDerHex))

    /**
     * Returns the header as `(name, value)`, ready to return from [RequestStamper.stamp].
     *
     * @param publicKeyHex the compressed SEC1 public key, in hex
     * @param signatureDer the DER-encoded ECDSA signature
     */
    fun header(
        publicKeyHex: String,
        signatureDer: ByteArray,
    ): Pair<String, String> = header(ApiKeyAlgorithm.P256, publicKeyHex, signatureDer)

    /**
     * Returns the header value for [algorithm]: the stamp JSON, base64url-encoded
     * without padding.
     *
     * @param algorithm the API key algorithm
     * @param publicKeyHex the registered public key, in hex
     * @param signature the raw signature bytes for [algorithm]
     */
    fun value(
        algorithm: ApiKeyAlgorithm,
        publicKeyHex: String,
        signature: ByteArray,
    ): String =
        value(
            when (algorithm) {
                ApiKeyAlgorithm.P256 -> P256Signature(publicKeyHex, signature)
                ApiKeyAlgorithm.ML_DSA_44 -> MlDsaSignature(publicKeyHex, signature)
            },
        )

    /**
     * Returns the header as `(name, value)` for [algorithm], ready to return from
     * [RequestStamper.stamp].
     *
     * @param algorithm the API key algorithm
     * @param publicKeyHex the registered public key, in hex
     * @param signature the raw signature bytes for [algorithm]
     */
    fun header(
        algorithm: ApiKeyAlgorithm,
        publicKeyHex: String,
        signature: ByteArray,
    ): Pair<String, String> = HEADER_NAME to value(algorithm, publicKeyHex, signature)

    internal fun value(signature: ApiKeySignature): String {
        validate(signature)
        val json =
            """{"publicKey":"${signature.stampPublicKey()}","scheme":"${signature.algorithm.scheme()}","signature":"${signature.stampSignature()}"}"""
        return json.toByteArray(Charsets.UTF_8).toBase64Url()
    }

    private fun validate(signature: ApiKeySignature) {
        when (signature.algorithm) {
            ApiKeyAlgorithm.P256 -> {
                require(COMPRESSED_P256.matches(signature.publicKeyHex)) {
                    "publicKeyHex must be a compressed P-256 key: 66 hex characters starting with 02 or 03"
                }
                require(signature.bytes.isNotEmpty()) { "signature must be a DER-encoded ECDSA signature" }
            }

            ApiKeyAlgorithm.ML_DSA_44 -> {
                require(HEX.matches(signature.publicKeyHex)) { "publicKeyHex must be hex" }
                val publicKey = decodeHex(signature.publicKeyHex)
                require(publicKey.size == ML_DSA_44_PUBLIC_KEY_SIZE) {
                    "publicKeyHex must be a $ML_DSA_44_PUBLIC_KEY_SIZE-byte ML-DSA-44 public key"
                }
                require(signature.bytes.size == ML_DSA_44_SIGNATURE_SIZE) {
                    "signature must be a $ML_DSA_44_SIGNATURE_SIZE-byte ML-DSA-44 signature"
                }
            }
        }
    }

    private fun decodeP256Signature(signatureDerHex: String): ByteArray {
        require(HEX.matches(signatureDerHex)) { "signatureDerHex must be hex" }
        return decodeHex(signatureDerHex)
    }

    private val HEX = Regex("^[0-9a-fA-F]+$")

    private val COMPRESSED_P256 = Regex("^0[23][0-9a-fA-F]{64}$")

    private const val ML_DSA_44_SIGNATURE_SIZE = 2420
}

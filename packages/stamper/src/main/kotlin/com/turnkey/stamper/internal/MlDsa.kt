package com.turnkey.stamper.internal

import com.turnkey.crypto.ML_DSA_44_PUBLIC_KEY_SIZE
import com.turnkey.crypto.ML_DSA_44_SEED_SIZE
import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toBase64Url
import com.turnkey.encoding.toHexString
import com.turnkey.stamper.ApiKeyAlgorithm
import com.turnkey.stamper.utils.TurnkeyStamperError
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.ParametersWithRandom
import org.bouncycastle.crypto.signers.MLDSASigner
import java.security.MessageDigest
import java.security.SecureRandom

internal data class MlDsaParams(
    val parameters: MLDSAParameters,
    val seedSize: Int,
    val publicKeySize: Int,
    val scheme: String,
)

internal object MlDsa {
    // Another ML-DSA parameter set is one entry here.
    private val PARAMS = mapOf(
        ApiKeyAlgorithm.ML_DSA_44 to MlDsaParams(
            parameters = MLDSAParameters.ml_dsa_44,
            seedSize = ML_DSA_44_SEED_SIZE,
            publicKeySize = ML_DSA_44_PUBLIC_KEY_SIZE,
            scheme = "SIGNATURE_SCHEME_TK_API_ML_DSA_44",
        ),
    )

    fun supported(algorithm: ApiKeyAlgorithm): Boolean = algorithm in PARAMS

    /**
     * Signs the raw request body with an ML-DSA seed.
     *
     * Each signature mixes fresh randomness, so two stamps of the same body differ.
     * The stamp's publicKey is the hex SHA-256 of the raw public key.
     * The signature is the unpadded base64url encoding of the raw signature.
     */
    @Throws(TurnkeyStamperError::class)
    fun stamp(
        algorithm: ApiKeyAlgorithm,
        payload: ByteArray,
        publicKeyHex: String,
        privateKeyHex: String,
    ): String {
        try {
            val params = PARAMS[algorithm]
                ?: throw TurnkeyStamperError.FailedToStamp(
                    IllegalArgumentException("Unsupported API key algorithm: $algorithm")
                )

            val seed = try {
                decodeHex(privateKeyHex)
            } catch (t: Throwable) {
                throw TurnkeyStamperError.InvalidHexCharacter(t)
            }
            if (seed.size != params.seedSize) {
                throw TurnkeyStamperError.InvalidPrivateKeyBytes(seed.size, params.seedSize)
            }

            val privateKey = MLDSAPrivateKeyParameters(params.parameters, seed)
            val publicKey = privateKey.publicKey
            if (publicKey.size != params.publicKeySize) {
                throw TurnkeyStamperError.InvalidPublicKey(publicKey.size.toString())
            }
            val derivedHex = publicKey.toHexString()
            if (!derivedHex.equals(publicKeyHex, ignoreCase = true)) {
                throw TurnkeyStamperError.MismatchedPublicKey(publicKeyHex, derivedHex)
            }

            val signer = MLDSASigner()
            signer.init(true, ParametersWithRandom(privateKey, SecureRandom()))
            signer.update(payload, 0, payload.size)
            val signature = signer.generateSignature()

            val stampPublicKey = MessageDigest.getInstance("SHA-256").digest(publicKey).toHexString()
            val json =
                """{"publicKey":"$stampPublicKey","scheme":"${params.scheme}","signature":"${signature.toBase64Url()}"}"""
            return json.toByteArray(Charsets.UTF_8).toBase64Url()
        } catch (t: Throwable) {
            throw TurnkeyStamperError.FailedToStamp(t)
        }
    }
}

package com.turnkey.stamper.internal

import com.turnkey.crypto.ML_DSA_44_PUBLIC_KEY_SIZE
import com.turnkey.crypto.ML_DSA_44_SEED_SIZE
import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toHexString
import com.turnkey.stamper.ApiKeyAlgorithm
import com.turnkey.stamper.utils.TurnkeyStamperError
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.ParametersWithRandom
import org.bouncycastle.crypto.signers.MLDSASigner
import java.security.SecureRandom

internal data class MlDsaParams(
    val parameters: MLDSAParameters,
    val seedSize: Int,
    val publicKeySize: Int,
)

internal object MlDsa {
    // Another ML-DSA parameter set is one entry here.
    private val PARAMS = mapOf(
        ApiKeyAlgorithm.ML_DSA_44 to MlDsaParams(
            parameters = MLDSAParameters.ml_dsa_44,
            seedSize = ML_DSA_44_SEED_SIZE,
            publicKeySize = ML_DSA_44_PUBLIC_KEY_SIZE,
        ),
    )

    fun supported(algorithm: ApiKeyAlgorithm): Boolean = algorithm in PARAMS

    /**
     * Signs the raw request body with an ML-DSA seed and returns a stampable signature.
     *
     * Each signature mixes fresh randomness, so two signatures of the same body differ.
     */
    @Throws(TurnkeyStamperError::class)
    fun sign(
        algorithm: ApiKeyAlgorithm,
        payload: ByteArray,
        publicKeyHex: String,
        privateKeyHex: String,
    ): MlDsaSignature {
        val params = PARAMS[algorithm]
            ?: throw IllegalArgumentException("Unsupported API key algorithm: $algorithm")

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
        return MlDsaSignature(publicKeyHex, signer.generateSignature())
    }
}

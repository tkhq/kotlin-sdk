package com.turnkey.stamper.internal

import com.turnkey.stamper.ApiKeyAlgorithm
import com.turnkey.stamper.ApiKeyStamp
import com.turnkey.stamper.utils.SignatureFormat
import com.turnkey.stamper.utils.TurnkeyStamperError

internal object ApiKeyStamper {
    @Throws(TurnkeyStamperError::class)
    fun stamp(
        payload: ByteArray,
        publicKeyHex: String,
        privateKeyHex: String,
        algorithm: ApiKeyAlgorithm = ApiKeyAlgorithm.P256,
    ): String {
        try {
            val signature = when (algorithm) {
                ApiKeyAlgorithm.P256 -> Ecdsa.sign(payload, publicKeyHex, privateKeyHex)
                ApiKeyAlgorithm.ML_DSA_44 -> MlDsa.sign(
                    algorithm = algorithm,
                    payload = payload,
                    publicKeyHex = publicKeyHex,
                    privateKeyHex = privateKeyHex,
                )
            }
            return ApiKeyStamp.value(signature)
        } catch (t: Throwable) {
            throw TurnkeyStamperError.FailedToStamp(t)
        }
    }

    @Throws(TurnkeyStamperError::class)
    fun sign(
        payload: ByteArray,
        privateKeyHex: String,
        format: SignatureFormat,
    ): String = Ecdsa.sign(payload, privateKeyHex, format)
}

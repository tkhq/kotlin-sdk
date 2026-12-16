package com.turnkey.stamper.internal

import com.turnkey.stamper.utils.SignatureFormat
import com.turnkey.stamper.utils.TurnkeyStamperError

internal object ApiKeyStamper {
    @Throws(TurnkeyStamperError::class)
    fun stamp(
        payloadSha256: ByteArray,
        publicKeyHex: String,
        privateKeyHex: String,
    ): String = Ecdsa.stamp(payloadSha256, publicKeyHex, privateKeyHex)

    @Throws(TurnkeyStamperError::class)
    fun sign(
        payloadSha256: ByteArray,
        privateKeyHex: String,
        format: SignatureFormat,
    ): String = Ecdsa.sign(payloadSha256, privateKeyHex, format)
}

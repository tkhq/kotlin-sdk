package com.turnkey.stamper.internal

import com.turnkey.crypto.P256
import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toHexString
import com.turnkey.stamper.utils.SignatureFormat
import com.turnkey.stamper.utils.TurnkeyStamperError
import java.security.MessageDigest
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import java.math.BigInteger

internal object Ecdsa {
    @Throws(TurnkeyStamperError::class)
    fun assertKeyPair(
        publicKeyHex: String,
        privateKeyHex: String,
    ) {
        val dBytes = try {
            decodeHex(privateKeyHex)
        } catch (t: Throwable) {
            throw TurnkeyStamperError.InvalidHexCharacter(t)
        }
        if (dBytes.size != 32) throw TurnkeyStamperError.InvalidPrivateKeyBytes(dBytes.size, 32)
        val d = BigInteger(1, dBytes)
        if (d <= BigInteger.ZERO || d >= P256.domain.n) throw TurnkeyStamperError.InvalidPrivateKey(
            IllegalArgumentException("d bytes is invalid")
        )

        val q = P256.domain.g.multiply(d).normalize()
        val derivedCompressedHex = q.getEncoded(true).toHexString()
        if (!derivedCompressedHex.equals(publicKeyHex.lowercase(), ignoreCase = true)) {
            throw TurnkeyStamperError.MismatchedPublicKey(publicKeyHex, derivedCompressedHex)
        }
    }

    /**
     * Signs [payload] with a P-256 private key and returns a stampable signature.
     * The payload is hashed with SHA-256 before signing.
     */
    @Throws(TurnkeyStamperError::class)
    fun sign(
        payload: ByteArray,
        publicKeyHex: String,
        privateKeyHex: String,
    ): P256Signature {
        assertKeyPair(publicKeyHex, privateKeyHex)
        return P256Signature(
            publicKeyHex = publicKeyHex,
            bytes = decodeHex(sign(payload, privateKeyHex, SignatureFormat.der)),
        )
    }

    /**
     * Hashes [payload] with SHA-256, signs the digest with a P-256 private key,
     * and returns the signature as hex.
     */
    @Throws(TurnkeyStamperError::class)
    fun sign(
        payload: ByteArray,
        privateKeyHex: String,
        format: SignatureFormat,
    ): String {
        try {
            val payloadSha256 = MessageDigest.getInstance("SHA-256").digest(payload)

            val dBytes = try {
                decodeHex(privateKeyHex)
            } catch (t: Throwable) {
                throw TurnkeyStamperError.InvalidHexCharacter(t)
            }
            if (dBytes.size != 32) throw TurnkeyStamperError.InvalidPrivateKeyBytes(dBytes.size, 32)

            val d = BigInteger(1, dBytes)
            val n = P256.domain.n
            if (d <= BigInteger.ZERO || d >= n) throw TurnkeyStamperError.InvalidPrivateKey(
                IllegalArgumentException("d bytes is invalid")
            )

            val priv = ECPrivateKeyParameters(
                d,
                ECDomainParameters(P256.domain.curve, P256.domain.g, P256.domain.n)
            )
            val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
            signer.init(true, priv)

            val (rRaw, sRaw) = signer.generateSignature(payloadSha256).let { sig ->
                sig[0] to sig[1]
            }

            val s = if (sRaw > n.shiftRight(1)) n.subtract(sRaw) else sRaw

            return when (format) {
                SignatureFormat.der -> {
                    val derSig = DERSequence(ASN1EncodableVector().apply {
                        add(ASN1Integer(rRaw))
                        add(ASN1Integer(s))
                    }).encoded
                    derSig.toHexString()
                }

                SignatureFormat.raw -> {
                    fun BigInteger.toFixed32(): ByteArray {
                        val bytes = this.toByteArray()
                        return when {
                            bytes.size == 32 -> bytes
                            bytes.size < 32 -> ByteArray(32 - bytes.size) + bytes
                            else -> bytes.copyOfRange(bytes.size - 32, bytes.size)
                        }
                    }

                    val rBytes = rRaw.toFixed32()
                    val sBytes = s.toFixed32()
                    (rBytes + sBytes).toHexString()
                }
            }
        } catch (t: Throwable) {
            throw TurnkeyStamperError.FailedToSign(t)
        }
    }
}

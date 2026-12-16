package com.turnkey.stamper

import com.turnkey.crypto.generateMlDsa44KeyPair
import com.turnkey.encoding.decodeBase64Url
import com.turnkey.encoding.decodeHex
import com.turnkey.encoding.toHexString
import com.turnkey.stamper.internal.ApiKeyStamper
import com.turnkey.stamper.utils.TurnkeyStamperError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.test.runTest
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.nist.NISTNamedCurves
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.MLDSASigner
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import kotlin.test.*

private fun bigIntToFixed(bi: BigInteger, len: Int): ByteArray {
    val full = bi.toByteArray()
    return when {
        full.size == len -> full
        full.size == len + 1 && full[0] == 0.toByte() -> full.copyOfRange(1, full.size)
        full.size < len -> ByteArray(len - full.size) + full
        else -> error("integer too large")
    }
}

private fun compressedHex(pub: ECPublicKey): String {
    val coordLen = (pub.params.curve.field.fieldSize + 7) / 8
    val x = bigIntToFixed(pub.w.affineX, coordLen)
    val prefix: Byte = if (pub.w.affineY.testBit(0)) 0x03 else 0x02
    return (byteArrayOf(prefix) + x).toHexString()
}

class ApiKeyStamperTest {
    @Test
    fun apiKey_stamp_and_verify_signature() = runTest {
        // Generate a P-256 keypair
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val priv = kp.private as ECPrivateKey
        val pub = kp.public as ECPublicKey

        val coordLen = (pub.params.curve.field.fieldSize + 7) / 8
        val dHex = bigIntToFixed(priv.s, 32).toHexString()
        val pubCompressedHex = compressedHex(pub).lowercase()

        // Payload & digest
        val payload = """{"ping":"pong"}"""
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray())

        // Build stamp (base64url-encoded JSON)
        val stampB64 = ApiKeyStamper.stamp(digest, pubCompressedHex, dHex)

        // Decode JSON
        val jsonStr = String(decodeBase64Url(stampB64))
        val root = Json.parseToJsonElement(jsonStr).jsonObject

        assertEquals(pubCompressedHex, root["publicKey"]!!.jsonPrimitive.content)
        assertEquals("SIGNATURE_SCHEME_TK_API_P256", root["scheme"]!!.jsonPrimitive.content)

        val sigHex = root["signature"]!!.jsonPrimitive.content
        val sigBytes = sigHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        // Verify ECDSA (DER r,s) on the raw digest
        val x9 = NISTNamedCurves.getByName("P-256")
        val domain = ECDomainParameters(x9.curve, x9.g, x9.n, x9.h)
        val q = x9.curve.createPoint(pub.w.affineX, pub.w.affineY)
        val pubParams = ECPublicKeyParameters(q, domain)

        val seq = ASN1Sequence.getInstance(sigBytes)
        val r = (seq.getObjectAt(0) as ASN1Integer).value
        val s = (seq.getObjectAt(1) as ASN1Integer).value

        val verifier = ECDSASigner()
        verifier.init(false, pubParams)
        assertTrue(verifier.verifySignature(digest, r, s), "signature must verify")
    }

    @Test
    fun apiKey_mismatched_public_key_fails() = runTest {
        // real key
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val priv = kp.private as ECPrivateKey
        val dHex = bigIntToFixed(priv.s, 32).toHexString()

        // intentionally wrong pubkey
        val wrongPubHex = "02" + "00".repeat(32)

        val digest = MessageDigest.getInstance("SHA-256").digest("x".encodeToByteArray())

        val ex = assertFails { ApiKeyStamper.stamp(digest, wrongPubHex, dHex) }
        assertTrue(ex is TurnkeyStamperError.FailedToStamp)
    }

    @Test
    fun apiKey_bad_private_hex_fails() = runTest {
        val digest = ByteArray(32) { 7 } // any digest
        val pubHex = "02" + "11".repeat(32)
        val badPriv = "abcd" // wrong length

        val ex = assertFails { ApiKeyStamper.stamp(digest, pubHex, badPriv) }
        print(ex)
        assertTrue(ex is TurnkeyStamperError.FailedToStamp)
    }

    @Test
    fun stamper_api_mode_returns_header_and_value() = runTest {
        // Build a valid API-key stamper
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val priv = kp.private as ECPrivateKey
        val pub = kp.public as ECPublicKey
        val dHex = bigIntToFixed(priv.s, 32).toHexString()
        val pubHex = compressedHex(pub)

        val stamper = Stamper(apiPublicKey = pubHex, apiPrivateKey = dHex)
        val (header, value) = stamper.stamp("""{"hello":"world"}""")
        assertEquals("X-Stamp", header)
        // quick structural check: base64url decodes to JSON with required fields
        val root = Json.parseToJsonElement(String(decodeBase64Url(value))).jsonObject
        assertNotNull(root["publicKey"])
        assertNotNull(root["signature"])
    }

    @Test
    fun ml_dsa_stamp_returns_header_and_verifies() = runTest {
        val keys = generateMlDsa44KeyPair()
        val body = """{"organizationId":"local"}"""

        val (header, value) = Stamper(
            apiPublicKey = keys.publicKey,
            apiPrivateKey = keys.privateKey,
            algorithm = ApiKeyAlgorithm.ML_DSA_44,
        ).stamp(body)

        assertEquals("X-Stamp", header)
        val (_, second) = Stamper(
            apiPublicKey = keys.publicKey,
            apiPrivateKey = keys.privateKey,
            algorithm = ApiKeyAlgorithm.ML_DSA_44,
        ).stamp(body)
        assertNotEquals(value, second)

        val root = Json.parseToJsonElement(String(decodeBase64Url(value))).jsonObject
        assertEquals("SIGNATURE_SCHEME_TK_API_ML_DSA_44", root["scheme"]!!.jsonPrimitive.content)
        assertEquals(
            MessageDigest.getInstance("SHA-256").digest(decodeHex(keys.publicKey)).toHexString(),
            root["publicKey"]!!.jsonPrimitive.content,
        )
        val signature = decodeBase64Url(root["signature"]!!.jsonPrimitive.content)
        assertEquals(2420, signature.size)

        val verifier = MLDSASigner()
        verifier.init(false, MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_44, decodeHex(keys.publicKey)))
        verifier.update(body.toByteArray(), 0, body.length)
        assertTrue(verifier.verifySignature(signature))
    }

    @Test
    fun ml_dsa_stamp_uses_the_sha256_key_id_for_a_fixed_seed() = runTest {
        val seed = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
        val publicKey =
            "d7b2b47254aae0db45e7930d4a98d2c97d8f1397d1789dafa17024b316e9bec94fc9946d42f19b79a7413bbaa33e7149cb42ed5115693ac041facb988adeb5fe0e1d8631184995b592c397d2294e2e14f90aa414ba3826899ac43f4cccacbc26e9a832b95118d5cb433cbef9660b00138e0817f61e762ca274c36ad554eb22aac1162e4ab01acba1e38c4efd8f80b65b333d0f72e55dfe71ce9c1ebb9889e7c56106c0fd73803a2aecfeafded7aa3cb2ceda54d12bd8cd36a78cf975943b47abd25e880ac452e5742ed1e8d1a82afa86e590c758c15ae4d2840d92bca1a5090f40496597fca7d8b9513f1a1bda6e950aaa98de467507d4a4f5a4f0599216582c3572f62eda8905ab3581670c4a02777a33e0ca7295fd8f4ff6d1a0a3a7683d65f5f5f7fc60da023e826c5f92144c02f7d1ba1075987553ea9367fcd76d990b7fa99cd45afdb8836d43e459f5187df058479709a01ea6835935fa70460990cd3dc1ba401ba94bab1dde41ac67ab3319dcaca06048d4c4eef27ee13a9c17d0538f430f2d642dc2415660de78877d8d8abc72523978c042e4285f4319846c44126242976844c10e556ba215b5a719e59d0c6b2a96d39859071fdcc2cde7524a7bedae54e85b318e854e8fe2b2f3edfac9719128270aafd1e5044c3a4fdafd9ff31f90784b8e8e4596144a0daf586511d3d9962b9ea95af197b4e5fc60f2b1ed15de3a5bef5f89bdc79d91051d9b2816e74fa54531efdc1cbe74d448857f476bcd58f21c0b653b3b76a4e076a6559a302718555cc63f74859aabab925f023861ca8cd0f7badb2871f67d55326d7451135ad45f4a1ba69118fbb2c8a30eec9392ef3f977066c9add5c710cc647b1514d217d958c7017c3e90fd20c04e674b90486e9370a31a001d32f473979e4906749e7e477fa0b74508f8a5f2378312b83c25bd388ca0b0fff7478baf42b71667edaac97c46b129643e586e5b055a0c211946d4f36e675bed5860fa042a315d9826164d6a9237c35a5fbf495490a5bd4df248b95c4aae7784b605673166ac4245b5b4b082a09e9323e62f2078c5b76783446defd736ad3a3702d49b089844900a61833397bc4419b30d7a97a0b387c1911474c4d41b53e32a977acb6f0ea75db65bb39e59e701e76957def6f2d44559c31a77122b5204e3b5c219f1688b14ed0bc0b801b3e6e82dcd43e9c0e9f41744cd9815bd1bc8820d8bb123f04facd1b1b685dd5a2b1b8dbbf3ed933670f095a180b4f192d08b10b8fabbdfcc2b24518e32eea0a5e0c904ca844780083f3b0cd2d0b8b6af67bc355b9494025dc7b0a78fa80e3a2dbfeb51328851d6078198e9493651ae787ec0251f922ba30e9f51df62a6d72784cf3dd205393176dfa324a512bd94970a36dd34a514a86791f0eb36f0145b09ab64651b4a0313b299611a2a1c48891627598768a3114060ba4443486df51522a1ce88b30985c216f8e6ed178dd567b304a0d4cafba882a28342f17a9aa26ae58db630083d2c358fdf566c3f5d62a428567bc9ea8ce95caa0f35474b0bfa8f339a250ab4dfcf2083be8eefbc1055e18fe15370eecb260566d83ff06b211aaec43ca29b54ccd00f8815a2465ef0b46515cc7e41f3124f09efff739309ab58b29a1459a00bce5038e938c9678f72eb0e4ee5fdaae66d9f8573fc97fc42b4959f4bf8b61d78433e86b0335d6e9191c4d8bf487b3905c108cfd6ac24b0ceb7dcb7cf51f84d0ed687b95eaeb1c533c06f0d97023d92a70825837b59ba6cb7d4e56b0a87c203862ae8f315ba5925e8edefa679369a2202766151f16a965f9f81ece76cc070b55869e4db9784cf05c830b3242c8312"
        val keyId = "9f107644c1084526af3bc8098680b05499a2325a644e388fb4f970e058d19d46"
        val body = """{"organizationId":"local"}"""

        val (_, value) = Stamper(
            apiPublicKey = publicKey,
            apiPrivateKey = seed,
            algorithm = ApiKeyAlgorithm.ML_DSA_44,
        ).stamp(body)

        val root = Json.parseToJsonElement(String(decodeBase64Url(value))).jsonObject
        assertEquals(keyId, root["publicKey"]!!.jsonPrimitive.content)
        assertEquals("SIGNATURE_SCHEME_TK_API_ML_DSA_44", root["scheme"]!!.jsonPrimitive.content)

        val signature = decodeBase64Url(root["signature"]!!.jsonPrimitive.content)
        val verifier = MLDSASigner()
        verifier.init(false, MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_44, decodeHex(publicKey)))
        verifier.update(body.toByteArray(), 0, body.length)
        assertTrue(verifier.verifySignature(signature))
    }

    @Test
    fun ml_dsa_sign_is_rejected() {
        val keys = generateMlDsa44KeyPair()
        val stamper = Stamper(
            apiPublicKey = keys.publicKey,
            apiPrivateKey = keys.privateKey,
            algorithm = ApiKeyAlgorithm.ML_DSA_44,
        )

        val error = assertFailsWith<TurnkeyStamperError.FailedToSign> {
            stamper.sign(payload = "hello")
        }
        assertTrue(error.cause?.message?.contains("sign only supports P-256 API keys") == true)
    }
}

package com.turnkey.stamper

/**
 * API key algorithm used by [Stamper].
 *
 * P-256 is the default. ML-DSA-44 signs the raw request body.
 */
enum class ApiKeyAlgorithm {
    P256,
    ML_DSA_44,
}

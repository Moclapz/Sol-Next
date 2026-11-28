/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.open

/**
 * Runtime Integrity, Obfuscated Tag Masking & Anti-Tamper Utility.
 *
 * Keeps the public extension SDK (`SolExtensionSdk`) clean and approachable for developers and
 * AI assistants, while providing compile-time masked byte decoding and deterministic 64-bit
 * integrity seal helpers aligned with `rust/sol-kernel/src/shield.rs` for hardened release builds.
 */
object SolRuntimeShield {
    private const val SALT_A: Long = 0x517cc1b727220a95L
    private const val SALT_B: Long = -0x61c8864680b583ebL
    private const val MASK_SEED: Int = 0x5A

    /** Non-linear 64-bit mixer aligned with native `shield::opaque_mix64`. */
    fun opaqueMix64(input: Long): Long {
        var x = input xor SALT_A
        x *= -0x40a7b892e31b1a47L
        x = x xor (x ushr 30)
        x *= -0x6b2fb644ecceee15L
        x = x xor (x ushr 31)
        return x xor (x ushr 27)
    }

    /** Reversible XOR stream mask so sensitive static markers avoid plaintext DEX strings. */
    fun xorMaskBytes(data: ByteArray, nonce: Int): ByteArray {
        val out = ByteArray(data.size)
        var state = (nonce xor MASK_SEED) and 0xFF
        for (i in data.indices) {
            val k = (state + (i * 37)) and 0xFF
            out[i] = (data[i].toInt() xor k).toByte()
            state = (((state shl 3) or (state ushr 5)) and 0xFF) xor 0xA5
        }
        return out
    }

    /** Derives a deterministic opaque ABI seal bound to package name, version, and nonce. */
    fun deriveAbiSeal(packageName: String, abiVersion: Int, nonce: Long): Long {
        if (packageName.isBlank()) return 0L
        var acc = opaqueMix64(nonce xor (abiVersion.toLong() * SALT_B))
        val bytes = packageName.toByteArray(Charsets.UTF_8)
        for (i in bytes.indices) {
            val lane = ((bytes[i].toLong() and 0xFFL) shl ((i and 7) * 8)) xor (i.toLong() * SALT_A)
            acc = opaqueMix64(acc.rotateLeft(13) xor lane)
        }
        return acc
    }

    /** Constant-time 64-bit equality check to minimize timing leakage. */
    fun constantTimeEquals(a: Long, b: Long): Boolean {
        val diff = a xor b
        val collapsed = diff or -diff
        return (collapsed ushr 63) == 0L
    }

    /** Verifies a runtime integrity seal in constant time. */
    fun verifyIntegritySeal(
        packageName: String,
        abiVersion: Int,
        nonce: Long,
        candidateSeal: Long,
        expectedSeal: Long,
        nativeIntegrityOk: Boolean,
    ): Boolean {
        if (!nativeIntegrityOk || packageName.isBlank() || expectedSeal == 0L) return false
        val derived = deriveAbiSeal(packageName, abiVersion, nonce)
        return constantTimeEquals(
            opaqueMix64(candidateSeal xor derived),
            opaqueMix64(expectedSeal xor derived),
        )
    }
}

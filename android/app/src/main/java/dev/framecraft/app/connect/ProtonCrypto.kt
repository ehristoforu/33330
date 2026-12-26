package dev.framecraft.app.connect

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class ProtonClientKey(
    val privateKeyBase64: String,
    val publicKeyBase64: String,
    val pemPublicKey: String,
)

object ProtonCrypto {
    private val fieldPrime: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val a24: BigInteger = BigInteger.valueOf(121665)
    private val pemPrefix = "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEA"
    private val pemSuffix = "\n-----END PUBLIC KEY-----\n"

    fun generate(): ProtonClientKey {
        val seed = ByteArray(32)
        SecureRandom().nextBytes(seed)
        return derive(seed)
    }

    internal fun derive(seed: ByteArray): ProtonClientKey {
        require(seed.size == 32) { "seed: 32 bytes expected" }
        val digest = MessageDigest.getInstance("SHA-512").digest(seed)
        val scalarBytes = digest.copyOfRange(0, 32)
        scalarBytes[0] = (scalarBytes[0].toInt() and 248).toByte()
        scalarBytes[31] = ((scalarBytes[31].toInt() and 127) or 64).toByte()
        val scalar = fromLittleEndian(scalarBytes)
        val u = x25519Base(scalar)
        val y = u.subtract(BigInteger.ONE).mod(fieldPrime)
            .multiply(u.add(BigInteger.ONE).mod(fieldPrime).modInverse(fieldPrime))
            .mod(fieldPrime)
        val publicBytes = toLittleEndian(y, 32)
        if ((publicBytes[31].toInt() and 0x80) != 0) {
            publicBytes[31] = (publicBytes[31].toInt() and 0x7f).toByte()
        }
        val privateKey = Base64.getEncoder().encodeToString(scalarBytes)
        val publicKey = Base64.getEncoder().encodeToString(publicBytes)
        return ProtonClientKey(privateKey, publicKey, pemPrefix + publicKey + pemSuffix)
    }

    internal fun x25519Base(scalar: BigInteger): BigInteger {
        val x1 = BigInteger.valueOf(9)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val bit = scalar.shiftRight(t).and(BigInteger.ONE).toInt()
            swap = swap xor bit
            if (swap == 1) {
                val tx = x2
                x2 = x3
                x3 = tx
                val tz = z2
                z2 = z3
                z3 = tz
            }
            swap = bit
            val a = x2.add(z2).mod(fieldPrime)
            val aa = a.multiply(a).mod(fieldPrime)
            val b = x2.subtract(z2).mod(fieldPrime)
            val bb = b.multiply(b).mod(fieldPrime)
            val e = aa.subtract(bb).mod(fieldPrime)
            val c = x3.add(z3).mod(fieldPrime)
            val d = x3.subtract(z3).mod(fieldPrime)
            val da = d.multiply(a).mod(fieldPrime)
            val cb = c.multiply(b).mod(fieldPrime)
            val sum = da.add(cb).mod(fieldPrime)
            val diff = da.subtract(cb).mod(fieldPrime)
            x3 = sum.multiply(sum).mod(fieldPrime)
            z3 = x1.multiply(diff.multiply(diff).mod(fieldPrime)).mod(fieldPrime)
            x2 = aa.multiply(bb).mod(fieldPrime)
            z2 = e.multiply(aa.add(a24.multiply(e))).mod(fieldPrime)
        }
        if (swap == 1) {
            val tx = x2
            x2 = x3
            x3 = tx
            val tz = z2
            z2 = z3
            z3 = tz
        }
        return x2.multiply(z2.modInverse(fieldPrime)).mod(fieldPrime)
    }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size)
        for (i in bytes.indices) reversed[bytes.size - 1 - i] = bytes[i]
        return BigInteger(1, reversed)
    }

    private fun toLittleEndian(value: BigInteger, size: Int): ByteArray {
        val bigEndian = value.toByteArray()
        val out = ByteArray(size)
        val count = minOf(bigEndian.size, size)
        for (i in 0 until count) out[i] = bigEndian[bigEndian.size - 1 - i]
        return out
    }
}

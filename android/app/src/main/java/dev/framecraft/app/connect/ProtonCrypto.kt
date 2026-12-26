package dev.framecraft.app.connect

import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class ProtonClientKey(
    val privateKeyBase64: String,
    val publicKeyBase64: String,
    val pemPublicKey: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("privateKeyBase64", privateKeyBase64)
        .put("publicKeyBase64", publicKeyBase64)
        .put("pemPublicKey", pemPublicKey)

    companion object {
        fun fromJson(raw: String?): ProtonClientKey? = runCatching {
            if (raw.isNullOrBlank()) return null
            val o = JSONObject(raw)
            ProtonClientKey(
                privateKeyBase64 = o.optString("privateKeyBase64", ""),
                publicKeyBase64 = o.optString("publicKeyBase64", ""),
                pemPublicKey = o.optString("pemPublicKey", ""),
            ).takeIf { it.privateKeyBase64.isNotBlank() && it.pemPublicKey.isNotBlank() }
        }.getOrNull()
    }
}

object ProtonCrypto {
    private val fieldPrime: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val zero: BigInteger = BigInteger.ZERO
    private val one: BigInteger = BigInteger.ONE
    private val edwardsD: BigInteger = BigInteger.valueOf(-121665).mod(fieldPrime)
        .multiply(BigInteger.valueOf(121666).modInverse(fieldPrime)).mod(fieldPrime)
    private val sqrtMinusOne: BigInteger = BigInteger.valueOf(2).modPow(fieldPrime.subtract(one).shiftRight(2), fieldPrime)
    private val baseY: BigInteger = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(fieldPrime)).mod(fieldPrime)
    private val baseX: BigInteger = recoverX(baseY, false)
    private val pemPrefix = "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEA"
    private val pemSuffix = "\n-----END PUBLIC KEY-----\n"

    private data class EdPoint(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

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
        val publicBytes = edwardsPublic(fromLittleEndian(scalarBytes))
        val privateKey = Base64.getEncoder().encodeToString(scalarBytes)
        val publicKey = Base64.getEncoder().encodeToString(publicBytes)
        return ProtonClientKey(privateKey, publicKey, pemPrefix + publicKey + pemSuffix)
    }

    private fun edwardsPublic(scalar: BigInteger): ByteArray {
        val base = EdPoint(baseX, baseY, one, baseX.multiply(baseY).mod(fieldPrime))
        var result = EdPoint(zero, one, one, zero)
        var addend = base
        var remaining = scalar
        while (remaining.signum() > 0) {
            if (remaining.testBit(0)) result = add(result, addend)
            addend = add(addend, addend)
            remaining = remaining.shiftRight(1)
        }
        val zInv = result.z.modInverse(fieldPrime)
        val x = result.x.multiply(zInv).mod(fieldPrime)
        val y = result.y.multiply(zInv).mod(fieldPrime)
        val encoded = toLittleEndian(y, 32)
        if (x.testBit(0)) encoded[31] = (encoded[31].toInt() or 0x80).toByte()
        return encoded
    }

    private fun add(first: EdPoint, second: EdPoint): EdPoint {
        val a = first.y.subtract(first.x).multiply(second.y.subtract(second.x)).mod(fieldPrime)
        val b = first.y.add(first.x).multiply(second.y.add(second.x)).mod(fieldPrime)
        val c = first.t.multiply(second.t).multiply(edwardsD).shiftLeft(1).mod(fieldPrime)
        val d = first.z.multiply(second.z).shiftLeft(1).mod(fieldPrime)
        val e = b.subtract(a).mod(fieldPrime)
        val f = d.subtract(c).mod(fieldPrime)
        val g = d.add(c).mod(fieldPrime)
        val h = b.add(a).mod(fieldPrime)
        return EdPoint(
            e.multiply(f).mod(fieldPrime),
            g.multiply(h).mod(fieldPrime),
            f.multiply(g).mod(fieldPrime),
            e.multiply(h).mod(fieldPrime),
        )
    }

    private fun recoverX(y: BigInteger, odd: Boolean): BigInteger {
        val y2 = y.multiply(y).mod(fieldPrime)
        val numerator = y2.subtract(one).mod(fieldPrime)
        val denominator = edwardsD.multiply(y2).add(one).mod(fieldPrime)
        val x2 = numerator.multiply(denominator.modInverse(fieldPrime)).mod(fieldPrime)
        var x = x2.modPow(fieldPrime.add(BigInteger.valueOf(3)).shiftRight(3), fieldPrime)
        if (x.multiply(x).mod(fieldPrime) != x2) x = x.multiply(sqrtMinusOne).mod(fieldPrime)
        if (x.testBit(0) != odd) x = fieldPrime.subtract(x).mod(fieldPrime)
        return x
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

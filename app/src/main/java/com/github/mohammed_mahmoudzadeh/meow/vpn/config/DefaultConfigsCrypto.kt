package com.github.mohammed_mahmoudzadeh.meow.vpn.config

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reads the encrypted default configs produced by `tools/configs/meow_crypt.py`.
 *
 * Layout ("MEOWENC1", big-endian):
 *
 *     magic (8) | key id (4) | block length (2) | block | nonce (12) | AES-GCM ciphertext + tag
 *
 * `block` is `aesKey (32) || sha256(magic || keyId || nonce || ciphertext) (32)` after the RSA
 * *private* key operation with PKCS#1 v1.5 type-1 padding, so it is opened with the *public* key.
 * Only the owner of the private key can create a file that passes this check, and any change to
 * the file is detected.
 *
 * This gives authenticity and integrity, not secrecy: the public key ships with the app, so
 * whoever has the app can read the content.
 *
 * The RSA step is done with [BigInteger] instead of `Cipher("RSA/ECB/PKCS1Padding")` because
 * public-key decryption is a non-standard use of that API and providers differ between devices.
 */
object DefaultConfigsCrypto {
    const val ENCRYPTED_ASSET = "default_configs.enc"
    const val PUBLIC_KEY_ASSET = "defaults_public_key.pem"

    private val MAGIC = "MEOWENC1".toByteArray(Charsets.US_ASCII)
    private const val KEY_ID_LEN = 4
    private const val NONCE_LEN = 12
    private const val GCM_TAG_BYTES = 16
    private const val AES_KEY_LEN = 32
    private const val DIGEST_LEN = 32

    class DecryptException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** @throws DecryptException if the file is malformed, modified or made with another key. */
    fun decrypt(file: ByteArray, publicKeyPem: String): ByteArray {
        val (publicKey, keyDer) = parsePublicKey(publicKeyPem)
        val expectedKeyId = sha256(keyDer).copyOf(KEY_ID_LEN)

        val reader = Reader(file)
        if (!reader.take(MAGIC.size).contentEquals(MAGIC)) {
            throw DecryptException("Not a Meow encrypted file")
        }
        val keyId = reader.take(KEY_ID_LEN)
        if (!MessageDigest.isEqual(keyId, expectedKeyId)) {
            throw DecryptException("File was encrypted with a different key")
        }
        val block = reader.take(reader.takeUnsignedShort())
        val nonce = reader.take(NONCE_LEN)
        val ciphertext = reader.rest()
        if (ciphertext.size < GCM_TAG_BYTES) throw DecryptException("File is truncated")

        val payload = unpadType1(recoverBlock(publicKey, block))
        if (payload.size != AES_KEY_LEN + DIGEST_LEN) throw DecryptException("Bad key block")
        val aesKey = payload.copyOfRange(0, AES_KEY_LEN)
        val expectedDigest = payload.copyOfRange(AES_KEY_LEN, payload.size)

        val actualDigest = sha256(MAGIC + keyId + nonce + ciphertext)
        if (!MessageDigest.isEqual(actualDigest, expectedDigest)) {
            throw DecryptException("File was modified")
        }

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BYTES * 8, nonce))
            cipher.updateAAD(MAGIC + keyId)
            cipher.doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            throw DecryptException("Authentication failed", e)
        }
    }

    private fun parsePublicKey(pem: String): Pair<RSAPublicKey, ByteArray> {
        try {
            val base64 = pem.lineSequence()
                .filterNot { it.startsWith("-----") }
                .joinToString("") { it.trim() }
            val der = Base64.getDecoder().decode(base64)
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
            return Pair(key as RSAPublicKey, der)
        } catch (e: Exception) {
            throw DecryptException("Invalid public key", e)
        }
    }

    /** RSA public operation: block^e mod n, as a fixed-length big-endian array. */
    private fun recoverBlock(key: RSAPublicKey, block: ByteArray): ByteArray {
        val n = key.modulus
        val k = (n.bitLength() + 7) / 8
        if (block.size != k) throw DecryptException("Bad key block size")
        val c = BigInteger(1, block)
        if (c >= n) throw DecryptException("Bad key block")

        val raw = c.modPow(key.publicExponent, n).toByteArray()
        val out = ByteArray(k)
        // toByteArray() may add a leading sign byte or drop leading zeros.
        val copy = minOf(raw.size, k)
        System.arraycopy(raw, raw.size - copy, out, k - copy, copy)
        return out
    }

    /** Strips `00 01 FF..FF 00` and returns what follows. */
    private fun unpadType1(em: ByteArray): ByteArray {
        if (em.size < 11 || em[0] != 0.toByte() || em[1] != 1.toByte()) {
            throw DecryptException("Bad padding")
        }
        var i = 2
        while (i < em.size && em[i] == 0xFF.toByte()) i++
        if (i < 10 || i >= em.size || em[i] != 0.toByte()) throw DecryptException("Bad padding")
        return em.copyOfRange(i + 1, em.size)
    }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private class Reader(private val data: ByteArray) {
        private var pos = 0

        fun take(length: Int): ByteArray {
            if (length < 0 || length > data.size - pos) throw DecryptException("File is truncated")
            val out = data.copyOfRange(pos, pos + length)
            pos += length
            return out
        }

        fun takeUnsignedShort(): Int {
            val b = take(2)
            return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
        }

        fun rest(): ByteArray = take(data.size - pos)
    }
}

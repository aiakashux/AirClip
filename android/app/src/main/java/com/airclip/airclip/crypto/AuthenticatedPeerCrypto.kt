package com.airclip.airclip.crypto

import com.goterl.lazysodium.interfaces.Box
import java.security.SecureRandom
import java.util.Base64

/** Authenticated X25519 crypto_box frames using the keys pinned at pairing. */
object AuthenticatedPeerCrypto {
    const val VERSION = "2"
    private const val CHALLENGE_BYTES = 32
    private val random = SecureRandom()

    fun challenge(): String = Base64.getEncoder().encodeToString(ByteArray(CHALLENGE_BYTES).also(random::nextBytes))

    fun validChallenge(value: String): Boolean = runCatching {
        Base64.getDecoder().decode(value).size == CHALLENGE_BYTES
    }.getOrDefault(false)

    fun transcript(
        role: String,
        clientId: String,
        serverId: String,
        airclipId: String,
        clientChallenge: String,
        serverChallenge: String,
    ): String = listOf("airclip-auth-v2", role, clientId, serverId, airclipId,
        clientChallenge, serverChallenge).joinToString("") {
        "${it.toByteArray(Charsets.UTF_8).size}:$it"
    }

    fun seal(text: String, peerPublicKey: ByteArray, ownSecretKey: ByteArray): String {
        require(peerPublicKey.size == Box.PUBLICKEYBYTES && ownSecretKey.size == Box.SECRETKEYBYTES)
        val plaintext = text.toByteArray(Charsets.UTF_8)
        val nonce = ByteArray(Box.NONCEBYTES).also(random::nextBytes)
        val ciphertext = ByteArray(plaintext.size + Box.MACBYTES)
        check(Sodium.ls.cryptoBoxEasy(ciphertext, plaintext, plaintext.size.toLong(), nonce,
            peerPublicKey, ownSecretKey))
        return Base64.getEncoder().encodeToString(nonce + ciphertext)
    }

    fun open(box: String, peerPublicKey: ByteArray, ownSecretKey: ByteArray): String? = runCatching {
        require(peerPublicKey.size == Box.PUBLICKEYBYTES && ownSecretKey.size == Box.SECRETKEYBYTES)
        val frame = Base64.getDecoder().decode(box)
        require(frame.size >= Box.NONCEBYTES + Box.MACBYTES)
        val nonce = frame.copyOfRange(0, Box.NONCEBYTES)
        val ciphertext = frame.copyOfRange(Box.NONCEBYTES, frame.size)
        val plaintext = ByteArray(ciphertext.size - Box.MACBYTES)
        check(Sodium.ls.cryptoBoxOpenEasy(plaintext, ciphertext, ciphertext.size.toLong(), nonce,
            peerPublicKey, ownSecretKey))
        String(plaintext, Charsets.UTF_8)
    }.getOrNull()

    fun verify(box: String, expected: String, peerPublicKey: ByteArray, ownSecretKey: ByteArray): Boolean =
        open(box, peerPublicKey, ownSecretKey) == expected

    fun publicKey(value: String): ByteArray? = runCatching {
        Base64.getDecoder().decode(value).takeIf { it.size == Box.PUBLICKEYBYTES }
    }.getOrNull()
}

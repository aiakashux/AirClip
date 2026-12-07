package com.airclip.airclip.lan

import com.airclip.airclip.crypto.AuthenticatedPeerCrypto
import com.google.gson.Gson

/** One WebSocket session. Counter checks reject replays and reordered frames. */
class SecurePeerChannel(
    private val sessionId: String,
    private val peerPublicKey: ByteArray,
    private val ownSecretKey: ByteArray,
    private val seal: (String, ByteArray, ByteArray) -> String = AuthenticatedPeerCrypto::seal,
    private val open: (String, ByteArray, ByteArray) -> String? = AuthenticatedPeerCrypto::open,
) {
    private data class Outer(val type: String?, val box: String?)
    private data class Inner(val sid: String?, val seq: String?, val body: String?)
    private val gson = Gson()
    private var sent = 0L
    private var received = 0L

    @Synchronized fun encode(payloadJson: String): String {
        check(sent < Long.MAX_VALUE)
        val next = sent + 1
        val inner = gson.toJson(Inner(sessionId, next.toString(), payloadJson))
        val box = seal(inner, peerPublicKey, ownSecretKey)
        sent = next
        return gson.toJson(Outer("secure", box))
    }

    @Synchronized fun decode(frameJson: String): String? = runCatching {
        val outer = gson.fromJson(frameJson, Outer::class.java)
        if (outer?.type != "secure" || outer.box == null || received == Long.MAX_VALUE) return null
        val plaintext = open(outer.box, peerPublicKey, ownSecretKey)
            ?: return null
        val inner = gson.fromJson(plaintext, Inner::class.java)
        if (inner?.sid != sessionId || inner.seq != (received + 1).toString() || inner.body == null) return null
        received++
        inner.body
    }.getOrNull()
}

package com.airclip.airclip.lan

import com.airclip.airclip.crypto.AuthenticatedPeerCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AuthenticatedPeerCryptoTest {
    @Test fun `transcript binds role identities and both challenges`() {
        val initial = AuthenticatedPeerCrypto.transcript("client", "alice", "bob", "space", "one", "")
        val finish = AuthenticatedPeerCrypto.transcript("finish", "alice", "bob", "space", "one", "two")
        assertEquals("15:airclip-auth-v26:client5:alice3:bob5:space3:one0:", initial)
        org.junit.Assert.assertNotEquals(initial, finish)
        org.junit.Assert.assertNotEquals(finish,
            AuthenticatedPeerCrypto.transcript("finish", "alice", "bob", "space", "one", "other"))
    }

    @Test fun `frames reject replay tampering and another session`() {
        val fakeSeal: (String, ByteArray, ByteArray) -> String = { text, _, _ ->
            Base64.getEncoder().encodeToString(text.toByteArray())
        }
        val fakeOpen: (String, ByteArray, ByteArray) -> String? = { box, _, _ ->
            runCatching { String(Base64.getDecoder().decode(box)) }.getOrNull()
        }
        fun channel(id: String) = SecurePeerChannel(id, ByteArray(32), ByteArray(32), fakeSeal, fakeOpen)
        val sender = channel("first:second")
        val receiver = channel("first:second")
        val first = sender.encode("{\"type\":\"history_clear\",\"through_ms\":\"1\"}")
        assertEquals("{\"type\":\"history_clear\",\"through_ms\":\"1\"}", receiver.decode(first))
        assertNull(receiver.decode(first))
        assertNull(channel("other:session").decode(first))
        assertNull(receiver.decode(first.replace("secure", "unsafe")))
        assertEquals("{\"type\":\"heartbeat\"}", receiver.decode(sender.encode("{\"type\":\"heartbeat\"}")))
    }

    @Test fun `concurrent peer sends stay in sequence order`() {
        val fakeSeal: (String, ByteArray, ByteArray) -> String = { text, _, _ ->
            Base64.getEncoder().encodeToString(text.toByteArray())
        }
        val fakeOpen: (String, ByteArray, ByteArray) -> String? = { box, _, _ ->
            runCatching { String(Base64.getDecoder().decode(box)) }.getOrNull()
        }
        val sender = SecurePeerChannel("session", ByteArray(32), ByteArray(32), fakeSeal, fakeOpen)
        val receiver = SecurePeerChannel("session", ByteArray(32), ByteArray(32), fakeSeal, fakeOpen)
        val frames = Collections.synchronizedList(mutableListOf<String>())
        val peer = Peer("device", publicKey = "key", isIncoming = true,
            sendFn = { payload ->
                val frame = sender.encode(payload)
                Thread.sleep(2)
                frames.add(frame)
            }, closeFn = {})
        val pool = Executors.newFixedThreadPool(8)
        repeat(48) { pool.submit { peer.send("{\"type\":\"heartbeat\"}") } }
        pool.shutdown()
        org.junit.Assert.assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals(48, frames.size)
        frames.forEach { assertEquals("{\"type\":\"heartbeat\"}", receiver.decode(it)) }
    }
}

package com.airclip.airclip.lan

import android.content.Context
import android.util.Log
import com.airclip.airclip.PairedDevice
import com.airclip.airclip.AirclipIdentity
import com.airclip.airclip.crypto.KeyManager
import com.airclip.airclip.crypto.AuthenticatedPeerCrypto
import com.airclip.airclip.device.DeviceRemovalNotice
import com.airclip.airclip.device.WifiNetworkName
import com.airclip.airclip.pairing.PairingSession
import com.airclip.airclip.pairing.PairingCompletionPolicy
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.lang.Exception
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

private const val TAG  = "LanServer"
private const val PORT = 7878

/**
 * LAN WebSocket server — listens on port 7878, handles pairing and v2 authenticated sync.
 *
 *   1. auth        — paired-key challenge/response authentication for sync
 *   2. pair_request — incoming pairing from an existing Airclip space member
 *   3. pair_probe  — code-only lookup (responds with device info if code matches)
 *
 * Auth wire format (sync): auth → auth_ok → auth_finish, each with protocol "2".
 * Subsequent messages are authenticated, encrypted "secure" frames.
 *
 * Pair wire format:
 *   Client → Server: {"type":"pair_request","code":"123456","device_id":"...","device_name":"...",
 *                      "public_key":"...","airclip_id":"..."}
 *   Server → Client: {"type":"pair_ok","airclip_id":"...","all_devices":[...]}
 *   or               {"type":"pair_reject","reason":"..."}
 *
 *   Client → Server: {"type":"pair_probe","code":"123456"}
 *   Server → Client: {"type":"pair_info","device_id":"...","device_name":"...","public_key":"..."}
 *   or               {"type":"pair_reject","reason":"invalid_code"}
 */
object LanServer {

    private var server: AirclipServer? = null
    private val gson = Gson()

    /** Callback invoked on successful inbound pairing so ViewModel can update state. */
    var onPairSuccess: (() -> Unit)? = null

    @Synchronized
    fun start(context: Context, keyManager: KeyManager) {
        if (server != null) {
            Log.d(TAG, "LAN server already running on port $PORT")
            return
        }

        runCatching {
            server = AirclipServer(context.applicationContext, keyManager).also {
                it.setReuseAddr(true)
                it.start()
            }
            LanRuntimeDiagnostics.clear()
            Log.d(TAG, "LAN server started on port $PORT")
        }.onFailure {
            server = null
            LanRuntimeDiagnostics.serverFailed(it.message ?: it.javaClass.simpleName)
            Log.w(TAG, "LAN server start failed: ${it.message}")
        }
    }

    @Synchronized
    fun stop() {
        val running = server ?: return
        server = null
        runCatching { running.stop(1_000) }
            .onFailure { Log.w(TAG, "LAN server stop failed: ${it.message}") }
            .onSuccess { Log.d(TAG, "LAN server stopped") }
    }

    // ──────────────────────────────────────────────────────────────────────────

    private class AirclipServer(
        private val context: Context,
        private val km: KeyManager,
    ) : WebSocketServer(InetSocketAddress(PORT)) {

        private data class ConnectionPeer(val deviceId: String, val connectionId: String, val channel: SecurePeerChannel)
        private data class PendingAuth(
            val deviceId: String, val publicKey: String, val deviceName: String,
            val platform: String, val ssid: String?, val clientChallenge: String,
            val serverChallenge: String, val startedAt: Long,
        )

        private val connToPeer = ConcurrentHashMap<WebSocket, ConnectionPeer>()
        private val pendingAuth = ConcurrentHashMap<WebSocket, PendingAuth>()
        private val scope = CoroutineScope(Dispatchers.IO)

        override fun onStart()  {
            LanRuntimeDiagnostics.clear()
            Log.d(TAG, "WS server listening on :$PORT")
        }

        override fun onOpen(conn: WebSocket, hs: ClientHandshake) {
            Log.d(TAG, "Incoming WS from ${conn.remoteSocketAddress}")
        }

        override fun onMessage(conn: WebSocket, message: String) {
            if (!com.airclip.airclip.HistoryTransferPolicy.canParseMessage(message.length)) {
                Log.w(TAG, "Closing oversized peer message (${message.length} chars)")
                conn.close(1009, "message too large")
                return
            }
            val authenticated = connToPeer[conn]
            if (authenticated == null) {
                handleInitial(conn, message)
            } else {
                val payload = authenticated.channel.decode(message)
                if (payload == null) {
                    conn.close(1002, "invalid secure frame")
                    return
                }
                handleMessage(conn, authenticated.deviceId, payload)
            }
        }

        private fun handleInitial(conn: WebSocket, message: String) {
            try {
                @Suppress("UNCHECKED_CAST")
                val msg = gson.fromJson(message, Map::class.java) as? Map<String, String>
                    ?: return conn.close()

                when (msg["type"]) {
                    "auth"         -> handleAuth(conn, msg)
                    "auth_finish"  -> handleAuthFinish(conn, msg)
                    "pair_request" -> handlePairRequest(conn, msg)
                    "pair_probe"   -> handlePairProbe(conn, msg)
                    else           -> {
                        Log.w(TAG, "Unknown initial message type: ${msg["type"]}")
                        conn.close()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "handleInitial error: ${e.message}")
                runCatching { conn.close() }
            }
        }

        // ── Sync auth ─────────────────────────────────────────────────────────

        private fun handleAuth(conn: WebSocket, msg: Map<String, String>) {
            if (pendingAuth.containsKey(conn)) return conn.close()
            if (msg["protocol"] != AuthenticatedPeerCrypto.VERSION) return conn.close()
            val peerId     = msg["device_id"]  ?: return reject(conn, "missing device_id")
            val peerAirclipId = msg["airclip_id"]    ?: return reject(conn, "missing airclip_id")
            val peerPubKey = msg["public_key"] ?: return reject(conn, "missing public_key")
            val challenge = msg["challenge"] ?: return conn.close()
            val proof = msg["proof"] ?: return conn.close()

            val isTrusted = PeerManager.isTrusted(peerAirclipId, peerId) &&
                matchesPairedKey(AirclipIdentity.pairedDevices[peerId]?.publicKey, peerPubKey)
            if (!PairingCompletionPolicy.shouldAcceptAuth(isTrusted, PairingSession.current != null)) {
                Log.w(TAG, "Auth rejected: untrusted peer ${peerId.take(8)}")
                conn.close()
                return
            }

            val myId  = AirclipIdentity.deviceId  ?: return conn.close()
            val myAirclipId = AirclipIdentity.airClipId ?: return conn.close()
            val myKey = km.getPublicKeyBase64()
            val peerKeyBytes = AuthenticatedPeerCrypto.publicKey(peerPubKey) ?: return conn.close()
            if (!AuthenticatedPeerCrypto.validChallenge(challenge) ||
                !AuthenticatedPeerCrypto.verify(proof, AuthenticatedPeerCrypto.transcript(
                    "client", peerId, myId, myAirclipId, challenge, ""
                ), peerKeyBytes, km.getPrivateKeyBytes())) return conn.close()

            val serverChallenge = AuthenticatedPeerCrypto.challenge()
            val serverProof = AuthenticatedPeerCrypto.seal(
                AuthenticatedPeerCrypto.transcript("server", peerId, myId, myAirclipId,
                    challenge, serverChallenge), peerKeyBytes, km.getPrivateKeyBytes()
            )
            val paired = AirclipIdentity.pairedDevices[peerId]
            val pending = PendingAuth(peerId, peerPubKey, paired?.deviceName ?: "",
                paired?.platform ?: "", paired?.wifiNetwork, challenge, serverChallenge,
                android.os.SystemClock.elapsedRealtime())
            pendingAuth[conn] = pending
            scope.launch {
                delay(10_000)
                if (pendingAuth.remove(conn, pending)) conn.close(1002, "auth timeout")
            }

            val auth = mutableMapOf(
                "type"       to "auth_ok",
                "protocol"   to AuthenticatedPeerCrypto.VERSION,
                "device_id"  to myId,
                "public_key" to myKey,
                "device_name" to AirclipIdentity.deviceName,
                "platform" to "android",
                "challenge" to serverChallenge,
                "proof" to serverProof,
            )
            WifiNetworkName.current(context).name?.let { auth["ssid"] = it }
            conn.send(gson.toJson(auth))
        }

        private fun handleAuthFinish(conn: WebSocket, msg: Map<String, String>) {
            val pending = pendingAuth.remove(conn) ?: return conn.close()
            val myId = AirclipIdentity.deviceId ?: return conn.close()
            val myAirclipId = AirclipIdentity.airClipId ?: return conn.close()
            val proof = msg["proof"] ?: return conn.close()
            val peerKeyBytes = AuthenticatedPeerCrypto.publicKey(pending.publicKey) ?: return conn.close()
            if (msg["protocol"] != AuthenticatedPeerCrypto.VERSION ||
                android.os.SystemClock.elapsedRealtime() - pending.startedAt > 10_000 ||
                !matchesPairedKey(AirclipIdentity.pairedDevices[pending.deviceId]?.publicKey, pending.publicKey) ||
                !AuthenticatedPeerCrypto.verify(proof, AuthenticatedPeerCrypto.transcript(
                    "finish", pending.deviceId, myId, myAirclipId,
                    pending.clientChallenge, pending.serverChallenge
                ), peerKeyBytes, km.getPrivateKeyBytes())) return conn.close()

            val channel = SecurePeerChannel(
                "${pending.clientChallenge}:${pending.serverChallenge}", peerKeyBytes,
                km.getPrivateKeyBytes()
            )
            val connectionId = java.util.UUID.randomUUID().toString()
            connToPeer[conn] = ConnectionPeer(pending.deviceId, connectionId, channel)

            PeerManager.registerPeer(Peer(
                deviceId   = pending.deviceId,
                deviceName = pending.deviceName,
                publicKey  = pending.publicKey,
                platform   = pending.platform,
                wifiNetwork = pending.ssid,
                isIncoming = true,
                connectionId = connectionId,
                sendFn     = { conn.send(channel.encode(it)) },
                closeFn    = { conn.close() },
            ))
            Log.d(TAG, "Peer authenticated: ${pending.deviceId.take(8)}")
        }

        // ── Pairing: existing device pairs a new device ───────────────────────

        private fun handlePairRequest(conn: WebSocket, msg: Map<String, String>) {
            val code        = msg["code"]        ?: return reject(conn, "missing code")
            val peerId      = msg["device_id"]   ?: return reject(conn, "missing device_id")
            val peerName    = msg["device_name"] ?: return reject(conn, "missing device_name")
            val peerPubKey  = msg["public_key"]  ?: return reject(conn, "missing public_key")
            val peerAirclipId  = msg["airclip_id"]     ?: return reject(conn, "missing airclip_id")

            // Verify the OTP
            if (!PairingSession.verifyCode(code)) {
                Log.w(TAG, "pair_request: invalid code from ${peerId.take(8)}")
                return reject(conn, "invalid_code")
            }

            // Existing device presents its airclip_id; must match ours if we already have one
            val myAirclipId = AirclipIdentity.airClipId
            if (myAirclipId != null && myAirclipId != peerAirclipId) {
                Log.w(TAG, "pair_request: airclip_id mismatch from ${peerId.take(8)}")
                return reject(conn, "airclip_id_mismatch")
            }

            Log.d(TAG, "pair_request accepted from ${peerId.take(8)}")

            // Gather our current trusted device list to hand to the new member
            val allDevices = AirclipIdentity.pairedDevices.values
                .filter { it.deviceId != peerId }
                .map { d ->
                mapOf(
                    "device_id"   to d.deviceId,
                    "device_name" to d.deviceName,
                    "public_key"  to d.publicKey,
                    "platform"    to d.platform,
                )
            }.toMutableList()

            val myId = AirclipIdentity.deviceId
            if (myId != null && allDevices.none { it["device_id"] == myId }) {
                allDevices += mapOf(
                    "device_id" to myId,
                    "device_name" to AirclipIdentity.deviceName,
                    "public_key" to km.getPublicKeyBase64(),
                    "platform" to "android",
                )
            }

            conn.send(gson.toJson(mapOf(
                "type"        to "pair_ok",
                "airclip_id"     to peerAirclipId,
                "space_name"  to AirclipIdentity.spaceName,
                "all_devices" to allDevices,
            )))

            // Notify ViewModel so it can persist the pairing result
            scope.launch {
                dispatchPairAccepted(peerAirclipId, msg["space_name"], peerId, peerName, peerPubKey)
            }

            conn.close()
        }

        // ── Pairing: probe by code (for manual code entry) ────────────────────

        private fun handlePairProbe(conn: WebSocket, msg: Map<String, String>) {
            val code = msg["code"] ?: return reject(conn, "missing code")

            if (!PairingSession.verifyCode(code)) {
                conn.send(gson.toJson(mapOf("type" to "pair_reject", "reason" to "invalid_code")))
                conn.close()
                return
            }

            // Respond with our identity so the initiator can connect for a full pair_request
            val myId   = AirclipIdentity.deviceId  ?: return conn.close()
            val myName = AirclipIdentity.deviceName
            val myKey  = km.getPublicKeyBase64()
            val myAirclipId = AirclipIdentity.airClipId ?: return conn.close()

            conn.send(gson.toJson(mapOf(
                "type"        to "pair_info",
                "device_id"   to myId,
                "device_name" to myName,
                "public_key"  to myKey,
                "airclip_id"  to myAirclipId,
                "space_name"  to AirclipIdentity.spaceName,
            )))
            conn.close()
        }

        // ── Clip messages (after auth) ────────────────────────────────────────

        private fun handleMessage(conn: WebSocket, fromId: String, message: String) {
            try {
                @Suppress("UNCHECKED_CAST")
                val msg = gson.fromJson(message, Map::class.java) as? Map<String, String>
                    ?: return
                when (msg["type"]) {
                    "clip", "file_clip" -> {
                        val ciphertext = msg["ciphertext"] ?: return
                        val nonce      = msg["nonce"]      ?: return
                        val timestampMs = msg["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
                        val messageId = msg["msg_id"] ?: java.util.UUID.randomUUID().toString()
                        PeerManager.dispatchInboundClip(
                            ciphertext,
                            nonce,
                            msg["from_device_id"] ?: fromId,
                            timestampMs,
                            messageId,
                        )
                    }
                    "history_clip", "history_file_clip" -> {
                        val ciphertext   = msg["ciphertext"]         ?: return
                        val nonce        = msg["nonce"]              ?: return
                        val ts           = msg["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
                        val msgId        = msg["msg_id"]             ?: return
                        val fromDeviceId = msg["from_device_id"]     ?: fromId
                        PeerManager.dispatchHistoryClip(ciphertext, nonce, ts, msgId, fromDeviceId)
                    }
                    "history_delete" -> PeerManager.dispatchHistoryDelete(
                        msg["msg_id"] ?: "legacy",
                        msg["from_device_id"] ?: fromId,
                        msg["ts"]?.toLongOrNull() ?: Long.MIN_VALUE,
                    )
                    "history_clear" -> msg["through_ms"]?.toLongOrNull()?.let(PeerManager::dispatchHistoryClear)
                    "history_request" -> PeerManager.dispatchHistoryRequest(fromId)
                    "file_request", "file_chunk" -> PeerManager.dispatchFileMessage(fromId, msg)
                    "heartbeat" -> {
                        PeerManager.markPeerSeen(fromId, msg["ssid"])
                        val ack = mutableMapOf(
                            "type" to "heartbeat_ack",
                            "ts" to System.currentTimeMillis().toString(),
                        )
                        WifiNetworkName.current(context).name?.let { ack["ssid"] = it }
                        conn.send(gson.toJson(ack))
                    }
                    "heartbeat_ack" -> {
                        PeerManager.markPeerHeartbeatAck(fromId, msg["ssid"])
                    }
                    "app_activity" -> {
                        val ts = msg["ts"]?.toLongOrNull() ?: System.currentTimeMillis()
                        PeerManager.markPeerActivity(fromId, ts)
                    }
                    DeviceRemovalNotice.TYPE -> {
                        if (DeviceRemovalNotice.targetsCurrentDevice(msg, AirclipIdentity.deviceId)) {
                            PeerManager.dispatchRemovedFromNetwork()
                            conn.close(1000, "removed")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "handleMessage error from ${fromId.take(8)}: ${e.message}")
            }
        }

        // ── Helpers ───────────────────────────────────────────────────────────

        private fun reject(conn: WebSocket, reason: String) {
            conn.send(gson.toJson(mapOf("type" to "pair_reject", "reason" to reason)))
            conn.close()
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            pendingAuth.remove(conn)
            connToPeer.remove(conn)?.let { peer ->
                PeerManager.onPeerDisconnected(peer.deviceId, peer.connectionId)
                Log.d(TAG, "Peer disconnected: ${peer.deviceId.take(8)} code=$code")
            }
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn == null) {
                LanRuntimeDiagnostics.serverFailed(ex.message ?: ex.javaClass.simpleName)
            }
            Log.w(TAG, "WS error (conn=${conn?.remoteSocketAddress}): ${ex.message}")
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Pairing result — called from server scope, routes to ViewModel via callback
    // ──────────────────────────────────────────────────────────────────────────

    /** Set by ViewModel to persist pairing result. Called when a pair_request is accepted. */
    var onPairAccepted: (suspend (airClipId: String, spaceName: String?, deviceId: String, deviceName: String, publicKey: String) -> Unit)? = null

    private suspend fun dispatchPairAccepted(airClipId: String, spaceName: String?, deviceId: String, deviceName: String, publicKey: String) {
        onPairAccepted?.invoke(airClipId, spaceName, deviceId, deviceName, publicKey)
        onPairSuccess?.invoke()
    }
}

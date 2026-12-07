package com.airclip.airclip.lan

import android.util.Log
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.gson.Gson
import com.airclip.airclip.AirclipIdentity
import com.airclip.airclip.crypto.SealedBox
import com.airclip.airclip.device.DeviceRemovalNotice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "PeerManager"

internal object PeerHeartbeatPolicy {
    const val TIMEOUT_MS = 45_000L

    fun hasTimedOut(lastAckMs: Long, nowMs: Long): Boolean =
        nowMs - lastAckMs >= TIMEOUT_MS
}

internal fun isTrustedPeer(
    theirAirclipId: String,
    ourAirclipId: String?,
    deviceId: String,
    pairedDeviceIds: Set<String>,
): Boolean = theirAirclipId == ourAirclipId && deviceId in pairedDeviceIds

// Pin reconnect encryption keys to pairing records. Handshake proofs establish possession.
internal fun matchesPairedKey(expected: String?, presented: String): Boolean =
    !expected.isNullOrEmpty() && expected == presented

/**
 * One authenticated LAN peer — either an incoming (server-role) or outgoing (client-role)
 * connection. The [sendFn] and [closeFn] closures abstract over Java-WebSocket vs OkHttp.
 */
data class Peer(
    val deviceId: String,
    val deviceName: String = "",
    val publicKey: String,
    val platform: String = "",
    val wifiNetwork: String? = null,
    val isIncoming: Boolean,
    val connectionId: String = UUID.randomUUID().toString(),
    private val sendFn: (String) -> Unit,
    private val closeFn: () -> Unit
) {
    // Keep sequence assignment and WebSocket enqueueing in the same order across callers.
    @Synchronized fun send(json: String) = sendFn(json)
    fun sendRemovalNotice(targetDeviceId: String) =
        send(PeerManager.gson.toJson(DeviceRemovalNotice.payload(targetDeviceId)))
    fun close() = closeFn()
}

/**
 * Central registry of authenticated LAN peers.
 *
 * Trust model: a peer is trusted iff it presents our airclip_id and its device_id
 * is still in the local paired-device registry.
 *
 * Thread-safety: all mutable state lives in [ConcurrentHashMap].
 * [registerPeer] uses @Synchronized to prevent double-registration races.
 */
object PeerManager {

    private val peers        = ConcurrentHashMap<String, Peer>()
    private val pendingHints = ConcurrentHashMap.newKeySet<String>()
    private val heartbeatAckTimes = ConcurrentHashMap<String, Long>()

    val gson = Gson()

    private val _connectedCount = MutableStateFlow(0)
    val connectedCount: StateFlow<Int> = _connectedCount

    /** Callback invoked when a live inbound clip arrives. Set by SyncEngine. */
    var onInboundClip: ((ciphertext: String, nonce: String, fromDeviceId: String, timestampMs: Long, messageId: String) -> Unit)? = null

    /** Callback invoked when a history_clip message arrives. Set by SyncEngine. */
    var onHistoryClip: ((ciphertext: String, nonce: String, ts: Long, msgId: String, fromDeviceId: String) -> Unit)? = null

    var onHistoryDelete: ((messageId: String, fromDeviceId: String, timestampMs: Long) -> Unit)? = null
    var onHistoryClear: ((throughMs: Long) -> Unit)? = null
    var onHistoryRequest: ((deviceId: String) -> Unit)? = null
    var onFileMessage: ((deviceId: String, message: Map<String, String>) -> Unit)? = null

    /** Callback invoked when a peer proves it is still reachable. Set by SyncEngine. */
    var onPeerSeen: ((deviceId: String, wifiNetwork: String?) -> Unit)? = null

    /** Callback invoked when a peer reports foreground or share activity. Set by SyncEngine. */
    var onPeerActivity: ((deviceId: String, timestampMs: Long) -> Unit)? = null

    /** Callback invoked after a peer becomes the active authenticated connection. Set by SyncEngine. */
    var onPeerRegistered: ((Peer) -> Unit)? = null

    /** Invoked only when an authenticated peer connection was actually removed. */
    var onAuthenticatedPeerDisconnected: ((deviceId: String) -> Unit)? = null

    /** Callback invoked when another paired device removes this device from the space. */
    var onRemovedFromNetwork: (() -> Unit)? = null

    // ── Trust ─────────────────────────────────────────────────────────────────

    /**
     * Returns true if [theirAirclipId] matches our Airclip ID and [deviceId]
     * has not been removed from the local paired-device registry.
     */
    fun isTrusted(theirAirclipId: String, deviceId: String): Boolean {
        return isTrustedPeer(
            theirAirclipId,
            AirclipIdentity.airClipId,
            deviceId,
            AirclipIdentity.pairedDevices.keys,
        )
    }

    // ── Peer lifecycle ────────────────────────────────────────────────────────

    /**
     * Register an authenticated peer after both sides complete the handshake.
     * If both sides raced to connect simultaneously, keeps the incoming (server-side) peer.
     */
    @Synchronized
    fun registerPeer(peer: Peer) {
        if (!matchesPairedKey(AirclipIdentity.pairedDevices[peer.deviceId]?.publicKey, peer.publicKey)) {
            peer.close()
            return
        }
        val existing = peers[peer.deviceId]
        if (existing != null) {
            val prefersIncoming = prefersIncomingConnection(
                AirclipIdentity.deviceId.orEmpty(),
                peer.deviceId,
            )
            if (existing.isIncoming == peer.isIncoming || peer.isIncoming != prefersIncoming) {
                peer.close()
                Log.d(TAG, "Duplicate connection discarded for ${peer.deviceId.take(8)}")
                return
            }
            existing.close()
        }
        peers[peer.deviceId] = peer
        heartbeatAckTimes[peer.connectionId] = SystemClock.elapsedRealtime()
        pendingHints.remove(peer.deviceId)
        updateConnectedCount()
        onPeerRegistered?.invoke(peer)
        Log.d(TAG, "Peer registered: ${peer.deviceId.take(8)} incoming=${peer.isIncoming} total=${peers.size}")
    }

    fun onPeerDisconnected(deviceId: String, connectionId: String? = null) {
        val current = peers[deviceId]
        val removed = if (connectionId == null) {
            peers.remove(deviceId)
        } else {
            current?.takeIf { it.connectionId == connectionId }
                ?.takeIf { peers.remove(deviceId, it) }
        }
        if (removed != null) heartbeatAckTimes.remove(removed.connectionId)
        pendingHints.remove(deviceId)
        if (removed != null) {
            updateConnectedCount()
            Log.d(TAG, "Peer disconnected: ${deviceId.take(8)} remaining=${peers.size}")
            onAuthenticatedPeerDisconnected?.invoke(deviceId)
        }
    }

    fun disconnectDevice(deviceId: String, notifyRemote: Boolean = false) {
        pendingHints.remove(deviceId)
        val peer = peers.remove(deviceId)
        updateConnectedCount()
        if (notifyRemote) {
            peer?.sendRemovalNotice(deviceId)
            if (peer != null) {
                Handler(Looper.getMainLooper()).postDelayed({ peer.close() }, 150)
                return
            }
        }
        peer?.close()
    }

    fun broadcastDeviceRemoval(targetDeviceId: String) {
        peers.values.forEach { peer ->
            runCatching { peer.sendRemovalNotice(targetDeviceId) }
        }
    }

    /** Mark this device_id as connection-in-progress to deduplicate outgoing attempts. */
    fun addPendingHint(deviceId: String): Boolean = pendingHints.add(deviceId)

    fun hasPeer(deviceId: String): Boolean = peers.containsKey(deviceId)
    fun isPending(deviceId: String): Boolean = pendingHints.contains(deviceId)
    fun connectedPeersSnapshot(): List<Peer> = peers.values.toList()

    // ── Sending ───────────────────────────────────────────────────────────────

    /**
     * Encrypt [plaintext] for each authenticated peer's public key and broadcast.
     * Per-peer failures are logged and skipped — other peers still receive.
     */
    fun broadcast(plaintext: ByteArray, messageId: String, timestampMs: Long, fromDeviceId: String,
                  type: String = "clip") {
        peers.values.forEach { peer ->
            try {
                val enc  = SealedBox.encryptForRecipient(plaintext, peer.publicKey)
                val json = gson.toJson(mapOf(
                    "type"       to type,
                    "ciphertext" to enc.ciphertextBase64,
                    "nonce"      to enc.nonce,
                    "msg_id"     to messageId,
                    "ts"         to timestampMs.toString(),
                    "from_device_id" to fromDeviceId,
                ))
                peer.send(json)
            } catch (e: Exception) {
                Log.w(TAG, "broadcast to ${peer.deviceId.take(8)} failed: ${e.message}")
            }
        }
    }

    fun broadcastHistoryDelete(messageId: String, fromDeviceId: String, timestampMs: Long) {
        val json = gson.toJson(mapOf(
            "type" to "history_delete",
            "msg_id" to messageId,
            "from_device_id" to fromDeviceId,
            "ts" to timestampMs.toString(),
        ))
        peers.values.forEach { peer -> runCatching { peer.send(json) } }
    }

    fun broadcastHistoryClear(throughMs: Long) {
        val json = gson.toJson(mapOf("type" to "history_clear", "through_ms" to throughMs.toString()))
        peers.values.forEach { peer -> runCatching { peer.send(json) } }
    }

    fun requestHistoryFromPeers() {
        val json = gson.toJson(mapOf("type" to "history_request"))
        peers.values.forEach { peer -> runCatching { peer.send(json) } }
    }

    fun sendHeartbeats(wifiNetwork: String?) {
        val payload = mutableMapOf(
            "type" to "heartbeat",
            "ts" to System.currentTimeMillis().toString(),
        )
        wifiNetwork?.let { payload["ssid"] = it }
        val json = gson.toJson(payload)
        val now = SystemClock.elapsedRealtime()
        peers.values.toList().forEach { peer ->
            val lastAck = heartbeatAckTimes[peer.connectionId] ?: now
            if (PeerHeartbeatPolicy.hasTimedOut(lastAck, now)) {
                onPeerDisconnected(peer.deviceId, peer.connectionId)
                runCatching { peer.close() }
            } else {
                runCatching { peer.send(json) }
            }
        }
    }

    fun broadcastAppActivity(timestampMs: Long = System.currentTimeMillis()) {
        val json = gson.toJson(mapOf(
            "type" to "app_activity",
            "ts" to timestampMs.toString(),
        ))
        peers.values.forEach { peer ->
            runCatching { peer.send(json) }
        }
    }

    // ── Receiving ─────────────────────────────────────────────────────────────

    fun dispatchInboundClip(
        ciphertext: String,
        nonce: String,
        fromDeviceId: String,
        timestampMs: Long,
        messageId: String,
    ) {
        onInboundClip?.invoke(ciphertext, nonce, fromDeviceId, timestampMs, messageId)
    }

    fun dispatchHistoryClip(ciphertext: String, nonce: String, ts: Long, msgId: String, fromDeviceId: String) {
        onHistoryClip?.invoke(ciphertext, nonce, ts, msgId, fromDeviceId)
    }

    fun dispatchHistoryDelete(messageId: String, fromDeviceId: String, timestampMs: Long) =
        onHistoryDelete?.invoke(messageId, fromDeviceId, timestampMs)
    fun dispatchHistoryClear(throughMs: Long) = onHistoryClear?.invoke(throughMs)
    fun dispatchHistoryRequest(deviceId: String) = onHistoryRequest?.invoke(deviceId)
    fun dispatchFileMessage(deviceId: String, message: Map<String, String>) = onFileMessage?.invoke(deviceId, message)

    fun markPeerSeen(deviceId: String, wifiNetwork: String? = null) {
        onPeerSeen?.invoke(deviceId, wifiNetwork)
    }

    fun markPeerHeartbeatAck(deviceId: String, wifiNetwork: String? = null) {
        peers[deviceId]?.let { heartbeatAckTimes[it.connectionId] = SystemClock.elapsedRealtime() }
        markPeerSeen(deviceId, wifiNetwork)
    }

    fun markPeerActivity(deviceId: String, timestampMs: Long) {
        onPeerActivity?.invoke(deviceId, timestampMs)
    }

    fun dispatchRemovedFromNetwork() {
        onRemovedFromNetwork?.invoke()
    }

    // ── Teardown ──────────────────────────────────────────────────────────────

    fun disconnectAll() {
        peers.values.forEach { runCatching { it.close() } }
        peers.clear()
        heartbeatAckTimes.clear()
        pendingHints.clear()
        updateConnectedCount()
    }

    private fun updateConnectedCount() {
        _connectedCount.value = peers.size
    }
}

internal fun prefersIncomingConnection(localDeviceId: String, peerDeviceId: String): Boolean =
    localDeviceId > peerDeviceId

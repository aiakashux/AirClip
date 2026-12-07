import Foundation
import Network
import Combine

func isTrustedPeer(
    theirAirclipId: String,
    ourAirclipId: String?,
    deviceId: String,
    pairedDeviceIds: Set<String>
) -> Bool {
    theirAirclipId == ourAirclipId && pairedDeviceIds.contains(deviceId)
}

/// Owns all active peer connections.
///
/// Trust model: a peer is trusted if its airclip_id matches ours and its device_id
/// is still in the local paired-device registry.
/// Reconnect keys must match the pairing record and pass the v2 private-key proof.
@MainActor
final class PeerManager: ObservableObject {
    static let shared = PeerManager()

    @Published var connectedCount: Int = 0
    @Published var connectedDeviceIds: Set<String> = []

    // Authenticated peers keyed by their deviceId.
    private(set) var peers: [String: PeerConnection] = [:]
    // Connections not yet authenticated.
    private var pending: [UUID: PeerConnection] = [:]
    // Prevents duplicate outgoing connections while auth is in flight.
    private var pendingHints: [UUID: String] = [:]
    // A hotspot gateway is a separate route from the Bonjour endpoint, so it may
    // be tried alongside an unresolved or unusable Bonjour connection.
    private var pendingHotspotFallbackHints: [UUID: String] = [:]
    private var heartbeatTimer: Timer?

    private init() {}

    // MARK: - Trust

    func isTrusted(airClipId: String, deviceId: String) -> Bool {
        isTrustedPeer(
            theirAirclipId: airClipId,
            ourAirclipId: AirclipIdentity.shared.airClipId,
            deviceId: deviceId,
            pairedDeviceIds: Set(AirclipIdentity.shared.pairedDevices.keys)
        )
    }

    // MARK: - Peer lifecycle

    func addIncoming(_ peer: PeerConnection) {
        pending[peer.id] = peer
    }

    func connectIfNeeded(to endpoint: NWEndpoint, peerHint: String, viaHotspotFallback: Bool = false) {
        guard AirclipIdentity.shared.pairedDevices[peerHint] != nil else { return }
        guard peers[peerHint] == nil else { return }
        if viaHotspotFallback {
            guard !pendingHotspotFallbackHints.values.contains(peerHint) else { return }
        } else {
            guard !pendingHints.values.contains(peerHint) else { return }
        }

        let params    = NWParameters.tcp
        let wsOptions = NWProtocolWebSocket.Options()
        wsOptions.autoReplyPing = true
        params.defaultProtocolStack.applicationProtocols.insert(wsOptions, at: 0)

        let conn = NWConnection(to: endpoint, using: params)
        let peer = PeerConnection(connection: conn, isIncoming: false, expectedPeerId: peerHint)
        pending[peer.id] = peer
        pendingHints[peer.id] = peerHint
        if viaHotspotFallback {
            pendingHotspotFallbackHints[peer.id] = peerHint
        }
    }

    @discardableResult
    func registerPeer(_ peer: PeerConnection) -> Bool {
        guard let deviceId = peer.deviceId else { return false }
        guard let key = peer.publicKey, !key.isEmpty,
              AirclipIdentity.shared.pairedDevices[deviceId]?.publicKey == key else {
            peer.close()
            return false
        }
        pending.removeValue(forKey: peer.id)
        pendingHints.removeValue(forKey: peer.id)
        pendingHotspotFallbackHints.removeValue(forKey: peer.id)
        peer.resetHeartbeatLiveness()

        let device = AirclipIdentity.shared.pairedDevices[deviceId]

        var didRegisterNewPeer = false
        if let existing = peers[deviceId] {
            let prefersIncoming = Self.prefersIncomingConnection(
                localDeviceId: AirclipIdentity.shared.deviceId ?? "",
                peerDeviceId: deviceId
            )
            if existing.isIncoming == peer.isIncoming || peer.isIncoming != prefersIncoming {
                peer.close()
                updateCount()
                return false
            } else {
                existing.close()
                peers[deviceId] = peer
            }
        } else {
            peers[deviceId] = peer
            didRegisterNewPeer = true
        }
        updateCount()
        if didRegisterNewPeer, let device {
            DeviceNotificationCoordinator.shared.notifyDeviceConnectedOnce(device)
        }
        return true
    }

    static func prefersIncomingConnection(localDeviceId: String, peerDeviceId: String) -> Bool {
        localDeviceId > peerDeviceId
    }

    func disconnectDevice(_ deviceId: String, notifyRemote: Bool = false) {
        pendingHints = pendingHints.filter { $0.value != deviceId }
        pendingHotspotFallbackHints = pendingHotspotFallbackHints.filter { $0.value != deviceId }
        if let peer = peers.removeValue(forKey: deviceId) {
            if notifyRemote {
                peer.sendDeviceRemoved(targetDeviceId: deviceId)
            } else {
                peer.close()
            }
        }
        updateCount()
    }

    func broadcastDeviceRemoval(targetDeviceId: String) {
        for peer in peers.values {
            peer.sendDeviceRemoved(targetDeviceId: targetDeviceId)
        }
    }

    func removePeer(id: UUID) {
        pending.removeValue(forKey: id)
        let pendingHint = pendingHints.removeValue(forKey: id)
        pendingHotspotFallbackHints.removeValue(forKey: id)
        let connectedDeviceId = peers.first(where: { $0.value.id == id })?.key
        if let key = connectedDeviceId {
            peers.removeValue(forKey: key)
        }
        updateCount()

        if let retryHint = pendingHint ?? connectedDeviceId {
            Task { @MainActor [weak self] in
                try? await Task.sleep(for: .seconds(1))
                guard SyncModeStore.shared.mode.keepsLanServiceRunning,
                      let endpoint = ResolvedEndpointCache.shared.all[retryHint]
                else { return }
                self?.connectIfNeeded(to: endpoint, peerHint: retryHint)
            }
        }
    }

    func disconnectAll() {
        Array(pending.values).forEach { $0.close() }
        Array(peers.values).forEach   { $0.close() }
        pending.removeAll()
        peers.removeAll()
        pendingHints.removeAll()
        pendingHotspotFallbackHints.removeAll()
        updateCount()
    }

    // MARK: - Count

    private func updateCount() {
        connectedCount     = peers.count
        connectedDeviceIds = Set(peers.keys)
        updateHeartbeatTimer()
        NotificationCenter.default.post(name: .peerCountChanged, object: connectedCount)
    }

    private func updateHeartbeatTimer() {
        if peers.isEmpty {
            heartbeatTimer?.invalidate()
            heartbeatTimer = nil
            return
        }

        guard heartbeatTimer == nil else { return }
        heartbeatTimer = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.sendHeartbeats()
            }
        }
    }

    private func sendHeartbeats() {
        let now = ProcessInfo.processInfo.systemUptime
        for peer in Array(peers.values) {
            if PeerHeartbeatPolicy.hasTimedOut(lastAckAt: peer.lastHeartbeatAckAt, now: now) {
                peer.close()
            } else {
                peer.sendHeartbeat()
            }
        }
    }

    /// Refresh LAN discovery without dropping peer sockets that are still healthy.
    func refreshDiscovery() {
        guard AirclipIdentity.shared.isPaired,
              SyncModeStore.shared.mode.keepsLanServiceRunning else { return }
        LanServer.shared.start()
        LanBrowser.shared.stop()
        LanBrowser.shared.start()
    }

    // MARK: - Broadcast

    func broadcast(
        packet: ClipboardPacket,
        messageId: String,
        timestampMs: Int64,
        fromDeviceId: String
    ) {
        let myId = AirclipIdentity.shared.deviceId ?? ""
        for (deviceId, peer) in peers where deviceId != myId {
            guard let pk = peer.publicKey else { continue }
            do {
                let (ct, nonce) = try CryptoManager.shared.encrypt(
                    plaintext: packet.encodedJSONString() ?? packet.text,
                    recipientPublicKeyBase64: pk
                )
                peer.sendClip(
                    type: packet.kind == .file ? "file_clip" : "clip",
                    ciphertext: ct.base64EncodedString(),
                    nonce: nonce.base64EncodedString(),
                    messageId: messageId,
                    timestampMs: timestampMs,
                    fromDeviceId: fromDeviceId
                )
            } catch {}
        }
    }

    func broadcastHistoryDelete(messageId: String, fromDeviceId: String, timestampMs: Int64) {
        peers.values.forEach {
            $0.sendHistoryDelete(
                messageId: messageId,
                fromDeviceId: fromDeviceId,
                timestampMs: timestampMs
            )
        }
    }

    func broadcastHistoryClear(throughMs: Int64) {
        peers.values.forEach { $0.sendHistoryClear(throughMs: throughMs) }
    }
}

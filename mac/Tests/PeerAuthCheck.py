"""Exercise the production Mac handshake handlers with synthetic keys and messages."""
from pathlib import Path
import subprocess
import tempfile

source = (Path(__file__).parents[1] / "Airclip/Core/PeerConnection.swift").read_text()
start = source.index("    private func handleAuth(")
end = source.index("    // MARK: - Pairing:", start)
handlers = source[start:end]
for name in ("handleAuth", "handleAuthOk", "handleAuthFinish", "completeAuthentication"):
    handlers = handlers.replace(f"private func {name}", f"func {name}")
crypto_source = (Path(__file__).parents[1] / "Airclip/Core/CryptoManager.swift").read_text()
channel_start = crypto_source.index("@MainActor\nfinal class SecurePeerChannel")
channel_end = crypto_source.index("/// NaCl sealed-box crypto", channel_start)
channel = crypto_source[channel_start:channel_end].replace("@MainActor\n", "")

harness = r'''
import Foundation

struct PairedDevice {
    let deviceId: String
    let deviceName: String
    let publicKey: String
    let platform: String
    var wifiNetwork: String? = nil
}
enum TestError: Error { case invalidProof }
enum CryptoError: Error { case encryptionFailed, decryptionFailed }
enum PeerAuthProtocol {
    static let version = "2"
    static let challengeValue = Data(repeating: 1, count: 32).base64EncodedString()
    static func challenge() -> String? { challengeValue }
    static func validChallenge(_ value: String) -> Bool { Data(base64Encoded: value)?.count == 32 }
    static func transcript(role: String, clientId: String, serverId: String,
                           airclipId: String, clientChallenge: String,
                           serverChallenge: String) -> String {
        ["airclip-auth-v2", role, clientId, serverId, airclipId,
         clientChallenge, serverChallenge].map { "\($0.utf8.count):\($0)" }.joined()
    }
}
final class AirclipIdentity {
    static let shared = AirclipIdentity()
    var deviceId: String? = "mac"
    var airClipId: String? = "space"
    var deviceName = "Mac"
    var pairedDevices = ["phone": PairedDevice(deviceId: "phone", deviceName: "Phone",
                                                  publicKey: "paired-key", platform: "android")]
    var touches = 0
    func addOrUpdateDevice(_ device: PairedDevice) {}
    func touchDevice(_ id: String, wifiNetwork: String?) { touches += 1 }
}
final class CryptoManager {
    static let shared = CryptoManager()
    var publicKeyBase64: String { get throws { "mac-key" } }
    func authenticatedOpen(_ data: Data, peerPublicKeyBase64: String) throws -> Data {
        guard peerPublicKeyBase64 == "paired-key", let marker = String(data: data, encoding: .utf8)
        else { throw TestError.invalidProof }
        if marker.hasPrefix("frame:") { return Data(data.dropFirst(6)) }
        let challenge = PeerAuthProtocol.challengeValue
        let role: String
        let serverChallenge: String
        switch marker {
        case "client-proof": role = "client"; serverChallenge = ""
        case "server-proof": role = "server"; serverChallenge = challenge
        case "finish-proof": role = "finish"; serverChallenge = challenge
        default: throw TestError.invalidProof
        }
        return Data(PeerAuthProtocol.transcript(role: role, clientId: "phone",
            serverId: "mac", airclipId: "space", clientChallenge: challenge,
            serverChallenge: serverChallenge).utf8)
    }
    func authenticatedSeal(_ data: Data, peerPublicKeyBase64: String) throws -> Data {
        guard peerPublicKeyBase64 == "paired-key" else { throw TestError.invalidProof }
        return Data("frame:".utf8) + data
    }
}
final class PeerManager {
    static let shared = PeerManager()
    var registrations = 0
    var shouldRegister = true
    func isTrusted(airClipId: String, deviceId: String) -> Bool {
        airClipId == "space" && deviceId == "phone"
    }
    func registerPeer(_ peer: PeerConnection) -> Bool {
        if !shouldRegister { peer.close(); return false }
        registrations += 1
        return true
    }
}
CHANNEL
final class PeerConnection {
    struct PendingAuth {
        let peerId: String
        let publicKey: String
        let deviceName: String?
        let platform: String?
        let wifiNetwork: String?
        let clientChallenge: String
        let serverChallenge: String
    }
    var isIncoming = true
    var expectedPeerId: String? = "phone"
    var pendingAuth: PendingAuth?
    var clientChallenge: String?
    var secureChannel: SecurePeerChannel?
    var deviceId: String?
    var publicKey: String?
    var deviceName: String?
    var platform: String?
    var wifiNetwork: String?
    var closed = false
    var sentTypes: [String] = []
    var historyPushes = 0
    func close() { closed = true }
    func scheduleHandshakeTimeout() {}
    func sendJSON(_ json: [String: Any]) { sentTypes.append(json["type"] as? String ?? "") }
    func currentSSID() -> String? { nil }
    func pushHistoryMutationsToPeer() { historyPushes += 1 }
    func pushHistoryToPeer(publicKey: String) { historyPushes += 1 }
HANDLERS
}

let challenge = PeerAuthProtocol.challengeValue
func proof(_ marker: String) -> String { Data(marker.utf8).base64EncodedString() }
func auth(_ marker: String) -> [String: Any] {
    ["type": "auth", "protocol": "2", "device_id": "phone", "airclip_id": "space",
     "public_key": "paired-key", "challenge": challenge, "proof": proof(marker)]
}
let forged = PeerConnection()
forged.handleAuth(auth("forged"))
precondition(forged.closed && forged.deviceId == nil && PeerManager.shared.registrations == 0)

let legacy = PeerConnection()
legacy.handleAuth(["device_id": "phone", "airclip_id": "space", "public_key": "paired-key"])
precondition(legacy.closed && PeerManager.shared.registrations == 0)

let incoming = PeerConnection()
incoming.handleAuth(auth("client-proof"))
precondition(!incoming.closed && incoming.sentTypes == ["auth_ok"])
precondition(incoming.deviceId == nil && PeerManager.shared.registrations == 0,
             "First proof must not register or push history")
incoming.handleAuthFinish(["protocol": "2", "proof": proof("forged")])
precondition(incoming.closed && PeerManager.shared.registrations == 0)

let finished = PeerConnection()
finished.handleAuth(auth("client-proof"))
finished.handleAuthFinish(["protocol": "2", "proof": proof("finish-proof")])
precondition(!finished.closed && finished.deviceId == "phone")
precondition(PeerManager.shared.registrations == 1 && finished.historyPushes == 2)

let removedDuringHandshake = PeerConnection()
removedDuringHandshake.handleAuth(auth("client-proof"))
AirclipIdentity.shared.pairedDevices.removeValue(forKey: "phone")
removedDuringHandshake.handleAuthFinish(["protocol": "2", "proof": proof("finish-proof")])
precondition(removedDuringHandshake.closed && PeerManager.shared.registrations == 1,
             "Removed peer must not finish authentication or return to the pair list")
AirclipIdentity.shared.pairedDevices["phone"] = PairedDevice(
    deviceId: "phone", deviceName: "Phone", publicKey: "paired-key", platform: "android")

let outgoing = PeerConnection()
outgoing.isIncoming = false
outgoing.clientChallenge = challenge
outgoing.handleAuthOk(["protocol": "2", "device_id": "phone", "public_key": "paired-key",
                       "challenge": challenge, "proof": proof("forged")])
precondition(outgoing.closed && PeerManager.shared.registrations == 1)

let sender = SecurePeerChannel(sessionId: "one:two", peerPublicKey: "paired-key")
let receiver = SecurePeerChannel(sessionId: "one:two", peerPublicKey: "paired-key")
let payload = Data(#"{"type":"history_clear","through_ms":"1"}"#.utf8)
let firstFrame = try sender.encode(payload)
let firstOuter = try JSONSerialization.jsonObject(with: firstFrame) as! [String: Any]
let firstDecoded = try receiver.decode(firstOuter)
precondition(firstDecoded == payload)
precondition((try? receiver.decode(firstOuter)) == nil, "Replay must fail")
let otherSession = SecurePeerChannel(sessionId: "other:session", peerPublicKey: "paired-key")
precondition((try? otherSession.decode(firstOuter)) == nil, "Wrong session must fail")
let secondFrame = try sender.encode(payload)
var changedOuter = try JSONSerialization.jsonObject(with: secondFrame) as! [String: Any]
changedOuter["box"] = Data("tampered".utf8).base64EncodedString()
precondition((try? receiver.decode(changedOuter)) == nil, "Tampered frame must fail")
let secondOuter = try JSONSerialization.jsonObject(with: secondFrame) as! [String: Any]
let secondDecoded = try receiver.decode(secondOuter)
precondition(secondDecoded == payload)

print("Peer auth checks passed")
'''.replace("HANDLERS", handlers).replace("CHANNEL", channel)

with tempfile.TemporaryDirectory(prefix="airclip-auth-check-") as folder:
    swift = Path(folder) / "check.swift"
    swift.write_text(harness)
    binary = Path(folder) / "check"
    subprocess.run(["swiftc", str(swift), "-o", str(binary)], check=True)
    subprocess.run([str(binary)], check=True)

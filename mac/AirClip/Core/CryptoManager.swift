import Foundation
import Sodium
import Security

enum CryptoError: Error, LocalizedError {
    case encryptionFailed
    case decryptionFailed
    case invalidPublicKey
    case keyStorageFailed

    var errorDescription: String? {
        switch self {
        case .encryptionFailed:  return "Encryption failed"
        case .decryptionFailed:  return "Decryption failed"
        case .invalidPublicKey:  return "Invalid public key"
        case .keyStorageFailed: return "Could not access the device identity in Keychain"
        }
    }
}

/// The transcript uses UTF-8 byte lengths so untrusted IDs cannot create field ambiguity.
enum PeerAuthProtocol {
    static let version = "2"

    static func challenge() -> String? {
        var bytes = [UInt8](repeating: 0, count: 32)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else { return nil }
        return Data(bytes).base64EncodedString()
    }

    static func validChallenge(_ value: String) -> Bool {
        Data(base64Encoded: value)?.count == 32
    }

    static func transcript(
        role: String, clientId: String, serverId: String, airclipId: String,
        clientChallenge: String, serverChallenge: String
    ) -> String {
        ["airclip-auth-v2", role, clientId, serverId, airclipId,
         clientChallenge, serverChallenge].map { "\($0.utf8.count):\($0)" }.joined()
    }
}

@MainActor
final class SecurePeerChannel {
    private let sessionId: String
    private let peerPublicKey: String
    private var sent: Int64 = 0
    private var received: Int64 = 0

    init(sessionId: String, peerPublicKey: String) {
        self.sessionId = sessionId
        self.peerPublicKey = peerPublicKey
    }

    func encode(_ payload: Data) throws -> Data {
        guard sent < Int64.max, let body = String(data: payload, encoding: .utf8) else {
            throw CryptoError.encryptionFailed
        }
        let next = sent + 1
        let inner = try JSONSerialization.data(withJSONObject: [
            "sid": sessionId, "seq": String(next), "body": body,
        ])
        let box = try CryptoManager.shared.authenticatedSeal(inner, peerPublicKeyBase64: peerPublicKey)
        let outer = try JSONSerialization.data(withJSONObject: [
            "type": "secure", "box": box.base64EncodedString(),
        ])
        sent = next
        return outer
    }

    func decode(_ outer: [String: Any]) throws -> Data {
        guard outer["type"] as? String == "secure",
              let box = outer["box"] as? String,
              let frame = Data(base64Encoded: box), received < Int64.max else {
            throw CryptoError.decryptionFailed
        }
        let plaintext = try CryptoManager.shared.authenticatedOpen(
            frame, peerPublicKeyBase64: peerPublicKey
        )
        guard let inner = try JSONSerialization.jsonObject(with: plaintext) as? [String: String],
              inner["sid"] == sessionId,
              inner["seq"] == String(received + 1),
              let body = inner["body"], let data = body.data(using: .utf8) else {
            throw CryptoError.decryptionFailed
        }
        received += 1
        return data
    }
}

/// NaCl sealed-box crypto (crypto_box_seal / crypto_box_seal_open via libsodium).
///
/// Compatible with Android's SealedBox.kt and the backend E2E test.
/// Sealed box uses an ephemeral sender keypair — no explicit nonce.
/// We return/accept a sentinel nonce value to keep the wire protocol shape consistent.
///
/// Device keys live in Keychain. Existing preference-backed identities migrate
/// only after a successful write and read-back, preserving paired-device identity.
final class CryptoManager {
    static let shared = CryptoManager()

    private let sodium = Sodium()
    private let udKey  = "airclip.crypto.keypair.v2"   // UserDefaults key
    private var _cached: Box.KeyPair?

    private init() {}

    // MARK: - Key management

    private var keyPair: Box.KeyPair {
        get throws {
            if let cached = _cached { return cached }
            if let stored = try loadFromKeychain() {
                _cached = stored
                return stored
            }
            guard let fresh = sodium.box.keyPair() else { throw CryptoError.encryptionFailed }
            try saveToKeychain(fresh)
            _cached = fresh
            return fresh
        }
    }

    var publicKeyBase64: String {
        get throws { Data(try keyPair.publicKey).base64EncodedString() }
    }

    /// Authenticated crypto_box: nonce[24] + ciphertext[plaintext + MAC].
    func authenticatedSeal(_ plaintext: Data, peerPublicKeyBase64: String) throws -> Data {
        guard let peer = Data(base64Encoded: peerPublicKeyBase64), peer.count == 32,
              let frame: Bytes = sodium.box.seal(
                message: Bytes(plaintext), recipientPublicKey: Bytes(peer),
                senderSecretKey: try keyPair.secretKey
              ) else { throw CryptoError.encryptionFailed }
        return Data(frame)
    }

    func authenticatedOpen(_ frame: Data, peerPublicKeyBase64: String) throws -> Data {
        guard let peer = Data(base64Encoded: peerPublicKeyBase64), peer.count == 32,
              let plaintext = sodium.box.open(
                nonceAndAuthenticatedCipherText: Bytes(frame),
                senderPublicKey: Bytes(peer), recipientSecretKey: try keyPair.secretKey
              ) else { throw CryptoError.decryptionFailed }
        return Data(plaintext)
    }

    func clearKeys() {
        let status = SecItemDelete(keychainQuery as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { return }
        _cached = nil
        UserDefaults.standard.removeObject(forKey: udKey)
    }

    // MARK: - Encryption

    /// NaCl sealed box: encrypt plaintext for recipientPublicKey.
    /// Returns (ciphertext, sentinel nonce) — nonce field is protocol padding only.
    func encrypt(plaintext: String, recipientPublicKeyBase64: String) throws -> (ciphertext: Data, nonce: Data) {
        try encrypt(data: Data(plaintext.utf8), recipientPublicKeyBase64: recipientPublicKeyBase64)
    }

    func encrypt(data: Data, recipientPublicKeyBase64: String) throws -> (ciphertext: Data, nonce: Data) {
        guard let recipientRaw = Data(base64Encoded: recipientPublicKeyBase64) else {
            throw CryptoError.invalidPublicKey
        }
        guard let ct = sodium.box.seal(
            message: Bytes(data),
            recipientPublicKey: Bytes(recipientRaw)
        ) else {
            throw CryptoError.encryptionFailed
        }
        let sentinel = Data("sealed-box-no-nonce".utf8)
        return (ciphertext: Data(ct), nonce: sentinel)
    }

    /// History encoding runs off the main actor and must not access cached key state.
    static func encryptHistoryData(_ data: Data, recipientPublicKeyBase64: String) throws -> (ciphertext: Data, nonce: Data) {
        guard let recipientRaw = Data(base64Encoded: recipientPublicKeyBase64) else {
            throw CryptoError.invalidPublicKey
        }
        guard let ciphertext = Sodium().box.seal(
            message: Bytes(data),
            recipientPublicKey: Bytes(recipientRaw)
        ) else {
            throw CryptoError.encryptionFailed
        }
        return (Data(ciphertext), Data("sealed-box-no-nonce".utf8))
    }

    // MARK: - Decryption

    /// NaCl sealed box open. senderPublicKeyBase64 is unused — sealed box is anonymous.
    func decrypt(ciphertextBase64: String, nonceBase64: String, senderPublicKeyBase64: String) throws -> String {
        let plain = try decryptData(ciphertextBase64: ciphertextBase64)
        guard let text = String(data: plain, encoding: .utf8) else { throw CryptoError.decryptionFailed }
        return text
    }

    func decryptData(ciphertextBase64: String) throws -> Data {
        guard let ctData = Data(base64Encoded: ciphertextBase64) else {
            throw CryptoError.decryptionFailed
        }
        let kp = try keyPair
        guard let plain = sodium.box.open(
            anonymousCipherText: Bytes(ctData),
            recipientPublicKey: kp.publicKey,
            recipientSecretKey: kp.secretKey
        ) else {
            throw CryptoError.decryptionFailed
        }
        return Data(plain)
    }

    /// Copy the current key material before dispatching a large history decrypt
    /// away from the main actor. The background job never touches cached state.
    func historyDecryptionKeys() throws -> (publicKey: [UInt8], secretKey: [UInt8]) {
        let kp = try keyPair
        return (kp.publicKey, kp.secretKey)
    }

    static func decryptHistoryData(
        ciphertextBase64: String,
        publicKey: [UInt8],
        secretKey: [UInt8]
    ) throws -> Data {
        guard let ciphertext = Data(base64Encoded: ciphertextBase64),
              let plaintext = Sodium().box.open(
                anonymousCipherText: Bytes(ciphertext),
                recipientPublicKey: publicKey,
                recipientSecretKey: secretKey
              ) else {
            throw CryptoError.decryptionFailed
        }
        return Data(plaintext)
    }

    // MARK: - Keychain persistence (publicKey[32] + secretKey[32])

    private var keychainQuery: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: AppConfig.keychainService,
         kSecAttrAccount as String: udKey]
    }

    private func readKeychainData() throws -> Data? {
        var query = keychainQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data, data.count == 64 else {
            throw CryptoError.keyStorageFailed
        }
        return data
    }

    private func saveToKeychain(_ kp: Box.KeyPair) throws {
        let data = Data(kp.publicKey + kp.secretKey)
        var attributes = keychainQuery
        attributes[kSecValueData as String] = data
        attributes[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(attributes as CFDictionary, nil)
        // Do not overwrite another identity if the item already exists.
        guard status == errSecSuccess || status == errSecDuplicateItem,
              try readKeychainData() == data else { throw CryptoError.keyStorageFailed }
    }

    private func loadFromKeychain() throws -> Box.KeyPair? {
        if let data = try readKeychainData() {
            UserDefaults.standard.removeObject(forKey: udKey)
            return Box.KeyPair(publicKey: Bytes(data.prefix(32)), secretKey: Bytes(data.suffix(32)))
        }
        guard let stored = UserDefaults.standard.string(forKey: udKey) else { return nil }
        guard let data = Data(base64Encoded: stored), data.count == 64 else {
            throw CryptoError.keyStorageFailed
        }
        let pair = Box.KeyPair(publicKey: Bytes(data.prefix(32)), secretKey: Bytes(data.suffix(32)))
        try saveToKeychain(pair)
        UserDefaults.standard.removeObject(forKey: udKey)
        return pair
    }
}

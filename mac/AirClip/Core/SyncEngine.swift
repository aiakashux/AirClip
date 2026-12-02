import Foundation
import AppKit
import Network

struct FileTransferProgress: Equatable {
    enum Phase: Equatable { case checking, downloading, downloaded, failed(String) }
    var phase: Phase
    var received: Int64
    var total: Int64
    var temporaryPreview = false
}

private let filePreviewMaxBytes: Int64 = 3 * 1024 * 1024
private let fileAutoDownloadMaxBytes: Int64 = 3 * 1024 * 1024

/// Serializes large incoming decryptions on a background executor instead of
/// flooding the main actor with image-sized base64 work during reconnects.
private actor InboundClipDecryptor {
    static let shared = InboundClipDecryptor()

    func decrypt(
        ciphertextBase64: String,
        publicKey: [UInt8],
        secretKey: [UInt8]
    ) throws -> String {
        let data = try CryptoManager.decryptHistoryData(
            ciphertextBase64: ciphertextBase64,
            publicKey: publicKey,
            secretKey: secretKey
        )
        guard let plaintext = String(data: data, encoding: .utf8) else {
            throw CryptoError.decryptionFailed
        }
        return plaintext
    }
}

enum ManagedDownloadPrunePolicy {
    static func idsToRemove(trackedIDs: [String], retainedIDs: Set<String>) -> [String] {
        trackedIDs.filter { !retainedIDs.contains($0) }.sorted()
    }
}

@MainActor
final class DownloadLocationStore: ObservableObject {
    static let shared = DownloadLocationStore()

    @Published private(set) var folderURL: URL

    private let folderPathKey = "fileDownloadFolderPath"
    private let folderBookmarkKey = "fileDownloadFolderBookmark"
    private let filePathsKey = "downloadedFilePaths"
    private let fileBookmarksKey = "downloadedFileBookmarks"
    private let transferFolderBookmarksKey = "downloadTransferFolderBookmarks"
    private var activeSecurityScopes: [URL] = []

    private init() {
        folderURL = Self.defaultDownloadsURL
        if let restored = Self.restoreURL(from: UserDefaults.standard.data(forKey: folderBookmarkKey)) {
            folderURL = restored
        } else if let path = UserDefaults.standard.string(forKey: folderPathKey), !path.isEmpty {
            folderURL = URL(fileURLWithPath: path, isDirectory: true)
        }
        activateSecurityScope(for: folderURL)
    }

    static var defaultDownloadsURL: URL {
        FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first
            ?? FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Downloads", isDirectory: true)
    }

    var usesDefaultDownloadsFolder: Bool {
        folderURL.standardizedFileURL == Self.defaultDownloadsURL.standardizedFileURL
    }

    var displayPath: String {
        (folderURL.path as NSString).abbreviatingWithTildeInPath
    }

    func setFolder(_ url: URL) throws {
        let standardized = url.standardizedFileURL
        let bookmark = try standardized.bookmarkData(
            options: .withSecurityScope,
            includingResourceValuesForKeys: nil,
            relativeTo: nil
        )
        UserDefaults.standard.set(standardized.path, forKey: folderPathKey)
        UserDefaults.standard.set(bookmark, forKey: folderBookmarkKey)
        folderURL = standardized
        activateSecurityScope(for: standardized)
    }

    func resetToDownloads() {
        UserDefaults.standard.removeObject(forKey: folderPathKey)
        UserDefaults.standard.removeObject(forKey: folderBookmarkKey)
        folderURL = Self.defaultDownloadsURL
    }

    func existingURL(for file: FileClipMetadata) -> URL? {
        guard file.isSafeForTransfer else { return nil }
        if let bookmark = stringDictionary(forKey: fileBookmarksKey)[file.id]
            .flatMap({ Data(base64Encoded: $0) }),
           let url = Self.restoreURL(from: bookmark),
           fileMatchesMetadata(url, file: file) {
            activateSecurityScope(for: url)
            return url
        }

        if let path = stringDictionary(forKey: filePathsKey)[file.id] {
            activateTransferFolderScope(for: file.id)
            let url = URL(fileURLWithPath: path)
            if fileMatchesMetadata(url, file: file) { return url }
        }

        guard let legacy = legacyURL(for: file), fileMatchesMetadata(legacy, file: file) else { return nil }
        guard let destination = destinationURL(for: file) else { return legacy }
        do {
            if FileManager.default.fileExists(atPath: destination.path) {
                try FileManager.default.removeItem(at: destination)
            }
            try FileManager.default.moveItem(at: legacy, to: destination)
            recordCompletedFile(destination, id: file.id)
            return destination
        } catch {
            return legacy
        }
    }

    func destinationURL(for file: FileClipMetadata) -> URL? {
        guard file.isSafeForTransfer else { return nil }
        var paths = stringDictionary(forKey: filePathsKey)
        if let path = paths[file.id] {
            activateTransferFolderScope(for: file.id)
            return URL(fileURLWithPath: path)
        }

        activateSecurityScope(for: folderURL)
        do {
            try FileManager.default.createDirectory(at: folderURL, withIntermediateDirectories: true)
        } catch {
            return nil
        }

        let destination = Self.uniqueDestination(
            named: file.name,
            in: folderURL,
            reservedPaths: Set(paths.values)
        )
        paths[file.id] = destination.path
        UserDefaults.standard.set(paths, forKey: filePathsKey)

        if let bookmark = UserDefaults.standard.data(forKey: folderBookmarkKey) {
            var transferBookmarks = stringDictionary(forKey: transferFolderBookmarksKey)
            transferBookmarks[file.id] = bookmark.base64EncodedString()
            UserDefaults.standard.set(transferBookmarks, forKey: transferFolderBookmarksKey)
        }
        return destination
    }

    func recordCompletedFile(_ url: URL, id: String) {
        var paths = stringDictionary(forKey: filePathsKey)
        paths[id] = url.path
        UserDefaults.standard.set(paths, forKey: filePathsKey)

        if let bookmark = try? url.bookmarkData(
            options: .withSecurityScope,
            includingResourceValuesForKeys: nil,
            relativeTo: nil
        ) {
            var bookmarks = stringDictionary(forKey: fileBookmarksKey)
            bookmarks[id] = bookmark.base64EncodedString()
            UserDefaults.standard.set(bookmarks, forKey: fileBookmarksKey)
        }
    }

    func pruneDownloads(retaining fileIDs: Set<String>) {
        var paths = stringDictionary(forKey: filePathsKey)
        var bookmarks = stringDictionary(forKey: fileBookmarksKey)
        var transferBookmarks = stringDictionary(forKey: transferFolderBookmarksKey)
        let trackedIDs = Set(paths.keys).union(bookmarks.keys).union(transferBookmarks.keys)

        for id in ManagedDownloadPrunePolicy.idsToRemove(
            trackedIDs: Array(trackedIDs),
            retainedIDs: fileIDs
        ) {
            let url = paths[id].map { URL(fileURLWithPath: $0) }
                ?? bookmarks[id]
                    .flatMap { Data(base64Encoded: $0) }
                    .flatMap(Self.restoreURL(from:))
            if let url {
                activateTransferFolderScope(for: id)
                activateSecurityScope(for: url)
                try? FileManager.default.removeItem(at: url)
                try? FileManager.default.removeItem(at: url.appendingPathExtension("part"))
            }
            paths.removeValue(forKey: id)
            bookmarks.removeValue(forKey: id)
            transferBookmarks.removeValue(forKey: id)
        }

        UserDefaults.standard.set(paths, forKey: filePathsKey)
        UserDefaults.standard.set(bookmarks, forKey: fileBookmarksKey)
        UserDefaults.standard.set(transferBookmarks, forKey: transferFolderBookmarksKey)
    }

    static func uniqueDestination(named originalName: String, in directory: URL, reservedPaths: Set<String> = []) -> URL {
        let rawName = URL(fileURLWithPath: originalName).lastPathComponent
        let safeName = rawName.isEmpty || rawName == "." ? "Airclip File" : rawName
        let source = URL(fileURLWithPath: safeName)
        let ext = source.pathExtension
        let stem = source.deletingPathExtension().lastPathComponent
        var index = 0

        while true {
            let suffix = index == 0 ? "" : " (\(index))"
            let filename = ext.isEmpty ? stem + suffix : stem + suffix + "." + ext
            let candidate = directory.appendingPathComponent(filename, isDirectory: false)
            let partial = candidate.appendingPathExtension("part")
            if !FileManager.default.fileExists(atPath: candidate.path),
               !FileManager.default.fileExists(atPath: partial.path),
               !reservedPaths.contains(candidate.path) {
                return candidate
            }
            index += 1
        }
    }

    private func fileMatchesMetadata(_ url: URL, file: FileClipMetadata) -> Bool {
        guard FileManager.default.fileExists(atPath: url.path) else { return false }
        let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize
        return size == Int(file.size)
    }

    private func legacyURL(for file: FileClipMetadata) -> URL? {
        guard file.isSafeForTransfer else { return nil }
        guard let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return nil }
        let ext = URL(fileURLWithPath: file.name).pathExtension
        return support
            .appendingPathComponent("AirclipFiles", isDirectory: true)
            .appendingPathComponent(file.id + (ext.isEmpty ? "" : "." + ext))
    }

    private func activateTransferFolderScope(for fileID: String) {
        guard let encoded = stringDictionary(forKey: transferFolderBookmarksKey)[fileID],
              let bookmark = Data(base64Encoded: encoded),
              let url = Self.restoreURL(from: bookmark)
        else { return }
        activateSecurityScope(for: url)
    }

    private func activateSecurityScope(for url: URL) {
        guard !activeSecurityScopes.contains(where: { $0.standardizedFileURL == url.standardizedFileURL }),
              url.startAccessingSecurityScopedResource()
        else { return }
        activeSecurityScopes.append(url)
    }

    private func stringDictionary(forKey key: String) -> [String: String] {
        UserDefaults.standard.dictionary(forKey: key) as? [String: String] ?? [:]
    }

    private static func restoreURL(from bookmark: Data?) -> URL? {
        guard let bookmark else { return nil }
        var stale = false
        return try? URL(
            resolvingBookmarkData: bookmark,
            options: .withSecurityScope,
            relativeTo: nil,
            bookmarkDataIsStale: &stale
        )
    }
}

/// Orchestrates LAN sync: starts the local server + browser and routes
/// clipboard data to/from peers. No server dependency — all trust is local.
@MainActor
final class SyncEngine: ObservableObject {
    static let shared = SyncEngine()

    @Published var isConnected = false
    @Published private(set) var fileTransfers: [String: FileTransferProgress] = [:]

    private var fileTransferTimeouts: [String: Task<Void, Never>] = [:]

    weak var clipboardMonitor: ClipboardMonitor?

    private var peerCountObserver: Any?
    private let pathMonitor = NWPathMonitor()
    private var lastPathSatisfied: Bool?
    private var pathRecoveryTask: Task<Void, Never>?

    private init() {
        peerCountObserver = NotificationCenter.default.addObserver(
            forName: .peerCountChanged, object: nil, queue: .main
        ) { [weak self] note in
            Task { @MainActor [weak self] in
                self?.isConnected = (note.object as? Int ?? 0) > 0
            }
        }
        pathMonitor.pathUpdateHandler = { [weak self] path in
            Task { @MainActor [weak self] in
                guard let self else { return }
                let hadPathUpdate = self.lastPathSatisfied != nil
                self.lastPathSatisfied = path.status == .satisfied
                guard hadPathUpdate,
                      path.status == .satisfied,
                      AirclipIdentity.shared.isPaired,
                      SyncModeStore.shared.mode.keepsLanServiceRunning else { return }
                self.pathRecoveryTask?.cancel()
                self.pathRecoveryTask = Task { @MainActor [weak self] in
                    try? await Task.sleep(for: .seconds(2))
                    guard !Task.isCancelled,
                          AirclipIdentity.shared.isPaired,
                          SyncModeStore.shared.mode.keepsLanServiceRunning else { return }
                    self?.refreshDiscovery()
                }
            }
        }
        pathMonitor.start(queue: DispatchQueue(label: "com.airclip.network-path"))
    }

    // MARK: - Connection lifecycle

    func connect() {
        guard SyncModeStore.shared.mode.keepsLanServiceRunning else {
            disconnect()
            return
        }
        LanServer.shared.start()
        LanBrowser.shared.start()
    }

    func disconnect() {
        pathRecoveryTask?.cancel()
        pathRecoveryTask = nil
        LanServer.shared.stop()
        LanBrowser.shared.stop()
        PeerManager.shared.disconnectAll()
        isConnected = false
    }

    func reconnect() {
        guard AirclipIdentity.shared.isPaired,
              SyncModeStore.shared.mode.keepsLanServiceRunning
        else { return }

        disconnect()
        connect()
    }

    /// Reconnect one paired device without interrupting other healthy peers.
    func reconnectDevice(_ deviceId: String) {
        guard AirclipIdentity.shared.isPaired,
              SyncModeStore.shared.mode.keepsLanServiceRunning,
              AirclipIdentity.shared.pairedDevices[deviceId] != nil
        else { return }

        PeerManager.shared.disconnectDevice(deviceId)
        PeerManager.shared.refreshDiscovery()
    }

    private func refreshDiscovery() {
        PeerManager.shared.refreshDiscovery()
    }

    // MARK: - Outbound

    func sendClipboard(packet: ClipboardPacket, prepared: Bool = false, isSaved: Bool = false, isExplicitShare: Bool = false) {
        guard SyncModeStore.shared.mode.allowsOutboundSync else { return }
        if packet.kind == .file, !prepared, let id = packet.file?.id {
            Task {
                var enriched = packet
                if let file = enriched.file {
                    enriched.file = await FileClipSource.enrichMedia(file)
                }
                if let thumbnail = await FileClipSource.thumbnail(for: id) {
                    enriched.file?.thumbnailBase64 = thumbnail.base64EncodedString()
                }
                sendClipboard(packet: enriched, prepared: true, isSaved: isSaved, isExplicitShare: isExplicitShare)
            }
            return
        }
        let myId = AirclipIdentity.shared.deviceId ?? ""
        let messageId = UUID()
        let timestamp = Date()
        LocalHistoryStore.shared.insert(
            packet,
            fromDeviceId: myId,
            isLocal: true,
            id: messageId,
            receivedAt: timestamp,
            isSaved: isSaved
        )
        PeerManager.shared.broadcast(
            packet: packet,
            messageId: messageId.uuidString,
            timestampMs: Int64(timestamp.timeIntervalSince1970 * 1000),
            fromDeviceId: myId
        )
        if PeerManager.shared.connectedCount > 0,
           packet.kind == .file || packet.kind == .image || isExplicitShare {
            StatusBarController.shared.showClipActivity(received: false, item: packet)
        }
    }

    // MARK: - Inbound

    func processInboundClip(
        ciphertextB64: String,
        nonceB64: String,
        fromDeviceId: String,
        timestampMs: Int64,
        messageId: String
    ) async {
        guard SyncModeStore.shared.mode.keepsLanServiceRunning else { return }
        do {
            let keys = try CryptoManager.shared.historyDecryptionKeys()
            let plaintext = try await InboundClipDecryptor.shared.decrypt(
                ciphertextBase64: ciphertextB64,
                publicKey: keys.publicKey,
                secretKey: keys.secretKey
            )

            let packet = ClipboardPacket.decode(from: plaintext)
                ?? ClipboardPacket(kind: ClipType.detect(plaintext).clipboardKind, text: plaintext)

            guard SyncModeStore.shared.mode.keepsLanServiceRunning else { return }

            LocalHistoryStore.shared.insert(
                packet,
                fromDeviceId: fromDeviceId,
                isLocal: false,
                id: UUID(uuidString: messageId) ?? UUID(),
                receivedAt: Date(timeIntervalSince1970: TimeInterval(timestampMs) / 1000)
            )

            if packet.kind == .file,
               let file = packet.file,
               file.size <= fileAutoDownloadMaxBytes,
               let receivedItem = LocalHistoryStore.shared.fileItem(id: file.id) {
                downloadFile(receivedItem)
            }

            if packet.kind != .file {
                clipboardMonitor?.markRemoteUpdateStart(packet: packet)
                ClipboardCapture.write(packet, to: NSPasteboard.general)
                clipboardMonitor?.markRemoteUpdateEnd()
            }
            let senderName = AirclipIdentity.shared.pairedDevices[fromDeviceId]?.deviceName
            StatusBarController.shared.showClipActivity(received: true, item: packet, senderName: senderName)
            PrivacyAnalytics.shared.record(.firstTransfer)
        } catch {
            PrivacyAnalytics.shared.record(.transferFailure)
        }
    }

    func processHistoryClip(
        ciphertextB64: String,
        nonceB64: String,
        timestampMs: Int64,
        messageId: String,
        fromDeviceId: String
    ) async {
        guard SyncModeStore.shared.mode.keepsLanServiceRunning else { return }
        do {
            let keys = try CryptoManager.shared.historyDecryptionKeys()
            let plaintext = try await InboundClipDecryptor.shared.decrypt(
                ciphertextBase64: ciphertextB64,
                publicKey: keys.publicKey,
                secretKey: keys.secretKey
            )

            let packet = ClipboardPacket.decode(from: plaintext)
                ?? ClipboardPacket(kind: ClipType.detect(plaintext).clipboardKind, text: plaintext)

            let receivedAt = Date(timeIntervalSince1970: TimeInterval(timestampMs) / 1000)
            LocalHistoryStore.shared.mergeHistoryItem(
                packet,
                fromDeviceId: fromDeviceId,
                receivedAt: receivedAt,
                messageId: messageId
            )
        } catch {}
    }

    func deleteHistoryItem(_ item: ClipboardItem) {
        let messageId = item.id.uuidString
        let timestampMs = Int64(item.receivedAt.timeIntervalSince1970 * 1000)
        HistoryMutationStore.recordDelete(
            messageId: messageId,
            fromDeviceId: item.fromDeviceId,
            timestampMs: timestampMs
        )
        LocalHistoryStore.shared.delete(
            messageId: messageId,
            fromDeviceId: item.fromDeviceId,
            timestampMs: timestampMs
        )
        PeerManager.shared.broadcastHistoryDelete(
            messageId: messageId,
            fromDeviceId: item.fromDeviceId,
            timestampMs: timestampMs
        )
    }

    func clearHistory() {
        let throughMs = Int64(Date().timeIntervalSince1970 * 1000)
        HistoryMutationStore.recordClear(throughMs: throughMs)
        let retainedFileIDs = LocalHistoryStore.shared.clear(throughMs: throughMs)
        DownloadLocationStore.shared.pruneDownloads(retaining: retainedFileIDs)
        PeerManager.shared.broadcastHistoryClear(throughMs: throughMs)
    }

    func applyHistoryDelete(messageId: String, fromDeviceId: String, timestampMs: Int64) {
        HistoryMutationStore.recordDelete(
            messageId: messageId,
            fromDeviceId: fromDeviceId,
            timestampMs: timestampMs
        )
        LocalHistoryStore.shared.delete(
            messageId: messageId,
            fromDeviceId: fromDeviceId,
            timestampMs: timestampMs
        )
    }

    func applyHistoryClear(throughMs: Int64) {
        HistoryMutationStore.recordClear(throughMs: throughMs)
        let retainedFileIDs = LocalHistoryStore.shared.clear(throughMs: throughMs)
        DownloadLocationStore.shared.pruneDownloads(retaining: retainedFileIDs)
    }

    private static func downloadedURL(for file: FileClipMetadata) -> URL? {
        DownloadLocationStore.shared.existingURL(for: file)
    }

    private static func downloadDestinationURL(for file: FileClipMetadata) -> URL? {
        DownloadLocationStore.shared.destinationURL(for: file)
    }

    private static func previewURL(for file: FileClipMetadata) -> URL? {
        guard file.isSafeForTransfer else { return nil }
        guard let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first else { return nil }
        let directory = base.appendingPathComponent("AirclipFilePreviews", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let ext = URL(fileURLWithPath: file.name).pathExtension
        return directory.appendingPathComponent(file.id + (ext.isEmpty ? "" : "." + ext))
    }

    func availablePreviewURL(for item: ClipboardItem) -> URL? {
        guard let file = item.fileMetadata, file.size <= filePreviewMaxBytes else { return nil }
        if item.isLocal { return FileClipSource.url(for: file.id) }
        guard let url = Self.previewURL(for: file),
              FileManager.default.fileExists(atPath: url.path),
              ((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? -1) == Int(file.size)
        else { return nil }
        return url
    }

    func previewFile(_ item: ClipboardItem) {
        guard let file = item.fileMetadata, file.size <= filePreviewMaxBytes,
              !item.isLocal,
              let peer = PeerManager.shared.peers[item.fromDeviceId],
              let destination = Self.previewURL(for: file)
        else { return }
        if FileManager.default.fileExists(atPath: destination.path),
           ((try? destination.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? -1) == Int(file.size) { return }
        let partial = destination.appendingPathExtension("part")
        var offset = Int64((try? partial.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        if offset > file.size {
            try? FileManager.default.removeItem(at: partial)
            offset = 0
        }
        fileTransfers[file.id] = FileTransferProgress(
            phase: .checking, received: offset, total: file.size, temporaryPreview: true
        )
        armFileTransferTimeout(for: file.id, sourceDeviceId: item.fromDeviceId)
        peer.sendFileMessage([
            "type": "file_request", "file_id": file.id, "offset": "\(offset)",
            "preview_limit": "\(file.size)", "preview_only": "true"
        ])
    }

    func clearPreviewFile(for item: ClipboardItem) {
        guard let file = item.fileMetadata else { return }
        cancelFileTransferTimeout(for: file.id)
        if !item.isLocal, let url = Self.previewURL(for: file) {
            try? FileManager.default.removeItem(at: url)
            try? FileManager.default.removeItem(at: url.appendingPathExtension("part"))
        }
        if fileTransfers[file.id]?.temporaryPreview == true { fileTransfers.removeValue(forKey: file.id) }
    }

    func availableFileURL(for item: ClipboardItem) -> URL? {
        guard let file = item.fileMetadata else { return nil }
        if item.isLocal { return FileClipSource.url(for: file.id) }
        guard let url = Self.downloadedURL(for: file), FileManager.default.fileExists(atPath: url.path) else { return nil }
        return url
    }

    func withAvailableFileURL<T>(for item: ClipboardItem, _ operation: (URL) throws -> T) rethrows -> T? {
        guard let file = item.fileMetadata else { return nil }
        if item.isLocal { return try FileClipSource.withAccess(to: file.id, operation) }
        guard let url = Self.downloadedURL(for: file), FileManager.default.fileExists(atPath: url.path) else { return nil }
        return try operation(url)
    }

    func downloadFile(_ item: ClipboardItem) {
        guard let file = item.fileMetadata else { return }
        let sourceName = AirclipIdentity.shared.pairedDevices[item.fromDeviceId]?.deviceName ?? "Source device"
        guard item.fromDeviceId != AirclipIdentity.shared.deviceId else {
            fileTransfers[file.id] = FileTransferProgress(
                phase: .failed("Original file is no longer available on this Mac"),
                received: 0,
                total: file.size
            )
            return
        }
        guard let peer = PeerManager.shared.peers[item.fromDeviceId] else {
            fileTransfers[file.id] = FileTransferProgress(
                phase: .failed("\(sourceName) is offline"), received: 0, total: file.size
            )
            return
        }
        guard let destination = Self.downloadDestinationURL(for: file) else {
            fileTransfers[file.id] = FileTransferProgress(
                phase: .failed("Download location is unavailable"), received: 0, total: file.size
            )
            return
        }
        let partial = destination.appendingPathExtension("part")
        var offset = Int64((try? partial.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        if offset > file.size {
            try? FileManager.default.removeItem(at: partial)
            offset = 0
        }
        fileTransfers[file.id] = FileTransferProgress(phase: .checking, received: offset, total: file.size)
        armFileTransferTimeout(for: file.id, sourceDeviceId: item.fromDeviceId)
        peer.sendFileMessage(["type": "file_request", "file_id": file.id, "offset": "\(offset)"])
    }

    private func armFileTransferTimeout(for fileId: String, sourceDeviceId: String) {
        cancelFileTransferTimeout(for: fileId)
        let sourceName = AirclipIdentity.shared.pairedDevices[sourceDeviceId]?.deviceName ?? "Source device"
        fileTransferTimeouts[fileId] = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(8))
            guard !Task.isCancelled, let self,
                  var transfer = self.fileTransfers[fileId]
            else { return }
            switch transfer.phase {
            case .checking:
                transfer.phase = .failed("No response from \(sourceName). Try again.")
            case .downloading:
                transfer.phase = .failed("Download from \(sourceName) was interrupted. Try again.")
            case .downloaded, .failed(_):
                self.fileTransferTimeouts.removeValue(forKey: fileId)
                return
            }
            self.fileTransfers[fileId] = transfer
            self.fileTransferTimeouts.removeValue(forKey: fileId)
        }
    }

    private func cancelFileTransferTimeout(for fileId: String) {
        fileTransferTimeouts.removeValue(forKey: fileId)?.cancel()
    }

    func handleFileRequest(_ json: [String: Any], peer: PeerConnection) {
        guard let id = json["file_id"] as? String,
              let offset = (json["offset"] as? String).flatMap(Int64.init), offset >= 0,
              let publicKey = peer.publicKey,
              let file = LocalHistoryStore.shared.fileMetadata(id: id),
              offset <= file.size
        else {
            peer.sendFileMessage(["type": "file_chunk", "file_id": json["file_id"] as? String ?? "", "error": "File unavailable"])
            return
        }
        let previewLimit = (json["preview_limit"] as? String).flatMap(Int64.init)
        let transferLimit: Int64
        if let previewLimit {
            guard previewLimit >= 0, previewLimit <= filePreviewMaxBytes, previewLimit == file.size else {
                peer.sendFileMessage(["type": "file_chunk", "file_id": id, "error": "Preview unavailable"])
                return
            }
            transferLimit = previewLimit
        } else {
            transferLimit = file.size
        }
        guard offset <= transferLimit else {
            peer.sendFileMessage(["type": "file_chunk", "file_id": id, "error": "Preview unavailable"])
            return
        }
        do {
            let sent = try FileClipSource.withAccess(to: id) { url in
                let values = try url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
                guard Int64(values.fileSize ?? -1) == file.size,
                      values.contentModificationDate.map({ Int64($0.timeIntervalSince1970 * 1000) }) == file.modifiedAtMs
                else { throw CocoaError(.fileReadCorruptFile) }
                let handle = try FileHandle(forReadingFrom: url)
                defer { try? handle.close() }
                try handle.seek(toOffset: UInt64(offset))
                let chunk = try handle.read(upToCount: Int(min(512 * 1024, transferLimit - offset))) ?? Data()
                let encrypted = try CryptoManager.shared.encrypt(data: chunk, recipientPublicKeyBase64: publicKey)
                peer.sendFileMessage([
                    "type": "file_chunk", "file_id": id, "offset": "\(offset)",
                    "ciphertext": encrypted.ciphertext.base64EncodedString(),
                    "done": String(offset + Int64(chunk.count) >= transferLimit),
                    "preview_only": String(previewLimit != nil)
                ])
                return true
            }
            guard sent == true else { throw CocoaError(.fileNoSuchFile) }
        } catch {
            peer.sendFileMessage(["type": "file_chunk", "file_id": id, "error": "File unavailable"])
        }
    }

    func handleFileChunk(_ json: [String: Any], peer: PeerConnection) {
        guard let id = json["file_id"] as? String,
              var state = fileTransfers[id],
              state.phase == .checking || state.phase == .downloading,
              let item = LocalHistoryStore.shared.fileItem(id: id),
              item.fromDeviceId == peer.deviceId,
              let file = item.fileMetadata
        else { return }
        let previewOnly = state.temporaryPreview || (json["preview_only"] as? String == "true")
        guard !previewOnly || file.size <= filePreviewMaxBytes,
              let destination = previewOnly ? Self.previewURL(for: file) : Self.downloadDestinationURL(for: file)
        else { return }
        if let error = json["error"] as? String {
            cancelFileTransferTimeout(for: id)
            if error == "File unavailable" {
                let sourceName = AirclipIdentity.shared.pairedDevices[item.fromDeviceId]?.deviceName ?? "source device"
                state.phase = .failed("File unavailable on \(sourceName)")
            } else {
                state.phase = .failed(error)
            }
            fileTransfers[id] = state
            return
        }
        guard let offset = (json["offset"] as? String).flatMap(Int64.init), offset == state.received,
              let ciphertext = json["ciphertext"] as? String
        else {
            cancelFileTransferTimeout(for: id)
            state.phase = .failed("Transfer interrupted")
            fileTransfers[id] = state
            return
        }
        let chunk = ciphertext.isEmpty && file.size == 0
            ? Data()
            : (try? CryptoManager.shared.decryptData(ciphertextBase64: ciphertext))
        guard let chunk, offset >= 0, offset <= file.size, Int64(chunk.count) <= file.size - offset else {
            cancelFileTransferTimeout(for: id)
            state.phase = .failed("Transfer interrupted")
            fileTransfers[id] = state
            return
        }
        let partial = destination.appendingPathExtension("part")
        do {
            if !FileManager.default.fileExists(atPath: partial.path) {
                FileManager.default.createFile(atPath: partial.path, contents: nil)
            }
            let handle = try FileHandle(forWritingTo: partial)
            defer { try? handle.close() }
            try handle.seek(toOffset: UInt64(offset))
            try handle.write(contentsOf: chunk)
            state.received += Int64(chunk.count)
            state.phase = .downloading
            if json["done"] as? Bool == true || json["done"] as? String == "true" {
                guard state.received == file.size else { throw CocoaError(.fileReadCorruptFile) }
                if FileManager.default.fileExists(atPath: destination.path) { try FileManager.default.removeItem(at: destination) }
                try FileManager.default.moveItem(at: partial, to: destination)
                if !previewOnly {
                    DownloadLocationStore.shared.recordCompletedFile(destination, id: file.id)
                }
                state.phase = .downloaded
                state.temporaryPreview = previewOnly
                cancelFileTransferTimeout(for: id)
            } else {
                peer.sendFileMessage([
                    "type": "file_request", "file_id": id, "offset": "\(state.received)",
                    "preview_limit": previewOnly ? "\(file.size)" : "",
                    "preview_only": String(previewOnly)
                ].filter { !$0.value.isEmpty })
                armFileTransferTimeout(for: id, sourceDeviceId: item.fromDeviceId)
            }
            fileTransfers[id] = state
        } catch {
            cancelFileTransferTimeout(for: id)
            state.phase = .failed("Could not save file")
            fileTransfers[id] = state
        }
    }
}

@MainActor
enum ManualClipboardSender {
    static func sendCurrentClipboard() {
        guard SyncModeStore.shared.mode.allowsOutboundSync else {
            NSSound.beep()
            return
        }
        let packets = ClipboardCapture.readCurrentPackets(from: NSPasteboard.general)
        guard !packets.isEmpty else {
            NSSound.beep()
            return
        }
        for packet in packets {
            send(packet)
        }
    }

    private static func send(_ packet: ClipboardPacket) {
        guard SyncModeStore.shared.mode.allowsOutboundSync
        else {
            NSSound.beep()
            return
        }

        SyncEngine.shared.sendClipboard(packet: packet, isExplicitShare: true)
    }

}

// MARK: - PeerCount notification

extension Notification.Name {
    static let peerCountChanged = Notification.Name("com.airclip.peerCountChanged")
}

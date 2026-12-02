import AppKit
import CryptoKit
import ImageIO

/// Polls NSPasteboard every 500 ms and publishes new local copies to SyncEngine.
/// Implements all loop-prevention rules.
@MainActor
final class ClipboardMonitor {
    static let shared = ClipboardMonitor()

    /// Set true before writing a remote payload to NSPasteboard so the
    /// resulting change-count bump is ignored.
    private(set) var remoteUpdateInProgress = false

    /// Set true before a tap-to-copy write so the resulting change is ignored.
    private var isSuppressed = false

    /// Some clipboard utilities write the same pasteboard contents again later.
    /// Remember remote content so those writes cannot be broadcast as local copies.
    private var recentRemoteFingerprints: [Data] = []
    private var remoteFingerprintSet = Set<Data>()
    private let maxRemoteFingerprints = 50

    private var timer: Timer?
    private var lastChangeCount: Int = NSPasteboard.general.changeCount

    weak var syncEngine: SyncEngine?

    private init() {}

    // MARK: - Lifecycle

    func start() {
        guard timer?.isValid != true else { return }
        lastChangeCount = NSPasteboard.general.changeCount
        let timer = Timer(timeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in self?.poll() }
        }
        timer.tolerance = 0.1
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    func stop() {
        timer?.invalidate()
        timer = nil
    }

    func restart() {
        stop()
        start()
    }

    // MARK: - Loop-prevention API

    /// Call before writing to NSPasteboard from a tap-to-copy action.
    func suppressNextChange() {
        isSuppressed = true
    }

    /// Call before writing a known packet from history so the immediate
    /// change-count bump is ignored.
    func suppressPacket(_ packet: ClipboardPacket) {
        isSuppressed = true
    }

    /// Call before writing a remote update to NSPasteboard.
    func markRemoteUpdateStart(packet: ClipboardPacket) {
        remoteUpdateInProgress = true
        guard packet.kind != .file else { return }
        let fingerprint = fingerprintHash(for: packet)
        guard remoteFingerprintSet.insert(fingerprint).inserted else { return }
        recentRemoteFingerprints.append(fingerprint)
        if recentRemoteFingerprints.count > maxRemoteFingerprints {
            remoteFingerprintSet.remove(recentRemoteFingerprints.removeFirst())
        }
    }

    /// The pasteboard write is synchronous. Consume its change count now so a
    /// real copy made before the next poll is not mistaken for the remote write.
    func markRemoteUpdateEnd() {
        lastChangeCount = NSPasteboard.general.changeCount
        remoteUpdateInProgress = false
    }

    // MARK: - Polling

    private func poll() {
        let current = NSPasteboard.general.changeCount
        guard current != lastChangeCount else { return }
        lastChangeCount = current

        let explicitShare = NSPasteboard.general.data(forType: NSPasteboard.PasteboardType("com.airclip.share-files")) != nil
        guard SyncModeStore.shared.mode.allowsAutomaticCapture ||
              (explicitShare && SyncModeStore.shared.mode.allowsOutboundSync) else { return }

        // Rule 1: remote update wrote to the clipboard — skip
        if remoteUpdateInProgress {
            remoteUpdateInProgress = false
            return
        }

        // Rule 1b: tap-to-copy suppression
        if isSuppressed {
            isSuppressed = false
            return
        }

        let packets = ClipboardCapture.readCurrentPackets(from: NSPasteboard.general)
        for packet in packets where
            packet.kind == .file ||
            !remoteFingerprintSet.contains(fingerprintHash(for: packet)) {
            syncEngine?.sendClipboard(packet: packet)
        }

    }

    private func fingerprintHash(for packet: ClipboardPacket) -> Data {
        if packet.kind == .image, let data = packet.imageData,
           let source = CGImageSourceCreateWithData(data as CFData, nil),
           let image = CGImageSourceCreateImageAtIndex(source, 0, nil) {
            // Incoming PNG/JPEG is written to NSPasteboard as TIFF by NSImage.
            // Hash rendered pixels so the encoding change cannot create a new clip.
            let side = 256
            var pixels = [UInt8](repeating: 0, count: side * side * 4)
            let rendered = pixels.withUnsafeMutableBytes { bytes -> Bool in
                guard let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
                      let context = CGContext(
                        data: bytes.baseAddress, width: side, height: side,
                        bitsPerComponent: 8, bytesPerRow: side * 4,
                        space: colorSpace,
                        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                      ) else { return false }
                context.interpolationQuality = .high
                context.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
                return true
            }
            if rendered {
                var dimensionData = Data()
                var width = UInt64(image.width).bigEndian
                var height = UInt64(image.height).bigEndian
                withUnsafeBytes(of: &width) { dimensionData.append(contentsOf: $0) }
                withUnsafeBytes(of: &height) { dimensionData.append(contentsOf: $0) }
                dimensionData.append(contentsOf: pixels)
                return Data(SHA256.hash(data: dimensionData))
            }
        }
        return Data(SHA256.hash(data: Data(packet.fingerprint.utf8)))
    }
}

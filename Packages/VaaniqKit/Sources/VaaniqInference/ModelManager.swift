import Combine
import CryptoKit
import Foundation
import Security

/// A downloadable on-device model. Integrity is pinned (size + SHA-256)
/// wherever the publisher's values could be verified; unpinned models
/// are labelled as such in Settings and use trust-on-first-use: the
/// SHA-256 computed at first download is stored and enforced afterwards.
public struct ModelOption: Identifiable, Equatable {
    public let id: String
    public let displayName: String
    public let detail: String
    public let downloadURL: URL
    public let fileName: String
    /// Exact size when verified against the publisher; nil = unpinned.
    public let expectedBytes: Int64?
    /// Pinned SHA-256 when verified; nil = unpinned (see type doc).
    public let expectedSHA256: String?
    /// Honest size/RAM guidance shown in Settings.
    public let sizeLabel: String
    public let ramLabel: String

    public var isPinned: Bool { expectedBytes != nil && expectedSHA256 != nil }
}

public enum ModelCatalog {
    /// Qwen2.5-0.5B-Instruct GGUF Q4_K_M. Size + SHA-256 verified against
    /// Hugging Face (LFS etag) on 2026-12-30.
    public static let qwen05B = ModelOption(
        id: "qwen2.5-0.5b",
        displayName: "Qwen2.5 0.5B (recommended)",
        detail: "Fastest, lightest. Great for commands and short answers.",
        downloadURL: URL(string:
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf")!,
        fileName: "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        expectedBytes: 491_400_032,
        expectedSHA256: "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        sizeLabel: "469 MiB download",
        ramLabel: "~600 MB RAM while generating")

    /// Qwen2.5-1.5B-Instruct GGUF Q4_K_M (~1.12 GB). Smarter, slower,
    /// hungrier. Exact publisher size/SHA-256 could not be verified from
    /// Hugging Face at build time (2026-12-30), so this option is
    /// UNPINNED: Vaaniq checks the GGUF magic + plausible size, records
    /// the SHA-256 on first download (trust-on-first-use), and enforces
    /// it on every later load. Settings labels it clearly. Pin the real
    /// values here once verified — do not guess a hash.
    public static let qwen15B = ModelOption(
        id: "qwen2.5-1.5b",
        displayName: "Qwen2.5 1.5B (smarter, heavier)",
        detail: "Better reasoning and multilingual replies. Needs a newer "
            + "iPhone; expect slower replies and more battery use. "
            + "Integrity pin pending verification (trust-on-first-use).",
        downloadURL: URL(string:
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf")!,
        fileName: "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        expectedBytes: nil,
        expectedSHA256: nil,
        sizeLabel: "~1.12 GB download",
        ramLabel: "~1.6–1.9 GB RAM while generating")

    public static let all: [ModelOption] = [qwen05B, qwen15B]
}

/// Downloads and manages the selected Qwen GGUF model. Models are NOT
/// bundled in the app; each is fetched once from Hugging Face, verified,
/// and stored in Application Support, excluded from iCloud backup.
/// Switching models keeps the other file on disk until deleted.
@MainActor
public final class ModelManager: NSObject, ObservableObject {
    public enum State: Equatable {
        case notDownloaded
        case downloading(progress: Double)
        case ready
        case failed(String)
    }

    public static let selectionKey = "vaaniq.selectedModelID"

    @Published public private(set) var state: State = .notDownloaded
    @Published public private(set) var selected: ModelOption

    private var downloadTask: URLSessionDownloadTask?
    private var downloadingOption: ModelOption?
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.default
        config.allowsCellularAccess = true
        config.waitsForConnectivity = true
        return URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }()

    public override init() {
        let savedID = UserDefaults.standard.string(forKey: Self.selectionKey)
        selected = ModelCatalog.all.first { $0.id == savedID } ?? ModelCatalog.qwen05B
        super.init()
        refreshState()
    }

    public func select(_ option: ModelOption) {
        guard option.id != selected.id else { return }
        cancelDownload()
        selected = option
        UserDefaults.standard.set(option.id, forKey: Self.selectionKey)
        refreshState()
    }

    public func modelURLOnDisk(for option: ModelOption) -> URL {
        let base = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent(option.fileName)
    }

    public var modelURLOnDisk: URL { modelURLOnDisk(for: selected) }

    public var isReady: Bool { state == .ready }

    public func isDownloaded(_ option: ModelOption) -> Bool {
        guard let size = fileSize(at: modelURLOnDisk(for: option)), size > 0 else {
            return false
        }
        if let expected = option.expectedBytes { return size == expected }
        return size > 900_000_000 && size < 1_400_000_000  // 1.5B plausibility range
    }

    public func refreshState() {
        if case .downloading = state {
            return  // never mark ready mid-download/replacement
        }
        if isDownloaded(selected) {
            state = .ready
        } else if case .downloading = state {
            // keep progress
        } else if case .failed = state {
            // keep the failure visible until user retries/selects
        } else {
            state = .notDownloaded
        }
    }

    public func startDownload() {
        guard downloadTask == nil else { return }
        downloadingOption = selected
        state = .downloading(progress: 0)
        let task = session.downloadTask(with: selected.downloadURL)
        downloadTask = task
        task.resume()
    }

    public func cancelDownload() {
        downloadTask?.cancel()
        downloadTask = nil
        downloadingOption = nil
        if case .downloading = state { state = .notDownloaded }
    }

    public func deleteModel(_ option: ModelOption? = nil) {
        let target = option ?? selected
        if downloadingOption?.id == target.id { cancelDownload() }
        let url = modelURLOnDisk(for: target)
        let removed = (try? FileManager.default.removeItem(at: url)) != nil
            || !FileManager.default.fileExists(atPath: url.path)
        guard removed else {
            state = .failed("Couldn't delete the model file.")
            return
        }
        // Clear trust-on-first-use so a legitimately changed model can
        // be re-downloaded instead of failing forever.
        Self.clearTOFU(for: target)
        if target.id == selected.id { state = .notDownloaded }
    }

    /// Re-verify integrity before the engine loads the file (hashing is
    /// done off the main actor). Pinned models must match size+SHA;
    /// unpinned must match the recorded TOFU SHA.
    public func verifySelectedForLoad() async -> Bool {
        let option = selected
        let url = modelURLOnDisk(for: option)
        guard isDownloaded(option) else { return false }
        let sha = await Task.detached(priority: .userInitiated) {
            Self.sha256Hex(ofFileAt: url)
        }.value
        guard let sha else { return false }
        if let expected = option.expectedSHA256 { return sha == expected }
        if let recorded = Self.tofuSHA(for: option) { return sha == recorded }
        // Downloaded before TOFU existed: magic first, then record.
        guard Self.hasGGUFMagic(at: url) else { return false }
        return Self.recordTOFU(sha, for: option)
    }

    /// Streaming SHA-256 (constant memory, safe for GB files).
    nonisolated static func sha256Hex(ofFileAt url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        var hasher = SHA256()
        while true {
            do {
                guard let chunk = try handle.read(upToCount: 1 << 20),
                      !chunk.isEmpty else { break }
                hasher.update(data: chunk)
            } catch {
                return nil  // never hash a prefix and call it the file
            }
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    /// GGUF files start with the magic bytes "GGUF".
    nonisolated static func hasGGUFMagic(at url: URL) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: url),
              let head = try? handle.read(upToCount: 4) else { return false }
        try? handle.close()
        return head == Data("GGUF".utf8)
    }

    private func fileSize(at url: URL) -> Int64? {
        (try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? Int64
    }

    // Trust-on-first-use SHA lives in the Keychain (not UserDefaults,
    // which is backed up and tamperable).
    private static func tofuAccount(for option: ModelOption) -> String {
        "vaaniq.model.tofu.\(option.id)"
    }

    static func tofuSHA(for option: ModelOption) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: tofuAccount(for: option),
            kSecAttrSynchronizable as String: false,
            kSecReturnData as String: true,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data
        else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    static func recordTOFU(_ sha: String, for option: ModelOption) -> Bool {
        clearTOFU(for: option)
        let add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: tofuAccount(for: option),
            kSecValueData as String: Data(sha.utf8),
            kSecAttrAccessible as String:
                kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecAttrSynchronizable as String: false,
        ]
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }

    static func clearTOFU(for option: ModelOption) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "dev.sinan.vaaniq",
            kSecAttrAccount as String: tofuAccount(for: option),
        ]
        _ = SecItemDelete(query as CFDictionary)
    }
}

extension ModelManager: URLSessionDownloadDelegate {
    public nonisolated func urlSession(_ session: URLSession,
                                downloadTask: URLSessionDownloadTask,
                                didWriteData bytesWritten: Int64,
                                totalBytesWritten: Int64,
                                totalBytesExpectedToWrite: Int64) {
        Task { @MainActor in
            guard downloadTask === self.downloadTask,
                  let option = self.downloadingOption else { return }
            let fallback: Int64 = option.expectedBytes ?? 1_120_000_000
            let total = totalBytesExpectedToWrite > 0
                ? totalBytesExpectedToWrite : fallback
            // Disk-fill guard: cancel if the server sends far more
            // than the pinned/plausible size.
            let cap = option.expectedBytes.map { Int64(Double($0) * 1.05) } ?? 1_400_000_000
            if totalBytesWritten > cap {
                downloadTask.cancel()
                self.downloadTask = nil
                self.downloadingOption = nil
                self.state = .failed("Download exceeded expected size and was cancelled.")
                return
            }
            let progress = Double(totalBytesWritten) / Double(total)
            self.state = .downloading(progress: min(progress, 1))
        }
    }

    public nonisolated func urlSession(_ session: URLSession,
                                downloadTask: URLSessionDownloadTask,
                                didFinishDownloadingTo location: URL) {
        // Move synchronously: `location` is deleted when this returns.
        let fm = FileManager.default
        let staging = fm.temporaryDirectory
            .appendingPathComponent("vaaniq-download-\(UUID().uuidString).gguf")
        let httpOK = (downloadTask.response as? HTTPURLResponse)
            .map { (200..<300).contains($0.statusCode) } ?? false
        do {
            try fm.moveItem(at: location, to: staging)
        } catch {
            Task { @MainActor in
                guard downloadTask === self.downloadTask else { return }
                self.downloadTask = nil
                self.downloadingOption = nil
                self.state = .failed(error.localizedDescription)
            }
            return
        }
        Task { @MainActor in
            guard downloadTask === self.downloadTask,
                  let option = self.downloadingOption else {
                try? fm.removeItem(at: staging)
                return
            }
            defer {
                // Identity-checked: a newer download must not be
                // orphaned by this task's cleanup.
                if downloadTask === self.downloadTask {
                    self.downloadTask = nil
                    self.downloadingOption = nil
                }
            }
            guard httpOK else {
                try? fm.removeItem(at: staging)
                self.state = .failed("Download failed (server error). Try again on Wi-Fi.")
                return
            }
            // Verify in STAGING, off the main actor, before the file
            // ever reaches its final path — an unverified model can
            // never be seen as "ready" or loaded, and a failed
            // re-download cannot destroy a previously good model.
            let size = (try? fm.attributesOfItem(atPath: staging.path))?[.size]
                as? Int64 ?? 0
            let sha = await Task.detached(priority: .userInitiated) {
                Self.sha256Hex(ofFileAt: staging)
            }.value
            // Cancel/delete/select during hashing must win: re-check
            // identity before recording TOFU or installing.
            guard downloadTask === self.downloadTask,
                  self.downloadingOption?.id == option.id else {
                try? fm.removeItem(at: staging)
                return
            }
            let valid: Bool
            if let expectedBytes = option.expectedBytes,
               let expectedSHA = option.expectedSHA256 {
                valid = size == expectedBytes && sha == expectedSHA
            } else if Self.hasGGUFMagic(at: staging),
                      size > 900_000_000, size < 1_400_000_000, let sha {
                if let recorded = Self.tofuSHA(for: option) {
                    valid = recorded == sha
                } else {
                    valid = Self.recordTOFU(sha, for: option)
                }
            } else {
                valid = false
            }
            guard valid else {
                try? fm.removeItem(at: staging)
                self.state = .failed(
                    "Download failed integrity check and was deleted. Try again on Wi-Fi.")
                return
            }
            let destination = self.modelURLOnDisk(for: option)
            do {
                try fm.createDirectory(at: destination.deletingLastPathComponent(),
                                       withIntermediateDirectories: true)
                if fm.fileExists(atPath: destination.path) {
                    try fm.removeItem(at: destination)
                }
                try fm.moveItem(at: staging, to: destination)
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                var mutableDestination = destination
                try? mutableDestination.setResourceValues(values)
                // Direct assignment: refreshState() intentionally
                // ignores the .downloading state.
                self.state = self.isDownloaded(option) ? .ready : .notDownloaded
            } catch {
                try? fm.removeItem(at: staging)
                self.state = .failed(error.localizedDescription)
            }
        }
    }

    public nonisolated func urlSession(_ session: URLSession,
                                task: URLSessionTask,
                                didCompleteWithError error: Error?) {
        guard let error, (error as NSError).code != NSURLErrorCancelled else { return }
        Task { @MainActor in
            guard task === self.downloadTask else { return }
            self.downloadTask = nil
            self.downloadingOption = nil
            self.state = .failed(error.localizedDescription)
        }
    }
}

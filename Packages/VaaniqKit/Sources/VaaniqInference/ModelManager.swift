import CryptoKit
import Foundation

/// Downloads and manages the Qwen GGUF model. The model is NOT bundled
/// in the app (it would make every sideload ~500 MB); it is fetched once
/// from Hugging Face on first launch, size-verified, and stored in
/// Application Support, excluded from iCloud backup.
@MainActor
public final class ModelManager: NSObject, ObservableObject {
    public enum State: Equatable {
        case notDownloaded
        case downloading(progress: Double)
        case ready
        case failed(String)
    }

    // Qwen2.5-0.5B-Instruct, GGUF Q4_K_M. Verified size on Hugging Face
    // (X-Linked-Size) on 2026-12-30: 491,400,032 bytes (~469 MiB).
    public static let modelURL = URL(string:
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf")!
    public static let expectedBytes: Int64 = 491_400_032
    /// SHA-256 of the GGUF (Hugging Face LFS etag, verified 2026-12-30).
    /// A download that doesn't match is deleted, never loaded: a tampered
    /// model is treated as hostile input, not as data.
    public static let expectedSHA256 =
        "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    public static let fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf"

    @Published public private(set) var state: State = .notDownloaded

    private var downloadTask: URLSessionDownloadTask?
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.default
        config.allowsCellularAccess = true
        config.waitsForConnectivity = true
        return URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }()

    public var modelURLOnDisk: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent(Self.fileName)
    }

    public var isReady: Bool { state == .ready }

    public init() {
        super.init()
        refreshState()
    }

    public func refreshState() {
        if let size = fileSize(at: modelURLOnDisk), size == Self.expectedBytes {
            state = .ready
        } else if case .downloading = state {
            // keep progress
        } else {
            state = .notDownloaded
        }
    }

    public func startDownload() {
        guard downloadTask == nil else { return }
        state = .downloading(progress: 0)
        let task = session.downloadTask(with: Self.modelURL)
        downloadTask = task
        task.resume()
    }

    public func cancelDownload() {
        downloadTask?.cancel()
        downloadTask = nil
        state = .notDownloaded
    }

    public func deleteModel() {
        try? FileManager.default.removeItem(at: modelURLOnDisk)
        state = .notDownloaded
    }

    /// Streaming SHA-256 (constant memory, safe for a 469 MB file).
    nonisolated static func sha256Hex(ofFileAt url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        var hasher = SHA256()
        while let chunk = try? handle.read(upToCount: 1 << 20), !chunk.isEmpty {
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    private func fileSize(at url: URL) -> Int64? {
        (try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? Int64
    }
}

extension ModelManager: URLSessionDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession,
                                downloadTask: URLSessionDownloadTask,
                                didWriteData bytesWritten: Int64,
                                totalBytesWritten: Int64,
                                totalBytesExpectedToWrite: Int64) {
        let total = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : Self.expectedBytes
        let progress = Double(totalBytesWritten) / Double(total)
        Task { @MainActor in self.state = .downloading(progress: min(progress, 1)) }
    }

    nonisolated func urlSession(_ session: URLSession,
                                downloadTask: URLSessionDownloadTask,
                                didFinishDownloadingTo location: URL) {
        // Move synchronously: `location` is deleted when this returns.
        let fm = FileManager.default
        let destination = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent(Self.fileName)
        do {
            try fm.createDirectory(at: destination.deletingLastPathComponent(),
                                   withIntermediateDirectories: true)
            if fm.fileExists(atPath: destination.path) {
                try fm.removeItem(at: destination)
            }
            try fm.moveItem(at: location, to: destination)

            // Size check guards against truncated/corrupt downloads.
            let size = (try fm.attributesOfItem(atPath: destination.path))[.size] as? Int64 ?? 0
            guard size == Self.expectedBytes,
                  Self.sha256Hex(ofFileAt: destination) == Self.expectedSHA256 else {
                try? fm.removeItem(at: destination)
                Task { @MainActor in
                    self.downloadTask = nil
                    self.state = .failed("Download failed integrity check (size/SHA-256 mismatch) and was deleted. Try again on Wi-Fi.")
                }
                return
            }
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var mutableDestination = destination
            try? mutableDestination.setResourceValues(values)

            Task { @MainActor in
                self.downloadTask = nil
                self.state = .ready
            }
        } catch {
            Task { @MainActor in
                self.downloadTask = nil
                self.state = .failed(error.localizedDescription)
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession,
                                task: URLSessionTask,
                                didCompleteWithError error: Error?) {
        guard let error, (error as NSError).code != NSURLErrorCancelled else { return }
        Task { @MainActor in
            self.downloadTask = nil
            self.state = .failed(error.localizedDescription)
        }
    }
}

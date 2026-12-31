// swift-tools-version: 5.9
import PackageDescription

// VaaniqKit: modular, layered architecture.
//   VaaniqCore      Domain: actions, custom actions, encrypted memory,
//                   languages, validation bridge to Rust, security primitives.
//   VaaniqVoice     Data: Apple Speech STT + AVSpeechSynthesizer TTS.
//   VaaniqInference Data: llama.cpp engine + model download/integrity.
//   VaaniqActions   Data: EventKit, Mail composer, Gmail API.
//   VaaniqCoreFFI   C surface of the Rust vaaniq-core static library.
// The app target is Presentation only (SwiftUI + view model / composition root).
let package = Package(
    name: "VaaniqKit",
    platforms: [.iOS(.v17)],
    products: [
        .library(name: "VaaniqCore", targets: ["VaaniqCore"]),
        .library(name: "VaaniqVoice", targets: ["VaaniqVoice"]),
        .library(name: "VaaniqInference", targets: ["VaaniqInference"]),
        .library(name: "VaaniqActions", targets: ["VaaniqActions"]),
    ],
    dependencies: [
        // llama.cpp via mattt/llama.swift: ggml-org/llama.cpp removed its
        // Package.swift, so we consume the official precompiled XCFramework
        // through this semver wrapper (llama.swift 3.0.0 = llama.cpp v1.0.0,
        // XCFramework checksum pinned in its manifest). Exact pin for
        // reproducible CI; bump deliberately after reviewing upstream
        // release notes. iOS device slice only (no Simulator) — CI builds
        // for generic/platform=iOS, which matches.
        .package(url: "https://github.com/mattt/llama.swift", exact: "3.0.0"),
    ],
    targets: [
        .target(
            name: "VaaniqCoreFFI",
            publicHeadersPath: "include"
        ),
        .target(
            name: "VaaniqCore",
            dependencies: ["VaaniqCoreFFI"]
        ),
        .target(name: "VaaniqVoice"),
        .target(
            name: "VaaniqInference",
            dependencies: [
                .product(name: "LlamaSwift", package: "llama.swift"),
            ]
        ),
        .target(
            name: "VaaniqActions",
            dependencies: ["VaaniqCore"]
        ),
        .testTarget(
            name: "VaaniqCoreTests",
            dependencies: ["VaaniqCore"]
        ),
    ]
)

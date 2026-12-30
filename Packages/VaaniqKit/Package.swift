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
        // Pinned: llama.cpp has no stable semver tags for SwiftPM; pin to a
        // known-good revision and bump deliberately (see SECURITY.md).
        // TODO(owner): replace branch pin with exact revision after first
        // green CI build, then commit Package.resolved.
        .package(url: "https://github.com/ggml-org/llama.cpp", branch: "master"),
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
                .product(name: "llama", package: "llama.cpp"),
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

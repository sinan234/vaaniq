# Changelog

All notable changes follow [Keep a Changelog](https://keepachangelog.com)
and [Semantic Versioning](https://semver.org).

## [Unreleased]

### Fixed
- iOS build dependency resolution: ggml-org/llama.cpp removed its
  `Package.swift`, so llama.cpp now comes via mattt/llama.swift
  (exact-pinned 3.0.0 = llama.cpp v1.0.0, official XCFramework,
  iOS device slice only).

## [0.2.0] - 2026-12-30

### Added
- **Custom Actions**: user-defined "when I say X, do Y" voice commands
  (open URL/app scheme, run Shortcut, speak text, create reminder),
  matched deterministically in the Rust core before keyword parsing and
  the LLM, with `{input}` substitution; Settings editor + starter rules.
- **Encrypted on-device memory**: "remember that…", "what did I tell
  you about…", "forget…"; AES-256-GCM at rest with Keychain key,
  complete Data Protection, no backup; keyword retrieval injected into
  chat prompts; Settings view/delete.
- **Multilingual** speech: English (India), Malayalam, Hindi, Tamil,
  Arabic — recognition, TTS, and model reply language from one picker.
- **Model picker**: Qwen2.5 0.5B (default, SHA-256 pinned) or 1.5B
  (~1.12 GB, smarter/heavier; integrity pin pending publisher
  verification, trust-on-first-use SHA enforced and labelled).
- **Widgets**: Home Screen + Lock Screen tap-to-talk (vaaniq://listen).
- **Conversation export/share** and clear-history with confirmation.
- Rust core 0.2.0: custom-action matcher, memory commands, new tests.
- Fixed Xcode project local-package reference (VaaniqKit).

## [0.1.0] - 2026-12-30

### Added
- SwiftUI Vaaniq UI: reactive orb (listening/thinking/speaking), streaming
  transcript, push-to-talk + typed input, VoiceOver labels.
- On-device inference: Qwen2.5-0.5B-Instruct (GGUF Q4_K_M) via llama.cpp
  with Metal acceleration and streaming tokens; first-launch model
  download with size + SHA-256 integrity verification.
- Rust `vaaniq-core`: tool-call extraction/validation (allow-listed
  actions), deterministic keyword intent fallback, unit tests, C FFI.
- Actions: send email (system composer, confirm-before-send), read email
  via Gmail API client (OAuth wiring documented), EventKit reminders and
  calendar events, open URL/app.
- App Intent + App Shortcut ("Ask Vaaniq") for Action Button / Siri.
- Modular architecture: VaaniqKit Swift package (Core / Voice / Inference /
  Actions), Clean Architecture + MVVM. See ARCHITECTURE.md.
- Security: Keychain token storage (WhenUnlockedThisDeviceOnly), strict
  ATS, optional Face ID gate, jailbreak/debugger signals, privacy
  manifest. See SECURITY.md.
- CI: GitHub Actions macOS build producing an unsigned IPA artifact
  (release asset on version tags), Rust fmt/clippy/test, SwiftLint.

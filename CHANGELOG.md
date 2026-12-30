# Changelog

All notable changes follow [Keep a Changelog](https://keepachangelog.com)
and [Semantic Versioning](https://semver.org).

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

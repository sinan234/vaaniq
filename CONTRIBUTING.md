# Contributing

## Ground rules
- No secrets in the repo, ever (tokens, `.p8`/`.p12`, provisioning profiles).
  CI runs secret scanning; a leaked credential must be rotated, not just deleted.
- Model output is untrusted input. New actions must go through the Rust
  core allow-list + validation, and anything irreversible needs an explicit
  user confirmation in the UI.
- Keep layers clean: Presentation (`App/`) → Domain (`VaaniqCore`) →
  Data (`VaaniqVoice` / `VaaniqInference` / `VaaniqActions`). No singletons
  outside the composition root (`VaaniqViewModel`).
- Privacy: no analytics, no logging of transcripts/email content/tokens.

## Development
You need a Mac with Xcode 16+ and Rust (`rustup target add aarch64-apple-ios
aarch64-apple-ios-sim`) to build locally — or use the GitHub Actions workflow
and sideload the unsigned IPA (see README, "Install without a Mac").

```bash
# Rust core
cd Rust/vaaniq-core && cargo test && cargo clippy --all-targets -- -D warnings

# Swift package tests (macOS; FFI tests need libvaaniq_core.a linked by the app)
cd Packages/VaaniqKit && swift test
```

## Pull requests
- Conventional, scoped commits; update CHANGELOG.md under "Unreleased".
- New behaviour needs tests (Rust core especially — it is the safety boundary).
- SwiftLint clean (`swiftlint lint --strict`), `cargo fmt` clean.

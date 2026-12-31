<div align="center">

# 🎙️ Vaaniq

### Your voice. Your phone. Your AI — entirely on-device.

An open-source voice assistant that thinks **on your phone, offline**.
Not Siri: open the app, speak, and run *your own* customizable actions.
No account, no cloud, no subscription.

[![CI](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml/badge.svg)](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![iOS 17+](https://img.shields.io/badge/iOS-17%2B-blue.svg)](https://developer.apple.com/ios/)
[![Offline-first](https://img.shields.io/badge/offline--first-yes-green.svg)](#privacy--security)

</div>

*Vaaniq* — from *vaani*, "voice" in Sanskrit, Hindi & Malayalam.
Inspired by Stanford's [OpenJarvis](https://github.com/open-jarvis/OpenJarvis)
(which targets computers); Vaaniq is the pocket-native take.

## ✨ Features

- **🎛️ Custom Actions — "when I say X, do Y"**: your own voice
  commands (open URL/app, run a Shortcut, speak text, set a reminder,
  `{input}` substitution). Matched deterministically in the Rust core
  before the LLM — instant and exactly as you defined it.
- **🧠 Encrypted memory**: *"remember that…"*, *"what did I tell you
  about…"*, *"forget…"*. AES-256-GCM, Keychain key, never uploaded,
  view/delete in Settings.
- **🌏 Multilingual**: English (India), Malayalam, Hindi, Tamil, Arabic
  — recognition, replies, and model language from one picker.
- **📱 Widgets + Action Button**: Home/Lock Screen tap-to-talk.
- **Reminders, calendar, email drafts** (you review and tap Send),
  opening sites, conversation export — all with spoken replies.
- **Qwen2.5 on-device** via llama.cpp: 0.5B default (469 MiB,
  SHA-256 pinned, downloaded once) or optional 1.5B (~1.12 GB;
  integrity pin pending, labelled honestly in Settings).

## 📱 Install (iOS, no Mac needed)

1. Download `Vaaniq-unsigned.ipa` from the
   [latest release](https://github.com/sinan234/vaaniq/releases).
2. Sideload with [SideStore](https://sidestore.io) (or AltStore) using
   a free Apple ID.
3. Open Vaaniq, download the model in-app (Wi-Fi), talk.

Free signing expires every 7 days (SideStore refreshes on-device).
Full steps, AltStore, and build-with-a-Mac: [docs/install-ios.md](docs/install-ios.md).

**Android**: native Kotlin + Jetpack Compose, Phase 0 foundations
(skeleton, modules, CI, UniFFI Rust core) — no feature build yet.
See [android/README.md](android/README.md) and [docs/adr/](docs/adr/).

## 🗣️ Usage

- *"Remind me to call Aman tomorrow at 5 pm"*
- *"Movie mode"* → your custom action (enable starters in Settings) · *"Search for kerala monsoon"*
  → your custom action with `{input}`
- *"Remember that my car is KL 13 AB 1234"* → encrypted memory
- Anything else → Qwen answers, spoken + written, fully offline

## 🏛️ Architecture

```mermaid
flowchart TD
    U([🎙️ You speak]) --> V[Speech STT<br/>on-device only]
    V --> VM[ViewModel · MVVM]
    VM -->|custom action / fast path| R[🦀 Rust core<br/>allow-list validation]
    VM -->|needs reasoning| L[Qwen · llama.cpp<br/>offline]
    L -->|untrusted output| R
    R -->|validated action| A[Actions<br/>EventKit · Mail · Gmail]
    A --> U2([🔊 Spoken + written reply])
```

Clean Architecture + MVVM; the Rust crate is the single trust boundary
for model output, shared across iOS (C FFI) and Android (UniFFI). Every phone
is its own server — zero inference cost per user, at any scale.
Details: [ARCHITECTURE.md](ARCHITECTURE.md).

## 🔐 Privacy & security

- **Offline by default**: on-device speech recognition only (refuses
  rather than sending audio to a server), on-device inference. Nothing
  leaves the phone except the one-time model download, Gmail calls you
  set up, and links you ask it to open.
- **Model output is untrusted**: Rust allow-lists actions and validates
  emails/URLs; email always needs your tap to send.
- **Secrets in the Keychain** (`WhenUnlockedThisDeviceOnly`), HTTPS
  only, model SHA-256 verification, optional Face ID gate.

Threat model and honest limits: [SECURITY.md](SECURITY.md).

## ⚠️ Limitations

- No always-listening wake word (iOS reserves it for Siri) — launch,
  then speak. Widget/deep link arms the mic; you tap to record.
- Small brain: 0.5B/1.5B is great for commands, not cloud-level
  reasoning. The Rust validator keeps mistakes from becoming actions.
- No Apple Mail reading (platform rule); Gmail API only —
  [docs/gmail-setup.md](docs/gmail-setup.md).
- Speech languages depend on on-device models installed on your phone.

## 🗂️ Layout

```
App/ Widgets/           iOS app (SwiftUI) + tap-to-talk widget
Packages/VaaniqKit/     Core · Voice · Inference · Actions
Rust/                   vaaniq-core (validation) + vaaniq-uniffi
android/                Kotlin/Compose app (Phase 0)
docs/                   install, Gmail setup, ADRs
```

## 🤝 Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Keep the trust boundary intact:
new actions go through the Rust allow-list; email stays
confirm-before-send. History: [CHANGELOG.md](CHANGELOG.md).

## 📄 License

MIT — see [LICENSE](LICENSE). Copyright © 2026 Sinan M P
([@sinan234](https://github.com/sinan234)). Model weights are
Apache-2.0 (Qwen), downloaded at runtime, not redistributed here;
llama.cpp/llama.swift are MIT. No OpenJarvis code is included.

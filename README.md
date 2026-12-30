<div align="center">

# 🎙️ Vaaniq

### Your voice. Your phone. Your AI — entirely on-device.

**Vaaniq** *(from vaani — "voice" in Sanskrit, Hindi & Malayalam)* is an
an open-source, lightweight, privacy-first voice assistant for iPhone —
a Jarvis-like assistant that lives in your phone. It is not Siri:
open the app and perform customizable actions by voice. A real LLM thinks
**on the phone, offline**; a Rust core validates every action before it
happens. No account, no cloud, no subscription — and no Mac needed to
install it.

[![CI](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml/badge.svg)](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Swift](https://img.shields.io/badge/Swift-6-orange.svg)](https://swift.org)
[![Rust](https://img.shields.io/badge/Rust-core-DEA584.svg)](https://www.rust-lang.org)
[![iOS](https://img.shields.io/badge/iOS-17%2B-blue.svg)](https://developer.apple.com/ios/)
[![Offline-first](https://img.shields.io/badge/offline--first-yes-green.svg)](#privacy--security)

</div>

Tap the mic — or the Action Button, or *"Hey Siri, Ask Vaaniq"* — speak,
and it acts: reminders, calendar events, email drafts, opening sites, and
general chat, with spoken replies.

> Inspired by Stanford's [OpenJarvis](https://github.com/open-jarvis/OpenJarvis),
> which targets computers. Vaaniq is the phone-sized, pocket-native take.

<!-- Screenshots: add docs/screenshot-home.png etc. after first install -->

## ✨ Features
- **Qwen2.5-0.5B-Instruct** (GGUF Q4_K_M) via **llama.cpp** + Metal,
  streaming tokens, session conversation memory.
- **Rust core** (`vaaniq-core`): validates every model-proposed action
  against an allow-list; deterministic keyword fast path so basic tasks
  are instant and reliable even before the model downloads.
- **SwiftUI** dark Vaaniq UI with a reactive orb (listening / thinking /
  speaking), VoiceOver labels, Dynamic Type.
- **Clean Architecture + MVVM**, modular Swift package
  (Core / Voice / Inference / Actions). See [ARCHITECTURE.md](ARCHITECTURE.md).
- **Security-first**: Keychain tokens, strict ATS, SHA-256-verified model,
  confirm-before-send, optional Face ID gate. See [SECURITY.md](SECURITY.md).
- **No Mac needed**: GitHub Actions builds an unsigned IPA; sideload it
  with SideStore/AltStore. See below.

## 📏 Sizes (honest numbers)
| Piece | Size |
|---|---|
| App (IPA, without model) | ~15–30 MB (llama.cpp included) |
| Qwen2.5-0.5B Q4_K_M model (downloaded once) | 491,400,032 bytes ≈ **469 MiB** |
| Total on phone | **~500 MB** |
| RAM while generating | ~600 MB |
| Rust core static lib | < 1 MB |

## 🗣️ Usage
- "Remind me to call Aman tomorrow at 5 pm" → EventKit reminder
- "Schedule a meeting with Aman on Friday at 10 am" → calendar event
- "Send an email to aman@example.com saying I'll be late" → draft opens,
  **you** review and tap Send
- "Check my email" → inbox (needs Gmail setup, below)
- "Open GitHub" / "Open youtube.com"
- Anything else → Qwen answers, spoken + written, fully offline

## 🏛️ Architecture

```mermaid
flowchart TD
    U([🎙️ You speak]) --> V[VaaniqVoice<br/>Apple Speech STT]
    V --> VM[VaaniqViewModel<br/>MVVM · composition root]
    VM -->|deterministic fast path| R[🦀 Rust vaaniq-core<br/>allow-list validation]
    VM -->|needs reasoning| L[Qwen 0.5B · llama.cpp<br/>on-device, offline]
    L -->|untrusted output| R
    R -->|validated action| A[VaaniqActions<br/>EventKit · Mail · Gmail]
    A --> U2([🔊 Spoken + written reply])
    VM --> U2
```

Dependencies point inward only (Clean Architecture): Presentation →
Domain → Data, with the Rust crate as the single trust boundary for
model output. Full rationale, ADRs, and scalability notes in
[ARCHITECTURE.md](ARCHITECTURE.md). The scaling story in one line:
**every phone is its own server** — zero inference cost per user, at any
scale.

## 🔐 Privacy & security

- **Offline by default** — speech recognition on-device where supported,
  inference always on-device; nothing leaves the phone except the
  one-time model download and Gmail calls you explicitly set up.
- **Model output is untrusted** — the Rust core allow-lists actions,
  validates emails/URLs, and caps field lengths. A prompt-injected email
  cannot make Vaaniq send anything; email always needs your tap.
- **Secrets in the Keychain** (`WhenUnlockedThisDeviceOnly`), strict ATS
  (HTTPS only), SHA-256 + size verification of the model file, optional
  Face ID gate before sending email or opening the inbox.

Threat model and honest limits: [SECURITY.md](SECURITY.md).

## 📱 Install without a Mac

You don't need a Mac. GitHub's macOS runners build the app; you sideload
the unsigned IPA with your free Apple ID.

### Step 1 — Get the IPA
1. Push this repo to GitHub (or fork it).
2. Open the repo → **Actions** tab → the "iOS build (unsigned IPA)"
   workflow runs automatically on push (or press **Run workflow**).
3. When it's green, download the **Vaaniq-unsigned-ipa** artifact
   (a zip containing `Vaaniq-unsigned.ipa`). Version tags (`v0.1.0`)
   also attach the IPA to a GitHub Release.

### Step 2 — Sideload with SideStore (recommended, on-device refresh)
1. Install [SideStore](https://sidestore.io) following its guide
   (one-time setup needs a computer for the initial pairing file;
   after that, refresh happens on the iPhone itself over Wi-Fi/VPN).
2. In SideStore, tap **+**, pick `Vaaniq-unsigned.ipa`, sign in with
   your **free Apple ID** when asked. SideStore re-signs the app for you.
3. Trust the developer profile if iOS asks:
   Settings → General → VPN & Device Management → your Apple ID → Trust.
4. Open Vaaniq, allow microphone/speech, download the model (469 MB,
   Wi-Fi recommended), and talk.

### Alternative — AltStore
[AltStore](https://altstore.io) + AltServer on a Windows/Mac computer:
install AltServer, connect the iPhone, then in AltStore tap **+** and
choose the IPA. Refresh requires the computer on the same Wi-Fi.

### The 7-day catch (be aware)
Free Apple ID signing **expires every 7 days**. SideStore can refresh
automatically on-device (keep its VPN/Wi-Fi refresh enabled); AltStore
refreshes when your computer is reachable. If it lapses, the app won't
open until refreshed — your data and the downloaded model stay put.
Free accounts are also limited to 3 sideloaded apps at a time.

### Upgrade paths
- **Apple Developer Program ($99/yr)**: 1-year signing, TestFlight
  distribution (install like a normal app, 90-day builds). The same
  Actions workflow can produce a signed archive once you add your
  certificate/profile as GitHub secrets.
- **Cloud Mac rental** (e.g. MacinCloud, AWS EC2 Mac): only needed if
  you want to run Xcode yourself; not required for this project.

## 🛠️ Build with a Mac (optional)
Requirements: Xcode 16+, Rust via [rustup](https://rustup.rs).

```bash
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
open Vaaniq.xcodeproj
```
Select your team in Signing & Capabilities (free Apple ID works,
7-day expiry as above), pick your iPhone, Run. The Rust core builds
automatically via a Run Script phase (`Rust/build-rust.sh`); llama.cpp
comes in as a Swift Package.

## Gmail setup (for reading email)
Apple does not let any app read Apple Mail. Reading/searching email
therefore uses the Gmail API. Sending already works without this.

1. Go to [Google Cloud Console](https://console.cloud.google.com),
   create a project, enable the **Gmail API**.
2. APIs & Services → Credentials → Create **OAuth client ID** (iOS),
   bundle ID `dev.sinan.vaaniq`.
3. Add the `https://www.googleapis.com/auth/gmail.modify` scope on the
   OAuth consent screen; add yourself as a test user.
4. Wire the sign-in flow (GoogleSignIn SDK or
   `ASWebAuthenticationSession`) to store the access token via
   `GmailService.accessToken` — it is persisted in the Keychain
   (`WhenUnlockedThisDeviceOnly`). The API client itself
   (`listMessages`, `fetchMessage`, `send`) is complete in
   `Packages/VaaniqKit/Sources/VaaniqActions/GmailService.swift`;
   only the OAuth UI flow is left, because it needs *your* client ID.
5. Never commit the client secret or tokens. There is no client secret
   for iOS OAuth clients — if you create a "Web" client by mistake,
   delete it and make an iOS one.

## ⚠️ Limitations (honest)
- **No always-listening wake word.** iOS reserves that for Siri. Launch
  via app icon, Action Button, or "Hey Siri, Ask Vaaniq", then speak.
- **No Apple Mail reading** (platform rule) — Gmail API only, above.
- **0.5B brain**: great for commands and short answers; it will not
  match cloud models on hard reasoning. The Rust validator keeps its
  mistakes from becoming actions.
- **Sideload expiry**: 7 days on a free Apple ID (see above).

## 🗂️ Project layout
```
App/                      Presentation: SwiftUI + view model + App Intent
Packages/VaaniqKit/       Modular Swift package
  Sources/VaaniqCore/     Domain: actions, Rust bridge, security, logging
  Sources/VaaniqVoice/    Speech recognition + synthesis
  Sources/VaaniqInference llama.cpp engine + model download/integrity
  Sources/VaaniqActions/  EventKit, Mail composer, Gmail API
  Sources/VaaniqCoreFFI/  C header for the Rust core
Rust/vaaniq-core/         Rust intent parsing + validation (+ tests)
.github/workflows/ios.yml CI: tests, lint, unsigned IPA, releases
```

## 🛣️ Roadmap

- [ ] First green CI build → pin llama.cpp revision, commit `Package.resolved`
- [ ] Gmail OAuth sign-in UI (client ID is per-developer; see setup above)
- [ ] App icon + screenshots
- [ ] Larger optional models (1.5B / 3B) for newer iPhones, chosen in Settings
- [ ] Malayalam + Hindi speech locales (vaani speaks your language)
- [ ] Localization (`Localizable.xcstrings`)
- [ ] TestFlight distribution via signed CI archive

## 🤝 Contributing

Contributions welcome — see [CONTRIBUTING.md](CONTRIBUTING.md) for layer
rules, style, and how to run the Rust tests. Please keep the trust
boundary intact: new actions go through the Rust allow-list, and email
stays confirm-before-send.

## 📚 Docs
[ARCHITECTURE.md](ARCHITECTURE.md) · [SECURITY.md](SECURITY.md) ·
[CONTRIBUTING.md](CONTRIBUTING.md) · [CHANGELOG.md](CHANGELOG.md)

## 📄 License

MIT — see [LICENSE](LICENSE). Copyright © 2026 Sinan M P
([@sinan234](https://github.com/sinan234)).

Model weights are Apache-2.0 (Qwen team), downloaded at runtime from
Hugging Face and not redistributed here; llama.cpp is MIT. OpenJarvis
inspired this project; no OpenJarvis code is included.

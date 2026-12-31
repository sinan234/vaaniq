# Install Vaaniq on iPhone (no Mac needed)

GitHub's macOS runners build the app; you sideload the unsigned IPA
with your free Apple ID.

## Step 1 — Get the IPA

Download `Vaaniq-unsigned.ipa` from the
[latest release](https://github.com/sinan234/vaaniq/releases), or from
the **Actions** tab → "iOS build (unsigned IPA)" → the
**Vaaniq-unsigned-ipa** artifact of a green run.

## Step 2 — Sideload with SideStore (recommended)

1. Install [SideStore](https://sidestore.io) following its guide
   (one-time setup needs a computer for the initial pairing file;
   after that, refresh happens on the iPhone itself over Wi-Fi/VPN).
2. In SideStore, tap **+**, pick `Vaaniq-unsigned.ipa`, sign in with
   your **free Apple ID** when asked. SideStore re-signs the app.
3. Trust the developer profile if iOS asks:
   Settings → General → VPN & Device Management → your Apple ID → Trust.
4. Open Vaaniq, allow microphone/speech, download the model
   (469 MiB, Wi-Fi recommended), and talk.

## Alternative — AltStore

[AltStore](https://altstore.io) + AltServer on a Windows/Mac computer:
install AltServer, connect the iPhone, then in AltStore tap **+** and
choose the IPA. Refresh requires the computer on the same Wi-Fi.

## The 7-day catch

Free Apple ID signing **expires every 7 days**. SideStore can refresh
automatically on-device (keep its VPN/Wi-Fi refresh enabled); AltStore
refreshes when your computer is reachable. If it lapses, the app won't
open until refreshed — your data and the downloaded model stay put.
Free accounts are also limited to 3 sideloaded apps at a time.

## Upgrade paths

- **Apple Developer Program ($99/yr)**: 1-year signing, TestFlight
  distribution (install like a normal app, 90-day builds).
- **Cloud Mac rental** (e.g. MacinCloud, AWS EC2 Mac): only needed if
  you want to run Xcode yourself; not required for this project.

## Build with a Mac (optional)

Requirements: Xcode 16+, Rust via [rustup](https://rustup.rs).

```bash
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
open Vaaniq.xcodeproj
```

Select your team in Signing & Capabilities (free Apple ID works,
7-day expiry as above), pick your iPhone, Run. The Rust core builds
automatically via a Run Script phase (`Rust/build-rust.sh`); llama.cpp
comes in as a Swift Package (mattt/llama.swift, exact-pinned; iOS
device slice only — build for a real iPhone, not the Simulator).

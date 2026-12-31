<div align="center">

# 🎙️ Vaaniq

### Your voice. Your phone. Your AI — entirely on-device.

</div>

Vaaniq is a voice assistant for iPhone that runs on the phone itself.
Open the app, tap, and talk. It can answer questions, set reminders, and
run commands you define yourself.

There is no Vaaniq account and no Vaaniq server. Speech recognition and
the language model both run locally, so the core app works offline
once the model is downloaded.

[![iOS CI](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml/badge.svg)](https://github.com/sinan234/vaaniq/actions/workflows/ios.yml)
[![Android CI](https://github.com/sinan234/vaaniq/actions/workflows/android.yml/badge.svg)](https://github.com/sinan234/vaaniq/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![iOS 17+](https://img.shields.io/badge/iOS-17%2B-blue.svg)](https://developer.apple.com/ios/)
[![Android](https://img.shields.io/badge/Android-in%20progress-3DDC84.svg)](android/README.md)
[![Swift](https://img.shields.io/badge/Swift-SwiftUI-F05138.svg)](https://swift.org)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF.svg)](https://kotlinlang.org)
[![Rust](https://img.shields.io/badge/Rust-core-000000.svg)](https://www.rust-lang.org)

The name comes from *vaani*, meaning voice. I started it after seeing
[OpenJarvis](https://github.com/open-jarvis/OpenJarvis) for computers and
wanting something similar that fits in a pocket.

## Built with

Swift and SwiftUI on iOS, Kotlin and Jetpack Compose on Android, and a
small Rust core that both will share. The model is Qwen2.5, run locally with
llama.cpp. Speech uses the phone's own on-device recognition and voices.

## What it does

- Custom commands: "when I say this, do that." A command can open a link
  or app, run a Shortcut, speak a line, or create a reminder. You can
  pass part of what you said into the command with `{input}`.
- Reminders and calendar events through iOS, and email drafts if Mail is
  set up on the phone. Vaaniq writes the draft; you tap send.
- Memory. Say "remember that..." and it saves the note, encrypted, on
  the phone. Ask about it later, or tell it to forget.
- English (India), Malayalam, Hindi, Tamil, and Arabic, where your phone
  has the on-device speech and voice support for them.
- A home screen and lock screen widget, plus Action Button support. These
  open Vaaniq with the mic ready; one tap starts listening.

Answers come from Qwen2.5 running through llama.cpp. The default model
is the 0.5B build, about 469 MiB. You tap to download it on first run,
and the file is checked against a pinned SHA-256. Basic commands work
before that. There is a larger 1.5B option, about 1.12 GB, in Settings.
It needs a phone with more memory, and its checksum is not pinned yet.

## Install

You do not need a Mac. You do need a computer once, for setup: SideStore
needs one to create its pairing file, and AltStore needs a Windows or
Mac computer running AltServer.

1. Download `Vaaniq-unsigned.ipa` from the
   [latest release](https://github.com/sinan234/vaaniq/releases).
2. Install it with [SideStore](https://sidestore.io) or AltStore,
   using a free Apple ID.
3. Open Vaaniq, tap **Download model**, and wait. Wi-Fi is a good idea.

Apps signed with a free Apple ID stop working after 7 days. SideStore
can refresh the signing on the phone itself. The longer version of
these steps, including building from source, is in
[docs/install-ios.md](docs/install-ios.md).

Android is in progress. The Kotlin and Jetpack Compose app is a skeleton,
the UniFFI bindings are generated, and the native Rust library is not
wired in yet. See [android/README.md](android/README.md).

## Try saying

- "Remind me to call Aman tomorrow at 5 pm"
- "Movie mode" (a starter custom command, off until you enable it
  in Settings; it runs a Shortcut you create with that name)
- "Search for Kerala monsoon" (another starter, also off at first,
  using `{input}`)
- "Remember that my car is KL 13 AB 1234"
- Anything else, and the model answers out loud and on screen.

## Architecture

```text
You speak
   |
   v
On-device speech recognition
   |
   v
Custom commands  ->  Rust rules  ->  Qwen model (llama.cpp)
   |                    |                    |
   +--------------------+--------------------+
                        |
                        v
              Rust checks the action
                        |
                        v
        Reminder / calendar / email draft / Shortcut / reply
```

iOS is SwiftUI, Android is Kotlin with Jetpack Compose, and both will share
the same Rust core for command matching and action checks. iOS talks to
Rust through a C interface; Android will use UniFFI
(bindings are generated; the native library is not wired in yet). The full picture is in
[ARCHITECTURE.md](ARCHITECTURE.md).

## How it works

Your voice is transcribed on the device. Custom commands are checked
first. After that, simple requests like reminders and memory are
handled by plain rules in a small Rust core. Only what is left goes
to the model, and whatever the model asks to do is checked by that
same Rust core before anything happens. The model can only pick from
a fixed list of actions, and things like email always wait for you
to confirm.

## Privacy

Recognition and answers stay on the phone. If your phone cannot do
recognition on-device for the language you picked, Vaaniq says so instead
of sending audio somewhere.

Some things do leave the phone, because that is what they are for:
the model download, email you send, reminders or events on a synced
calendar, links and Shortcuts you ask it to open, and anything you
share from the app. Gmail reading is not usable yet. The API client
is in the code, but sign-in is not wired up
([docs/gmail-setup.md](docs/gmail-setup.md)).

Memories and custom commands are stored in encrypted files. The keys live
in the Keychain and do not leave the device. Settings has an optional
Face ID, Touch ID, or passcode check for email, memory, and custom
commands. Details are in [SECURITY.md](SECURITY.md).

## Contributing

Issues and pull requests are welcome. Please read
[CONTRIBUTING.md](CONTRIBUTING.md) first. One rule matters more than the
rest: new actions go through the Rust check, and email stays
confirm-before-send.

## License

MIT. See [LICENSE](LICENSE). The Qwen model weights are Apache-2.0 and are downloaded at runtime, not
shipped in this repo. llama.cpp and llama.swift are MIT.

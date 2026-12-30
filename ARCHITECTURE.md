# Architecture

Vaaniq is a fully on-device voice assistant. The design goal is the
one a senior architect would set for a product used by millions: clean
layers, testable boundaries, privacy by construction, and zero server
cost per user because inference scales per-device.

## Layers (Clean Architecture + MVVM)

```
┌──────────────────────────────────────────────────────────────┐
│ Presentation  App/  SwiftUI views, VaaniqViewModel (MVVM),   │
│                     composition root, App Intent             │
├──────────────────────────────────────────────────────────────┤
│ Domain        VaaniqCore  VaaniqAction, Rust validation     │
│                     bridge, BiometricGate, logging           │
├──────────────────────────────────────────────────────────────┤
│ Data          VaaniqVoice      Apple Speech STT, TTS         │
│               VaaniqInference  llama.cpp engine, model mgmt  │
│               VaaniqActions    EventKit, Mail, Gmail API    │
├──────────────────────────────────────────────────────────────┤
│ Native core   Rust vaaniq-core (static lib, C FFI)           │
│               intent parsing, tool-call validation          │
└──────────────────────────────────────────────────────────────┘
```

Dependencies point inward only. `VaaniqCore` has no UI and no I/O.
Feature modules are separate Swift Package targets so a team can own
them independently and build times stay incremental.

## One turn, end to end

```mermaid
sequenceDiagram
    participant U as User
    participant V as VaaniqVoice (STT)
    participant VM as VaaniqViewModel
    participant R as Rust vaaniq-core
    participant L as Qwen 0.5B (llama.cpp)
    participant A as VaaniqActions
    U->>V: tap mic, speak
    V->>VM: transcript (on-device)
    VM->>R: parse(transcript)  %% deterministic fast path
    alt basic task recognised
        R-->>VM: validated action
    else needs reasoning
        VM->>L: ChatML prompt + session history
        L-->>VM: streamed tokens
        VM->>R: parse(model output)  %% untrusted!
        R-->>VM: validated action or chat reply
    end
    VM->>A: execute (email draft / reminder / event / URL)
    VM-->>U: spoken + written reply
```

## Key decisions (ADRs)

### ADR-1: On-device LLM (Qwen2.5-0.5B, GGUF Q4_K_M, llama.cpp)
Small enough for any modern iPhone (~469 MiB disk, ~600 MB RAM),
Metal-accelerated, works offline, zero marginal cost per user — the
scaling story is "every phone is its own server". Trade-off: a 0.5B
model reasons worse than cloud models, so the architecture never trusts
it with execution (ADR-2) and basic tasks bypass it entirely (ADR-3).
Model is downloaded on first launch (not bundled) so sideloads and
updates stay small; integrity is verified by size + SHA-256.

### ADR-2: Rust core as the trust boundary
Model output is untrusted input (prompt injection, hallucinated tool
calls). All parsing/validation lives in a small, unit-tested Rust crate:
allow-listed actions only, e-mail shape checks, URL scheme allow-list,
field length caps. Rust gives memory safety + tiny binaries
(`opt-level=z`, LTO, stripped) and identical behaviour if an Android or
desktop shell is added later. Exposed via a minimal C FFI (one JSON
string in, one JSON string out) — chosen over UniFFI for a smaller,
auditable surface; revisit if the API grows.

### ADR-3: Deterministic fast path for basic tasks
"Remind me…", "email a@b.com…", "open GitHub" are parsed by keyword
rules in Rust before the LLM is consulted: instant, reliable, works
before the model downloads. The LLM handles open-ended chat and
phrasings the rules miss.

### ADR-4: Manual launch, no wake word
iOS reserves always-listening for Siri. Vaaniq launches from the app,
the Action Button, or "Hey Siri, Ask Vaaniq" (App Intent), then
listens. This is a platform constraint, not a missing feature.

### ADR-5: Email via system composer first, Gmail API second
Sending uses `MFMailComposeViewController`: zero setup, works with any
account, user confirms every send. Reading email is impossible from
Apple Mail (platform privacy rule), so a Gmail API client is included
with OAuth setup documented; the token lives in the Keychain.

### ADR-6: Unsigned IPA from CI + sideloading
The owner has no Mac. GitHub Actions (macOS) builds an unsigned IPA;
SideStore/AltStore re-sign it with a free Apple ID. Paid Developer
Program + TestFlight is the upgrade path (same workflow, signed export).

## Scalability notes
- **Per-device inference**: no inference servers, no per-user cost, no
  data leaves the phone. A billion users = a billion independent nodes.
- **Model updates via CDN**: weights are versioned files on Hugging Face
  with pinned SHA-256; swapping model = config change + new hash.
- **Feature flags**: gate new actions behind remote/local flags at the
  Rust allow-list — the single choke point for capability rollout.
- **Modularity**: Voice / Inference / Actions / Core are separate
  targets with protocol-friendly surfaces; a team can parallelise, and
  each module is unit-testable without the app.

## Observability & quality
- `os.Logger` structured logging (categories: app/inference/actions/
  security). Never logs transcripts, email content, or tokens.
- CI: Rust `fmt` + `clippy -D warnings` + tests, SwiftLint, unsigned
  IPA build on every push; release asset on version tags.
- Accessibility: VoiceOver labels on controls, Dynamic Type via system
  fonts, dark UI with high-contrast cyan accents.
- Localization-ready: user-facing strings are plain literals today;
  extract to `Localizable.xcstrings` when adding a second language
  (speech locale already defaults to en-IN).

## Verification steps
1. `cd Rust/vaaniq-core && cargo test` — 10 unit tests (parsing,
   injection rejection, fallbacks).
2. Push to GitHub → Actions builds the IPA; a green build is the
   compile check for Swift + Rust + llama.cpp together.
3. Sideload, download model, run the five example commands on the home
   screen; confirm email draft, reminder, and spoken replies.
4. Airplane mode: repeat — everything except Gmail must still work.

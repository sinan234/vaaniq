# Security

Vaaniq is built defense-in-depth, aligned with OWASP MASVS.
Honest headline first: **no app is literally unhackable.** What this
design does is remove whole classes of attack, keep secrets in the
right places, and make the remaining surface small and auditable.

## Threat model
Assets: Gmail OAuth token, email content, voice transcripts, calendar/
reminders, the model file, saved memories, custom-action rules. Adversaries: network attackers (MITM),
malicious model output (prompt injection via email/web content the
model reads), other apps on the device, a stolen unlocked phone,
supply-chain tampering (model file, dependencies).

## Protections
- **On-device by default**: speech recognition is on-device *only*
  (required, never server fallback), LLM inference and TTS never leave
  the phone. No analytics, no tracking, privacy manifest declares no
  data collection.
- **Secrets**: Gmail token only in Keychain with
  `kSecAttrAccessibleWhenUnlockedThisDeviceOnly` (never synced, never
  in UserDefaults/files/logs). No secrets in the repo; CI secret
  scanning (GitHub push protection) should stay enabled.
- **Network**: strict App Transport Security (HTTPS only, no arbitrary
  loads, no local networking). Vaaniq itself contacts only Hugging
  Face (model download, incl. its CDN redirects) and
  `gmail.googleapis.com` (if you set Gmail up). Links you or a
  confirmed model proposal open go wherever they point — model-proposed
  URLs require your confirmation and are https/maps only.
  Certificate pinning is intentionally *not* hard-coded today: pins
  without a rotation process brick the app when certificates rotate,
  which for a sideloaded app with 7-day signing is the bigger risk.
  If this ships via TestFlight/App Store, add SPKI pinning with a
  backup pin + remote pin update, and revisit this note.
- **Model integrity**: the default 0.5B download is size-checked and
  SHA-256-verified against a hash pinned in source; mismatch → file
  deleted, never loaded. The optional 1.5B could not be verified
  against the publisher at build time, so it is labelled unpinned in
  Settings and uses GGUF-magic + size plausibility + trust-on-first-use
  SHA-256 (recorded at first download, enforced afterwards) until the
  real pin is verified — a guessed hash would be worse than none.
  Models live in Application Support, excluded from iCloud backup.
- **Memory encryption**: saved memories are AES-256-GCM sealed with a
  random key held only in the Keychain
  (`WhenUnlockedThisDeviceOnly`), the sealed file has complete Data
  Protection and is excluded from backup. Honest limit: on an unlocked,
  jailbroken device the app itself can decrypt, so this protects data
  at rest / in backups / from other apps — not from a fully compromised
  running device. Memories are never sent anywhere; relevant ones are
  injected into the on-device prompt only.
- **Custom actions**: rules are user-authored, AES-256-GCM sealed
  on-device like memory, and matched/validated in the Rust core.
  App schemes are allowed (the user wrote the rule) but
  javascript:/file:/data:/blob:/about: are blocked unconditionally,
  `{input}` is percent-encoded inside URLs, and rules are never shown
  to the LLM, so prompt injection cannot create or trigger them beyond
  the user's own spoken trigger.
- **Widget**: pure deep-link launcher; holds no user data, no App Group.
- **Prompt-injection defense**: model output is untrusted and goes
  through a separate Rust entry point (`parse_model_output`): JSON
  allow-list only, keyword parsing never runs on it, so model prose
  cannot trigger actions or write/delete memories. Memories are
  injected as a fenced user-role data block (never system), and
  ChatML special-token sequences are stripped from user/history/memory
  text. The Rust core validates schema, strict e-mail shape, URL
  schemes (https/maps only),
  and field lengths. No shell, no eval, no arbitrary URL opening.
  Email content is displayed as text, never rendered as HTML/scripts.
- **Confirm-before-send**: every email opens as a draft the user
  reviews and sends. Optional Face ID gate before sending/opening inbox.
- **Minimal permissions**: microphone, speech, calendar, reminders,
  Face ID — each with a purpose string, requested only when used.
- **Environment signals**: jailbreak/debugger detection shows a warning
  in Settings. This is a signal, not a boundary (see limits).
- **Supply chain**: llama.cpp is consumed as the official precompiled
  XCFramework via mattt/llama.swift, exact-pinned (3.0.0 = the nightly
  XCFramework designated by the llama.cpp v1.0.0 release) with the
  XCFramework checksum pinned in its manifest and
  verified by SwiftPM. `Cargo.lock` is committed; committing
  `Package.resolved` after the first green CI build is still required
  before any public release (see README roadmap). CI runs clippy with
  warnings denied; `cargo audit` and SwiftLint are advisory today.

## Honest limits
- A **jailbroken device** or a **stolen unlocked phone** defeats most
  app-level protections; Keychain + Face ID gate raise the bar, they
  don't make it absolute.
- **Sideloaded builds** are re-signed by SideStore/AltStore with your
  Apple ID; trust comes from building from this source in CI, not from
  App Store review. Only install IPAs built from a repo/commit you trust.
- A 0.5B model can be **socially engineered by content it reads**; the
  allow-list + confirm-before-send design bounds the damage to
  "proposes an action you can reject" — email drafts, model-proposed
  URLs, reminders, events, and inbox opens always need your tap;
  only actions you commanded directly (keyword/custom) execute at once.
- Free-Apple-ID signing expires every 7 days (see README).

## Responsible disclosure
Found a vulnerability? Open a private security advisory on the GitHub
repo (Security → Advisories) rather than a public issue. Please include
reproduction steps; you'll get an acknowledgement within a week.

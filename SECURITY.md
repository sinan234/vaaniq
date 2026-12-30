# Security

Vaaniq is built defense-in-depth, aligned with OWASP MASVS.
Honest headline first: **no app is literally unhackable.** What this
design does is remove whole classes of attack, keep secrets in the
right places, and make the remaining surface small and auditable.

## Threat model
Assets: Gmail OAuth token, email content, voice transcripts, calendar/
reminders, the model file. Adversaries: network attackers (MITM),
malicious model output (prompt injection via email/web content the
model reads), other apps on the device, a stolen unlocked phone,
supply-chain tampering (model file, dependencies).

## Protections
- **On-device by default**: speech recognition (on-device where
  supported), LLM inference, and TTS never leave the phone. No
  analytics, no tracking, privacy manifest declares no data collection.
- **Secrets**: Gmail token only in Keychain with
  `kSecAttrAccessibleWhenUnlockedThisDeviceOnly` (never synced, never
  in UserDefaults/files/logs). No secrets in the repo; CI secret
  scanning (GitHub push protection) should stay enabled.
- **Network**: strict App Transport Security (HTTPS only, no arbitrary
  loads, no local networking). Only two endpoints are ever contacted:
  Hugging Face (model download) and `gmail.googleapis.com`.
  Certificate pinning is intentionally *not* hard-coded today: pins
  without a rotation process brick the app when certificates rotate,
  which for a sideloaded app with 7-day signing is the bigger risk.
  If this ships via TestFlight/App Store, add SPKI pinning with a
  backup pin + remote pin update, and revisit this note.
- **Model integrity**: download is size-checked and SHA-256-verified
  against a hash pinned in source; mismatch → file deleted, never
  loaded. Stored in Application Support, excluded from iCloud backup.
- **Prompt-injection defense**: model output is untrusted. It can only
  *propose* one of five allow-listed actions; the Rust core validates
  schema, e-mail shape, URL schemes (https/http/mailto/tel/maps only),
  and field lengths. No shell, no eval, no arbitrary URL opening.
  Email content is displayed as text, never rendered as HTML/scripts.
- **Confirm-before-send**: every email opens as a draft the user
  reviews and sends. Optional Face ID gate before sending/opening inbox.
- **Minimal permissions**: microphone, speech, calendar, reminders,
  Face ID — each with a purpose string, requested only when used.
- **Environment signals**: jailbreak/debugger detection shows a warning
  in Settings. This is a signal, not a boundary (see limits).
- **Supply chain**: dependencies pinned (llama.cpp via SwiftPM,
  `Cargo.lock`/`Package.resolved` committed), CI runs `cargo audit`
  and clippy with warnings denied.

## Honest limits
- A **jailbroken device** or a **stolen unlocked phone** defeats most
  app-level protections; Keychain + Face ID gate raise the bar, they
  don't make it absolute.
- **Sideloaded builds** are re-signed by SideStore/AltStore with your
  Apple ID; trust comes from building from this source in CI, not from
  App Store review. Only install IPAs built from a repo/commit you trust.
- A 0.5B model can be **socially engineered by content it reads**; the
  allow-list + confirm-before-send design bounds the damage to
  "proposes a draft you can reject".
- Free-Apple-ID signing expires every 7 days (see README).

## Responsible disclosure
Found a vulnerability? Open a private security advisory on the GitHub
repo (Security → Advisories) rather than a public issue. Please include
reproduction steps; you'll get an acknowledgement within a week.

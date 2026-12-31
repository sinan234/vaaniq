# Approved defaults D1-D13 (Sinan, 2026-12-31)

- D1 minSdk 29; voice on API 29-32 labelled offline-unverified + consent, never marketed fail-closed.
- D2 Qwen2.5 0.5B/1.5B parity now; Qwen3 evaluated cross-platform later. 1.5B hash pinned before beta, TOFU retired.
- D3 GitHub signed APK first, Play AAB second. Separate signing keys, custody doc before release.
- D4 Android UniFFI first; iOS stays C FFI until proven.
- D5 open_app launcher-only v1: MAIN/LAUNCHER, no component/extras/flags/intent: URI, no arbitrary deep links, no QUERY_ALL_PACKAGES, signer-digest re-confirm, blocked target classes (settings/installer/accessibility/device-admin/payment/dialer/SMS).
- D6 In-app reminders + notifications (inexact preferred; exact-alarm only with Play declaration).
- D7 DCO sign-off for contributions (Signed-off-by), no CLA.
- D8 Gmail out of v1.
- D9 No wake word v1; user-invoked listening only.
- D10 Monorepo: android/ + Rust/ + iOS in vaaniq repo.
- D11 No-recovery-by-design; allowBackup=false, backup/transfer excluded.
- D12 SDK namespace io.github.sinan234 (provable), publish staged after dogfooding/API freeze.
- D13 Trademark search for Vaaniq in Phase 5, before Play/SDK publishing.

## Data-flow / module homes (Phase 0, plan 18.8)
Surfaces -> feature-ui -> voice-session state machine (core-domain) -> UniFFI Rust core -> engine-api -> engine-llama/speech.
Storage/security: security-storage (Phase 1). Model manager/WorkManager: Phase 2. Reminders: Phase 3. Gmail out v1.
Egress inventory in SECURITY.md per 18.1 before Phase 1 storage code.

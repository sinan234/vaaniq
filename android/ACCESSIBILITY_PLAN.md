# Vaaniq cross-app control — AccessibilityService plan (not yet built)

Status: **plan only, awaiting Sinan's approval.** No AccessibilityService
code, manifest entry, or permission exists in the app today. Nothing here
ships until the consent flow below is built and tested end-to-end.

## What Sinan asked for

Continuous listening that never stops between actions, follows commands
across all apps, and controls other apps like Jarvis.

## Honest platform verdict

1. **Continuous listening across apps: yes, session-based.** A microphone
   foreground service started while Vaaniq is visible keeps listening after
   Gmail/any app opens (already built in Plan V2). It shows a persistent
   notification with Stop, plus Android's mic indicator.
2. **Always listening from boot/background/screen-off wake word: no.**
   Android 14+ forbids starting a microphone foreground service from the
   background. The legal routes are: user taps to start a session (now),
   or Vaaniq becomes the device assistant (`VoiceInteractionService`,
   later phase) — never a hidden always-on mic.
3. **Controlling other apps: only via AccessibilityService, with limits.**
   Intents (current) can open apps, pre-fill dialer/SMS/email drafts.
   Tapping buttons, scrolling, and typing inside other apps requires an
   AccessibilityService the user manually enables in system Settings.
   Secure windows (banking, passwords, OTP screens) stay untouchable.
4. **Play policy:** Vaaniq is an assistant, not a disability tool, so it
   must NOT set `isAccessibilityTool=true`. It needs a prominent in-app
   disclosure, affirmative consent, a Play Console declaration, and the
   use documented in the listing. Autonomous LLM planning/executing via
   Accessibility is prohibited — actions must be deterministic and
   user-commanded. Our architecture already fits: the deterministic
   router owns actions; the model only chats/proposes with confirmation.
5. **Sideload friction:** Android 13+ blocks Accessibility for sideloaded
   APKs until the user allows "restricted settings" in App info. The
   consent flow must explain this step, not hide it.

## Safety design (non-negotiable)

- **Off by default.** No service declared until this plan is approved;
  after approval it stays inert until the user completes consent AND
  enables it in system Settings.
- **Session-gated:** even when enabled system-wide, Vaaniq ignores all
  accessibility events except during an active, user-started listening
  session, and only to execute the command just spoken. No event
  recording, no screen-text collection, no keylogging.
- **Per-app allowlist:** user picks which apps Vaaniq may act in.
  Everything else is invisible to the service logic.
- **Hard deny list, no override:** password/OTP/payment fields, banking
  and wallet apps, secure-flag windows, uninstall/disable flows, system
  settings changes, granting permissions, sending/paying/deleting/
  calling without spoken confirmation.
- **Confirmation for consequential actions:** send, delete, pay, call,
  submit — always "Say yes or no", regardless of toggles. Model-proposed
  actions are always confirmed (already enforced in SessionCore).
- **Data minimisation:** node tree processed on-device, in memory,
  discarded after the command. Diagnostics keep only package + action +
  result class (existing redaction), never screen text. Nothing uploaded.
- **Visible + stoppable:** persistent notification, mic indicator,
  "stop" voice command, Stop button, auto-stop on timeout/call/low
  battery. Revoke path shown in Settings (deep link to Accessibility
  settings) plus in-app "turn off cross-app control" that stops acting
  immediately even before system toggle is flipped.

## Consent flow (exact sequence)

1. Settings → "Cross-app control (Accessibility)" — separate screen,
   not bundled with mic/contacts permissions.
2. Prominent disclosure screen, plain language, before any system
   prompt: what it can see (buttons/text in apps you allow, only while
   listening), what it can do (tap/scroll/type what you command), what
   it never does (deny list above), that it can be turned off anytime.
3. Affirmative consent: unchecked checkbox "I understand and agree" +
   Continue button. Declining leaves everything else working.
4. Per-app allowlist picker.
5. Hand-off to system Accessibility Settings with step-by-step guidance
   (including restricted-settings step for sideloaded builds). Vaaniq
   never toggles it itself and never overlays the Settings screen.
6. On return, verify enabled state; show status + revoke instructions.
7. Any scope change (new capability/app category) re-runs disclosure +
   consent. Consent version + timestamp stored on-device.

## Build phases (each gated by Sinan's verdict)

- **A0 (now):** this plan; intents-only control; continuous session.
- **A1:** consent UI + service skeleton that does nothing but report
  foreground package for allowlisted apps during a session. Tests:
  consent state machine, deny-list matcher, session gating (pure Kotlin,
  same 100% core coverage gate).
- **A2:** deterministic actions: tap by visible label, scroll, back/
  home/recents, type dictated text into a focused field. Confirmation
  for consequential taps. Fake-node-tree unit tests + emulator tests.
- **A3:** hardening: OEM variance, Advanced Protection (Android 17)
  behaviour, Play declaration + demo video, listing text, privacy
  policy update. Real-device checklist before any release.

## Decisions needed from Sinan

1. Approve A1 scope, or stay intents-only?
2. First allowlisted apps (Gmail, WhatsApp, Maps…)?
3. Assistant-role (VoiceInteractionService) as the long-term wake route?

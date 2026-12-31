# Vaaniq Android

Native Kotlin + Jetpack Compose. Phase 0 foundations only — skeleton, modules, CI, UniFFI proof. No feature code yet.

Approved plan: `docs/adr/` + Vaaniq Android Analysis Plan (2026-12-31), defaults D1-D13.
minSdk 29 (voice on API 29-32 labelled offline-unverified), targetSdk 36, arm64-v8a release.
Namespace `io.github.sinan234.vaaniq` (D12). Gmail out of v1 (D8). No wake word v1 (D9).

Build: JDK 17, `./gradlew :app:assembleDebug` (Android SDK 36).

> Note: `gradle/wrapper/gradle-wrapper.jar` is not yet in the repo (web-upload limitation). CI installs Gradle 8.13 via setup-gradle. Locally, run `gradle wrapper --gradle-version 8.13` once to generate it.

# GambitPulse — Native Android starter

This is **Phase 1** of the requested native Kotlin/Jetpack Compose app.

## Included
- Six-module Gradle structure matching the requested architecture.
- Shared domain contracts: `EngineConfig`, `PersonalityProfile`, `AnalysisReport`, `OverlayState`.
- UCI capability detector that checks an engine executable and performs a real `uci` handshake.
- Eight named personality profiles plus Normal Stockfish.
- Compose personality selector screen.

## Not included yet
This phase does not contain the full chess rules implementation, a bundled Stockfish binary, the running engine process, the floating overlay service, or the complete app. Those are planned for later phases. The UCI detector reports unavailable until a compatible Stockfish executable is supplied to the app's private files directory.

## Build
1. Install Android Studio (current stable) with Android SDK Platform 35 and JDK 17.
2. Open this folder in Android Studio.
3. Let Gradle sync.
4. Run the `app` configuration on an Android device or emulator (Android 8.0 / API 26+).

The Gradle wrapper is not bundled in this starter. Android Studio can generate it, or from a machine with Gradle installed run `gradle wrapper`.

## Engine contract
Place a platform-compatible Stockfish executable at the app-private path
`files/engines/stockfish`. It must be executable on the device ABI. The detector launches it and verifies the UCI handshake; merely finding a filename is not treated as engine support.

## Safety and fair-play
GambitPulse is designed for analysis, study, and permitted local/review workflows. This starter does not automate taps, inject moves into third-party apps, bypass anti-cheat, or hide assistance.


## Build from a phone using Codemagic (no PC required)
1. Upload this project ZIP to a new GitHub repository using GitHub in your phone browser.
2. Add `codemagic.yaml` (already included) at the repository root.
3. Sign in to Codemagic with GitHub, connect that repository, and start the `GambitPulse Android debug APK` workflow.
4. When the cloud build finishes, download `app-debug.apk` from the build's Artifacts section on your phone.
5. Tap the APK to install. Android may ask you to allow installs from your browser; only enable that permission for the browser you used.

The cloud workflow generates the Gradle wrapper if it is not present. This is a debug build for personal testing, not a Play Store release.

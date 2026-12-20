# GambitPulse — Phase 1

Modules: `:app` `:core-rules` `:core-engine` `:core-personality` `:core-ui` `:feature-overlay`.
Phase 1 contains: Gradle setup, contracts (EngineConfig, PersonalityProfile, AnalysisReport, OverlayState),
UCI capability detector + config planner, 8-personality selector (+ Normal), overlay state machine, unit tests.

Build/test (needs JDK 17, Android SDK 35, a Gradle wrapper — run `gradle wrapper` once):
    ./gradlew :core-engine:test :core-personality:test :feature-overlay:testDebugUnitTest
    ./gradlew :app:installDebug

Not yet implemented (later phases): rules engine/board, Stockfish process runner, info-line parsing,
overlay service, app picker, scanner, persistence, navigation, splash, icon.

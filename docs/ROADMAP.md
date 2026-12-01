# Roadmap

## Phase 0 — scaffold
- [x] Android Compose shell
- [x] typed telemetry state model
- [x] safe unavailable-data provider
- [x] Rust deterministic policy core and safety tests (Stellar-inspired)
- [ ] Validate Gradle build on Android Studio/JDK 17

## Phase 1 — device truth
- [x] Device and Android build information
- [x] Battery level and battery-reported temperature from the public battery broadcast
- [x] Thermal severity from PowerManager on Android 10+
- [x] Current display refresh rate from Display APIs
- [ ] Unit tests for source/state mapping

## Phase 2 — capabilities
- [ ] Shizuku connection and permission state
- [ ] Root backend detection (no commands until user enables)
- [ ] Non-Root capability matrix
- [ ] Diagnostics and export

## Phase 3 — game experience
- [ ] Installed-game discovery with user-visible selection
- [ ] Per-game profiles
- [ ] Session history and measured telemetry
- [ ] Floating HUD with explicit overlay permission

## Phase 4 — audited optimization
- [x] Initial Stellar-inspired Rust policy evaluation (recommendations only; no hardware writes)
- [ ] Kotlin-to-Rust policy bridge
- [ ] Verified telemetry input mapping
- [ ] Read-only per-device capability registry
- [ ] Per-device adapter registry
- [ ] Preview, confirmation, verification, rollback
- [ ] Thermal and battery safety guardrails

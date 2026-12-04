# Roadmap

## Phase 0 — scaffold
- [x] Android Compose shell
- [x] typed telemetry state model
- [x] safe unavailable-data provider
- [x] Rust deterministic policy core and safety tests (Stellar-inspired)
- [ ] Validate Gradle build on Android Studio/JDK 17 and verify NDK/JNI CI artifact

## Phase 1 — device truth
- [x] Device and Android build information
- [x] Battery level and battery-reported temperature from the public battery broadcast
- [x] Thermal severity from PowerManager on Android 10+
- [x] Current display refresh rate from Display APIs
- [x] Read-only aggregate CPU utilization from /proc/stat (initial sample reports unavailable)
- [x] Read-only CPUFreq current-frequency discovery with unavailable fallback
- [x] Generic GPU devfreq current-frequency reader (physical-device validation pending)
- [x] CPU counter parsing and delta-calculation unit tests
- [x] Unit tests for generic GPU devfreq name/frequency validation
- [ ] Unit tests for remaining source/state mapping

## Phase 2 — capabilities
- [x] Shizuku Binder connection and permission state via official API (device validation pending)
- [x] Fixed-path, read-only aggregate CPU counter adapter through Shizuku UserService (physical-device validation pending)
- [x] Explicit read-only Root identity probe (fixed `su -c id`, user-triggered; device validation pending)
- [ ] Persistent Root backend adapter (no privileged operations enabled)
- [ ] Non-Root capability matrix
- [ ] Read-only SurfaceFlinger FPS adapter (FrameX audit)
- [ ] Per-core CPU topology and per-sensor thermal telemetry (FrameX audit)
- [ ] Diagnostics and export
- [ ] Foreground-service HUD with opt-in overlay permission and session lifecycle (FrameX audit)

## Phase 3 — game experience
- [ ] Installed-game discovery with user-visible selection
- [x] Global Balanced / Gaming / Power Saver profile selection and policy preview
- [ ] Per-game profiles
- [ ] Session history and measured telemetry
- [ ] Floating HUD with explicit overlay permission

## Phase 4 — audited optimization
- [x] Initial Stellar-inspired Rust policy evaluation (recommendations only; no hardware writes)
- [x] Kotlin-to-Rust JNI policy bridge
- [x] Battery, Battery Saver, thermal and backend identity mapping into policy inputs
- [x] Read-only per-device capability registry (Android API, battery/thermal/display, CPU, GPU-path discovery, Root and Shizuku state)
- [x] Typed read-only adapter descriptor registry with explicit access classes
- [x] Pure Rust preflight gate for future reversible operations (authorization, capability, baseline, confirmation, thermal and battery checks)
- [x] CPU counter parser tests for app and Shizuku-provided samples
- [ ] FrameX-derived metric parser tests and explicit unavailable/stale states
- [ ] Per-device adapter implementation and hardware validation
- [ ] Preview, confirmation, verification, rollback
- [ ] Thermal and battery safety guardrails

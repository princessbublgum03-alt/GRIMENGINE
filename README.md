# GRIMENGINE

A modular Android gaming and device-control companion focused on honest telemetry, capability-aware controls, and reversible system changes.

## Design direction

Functional Gothic: a restrained, high-contrast utility interface inspired by dark immersive-sim games, without ornamental fantasy graphics or generated-looking decoration. Graphite surfaces, muted red status accents, restrained brass details, compact labels, and readable technical values.

## Principles
- Never invent FPS, temperature, clocks, or performance gains.
- Distinguish observed, requested, unavailable, and unsupported values.
- Use Shizuku as the only privileged access backend; never probe or expose Root.
- Make system changes previewable, permission-gated, logged, verified, and reversible.
- Do not ship risky kernel or charging tweaks enabled by default.

## Starter status
Original starter scaffold; not yet a merged fork of GameCore or Stellar Tweaks. Includes a Compose dashboard, typed telemetry model, safe unavailable-data provider, and Rust policy skeleton.

## Build
Open in Android Studio (JDK 17 recommended), sync Gradle, then run `:app:assembleDebug`.

- Application ID: `com.grimengine.app`
- Compile SDK: 35 / Min SDK: 26
- Kotlin: 2.0.21

See `LICENSES/README.md` for third-party license notes. This scaffold's original files are offered under MIT; upstream source code is not relicensed.


## Current integrations

- **Shizuku:** official API 13.1.5, Binder lifecycle, permission status and explicit user-triggered permission request. Shizuku is the only privileged access mode exposed by the app; Root probing and the separate Non-Root mode are removed from the UI and policy selection.
- **Stellar-inspired Rust engine:** deterministic policy evaluation is connected to Android battery, Battery Saver, thermal and access-state inputs through JNI. A pure Rust preflight gate now checks backend authorization, device capability, saved baseline, user confirmation, thermal state and battery before a future reversible operation can be proposed. No hardware writes are performed.
- **Stellar device registry:** read-only discovery records SoC/API identity, telemetry paths, CPU/GPU/thermal interface availability and Shizuku state; typed adapter descriptors distinguish available, privilege-gated, unsupported and not-yet-implemented operations.
- **FrameX-informed CPU telemetry:** system CPU utilization is calculated from read-only `/proc/stat` deltas; current CPUFreq values are displayed only when readable. No CPU controls are written.
- **Native builds:** GitHub Actions builds Rust JNI libraries for Android ABIs before assembling the debug APK.

See [Stellar device capabilities](docs/STELLAR_DEVICE_CAPABILITIES.md), [CPU telemetry](docs/CPU_TELEMETRY.md), [Shizuku and JNI integration](docs/SHIZUKU_AND_JNI.md), [Stellar policy engine](docs/STELLAR_POLICY_ENGINE.md), [FrameX integration audit](docs/FRAMEX_INTEGRATION.md), and [upstream integration audit](docs/UPSTREAM_INTEGRATION.md). FrameX is audited as an MIT-licensed source for selective FPS, CPU, thermal diagnostics and HUD integration; its implementation has not yet been ported. Device-side validation and CI success are still pending.

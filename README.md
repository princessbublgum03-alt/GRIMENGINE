# GRIMENGINE

A modular Android gaming and device-control companion focused on honest telemetry, capability-aware controls, and reversible system changes.

## Design direction

Functional Gothic: a restrained, high-contrast utility interface inspired by dark immersive-sim games, without ornamental fantasy graphics or generated-looking decoration. Graphite surfaces, muted red status accents, restrained brass details, compact labels, and readable technical values.

## Principles
- Never invent FPS, temperature, clocks, or performance gains.
- Distinguish observed, requested, unavailable, and unsupported values.
- Keep Root, Shizuku, and Non-Root capabilities behind explicit adapters.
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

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
- **Adaptive CPU policy:** per-core `/proc/stat` utilization is evaluated with a three-sample hysteresis. It distinguishes low-load efficiency, balanced demand, high CPU demand, thermal headroom reduction, battery-saver state and memory pressure. This is a read-only policy recommendation; it does not set CPU/GPU clocks, governors, affinity, process priorities or thermal overrides.
- **Thermal behavior:** severe Android thermal states are reported as reduced thermal headroom. GRIMENGINE does not tell users to stop normal gameplay solely because CPU load is high and does not bypass Android thermal management.
- **Frame pacing:** SurfaceFlinger VSYNC period is not game FPS. Per-game frame timing requires a verified foreground layer source and a monitoring session that remains authorized while the game is foreground. Until that is available, GRIMENGINE does not label display refresh or its own UI timing as game FPS or missed game frames.
- **Memory pressure monitor:** uses Android `ActivityManager.MemoryInfo` and the platform-provided low-memory threshold to classify NORMAL/ELEVATED/HIGH/CRITICAL states. It is read-only and does not clear RAM, write swap, or kill apps automatically.
- **Background overhead:** live telemetry polling is suspended when the activity is not visible and resumes when it returns to the foreground. Storage inspection remains throttled to once per minute.
- **Kang archive review:** the archive README describes dynamic memory/cache/swap handling, background-app stopping, storage trim, Dalvik tuning, scheduler changes and reduced background monitoring. Its changelog mentions RAM-tier heap sizing and CPU-count-based dex2oat thread sizing. The supplied shell entrypoints are obfuscated and the README explicitly prohibits redistribution/modification without permission; no Kang code or system tweaks are copied. GRIMENGINE implements independent Android API-based observation only.
- **CPU telemetry:** aggregate and per-core utilization are calculated from read-only `/proc/stat` deltas through a fixed-path Shizuku UserService. Per-core `scaling_cur_freq` is displayed only when readable; no cluster topology is guessed when firmware does not expose it. Polling is bounded to the existing five-second telemetry cycle. Universal CPU affinity was removed because Android 14 denies Shizuku UID 2000 access to other apps' thread affinity.
- **Adaptive control:** Stellar-inspired design direction uses per-core load/frequency telemetry as additional inputs for future load-trend and hysteresis decisions. Current implementation remains a read-only telemetry/safety supervisor; it does not yet implement FEAS, frame-aware scheduling or CPU/GPU clock, governor, affinity or scheduler writes. Those controls require supported Android/OEM interfaces and device validation.
- **Graphics capability inspection:** OpenGL ES is probed in a temporary EGL/GLES context to report the runtime vendor, renderer, version and extension count; Vulkan hardware feature declarations are read from Android package-manager metadata. This is capability discovery, not proof that every Vulkan device extension or game path works. The compatibility patch registry currently has no verified device-specific patches, so it reports no match rather than applying guesses. GRIMENGINE does not force a renderer, inject code into games, or alter global graphics properties. Per-game adaptive render resolution requires game-side SDK/plugin integration or official OEM intervention support; arbitrary third-party games cannot be controlled generically.
- **Native builds:** GitHub Actions builds Rust JNI libraries for Android ABIs before assembling the debug APK.

See [Stellar device capabilities](docs/STELLAR_DEVICE_CAPABILITIES.md), [CPU telemetry](docs/CPU_TELEMETRY.md), [Shizuku and JNI integration](docs/SHIZUKU_AND_JNI.md), [Stellar policy engine](docs/STELLAR_POLICY_ENGINE.md), [FrameX integration audit](docs/FRAMEX_INTEGRATION.md), and [upstream integration audit](docs/UPSTREAM_INTEGRATION.md). FrameX is audited as an MIT-licensed source for selective FPS, CPU, thermal diagnostics and HUD integration; its implementation has not yet been ported. Device-side validation and CI success are still pending.

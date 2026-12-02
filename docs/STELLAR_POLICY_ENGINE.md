# Stellar-inspired performance policy engine

## Why Stellar remains a core influence

GRIMENGINE keeps the Stellar Tweaks direction central: performance and energy management should be a deterministic policy/orchestration layer, separate from Android-specific privileged operations.

The reviewed Stellar Tweaks repository advertises:
- workload-aware performance profiles (Gaming, Balanced, Powersaver);
- thermal, battery and energy-aware decisions;
- CPU/GPU scheduling and device-specific adapters;
- display refresh-rate coordination;
- a separation between its policy/UI and low-level Android integration.

The inspected repository root exposed its README, Apache-2.0 LICENSE and screenshots, but no Rust source tree to port. GRIMENGINE therefore implements its own policy core from these high-level requirements; it does not copy Stellar source code. If Stellar source modules are added later, preserve the Apache-2.0 license and all applicable notices, and mark modified files.

## Current Rust policy core

Location: `engine/rust/`

The core currently accepts:
- requested profile: Gaming, Balanced or PowerSaver;
- access mode: NonRoot, Shizuku or Root;
- explicit backend-authorized flag;
- optional battery percentage and Android Battery Saver state;
- thermal level.

It returns a deterministic recommendation, a reason code, a conservative performance-increase gate and whether a privileged adapter may be considered.

### Safety behavior

- Moderate or higher thermal pressure blocks performance-increasing actions.
- Severe thermal pressure downgrades a Gaming request to Balanced.
- Critical / emergency / shutdown thermal states recommend PowerSaver.
- Battery Saver recommends PowerSaver.
- Battery at or below 10% recommends PowerSaver; at or below 20% blocks performance increases and downgrades Gaming to Balanced.
- NonRoot or an unauthorized backend never counts as privileged access.
- Every future mutation requires a separate user confirmation.
- The policy engine contains no hardware writes and does not issue shell commands.
- A pure operation preflight gate now blocks future CPU/GPU/scheduler performance actions unless backend authorization, a confirmed device capability, a captured baseline and explicit user confirmation are all present. Performance increases are additionally blocked by unknown/moderate-or-higher thermal state, Battery Saver, or battery at/below 20%. Restore-baseline proposals still require authorization, a known baseline and confirmation.

These thresholds are initial conservative policy defaults, not claims about vendor-specific thermal calibration. Device-specific tuning must be based on verified hardware signals and documented safety limits.

## Operation preflight gate

The Rust core now exposes typed `TuningOperation`, `OperationContext`, `OperationGate` and block reasons. This is a deterministic preflight decision only; it is not connected to a write-capable adapter and does not execute a change. Unit tests cover missing authorization/baseline/confirmation and thermal/battery safety conditions.

## Current device capability layer

The Android app now discovers public telemetry, app-readable CPU interfaces, limited known GPU clock paths, thermal-zone readability, explicit Root identity and Shizuku permission/UID. It registers typed read-only adapter descriptors and displays their states in the dashboard. This is capability discovery, not tuning: no write-capable adapter is registered. See [device capability registry documentation](STELLAR_DEVICE_CAPABILITIES.md).

## Target architecture

```text
Android telemetry + user profile
              |
              v
       Rust policy core
   (pure deterministic decision)
              |
              v
      typed PolicyDecision
              |
              v
     Kotlin capability adapter
       /       |        \
   NonRoot   Shizuku    Root
       \       |        /
              v
  preview -> user confirmation
              |
              v
   allow-listed reversible action
              |
              v
     read-back verification
              |
       rollback / audit log
```

The Rust layer must never directly write `/sys`, `/proc`, device nodes, kernel parameters or Android settings. Those operations, if ever supported, belong in explicit Kotlin adapters with device capability checks, a per-operation allow-list, saved original values, read-back verification and rollback.

## Next Stellar-focused milestones

1. Add Kotlin serialization/data-transfer mapping for the Rust policy result.
2. Feed verified thermal and battery signals into policy evaluation.
3. [x] Build a read-only device capability and typed adapter registry; see [STELLAR_DEVICE_CAPABILITIES.md](STELLAR_DEVICE_CAPABILITIES.md).
4. Add validated per-device profiles only after real hardware validation.
5. Implement reversible actions one at a time; no thermal bypass, forced charging behavior or automatic governor writes.

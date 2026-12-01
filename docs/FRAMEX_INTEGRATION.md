# FrameX integration audit

Reviewed upstream: [MaheshSharan/FrameX-Android](https://github.com/MaheshSharan/FrameX-Android)
Reviewed branch: `main`
License: MIT (Copyright 2026 MaheshSharan). The upstream LICENSE was inspected directly on 2026-12-02.

## Why this project matters

FrameX addresses three areas not yet implemented in GRIMENGINE:
- SurfaceFlinger compositor-based FPS sampling via `dumpsys SurfaceFlinger --timestats`;
- richer CPU frequency/topology and thermal sensor telemetry, with explicit parse/unsupported/stale states;
- a foreground-service overlay with session lifecycle, notification controls, and local session recording.

## Reuse decision

MIT permits copying, modification, distribution and commercial use provided the copyright and permission notice are retained. The project may adopt selected source files after their dependencies and behavior are reviewed. Keep FrameX-derived files identifiable, preserve the upstream copyright and full MIT license, and mark material modifications. Do not copy the full app wholesale.

## Candidate integrations (not yet implemented)

| FrameX component | GRIMENGINE direction | Constraints |
|---|---|---|
| `FpsMonitor` | SurfaceFlinger frame statistics adapter | Use typed read-only command through a scoped Shizuku UserService / explicit Root runner; do not expose arbitrary shell. Validate parsing and permissions; report unavailable/unsupported, never zero as a real FPS. |
| `ThermalMonitor`, `ThermalServiceParser` | Multi-sensor thermal diagnostics | Port parser/tests selectively; preserve freshness/read-status states and vendor fallbacks; do not infer missing sensors or map missing values to 0°C. |
| `CpuMonitor`, `CpuTopologyParser` | CPU topology, usage and frequency telemetry | Read-only allow-listed paths; validate units, online cores, missing policies and sampling cost. |
| `OverlayService`, `OverlayManager` | Optional compact Game HUD | Explicit overlay permission, visible start/stop, foreground service, screen/lifecycle handling, wake lock only while needed, stop and cleanup on exit. |
| Session logger / thermal charts | Session diagnostics | Local-first, bounded buffers, user-controlled recording/export, battery-aware sampling. |
| Gaming mode snapshot/restore | Future reversible action framework | Do not port system mutation scripts until each operation has capability checks, preview, confirmation, saved baseline, read-back and rollback tests. |

## Important upstream caveats

- FrameX's FPS monitor clears/enables SurfaceFlinger timestats as part of sampling. That is a stateful compositor command, so GRIMENGINE must review its effects and lifecycle before adopting it; a strictly observational mode is preferred.
- FrameX's CPU telemetry script reads `/proc/stat` and cpufreq policy nodes. Treat every node as optional and vendor-specific.
- FrameX's thermal monitor uses privileged diagnostics and parser fallbacks; sensor coverage is hardware-dependent.
- FrameX exposes powerful Gaming Mode actions, process suspension and vendor-specific overrides. These are not automatically safe or portable and are not enabled by this audit.
- FrameX's own Known Limitations describes cases where thermal sensors are unavailable and where backend loss can interrupt vendor rollback. GRIMENGINE must design recovery before introducing writes.

## Relationship to Stellar Tweaks

FrameX complements rather than replaces Stellar:
- **FrameX:** acquisition/presentation of live metrics, HUD, thermal diagnostics and session lifecycle.
- **Stellar direction:** deterministic profile policy, energy/thermal coordination, device-aware scheduling strategy.
- **GRIMENGINE:** capability registry and typed Root/Shizuku/Non-Root adapters joining both.

The intended flow is:

`verified telemetry -> capability snapshot -> Rust policy decision -> UI preview -> user confirmation -> bounded adapter -> read-back -> rollback/audit`

The Rust engine remains policy-only. It must not issue shell commands or write device state.

## License record

- Upstream repository: https://github.com/MaheshSharan/FrameX-Android
- License: MIT
- Copyright: 2026 MaheshSharan
- License file: https://github.com/MaheshSharan/FrameX-Android/blob/main/LICENSE

This document records the audit and implementation backlog. It does not claim that FrameX source has already been copied or integrated.

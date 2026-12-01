# Upstream integration audit

This document records the source projects evaluated for GRIMENGINE. It is an engineering and licensing boundary, not a claim that upstream source has been merged.

## Sources reviewed

| Project | License | Reusable direction | Integration boundary |
|---|---|---|---|
| [GameCore](https://github.com/Dreamucxe/GameCore) | MIT | Compose/MVVM architecture, observed readings, reversible per-game profiles, overlays, local-first storage, capability-aware optimization | Preserve MIT copyright and license notices for copied or adapted files. Prefer porting concepts and selected modules over wholesale merge. |
| [Stellar-Tweaks](https://github.com/kanaodnd/Stellar-Tweaks) | Apache-2.0 | Rust performance-policy engine, scheduling/orchestration concepts, separation of policy from Android adapters | Preserve LICENSE and NOTICE where applicable; mark modified files; review patent and dependency obligations. |
| [CatSmoker](https://github.com/catsmoker/catsmoker-app) | CC BY-NC-SA 4.0 | Product ideas: game configuration workflow, DNS profiles, engineering diagnostics, root/Shizuku/non-root user journeys | Do not copy source into the general GRIMENGINE codebase without accepting non-commercial and ShareAlike obligations for the adapted material. Implement independently from requirements where a permissive unified license is desired. |
| [Muimex11](https://github.com/Inkflow-Gab/Muimex11) | No LICENSE file found in reviewed repository paths; treat as **all rights reserved / permission required** until clarified | Floating Game Space dock, active-app detection, live FPS/telemetry overlay, Shizuku command layer, Android Game Mode, Samsung-specific restore workflow, display/DNS controls | Do not copy implementation, assets or UI source until the author publishes a license or grants permission. Use only independently designed implementations based on feature requirements. Verify every privileged command and its reversibility. |

## Selected product architecture

GRIMENGINE remains an original application, not a blind multi-repository code dump.

- **Foundation:** GameCore-style Kotlin/Compose modular architecture, honest telemetry, per-game profiles, overlays and reversible operations.
- **Performance engine:** Rust policy/orchestration inspired by Stellar-Tweaks, isolated behind a narrow interface. Android APIs and privileged commands remain in Kotlin adapters.
- **Feature backlog informed by CatSmoker:** game library, configuration inspection/export, DNS profile management, diagnostics console and clear Root/Shizuku/Non-Root flows. These are to be independently implemented unless a separately licensed component is deliberately adopted.
- **Feature backlog informed by Muimex11:** floating Game Space dock, active-app context, low-overhead live overlay, Android Game Mode integration, Samsung-specific tools with explicit restore actions, resolution/DPI and DNS profiles. The repository has no clearly discoverable LICENSE file at the reviewed paths, so its code and assets are not assumed reusable.
- **Access backends:** capability probes are read-only by default. Root and Shizuku actions require an explicit user-initiated check, scoped permission, operation preview, read-back verification and rollback where supported.
- **No false optimization:** never claim FPS gains or report invented frame-rate, CPU/GPU clock or thermal readings.

## License and attribution rules

1. Keep the GRIMENGINE original code license separate from third-party components.
2. Maintain `LICENSES/` with each adopted component's exact license and copyright notices.
3. For Apache-2.0 material, include the license, preserve notices, mark modified files, and include upstream NOTICE material if supplied.
4. CC BY-NC-SA 4.0 material is not compatible with a blanket MIT relicensing of adapted portions. Any direct adaptation needs clear attribution, change indication, license link and ShareAlike distribution under CC BY-NC-SA 4.0; it must not be used commercially.
5. Before importing a source directory, inspect its dependencies, assets, embedded licenses and any files with different headers.
6. Muimex11 currently has no LICENSE / LICENSE.md / NOTICE file at the inspected root paths. Until the author clarifies licensing, do not copy source code, assets, names or distinctive UI. Ask for explicit permission or implement from independently written specifications.

## Safety filter for privileged gaming features

| Feature idea | GRIMENGINE decision |
|---|---|
| Floating dock and live telemetry | Candidate; implement with explicit overlay permission, lifecycle controls and battery-aware sampling |
| Active-app detection | Candidate; use supported Android APIs and minimum package visibility; do not request broad package access without need |
| Android Game Mode | Candidate; use documented APIs and capability checks |
| Refresh-rate / resolution / DPI controls | Conditional; show device-supported modes, preview, permission requirement, original values and restore |
| DNS profiles | Candidate; use Android-supported Private DNS / VPN APIs and clearly disclose scope |
| Samsung GOS or vendor service changes | Device-specific only; no generic package disabling, verify target firmware and provide recovery |
| Force CPU performance / thermal override / suspend thermal limits | Rejected as automatic optimization; never bypass thermal safeguards |
| Kill background apps / freeze security or logging services | Rejected as one-tap boost; can impair app stability, notifications and security |
| Auto clicker / touch automation / crosshair | Excluded from default scope pending Play policy, accessibility-consent, game ToS and anti-cheat review |
| Shizuku shell terminal | Not exposed as an unrestricted general-purpose shell; use typed allow-listed operations with audit and confirmation |

## Current implementation state

The existing GRIMENGINE scaffold and telemetry work remain the implementation base. This audit branch intentionally adds an integration plan only; it does not claim that upstream modules, Shizuku, Root execution or the Rust engine are fully integrated.

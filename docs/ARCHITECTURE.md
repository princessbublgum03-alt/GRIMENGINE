# Architecture

## Boundaries
- `app`: Compose UI and app lifecycle.
- `core:model`: source-aware domain types.
- `core:telemetry`: read-only measurement providers.
- `engine:rust`: policy/planning core; no privileged hardware writes.
- Future `integrations:*`: isolated Root, Shizuku, and Non-Root adapters.

## Interface principles
- Functional Gothic visual language: restrained graphite, muted red, and limited brass accents.
- No ornamental runes, decorative fantasy imagery, gratuitous gradients, or fake dashboard widgets.
- Prioritize legibility, information density, consistent spacing, and clear action states.
- Every visible metric must have a real source or an explicit unavailable state.

## Measurement contract
A measurement must carry its state and source. Never convert unavailable data to zero or an estimate.

## Change contract
Every system mutation must check capability and permission, show the exact change, require confirmation, record prior state where possible, use a narrow adapter, verify read-back, and provide rollback or explain why rollback is unavailable.

# Stellar device capability and adapter registry

GRIMENGINE's next Stellar-focused layer is a read-only registry that describes what the current device exposes before a policy decision can be translated into a platform operation.

## Device identity

The registry records manufacturer, model, Android API level and SoC model when Android exposes it. It does not infer a GPU, CPU microarchitecture, thermal design limit or vendor family from a marketing device name.

## Capability states

- `AVAILABLE`: a public telemetry signal was observed or an allow-listed read-only node was readable by the app UID.
- `REQUIRES_PRIVILEGE`: a known read path exists but is not readable to the app UID, or an explicit backend permission is still missing.
- `UNAVAILABLE`: the backend or public signal is currently unavailable.
- `NOT_SUPPORTED`: the Android API level does not support the signal.
- `NOT_CHECKED`: no validated adapter/path is implemented yet.

A readable node proves only that a read is possible. It does not imply that a related write operation is supported, safe, or appropriate.

## Initial read-only registry

| Domain | Discovery source | Current boundary |
|---|---|---|
| Battery | `ACTION_BATTERY_CHANGED` | Public Android API |
| Thermal severity | `PowerManager.currentThermalStatus` | Public Android API, Android 10+ |
| Thermal zones | `/sys/class/thermal/thermal_zone*/temp` | Readability probe only; sensor names/units not yet mapped |
| Display | `Display.getRefreshRate` | Public Android API |
| CPU load | `/proc/stat` | App-UID read only |
| CPU frequency | CPUFreq policy current-frequency nodes | App-UID read only |
| GPU clock | Small known vendor-path allow-list | Discovery only; no generic vendor support claimed |
| FPS | SurfaceFlinger frame statistics | Not implemented |
| Root | Explicit user-triggered fixed `su -c id` | Identity probe only |
| Shizuku | Binder, permission and server UID | No UserService command adapter yet |

## Adapter registry

The registry exposes typed adapter descriptors with operation, required access class, current capability state and source. Initial descriptors are read-only. It deliberately contains no generic shell runner and no write operation.

Root and Shizuku are not interchangeable:
- Shizuku UID 2000 is ADB/shell privilege.
- Shizuku UID 0 is Root.
- Permission granted does not guarantee a particular sysfs path is accessible.
- A Root identity check does not authorize an arbitrary command or system change.

## Stellar policy integration

The Rust policy engine remains deterministic and side-effect free. The registry is the device-specific evidence layer that a future policy input mapper can consult. The intended chain is:

`telemetry -> capability snapshot -> Rust policy -> typed operation proposal -> preview -> explicit confirmation -> bounded adapter -> read-back -> rollback`

No write-capable tuning adapter is enabled in this milestone. CPU governor, min/max frequency, GPU devfreq, scheduler, thermal controls, charging behavior and display mode remain read-only/locked until each action has:
1. a documented per-device allow-list and units;
2. a saved baseline and bounds validation;
3. a user-visible preview and explicit confirmation;
4. post-write read-back verification;
5. timeout and rollback behavior;
6. tests for permission loss, partial failure and device reboot.

## Validation

This registry currently performs local filesystem metadata/readability probes and reads Android build metadata. Device-specific results must be validated on physical hardware. Missing vendor interfaces remain unavailable rather than being guessed.

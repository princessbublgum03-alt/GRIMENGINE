# Telemetry contract

GRIMENGINE currently reads a small set of public Android signals:

| Signal | Source | Notes |
|---|---|---|
| Device model | `Build.MANUFACTURER`, `Build.MODEL` | Identifies the current device |
| Android version | `Build.VERSION` | Release and API level |
| Battery level | `ACTION_BATTERY_CHANGED` | Percentage derived from level/scale |
| Battery temperature | `ACTION_BATTERY_CHANGED` | Reported in tenths of a degree Celsius |
| Thermal status | `PowerManager.currentThermalStatus` | Android 10+; this is a severity state, not a sensor temperature |
| Display refresh rate | `Display.getRefreshRate()` | Current display mode refresh rate |

## Deliberately unavailable

- **Game FPS:** no reliable per-game frame timing source is connected yet.
- **CPU load:** no verified device-wide CPU sampling implementation is connected yet.

These values remain unavailable rather than being inferred from clocks, benchmark scores, or arbitrary placeholders.

## Refresh and permissions

The current screen refreshes its read-only snapshot every five seconds. These signals do not require Root, Shizuku, overlay permission, or special runtime permissions.

Battery temperature is the battery-reported temperature, not CPU/GPU temperature. Thermal status is reported separately as a platform severity level. Do not compare these two values as if they were the same sensor.

## Next telemetry work

1. Add tests for source/state mapping and invalid battery broadcasts.
2. Add device diagnostics with source, timestamp, and API support.
3. Investigate trustworthy game frame timing sources with explicit per-device capability detection.
4. Implement CPU sampling only with a documented source, sampling interval, and permission/failure behavior.

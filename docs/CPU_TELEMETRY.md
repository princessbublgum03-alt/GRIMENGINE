# CPU telemetry

GRIMENGINE now has an independently implemented, read-only CPU telemetry reader informed by the FrameX feature audit.

## Utilization

- Reads the aggregate `cpu ` row from `/proc/stat` through the app UID when readable, or through the fixed-path Shizuku UserService after permission is granted.
- Computes utilization from deltas between consecutive samples.
- Includes user, nice, system, idle, iowait, irq, softirq and steal counters; guest counters are not added a second time.
- The first sample is intentionally unavailable because no valid delta exists yet.
- Counter resets, malformed rows and impossible deltas produce an unavailable reading instead of a fabricated percentage.

## Frequency

- Checks CPUFreq policy directories under `/sys/devices/system/cpu/cpufreq/policy*`.
- Reads `scaling_cur_freq`, then `cpuinfo_cur_freq` as a fallback.
- If policy directories are not exposed, checks CPU 0's CPUFreq directory.
- Reports one value or a range across readable policies.
- Values outside a conservative 100 MHz–10 GHz sanity range are rejected.
- These files are read only. No governor, min/max frequency, online-core or other system control is written.

Linux CPUFreq documentation describes `cpuinfo_cur_freq` as the hardware-observed current frequency in kHz when supported, and the Android kernel documentation describes policy-specific CPUFreq sysfs interfaces. Availability remains kernel/vendor/permission dependent. See https://android.googlesource.com/kernel/common/+/9bbf8e17d8521211c5c5516ed5ec78d7581aacff/Documentation/admin-guide/pm/cpufreq.rst

## Limitations

- CPU utilization is system-wide, not per-game process utilization.
- The Shizuku CPU path is implemented but requires physical-device validation on each Android/OEM combination; UID 2000 does not guarantee access on every device.
- If the UserService is not bound or the shell UID cannot read the file, the reading remains unavailable.
- CPU frequency may be unavailable to the app UID on some devices.
- Frequency is a point-in-time read, not a time series.
- FPS is still unavailable until a scoped, verified SurfaceFlinger telemetry adapter is implemented.
- Sampling currently follows the dashboard's five-second refresh interval.

## Tests

Unit tests cover aggregate counter parsing, malformed values, counter resets and utilization calculations. Device-side accuracy and vendor coverage still require physical-device validation.

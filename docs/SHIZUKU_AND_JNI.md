# Shizuku and JNI integration

## Shizuku API

GRIMENGINE uses the official `dev.rikka.shizuku:api` and `dev.rikka.shizuku:provider` artifacts (13.1.5). The Shizuku provider is declared in the app manifest as documented by the upstream API project.

The access controller:
- tracks Binder arrival and death while the Activity is started;
- checks whether the Shizuku server is reachable;
- checks this app's Shizuku permission;
- requests permission only after the user presses the access button;
- reads the server UID after permission is granted (UID 2000 is ADB/shell; UID 0 is root);
- unregisters listeners when the Activity stops.

Shizuku started through wireless debugging normally has ADB/shell-level privileges, not unrestricted root. Available operations vary by Android release and the server identity. A granted Shizuku permission is not proof that every privileged operation is available.

### Read-only CPU telemetry UserService

After Shizuku permission is granted, GRIMENGINE binds a non-daemon UserService using the official Shizuku API. The service exposes a narrow AIDL interface:
- read the single aggregate `cpu ` row from the fixed path `/proc/stat`;
- report its own Linux UID for validation;
- handle the reserved destroy transaction.

The caller cannot provide a path, command, environment, or write request. The service returns at most 512 characters, and the app accepts only UID 2000 (ADB/shell) or UID 0 (Root). The app computes utilization from consecutive samples using the existing tested CPU counter parser. If the service is unavailable or the sample is malformed, CPU load remains unavailable.

The service is non-daemon and is unbound when the Activity stops. No arbitrary shell process is launched, no sysfs node is written, and no system setting is changed. The Shizuku UserService design follows the official API guide: https://github.com/RikkaApps/Shizuku-API#user-service.

## Rust JNI bridge

The Android app calls the deterministic Rust policy evaluator through `RustPolicyBridge`. The JNI entry point accepts typed profile, backend, battery, battery-saver and thermal inputs and returns a seven-field response.

The bridge is deliberately narrow:
- no arbitrary command strings;
- no shell execution;
- no filesystem or sysfs writes;
- no hardware writes;
- missing native library returns an unavailable result rather than a fabricated policy decision.

GitHub Actions installs Android NDK 27.2.12479018, builds the Rust `cdylib` for arm64-v8a, armeabi-v7a, x86 and x86_64 using cargo-ndk, then assembles the Android APK. Rust policy tests run in a separate CI job.

## Current limitations

- Device-side installation and Shizuku permission flow have not yet been tested on physical hardware.
- The CI workflow must pass before the JNI artifacts or APK can be considered verified.
- Root detection outside a Shizuku server reporting UID 0 is not implemented.
- No typed privileged operation adapters are enabled yet.


## Explicit Root identity probe

The dashboard exposes a user-triggered Root check. It runs only after the user presses the button and executes the fixed read-only command `su -c id`. It validates that the returned identity contains UID 0, enforces an eight-second timeout, and does not accept arbitrary command input. The probe does not modify system settings or persist a privileged shell session.

A failed or unavailable probe is not treated as proof that the device is unrooted; it only reports that Root access could not be confirmed by this check.

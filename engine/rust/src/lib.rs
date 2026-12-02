#![deny(unsafe_op_in_unsafe_fn)]

//! Conservative performance-policy core inspired by Stellar Tweaks' separation
//! of policy/orchestration from platform-specific Android adapters.
//! This crate computes recommendations only: it never writes sysfs, kernel,
//! governor, display, charging, or thermal settings.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Profile {
    Balanced,
    Gaming,
    PowerSaver,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AccessMode {
    NonRoot,
    Shizuku,
    Root,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum ThermalLevel {
    Unknown,
    Nominal,
    Light,
    Moderate,
    Severe,
    Critical,
    Emergency,
    Shutdown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PolicyInput {
    pub requested_profile: Profile,
    pub access_mode: AccessMode,
    /// Set only after the relevant backend has been explicitly authorized.
    pub backend_authorized: bool,
    pub battery_percent: Option<u8>,
    pub battery_saver_enabled: bool,
    pub thermal_level: ThermalLevel,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DecisionReason {
    UserSelectionAccepted,
    BatterySaverActive,
    BatteryCriticallyLow,
    ThermalPressure,
    CriticalThermalPressure,
    PrivilegedBackendUnavailable,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PolicyDecision {
    pub requested_profile: Profile,
    pub recommended_profile: Profile,
    pub reason: DecisionReason,
    /// A hint only; it does not mean an operation is implemented or executed.
    pub privileged_adapter_may_be_considered: bool,
    pub performance_increases_allowed: bool,
    pub requires_confirmation: bool,
    /// This policy engine never executes hardware/system changes.
    pub contains_hardware_writes: bool,
}

/// Explicitly bounded operations that a future platform adapter may request.
/// These are policy labels only; this crate does not execute them.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TuningOperation {
    CpuFrequencyIncrease,
    GpuFrequencyIncrease,
    SchedulerPerformanceMode,
    RestoreBaseline,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OperationContext {
    pub backend_authorized: bool,
    pub device_capability_confirmed: bool,
    pub baseline_captured: bool,
    pub user_confirmed: bool,
    pub battery_percent: Option<u8>,
    pub battery_saver_enabled: bool,
    pub thermal_level: ThermalLevel,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum OperationBlockReason {
    BackendNotAuthorized,
    DeviceCapabilityNotConfirmed,
    BaselineNotCaptured,
    UserConfirmationRequired,
    ThermalSignalUnknown,
    ThermalPressure,
    BatterySaverActive,
    BatteryTooLow,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OperationGate {
    pub allowed: bool,
    pub block_reason: Option<OperationBlockReason>,
}

/// Pure preflight gate for a future reversible adapter.
///
/// Performance-increasing operations are denied unless thermal telemetry is
/// known and below Moderate, battery is above 20%, Battery Saver is off, and
/// all device/backend/baseline/confirmation preconditions are satisfied.
pub fn evaluate_operation(
    operation: TuningOperation,
    context: OperationContext,
) -> OperationGate {
    let block_reason = if !context.backend_authorized {
        Some(OperationBlockReason::BackendNotAuthorized)
    } else if !context.device_capability_confirmed {
        Some(OperationBlockReason::DeviceCapabilityNotConfirmed)
    } else if !context.baseline_captured {
        Some(OperationBlockReason::BaselineNotCaptured)
    } else if !context.user_confirmed {
        Some(OperationBlockReason::UserConfirmationRequired)
    } else if matches!(
        operation,
        TuningOperation::CpuFrequencyIncrease
            | TuningOperation::GpuFrequencyIncrease
            | TuningOperation::SchedulerPerformanceMode
    ) && context.thermal_level == ThermalLevel::Unknown {
        Some(OperationBlockReason::ThermalSignalUnknown)
    } else if matches!(
        operation,
        TuningOperation::CpuFrequencyIncrease
            | TuningOperation::GpuFrequencyIncrease
            | TuningOperation::SchedulerPerformanceMode
    ) && context.thermal_level >= ThermalLevel::Moderate {
        Some(OperationBlockReason::ThermalPressure)
    } else if matches!(
        operation,
        TuningOperation::CpuFrequencyIncrease
            | TuningOperation::GpuFrequencyIncrease
            | TuningOperation::SchedulerPerformanceMode
    ) && context.battery_saver_enabled {
        Some(OperationBlockReason::BatterySaverActive)
    } else if matches!(
        operation,
        TuningOperation::CpuFrequencyIncrease
            | TuningOperation::GpuFrequencyIncrease
            | TuningOperation::SchedulerPerformanceMode
    ) && context.battery_percent.is_none_or(|value| value <= 20) {
        Some(OperationBlockReason::BatteryTooLow)
    } else {
        None
    };

    OperationGate {
        allowed: block_reason.is_none(),
        block_reason,
    }
}

pub fn evaluate(input: PolicyInput) -> PolicyDecision {
    let thermal_restricts_performance = input.thermal_level >= ThermalLevel::Moderate;
    let thermal_known = input.thermal_level != ThermalLevel::Unknown;
    let critical_thermal = input.thermal_level >= ThermalLevel::Critical;
    let battery_critically_low = input.battery_percent.is_some_and(|value| value <= 10);
    let low_battery = input.battery_percent.is_some_and(|value| value <= 20);

    let (recommended_profile, reason) = if critical_thermal {
        (Profile::PowerSaver, DecisionReason::CriticalThermalPressure)
    } else if input.thermal_level >= ThermalLevel::Severe {
        (Profile::Balanced, DecisionReason::ThermalPressure)
    } else if input.battery_saver_enabled {
        (Profile::PowerSaver, DecisionReason::BatterySaverActive)
    } else if battery_critically_low {
        (Profile::PowerSaver, DecisionReason::BatteryCriticallyLow)
    } else if low_battery && input.requested_profile == Profile::Gaming {
        (Profile::Balanced, DecisionReason::BatteryCriticallyLow)
    } else if thermal_restricts_performance && input.requested_profile == Profile::Gaming {
        (Profile::Balanced, DecisionReason::ThermalPressure)
    } else if input.access_mode == AccessMode::NonRoot || !input.backend_authorized {
        (input.requested_profile, DecisionReason::PrivilegedBackendUnavailable)
    } else {
        (input.requested_profile, DecisionReason::UserSelectionAccepted)
    };

    let privileged_adapter_may_be_considered =
        input.access_mode != AccessMode::NonRoot && input.backend_authorized;

    PolicyDecision {
        requested_profile: input.requested_profile,
        recommended_profile,
        reason,
        privileged_adapter_may_be_considered,
        performance_increases_allowed: thermal_known
            && !thermal_restricts_performance
            && !low_battery
            && !input.battery_saver_enabled,
        requires_confirmation: true,
        contains_hardware_writes: false,
    }
}

/// Compatibility helper retained for the original scaffold API.
pub fn plan_profile(profile: Profile, access: AccessMode) -> PolicyDecision {
    evaluate(PolicyInput {
        requested_profile: profile,
        access_mode: access,
        backend_authorized: false,
        battery_percent: None,
        battery_saver_enabled: false,
        thermal_level: ThermalLevel::Unknown,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn input(profile: Profile, thermal: ThermalLevel, battery: Option<u8>) -> PolicyInput {
        PolicyInput {
            requested_profile: profile,
            access_mode: AccessMode::Root,
            backend_authorized: true,
            battery_percent: battery,
            battery_saver_enabled: false,
            thermal_level: thermal,
        }
    }

    #[test]
    fn severe_thermal_pressure_never_recommends_gaming() {
        let result = evaluate(input(Profile::Gaming, ThermalLevel::Severe, Some(80)));
        assert_eq!(result.recommended_profile, Profile::Balanced);
        assert!(!result.performance_increases_allowed);
    }

    #[test]
    fn critical_thermal_pressure_recommends_power_saver() {
        let result = evaluate(input(Profile::Gaming, ThermalLevel::Critical, Some(80)));
        assert_eq!(result.recommended_profile, Profile::PowerSaver);
        assert_eq!(result.reason, DecisionReason::CriticalThermalPressure);
    }

    #[test]
    fn low_battery_reduces_gaming_request() {
        let result = evaluate(input(Profile::Gaming, ThermalLevel::Nominal, Some(8)));
        assert_eq!(result.recommended_profile, Profile::PowerSaver);
    }

    #[test]
    fn non_root_does_not_claim_privileged_access() {
        let result = evaluate(PolicyInput {
            requested_profile: Profile::Gaming,
            access_mode: AccessMode::NonRoot,
            backend_authorized: false,
            battery_percent: Some(90),
            battery_saver_enabled: false,
            thermal_level: ThermalLevel::Nominal,
        });
        assert!(!result.privileged_adapter_may_be_considered);
        assert_eq!(result.recommended_profile, Profile::Gaming);
    }

    #[test]
    fn policy_never_executes_hardware_changes() {
        let result = plan_profile(Profile::Gaming, AccessMode::Root);
        assert!(result.requires_confirmation);
        assert!(!result.contains_hardware_writes);
        assert!(!result.privileged_adapter_may_be_considered);
    }


    #[test]
    fn unknown_thermal_signal_blocks_performance_increases() {
        let result = evaluate(input(Profile::Gaming, ThermalLevel::Unknown, Some(90)));
        assert!(!result.performance_increases_allowed);
    }


    #[test]
    fn operation_gate_requires_all_preconditions() {
        let context = OperationContext {
            backend_authorized: true,
            device_capability_confirmed: true,
            baseline_captured: true,
            user_confirmed: true,
            battery_percent: Some(80),
            battery_saver_enabled: false,
            thermal_level: ThermalLevel::Nominal,
        };
        let result = evaluate_operation(TuningOperation::CpuFrequencyIncrease, context);
        assert!(result.allowed);
        assert_eq!(result.block_reason, None);
    }

    #[test]
    fn operation_gate_blocks_unknown_thermal_for_performance_increase() {
        let context = OperationContext {
            backend_authorized: true,
            device_capability_confirmed: true,
            baseline_captured: true,
            user_confirmed: true,
            battery_percent: Some(90),
            battery_saver_enabled: false,
            thermal_level: ThermalLevel::Unknown,
        };
        let result = evaluate_operation(TuningOperation::GpuFrequencyIncrease, context);
        assert!(!result.allowed);
        assert_eq!(result.block_reason, Some(OperationBlockReason::ThermalSignalUnknown));
    }

    #[test]
    fn operation_gate_blocks_missing_baseline() {
        let context = OperationContext {
            backend_authorized: true,
            device_capability_confirmed: true,
            baseline_captured: false,
            user_confirmed: true,
            battery_percent: Some(90),
            battery_saver_enabled: false,
            thermal_level: ThermalLevel::Nominal,
        };
        let result = evaluate_operation(TuningOperation::SchedulerPerformanceMode, context);
        assert_eq!(result.block_reason, Some(OperationBlockReason::BaselineNotCaptured));
    }

    #[test]
    fn restore_baseline_still_requires_authorization_and_confirmation() {
        let context = OperationContext {
            backend_authorized: true,
            device_capability_confirmed: true,
            baseline_captured: true,
            user_confirmed: false,
            battery_percent: None,
            battery_saver_enabled: true,
            thermal_level: ThermalLevel::Unknown,
        };
        let result = evaluate_operation(TuningOperation::RestoreBaseline, context);
        assert_eq!(result.block_reason, Some(OperationBlockReason::UserConfirmationRequired));
    }

    #[test]
    fn performance_gate_blocks_moderate_thermal_battery_saver_and_low_battery() {
        let base = OperationContext {
            backend_authorized: true,
            device_capability_confirmed: true,
            baseline_captured: true,
            user_confirmed: true,
            battery_percent: Some(80),
            battery_saver_enabled: false,
            thermal_level: ThermalLevel::Nominal,
        };
        let mut thermal = base;
        thermal.thermal_level = ThermalLevel::Moderate;
        assert_eq!(
            evaluate_operation(TuningOperation::CpuFrequencyIncrease, thermal).block_reason,
            Some(OperationBlockReason::ThermalPressure)
        );
        let mut saver = base;
        saver.battery_saver_enabled = true;
        assert_eq!(
            evaluate_operation(TuningOperation::CpuFrequencyIncrease, saver).block_reason,
            Some(OperationBlockReason::BatterySaverActive)
        );
        let mut battery = base;
        battery.battery_percent = Some(20);
        assert_eq!(
            evaluate_operation(TuningOperation::CpuFrequencyIncrease, battery).block_reason,
            Some(OperationBlockReason::BatteryTooLow)
        );
    }

    #[test]
    fn battery_saver_takes_priority_over_gaming_request() {
        let mut policy = input(Profile::Gaming, ThermalLevel::Nominal, Some(70));
        policy.battery_saver_enabled = true;
        let result = evaluate(policy);
        assert_eq!(result.recommended_profile, Profile::PowerSaver);
    }
}


/// JNI entry point consumed by `RustPolicyBridge` in the Android application.
/// The wire format is a stable seven-field pipe-delimited record.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_grimengine_app_engine_RustPolicyBridge_nativeEvaluate(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    requested_profile: jni::sys::jint,
    access_mode: jni::sys::jint,
    backend_authorized: jni::sys::jboolean,
    battery_percent: jni::sys::jint,
    battery_saver_enabled: jni::sys::jboolean,
    thermal_level: jni::sys::jint,
) -> jni::sys::jstring {
    let profile = match requested_profile {
        1 => Profile::Gaming,
        2 => Profile::PowerSaver,
        _ => Profile::Balanced,
    };
    let access = match access_mode {
        1 => AccessMode::Shizuku,
        2 => AccessMode::Root,
        _ => AccessMode::NonRoot,
    };
    let thermal = match thermal_level {
        1 => ThermalLevel::Nominal,
        2 => ThermalLevel::Light,
        3 => ThermalLevel::Moderate,
        4 => ThermalLevel::Severe,
        5 => ThermalLevel::Critical,
        6 => ThermalLevel::Emergency,
        7 => ThermalLevel::Shutdown,
        _ => ThermalLevel::Unknown,
    };
    let battery = if (0..=100).contains(&battery_percent) {
        Some(battery_percent as u8)
    } else {
        None
    };

    let decision = evaluate(PolicyInput {
        requested_profile: profile,
        access_mode: access,
        backend_authorized: backend_authorized != 0,
        battery_percent: battery,
        battery_saver_enabled: battery_saver_enabled != 0,
        thermal_level: thermal,
    });

    let profile_code = |value: Profile| match value {
        Profile::Balanced => 0,
        Profile::Gaming => 1,
        Profile::PowerSaver => 2,
    };
    let reason_code = match decision.reason {
        DecisionReason::UserSelectionAccepted => 0,
        DecisionReason::BatterySaverActive => 1,
        DecisionReason::BatteryCriticallyLow => 2,
        DecisionReason::ThermalPressure => 3,
        DecisionReason::CriticalThermalPressure => 4,
        DecisionReason::PrivilegedBackendUnavailable => 5,
    };
    let encoded = format!(
        "{}|{}|{}|{}|{}|{}|{}",
        profile_code(decision.requested_profile),
        profile_code(decision.recommended_profile),
        reason_code,
        u8::from(decision.privileged_adapter_may_be_considered),
        u8::from(decision.performance_increases_allowed),
        u8::from(decision.requires_confirmation),
        u8::from(decision.contains_hardware_writes),
    );

    match env.new_string(encoded) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

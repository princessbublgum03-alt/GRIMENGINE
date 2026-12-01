#![forbid(unsafe_code)]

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

pub fn evaluate(input: PolicyInput) -> PolicyDecision {
    let thermal_restricts_performance = input.thermal_level >= ThermalLevel::Moderate;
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
        performance_increases_allowed: !thermal_restricts_performance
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
    fn battery_saver_takes_priority_over_gaming_request() {
        let mut policy = input(Profile::Gaming, ThermalLevel::Nominal, Some(70));
        policy.battery_saver_enabled = true;
        let result = evaluate(policy);
        assert_eq!(result.recommended_profile, Profile::PowerSaver);
    }
}

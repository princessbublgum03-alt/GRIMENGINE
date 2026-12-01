#![forbid(unsafe_code)]

//! Conservative policy core. Hardware writes are intentionally not implemented here.

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Profile { Balanced, Gaming, PowerSaver }

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AccessMode { NonRoot, Shizuku, Root }

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Capability {
    Available,
    PermissionRequired(&'static str),
    Unsupported(&'static str),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ActionPlan {
    pub profile: Profile,
    pub requires_confirmation: bool,
    pub changes_hardware: bool,
}

/// Produces a plan only. Applying changes belongs to an audited platform adapter.
pub fn plan_profile(profile: Profile, _access: AccessMode) -> ActionPlan {
    ActionPlan { profile, requires_confirmation: true, changes_hardware: false }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn profile_plan_never_writes_hardware() {
        let plan = plan_profile(Profile::Gaming, AccessMode::Root);
        assert!(plan.requires_confirmation);
        assert!(!plan.changes_hardware);
    }
}

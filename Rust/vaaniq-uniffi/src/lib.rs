//! UniFFI surface for vaaniq-core. Coarse-grained JSON contract identical to iOS
//! (plan §6): never per-token/per-frame. Input caps enforced before parsing (§18.6).
uniffi::setup_scaffolding!();

const MAX_INPUT_BYTES: usize = 16 * 1024;
const MAX_RULES_BYTES: usize = 256 * 1024;
pub const SCHEMA_VERSION: u32 = 1;

fn capped(input: &str, max: usize) -> bool {
    input.len() <= max
}

/// Startup handshake values (plan §18.6): bindings/core/schema must agree, fail-closed.
#[uniffi::export]
pub fn schema_version() -> u32 {
    SCHEMA_VERSION
}

#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

#[uniffi::export]
pub fn parse_command_json(input: String) -> String {
    if !capped(&input, MAX_INPUT_BYTES) {
        return r#"{"action":"none","reply":""}"#.to_string();
    }
    vaaniq_core::parse_command_json(&input)
}

#[uniffi::export]
pub fn parse_model_output_json(input: String) -> String {
    if !capped(&input, MAX_INPUT_BYTES) {
        return r#"{"action":"none","reply":""}"#.to_string();
    }
    vaaniq_core::parse_model_output_json(&input)
}

#[uniffi::export]
pub fn match_custom_action_json(input: String, rules_json: String) -> String {
    if !capped(&input, MAX_INPUT_BYTES) || !capped(&rules_json, MAX_RULES_BYTES) {
        return r#"{"action":"none","reply":""}"#.to_string();
    }
    vaaniq_core::match_custom_action_json(&input, &rules_json)
}

#[cfg(test)]
mod tests {
    #[test]
    fn caps_reject_oversize() {
        let big = "x".repeat(super::MAX_INPUT_BYTES + 1);
        assert!(super::parse_command_json(big).contains("\"none\""));
    }
    #[test]
    fn schema_is_one() {
        assert_eq!(super::schema_version(), 1);
    }
}

import Foundation
import VaaniqCoreFFI

/// Swift wrapper over the Rust `vaaniq-core` C FFI (see
/// Rust/vaaniq-core/include/vaaniq_core.h, exposed via the bridging header).
/// All parsing/validation of model output happens in Rust: small,
/// memory-efficient, unit-tested, and identical on every platform.
public enum VaaniqCore {
    public static var version: String {
        guard let ptr = vaaniq_core_version() else { return "unknown" }
        defer { vaaniq_free_string(ptr) }
        return String(cString: ptr)
    }

    /// Parse raw LLM output *or* a plain spoken command into a safe action.
    public static func parse(_ input: String) -> VaaniqAction {
        let json: String = input.withCString { cInput in
            guard let ptr = vaaniq_parse_command(cInput) else {
                return #"{"action":"chat","reply":"Something went wrong."}"#
            }
            defer { vaaniq_free_string(ptr) }
            return String(cString: ptr)
        }
        return VaaniqAction.decode(fromJSON: json)
    }

    /// Validate UNTRUSTED model output (JSON allow-list only).
    public static func parseModelOutput(_ input: String) -> VaaniqAction {
        let json: String = input.withCString { cInput in
            guard let ptr = vaaniq_parse_model_output(cInput) else {
                return #"{"action":"chat","reply":"Something went wrong."}"#
            }
            defer { vaaniq_free_string(ptr) }
            return String(cString: ptr)
        }
        return VaaniqAction.decode(fromJSON: json)
    }

    /// Match user-defined custom actions ("when I say X, do Y") in the
    /// Rust core. Checked before keyword parsing and the LLM, so the
    /// owner's own rules always win. Returns .none when nothing matches.
    public static func matchCustomAction(_ input: String, rulesJSON: String) -> VaaniqAction {
        let json: String = input.withCString { cInput in
            rulesJSON.withCString { cRules in
                guard let ptr = vaaniq_match_custom_action(cInput, cRules) else {
                    return #"{"action":"none","reply":""}"#
                }
                defer { vaaniq_free_string(ptr) }
                return String(cString: ptr)
            }
        }
        return VaaniqAction.decode(fromJSON: json)
    }
}

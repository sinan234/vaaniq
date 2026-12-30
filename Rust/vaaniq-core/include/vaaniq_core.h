#ifndef VAANIQ_CORE_H
#define VAANIQ_CORE_H

#ifdef __cplusplus
extern "C" {
#endif

/// Version string of the Rust core. Caller must free with vaaniq_free_string.
char *vaaniq_core_version(void);

/// Parse the USER'S OWN spoken/typed command (keyword intents incl.
/// memory commands) and return a normalised JSON action:
///   {"action":"send_email","to":"...","subject":"...","body":"...","reply":"..."}
///   {"action":"create_reminder","title":"...","due_hint":"...","reply":"..."}
///   {"action":"create_event","title":"...","when_hint":"...","reply":"..."}
///   {"action":"open_url","url":"...","reply":"..."}
///   {"action":"read_email","query":"...","reply":"..."}
///   {"action":"chat","reply":"..."}
/// Always returns valid JSON. Caller must free with vaaniq_free_string.
char *vaaniq_parse_command(const char *input);

/// Validate UNTRUSTED model output: JSON allow-list only, else chat.
/// Keyword parsing never runs here, so model prose cannot trigger
/// actions or write/delete memories. Caller frees with vaaniq_free_string.
char *vaaniq_parse_model_output(const char *input);

/// Match user-defined custom actions ("when I say X, do Y") before any
/// other parsing. rules_json: [{"trigger":"movie mode","kind":"run_shortcut",
/// "value":"Movie Mode","reply":"Movie mode on"}] with kind one of
/// open_url | run_shortcut | speak | create_reminder; {input} in value/reply
/// is replaced by the words after the trigger. Returns the same JSON action
/// shape as vaaniq_parse_command, or {"action":"none"} when nothing matches.
/// Caller must free with vaaniq_free_string.
char *vaaniq_match_custom_action(const char *input, const char *rules_json);

/// Free a string returned by this library. NULL-safe.
void vaaniq_free_string(char *ptr);

#ifdef __cplusplus
}
#endif

#endif /* VAANIQ_CORE_H */

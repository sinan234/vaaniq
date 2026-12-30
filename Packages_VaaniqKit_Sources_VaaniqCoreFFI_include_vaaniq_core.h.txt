#ifndef VAANIQ_CORE_H
#define VAANIQ_CORE_H

#ifdef __cplusplus
extern "C" {
#endif

/// Version string of the Rust core. Caller must free with vaaniq_free_string.
char *vaaniq_core_version(void);

/// Parse either (a) raw LLM output that may contain a JSON tool call, or
/// (b) a plain spoken command, and return a normalised JSON action:
///   {"action":"send_email","to":"...","subject":"...","body":"...","reply":"..."}
///   {"action":"create_reminder","title":"...","due_hint":"...","reply":"..."}
///   {"action":"create_event","title":"...","when_hint":"...","reply":"..."}
///   {"action":"open_url","url":"...","reply":"..."}
///   {"action":"read_email","query":"...","reply":"..."}
///   {"action":"chat","reply":"..."}
/// Always returns valid JSON. Caller must free with vaaniq_free_string.
char *vaaniq_parse_command(const char *input);

/// Free a string returned by this library. NULL-safe.
void vaaniq_free_string(char *ptr);

#ifdef __cplusplus
}
#endif

#endif /* VAANIQ_CORE_H */

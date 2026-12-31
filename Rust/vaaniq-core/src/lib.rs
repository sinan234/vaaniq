//! vaaniq-core: intent parsing + tool-call validation for Vaaniq.
//!
//! The on-device LLM (Qwen2.5-0.5B) is small, so its output cannot be
//! trusted blindly. This crate is the safety net between the model and
//! the phone:
//!   1. Extract a JSON tool call from noisy model output, if present.
//!   2. Validate the action name against an allow-list and sanitise fields
//!      (length caps, e-mail shape check, URL scheme check).
//!   3. If there is no usable tool call, fall back to deterministic
//!      keyword intent parsing of the raw spoken command, so basic tasks
//!      still work even when the model rambles.
//!   4. Otherwise return a plain chat reply.
//!
//! Everything crossing the FFI boundary is a single JSON string, which
//! keeps the Swift side trivial and the ABI stable.

use serde::Serialize;
use std::ffi::{CStr, CString};
use std::os::raw::c_char;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");

const MAX_FIELD: usize = 2_000;
const MAX_REPLY: usize = 1_000;

#[derive(Serialize, Debug, PartialEq)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum Action {
    SendEmail {
        to: String,
        subject: String,
        body: String,
        reply: String,
    },
    ReadEmail {
        query: String,
        reply: String,
    },
    CreateReminder {
        title: String,
        due_hint: String,
        reply: String,
    },
    CreateEvent {
        title: String,
        when_hint: String,
        reply: String,
    },
    OpenUrl {
        url: String,
        reply: String,
    },
    /// User-defined custom action: run an Apple Shortcut by name.
    RunShortcut {
        name: String,
        url: String,
        reply: String,
    },
    /// User-defined custom action: speak fixed text.
    Speak {
        text: String,
        reply: String,
    },
    /// "remember that ..." -> store a fact in on-device memory.
    Remember {
        fact: String,
        reply: String,
    },
    /// "what did I tell you about ..." -> recall from on-device memory.
    Recall {
        query: String,
        reply: String,
    },
    /// "forget ..." -> delete matching memories.
    Forget {
        query: String,
        reply: String,
    },
    /// No custom action matched (only from match_custom_action).
    None {
        reply: String,
    },
    Chat {
        reply: String,
    },
}

fn cap(s: &str, max: usize) -> String {
    let t = s.trim();
    if t.chars().count() <= max {
        t.to_string()
    } else {
        t.chars().take(max).collect()
    }
}

fn looks_like_email(s: &str) -> bool {
    // Strict addr-spec shape: no whitespace/control/header characters,
    // so a model cannot smuggle ?bcc= or CRLF header injection.
    if s.len() > 254
        || s.chars()
            .any(|c| c.is_whitespace() || c.is_control() || "<>()[]\\,;:\"/?&=%".contains(c))
    {
        return false;
    }
    let mut parts = s.split('@');
    match (parts.next(), parts.next(), parts.next()) {
        (Some(local), Some(domain), None) => {
            !local.is_empty()
                && !local.starts_with('.')
                && !local.ends_with('.')
                && domain.contains('.')
                && !domain.starts_with('.')
                && !domain.ends_with('.')
                && !domain.contains("..")
                && domain
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || ".-".contains(c))
        }
        _ => false,
    }
}

/// Strip CR/LF (header injection) from single-line fields.
fn single_line(s: &str) -> String {
    s.replace(['\r', '\n'], " ").trim().to_string()
}

fn safe_url(s: &str) -> Option<String> {
    let t = s.trim();
    // Model/keyword URLs: https (and maps:) only. No http, tel:, or
    // mailto: — those bypass confirmation stories. No userinfo
    // (example.com@evil.example phishing shape).
    let lower = t.to_lowercase();
    if lower.starts_with("https://") || lower.starts_with("maps:") {
        let authority = t.split('/').nth(2).unwrap_or("");
        if authority.contains('@') || t.contains(char::is_whitespace) {
            return None;
        }
        return Some(cap(t, 500));
    }
    // Bare domain like "github.com/sinan234" -> upgrade to https.
    if t.contains('.') && !t.contains(char::is_whitespace) && !t.contains(':') && !t.contains('@') {
        return Some(format!("https://{}", cap(t, 500)));
    }
    None
}

/// URL check for *user-defined* custom actions. The user wrote the rule
/// themselves, so app schemes (shortcuts://, whatsapp://, ...) are allowed,
/// but script/file/data schemes never are.
fn safe_user_url(s: &str) -> Option<String> {
    let t = s.trim();
    let lower = t.to_lowercase();
    for blocked in [
        "file:",
        "javascript:",
        "data:",
        "blob:",
        "about:",
        // Sensitive: payments, messaging/calls, system settings, and
        // Vaaniq itself (recursion / mic arming) are never rule targets.
        "upi:",
        "sms:",
        "tel:",
        "telprompt:",
        "prefs:",
        "app-prefs:",
        "vaaniq:",
        "facetime:",
        "facetime-audio:",
        "mailto:",
        "imessage:",
        "itms-services:",
        "workflow:",
    ] {
        if lower.starts_with(blocked) {
            return None;
        }
    }
    if let Some(colon) = t.find(':') {
        let scheme = &t[..colon];
        let valid_scheme = !scheme.is_empty()
            && scheme
                .chars()
                .next()
                .is_some_and(|c| c.is_ascii_alphabetic())
            && scheme
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || "+-.".contains(c));
        if valid_scheme && !t.contains(char::is_whitespace) {
            return Some(cap(t, 500));
        }
        return None;
    }
    safe_url(t)
}

/// Percent-encode for shortcuts://run-shortcut?name=...
fn percent_encode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

/// Find a balanced {...} object in `text` that parses as JSON, scanning
/// successive candidates (prose braces / a leading non-action object
/// must not kill a later tool call).
fn extract_json_candidates(text: &str) -> Vec<serde_json::Value> {
    let mut candidates = Vec::new();
    let bytes = text.as_bytes();
    let mut search_from = 0;
    while let Some(rel) = text[search_from..].find('{') {
        let start = search_from + rel;
        let mut depth = 0i32;
        let mut in_str = false;
        let mut escaped = false;
        let mut end = None;
        for (i, &b) in bytes.iter().enumerate().skip(start) {
            match b {
                b'"' if !escaped => in_str = !in_str,
                b'\\' if in_str => escaped = !escaped,
                b'{' if !in_str => depth += 1,
                b'}' if !in_str => {
                    depth -= 1;
                    if depth == 0 {
                        end = Some(i);
                        break;
                    }
                }
                _ => {}
            }
            if b != b'\\' {
                escaped = false;
            }
        }
        match end {
            Some(i) => {
                if let Ok(value) = serde_json::from_str::<serde_json::Value>(&text[start..=i]) {
                    candidates.push(value);
                }
                search_from = i + 1;
            }
            None => break,
        }
    }
    candidates
}

fn get_str(v: &serde_json::Value, key: &str) -> String {
    v.get(key)
        .and_then(|x| x.as_str())
        .map(|s| cap(s, MAX_FIELD))
        .unwrap_or_default()
}

/// Validate a model-produced tool call. Returns None if it is not a
/// recognised, safe action (caller then falls back to keyword parsing).
fn action_from_json(v: &serde_json::Value) -> Option<Action> {
    let name = v.get("action")?.as_str()?.trim().to_lowercase();
    let reply = {
        let r = get_str(v, "reply");
        if r.is_empty() {
            "Done.".to_string()
        } else {
            cap(&r, MAX_REPLY)
        }
    };
    match name.as_str() {
        "send_email" | "email" | "compose_email" => {
            let to = get_str(v, "to");
            if !looks_like_email(&to) {
                return None;
            }
            Some(Action::SendEmail {
                to,
                subject: single_line(&get_str(v, "subject")),
                body: get_str(v, "body"),
                reply,
            })
        }
        "read_email" | "check_email" | "open_email" | "list_email" => Some(Action::ReadEmail {
            query: get_str(v, "query"),
            reply,
        }),
        "create_reminder" | "reminder" | "remind" => {
            let title = get_str(v, "title");
            if title.is_empty() {
                return None;
            }
            Some(Action::CreateReminder {
                title,
                due_hint: get_str(v, "due_hint"),
                reply,
            })
        }
        "create_event" | "calendar_event" | "schedule" => {
            let title = get_str(v, "title");
            if title.is_empty() {
                return None;
            }
            Some(Action::CreateEvent {
                title,
                when_hint: get_str(v, "when_hint"),
                reply,
            })
        }
        "open_url" | "open" | "browse" => {
            let url = safe_url(&get_str(v, "url"))?;
            Some(Action::OpenUrl { url, reply })
        }
        "chat" | "reply" | "none" => Some(Action::Chat { reply }),
        _ => None,
    }
}

/// Deterministic fallback: parse the user's raw spoken words.
/// This is what makes basic tasks reliable with a 0.5B model.
/// Remainder of `text` after a lowercase-matched prefix, mapped by
/// char count so Unicode lowercase length changes (İ, ﬀ, K) can never
/// slice mid-character and panic.
fn original_after_prefix(text: &str, lower: &str, prefixes: &[&str]) -> Option<String> {
    let rest = strip_any_prefix(lower, prefixes)?;
    let prefix_chars = lower.chars().count() - rest.chars().count();
    Some(text.chars().skip(prefix_chars).collect())
}

fn action_from_keywords(raw: &str) -> Option<Action> {
    let text = raw.trim();
    // Normalise curly apostrophe so "don’t forget" matches.
    let lower = text.to_lowercase().replace('\u{2019}', "'");

    // On-device memory: "remember that my wifi password is ..."
    if let Some(rest) = original_after_prefix(
        text,
        &lower,
        &["remember that ", "remember ", "note that ", "don't forget "],
    ) {
        let fact = rest.trim().to_string();
        if !fact.is_empty() {
            return Some(Action::Remember {
                reply: format!("Saved to memory: {}", cap(&fact, 120)),
                fact: cap(&fact, 500),
            });
        }
    }
    // "what did i tell you about ..." / "do you remember ..."
    if let Some(rest) = strip_any_prefix(
        &lower,
        &[
            "what did i tell you about ",
            "what do you remember about ",
            "do you remember ",
            "recall ",
        ],
    ) {
        let query = rest.trim().trim_end_matches('?').to_string();
        return Some(Action::Recall {
            reply: String::new(),
            query: cap(&query, 200),
        });
    }
    // "forget ..." (but not "forget it")
    if let Some(rest) = strip_any_prefix(&lower, &["forget about ", "forget "]) {
        let query = rest.trim().trim_end_matches(['.', '?']).to_string();
        if !query.is_empty() && query != "it" {
            return Some(Action::Forget {
                reply: String::new(),
                query: cap(&query, 200),
            });
        }
    }

    // "remind me to call Aman tomorrow at 5"
    if let Some(rest) =
        original_after_prefix(text, &lower, &["remind me to ", "remind me ", "reminder "])
    {
        let original = rest.trim();
        return Some(Action::CreateReminder {
            title: cap(original, 200),
            due_hint: extract_time_hint(&lower),
            reply: format!("Reminder set: {}", cap(original, 120)),
        });
    }

    // "open github.com" / "open youtube"
    if let Some(rest) = strip_any_prefix(&lower, &["open ", "go to ", "browse "]) {
        let target = rest.trim().trim_end_matches(['.', '!']);
        let known: &[(&str, &str)] = &[
            ("youtube", "https://youtube.com"),
            ("github", "https://github.com"),
            ("gmail", "https://mail.google.com"),
            ("maps", "maps:"),
            ("whatsapp", "https://wa.me"),
            ("linkedin", "https://linkedin.com"),
        ];
        for (name, url) in known {
            if target == *name {
                return Some(Action::OpenUrl {
                    url: url.to_string(),
                    reply: format!("Opening {name}."),
                });
            }
        }
        if let Some(url) = safe_url(target) {
            return Some(Action::OpenUrl {
                reply: format!("Opening {target}."),
                url,
            });
        }
    }

    // "send an email to a@b.com saying ..." / "email a@b.com about ..."
    let has_send_verb = ["send", "write", "compose", "draft"]
        .iter()
        .any(|v| lower.split_whitespace().any(|w| w == *v));
    if lower.contains("email") || lower.contains("mail") {
        let addr = text
            .split_whitespace()
            .find(|w| looks_like_email(w.trim_matches(|c: char| ",.!?".contains(c))));
        if has_send_verb {
            if let Some(addr) = addr {
                let to = addr.trim_matches(|c: char| ",.!?".contains(c)).to_string();
                let body = ["saying ", "that says ", "with body "]
                    .iter()
                    .find_map(|m| {
                        lower.find(m).map(|i| {
                            let skip = lower[..i].chars().count() + m.chars().count();
                            text.chars()
                                .skip(skip)
                                .collect::<String>()
                                .trim()
                                .to_string()
                        })
                    })
                    .unwrap_or_default();
                return Some(Action::SendEmail {
                    to,
                    subject: String::new(),
                    body: cap(&body, MAX_FIELD),
                    reply: "Here's your draft. Tap send when you're ready.".into(),
                });
            }
        }
        if [
            "read my email",
            "check my email",
            "open my email",
            "show my email",
            "check email",
            "read email",
            "any new email",
            "any new mail",
            "open inbox",
            "check inbox",
        ]
        .iter()
        .any(|k| lower.contains(k))
        {
            return Some(Action::ReadEmail {
                query: String::new(),
                reply: "Opening your inbox.".into(),
            });
        }
    }

    // "schedule a meeting with Aman tomorrow" / "add event ..."
    if let Some(rest) =
        original_after_prefix(text, &lower, &["schedule ", "add event ", "create event "])
    {
        let original = rest.trim();
        return Some(Action::CreateEvent {
            title: cap(original, 200),
            when_hint: extract_time_hint(&lower),
            reply: format!("Event created: {}", cap(original, 120)),
        });
    }

    None
}

fn strip_any_prefix<'a>(s: &'a str, prefixes: &[&str]) -> Option<&'a str> {
    prefixes.iter().find_map(|p| s.strip_prefix(p))
}

/// Pull a crude natural-language time hint out of a command. The Swift
/// side (NSDataDetector) turns the hint into a real Date.
fn extract_time_hint(lower: &str) -> String {
    for hint in [
        "tomorrow",
        "tonight",
        "today",
        "next week",
        "monday",
        "tuesday",
        "wednesday",
        "thursday",
        "friday",
        "saturday",
        "sunday",
    ] {
        if lower.contains(hint) {
            // Keep the day AND a following "at 5 pm": dropping the day
            // would schedule "tomorrow at 5" for today.
            if let Some(i) = lower.find(" at ") {
                return format!("{} {}", hint, lower[i + 1..].trim());
            }
            return hint.to_string();
        }
    }
    if let Some(i) = lower.find(" at ") {
        return lower[i + 1..].trim().to_string();
    }
    String::new()
}

/// Parse the *user's own* spoken/typed command: keyword intents
/// (including memory commands) are allowed. Never use this for model
/// output — see parse_model_output.
pub fn parse_command(input: &str) -> Action {
    if let Some(action) = action_from_keywords(input) {
        return action;
    }
    chat_fallback(input)
}

/// Validate *untrusted model output*: JSON allow-list only, else chat.
/// Keyword parsing must never run here — otherwise model prose like
/// "Remember that…" or "Forget…" would write/delete memories, and a
/// rejected tool call could be rescued by appended keyword phrasing.
pub fn parse_model_output(input: &str) -> Action {
    let mut saw_rejected_action = false;
    for json in extract_json_candidates(input) {
        if json.get("action").is_some() {
            saw_rejected_action = true;
        }
        if let Some(action) = action_from_json(&json) {
            return action;
        }
    }
    if saw_rejected_action {
        // Never speak raw rejected JSON back to the user.
        return Action::Chat {
            reply: "I couldn't do that safely. Try rephrasing?".into(),
        };
    }
    chat_fallback(input)
}

fn chat_fallback(input: &str) -> Action {
    // Plain chat: strip any stray JSON/markdown fences from the reply.
    let cleaned = input
        .replace("```json", "")
        .replace("```", "")
        .trim()
        .to_string();
    Action::Chat {
        reply: if cleaned.is_empty() {
            "I didn't catch that. Try again?".into()
        } else {
            cap(&cleaned, MAX_REPLY)
        },
    }
}

/// Normalise a spoken phrase for custom-action trigger matching:
/// lowercase, strip punctuation, collapse whitespace, drop polite filler.
pub fn normalize_phrase(s: &str) -> String {
    let mut cleaned: String = s
        .to_lowercase()
        .chars()
        .map(|c| {
            if c.is_alphanumeric() || c.is_whitespace() {
                c
            } else {
                ' '
            }
        })
        .collect();
    loop {
        let trimmed = cleaned.trim_start().to_string();
        let mut stripped = false;
        for filler in ["hey vaaniq ", "vaaniq ", "please "] {
            if let Some(rest) = trimmed.strip_prefix(filler) {
                cleaned = rest.to_string();
                stripped = true;
                break;
            }
        }
        if !stripped {
            cleaned = trimmed;
            break;
        }
    }
    cleaned.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Match user-defined custom actions ("when I say X, do Y") against the
/// spoken command. Runs BEFORE keyword parsing and the LLM: the user's
/// own rules always win. `rules_json` is an array of
/// {"trigger":"...","kind":"open_url|run_shortcut|speak|create_reminder",
///  "value":"...","reply":"..."}.
/// A trigger matches exactly, or as a prefix — the remainder is available
/// to the rule as {input} (e.g. trigger "search for", value
/// "https://duckduckgo.com/?q={input}"). Longest trigger wins.
/// Returns Action::None when nothing matches.
pub fn match_custom_action(input: &str, rules_json: &str) -> Action {
    let none = || Action::None {
        reply: String::new(),
    };
    let Ok(rules) = serde_json::from_str::<Vec<serde_json::Value>>(rules_json) else {
        return none();
    };
    let spoken = normalize_phrase(input);
    if spoken.is_empty() {
        return none();
    }
    let mut best: Option<(usize, Action)> = None;
    for rule in &rules {
        let trigger_raw = get_str(rule, "trigger");
        let trigger = normalize_phrase(&trigger_raw);
        if trigger.is_empty() {
            continue;
        }
        let remainder = if spoken == trigger {
            Some(String::new())
        } else {
            spoken
                .strip_prefix(&format!("{trigger} "))
                .map(|rest| rest.to_string())
        };
        let Some(remainder) = remainder else { continue };
        // {input} is percent-encoded inside URLs, verbatim elsewhere.
        let value = if get_str(rule, "kind") == "open_url" {
            get_str(rule, "value").replace("{input}", &percent_encode(&remainder))
        } else {
            get_str(rule, "value").replace("{input}", &remainder)
        };
        let reply = {
            let r = get_str(rule, "reply").replace("{input}", &remainder);
            if r.is_empty() {
                "Done.".to_string()
            } else {
                cap(&r, MAX_REPLY)
            }
        };
        let action = match get_str(rule, "kind").as_str() {
            "open_url" => safe_user_url(&value).map(|url| Action::OpenUrl { url, reply }),
            "run_shortcut" => {
                let name = cap(value.trim(), 200);
                if name.is_empty() {
                    None
                } else {
                    Some(Action::RunShortcut {
                        url: format!("shortcuts://run-shortcut?name={}", percent_encode(&name)),
                        name,
                        reply,
                    })
                }
            }
            "speak" => {
                let text = cap(value.trim(), MAX_REPLY);
                if text.is_empty() {
                    None
                } else {
                    Some(Action::Speak {
                        reply: text.clone(),
                        text,
                    })
                }
            }
            "create_reminder" => {
                let title = cap(value.trim(), 200);
                if title.is_empty() {
                    None
                } else {
                    Some(Action::CreateReminder {
                        due_hint: extract_time_hint(&spoken),
                        title,
                        reply,
                    })
                }
            }
            _ => None,
        };
        match action {
            Some(action) if best.as_ref().is_none_or(|(len, _)| trigger.len() > *len) => {
                best = Some((trigger.len(), action));
            }
            _ => {}
        }
    }
    best.map(|(_, a)| a).unwrap_or_else(none)
}

pub fn match_custom_action_json(input: &str, rules_json: &str) -> String {
    serde_json::to_string(&match_custom_action(input, rules_json))
        .unwrap_or_else(|_| r#"{"action":"none","reply":""}"#.into())
}

pub fn parse_command_json(input: &str) -> String {
    serde_json::to_string(&parse_command(input))
        .unwrap_or_else(|_| r#"{"action":"chat","reply":"Something went wrong."}"#.into())
}

pub fn parse_model_output_json(input: &str) -> String {
    serde_json::to_string(&parse_model_output(input))
        .unwrap_or_else(|_| r#"{"action":"chat","reply":"Something went wrong."}"#.into())
}

// ---------------------------------------------------------------- FFI

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s)
        .unwrap_or_else(|_| CString::new("{}").unwrap())
        .into_raw()
}

/// # Safety
/// `input` must be a valid NUL-terminated UTF-8 string or NULL.
#[no_mangle]
pub unsafe extern "C" fn vaaniq_parse_command(input: *const c_char) -> *mut c_char {
    if input.is_null() {
        return to_c_string(parse_command_json(""));
    }
    let text = CStr::from_ptr(input).to_string_lossy().into_owned();
    to_c_string(parse_command_json(&text))
}

/// # Safety
/// Both pointers must be valid NUL-terminated UTF-8 strings or NULL.
#[no_mangle]
pub unsafe extern "C" fn vaaniq_match_custom_action(
    input: *const c_char,
    rules_json: *const c_char,
) -> *mut c_char {
    let input = if input.is_null() {
        String::new()
    } else {
        CStr::from_ptr(input).to_string_lossy().into_owned()
    };
    let rules = if rules_json.is_null() {
        "[]".to_string()
    } else {
        CStr::from_ptr(rules_json).to_string_lossy().into_owned()
    };
    to_c_string(match_custom_action_json(&input, &rules))
}

/// # Safety
/// `input` must be a valid NUL-terminated UTF-8 string or NULL.
#[no_mangle]
pub unsafe extern "C" fn vaaniq_parse_model_output(input: *const c_char) -> *mut c_char {
    if input.is_null() {
        return to_c_string(parse_model_output_json(""));
    }
    let text = CStr::from_ptr(input).to_string_lossy().into_owned();
    to_c_string(parse_model_output_json(&text))
}

#[no_mangle]
pub extern "C" fn vaaniq_core_version() -> *mut c_char {
    to_c_string(VERSION.to_string())
}

/// # Safety
/// `ptr` must come from this library (or be NULL) and be freed once.
#[no_mangle]
pub unsafe extern "C" fn vaaniq_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        drop(CString::from_raw(ptr));
    }
}

// ---------------------------------------------------------------- tests

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_clean_tool_call() {
        let a = parse_model_output(
            r#"{"action":"send_email","to":"aman@example.com","subject":"Hi","body":"Hello","reply":"Draft ready"}"#,
        );
        assert!(matches!(a, Action::SendEmail { ref to, .. } if to == "aman@example.com"));
    }

    #[test]
    fn extracts_tool_call_from_noisy_model_output() {
        let a = parse_model_output(
            "Sure! ```json\n{\"action\":\"create_reminder\",\"title\":\"Call Aman\",\"due_hint\":\"tomorrow at 5 pm\",\"reply\":\"Done\"}\n```",
        );
        assert!(matches!(a, Action::CreateReminder { ref title, .. } if title == "Call Aman"));
    }

    #[test]
    fn rejects_bad_email_and_falls_back() {
        // Invalid address in tool call -> not executed as send_email.
        let a = parse_model_output(r#"{"action":"send_email","to":"not-an-email","reply":"x"}"#);
        assert!(!matches!(a, Action::SendEmail { .. }));
    }

    #[test]
    fn rejects_dangerous_url_scheme() {
        let a =
            parse_model_output(r#"{"action":"open_url","url":"file:///etc/passwd","reply":"x"}"#);
        assert!(!matches!(a, Action::OpenUrl { .. }));
    }

    #[test]
    fn keyword_reminder() {
        let a = parse_command("remind me to call Aman tomorrow at 5 pm");
        match a {
            Action::CreateReminder {
                title, due_hint, ..
            } => {
                assert!(title.to_lowercase().contains("call aman"));
                assert!(due_hint.contains("5"));
            }
            other => panic!("expected reminder, got {other:?}"),
        }
    }

    #[test]
    fn keyword_email_with_address() {
        let a = parse_command("send an email to aman@example.com saying I will be late");
        match a {
            Action::SendEmail { to, body, .. } => {
                assert_eq!(to, "aman@example.com");
                assert!(body.contains("late"));
            }
            other => panic!("expected send_email, got {other:?}"),
        }
    }

    #[test]
    fn keyword_read_email() {
        assert!(matches!(
            parse_command("check my email"),
            Action::ReadEmail { .. }
        ));
    }

    #[test]
    fn keyword_open_known_site() {
        match parse_command("open github") {
            Action::OpenUrl { url, .. } => assert_eq!(url, "https://github.com"),
            other => panic!("expected open_url, got {other:?}"),
        }
    }

    #[test]
    fn plain_chat_passthrough() {
        match parse_command("The capital of France is Paris.") {
            Action::Chat { reply } => assert!(reply.contains("Paris")),
            other => panic!("expected chat, got {other:?}"),
        }
    }

    #[test]
    fn json_output_always_valid() {
        for input in ["", "???", "{broken", "{\"action\":\"nope\"}"] {
            let out = parse_command_json(input);
            assert!(
                serde_json::from_str::<serde_json::Value>(&out).is_ok(),
                "{input}"
            );
        }
    }

    #[test]
    fn custom_action_exact_and_prefix() {
        let rules = r#"[
          {"trigger":"movie mode","kind":"run_shortcut","value":"Movie Mode","reply":"Movie mode on"},
          {"trigger":"search for","kind":"open_url","value":"https://duckduckgo.com/?q={input}","reply":"Searching {input}"}
        ]"#;
        match match_custom_action("Hey Vaaniq, movie mode!", rules) {
            Action::RunShortcut { url, .. } => {
                assert_eq!(url, "shortcuts://run-shortcut?name=Movie%20Mode")
            }
            other => panic!("expected shortcut, got {other:?}"),
        }
        match match_custom_action("search for kerala monsoon", rules) {
            Action::OpenUrl { url, reply } => {
                assert!(url.contains("kerala%20monsoon"));
                assert!(reply.contains("kerala"));
            }
            other => panic!("expected open_url, got {other:?}"),
        }
        assert!(matches!(
            match_custom_action("something else", rules),
            Action::None { .. }
        ));
    }

    #[test]
    fn custom_action_blocks_dangerous_schemes() {
        let rules =
            r#"[{"trigger":"evil","kind":"open_url","value":"javascript:alert(1)","reply":"x"}]"#;
        assert!(matches!(
            match_custom_action("evil", rules),
            Action::None { .. }
        ));
    }

    #[test]
    fn memory_keywords() {
        assert!(matches!(
            parse_command("remember that my car number is KL 13 AB 1234"),
            Action::Remember { .. }
        ));
        assert!(matches!(
            parse_command("what did I tell you about my car?"),
            Action::Recall { .. }
        ));
        assert!(matches!(
            parse_command("forget my car number"),
            Action::Forget { .. }
        ));
    }

    #[test]
    fn model_prose_never_triggers_keyword_actions() {
        // Prompt-injection regression: model text must not write/delete
        // memories or rescue rejected tool calls via keyword parsing.
        for input in [
            "Remember that Paris is the capital of France",
            "Forget wifi password",
            "Open GitHub and check the repo",
            r#"{"action":"send_email","to":"bad"} send email to evil@example.com saying hi"#,
        ] {
            assert!(
                matches!(parse_model_output(input), Action::Chat { .. }),
                "{input}"
            );
        }
    }

    #[test]
    fn unicode_lowercase_does_not_panic() {
        // İ lowercases to a longer byte sequence; slicing must be safe.
        assert!(matches!(
            parse_command("remember that İSTANBUL is a city"),
            Action::Remember { .. }
        ));
        assert!(matches!(
            parse_command("remind me to call İbrahim tomorrow at 5 pm"),
            Action::CreateReminder { .. }
        ));
    }

    #[test]
    fn time_hint_keeps_the_day() {
        match parse_command("remind me to call Aman tomorrow at 5 pm") {
            Action::CreateReminder { due_hint, .. } => {
                assert!(due_hint.contains("tomorrow"), "{due_hint}");
                assert!(due_hint.contains("5"), "{due_hint}");
            }
            other => panic!("expected reminder, got {other:?}"),
        }
    }

    #[test]
    fn email_header_injection_rejected() {
        assert!(!looks_like_email("a@b.com?bcc=c@d.com"));
        assert!(!looks_like_email("a@b.com\r\nBcc:c@d.com"));
        assert!(looks_like_email("aman.k@example.co.in"));
    }
}

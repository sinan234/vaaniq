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
    // Deliberately simple shape check; the mail composer / Gmail API
    // does the authoritative validation, and the user confirms the draft.
    let mut parts = s.split('@');
    match (parts.next(), parts.next(), parts.next()) {
        (Some(local), Some(domain), None) => {
            !local.is_empty()
                && domain.contains('.')
                && !domain.starts_with('.')
                && !domain.ends_with('.')
                && !s.contains(char::is_whitespace)
        }
        _ => false,
    }
}

fn safe_url(s: &str) -> Option<String> {
    let t = s.trim();
    // Only web / mail / phone / maps schemes may be opened from model output.
    for scheme in ["https://", "http://", "mailto:", "tel:", "maps:"] {
        if t.to_lowercase().starts_with(scheme) {
            return Some(cap(t, 500));
        }
    }
    // Bare domain like "github.com/sinan234" -> upgrade to https.
    if t.contains('.') && !t.contains(char::is_whitespace) && !t.contains(':') {
        return Some(format!("https://{}", cap(t, 500)));
    }
    None
}

/// Find the first balanced {...} object in `text` and parse it as JSON.
fn extract_json(text: &str) -> Option<serde_json::Value> {
    let start = text.find('{')?;
    let bytes = text.as_bytes();
    let mut depth = 0i32;
    let mut in_str = false;
    let mut escaped = false;
    for (i, &b) in bytes.iter().enumerate().skip(start) {
        match b {
            b'"' if !escaped => in_str = !in_str,
            b'\\' if in_str => escaped = !escaped,
            b'{' if !in_str => depth += 1,
            b'}' if !in_str => {
                depth -= 1;
                if depth == 0 {
                    return serde_json::from_str(&text[start..=i]).ok();
                }
            }
            _ => escaped = false,
        }
        if b != b'\\' {
            escaped = false;
        }
    }
    None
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
    let name = v.get("action")?.as_str()?.to_lowercase();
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
                subject: get_str(v, "subject"),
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
fn action_from_keywords(raw: &str) -> Option<Action> {
    let text = raw.trim();
    let lower = text.to_lowercase();

    // "remind me to call Aman tomorrow at 5"
    if let Some(rest) = strip_any_prefix(&lower, &["remind me to ", "remind me ", "reminder "]) {
        let original = &text[text.len() - rest.len()..];
        return Some(Action::CreateReminder {
            title: cap(original, 200),
            due_hint: extract_time_hint(&lower),
            reply: format!("Reminder set: {}", cap(original, 120)),
        });
    }

    // "send an email to a@b.com saying ..." / "email a@b.com about ..."
    if lower.contains("email") || lower.contains("mail ") {
        if let Some(addr) = text.split_whitespace().find(|w| looks_like_email(w.trim_matches(|c: char| ",.!?".contains(c)))) {
            let to = addr.trim_matches(|c: char| ",.!?".contains(c)).to_string();
            let body = ["saying ", "that says ", "with body "]
                .iter()
                .find_map(|m| lower.find(m).map(|i| text[i + m.len()..].trim().to_string()))
                .unwrap_or_default();
            return Some(Action::SendEmail {
                to,
                subject: String::new(),
                body: cap(&body, MAX_FIELD),
                reply: "Here's your draft. Tap send when you're ready.".into(),
            });
        }
        if ["read", "check", "open", "show", "any new"]
            .iter()
            .any(|k| lower.contains(k))
        {
            return Some(Action::ReadEmail {
                query: String::new(),
                reply: "Opening your inbox.".into(),
            });
        }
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

    // "schedule a meeting with Aman tomorrow" / "add event ..."
    if let Some(rest) = strip_any_prefix(&lower, &["schedule ", "add event ", "create event "]) {
        let original = &text[text.len() - rest.len()..];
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
        "tomorrow", "tonight", "today", "next week", "monday", "tuesday",
        "wednesday", "thursday", "friday", "saturday", "sunday",
    ] {
        if lower.contains(hint) {
            // Include a following "at 5 pm" if present.
            if let Some(i) = lower.find(" at ") {
                return lower[i + 1..].trim().to_string();
            }
            return hint.to_string();
        }
    }
    if let Some(i) = lower.find(" at ") {
        return lower[i + 1..].trim().to_string();
    }
    String::new()
}

/// Main entry point. `input` is either raw LLM output or the user's
/// spoken command; both are handled. Always returns a valid Action.
pub fn parse_command(input: &str) -> Action {
    if let Some(json) = extract_json(input) {
        if let Some(action) = action_from_json(&json) {
            return action;
        }
    }
    if let Some(action) = action_from_keywords(input) {
        return action;
    }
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

pub fn parse_command_json(input: &str) -> String {
    serde_json::to_string(&parse_command(input))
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
        let a = parse_command(
            r#"{"action":"send_email","to":"aman@example.com","subject":"Hi","body":"Hello","reply":"Draft ready"}"#,
        );
        assert!(matches!(a, Action::SendEmail { ref to, .. } if to == "aman@example.com"));
    }

    #[test]
    fn extracts_tool_call_from_noisy_model_output() {
        let a = parse_command(
            "Sure! ```json\n{\"action\":\"create_reminder\",\"title\":\"Call Aman\",\"due_hint\":\"tomorrow at 5 pm\",\"reply\":\"Done\"}\n```",
        );
        assert!(matches!(a, Action::CreateReminder { ref title, .. } if title == "Call Aman"));
    }

    #[test]
    fn rejects_bad_email_and_falls_back() {
        // Invalid address in tool call -> not executed as send_email.
        let a = parse_command(r#"{"action":"send_email","to":"not-an-email","reply":"x"}"#);
        assert!(!matches!(a, Action::SendEmail { .. }));
    }

    #[test]
    fn rejects_dangerous_url_scheme() {
        let a = parse_command(r#"{"action":"open_url","url":"file:///etc/passwd","reply":"x"}"#);
        assert!(!matches!(a, Action::OpenUrl { .. }));
    }

    #[test]
    fn keyword_reminder() {
        let a = parse_command("remind me to call Aman tomorrow at 5 pm");
        match a {
            Action::CreateReminder { title, due_hint, .. } => {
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
            assert!(serde_json::from_str::<serde_json::Value>(&out).is_ok(), "{input}");
        }
    }
}

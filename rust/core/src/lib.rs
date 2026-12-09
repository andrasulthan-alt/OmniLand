//! OmniLand core: everything the island decides, independent of Android.
//!
//! The Android app (Java) only reads system data and draws views. It hands the
//! data to [`call`] as JSON and acts on the JSON answer. Each module owns the
//! operations that start with its prefix, e.g. `notify.classify` → [`notify`].

pub mod color;
pub mod device;
pub mod events;
pub mod format;
pub mod gesture;
pub mod layout;
pub mod live;
pub mod media;
pub mod notify;
pub mod queue;
pub mod settings;
pub mod update;

use serde_json::{json, Value};

pub const VERSION: &str = env!("CARGO_PKG_VERSION");

/// Runs one operation. `args` is a JSON object (an empty string counts as `{}`).
/// Always returns JSON: the result, or `{"error": "..."}`.
pub fn call(op: &str, args: &str) -> String {
    let args: Value = if args.trim().is_empty() {
        json!({})
    } else {
        match serde_json::from_str(args) {
            Ok(v) => v,
            Err(e) => return error_json(&format!("bad args: {e}")),
        }
    };
    let (module, name) = op.split_once('.').unwrap_or((op, ""));
    let result = match module {
        "color" => color::handle(name, &args),
        "device" => device::handle(name, &args),
        "events" => events::handle(name, &args),
        "format" => format::handle(name, &args),
        "gesture" => gesture::handle(name, &args),
        "layout" => layout::handle(name, &args),
        "live" => live::handle(name, &args),
        "media" => media::handle(name, &args),
        "notify" => notify::handle(name, &args),
        "queue" => queue::handle(name, &args),
        "settings" => settings::handle(name, &args),
        "update" => update::handle(name, &args),
        "core" if name == "version" => Some(json!(VERSION)),
        _ => None,
    };
    match result {
        Some(v) => v.to_string(),
        None => error_json(&format!("unknown op: {op}")),
    }
}

pub fn error_json(msg: &str) -> String {
    json!({ "error": msg }).to_string()
}

/// Small helpers for reading arguments without panicking.
pub mod args {
    use serde_json::Value;

    pub fn str<'a>(v: &'a Value, k: &str) -> &'a str {
        v.get(k).and_then(Value::as_str).unwrap_or("")
    }
    pub fn opt_str<'a>(v: &'a Value, k: &str) -> Option<&'a str> {
        v.get(k).and_then(Value::as_str).filter(|s| !s.is_empty())
    }
    pub fn i64(v: &Value, k: &str, d: i64) -> i64 {
        v.get(k).and_then(Value::as_i64).unwrap_or(d)
    }
    pub fn f64(v: &Value, k: &str, d: f64) -> f64 {
        v.get(k).and_then(Value::as_f64).unwrap_or(d)
    }
    pub fn bool(v: &Value, k: &str) -> bool {
        v.get(k).and_then(Value::as_bool).unwrap_or(false)
    }
    pub fn strs(v: &Value, k: &str) -> Vec<String> {
        v.get(k)
            .and_then(Value::as_array)
            .map(|a| {
                a.iter()
                    .filter_map(|x| x.as_str().map(str::to_owned))
                    .collect()
            })
            .unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unknown_op_is_an_error_not_a_panic() {
        assert!(call("nope.nothing", "{}").contains("error"));
        assert!(call("notify.classify", "not json").contains("bad args"));
    }

    #[test]
    fn version_answers() {
        assert_eq!(call("core.version", ""), format!("\"{VERSION}\""));
    }
}

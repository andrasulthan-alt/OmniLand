//! Clock and duration text shared by the whole app.
//!
//! Other modules and any Java caller may use these; the op names and fields
//! below are stable. Every answer is a JSON object.
//!
//! Operations (`args` → answer):
//! - `format.clock` `{ms, pad_minutes?, hours?}` → `{text}`: a duration as a clock,
//!   `M:SS` below one hour and `H:MM:SS` from one hour (`1:05`, `1:02:03`).
//!   `pad_minutes: true` gives `MM:SS` like Android's Chronometer (`01:05`);
//!   `hours: true` always shows hours (`0:01:05`). Partial seconds are dropped.
//!   Negative values (an overrun countdown) start with `−` (U+2212), as the
//!   Chronometer draws them.
//! - `format.parse_clock` `{text}` → `{ok, ms, negative}`: reads `M:SS`, `MM:SS`
//!   or `H:MM:SS` (an optional leading `-` or `−`), surrounding spaces ignored.
//!   Not a clock → `{ok:false, ms:0, negative:false}`.
//! - `format.clock_only` `{text}` → `{text}` or `{text:null}`: the trimmed text
//!   when it is nothing but a clock of at most 9 characters (`04:59`, `-1:02:03`),
//!   the test used to find a timer's time inside an app's own notification view.
//! - `format.percent` `{value, max}` → `{text}`: `"42%"`, rounded half up; `max`
//!   of 0 or less → `{text:""}`.

use crate::args;
use serde_json::{json, Value};

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "clock" => json!({ "text": clock(
            args::i64(a, "ms", 0),
            args::bool(a, "pad_minutes"),
            args::bool(a, "hours"),
        ) }),
        "parse_clock" => match parse_clock(args::str(a, "text")) {
            Some((ms, negative)) => json!({ "ok": true, "ms": ms, "negative": negative }),
            None => json!({ "ok": false, "ms": 0, "negative": false }),
        },
        "clock_only" => json!({ "text": clock_only(args::str(a, "text")) }),
        "percent" => json!({ "text": percent(args::i64(a, "value", 0), args::i64(a, "max", 0)) }),
        _ => return None,
    })
}

/// A duration as `M:SS` / `H:MM:SS` (see the module docs for the options).
pub fn clock(ms: i64, pad_minutes: bool, always_hours: bool) -> String {
    let negative = ms < 0;
    let secs = ms.unsigned_abs() / 1000;
    let (h, m, s) = (secs / 3600, (secs / 60) % 60, secs % 60);
    let sign = if negative { "\u{2212}" } else { "" };
    if h > 0 || always_hours {
        format!("{sign}{h}:{m:02}:{s:02}")
    } else if pad_minutes {
        format!("{sign}{m:02}:{s:02}")
    } else {
        format!("{sign}{m}:{s:02}")
    }
}

/// `(milliseconds, negative)` of a clock text, or `None` when it isn't one.
pub fn parse_clock(text: &str) -> Option<(i64, bool)> {
    let t = text.trim();
    let (negative, rest) = match t.strip_prefix('-').or_else(|| t.strip_prefix('\u{2212}')) {
        Some(r) => (true, r),
        None => (false, t),
    };
    let parts: Vec<&str> = rest.split(':').collect();
    let digits = |p: &str, min: usize, max: usize| {
        p.len() >= min && p.len() <= max && p.bytes().all(|b| b.is_ascii_digit())
    };
    let n = |p: &str| p.parse::<i64>().unwrap_or(0);
    let secs = match parts.as_slice() {
        [m, s] if digits(m, 1, 2) && digits(s, 2, 2) => n(m) * 60 + n(s),
        [h, m, s] if digits(h, 1, 2) && digits(m, 1, 2) && digits(s, 2, 2) => {
            n(h) * 3600 + n(m) * 60 + n(s)
        }
        _ => return None,
    };
    Some((secs * 1000, negative))
}

/// The trimmed text when it is only a clock of at most 9 characters.
pub fn clock_only(text: &str) -> Option<String> {
    let t = text.trim();
    if t.is_empty() || t.chars().count() > 9 || parse_clock(t).is_none() {
        return None;
    }
    Some(t.to_owned())
}

/// `"42%"`, rounded half up like Java's `Math.round(100f * value / max)`.
pub fn percent(value: i64, max: i64) -> String {
    if max <= 0 {
        return String::new();
    }
    let p = (100.0_f32 * value as f32 / max as f32 + 0.5).floor() as i64;
    format!("{p}%")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clock_short_and_long() {
        assert_eq!(clock(0, false, false), "0:00");
        assert_eq!(clock(65_000, false, false), "1:05");
        assert_eq!(clock(65_999, false, false), "1:05");
        assert_eq!(clock(65_000, true, false), "01:05");
        assert_eq!(clock(3_723_000, false, false), "1:02:03");
        assert_eq!(clock(3_723_000, true, false), "1:02:03");
        assert_eq!(clock(65_000, false, true), "0:01:05");
        assert_eq!(clock(36_000_000 * 3, false, false), "30:00:00");
    }

    #[test]
    fn clock_negative_uses_minus_sign() {
        assert_eq!(clock(-5_000, true, false), "\u{2212}00:05");
        assert_eq!(clock(-500, false, false), "\u{2212}0:00");
    }

    #[test]
    fn parse_clock_forms() {
        assert_eq!(parse_clock("12:34"), Some((754_000, false)));
        assert_eq!(parse_clock("04:59"), Some((299_000, false)));
        assert_eq!(parse_clock("4:59"), Some((299_000, false)));
        assert_eq!(parse_clock(" 1:02:03 "), Some((3_723_000, false)));
        assert_eq!(parse_clock("-0:05"), Some((5_000, true)));
        assert_eq!(parse_clock("\u{2212}00:05"), Some((5_000, true)));
    }

    #[test]
    fn parse_clock_rejects_non_clocks() {
        for t in [
            "",
            "12",
            "1:2",
            "123:45",
            "1:2:3",
            "12:345",
            "ab:cd",
            "1:02:03:04",
            "12:34 left",
            "--1:00",
            ":30",
        ] {
            assert_eq!(parse_clock(t), None, "{t}");
        }
    }

    #[test]
    fn clock_only_is_the_view_text_test() {
        assert_eq!(clock_only(" 04:59 ").as_deref(), Some("04:59"));
        assert_eq!(clock_only("1:02:03").as_deref(), Some("1:02:03"));
        assert_eq!(clock_only("-10:02:03").as_deref(), Some("-10:02:03"));
        assert_eq!(
            clock_only("\u{2212}10:02:03").as_deref(),
            Some("\u{2212}10:02:03")
        );
        assert_eq!(clock_only("Timer"), None);
        assert_eq!(clock_only("5 min"), None);
        assert_eq!(clock_only("10:30 AM"), None);
        assert_eq!(clock_only(""), None);
    }

    #[test]
    fn percent_rounds_like_java() {
        assert_eq!(percent(0, 100), "0%");
        assert_eq!(percent(1, 3), "33%");
        assert_eq!(percent(2, 3), "67%");
        assert_eq!(percent(1, 200), "1%"); // 0.5 rounds up
        assert_eq!(percent(5, 0), "");
        assert_eq!(percent(150, 100), "150%");
    }

    #[test]
    fn handle_ops() {
        let v = handle("clock", &json!({"ms": 65000, "pad_minutes": true})).unwrap();
        assert_eq!(v["text"], "01:05");
        let v = handle("parse_clock", &json!({"text": "1:00"})).unwrap();
        assert_eq!(v, json!({"ok": true, "ms": 60000, "negative": false}));
        let v = handle("parse_clock", &json!({"text": 5})).unwrap();
        assert_eq!(v["ok"], false);
        assert_eq!(
            handle("clock_only", &json!({})).unwrap()["text"],
            Value::Null
        );
        assert_eq!(
            handle("percent", &json!({"value": 50, "max": 100})).unwrap()["text"],
            "50%"
        );
        assert!(handle("nope", &json!({})).is_none());
    }
}

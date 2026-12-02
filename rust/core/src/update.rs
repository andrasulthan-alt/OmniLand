//! Update check: reads GitHub's "latest release" answer and decides whether
//! the user hears about it. Java only fetches the JSON and shows the result.

use crate::args;
use serde_json::{json, Value};
use std::cmp::Ordering;

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "url" => {
            let repo = args::str(a, "repo");
            json!({
                "api": format!("https://api.github.com/repos/{repo}/releases/latest"),
                "page": format!("https://github.com/{repo}/releases/latest"),
            })
        }
        "check" => check(a),
        "compare" => {
            let c = compare(args::str(a, "a"), args::str(a, "b"));
            json!({ "order": c.map_or(0, |o| o as i64), "known": c.is_some() })
        }
        _ => return None,
    })
}

/// Numbers in a version tag: "v0.8.4" → [0, 8, 4], "14" → [14]. None when it
/// has no number at all.
pub fn numbers(tag: &str) -> Option<Vec<u64>> {
    let t = tag.trim();
    let t = t.strip_prefix(['v', 'V']).unwrap_or(t);
    // Stop at a suffix such as "-beta" or "+build".
    let core = t.split(['-', '+', ' ']).next().unwrap_or("");
    let parts: Vec<u64> = core
        .split('.')
        .map(|p| p.parse::<u64>())
        .collect::<Result<_, _>>()
        .ok()?;
    if parts.is_empty() {
        None
    } else {
        Some(parts)
    }
}

/// Compares two version tags number by number (missing parts count as 0).
pub fn compare(a: &str, b: &str) -> Option<Ordering> {
    let (a, b) = (numbers(a)?, numbers(b)?);
    let n = a.len().max(b.len());
    for i in 0..n {
        let (x, y) = (
            a.get(i).copied().unwrap_or(0),
            b.get(i).copied().unwrap_or(0),
        );
        match x.cmp(&y) {
            Ordering::Equal => continue,
            o => return Some(o),
        }
    }
    Some(Ordering::Equal)
}

/// Is the release newer than this app? Plain number tags ("14") are
/// versionCodes and compare with `version_code`; dotted tags ("v0.8.5")
/// compare with `version_name`.
fn is_newer(tag: &str, version_code: i64, version_name: &str) -> bool {
    let Some(parts) = numbers(tag) else {
        return false;
    };
    if parts.len() == 1 {
        return parts[0] > version_code.max(0) as u64;
    }
    compare(tag, version_name) == Some(Ordering::Greater)
}

/// Args: `release` (GitHub's JSON object), `version_code`, `version_name`,
/// `repo`, `last_notified` (tag of the last system notification).
/// Answer: `newer`, `tag`, `name`, `url`, and `notify` (post the system
/// notification: newer and not already announced, so opening the app again
/// doesn't post it again and again).
fn check(a: &Value) -> Value {
    let empty = json!({});
    let r = a.get("release").filter(|r| r.is_object()).unwrap_or(&empty);
    let tag = args::str(r, "tag_name").trim().to_string();
    let draft = args::bool(r, "draft") || args::bool(r, "prerelease");
    let newer = !draft
        && is_newer(
            &tag,
            args::i64(a, "version_code", 0),
            args::str(a, "version_name"),
        );
    // A missing or null name showed as "null is out".
    let name = args::opt_str(r, "name")
        .map(str::trim)
        .filter(|n| !n.is_empty() && *n != "null")
        .map(str::to_string)
        .unwrap_or_else(|| "a new version".to_string());
    let url = args::opt_str(r, "html_url")
        .filter(|u| u.starts_with("https://"))
        .map(str::to_string)
        .unwrap_or_else(|| {
            format!(
                "https://github.com/{}/releases/latest",
                args::str(a, "repo")
            )
        });
    let notify = newer && args::opt_str(a, "last_notified") != Some(tag.as_str());
    json!({ "newer": newer, "notify": notify, "tag": tag, "name": name, "url": url })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn check(a: Value) -> Value {
        handle("check", &a).unwrap()
    }

    #[test]
    fn tag_numbers() {
        assert_eq!(numbers("14"), Some(vec![14]));
        assert_eq!(numbers(" v0.8.4 "), Some(vec![0, 8, 4]));
        assert_eq!(numbers("V1.2-beta"), Some(vec![1, 2]));
        assert_eq!(numbers("release"), None);
        assert_eq!(numbers(""), None);
        assert_eq!(numbers("1..2"), None);
    }

    #[test]
    fn version_order() {
        assert_eq!(compare("0.8.10", "0.8.9"), Some(Ordering::Greater));
        assert_eq!(compare("1.0", "1.0.0"), Some(Ordering::Equal));
        assert_eq!(compare("v0.9", "0.10"), Some(Ordering::Less));
        assert_eq!(compare("x", "1"), None);
        let r = handle("compare", &json!({"a": "2", "b": "1"})).unwrap();
        assert_eq!(r, json!({"order": 1, "known": true}));
        let r = handle("compare", &json!({"a": "?", "b": "1"})).unwrap();
        assert_eq!(r["known"], false);
    }

    #[test]
    fn number_tags_compare_with_version_code() {
        let r = check(json!({
            "release": {"tag_name": "15", "name": "0.8.5", "html_url": "https://github.com/o/r/releases/tag/15"},
            "version_code": 14, "version_name": "0.8.4", "repo": "o/r"
        }));
        assert_eq!(r["newer"], true);
        assert_eq!(r["notify"], true);
        assert_eq!(r["name"], "0.8.5");
        assert_eq!(r["url"], "https://github.com/o/r/releases/tag/15");
        let r = check(json!({"release": {"tag_name": "14"}, "version_code": 14}));
        assert_eq!(r["newer"], false);
        assert_eq!(r["notify"], false);
        let r = check(json!({"release": {"tag_name": "9"}, "version_code": 14}));
        assert_eq!(r["newer"], false);
    }

    #[test]
    fn dotted_tags_compare_with_version_name() {
        let r = check(
            json!({"release": {"tag_name": "v0.8.5"}, "version_code": 14, "version_name": "0.8.4"}),
        );
        assert_eq!(r["newer"], true);
        let r = check(
            json!({"release": {"tag_name": "v0.8.4"}, "version_code": 14, "version_name": "0.8.4"}),
        );
        assert_eq!(r["newer"], false);
        let r = check(json!({"release": {"tag_name": "nightly"}, "version_code": 14}));
        assert_eq!(r["newer"], false);
    }

    #[test]
    fn fallbacks_and_repeat_notifications() {
        let r = check(
            json!({"release": {"tag_name": "20", "name": null, "html_url": "javascript:x"}, "version_code": 1, "repo": "o/r"}),
        );
        assert_eq!(r["name"], "a new version");
        assert_eq!(r["url"], "https://github.com/o/r/releases/latest");
        let r = check(json!({"release": {"tag_name": "20", "name": "  "}, "version_code": 1}));
        assert_eq!(r["name"], "a new version");
        // Already announced: still newer (the in-app dialog), no new notification.
        let r =
            check(json!({"release": {"tag_name": "20"}, "version_code": 1, "last_notified": "20"}));
        assert_eq!(r["newer"], true);
        assert_eq!(r["notify"], false);
        // Drafts and pre-releases never count.
        let r =
            check(json!({"release": {"tag_name": "20", "prerelease": true}, "version_code": 1}));
        assert_eq!(r["newer"], false);
        // Garbage in: no update, no panic.
        assert_eq!(check(json!({"release": "x"}))["newer"], false);
        assert_eq!(check(json!({}))["newer"], false);
    }

    #[test]
    fn urls() {
        let r = handle("url", &json!({"repo": "o/r"})).unwrap();
        assert_eq!(r["api"], "https://api.github.com/repos/o/r/releases/latest");
        assert_eq!(r["page"], "https://github.com/o/r/releases/latest");
        assert!(handle("nope", &json!({})).is_none());
    }
}

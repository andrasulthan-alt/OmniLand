//! The notification plugin's choices: which broadcasts it shows, its list, and
//! what is visible on the lock screen.

use crate::args;
use serde_json::{json, Value};

/// Token in the app list that lets every app through.
pub const ALL_APPS: &str = "all";

/// True when `package` is in the user's comma-separated app list (or the list
/// holds "all").
pub fn app_enabled(apps: &str, package: &str) -> bool {
    apps.split(',')
        .map(str::trim)
        .any(|a| a == ALL_APPS || (!a.is_empty() && a == package))
}

/// `notify.accept`: what the plugin does with a ".NOTIFICATION_POSTED" broadcast.
/// "remove" (an older copy must go), "drop" (ignore it), "refresh" (new text for a
/// notification it already shows, no pop-up) or "show".
pub fn accept(a: &Value) -> &'static str {
    // Became ongoing, silent, a media player, ...: drop an older copy if we show one.
    if !a.get("island").and_then(Value::as_bool).unwrap_or(true) {
        return "remove";
    }
    if !app_enabled(args::str(a, "apps"), args::str(a, "package")) {
        return "drop";
    }
    // System and "app is running" notifications don't belong in the island.
    if matches!(args::str(a, "category"), "sys" | "service") {
        return "drop";
    }
    if args::str(a, "title").is_empty() && args::str(a, "body").is_empty() {
        return "drop";
    }
    if args::bool(a, "silent") {
        "refresh"
    } else {
        "show"
    }
}

/// `notify.shown`: the title and text to draw. While the phone is locked and the
/// content is redacted, the public version (or the app name and "Contents
/// hidden") replaces it, and the contact photo is not shown either.
pub fn shown(a: &Value) -> Value {
    let hidden = args::bool(a, "redact") && args::bool(a, "locked");
    if !hidden {
        return json!({ "hidden": false, "title": args::str(a, "title"), "body": args::str(a, "body") });
    }
    let title = args::opt_str(a, "public_title")
        .or(args::opt_str(a, "app_name"))
        .unwrap_or("");
    let body = args::opt_str(a, "public_body").unwrap_or("Contents hidden");
    json!({ "hidden": true, "title": title, "body": body })
}

/// Index of the same notification in `items:[{key, id}]`: by its unique key (ids
/// alone clash between apps), by id when either key is missing. -1 when absent.
pub fn find(a: &Value) -> i64 {
    let key = args::opt_str(a, "key");
    let id = args::i64(a, "id", 0);
    a.get("items")
        .and_then(Value::as_array)
        .and_then(|items| {
            items
                .iter()
                .position(|it| match (key, args::opt_str(it, "key")) {
                    (Some(k), Some(ik)) => k == ik,
                    _ => args::i64(it, "id", 0) == id,
                })
        })
        .map_or(-1, |i| i as i64)
}

/// `notify.remove`: removing a notification from the plugin's list.
/// `current` is the shown one's index (-1 when it isn't in the list) and
/// `current_null` says nothing was shown. Answers `{index}` (to remove, -1 when
/// it isn't ours: nothing changes and the island must not re-animate), `{current}`
/// (index after the removal, -1 for none) and `{changed}` (the shown notification
/// changed, so the island updates).
pub fn remove(a: &Value) -> Value {
    let index = find(a);
    let len = a.get("items").and_then(Value::as_array).map_or(0, Vec::len) as i64;
    let current = args::i64(a, "current", -1);
    let current_null = args::bool(a, "current_null");
    if index < 0 {
        return json!({ "index": -1, "current": current, "changed": false });
    }
    let left = len - 1;
    let (next, changed) = if current == index || current < 0 {
        // The shown one went (or none was shown): show its neighbour.
        let next = if left <= 0 {
            -1
        } else {
            index.clamp(0, left - 1)
        };
        (next, !(current_null && next < 0))
    } else if current > index {
        (current - 1, false)
    } else {
        (current, false)
    };
    json!({ "index": index, "current": next, "changed": changed })
}

/// `notify.expanded_height`: the expanded island's height from the page's
/// measured height, and the size of the app icon next to it.
pub fn expanded_height(a: &Value) -> Value {
    let content = args::i64(a, "content_height", 0);
    let status = args::i64(a, "status_bar", 0);
    let pad = args::i64(a, "pad", 0);
    let max_image = args::i64(a, "max_image", 0);
    // Not measured yet: a fixed height until the page is drawn.
    let h = if content <= 0 {
        300
    } else {
        content + 150 + status
    } + pad;
    json!({ "height": h, "image": (h / 2).min(max_image) })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn app_list() {
        assert!(app_enabled("com.a,com.b", "com.b"));
        assert!(app_enabled("all", "anything"));
        assert!(app_enabled("com.a,all", "x"));
        assert!(app_enabled(" com.a , com.b ", "com.a"));
        assert!(!app_enabled("com.a,com.b", "com.c"));
        assert!(!app_enabled("", "com.c"));
        assert!(!app_enabled("", ""));
        assert!(!app_enabled("com.ab", "com.a"));
    }

    #[test]
    fn accept_rules() {
        let a = |v: Value| accept(&v);
        assert_eq!(a(json!({"island":false})), "remove");
        assert_eq!(a(json!({"package":"p","apps":"q","title":"t"})), "drop");
        assert_eq!(a(json!({"package":"p","apps":"all","title":"t"})), "show");
        assert_eq!(
            a(json!({"package":"p","apps":"p","title":"t","silent":true})),
            "refresh"
        );
        assert_eq!(
            a(json!({"package":"p","apps":"p","title":"t","category":"sys"})),
            "drop"
        );
        assert_eq!(
            a(json!({"package":"p","apps":"p","body":"b","category":"service"})),
            "drop"
        );
        assert_eq!(
            a(json!({"package":"p","apps":"p","category":"msg","body":"b"})),
            "show"
        );
        assert_eq!(a(json!({"package":"p","apps":"p"})), "drop");
        assert_eq!(a(json!({"package":"p","apps":"p","silent":true})), "drop");
    }

    #[test]
    fn lock_screen_text() {
        let s = |v: Value| shown(&v);
        let v = s(json!({"title":"Alice","body":"Secret","redact":true,"locked":false}));
        assert_eq!(v, json!({"hidden":false,"title":"Alice","body":"Secret"}));
        let v = s(json!({"title":"Alice","body":"Secret","redact":false,"locked":true}));
        assert_eq!(v["hidden"], false);
        let v = s(
            json!({"title":"Alice","body":"Secret","redact":true,"locked":true,"app_name":"WhatsApp"}),
        );
        assert_eq!(
            v,
            json!({"hidden":true,"title":"WhatsApp","body":"Contents hidden"})
        );
        let v = s(
            json!({"title":"Alice","redact":true,"locked":true,"public_title":"WA","public_body":"1 new message","app_name":"WhatsApp"}),
        );
        assert_eq!(
            v,
            json!({"hidden":true,"title":"WA","body":"1 new message"})
        );
        let v = s(json!({"redact":true,"locked":true}));
        assert_eq!(
            v,
            json!({"hidden":true,"title":"","body":"Contents hidden"})
        );
    }

    #[test]
    fn find_rules() {
        let items = json!([{"key":"a","id":1},{"key":null,"id":2},{"key":"c","id":1}]);
        let f = |k: Value, id: i64| find(&json!({"key":k,"id":id,"items":items}));
        assert_eq!(f(json!("c"), 1), 2);
        assert_eq!(f(json!("x"), 1), -1);
        assert_eq!(f(json!("x"), 2), 1); // that item has no key: by id
        assert_eq!(f(Value::Null, 1), 0);
        assert_eq!(find(&json!({})), -1);
    }

    fn items(n: usize) -> Value {
        Value::Array(
            (0..n)
                .map(|i| json!({"key": format!("k{i}"), "id": i}))
                .collect(),
        )
    }

    #[test]
    fn remove_rules() {
        let r = |key: &str, n: usize, cur: i64, none: bool| {
            remove(&json!({"key":key,"items":items(n),"current":cur,"current_null":none}))
        };
        // Not ours: nothing changes.
        assert_eq!(
            r("zz", 3, 1, false),
            json!({"index":-1,"current":1,"changed":false})
        );
        // The shown one goes: its neighbour (same index, or the last).
        assert_eq!(
            r("k1", 3, 1, false),
            json!({"index":1,"current":1,"changed":true})
        );
        assert_eq!(
            r("k2", 3, 2, false),
            json!({"index":2,"current":1,"changed":true})
        );
        assert_eq!(
            r("k0", 1, 0, false),
            json!({"index":0,"current":-1,"changed":true})
        );
        // Another one goes: the shown one stays (its index moves).
        assert_eq!(
            r("k0", 3, 2, false),
            json!({"index":0,"current":1,"changed":false})
        );
        assert_eq!(
            r("k2", 3, 0, false),
            json!({"index":2,"current":0,"changed":false})
        );
        // Nothing was shown.
        assert_eq!(
            r("k0", 2, -1, true),
            json!({"index":0,"current":0,"changed":true})
        );
        assert_eq!(
            r("k0", 1, -1, true),
            json!({"index":0,"current":-1,"changed":false})
        );
        // Shown one isn't in the list any more.
        assert_eq!(
            r("k0", 1, -1, false),
            json!({"index":0,"current":-1,"changed":true})
        );
    }

    #[test]
    fn heights() {
        let h = |c: i64| {
            expanded_height(&json!({"content_height":c,"status_bar":60,"pad":50,"max_image":130}))
        };
        assert_eq!(h(0), json!({"height":350,"image":130}));
        assert_eq!(h(100), json!({"height":360,"image":130}));
        let v = expanded_height(&json!({"content_height":0,"pad":0,"max_image":500}));
        assert_eq!(v, json!({"height":300,"image":150}));
    }
}

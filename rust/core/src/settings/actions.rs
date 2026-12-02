//! Gesture actions on the idle island: stored ids, labels and what running
//! one means. Gesture keys and defaults are `crate::gesture::DEFAULTS`.

use crate::args;
use serde_json::{json, Value};

pub const NONE: &str = "none";
pub const APP_PREFIX: &str = "app:";
pub const OPEN_APP: &str = "app";

/// Ids and labels shown in the gesture settings, in the same order.
pub const IDS: [&str; 13] = [
    NONE,
    "flashlight",
    "camera",
    "sliders",
    "apps",
    "home",
    "back",
    "recents",
    "notifications",
    "quick_settings",
    "screenshot",
    "lock",
    OPEN_APP,
];
pub const LABELS: [&str; 13] = [
    "Nothing",
    "Flashlight on/off",
    "Open camera",
    "Sliders card (brightness, volume, flashlight)",
    "Favorite apps card",
    "Go home",
    "Back",
    "Recent apps",
    "Open notifications",
    "Open quick settings",
    "Take screenshot",
    "Lock screen",
    "Open an app\u{2026}",
];

/// Names of the gesture keys in `crate::gesture::DEFAULTS`, in the same order.
pub const NAMES: [&str; 7] = [
    "Tap",
    "Double tap",
    "Long press",
    "Swipe left",
    "Swipe right",
    "Swipe up",
    "Swipe down",
];

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "gesture_table" => {
            let keys: Vec<&str> = crate::gesture::DEFAULTS.iter().map(|(k, _)| *k).collect();
            json!({ "keys": keys, "names": NAMES, "ids": IDS, "labels": LABELS })
        }
        "action_label" => {
            json!({ "label": label(args::opt_str(a, "action"), args::opt_str(a, "app_label")) })
        }
        "action_index" => json!({ "index": index(args::str(a, "action")) }),
        "action" => action(args::opt_str(a, "action"), args::i64(a, "sdk", 0)),
        _ => return None,
    })
}

/// Label for a stored action; "app:<pkg>" uses the app's label when known.
pub fn label(action: Option<&str>, app_label: Option<&str>) -> String {
    let Some(action) = action else {
        return LABELS[0].into();
    };
    if let Some(pkg) = action.strip_prefix(APP_PREFIX) {
        return format!("Open {}", app_label.unwrap_or(pkg));
    }
    IDS.iter()
        .position(|id| *id == action)
        .map_or(LABELS[0], |i| LABELS[i])
        .into()
}

/// Which row of the picker is checked for the current action.
pub fn index(action: &str) -> usize {
    if action.starts_with(APP_PREFIX) {
        return IDS.len() - 1;
    }
    IDS.iter().position(|id| *id == action).unwrap_or(0)
}

/// What running an action means. `kind`: "none", "app" (with `pkg`),
/// "unsupported" (with `message`) or the action id itself.
fn action(action: Option<&str>, sdk: i64) -> Value {
    let Some(action) = action.filter(|a| *a != NONE) else {
        return json!({ "kind": "none" });
    };
    if let Some(pkg) = action.strip_prefix(APP_PREFIX) {
        if pkg.trim().is_empty() {
            return json!({ "kind": "none" });
        }
        return json!({ "kind": "app", "pkg": pkg.trim() });
    }
    // Screenshot and lock screen are global actions from Android 9.
    match action {
        "screenshot" | "lock" if sdk < 28 => json!({
            "kind": "unsupported",
            "message": if action == "lock" { "Lock screen needs Android 9 or newer" } else { "Screenshot needs Android 9 or newer" },
        }),
        a if IDS.contains(&a) && a != OPEN_APP => json!({ "kind": a }),
        _ => json!({ "kind": "none" }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tables_line_up() {
        assert_eq!(IDS.len(), LABELS.len());
        assert_eq!(crate::gesture::DEFAULTS.len(), NAMES.len());
        for (_, d) in crate::gesture::DEFAULTS {
            assert!(IDS.contains(&d));
        }
        let t = handle("gesture_table", &json!({})).unwrap();
        assert_eq!(t["keys"][1], "gesture_double_tap");
        assert_eq!(t["labels"][12], "Open an app\u{2026}");
    }

    #[test]
    fn labels() {
        assert_eq!(label(None, None), "Nothing");
        assert_eq!(label(Some("flashlight"), None), "Flashlight on/off");
        assert_eq!(label(Some("weird"), None), "Nothing");
        assert_eq!(label(Some("app:com.x"), Some("X Music")), "Open X Music");
        assert_eq!(label(Some("app:com.x"), None), "Open com.x");
    }

    #[test]
    fn picker_index() {
        assert_eq!(index("none"), 0);
        assert_eq!(index("lock"), 11);
        assert_eq!(index("app:com.x"), 12);
        assert_eq!(index("bogus"), 0);
    }

    #[test]
    fn running_actions() {
        let r = |a: Value| handle("action", &a).unwrap();
        assert_eq!(r(json!({"action": "none"}))["kind"], "none");
        assert_eq!(r(json!({}))["kind"], "none");
        assert_eq!(
            r(json!({"action": "app:com.spotify"})),
            json!({"kind": "app", "pkg": "com.spotify"})
        );
        assert_eq!(r(json!({"action": "app:"}))["kind"], "none");
        assert_eq!(r(json!({"action": "app"}))["kind"], "none");
        assert_eq!(
            r(json!({"action": "flashlight", "sdk": 26}))["kind"],
            "flashlight"
        );
        assert_eq!(
            r(json!({"action": "screenshot", "sdk": 28}))["kind"],
            "screenshot"
        );
        let old = r(json!({"action": "lock", "sdk": 27}));
        assert_eq!(old["kind"], "unsupported");
        assert_eq!(old["message"], "Lock screen needs Android 9 or newer");
        assert_eq!(r(json!({"action": "nonsense"}))["kind"], "none");
    }
}

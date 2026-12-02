//! Settings: defaults, value checks and the decisions the settings screens
//! make (layout sliders, notification app filter, permissions). Colour checks
//! are `color.parse` / `color.format`.
//! Gesture actions and quick cards live in the submodules.

pub mod actions;
pub mod cards;

use crate::args;
use serde_json::{json, Map, Value};

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    let local = match op {
        "defaults" => Some(defaults()),
        "layout" => Some(layout(a)),
        "layout_step" => Some(layout_step(a)),
        "notify_apps" => Some(notify_apps(a)),
        "notify_apps_toggle" => Some(notify_apps_toggle(a)),
        "notify_apps_toggle_all" => Some(notify_apps_toggle_all(a)),
        "onboarding" => Some(onboarding(a)),
        "permission_tap" => Some(permission_tap(a)),
        "permission_screen" => Some(permission_screen(a)),
        "audio_result" => Some(json!({
            "audio_answered": !args::bool(a, "granted"),
            // Refused for good: Android won't ask again, so open App info.
            "open_app_info": !args::bool(a, "granted") && !args::bool(a, "can_ask_again"),
        })),
        "service_enabled" => Some(json!({
            "enabled": service_enabled(args::str(a, "enabled_services"), args::str(a, "package"), args::str(a, "class"))
        })),
        _ => None,
    };
    local
        .or_else(|| actions::handle(op, a))
        .or_else(|| cards::handle(op, a))
}

/// "notifications_apps" when it was never set. An existing value (also an
/// empty one, the user's "none") is kept as is.
pub const NOTIFY_APPS_DEFAULT: &str = "all";

/// Default of every stored setting, so both processes agree on them.
pub fn defaults() -> Value {
    let mut m = Map::new();
    for (k, v) in [
        ("update_enabled", true),
        ("invert_click", false),
        ("enable_on_lockscreen", false),
        ("wallpaper_color", false),
        ("smooth_animation", true),
        ("split_bubble", true),
        ("album_color", true),
        ("haptics_enabled", true),
        ("clip_copy_enabled", true),
        ("ms_enable_touch_expanded", false),
        ("ev_bluetooth", true),
        ("ev_ringer", true),
        ("ev_airplane", true),
        ("ev_hotspot", true),
        ("ev_headset", true),
        ("ev_battery", true),
    ] {
        m.insert(k.into(), json!(v));
    }
    for s in LAYOUT {
        if let Some(d) = s.default {
            m.insert(s.key.into(), json!(d));
        }
    }
    for (k, d) in crate::gesture::DEFAULTS {
        m.insert(k.into(), json!(d));
    }
    m.insert("favorite_apps".into(), json!(""));
    // Every app until the user picks: a fresh install shows notifications.
    m.insert("notifications_apps".into(), json!(NOTIFY_APPS_DEFAULT));
    Value::Object(m)
}

/// A layout slider: its key, range (same as the settings screen's sliders),
/// default (None for x/y: those default to the camera cutout), unit and step.
struct Slider {
    key: &'static str,
    min: f64,
    max: f64,
    default: Option<f64>,
    unit: &'static str,
    step: f64,
}

const LAYOUT: [Slider; 5] = [
    Slider {
        key: "overlay_w",
        min: 0.0,
        max: 200.0,
        default: Some(83.0),
        unit: "dp",
        step: 1.0,
    },
    Slider {
        key: "overlay_h",
        min: 0.0,
        max: 100.0,
        default: Some(40.0),
        unit: "dp",
        step: 1.0,
    },
    Slider {
        key: "overlay_gap",
        min: 0.0,
        max: 200.0,
        default: Some(50.0),
        unit: "dp",
        step: 1.0,
    },
    Slider {
        key: "overlay_x",
        min: -50.0,
        max: 50.0,
        default: None,
        unit: "%",
        step: 0.1,
    },
    Slider {
        key: "overlay_y",
        min: 0.0,
        max: 100.0,
        default: None,
        unit: "%",
        step: 0.1,
    },
];

/// Like DecimalFormat("##.##") with RoundingMode.DOWN: at most two decimals,
/// cut off, no trailing zeros.
pub fn short_number(v: f64) -> String {
    let cut = (v * 100.0).trunc() / 100.0;
    let cut = if cut == 0.0 { 0.0 } else { cut };
    let s = format!("{cut:.2}");
    let s = s.trim_end_matches('0').trim_end_matches('.');
    s.to_string()
}

fn slider_value(s: &Slider, raw: Option<f64>, fallback: f64) -> f64 {
    let v = raw.filter(|v| v.is_finite()).unwrap_or(fallback);
    v.clamp(s.min, s.max)
}

/// Layout values ready for the sliders: stored value or default, always
/// inside the slider's range (a value outside it crashed the settings
/// screen). Answer per key: value, plus a `<key>_text` label.
/// `default_x`/`default_y` are the cutout-based defaults from Java.
fn layout(a: &Value) -> Value {
    let reset = args::bool(a, "reset");
    let mut out = Map::new();
    for s in &LAYOUT {
        let fallback = s.default.unwrap_or_else(|| match s.key {
            "overlay_x" => args::f64(a, "default_x", 0.0),
            _ => args::f64(a, "default_y", 0.67),
        });
        let raw = if reset {
            None
        } else {
            a.get(s.key).and_then(Value::as_f64)
        };
        let v = slider_value(s, raw, fallback);
        out.insert(s.key.into(), json!(v));
        out.insert(
            format!("{}_text", s.key),
            json!(format!("{} {}", short_number(v), s.unit)),
        );
    }
    Value::Object(out)
}

/// The + / - buttons next to a slider: one step, kept in range, without the
/// float drift that showed "-0 %" after +0.1 then -0.1.
fn layout_step(a: &Value) -> Value {
    let key = args::str(a, "key");
    let Some(s) = LAYOUT.iter().find(|s| s.key == key) else {
        return json!({ "value": args::f64(a, "value", 0.0) });
    };
    let dir = if args::i64(a, "direction", 1) < 0 {
        -1.0
    } else {
        1.0
    };
    let v = slider_value(
        s,
        a.get("value").and_then(Value::as_f64),
        s.default.unwrap_or(0.0),
    );
    let next = if s.step >= 1.0 {
        // Whole steps, like the old (int) cast.
        v.trunc() + dir
    } else {
        ((v + dir * s.step) * 100.0).round() / 100.0
    };
    let next = if next.abs() < 1e-6 { 0.0 } else { next };
    let next = next.clamp(s.min, s.max);
    json!({ "value": next, "text": format!("{} {}", short_number(next), s.unit) })
}

/// The notification app filter. Stored as a comma list of packages, or
/// containing "all" for every app. Answer: `all`, `apps` and, with `pkg`,
/// whether that app is `enabled`.
fn notify_apps(a: &Value) -> Value {
    let items = cards::split_list(args::str(a, "csv"));
    let all = items.iter().any(|p| p == "all");
    let enabled = args::opt_str(a, "pkg").is_some_and(|p| all || items.iter().any(|x| x == p));
    json!({ "all": all, "apps": items, "enabled": enabled })
}

/// One app's switch was flipped. With "all" stored, switching one app off
/// stores every listed app (`all_apps`) except that one; before, the switch
/// went off but the app kept showing.
fn notify_apps_toggle(a: &Value) -> Value {
    let pkg = args::str(a, "pkg").trim();
    let on = args::bool(a, "enabled");
    let mut items = cards::split_list(args::str(a, "csv"));
    if items.iter().any(|p| p == "all") {
        if on || pkg.is_empty() {
            return json!({ "csv": items.join(",") });
        }
        items = cards::split_list(&args::strs(a, "all_apps").join(","));
    }
    if !pkg.is_empty() {
        items.retain(|p| p != pkg);
        if on {
            items.push(pkg.to_string());
        }
    }
    json!({ "csv": items.join(",") })
}

/// The "select all" menu: everything off when any app is on, else all on.
fn notify_apps_toggle_all(a: &Value) -> Value {
    let items = cards::split_list(args::str(a, "csv"));
    let all_apps = args::strs(a, "all_apps");
    let any_on = items.iter().any(|p| p == "all") || all_apps.iter().any(|p| items.contains(p));
    if any_on {
        json!({ "enabled": false, "csv": "" })
    } else {
        json!({ "enabled": true, "csv": cards::split_list(&all_apps.join(",")).join(",") })
    }
}

const SDK_S: i64 = 31;
const SDK_TIRAMISU: i64 = 33;

/// What the main screen asks for when it opens. Only notification access is
/// required; asking again on every redraw trapped people who said no.
fn onboarding(a: &Value) -> Value {
    let fresh = args::bool(a, "fresh_start");
    let sdk = args::i64(a, "sdk", 0);
    let mut ask: Vec<&str> = Vec::new();
    if fresh {
        if sdk >= SDK_TIRAMISU && !args::bool(a, "post_notifications") {
            ask.push("android.permission.POST_NOTIFICATIONS");
        }
        // For the Bluetooth mini events (device names) on Android 12+.
        if sdk >= SDK_S && !args::bool(a, "bluetooth_connect") {
            ask.push("android.permission.BLUETOOTH_CONNECT");
        }
    }
    json!({
        "open_permissions": fresh && !args::bool(a, "notification_access"),
        "request": ask,
    })
}

/// A permission row or the enable card was tapped. `item`: "accessibility",
/// "notification", "audio" or "storage". Answer `action`: "already",
/// "guide_restricted" (Android 13+ blocks sideloaded apps until "Allow
/// restricted settings"), "open" or "request" (with `permission`).
fn permission_tap(a: &Value) -> Value {
    let item = args::str(a, "item");
    let sdk = args::i64(a, "sdk", 0);
    if args::bool(a, "granted") {
        return json!({ "action": "already", "permission": Value::Null });
    }
    match item {
        "accessibility" | "notification" => json!({
            "action": if sdk >= SDK_TIRAMISU { "guide_restricted" } else { "open" },
            "permission": Value::Null,
        }),
        "audio" => json!({ "action": "request", "permission": "android.permission.RECORD_AUDIO" }),
        "storage" => json!({ "action": "request", "permission": storage_permission(sdk) }),
        _ => json!({ "action": "already", "permission": Value::Null }),
    }
}

fn storage_permission(sdk: i64) -> &'static str {
    if sdk >= SDK_TIRAMISU {
        "android.permission.READ_MEDIA_IMAGES"
    } else {
        "android.permission.READ_EXTERNAL_STORAGE"
    }
}

/// The permission screen's check marks and whether it is done. The
/// microphone (visualizer) and images are optional: done once notification
/// access is on and the microphone was granted or refused here.
fn permission_screen(a: &Value) -> Value {
    let notif = args::bool(a, "notification_access");
    let audio = args::bool(a, "record_audio");
    let storage = args::bool(a, "storage");
    let audio_done = audio || args::bool(a, "audio_answered");
    json!({
        "notification_access": notif,
        "record_audio": audio,
        "storage": storage,
        "storage_permission": storage_permission(args::i64(a, "sdk", 0)),
        "finish": notif && audio_done,
    })
}

/// True when the accessibility service is in the system's colon separated
/// list, written either as "pkg/full.Class" or "pkg/.ShortClass".
pub fn service_enabled(list: &str, pkg: &str, class: &str) -> bool {
    if pkg.is_empty() || class.is_empty() {
        return false;
    }
    let full = format!("{pkg}/{class}");
    let short = class
        .strip_prefix(pkg)
        .filter(|rest| rest.starts_with('.'))
        .map(|rest| format!("{pkg}/{rest}"));
    list.split(':').map(str::trim).any(|s| {
        s.eq_ignore_ascii_case(&full)
            || short
                .as_deref()
                .is_some_and(|sh| s.eq_ignore_ascii_case(sh))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(op: &str, a: Value) -> Value {
        handle(op, &a).unwrap()
    }

    #[test]
    fn defaults_cover_the_main_keys() {
        let d = call("defaults", json!({}));
        assert_eq!(d["overlay_w"], 83.0);
        assert_eq!(d["overlay_h"], 40.0);
        assert_eq!(d["overlay_gap"], 50.0);
        assert!(d.get("overlay_x").is_none());
        assert_eq!(d["update_enabled"], true);
        assert_eq!(d["wallpaper_color"], false);
        assert_eq!(d["gesture_double_tap"], "flashlight");
        assert_eq!(d["ev_hotspot"], true);
        assert_eq!(d["notifications_apps"], "all");
        // The default turns every app on.
        let r = call(
            "notify_apps",
            json!({"csv": d["notifications_apps"], "pkg": "com.whatsapp"}),
        );
        assert_eq!(r["all"], true);
        assert_eq!(r["enabled"], true);
    }

    #[test]
    fn number_labels() {
        assert_eq!(short_number(50.0), "50");
        assert_eq!(short_number(0.67), "0.67");
        assert_eq!(short_number(3.456789), "3.45");
        assert_eq!(short_number(-0.0000001), "0");
        assert_eq!(short_number(-1.239), "-1.23");
        assert_eq!(short_number(12.5), "12.5");
    }

    #[test]
    fn layout_defaults_and_clamping() {
        let r = call("layout", json!({"default_x": 1.5, "default_y": 2.25}));
        assert_eq!(r["overlay_w"], 83.0);
        assert_eq!(r["overlay_h"], 40.0);
        assert_eq!(r["overlay_gap"], 50.0);
        assert_eq!(r["overlay_x"], 1.5);
        assert_eq!(r["overlay_y"], 2.25);
        assert_eq!(r["overlay_gap_text"], "50 dp");
        assert_eq!(r["overlay_x_text"], "1.5 %");
        let r = call(
            "layout",
            json!({"overlay_w": 500.0, "overlay_h": -3.0, "overlay_x": -80.0, "overlay_y": 101.0}),
        );
        assert_eq!(r["overlay_w"], 200.0);
        assert_eq!(r["overlay_h"], 0.0);
        assert_eq!(r["overlay_x"], -50.0);
        assert_eq!(r["overlay_y"], 100.0);
        // No cutout default: the old Nothing phone position.
        let r = call("layout", json!({}));
        assert_eq!(r["overlay_x"], 0.0);
        assert_eq!(r["overlay_y"], 0.67);
        let r = call("layout", json!({"overlay_w": 120.0, "reset": true}));
        assert_eq!(r["overlay_w"], 83.0);
    }

    #[test]
    fn layout_steps() {
        let s = |k: &str, v: f64, d: i64| {
            call("layout_step", json!({"key": k, "value": v, "direction": d}))
        };
        assert_eq!(s("overlay_w", 83.0, 1)["value"], 84.0);
        assert_eq!(s("overlay_w", 83.7, -1)["value"], 82.0);
        assert_eq!(s("overlay_w", 200.0, 1)["value"], 200.0);
        assert_eq!(s("overlay_h", 0.0, -1)["value"], 0.0);
        assert_eq!(s("overlay_x", 0.1, -1)["value"], 0.0);
        assert_eq!(s("overlay_x", 0.1, -1)["text"], "0 %");
        assert_eq!(s("overlay_x", -50.0, -1)["value"], -50.0);
        assert_eq!(s("overlay_y", 0.67, 1)["value"], 0.77);
        assert_eq!(s("overlay_y", 99.95, 1)["value"], 100.0);
        assert_eq!(s("unknown", 3.0, 1)["value"], 3.0);
    }

    #[test]
    fn notification_app_filter() {
        let r = call("notify_apps", json!({"csv": ",a,b", "pkg": "b"}));
        assert_eq!(r["apps"], json!(["a", "b"]));
        assert_eq!(r["all"], false);
        assert_eq!(r["enabled"], true);
        let r = call("notify_apps", json!({"csv": "all", "pkg": "zz"}));
        assert_eq!(r["all"], true);
        assert_eq!(r["enabled"], true);
        assert_eq!(call("notify_apps", json!({"csv": ""}))["enabled"], false);
    }

    #[test]
    fn notification_app_toggles() {
        let t = |a: Value| call("notify_apps_toggle", a)["csv"].clone();
        // Old code stored ",a" and could store duplicates.
        assert_eq!(t(json!({"csv": "", "pkg": "a", "enabled": true})), "a");
        assert_eq!(t(json!({"csv": "a", "pkg": "a", "enabled": true})), "a");
        assert_eq!(t(json!({"csv": "a,b", "pkg": "a", "enabled": false})), "b");
        assert_eq!(t(json!({"csv": "all", "pkg": "a", "enabled": true})), "all");
        assert_eq!(
            t(json!({"csv": "all", "pkg": "b", "enabled": false, "all_apps": ["a", "b", "c"]})),
            "a,c"
        );
        let all = |csv: &str| {
            call(
                "notify_apps_toggle_all",
                json!({"csv": csv, "all_apps": ["a", "b"]}),
            )
        };
        assert_eq!(all("a"), json!({"enabled": false, "csv": ""}));
        assert_eq!(all("all"), json!({"enabled": false, "csv": ""}));
        assert_eq!(all(""), json!({"enabled": true, "csv": "a,b"}));
        assert_eq!(all("gone"), json!({"enabled": true, "csv": "a,b"}));
    }

    #[test]
    fn onboarding_asks_once() {
        let r = call("onboarding", json!({"fresh_start": true, "sdk": 34}));
        assert_eq!(r["open_permissions"], true);
        assert_eq!(
            r["request"],
            json!([
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.BLUETOOTH_CONNECT"
            ])
        );
        let r = call(
            "onboarding",
            json!({"fresh_start": true, "sdk": 31, "notification_access": true}),
        );
        assert_eq!(r["open_permissions"], false);
        assert_eq!(
            r["request"],
            json!(["android.permission.BLUETOOTH_CONNECT"])
        );
        let r = call(
            "onboarding",
            json!({"fresh_start": true, "sdk": 26, "notification_access": true}),
        );
        assert_eq!(r["request"], json!([]));
        let r = call("onboarding", json!({"fresh_start": false, "sdk": 34}));
        assert_eq!(r, json!({"open_permissions": false, "request": []}));
        let r = call(
            "onboarding",
            json!({"fresh_start": true, "sdk": 34, "notification_access": true, "post_notifications": true, "bluetooth_connect": true}),
        );
        assert_eq!(r["request"], json!([]));
    }

    #[test]
    fn permission_taps() {
        let t = |a: Value| call("permission_tap", a);
        assert_eq!(
            t(json!({"item": "notification", "granted": true}))["action"],
            "already"
        );
        assert_eq!(
            t(json!({"item": "notification", "sdk": 33}))["action"],
            "guide_restricted"
        );
        assert_eq!(
            t(json!({"item": "accessibility", "sdk": 30}))["action"],
            "open"
        );
        assert_eq!(
            t(json!({"item": "audio"}))["permission"],
            "android.permission.RECORD_AUDIO"
        );
        assert_eq!(
            t(json!({"item": "storage", "sdk": 33}))["permission"],
            "android.permission.READ_MEDIA_IMAGES"
        );
        assert_eq!(
            t(json!({"item": "storage", "sdk": 32}))["permission"],
            "android.permission.READ_EXTERNAL_STORAGE"
        );
        assert_eq!(t(json!({"item": "?"}))["action"], "already");
    }

    #[test]
    fn permission_screen_done() {
        let s = |a: Value| call("permission_screen", a)["finish"].clone();
        assert_eq!(
            s(json!({"notification_access": true, "record_audio": true})),
            true
        );
        assert_eq!(
            s(json!({"notification_access": true, "audio_answered": true})),
            true
        );
        assert_eq!(s(json!({"notification_access": true})), false);
        assert_eq!(s(json!({"record_audio": true})), false);
        let r = call(
            "audio_result",
            json!({"granted": false, "can_ask_again": false}),
        );
        assert_eq!(r, json!({"audio_answered": true, "open_app_info": true}));
        let r = call(
            "audio_result",
            json!({"granted": false, "can_ask_again": true}),
        );
        assert_eq!(r["open_app_info"], false);
        let r = call("audio_result", json!({"granted": true}));
        assert_eq!(r, json!({"audio_answered": false, "open_app_info": false}));
    }

    #[test]
    fn accessibility_service_list() {
        let pkg = "io.github.x.omniland";
        let class = "com.theglitchh.NothingLand.services.OverlayService";
        let full = format!("{pkg}/{class}");
        assert!(service_enabled(&format!("a/b:{full}"), pkg, class));
        assert!(service_enabled(&full.to_uppercase(), pkg, class));
        assert!(!service_enabled("a/b", pkg, class));
        assert!(!service_enabled("", pkg, class));
        assert!(!service_enabled("x", "", ""));
        // Short form, when the class lives in the app's package.
        assert!(service_enabled(
            "com.app/.svc.S",
            "com.app",
            "com.app.svc.S"
        ));
        assert!(!service_enabled(
            "com.app/.svc.S",
            "com.app",
            "com.appx.svc.S"
        ));
        let r = call(
            "service_enabled",
            json!({"enabled_services": full, "package": pkg, "class": class}),
        );
        assert_eq!(r["enabled"], true);
    }

    #[test]
    fn submodules_are_reachable() {
        assert!(handle("gesture_table", &json!({})).is_some());
        assert!(handle("favorites", &json!({})).is_some());
        assert!(handle("nope", &json!({})).is_none());
        assert_eq!(
            crate::call("settings.split_list", r#"{"csv":"a,a"}"#),
            r#"{"items":["a"]}"#
        );
    }
}

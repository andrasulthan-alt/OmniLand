//! Touches on the island: what a finger did, and what runs because of it.
//!
//! Java watches the touch (DOWN, MOVE, UP in screen coordinates) and the long press
//! timer; this module decides once the finger lifts, or when the timer fires.
//!
//! Operations:
//! - `gesture.thresholds` `{touch_slop, long_press_ms, min_distance}` →
//!   `{min_distance, touch_slop, long_press_ms, double_tap_ms}`: the numbers Java
//!   needs while the finger is down (read once per island build). A MOVE further
//!   than `touch_slop` from DOWN cancels the long press. `min_distance` is the
//!   shortest swipe in pixels (Java sends 18 dp for the screen's density;
//!   [`MIN_DISTANCE`] when missing or not positive); pass it back to `classify`.
//! - `gesture.classify` `{down_x, down_y, up_x, up_y, duration_ms, long_press_ms,
//!   long_press_fired, bound, invert_click, min_distance}` → `{gesture, plugin,
//!   run, idle_tap, haptic}`. `gesture` is `swipe_left`, `swipe_right`,
//!   `swipe_up`, `swipe_down`, `tap` or `none`. With a plugin bound, `plugin`
//!   lists its callbacks to run in order (`left_swipe`, `right_swipe`, `swipe_up`,
//!   `swipe_down`, `click`, `expand`, `collapse`). On the idle island `run` is the
//!   gesture setting key to run (swipes), or `idle_tap` is true (then call
//!   `gesture.tap`).
//! - `gesture.tap` `{now_ms, last_tap_ms, settings}` → `{run, cancel_pending,
//!   last_tap_ms, delay_ms}`. `run` is `double_tap` (run it now), `tap` (run it
//!   now) or `later` (run `gesture_tap` after `delay_ms` unless a second tap
//!   comes). Store the answered `last_tap_ms`.
//! - `gesture.long_press` `{bound, invert_click, settings}` → `{do, key}`. `do` is
//!   `click` / `expand` (plugin callbacks), `gesture` (run `key`; bounce if the
//!   action could not run) or `bounce` (the little "nothing set" bounce).
//! - `gesture.action` `{key, settings}` → `{action}`: the quick action set for a
//!   gesture, or its default.
//! - `gesture.idle_touch` `{bound, settings}` → `{pass_through}`: with nothing
//!   bound and no gesture set, touches go through to the status bar below.
//!
//! `settings` holds the user's choices by key (`gesture_tap`, ...); missing keys
//! use [`DEFAULTS`].

use crate::args;
use serde_json::{json, Value};

pub const NONE: &str = "none";
/// Swipes shorter than this (in screen pixels) count as a tap.
pub const MIN_DISTANCE: f64 = 50.0;
pub const DOUBLE_TAP_MS: i64 = 300;
/// Android's default long press timeout, used when Java sends none.
pub const LONG_PRESS_MS: i64 = 400;

/// Gesture keys and their defaults (same as `GestureSettingsActivity`).
pub const DEFAULTS: [(&str, &str); 7] = [
    ("gesture_tap", NONE),
    ("gesture_double_tap", "flashlight"),
    ("gesture_long_press", "sliders"),
    ("gesture_swipe_left", NONE),
    ("gesture_swipe_right", NONE),
    ("gesture_swipe_up", NONE),
    ("gesture_swipe_down", "notifications"),
];

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    let settings = a.get("settings").unwrap_or(&Value::Null);
    Some(match op {
        "thresholds" => json!({
            "min_distance": min_distance(args::f64(a, "min_distance", MIN_DISTANCE)),
            "touch_slop": args::f64(a, "touch_slop", 0.0).max(0.0),
            "long_press_ms": long_press_ms(a),
            "double_tap_ms": DOUBLE_TAP_MS,
        }),
        "classify" => {
            let t = Touch {
                dx: args::f64(a, "up_x", 0.0) - args::f64(a, "down_x", 0.0),
                dy: args::f64(a, "up_y", 0.0) - args::f64(a, "down_y", 0.0),
                duration_ms: args::i64(a, "duration_ms", 0),
                long_press_ms: long_press_ms(a),
                long_press_fired: args::bool(a, "long_press_fired"),
                min_distance: args::f64(a, "min_distance", MIN_DISTANCE),
            };
            let g = classify(&t);
            let bound = args::bool(a, "bound");
            let plugin = if bound {
                plugin_calls(g, args::bool(a, "invert_click"))
            } else {
                Vec::new()
            };
            json!({
                "gesture": g.name(),
                "plugin": plugin,
                "run": if bound { None } else { g.setting_key() },
                "idle_tap": !bound && g == Gesture::Tap,
                "haptic": bound && g == Gesture::Tap,
            })
        }
        "tap" => {
            let t = tap(
                args::i64(a, "now_ms", 0),
                args::i64(a, "last_tap_ms", 0),
                action(settings, "gesture_double_tap") != NONE,
            );
            json!({
                "run": t.run,
                "cancel_pending": t.cancel_pending,
                "last_tap_ms": t.last_tap_ms,
                "delay_ms": t.delay_ms,
            })
        }
        "long_press" => {
            let (what, key) = long_press(
                args::bool(a, "bound"),
                args::bool(a, "invert_click"),
                settings,
            );
            json!({ "do": what, "key": key })
        }
        "action" => json!({ "action": action(settings, args::str(a, "key")) }),
        "idle_touch" => json!({ "pass_through": pass_through(args::bool(a, "bound"), settings) }),
        _ => return None,
    })
}

fn long_press_ms(a: &Value) -> i64 {
    let v = args::i64(a, "long_press_ms", LONG_PRESS_MS);
    if v > 0 {
        v
    } else {
        LONG_PRESS_MS
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Gesture {
    SwipeLeft,
    SwipeRight,
    SwipeUp,
    SwipeDown,
    Tap,
    None,
}

impl Gesture {
    pub fn name(self) -> &'static str {
        match self {
            Gesture::SwipeLeft => "swipe_left",
            Gesture::SwipeRight => "swipe_right",
            Gesture::SwipeUp => "swipe_up",
            Gesture::SwipeDown => "swipe_down",
            Gesture::Tap => "tap",
            Gesture::None => "none",
        }
    }

    /// Setting key of a swipe on the idle island (taps go through `gesture.tap`).
    pub fn setting_key(self) -> Option<&'static str> {
        match self {
            Gesture::SwipeLeft => Some("gesture_swipe_left"),
            Gesture::SwipeRight => Some("gesture_swipe_right"),
            Gesture::SwipeUp => Some("gesture_swipe_up"),
            Gesture::SwipeDown => Some("gesture_swipe_down"),
            _ => None,
        }
    }
}

pub struct Touch {
    pub dx: f64,
    pub dy: f64,
    pub duration_ms: i64,
    pub long_press_ms: i64,
    pub long_press_fired: bool,
    pub min_distance: f64,
}

/// The swipe threshold to use: the given one when usable, else the default.
pub fn min_distance(v: f64) -> f64 {
    if v.is_finite() && v > 0.0 {
        v
    } else {
        MIN_DISTANCE
    }
}

/// One gesture per touch: the main direction wins, so a diagonal swipe is never
/// both a horizontal and a vertical swipe.
pub fn classify(t: &Touch) -> Gesture {
    // The long press already acted; lifting the finger is not also a swipe or tap.
    if t.long_press_fired || !t.dx.is_finite() || !t.dy.is_finite() {
        return Gesture::None;
    }
    let min = min_distance(t.min_distance);
    if t.dx.abs() > min && t.dx.abs() > t.dy.abs() {
        return if t.dx < 0.0 {
            Gesture::SwipeLeft
        } else {
            Gesture::SwipeRight
        };
    }
    if -t.dy > min {
        return Gesture::SwipeUp;
    }
    if t.dy > min {
        return Gesture::SwipeDown;
    }
    if t.duration_ms < t.long_press_ms {
        Gesture::Tap
    } else {
        Gesture::None
    }
}

/// Callbacks on the bound plugin, in order.
pub fn plugin_calls(g: Gesture, invert_click: bool) -> Vec<&'static str> {
    match g {
        Gesture::SwipeLeft => vec!["left_swipe"],
        Gesture::SwipeRight => vec!["right_swipe"],
        // Swiping up also closes an open island.
        Gesture::SwipeUp => vec!["swipe_up", "collapse"],
        Gesture::SwipeDown => vec!["swipe_down"],
        Gesture::Tap if invert_click => vec!["expand"],
        Gesture::Tap => vec!["click"],
        Gesture::None => Vec::new(),
    }
}

#[derive(Debug, PartialEq)]
pub struct TapDecision {
    pub run: &'static str,
    pub cancel_pending: bool,
    pub last_tap_ms: i64,
    pub delay_ms: i64,
}

/// Tap on the idle island. With a double tap action set, a single tap waits a
/// moment to see whether a second one follows.
pub fn tap(now_ms: i64, last_tap_ms: i64, has_double: bool) -> TapDecision {
    let since = now_ms.saturating_sub(last_tap_ms);
    // last_tap_ms 0 means "no recent tap"; a clock going back is not a double tap.
    if has_double && last_tap_ms > 0 && (0..DOUBLE_TAP_MS).contains(&since) {
        return TapDecision {
            run: "double_tap",
            cancel_pending: true,
            last_tap_ms: 0,
            delay_ms: 0,
        };
    }
    if has_double {
        TapDecision {
            run: "later",
            cancel_pending: true,
            last_tap_ms: now_ms,
            delay_ms: DOUBLE_TAP_MS,
        }
    } else {
        TapDecision {
            run: "tap",
            cancel_pending: false,
            last_tap_ms: now_ms,
            delay_ms: 0,
        }
    }
}

pub fn long_press(
    bound: bool,
    invert_click: bool,
    settings: &Value,
) -> (&'static str, Option<&'static str>) {
    if bound {
        return (if invert_click { "click" } else { "expand" }, None);
    }
    if action(settings, "gesture_long_press") != NONE {
        ("gesture", Some("gesture_long_press"))
    } else {
        ("bounce", None)
    }
}

/// The action set for a gesture key, or its default. An empty value counts as unset.
pub fn action<'a>(settings: &'a Value, key: &str) -> &'a str {
    if let Some(s) = settings
        .get(key)
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
    {
        return s;
    }
    DEFAULTS
        .iter()
        .find(|(k, _)| *k == key)
        .map_or(NONE, |(_, d)| d)
}

pub fn pass_through(bound: bool, settings: &Value) -> bool {
    !bound && DEFAULTS.iter().all(|(k, _)| action(settings, k) == NONE)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn touch(dx: f64, dy: f64, ms: i64) -> Touch {
        Touch {
            dx,
            dy,
            duration_ms: ms,
            long_press_ms: 400,
            long_press_fired: false,
            min_distance: MIN_DISTANCE,
        }
    }

    #[test]
    fn swipes_by_main_direction() {
        assert_eq!(classify(&touch(-80.0, 10.0, 100)), Gesture::SwipeLeft);
        assert_eq!(classify(&touch(80.0, -10.0, 100)), Gesture::SwipeRight);
        assert_eq!(classify(&touch(5.0, -80.0, 100)), Gesture::SwipeUp);
        assert_eq!(classify(&touch(5.0, 80.0, 100)), Gesture::SwipeDown);
        // Diagonal: only one gesture, the longer direction.
        assert_eq!(classify(&touch(-90.0, -60.0, 100)), Gesture::SwipeLeft);
        assert_eq!(classify(&touch(60.0, -90.0, 100)), Gesture::SwipeUp);
        // Equal: horizontal needs to be strictly longer, so vertical wins.
        assert_eq!(classify(&touch(70.0, 70.0, 100)), Gesture::SwipeDown);
    }

    #[test]
    fn short_moves_are_taps() {
        assert_eq!(classify(&touch(0.0, 0.0, 50)), Gesture::Tap);
        assert_eq!(classify(&touch(50.0, -50.0, 50)), Gesture::Tap);
        assert_eq!(classify(&touch(-49.0, 49.0, 399)), Gesture::Tap);
        // Held as long as a long press without it firing (moved, then held): nothing.
        assert_eq!(classify(&touch(10.0, 0.0, 400)), Gesture::None);
    }

    #[test]
    fn swipes_ignore_duration() {
        assert_eq!(classify(&touch(0.0, 120.0, 5000)), Gesture::SwipeDown);
    }

    #[test]
    fn fired_long_press_eats_the_release() {
        let mut t = touch(-200.0, 0.0, 900);
        t.long_press_fired = true;
        assert_eq!(classify(&t), Gesture::None);
    }

    #[test]
    fn bad_numbers_are_safe() {
        assert_eq!(classify(&touch(f64::NAN, 0.0, 0)), Gesture::None);
        let mut t = touch(30.0, 0.0, 0);
        t.min_distance = -1.0;
        assert_eq!(classify(&t), Gesture::Tap);
        t.min_distance = 10.0;
        assert_eq!(classify(&t), Gesture::SwipeRight);
    }

    #[test]
    fn classify_op_for_idle_island() {
        let v = handle(
            "classify",
            &json!({ "down_x": 500.0, "down_y": 100.0, "up_x": 400.0, "up_y": 110.0, "duration_ms": 120 }),
        )
        .unwrap();
        assert_eq!(v["gesture"], "swipe_left");
        assert_eq!(v["run"], "gesture_swipe_left");
        assert_eq!(v["plugin"], json!([]));
        assert_eq!(v["idle_tap"], false);
        let v = handle("classify", &json!({ "duration_ms": 50 })).unwrap();
        assert_eq!(v["gesture"], "tap");
        assert_eq!(v["run"], Value::Null);
        assert_eq!(v["idle_tap"], true);
        assert_eq!(v["haptic"], false);
    }

    #[test]
    fn classify_op_with_plugin_bound() {
        let up = json!({ "down_y": 200, "up_y": 100, "bound": true });
        let v = handle("classify", &up).unwrap();
        assert_eq!(v["plugin"], json!(["swipe_up", "collapse"]));
        assert_eq!(v["run"], Value::Null);
        let tap = json!({ "bound": true, "duration_ms": 30 });
        let v = handle("classify", &tap).unwrap();
        assert_eq!(v["plugin"], json!(["click"]));
        assert_eq!(v["haptic"], true);
        assert_eq!(v["idle_tap"], false);
        let tap = json!({ "bound": true, "duration_ms": 30, "invert_click": true });
        assert_eq!(
            handle("classify", &tap).unwrap()["plugin"],
            json!(["expand"])
        );
        let right = json!({ "down_x": 0, "up_x": 90, "bound": true });
        assert_eq!(
            handle("classify", &right).unwrap()["plugin"],
            json!(["right_swipe"])
        );
        let down = json!({ "down_y": 0, "up_y": 90, "bound": true });
        assert_eq!(
            handle("classify", &down).unwrap()["plugin"],
            json!(["swipe_down"])
        );
        let fired = json!({ "bound": true, "long_press_fired": true });
        assert_eq!(handle("classify", &fired).unwrap()["plugin"], json!([]));
    }

    #[test]
    fn single_tap_runs_at_once_without_double_tap() {
        assert_eq!(
            tap(1000, 0, false),
            TapDecision {
                run: "tap",
                cancel_pending: false,
                last_tap_ms: 1000,
                delay_ms: 0
            }
        );
        // Two quick taps without a double tap action: two taps.
        assert_eq!(tap(1100, 1000, false).run, "tap");
    }

    #[test]
    fn double_tap_timing() {
        let first = tap(1000, 0, true);
        assert_eq!(first.run, "later");
        assert_eq!(first.delay_ms, 300);
        assert_eq!(first.last_tap_ms, 1000);
        let second = tap(1250, first.last_tap_ms, true);
        assert_eq!(
            second,
            TapDecision {
                run: "double_tap",
                cancel_pending: true,
                last_tap_ms: 0,
                delay_ms: 0
            }
        );
        // A third tap right after the double tap starts over.
        assert_eq!(tap(1300, second.last_tap_ms, true).run, "later");
        // Too slow: a new single tap.
        assert_eq!(tap(1300, 1000, true).run, "later");
        // Clock went back: not a double tap.
        assert_eq!(tap(900, 1000, true).run, "later");
    }

    #[test]
    fn tap_op_reads_double_tap_from_settings() {
        // Default double tap is the flashlight, so a tap waits.
        let v = handle("tap", &json!({ "now_ms": 5000 })).unwrap();
        assert_eq!(v["run"], "later");
        let s = json!({ "now_ms": 5000, "settings": { "gesture_double_tap": "none" } });
        assert_eq!(handle("tap", &s).unwrap()["run"], "tap");
    }

    #[test]
    fn long_press_rules() {
        let none = json!({});
        assert_eq!(long_press(true, false, &none), ("expand", None));
        assert_eq!(long_press(true, true, &none), ("click", None));
        // Default long press opens the sliders.
        assert_eq!(
            long_press(false, false, &none),
            ("gesture", Some("gesture_long_press"))
        );
        let off = json!({ "gesture_long_press": "none" });
        assert_eq!(long_press(false, false, &off), ("bounce", None));
        let v = handle("long_press", &json!({ "settings": off })).unwrap();
        assert_eq!(v, json!({ "do": "bounce", "key": null }));
    }

    #[test]
    fn actions_and_defaults() {
        let s = json!({ "gesture_tap": "camera", "gesture_swipe_down": "", "gesture_swipe_up": 5 });
        assert_eq!(action(&s, "gesture_tap"), "camera");
        assert_eq!(action(&s, "gesture_swipe_down"), "notifications");
        assert_eq!(action(&s, "gesture_swipe_up"), NONE);
        assert_eq!(action(&s, "gesture_double_tap"), "flashlight");
        assert_eq!(action(&s, "gesture_long_press"), "sliders");
        assert_eq!(action(&s, "unknown_key"), NONE);
        assert_eq!(action(&Value::Null, "gesture_swipe_left"), NONE);
        let v = handle(
            "action",
            &json!({ "key": "gesture_tap", "settings": { "gesture_tap": "app:com.x" } }),
        )
        .unwrap();
        assert_eq!(v["action"], "app:com.x");
    }

    #[test]
    fn touches_pass_through_only_when_idle_with_nothing_set() {
        let all_off: serde_json::Map<String, Value> = DEFAULTS
            .iter()
            .map(|(k, _)| (k.to_string(), json!(NONE)))
            .collect();
        let all_off = Value::Object(all_off);
        assert!(pass_through(false, &all_off));
        assert!(!pass_through(true, &all_off));
        // Defaults have gestures set.
        assert!(!pass_through(false, &json!({})));
        let mut one = all_off.clone();
        one["gesture_swipe_left"] = json!("back");
        assert!(!pass_through(false, &one));
        let v = handle("idle_touch", &json!({ "settings": all_off })).unwrap();
        assert_eq!(v["pass_through"], true);
    }

    #[test]
    fn thresholds() {
        let v = handle(
            "thresholds",
            &json!({ "touch_slop": 24.0, "long_press_ms": 500 }),
        )
        .unwrap();
        assert_eq!(v["min_distance"], 50.0);
        assert_eq!(v["touch_slop"], 24.0);
        assert_eq!(v["long_press_ms"], 500);
        assert_eq!(v["double_tap_ms"], 300);
        let v = handle("thresholds", &json!({ "long_press_ms": 0 })).unwrap();
        assert_eq!(v["long_press_ms"], 400);
        // 18 dp at 3x density from Java; bad values use the default.
        let v = handle("thresholds", &json!({ "min_distance": 54.0 })).unwrap();
        assert_eq!(v["min_distance"], 54.0);
        for bad in [json!(0), json!(-5.0), json!("x")] {
            let v = handle("thresholds", &json!({ "min_distance": bad })).unwrap();
            assert_eq!(v["min_distance"], 50.0);
        }
        // A 40 px swipe counts with the density-based threshold, not the default.
        let swipe = |min: f64| {
            handle(
                "classify",
                &json!({ "down_x": 100, "down_y": 10, "up_x": 60, "up_y": 12, "duration_ms": 120,
                         "long_press_ms": 400, "min_distance": min }),
            )
            .unwrap()["gesture"]
                .clone()
        };
        assert_eq!(swipe(54.0 * 0.5), "swipe_left");
        assert_eq!(swipe(54.0), "tap");
        assert_eq!(swipe(-1.0), "tap");
    }

    #[test]
    fn unknown_op_is_none() {
        assert!(handle("nope", &json!({})).is_none());
        for op in [
            "thresholds",
            "classify",
            "tap",
            "long_press",
            "action",
            "idle_touch",
        ] {
            assert!(handle(op, &Value::Null).is_some());
        }
    }
}

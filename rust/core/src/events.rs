//! System events shown briefly in the island (Bluetooth, ringer, airplane mode,
//! hotspot, headphones, battery) and the charging pill.
//!
//! Java registers the receivers and reads the intent extras; it keeps the small
//! bits of state these rules need (last ringer mode, Bluetooth history, last
//! plug state) and passes them in, so every call here is a pure function.

use crate::args;
use serde_json::{json, Map, Value};

/// How long a mini event stays in the island.
pub const SHOW_MS: i64 = 3500;
/// How long the charging pill stays after plugging in.
pub const PILL_MS: i64 = 3000;
/// A Bluetooth device flipping again within this time is reconnecting quietly.
pub const BLUETOOTH_DEBOUNCE_MS: i64 = 30_000;

// android.os.BatteryManager.BATTERY_STATUS_CHARGING
const STATUS_CHARGING: i64 = 2;

// android.bluetooth.BluetoothClass.Device.Major values.
const MAJOR_PERIPHERAL: i64 = 0x0500;
const MAJOR_AUDIO_VIDEO: i64 = 0x0400;
const MAJOR_WEARABLE: i64 = 0x0700;
const MAJOR_HEALTH: i64 = 0x0900;

const ACL_CONNECTED: &str = "android.bluetooth.device.action.ACL_CONNECTED";
const ACL_DISCONNECTED: &str = "android.bluetooth.device.action.ACL_DISCONNECTED";
const RINGER: &str = "android.media.RINGER_MODE_CHANGED";
const AIRPLANE: &str = "android.intent.action.AIRPLANE_MODE";
const WIFI_AP: &str = "android.net.wifi.WIFI_AP_STATE_CHANGED";
const HEADSET: &str = "android.intent.action.HEADSET_PLUG";
const BATTERY_LOW: &str = "android.intent.action.BATTERY_LOW";
const POWER_SAVE: &str = "android.os.action.POWER_SAVE_MODE_CHANGED";

/// Setting keys, all on by default.
pub const PREF_BT: &str = "ev_bluetooth";
pub const PREF_RINGER: &str = "ev_ringer";
pub const PREF_AIRPLANE: &str = "ev_airplane";
pub const PREF_HOTSPOT: &str = "ev_hotspot";
pub const PREF_HEADSET: &str = "ev_headset";
pub const PREF_BATTERY: &str = "ev_battery";

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "system" => system(a),
        "battery" => battery(a),
        "battery_text" => json!({
            "text": battery_text(args::f64(a, "percent", 0.0), args::i64(a, "charge_ms", -1))
        }),
        "actions" => json!({
            "actions": [ACL_CONNECTED, ACL_DISCONNECTED, RINGER, AIRPLANE, WIFI_AP, HEADSET, BATTERY_LOW, POWER_SAVE],
            "show_ms": SHOW_MS,
        }),
        _ => return None,
    })
}

/// A setting from the `prefs` object; missing means on.
fn pref_on(a: &Value, key: &str) -> bool {
    a.get("prefs")
        .and_then(|p| p.get(key))
        .and_then(Value::as_bool)
        .unwrap_or(true)
}

/// One system broadcast. Answer: `text` to show (or null), plus the updated
/// state Java keeps: `last_ringer`, `last_ap_state` and `bt_history`.
///
/// `startup` is true for the sticky value replayed right after registering
/// (ringer, headset, hotspot); those are not real changes.
fn system(a: &Value) -> Value {
    let action = args::str(a, "action");
    let startup = args::bool(a, "startup");
    let mut last_ringer = args::i64(a, "last_ringer", -1);
    let mut last_ap = args::i64(a, "last_ap_state", -1);
    let mut history = a
        .get("bt_history")
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    let text: Option<String> = match action {
        ACL_CONNECTED | ACL_DISCONNECTED => {
            if pref_on(a, PREF_BT) {
                bluetooth(a, action == ACL_CONNECTED, &mut history)
            } else {
                None
            }
        }
        RINGER => {
            let mode = args::i64(a, "ringer_mode", -1);
            if mode == last_ringer {
                None
            } else {
                last_ringer = mode;
                if startup || !pref_on(a, PREF_RINGER) {
                    None
                } else {
                    match mode {
                        0 => Some("Silent".into()),
                        1 => Some("Vibrate".into()),
                        2 => Some("Sound on".into()),
                        _ => None,
                    }
                }
            }
        }
        AIRPLANE => (!startup && pref_on(a, PREF_AIRPLANE)).then(|| {
            if args::bool(a, "airplane_on") {
                "Airplane mode on".into()
            } else {
                "Airplane mode off".into()
            }
        }),
        WIFI_AP => {
            let state = args::i64(a, "wifi_state", -1);
            if state == last_ap {
                None
            } else {
                last_ap = state;
                if startup || !pref_on(a, PREF_HOTSPOT) {
                    None
                } else {
                    // WifiManager.WIFI_AP_STATE_ENABLED / _DISABLED
                    match state {
                        13 => Some("Hotspot on".into()),
                        11 => Some("Hotspot off".into()),
                        _ => None,
                    }
                }
            }
        }
        HEADSET => (!startup && pref_on(a, PREF_HEADSET)).then(|| {
            if args::i64(a, "headset_state", 0) == 1 {
                "Headphones connected".into()
            } else {
                "Headphones removed".into()
            }
        }),
        // Not sticky, so never a replay.
        BATTERY_LOW => pref_on(a, PREF_BATTERY).then(|| "Low battery".into()),
        POWER_SAVE => (!startup && pref_on(a, PREF_BATTERY)).then(|| {
            if args::bool(a, "power_save") {
                "Battery saver on".into()
            } else {
                "Battery saver off".into()
            }
        }),
        _ => None,
    };
    json!({
        "text": text,
        "last_ringer": last_ringer,
        "last_ap_state": last_ap,
        "bt_history": history,
        "show_ms": SHOW_MS,
    })
}

/// Watches, bands, keyboards, mice and the like drop and remake their link all
/// the time. Audio devices (buds, speakers, car) are always shown.
pub fn ignored_bluetooth(major: Option<i64>, name: &str) -> bool {
    match major {
        Some(MAJOR_AUDIO_VIDEO) => return false,
        Some(MAJOR_WEARABLE | MAJOR_HEALTH | MAJOR_PERIPHERAL) => return true,
        _ => {}
    }
    let n = name.to_lowercase();
    const NOISY: [&str; 15] = [
        "watch",
        "wear os",
        "fitbit",
        "garmin",
        "amazfit",
        "whoop",
        "oura",
        "band",
        "mouse",
        "keyboard",
        "trackpad",
        "gamepad",
        "controller",
        "stylus",
        "s pen",
    ];
    NOISY.iter().any(|k| n.contains(k))
}

fn bluetooth(a: &Value, connected: bool, history: &mut Map<String, Value>) -> Option<String> {
    let name = match args::opt_str(a, "bt_name").map(str::trim) {
        Some(n) if !n.is_empty() => n.to_string(),
        // Reading the name needs BLUETOOTH_CONNECT on Android 12+.
        _ => "Bluetooth device".to_string(),
    };
    let has_device = args::bool(a, "bt_device");
    // A negative class means "unknown" (no permission to read it).
    let major = a
        .get("bt_major")
        .and_then(Value::as_i64)
        .filter(|m| *m >= 0);
    if has_device && ignored_bluetooth(major, &name) {
        return None;
    }
    if let Some(address) = args::opt_str(a, "bt_address") {
        let now = args::i64(a, "now", 0);
        // Forget old entries so the history never grows.
        history.retain(|_, t| t.as_i64().is_some_and(|t| now - t < BLUETOOTH_DEBOUNCE_MS));
        let key = format!("{address}{}", if connected { "+" } else { "-" });
        let blip = history
            .get(&key)
            .and_then(Value::as_i64)
            .is_some_and(|last| now - last < BLUETOOTH_DEBOUNCE_MS);
        history.insert(key, json!(now));
        if blip {
            return None;
        }
    }
    Some(format!(
        "{name} {}",
        if connected {
            "connected"
        } else {
            "disconnected"
        }
    ))
}

/// One ACTION_BATTERY_CHANGED broadcast.
///
/// It repeats on every level and temperature change, so the pill shows only
/// when the charger is plugged in (not when the island starts while charging).
/// Answer: `percent`, `plugged` (store as the new last state) and `action`:
/// "update" (refresh the view), "show" (enqueue the pill, hide after
/// `hide_after_ms`) or "hide" (not charging: dequeue).
fn battery(a: &Value) -> Value {
    let level = args::i64(a, "level", -1);
    let scale = args::i64(a, "scale", -1);
    let percent = if level >= 0 && scale > 0 {
        level as f64 * 100.0 / scale as f64
    } else {
        args::f64(a, "percent", 0.0)
    };
    let plugged = args::i64(a, "plugged", 0) != 0;
    let charging = args::i64(a, "status", -1) == STATUS_CHARGING;
    let before = a.get("last_plugged").and_then(Value::as_bool);
    let just_plugged = plugged && before == Some(false);
    let action = if just_plugged {
        "show"
    } else if plugged || charging {
        "update"
    } else {
        "hide"
    };
    json!({ "percent": percent, "plugged": plugged, "action": action, "hide_after_ms": PILL_MS })
}

/// "54%", or "54% · 1h 20m" with the system's time-to-full estimate (ms, or
/// a negative value when unknown).
pub fn battery_text(percent: f64, charge_ms: i64) -> String {
    let p = if percent.is_finite() {
        percent.clamp(0.0, 100.0) as i64
    } else {
        0
    };
    let suffix = if charge_ms <= 0 {
        String::new()
    } else {
        let min = charge_ms / 60_000;
        if min < 1 {
            " · almost full".into()
        } else if min < 60 {
            format!(" · {min}m")
        } else {
            format!(" · {}h {}m", min / 60, min % 60)
        }
    };
    format!("{p}%{suffix}")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sys(a: Value) -> Value {
        handle("system", &a).unwrap()
    }

    #[test]
    fn ringer_changes_and_sticky_replay() {
        let r =
            sys(json!({"action": RINGER, "ringer_mode": 1, "last_ringer": -1, "startup": true}));
        assert!(r["text"].is_null());
        assert_eq!(r["last_ringer"], 1);
        let r = sys(json!({"action": RINGER, "ringer_mode": 0, "last_ringer": 1}));
        assert_eq!(r["text"], "Silent");
        let r = sys(json!({"action": RINGER, "ringer_mode": 2, "last_ringer": 0}));
        assert_eq!(r["text"], "Sound on");
        let r = sys(json!({"action": RINGER, "ringer_mode": 1, "last_ringer": 2}));
        assert_eq!(r["text"], "Vibrate");
        // Same mode again: nothing.
        let r = sys(json!({"action": RINGER, "ringer_mode": 1, "last_ringer": 1}));
        assert!(r["text"].is_null());
        // Switched off: state still follows.
        let r = sys(
            json!({"action": RINGER, "ringer_mode": 0, "last_ringer": 1, "prefs": {"ev_ringer": false}}),
        );
        assert!(r["text"].is_null());
        assert_eq!(r["last_ringer"], 0);
    }

    #[test]
    fn airplane_headset_power() {
        assert_eq!(
            sys(json!({"action": AIRPLANE, "airplane_on": true}))["text"],
            "Airplane mode on"
        );
        assert_eq!(
            sys(json!({"action": AIRPLANE}))["text"],
            "Airplane mode off"
        );
        assert!(sys(json!({"action": AIRPLANE, "startup": true}))["text"].is_null());
        assert!(
            sys(json!({"action": AIRPLANE, "prefs": {"ev_airplane": false}}))["text"].is_null()
        );
        assert_eq!(
            sys(json!({"action": HEADSET, "headset_state": 1}))["text"],
            "Headphones connected"
        );
        assert_eq!(
            sys(json!({"action": HEADSET, "headset_state": 0}))["text"],
            "Headphones removed"
        );
        assert!(
            sys(json!({"action": HEADSET, "headset_state": 1, "startup": true}))["text"].is_null()
        );
        assert_eq!(
            sys(json!({"action": POWER_SAVE, "power_save": true}))["text"],
            "Battery saver on"
        );
        assert_eq!(
            sys(json!({"action": POWER_SAVE}))["text"],
            "Battery saver off"
        );
        assert!(
            sys(json!({"action": POWER_SAVE, "prefs": {"ev_battery": false}}))["text"].is_null()
        );
        assert_eq!(
            sys(json!({"action": BATTERY_LOW, "startup": true}))["text"],
            "Low battery"
        );
        assert!(
            sys(json!({"action": BATTERY_LOW, "prefs": {"ev_battery": false}}))["text"].is_null()
        );
        assert!(sys(json!({"action": "something.else"}))["text"].is_null());
        assert!(sys(json!({}))["text"].is_null());
    }

    #[test]
    fn hotspot() {
        let r = sys(json!({"action": WIFI_AP, "wifi_state": 13, "last_ap_state": 11}));
        assert_eq!(r["text"], "Hotspot on");
        assert_eq!(r["last_ap_state"], 13);
        let r = sys(json!({"action": WIFI_AP, "wifi_state": 11, "last_ap_state": 13}));
        assert_eq!(r["text"], "Hotspot off");
        // Enabling (12) and the same state again are not shown.
        assert!(
            sys(json!({"action": WIFI_AP, "wifi_state": 12, "last_ap_state": 11}))["text"]
                .is_null()
        );
        assert!(
            sys(json!({"action": WIFI_AP, "wifi_state": 13, "last_ap_state": 13}))["text"]
                .is_null()
        );
        let r = sys(json!({"action": WIFI_AP, "wifi_state": 13, "startup": true}));
        assert!(r["text"].is_null());
        assert_eq!(r["last_ap_state"], 13);
    }

    #[test]
    fn bluetooth_filter() {
        assert!(!ignored_bluetooth(
            Some(MAJOR_AUDIO_VIDEO),
            "Galaxy Watch buds"
        ));
        assert!(ignored_bluetooth(Some(MAJOR_WEARABLE), "Pixel Buds"));
        assert!(ignored_bluetooth(Some(MAJOR_HEALTH), "x"));
        assert!(ignored_bluetooth(Some(MAJOR_PERIPHERAL), "x"));
        assert!(ignored_bluetooth(None, "Galaxy Watch6"));
        assert!(ignored_bluetooth(Some(0x0200), "Mi Smart Band 8"));
        assert!(ignored_bluetooth(None, "Samsung S Pen"));
        assert!(ignored_bluetooth(None, "Xbox Wireless Controller"));
        assert!(!ignored_bluetooth(None, "Nothing Ear (2)"));
        assert!(!ignored_bluetooth(Some(0x0200), "Car"));
    }

    #[test]
    fn bluetooth_events() {
        let r = sys(json!({
            "action": ACL_CONNECTED, "bt_device": true, "bt_name": "Nothing Ear", "bt_major": 0x0400,
            "bt_address": "AA", "now": 1000
        }));
        assert_eq!(r["text"], "Nothing Ear connected");
        let hist = r["bt_history"].clone();
        assert_eq!(hist["AA+"], 1000);
        // Connects again 10 s later: a quiet reconnect.
        let r = sys(json!({
            "action": ACL_CONNECTED, "bt_device": true, "bt_name": "Nothing Ear", "bt_address": "AA",
            "now": 11_000, "bt_history": hist
        }));
        assert!(r["text"].is_null());
        // The disconnect has its own key.
        let r = sys(json!({
            "action": ACL_DISCONNECTED, "bt_device": true, "bt_name": "Nothing Ear", "bt_address": "AA",
            "now": 12_000, "bt_history": r["bt_history"]
        }));
        assert_eq!(r["text"], "Nothing Ear disconnected");
        // After 30 s it shows again, and old entries are dropped.
        let r = sys(json!({
            "action": ACL_CONNECTED, "bt_device": true, "bt_name": "Nothing Ear", "bt_address": "AA",
            "now": 50_000, "bt_history": r["bt_history"]
        }));
        assert_eq!(r["text"], "Nothing Ear connected");
        assert_eq!(r["bt_history"].as_object().unwrap().len(), 1);
    }

    #[test]
    fn bluetooth_without_name_or_permission() {
        let r = sys(
            json!({"action": ACL_CONNECTED, "bt_device": true, "bt_name": null, "bt_major": -1}),
        );
        assert_eq!(r["text"], "Bluetooth device connected");
        let r = sys(json!({"action": ACL_DISCONNECTED, "bt_device": true, "bt_name": "  "}));
        assert_eq!(r["text"], "Bluetooth device disconnected");
        // No device in the intent: never filtered by class.
        let r = sys(json!({"action": ACL_CONNECTED, "bt_name": "Watch", "bt_major": 0x0700}));
        assert_eq!(r["text"], "Watch connected");
        let r = sys(
            json!({"action": ACL_CONNECTED, "bt_device": true, "bt_name": "Watch", "bt_major": 0x0700}),
        );
        assert!(r["text"].is_null());
        let r = sys(
            json!({"action": ACL_CONNECTED, "bt_name": "Ear", "prefs": {"ev_bluetooth": false}}),
        );
        assert!(r["text"].is_null());
    }

    fn bat(a: Value) -> Value {
        handle("battery", &a).unwrap()
    }

    #[test]
    fn battery_pill() {
        // First broadcast after start while charging: just update, no pill.
        let r = bat(
            json!({"status": 2, "plugged": 1, "level": 50, "scale": 100, "last_plugged": null}),
        );
        assert_eq!(r["action"], "update");
        assert_eq!(r["plugged"], true);
        assert_eq!(r["percent"], 50.0);
        // Plugged in: the pill.
        let r =
            bat(json!({"status": 2, "plugged": 2, "level": 1, "scale": 3, "last_plugged": false}));
        assert_eq!(r["action"], "show");
        assert_eq!(r["hide_after_ms"], 3000);
        assert!((r["percent"].as_f64().unwrap() - 33.333).abs() < 0.01);
        // Still plugged: updates only.
        assert_eq!(
            bat(json!({"status": 5, "plugged": 1, "last_plugged": true}))["action"],
            "update"
        );
        // Unplugged.
        let r = bat(json!({"status": 3, "plugged": 0, "last_plugged": true, "percent": 80.0}));
        assert_eq!(r["action"], "hide");
        assert_eq!(r["percent"], 80.0);
        assert_eq!(r["plugged"], false);
        // Charging status without a plug flag (some wireless pads).
        assert_eq!(
            bat(json!({"status": 2, "plugged": 0, "last_plugged": false}))["action"],
            "update"
        );
        // First broadcast unplugged.
        assert_eq!(bat(json!({}))["action"], "hide");
    }

    #[test]
    fn battery_label() {
        assert_eq!(battery_text(54.9, -1), "54%");
        assert_eq!(battery_text(54.0, 0), "54%");
        assert_eq!(battery_text(99.0, 30_000), "99% · almost full");
        assert_eq!(battery_text(70.0, 25 * 60_000), "70% · 25m");
        assert_eq!(battery_text(10.0, 80 * 60_000), "10% · 1h 20m");
        assert_eq!(battery_text(f64::NAN, -1), "0%");
        let r = handle("battery_text", &json!({"percent": 12.5})).unwrap();
        assert_eq!(r["text"], "12%");
    }

    #[test]
    fn actions_and_unknown() {
        let r = handle("actions", &json!({})).unwrap();
        assert_eq!(r["actions"].as_array().unwrap().len(), 8);
        assert!(handle("nope", &json!({})).is_none());
    }
}

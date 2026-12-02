//! Quick cards: the sliders card (brightness, media volume, flashlight) and
//! the favourite apps card.

use crate::args;
use serde_json::{json, Value};

/// Most favourite apps the card shows (two rows of four).
pub const MAX_FAVORITES: usize = 8;
const PER_ROW: usize = 4;
/// Android brightness setting range. 0 would turn some screens fully black,
/// so the slider's lowest level is 1. The top is the phone's own
/// `config_screenBrightnessSettingMaximum` (`brightness_max`, sent by Java);
/// 255 when it is missing or not usable.
const BRIGHTNESS_MIN: i64 = 1;
const BRIGHTNESS_MAX: i64 = 255;
/// Highest `brightness_max` accepted (some phones use 1023, 2047 or 4095).
const BRIGHTNESS_MAX_LIMIT: i64 = 65535;
/// Android 13 (Tiramisu): first version with flashlight brightness levels.
const SDK_TORCH_LEVELS: i64 = 33;

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "split_list" => json!({ "items": split_list(args::str(a, "csv")) }),
        "favorites" => favorites(a),
        "sliders_card" => sliders_card(a),
        "brightness_change" => brightness_change(a),
        "auto_brightness" => auto_label(args::bool(a, "on")),
        "volume_change" => {
            let max = args::i64(a, "max", 0).max(0);
            json!({ "level": args::i64(a, "value", 0).clamp(0, max) })
        }
        "torch_camera" => json!({ "id": torch_camera(a) }),
        "torch_level" => torch_level(a),
        "torch_change" => torch_change(a),
        "card_height" => {
            json!({ "height_dp": card_height_dp(args::str(a, "card"), args::i64(a, "count", 0)) })
        }
        _ => return None,
    })
}

/// Comma separated list: trimmed, no empty items, no duplicates, order kept.
pub fn split_list(csv: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for p in csv.split(',') {
        let p = p.trim();
        if !p.is_empty() && !out.iter().any(|x| x == p) {
            out.push(p.to_string());
        }
    }
    out
}

/// Favourite apps from the stored list. With `installed` (the packages from
/// that list that can still be opened), uninstalled ones are dropped instead of
/// leaving holes in the card. Answer: `apps` (max 8), `csv` to store, `count`,
/// `summary` for the settings row and the card's `height_dp`.
fn favorites(a: &Value) -> Value {
    let mut apps = split_list(args::str(a, "csv"));
    if let Some(installed) = a.get("installed").and_then(Value::as_array) {
        apps.retain(|p| installed.iter().any(|i| i.as_str() == Some(p)));
    }
    apps.truncate(MAX_FAVORITES);
    let n = apps.len();
    let summary = match n {
        0 => "None".to_string(),
        1 => "1 app".to_string(),
        n => format!("{n} apps"),
    };
    json!({
        "apps": apps,
        "csv": apps.join(","),
        "count": n,
        "summary": summary,
        "height_dp": card_height_dp("apps", n as i64),
    })
}

/// Expanded card height in dp (the status bar height comes on top).
pub fn card_height_dp(card: &str, count: i64) -> i64 {
    if card == "apps" {
        let n = count.clamp(0, MAX_FAVORITES as i64);
        let rows = ((n + PER_ROW as i64 - 1) / PER_ROW as i64).max(1);
        30 + rows * 68
    } else {
        215
    }
}

fn auto_label(on: bool) -> Value {
    json!({ "on": on, "label": if on { "AUTO ON" } else { "AUTO OFF" } })
}

/// Everything the sliders card shows when it opens. Java keeps the limits
/// (`brightness.min`/`max`, `volume.max`, `torch.levels`) and applies the
/// slider rules itself while a finger moves, so there is no core call per step;
/// they are the same rules as `brightness_change`, `volume_change` and
/// `torch_change`.
fn sliders_card(a: &Value) -> Value {
    let bright_max = brightness_max(a);
    let brightness = args::i64(a, "brightness", 128).clamp(0, bright_max);
    let vol_max = args::i64(a, "volume_max", 15).max(0);
    let volume = args::i64(a, "volume", 0).clamp(0, vol_max);
    let torch_max = args::i64(a, "torch_max", 1).max(1);
    let sdk = args::i64(a, "sdk", 0);
    let note = if torch_max > 1 {
        format!("{torch_max} levels")
    } else if sdk < SDK_TORCH_LEVELS {
        "On/off only. Brightness levels need Android 13+".to_string()
    } else {
        "On/off only. This phone doesn't offer brightness levels to apps".to_string()
    };
    let torch_value = torch_value(
        args::bool(a, "torch_on"),
        a.get("torch_strength").and_then(Value::as_i64),
        torch_max,
    );
    json!({
        "brightness": { "min": BRIGHTNESS_MIN, "max": bright_max, "value": brightness },
        "auto": auto_label(args::bool(a, "auto_on")),
        "volume": { "max": vol_max, "value": volume },
        "torch": {
            "max": torch_max,
            "value": torch_value,
            "note": note,
            // Brightness levels: the flashlight follows the slider while dragging.
            "levels": sdk >= SDK_TORCH_LEVELS && torch_max > 1,
        },
        "height_dp": card_height_dp("sliders", 0),
    })
}

/// Slider position for the flashlight: 0 when off, else its current strength
/// (when the phone reports one) or full.
fn torch_value(on: bool, strength: Option<i64>, max: i64) -> i64 {
    if !on {
        return 0;
    }
    match strength {
        Some(s) if s >= 0 => s.clamp(1, max.max(1)),
        _ => max,
    }
}

/// The phone's top brightness setting value: `brightness_max` when it is
/// sensible (at most 65535), else 255.
fn brightness_max(a: &Value) -> i64 {
    match args::i64(a, "brightness_max", BRIGHTNESS_MAX) {
        m if m < BRIGHTNESS_MIN => BRIGHTNESS_MAX,
        m => m.min(BRIGHTNESS_MAX_LIMIT),
    }
}

/// The user moved the brightness slider. A set level is ignored while
/// adaptive brightness is on, so that is switched off first; 0 would turn
/// some screens fully black, so the lowest level is 1.
fn brightness_change(a: &Value) -> Value {
    let level = args::i64(a, "value", 0).clamp(BRIGHTNESS_MIN, brightness_max(a));
    json!({ "level": level, "switch_to_manual": args::bool(a, "auto_on") })
}

/// The camera whose flash is the flashlight: a back camera first, then the
/// one with the most brightness levels (phones can report levels on only one).
fn torch_camera(a: &Value) -> Value {
    let cams = a.get("cameras").and_then(Value::as_array);
    let mut best: Option<(&str, i64, bool)> = None;
    for c in cams.into_iter().flatten() {
        if !args::bool(c, "flash") {
            continue;
        }
        let Some(id) = c.get("id").and_then(Value::as_str) else {
            continue;
        };
        let back = args::bool(c, "back");
        let levels = args::i64(c, "levels", 1).max(1);
        let better = match best {
            None => true,
            Some((_, bl, bb)) => (back && !bb) || (back == bb && levels > bl),
        };
        if better {
            best = Some((id, levels, back));
        }
    }
    best.map_or(Value::Null, |(id, _, _)| json!(id))
}

/// How to set the flashlight to `level`: "off", "strength" (with `level`,
/// capped at the max) or plain "on" for phones without levels.
fn torch_level(a: &Value) -> Value {
    let level = args::i64(a, "level", 0);
    let max = args::i64(a, "max", 1);
    let sdk = args::i64(a, "sdk", 0);
    if level <= 0 {
        json!({ "mode": "off", "level": 0 })
    } else if sdk >= SDK_TORCH_LEVELS && max > 1 {
        json!({ "mode": "strength", "level": level.min(max) })
    } else {
        json!({ "mode": "on", "level": 1 })
    }
}

/// The flashlight slider moved. While dragging, brightness changes live only
/// when the phone has levels; on release the final value always applies.
fn torch_change(a: &Value) -> Value {
    let max = args::i64(a, "max", 1);
    let released = args::bool(a, "released");
    if !released && max <= 1 {
        return json!({ "mode": "none", "level": 0 });
    }
    torch_level(
        &json!({ "level": args::i64(a, "value", 0), "max": max, "sdk": args::i64(a, "sdk", 0) }),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(op: &str, a: Value) -> Value {
        handle(op, &a).unwrap()
    }

    #[test]
    fn lists() {
        assert_eq!(split_list(""), Vec::<String>::new());
        assert_eq!(split_list(" a, b,,a ,c"), vec!["a", "b", "c"]);
        assert_eq!(
            call("split_list", json!({"csv": ",x"}))["items"],
            json!(["x"])
        );
        assert_eq!(call("split_list", json!({}))["items"], json!([]));
    }

    #[test]
    fn favourites_cleanup() {
        let r = call(
            "favorites",
            json!({"csv": "a,b,a, c ,gone,d,e,f,g,h,i", "installed": ["a","b","c","d","e","f","g","h","i"]}),
        );
        assert_eq!(r["apps"], json!(["a", "b", "c", "d", "e", "f", "g", "h"]));
        assert_eq!(r["count"], 8);
        assert_eq!(r["csv"], "a,b,c,d,e,f,g,h");
        assert_eq!(r["height_dp"], 30 + 2 * 68);
        // Without an installed list: just parsed and capped.
        let r = call("favorites", json!({"csv": "x,,x"}));
        assert_eq!(r["apps"], json!(["x"]));
        assert_eq!(r["summary"], "1 app");
        let r = call("favorites", json!({"csv": ""}));
        assert_eq!(r["summary"], "None");
        assert_eq!(r["height_dp"], 98);
        let r = call("favorites", json!({"csv": "a,b,c", "installed": ["c"]}));
        assert_eq!(r["apps"], json!(["c"]));
        let r = call("favorites", json!({"csv": "a,b,c"}));
        assert_eq!(r["summary"], "3 apps");
    }

    #[test]
    fn card_heights() {
        assert_eq!(card_height_dp("apps", 0), 98);
        assert_eq!(card_height_dp("apps", 4), 98);
        assert_eq!(card_height_dp("apps", 5), 166);
        assert_eq!(card_height_dp("apps", 50), 166);
        assert_eq!(card_height_dp("sliders", 3), 215);
        assert_eq!(
            call("card_height", json!({"card": "apps", "count": 1}))["height_dp"],
            98
        );
    }

    #[test]
    fn sliders_card_model() {
        let r = call(
            "sliders_card",
            json!({"brightness": 300, "auto_on": true, "volume": 9, "volume_max": 15, "torch_max": 1, "sdk": 30}),
        );
        assert_eq!(r["brightness"], json!({"min": 1, "max": 255, "value": 255}));
        assert_eq!(r["auto"], json!({"on": true, "label": "AUTO ON"}));
        assert_eq!(r["volume"], json!({"max": 15, "value": 9}));
        assert_eq!(
            r["torch"]["note"],
            "On/off only. Brightness levels need Android 13+"
        );
        assert_eq!(r["torch"]["value"], 0);
        assert_eq!(r["torch"]["levels"], false);
        let r = call(
            "sliders_card",
            json!({"torch_max": 1, "sdk": 33, "torch_on": true}),
        );
        assert_eq!(
            r["torch"]["note"],
            "On/off only. This phone doesn't offer brightness levels to apps"
        );
        assert_eq!(r["torch"]["value"], 1);
        let r = call(
            "sliders_card",
            json!({"torch_max": 5, "sdk": 34, "torch_on": true, "torch_strength": 3}),
        );
        assert_eq!(r["torch"]["note"], "5 levels");
        assert_eq!(r["torch"]["value"], 3);
        assert_eq!(r["torch"]["levels"], true);
        // Levels reported but Android too old: on/off only.
        let r = call("sliders_card", json!({"torch_max": 5, "sdk": 32}));
        assert_eq!(r["torch"]["levels"], false);
        let r = call(
            "sliders_card",
            json!({"torch_max": 5, "torch_on": true, "torch_strength": 0}),
        );
        assert_eq!(r["torch"]["value"], 1);
        let r = call("sliders_card", json!({"torch_max": 5, "torch_on": true}));
        assert_eq!(r["torch"]["value"], 5);
        assert_eq!(call("sliders_card", json!({}))["brightness"]["value"], 128);
    }

    #[test]
    fn brightness_uses_the_phone_max() {
        // Phones with a finer brightness scale (e.g. 0..2047).
        let r = call(
            "sliders_card",
            json!({"brightness": 1500, "brightness_max": 2047}),
        );
        assert_eq!(
            r["brightness"],
            json!({"min": 1, "max": 2047, "value": 1500})
        );
        let r = call(
            "sliders_card",
            json!({"brightness": 5000, "brightness_max": 4095}),
        );
        assert_eq!(r["brightness"]["value"], 4095);
        // Missing, zero, negative or silly values: 255, or capped at 65535.
        for (max, want) in [
            (json!(null), 255),
            (json!(0), 255),
            (json!(-3), 255),
            (json!("x"), 255),
            (json!(1), 1),
            (json!(100_000), 65535),
        ] {
            let r = call(
                "sliders_card",
                json!({"brightness": 128, "brightness_max": max}),
            );
            assert_eq!(r["brightness"]["max"], want);
        }
        assert_eq!(
            call(
                "brightness_change",
                json!({"value": 3000, "brightness_max": 2047})
            )["level"],
            2047
        );
        assert_eq!(
            call(
                "brightness_change",
                json!({"value": 1800, "brightness_max": 2047})
            )["level"],
            1800
        );
        assert_eq!(
            call(
                "brightness_change",
                json!({"value": 0, "brightness_max": 2047})
            )["level"],
            1
        );
        assert_eq!(
            call(
                "brightness_change",
                json!({"value": 999, "brightness_max": 0})
            )["level"],
            255
        );
    }

    #[test]
    fn brightness_and_volume() {
        assert_eq!(
            call("brightness_change", json!({"value": 0, "auto_on": true})),
            json!({"level": 1, "switch_to_manual": true})
        );
        assert_eq!(
            call("brightness_change", json!({"value": 200}))["switch_to_manual"],
            false
        );
        assert_eq!(
            call("brightness_change", json!({"value": 999}))["level"],
            255
        );
        assert_eq!(
            call("auto_brightness", json!({"on": false}))["label"],
            "AUTO OFF"
        );
        assert_eq!(
            call("volume_change", json!({"value": 20, "max": 15}))["level"],
            15
        );
        assert_eq!(
            call("volume_change", json!({"value": -2, "max": 15}))["level"],
            0
        );
    }

    #[test]
    fn torch_camera_choice() {
        let cams = json!({"cameras": [
            {"id": "1", "flash": true, "back": false, "levels": 10},
            {"id": "0", "flash": true, "back": true, "levels": 1},
            {"id": "2", "flash": true, "back": true, "levels": 5},
            {"id": "3", "flash": false, "back": true, "levels": 50}
        ]});
        assert_eq!(call("torch_camera", cams)["id"], "2");
        let front_only = json!({"cameras": [{"id": "1", "flash": true, "back": false}]});
        assert_eq!(call("torch_camera", front_only)["id"], "1");
        assert!(call("torch_camera", json!({"cameras": []}))["id"].is_null());
        assert!(call("torch_camera", json!({}))["id"].is_null());
        // Equal back cameras: the first one stays.
        let same = json!({"cameras": [{"id": "a", "flash": true, "back": true}, {"id": "b", "flash": true, "back": true}]});
        assert_eq!(call("torch_camera", same)["id"], "a");
    }

    #[test]
    fn torch_levels() {
        assert_eq!(
            call("torch_level", json!({"level": 0, "max": 5, "sdk": 33}))["mode"],
            "off"
        );
        assert_eq!(
            call("torch_level", json!({"level": 9, "max": 5, "sdk": 33})),
            json!({"mode": "strength", "level": 5})
        );
        assert_eq!(
            call("torch_level", json!({"level": 3, "max": 5, "sdk": 32}))["mode"],
            "on"
        );
        assert_eq!(
            call("torch_level", json!({"level": 1, "max": 1, "sdk": 34}))["mode"],
            "on"
        );
        // Dragging an on/off slider does nothing until release.
        assert_eq!(
            call("torch_change", json!({"value": 1, "max": 1, "sdk": 34}))["mode"],
            "none"
        );
        assert_eq!(
            call(
                "torch_change",
                json!({"value": 1, "max": 1, "released": true})
            )["mode"],
            "on"
        );
        assert_eq!(
            call(
                "torch_change",
                json!({"value": 0, "max": 1, "released": true})
            )["mode"],
            "off"
        );
        assert_eq!(
            call("torch_change", json!({"value": 2, "max": 4, "sdk": 33}))["mode"],
            "strength"
        );
    }

    /// Java applies the card's limits itself while dragging: they must give the
    /// same answers as the per-change operations.
    #[test]
    fn card_limits_match_slider_rules() {
        for (max, sdk) in [(1, 30), (1, 34), (5, 33), (5, 34)] {
            let card = call(
                "sliders_card",
                json!({"torch_max": max, "sdk": sdk, "volume_max": 15}),
            );
            let levels = card["torch"]["levels"].as_bool().unwrap();
            for value in 0..=max {
                let live = call(
                    "torch_change",
                    json!({"value": value, "max": max, "sdk": sdk}),
                );
                let want = match (levels, value) {
                    (false, _) => json!({"mode": "none", "level": 0}),
                    (true, 0) => json!({"mode": "off", "level": 0}),
                    (true, v) => json!({"mode": "strength", "level": v}),
                };
                assert_eq!(live, want, "max {max} sdk {sdk} value {value}");
            }
        }
        let card = call("sliders_card", json!({"volume_max": 15}));
        let (lo, hi) = (
            card["brightness"]["min"].as_i64().unwrap(),
            card["brightness"]["max"].as_i64().unwrap(),
        );
        for value in [-5, 0, 1, 128, 255, 300] {
            let r = call("brightness_change", json!({"value": value}));
            assert_eq!(r["level"], value.clamp(lo, hi), "brightness {value}");
        }
        let vmax = card["volume"]["max"].as_i64().unwrap();
        for value in [-1, 0, 7, 15, 20] {
            let r = call("volume_change", json!({"value": value, "max": vmax}));
            assert_eq!(r["level"], value.clamp(0, vmax), "volume {value}");
        }
    }
}

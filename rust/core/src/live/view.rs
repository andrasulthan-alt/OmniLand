//! How the live activity looks, which one is shown, and when the island moves.

use super::detect::{TYPE_CALL, TYPE_HOTSPOT, TYPE_NAV, TYPE_PROGRESS, TYPE_TIMER};
use super::words;
use crate::{args, format};
use serde_json::{json, Value};

/// Button colours (Java ARGB ints): Nothing style, white for "answer", the one red
/// for "decline / hang up", a quiet grey for speaker / mute.
pub const WHITE: u32 = 0xFFFF_FFFF;
pub const BLACK: u32 = 0xFF00_0000;
pub const RED: u32 = 0xFFD7_1921;
pub const GREY: u32 = 0xFF3A_3A3A;

/// How long the island takes to collapse before it can leave (ms).
pub const ANIMATION_MS: i64 = 850;

fn jint(c: u32) -> i64 {
    c as i32 as i64
}

/// Lower is more important: call > navigation > timer > progress > the rest.
pub fn priority(kind: &str) -> i64 {
    match kind {
        TYPE_CALL => 0,
        TYPE_NAV => 1,
        TYPE_TIMER => 2,
        TYPE_PROGRESS => 3,
        _ => 4,
    }
}

/// Index of the activity to show: the most important, the newest on ties
/// (items are newest first).
pub fn pick(items: &[Value]) -> Option<usize> {
    let mut best: Option<(usize, i64)> = None;
    for (i, it) in items.iter().enumerate() {
        let p = priority(args::str(it, "type"));
        let better = match best {
            None => true,
            Some((_, b)) => p < b,
        };
        if better {
            best = Some((i, p));
        }
    }
    best.map(|(i, _)| i)
}

fn is_ringing(it: &Value) -> bool {
    args::str(it, "type") == TYPE_CALL && args::bool(it, "incoming")
}

/// `live.refresh`: what the plugin does after its list changed.
pub fn refresh(a: &Value) -> Value {
    let items = a
        .get("items")
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default();
    let queued = args::bool(a, "queued");
    let expanded = args::bool(a, "expanded");
    let bound = args::bool(a, "bound");
    // The activity shown before this change: `previous` (or the plain flag).
    let was_ringing = args::bool(a, "was_incoming") || a.get("previous").is_some_and(is_ringing);
    let mut out = json!({
        "current": -1, "enqueue": false, "promote": false, "update": false,
        "expand": false, "collapse": false, "resize": false,
        "dequeue": false, "dequeue_delay_ms": 0,
    });
    let Some(i) = pick(&items) else {
        if queued {
            out["dequeue"] = json!(true);
            if expanded {
                out["collapse"] = json!(true);
                out["dequeue_delay_ms"] = json!(ANIMATION_MS);
            }
        }
        return out;
    };
    let ringing = is_ringing(&items[i]);
    out["current"] = json!(i);
    out["update"] = json!(true);
    if !queued {
        out["enqueue"] = json!(true);
    } else if ringing && !was_ringing {
        // An incoming call always takes over the island, even if music was put in front.
        out["promote"] = json!(true);
    }
    if ringing && !expanded && bound {
        out["expand"] = json!(true);
    } else if was_ringing && !ringing && expanded {
        // Call was answered: go back to the small island with the call timer.
        out["collapse"] = json!(true);
    } else if expanded {
        out["resize"] = json!(true);
    }
    out
}

/// `live.find`: index of the same notification (by key; by id and package when a
/// key is missing), or -1.
pub fn find(a: &Value) -> i64 {
    let key = args::opt_str(a, "key");
    let pkg = args::opt_str(a, "package");
    let id = args::i64(a, "id", 0);
    let items = a
        .get("items")
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default();
    items
        .iter()
        .position(|it| match (args::opt_str(it, "key"), key) {
            (Some(k), Some(key)) => k == key,
            _ => {
                args::i64(it, "id", 0) == id && pkg.map_or(true, |p| p == args::str(it, "package"))
            }
        })
        .map_or(-1, |i| i as i64)
}

fn is_unit_char(c: char) -> bool {
    c.is_alphanumeric() || c == '_'
}

/// Reads ASCII digits from `chars[i..]`; returns the end index.
fn digits(chars: &[char], i: usize) -> usize {
    let mut j = i;
    while j < chars.len() && chars[j].is_ascii_digit() {
        j += 1;
    }
    j
}

fn skip_space(chars: &[char], i: usize) -> usize {
    let mut j = i;
    while j < chars.len() && chars[j].is_whitespace() {
        j += 1;
    }
    j
}

fn starts_with_ci(chars: &[char], i: usize, word: &str) -> bool {
    let w: Vec<char> = word.chars().collect();
    i + w.len() <= chars.len()
        && chars[i..i + w.len()]
            .iter()
            .zip(&w)
            .all(|(a, b)| a.to_ascii_lowercase() == *b)
}

/// Leading distance such as "200 m" or "1.2 km" in a navigation instruction
/// (navigation parsing after Smart Island, GPL-3.0). Narrow and no-break spaces
/// count as spaces, as Google Maps uses them.
pub fn distance(text: &str) -> Option<String> {
    const UNITS: [&str; 8] = ["km", "m", "mi", "ft", "meters", "meter", "miles", "mile"];
    let chars: Vec<char> = text.chars().collect();
    for start in 0..chars.len() {
        if !chars[start].is_ascii_digit() {
            continue;
        }
        let int_end = digits(&chars, start);
        let mut ends = Vec::with_capacity(2);
        if int_end + 1 < chars.len()
            && matches!(chars[int_end], '.' | ',')
            && chars[int_end + 1].is_ascii_digit()
        {
            ends.push(digits(&chars, int_end + 1));
        }
        ends.push(int_end);
        for num_end in ends {
            let u = skip_space(&chars, num_end);
            for unit in UNITS {
                let end = u + unit.len();
                if starts_with_ci(&chars, u, unit)
                    && !chars.get(end).is_some_and(|c| is_unit_char(*c))
                {
                    return Some(chars[start..end].iter().collect());
                }
            }
        }
    }
    None
}

/// Number of connected hotspot devices ("2 devices connected"), if mentioned.
pub fn devices(text: &str) -> Option<u64> {
    let chars: Vec<char> = text.chars().collect();
    for start in 0..chars.len() {
        if !chars[start].is_ascii_digit() || (start > 0 && chars[start - 1].is_ascii_digit()) {
            continue;
        }
        let end = digits(&chars, start);
        let w = skip_space(&chars, end);
        if ["device", "connected", "client"]
            .iter()
            .any(|word| starts_with_ci(&chars, w, word))
        {
            return chars[start..end].iter().collect::<String>().parse().ok();
        }
    }
    None
}

/// The short text in the small island when no live clock runs.
pub fn short_label(a: &Value, title: &str) -> String {
    let kind = args::str(a, "type");
    let text = args::str(a, "text");
    match kind {
        TYPE_PROGRESS => {
            let max = args::i64(a, "progress_max", 0);
            if args::bool(a, "indeterminate") || max <= 0 {
                "\u{2022}\u{2022}\u{2022}".to_owned()
            } else {
                format::percent(args::i64(a, "progress", 0), max)
            }
        }
        TYPE_CALL => title.to_owned(),
        TYPE_NAV => distance(title).unwrap_or_else(|| title.to_owned()),
        TYPE_HOTSPOT => match devices(&format!("{title} {text}")) {
            Some(1) => "1 device".to_owned(),
            Some(n) => format!("{n} devices"),
            None => "On".to_owned(),
        },
        // Timer from an app that doesn't expose a live clock: the time its own view
        // shows (e.g. a paused Samsung Clock timer), else its text.
        _ => {
            let time = args::str(a, "time_text");
            if !time.is_empty() {
                time.to_owned()
            } else if !text.is_empty() {
                text.to_owned()
            } else {
                title.to_owned()
            }
        }
    }
}

/// Colours of one call button: `(background, text)`.
pub fn button_colors(label: &str) -> (u32, u32, bool) {
    if words::is_positive(label) {
        (WHITE, BLACK, true)
    } else if words::is_call_toggle(label) && !words::is_end(label) {
        (GREY, WHITE, false)
    } else {
        (RED, WHITE, false)
    }
}

/// `live.view`: everything `updateViews` draws for the current activity.
pub fn view(a: &Value) -> Value {
    let kind = args::str(a, "type");
    let is_call = kind == TYPE_CALL;
    let incoming = args::bool(a, "incoming");
    let mut title = args::str(a, "title").trim().to_owned();
    if title.is_empty() {
        // Clock apps draw their own view and leave the title empty: name the app instead.
        title = args::str(a, "app_label").trim().to_owned();
    }
    let text = args::str(a, "text");
    let sub = args::str(a, "subtext");
    let body = match (text.is_empty(), sub.is_empty()) {
        (_, true) => text.to_owned(),
        (true, false) => sub.to_owned(),
        (false, false) => format!("{text}\n{sub}"),
    };
    // Live time for ongoing calls, timers and stopwatches.
    let show_time = args::bool(a, "chrono") && !(is_call && incoming);
    let now = args::i64(a, "now", 0);
    let base = args::i64(a, "elapsed", 0) + (args::i64(a, "when", now) - now);
    let max = args::i64(a, "progress_max", 0);
    let labels = args::strs(a, "actions");
    let buttons: Vec<Value> = if is_call {
        labels
            .iter()
            .take(2)
            .enumerate()
            .map(|(i, l)| {
                let (bg, fg, positive) = button_colors(l);
                json!({ "index": i, "text": l.to_uppercase(), "bg": jint(bg), "fg": jint(fg), "positive": positive })
            })
            .collect()
    } else {
        Vec::new()
    };
    let nav_art = kind == TYPE_NAV && args::bool(a, "has_large");
    let icon = if nav_art {
        "large" // the maneuver arrow is the important icon
    } else if args::bool(a, "has_small") {
        "small"
    } else {
        "app"
    };
    let panel_icon = if nav_art {
        "large"
    } else if args::bool(a, "has_app") {
        "app"
    } else {
        "small"
    };
    let mut panel_dp = 84;
    if kind == TYPE_PROGRESS {
        panel_dp += 24;
    }
    if !sub.is_empty() {
        panel_dp += 20;
    }
    if is_call && !labels.is_empty() {
        panel_dp += 60;
    }
    json!({
        "title": title,
        "body": body,
        "show_time": show_time,
        "base": base,
        "countdown": args::bool(a, "countdown"),
        "short_text": if show_time { String::new() } else { short_label(a, &title) },
        "progress": {
            "visible": kind == TYPE_PROGRESS,
            "indeterminate": args::bool(a, "indeterminate") || max <= 0,
            "max": max,
            "value": args::i64(a, "progress", 0),
        },
        "buttons": buttons,
        "icon": icon,
        "icon_tint": icon == "small",
        "panel_icon": panel_icon,
        "panel_dp": panel_dp,
        // Keep an incoming call open until it's answered or declined; a tap expands it.
        "sticky": is_call && incoming,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn priority_and_pick() {
        let items = json!([{"type":"progress"},{"type":"timer"},{"type":"call"},{"type":"nav"},{"type":"call"}]);
        assert_eq!(pick(items.as_array().unwrap()), Some(2));
        let items = json!([{"type":"hotspot"},{"type":"progress"}]);
        assert_eq!(pick(items.as_array().unwrap()), Some(1));
        let items = json!([{"type":"hotspot"},{"type":"weird"}]);
        assert_eq!(pick(items.as_array().unwrap()), Some(0));
        assert_eq!(pick(&[]), None);
    }

    #[test]
    fn refresh_first_item_enqueues() {
        let v = refresh(&json!({"items":[{"type":"timer"}]}));
        assert_eq!(v["current"], 0);
        assert_eq!(v["enqueue"], true);
        assert_eq!(v["promote"], false);
        assert_eq!(v["update"], true);
    }

    #[test]
    fn refresh_ringing_call_takes_over_and_expands() {
        let v = refresh(
            &json!({"items":[{"type":"call","incoming":true},{"type":"timer"}],"queued":true,"bound":true}),
        );
        assert_eq!(v["current"], 0);
        assert_eq!(v["promote"], true);
        assert_eq!(v["expand"], true);
        let v = refresh(
            &json!({"items":[{"type":"call","incoming":true}],"queued":true,"previous":{"type":"call","incoming":true}}),
        );
        assert_eq!(v["promote"], false);
        // Already ringing: no second promote.
        let v = refresh(
            &json!({"items":[{"type":"call","incoming":true}],"queued":true,"bound":true,"was_incoming":true}),
        );
        assert_eq!(v["promote"], false);
        assert_eq!(v["expand"], true);
        // Not bound yet: expands on bind instead.
        let v = refresh(&json!({"items":[{"type":"call","incoming":true}],"queued":true}));
        assert_eq!(v["expand"], false);
    }

    #[test]
    fn refresh_answered_call_collapses() {
        let v = refresh(
            &json!({"items":[{"type":"call","incoming":false}],"queued":true,"expanded":true,"was_incoming":true,"bound":true}),
        );
        assert_eq!(v["collapse"], true);
        assert_eq!(v["resize"], false);
        let v = refresh(
            &json!({"items":[{"type":"progress"}],"queued":true,"expanded":true,"bound":true}),
        );
        assert_eq!(v["resize"], true);
    }

    #[test]
    fn refresh_empty_leaves() {
        let v = refresh(&json!({"items":[],"queued":true,"expanded":true}));
        assert_eq!(v["current"], -1);
        assert_eq!(v["collapse"], true);
        assert_eq!(v["dequeue"], true);
        assert_eq!(v["dequeue_delay_ms"], ANIMATION_MS);
        let v = refresh(&json!({"items":[],"queued":true}));
        assert_eq!(v["dequeue"], true);
        assert_eq!(v["dequeue_delay_ms"], 0);
        let v = refresh(&json!({"items":[]}));
        assert_eq!(v["dequeue"], false);
        assert_eq!(v["update"], false);
    }

    #[test]
    fn find_by_key_then_id() {
        let items = json!([{"key":"0|com.whatsapp|1|null|1","package":"com.whatsapp","id":1},{"key":null,"package":"b","id":7}]);
        let f =
            |k: Value, p: &str, id: i64| find(&json!({"key":k,"package":p,"id":id,"items":items}));
        // Same id, other key: a WhatsApp call and a message clash on ids.
        assert_eq!(f(json!("0|com.whatsapp|1|null|2"), "com.whatsapp", 1), -1);
        assert_eq!(f(json!("0|com.whatsapp|1|null|1"), "x", 99), 0);
        assert_eq!(f(Value::Null, "b", 7), 1);
        assert_eq!(f(Value::Null, "c", 7), -1);
        assert_eq!(find(&json!({"id":7,"items":items})), 1);
        assert_eq!(find(&json!({})), -1);
    }

    #[test]
    fn distances() {
        assert_eq!(distance("In 200 m, turn right").as_deref(), Some("200 m"));
        assert_eq!(distance("1.2 km then left").as_deref(), Some("1.2 km"));
        assert_eq!(distance("1,5 km").as_deref(), Some("1,5 km"));
        assert_eq!(distance("In 500 ft").as_deref(), Some("500 ft"));
        assert_eq!(distance("In 2 miles").as_deref(), Some("2 miles"));
        assert_eq!(distance("In 2 Mi").as_deref(), Some("2 Mi"));
        assert_eq!(distance("400 meters").as_deref(), Some("400 meters"));
        assert_eq!(distance("Exit 3 in 400m").as_deref(), Some("400m"));
        assert_eq!(distance("In 200\u{a0}m").as_deref(), Some("200\u{a0}m"));
        assert_eq!(distance("In 200 min"), None);
        assert_eq!(distance("Head north"), None);
        assert_eq!(distance(""), None);
    }

    #[test]
    fn device_counts() {
        assert_eq!(devices("Hotspot on 2 devices connected"), Some(2));
        assert_eq!(devices("12 connected"), Some(12));
        assert_eq!(devices("1 Device"), Some(1));
        assert_eq!(devices("Hotspot on"), None);
    }

    #[test]
    fn short_labels() {
        let s = |a: Value| short_label(&a, args::str(&a, "title"));
        assert_eq!(
            s(json!({"type":"progress","progress":42,"progress_max":100})),
            "42%"
        );
        assert_eq!(
            s(json!({"type":"progress","indeterminate":true,"progress_max":100})),
            "•••"
        );
        assert_eq!(s(json!({"type":"progress"})), "•••");
        assert_eq!(s(json!({"type":"call","title":"Alice"})), "Alice");
        assert_eq!(
            s(json!({"type":"nav","title":"In 200 m, turn right"})),
            "200 m"
        );
        assert_eq!(s(json!({"type":"nav","title":"Head north"})), "Head north");
        assert_eq!(
            s(json!({"type":"hotspot","title":"Hotspot on","text":"1 device connected"})),
            "1 device"
        );
        assert_eq!(
            s(json!({"type":"hotspot","title":"Hotspot on","text":"3 devices"})),
            "3 devices"
        );
        assert_eq!(s(json!({"type":"hotspot","title":"Hotspot on"})), "On");
        assert_eq!(
            s(json!({"type":"timer","title":"Timer","text":"5 min","time_text":"04:59"})),
            "04:59"
        );
        assert_eq!(
            s(json!({"type":"timer","title":"Timer","text":"5 min"})),
            "5 min"
        );
        assert_eq!(s(json!({"type":"timer","title":"Timer"})), "Timer");
    }

    #[test]
    fn colours() {
        assert_eq!(button_colors("Answer"), (WHITE, BLACK, true));
        assert_eq!(button_colors("Decline"), (RED, WHITE, false));
        assert_eq!(button_colors("Hang up"), (RED, WHITE, false));
        assert_eq!(button_colors("Mute"), (GREY, WHITE, false));
        assert_eq!(button_colors("Speaker"), (GREY, WHITE, false));
        assert_eq!(jint(RED), -2_680_543);
        assert_eq!(jint(WHITE), -1);
    }

    #[test]
    fn view_incoming_call() {
        let v = view(&json!({
            "type":"call","incoming":true,"title":"Alice","chrono":false,"actions":["Decline","Answer"],
            "has_small":true,"has_app":true
        }));
        assert_eq!(v["show_time"], false);
        assert_eq!(v["short_text"], "Alice");
        assert_eq!(v["sticky"], true);
        assert_eq!(v["panel_dp"], 84 + 60);
        assert_eq!(v["buttons"][0]["text"], "DECLINE");
        assert_eq!(v["buttons"][0]["bg"], jint(RED));
        assert_eq!(v["buttons"][1]["text"], "ANSWER");
        assert_eq!(v["buttons"][1]["positive"], true);
        assert_eq!(v["icon"], "small");
        assert_eq!(v["icon_tint"], true);
        assert_eq!(v["panel_icon"], "app");
    }

    #[test]
    fn view_ongoing_call_shows_timer() {
        let v = view(
            &json!({"type":"call","incoming":false,"chrono":true,"when":1_000,"now":11_000,"elapsed":500_000,"actions":["Hang up"]}),
        );
        assert_eq!(v["show_time"], true);
        assert_eq!(v["base"], 490_000);
        assert_eq!(v["short_text"], "");
        assert_eq!(v["sticky"], false);
        assert_eq!(v["icon"], "app");
        assert_eq!(v["panel_icon"], "small");
    }

    #[test]
    fn view_progress_and_nav() {
        let v = view(
            &json!({"type":"progress","title":"file.zip","text":"Downloading","progress":5,"progress_max":10,"subtext":"2 MB/s"}),
        );
        assert_eq!(v["body"], "Downloading\n2 MB/s");
        assert_eq!(
            v["progress"],
            json!({"visible":true,"indeterminate":false,"max":10,"value":5})
        );
        assert_eq!(v["short_text"], "50%");
        assert_eq!(v["panel_dp"], 84 + 24 + 20);
        assert_eq!(v["buttons"], json!([]));
        let v = view(
            &json!({"type":"nav","title":"In 200 m, turn right","subtext":"12 min","has_large":true,"has_small":true}),
        );
        assert_eq!(v["icon"], "large");
        assert_eq!(v["icon_tint"], false);
        assert_eq!(v["panel_icon"], "large");
        assert_eq!(v["body"], "12 min");
        assert_eq!(v["progress"]["visible"], false);
        // Buttons only for calls.
        let v = view(&json!({"type":"timer","actions":["Pause"]}));
        assert_eq!(v["buttons"], json!([]));
    }

    #[test]
    fn view_title_falls_back_to_app_name() {
        let v = view(&json!({"type":"timer","title":"","app_label":"Clock","time_text":"04:59"}));
        assert_eq!(v["title"], "Clock");
        assert_eq!(v["short_text"], "04:59");
        let v = view(&json!({"type":"timer","title":"","app_label":"Clock"}));
        assert_eq!(v["short_text"], "Clock");
    }
}

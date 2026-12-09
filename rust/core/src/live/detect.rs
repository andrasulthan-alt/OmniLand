//! Which notifications are live activities, and what the island needs from them.

use super::words;
use crate::{args, format};
use serde_json::{json, Value};

pub const TYPE_CALL: &str = "call";
pub const TYPE_TIMER: &str = "timer";
pub const TYPE_PROGRESS: &str = "progress";
pub const TYPE_NAV: &str = "nav";
pub const TYPE_HOTSPOT: &str = "hotspot";

/// `Notification.FLAG_ONGOING_EVENT`.
pub const FLAG_ONGOING_EVENT: i64 = 0x2;

/// Clock apps whose ongoing notifications are timers/stopwatches. Any other package
/// with "clock" in its name counts too (see [`is_clock_app`]), so this list is for
/// the ones whose name doesn't say so.
pub const CLOCK_APPS: &[&str] = &[
    "com.sec.android.app.clockpackage", // Samsung
    "com.google.android.deskclock",     // Google (Pixel, Nothing, Motorola, Pixel-based ROMs)
    "com.android.deskclock",            // AOSP, LineageOS, Xiaomi, Huawei and many others
    "com.coloros.alarmclock",           // OPPO, realme, OnePlus (ColorOS / OxygenOS 12+)
    "com.oneplus.deskclock",            // older OnePlus
    "com.huawei.deskclock",
    "com.hihonor.deskclock",      // Honor
    "com.android.BBKClock",       // vivo, iQOO
    "com.miui.clock",             // Xiaomi, Redmi, POCO
    "com.transsion.deskclock",    // Infinix, Tecno, itel
    "com.asus.deskclock",         // ASUS
    "com.lge.clock",              // LG
    "com.htc.android.worldclock", // HTC
    "com.sonyericsson.organizer", // Sony
    "com.zte.deskclock",          // ZTE, nubia
    "com.lenovo.deskclock",       // Lenovo
    "com.nothing.deskclock",
    "com.best.deskclock",          // Clock by BlackyHawky
    "org.fossify.clock",           // Fossify Clock
    "com.simplemobiletools.clock", // Simple Clock
];

/// A clock app: one of [`CLOCK_APPS`] or any package with "clock" in its name
/// (deskclock, alarmclock, BBKClock, worldclock, ...).
pub fn is_clock_app(pkg: &str) -> bool {
    CLOCK_APPS.contains(&pkg) || pkg.to_ascii_lowercase().contains("clock")
}

/// Phone apps that show calls. Most post calls with the "call" category, but some
/// phone makers' own dialers (older Xiaomi, OPPO, vivo, Huawei builds) post a call
/// in progress as a plain ongoing notification. Any package with "incallui" or
/// "dialer" in its name counts too (see [`is_phone_app`]).
pub const PHONE_APPS: &[&str] = &[
    "com.android.phone",
    "com.android.server.telecom",
    "com.android.contacts", // Huawei, Honor, ASUS show calls from Contacts
    "com.asus.contacts",
    "com.samsung.android.incallui",
    "com.google.android.dialer",
    "com.android.dialer",
    "com.android.incallui", // Xiaomi, vivo, Transsion and others
    "com.oplus.incallui",
    "com.coloros.incallui",
    "com.huawei.incallui",
    "com.hihonor.incallui",
    "com.oneplus.dialer",
    "com.transsion.dialer",
];

pub fn is_phone_app(pkg: &str) -> bool {
    let l = pkg.to_ascii_lowercase();
    PHONE_APPS.contains(&pkg) || l.contains("incallui") || l.contains("dialer")
}

/// Navigation apps (list after Smart Island, GPL-3.0).
pub const NAV_APPS: &[&str] = &[
    "com.google.android.apps.maps",
    "com.waze",
    "com.sygic.aura",
    "com.here.app.maps",
    "com.tomtom.gplay.navapp",
    "net.osmand",
    "net.osmand.plus",
    "ru.yandex.yandexnavi",
    "ru.yandex.yandexmaps",
    "com.huawei.maps.app",
    "com.mapmyindia.maps",
    "com.autonavi.minimap",
    "com.baidu.BaiduMap",
    "com.locnall.KimGiSa",
    "com.nhn.android.nmap",
    "com.gojek.app",
    "com.grabtaxi.passenger",
];

/// System packages that post the "Hotspot on" notification.
pub const SYSTEM_APPS: &[&str] = &[
    "com.android.systemui",
    "com.android.settings",
    "com.android.networkstack.tethering",
    "com.google.android.networkstack.tethering",
    "com.android.networkstack.tethering.inprocess",
    "com.google.android.networkstack.tethering.inprocess",
    "com.samsung.android.net.wifi.wifiguider",
    "com.miui.securitycenter", // Xiaomi
    "android",
];

fn on(a: &Value, k: &str) -> bool {
    a.get(k).and_then(Value::as_bool).unwrap_or(true)
}

/// Button labels in posting order; `None` for buttons that can't be used
/// (no label or no action).
pub fn action_labels(a: &Value) -> Vec<Option<String>> {
    a.get("actions")
        .and_then(Value::as_array)
        .map(|v| {
            v.iter()
                .map(|x| {
                    x.as_str()
                        .filter(|s| !s.trim().is_empty())
                        .map(str::to_owned)
                })
                .collect()
        })
        .unwrap_or_default()
}

fn find_action(actions: &[Option<String>], test: fn(&str) -> bool) -> Option<usize> {
    actions.iter().position(|l| l.as_deref().is_some_and(test))
}

/// `live.detect`: the live activity type of a notification, or `None` for a
/// normal one (also when the plugin or that kind of activity is switched off).
pub fn detect(a: &Value) -> Option<&'static str> {
    let prefs = a.get("prefs").cloned().unwrap_or_else(|| json!({}));
    if !on(&prefs, "enabled") {
        return None;
    }
    let pkg = args::str(a, "package");
    let category = args::str(a, "category");
    let ongoing = args::i64(a, "flags", 0) & FLAG_ONGOING_EVENT != 0;
    let chrono = args::bool(a, "chrono");
    let actions = action_labels(a);
    let allow = |key: &str, t: &'static str| on(&prefs, key).then_some(t);

    if category == "call" {
        // Only real calls (ringing or ongoing). Some dialers also tag "missed call"
        // notifications as calls; those stay normal notifications. A ringing VoIP call
        // (WhatsApp, Telegram) is often neither ongoing nor full screen, but has an
        // Answer button.
        let real = ongoing
            || chrono
            || args::bool(a, "full_screen")
            || a.get("call_type").is_some_and(Value::is_number)
            || args::bool(a, "has_answer_intent")
            || find_action(&actions, words::is_answer).is_some();
        if real {
            return allow("calls", TYPE_CALL);
        }
    }
    if category.is_empty() && is_phone_app(pkg) {
        // A phone maker's dialer that leaves out the category: a call in progress is
        // ongoing with a Hang up button or a running clock, a ringing one has Answer.
        let end = find_action(&actions, words::is_end).is_some();
        let answer = find_action(&actions, words::is_answer).is_some();
        if (ongoing && (end || answer || chrono)) || (args::bool(a, "full_screen") && answer) {
            return allow("calls", TYPE_CALL);
        }
    }
    if !ongoing {
        // Google Clock (and others) post a running timer without the ongoing flag;
        // its channel or its buttons give it away. Alarms (Snooze / Dismiss) are not timers.
        if is_clock_app(pkg) && clock_activity(a, &actions) {
            return allow("timers", TYPE_TIMER);
        }
        return None;
    }
    let lower = format!("{} {}", args::str(a, "title"), args::str(a, "text")).to_lowercase();
    if (category == "navigation" || NAV_APPS.contains(&pkg))
        && !lower.contains("hotspot")
        && !lower.contains("recording")
    {
        return allow("nav", TYPE_NAV);
    }
    if SYSTEM_APPS.contains(&pkg) && (lower.contains("hotspot") || lower.contains("tethering")) {
        return allow("hotspot", TYPE_HOTSPOT);
    }
    // Listed clock apps' ongoing notifications are timers (some draw no buttons);
    // other "clock" apps need a timer's buttons or channel, so their ongoing
    // "next alarm" notices stay normal.
    if chrono || CLOCK_APPS.contains(&pkg) || (is_clock_app(pkg) && clock_activity(a, &actions)) {
        return allow("timers", TYPE_TIMER);
    }
    if args::i64(a, "progress_max", 0) > 0 || args::bool(a, "indeterminate") {
        return allow("progress", TYPE_PROGRESS);
    }
    None
}

/// A clock app's notification that is a timer or stopwatch (not an alarm).
fn clock_activity(a: &Value, actions: &[Option<String>]) -> bool {
    if find_action(actions, words::is_alarm_control).is_some() {
        return false;
    }
    let channel = args::str(a, "channel").to_lowercase();
    if channel.contains("alarm") {
        return false;
    }
    channel.contains("timer")
        || channel.contains("stopwatch")
        || find_action(actions, words::is_clock_control).is_some()
}

/// `live.build`'s ringing test: CallStyle's call type when there is one, else a
/// full-screen intent or an Answer button.
pub fn is_incoming(a: &Value, actions: &[Option<String>]) -> bool {
    match a.get("call_type").and_then(Value::as_i64) {
        Some(1) | Some(3) => return true, // incoming / screening
        Some(2) => return false,          // ongoing
        _ => {}
    }
    if args::bool(a, "chrono") {
        return false;
    }
    args::bool(a, "full_screen") || find_action(actions, words::is_answer).is_some()
}

/// Clock read from an app's own notification view: the first visible Chronometer
/// (its base and direction) and the time text it or a text view shows.
#[derive(Debug, Default, PartialEq)]
pub struct ViewClock {
    pub found: bool,
    pub base: i64,
    pub count_down: bool,
    pub text: Option<String>,
}

/// Picks the clock from the views Java inflated (big, normal, heads-up, in that
/// order). Each is `{chrono: {base, count_down, text} | null, texts: [...]}` with
/// the visible text views in drawing order. The Chronometer's own text wins when
/// it is a clock; otherwise the first text that is only a clock (Samsung Clock
/// and Google Clock draw a paused timer's time as plain text).
pub fn view_clock(a: &Value) -> Option<ViewClock> {
    let views = a.get("views").and_then(Value::as_array)?;
    for v in views {
        let mut c = ViewClock::default();
        if let Some(ch) = v.get("chrono").filter(|x| x.is_object()) {
            c.found = true;
            c.base = args::i64(ch, "base", 0);
            c.count_down = args::bool(ch, "count_down");
            c.text = format::clock_only(args::str(ch, "text"));
        }
        if c.text.is_none() {
            c.text = args::strs(v, "texts")
                .iter()
                .find_map(|t| format::clock_only(t));
        }
        if c.found || c.text.is_some() {
            return Some(c);
        }
    }
    None
}

/// One button for the island: where its action comes from and its label.
#[derive(Debug, PartialEq)]
pub struct Button {
    /// "answer", "decline" or "hang_up" (CallStyle's own intents) or "action".
    pub source: &'static str,
    /// Index into the notification's actions when `source` is "action".
    pub index: i64,
    pub label: String,
}

fn std_button(source: &'static str, label: &str) -> Button {
    Button {
        source,
        index: -1,
        label: label.to_owned(),
    }
}

/// Call buttons: CallStyle's standard intents first, otherwise the app's own
/// buttons picked by what they do (ongoing calls often list Speaker / Mute
/// before Hang up), otherwise the first two usable buttons.
pub fn call_buttons(a: &Value, actions: &[Option<String>], incoming: bool) -> Vec<Button> {
    let mut out = Vec::new();
    if incoming {
        // A screened call has "hang up" instead of "decline".
        if args::bool(a, "has_decline_intent") {
            out.push(std_button("decline", "Decline"));
        } else if args::bool(a, "has_hang_up_intent") {
            out.push(std_button("hang_up", "Decline"));
        }
        if args::bool(a, "has_answer_intent") {
            out.push(std_button("answer", "Answer"));
        }
    } else if args::bool(a, "has_hang_up_intent") {
        out.push(std_button("hang_up", "Hang up"));
    }
    if !out.is_empty() {
        return out;
    }
    let action = |i: usize| Button {
        source: "action",
        index: i as i64,
        label: actions[i].clone().unwrap_or_default(),
    };
    let end = find_action(actions, words::is_end);
    let answer = if incoming {
        find_action(actions, words::is_answer)
    } else {
        None
    };
    if let Some(e) = end.filter(|e| Some(*e) != answer) {
        out.push(action(e));
    }
    if let Some(i) = answer {
        out.push(action(i));
    }
    if out.is_empty() {
        // Nothing recognised: the first two buttons, but not Speaker / Mute while
        // other buttons exist (an unknown-language Hang up matters more).
        let usable: Vec<usize> = (0..actions.len())
            .filter(|&i| actions[i].is_some())
            .collect();
        let main: Vec<usize> = usable
            .iter()
            .copied()
            .filter(|&i| !actions[i].as_deref().is_some_and(words::is_call_toggle))
            .collect();
        let pick = if main.is_empty() { usable } else { main };
        out.extend(pick.into_iter().take(2).map(action));
    }
    out
}

/// `live.build`: everything the island shows for a live activity.
pub fn build(a: &Value) -> Value {
    let kind = args::str(a, "type");
    let actions = action_labels(a);
    let mut title = args::str(a, "title").trim().to_owned();
    let mut person_icon = false;
    if kind == TYPE_CALL {
        // CallStyle keeps the caller in a Person and may leave the title empty.
        if title.is_empty() {
            title = args::str(a, "person_name").trim().to_owned();
        }
        person_icon = !args::bool(a, "has_large_icon") && args::bool(a, "has_person_icon");
    }
    let now = args::i64(a, "now", 0);
    let mut when = args::i64(a, "when", now);
    let mut chrono = args::bool(a, "chrono");
    let mut countdown = args::bool(a, "countdown");
    let mut time_text: Option<String> = None;
    if kind == TYPE_TIMER && !chrono {
        // Samsung Clock and Google Clock draw their timer/stopwatch in their own view
        // instead of the standard fields, so the island had no time to show.
        let paused = find_action(&actions, words::is_resume).is_some();
        let vc = view_clock(a);
        time_text = vc.as_ref().and_then(|c| c.text.clone());
        if !paused {
            if let Some(c) = vc.as_ref().filter(|c| c.found) {
                chrono = true;
                countdown = c.count_down;
                when = now + (c.base - args::i64(a, "elapsed", 0));
            } else if is_clock_app(args::str(a, "package")) && when > now + 1000 {
                // A clock app's future "when" is the moment the timer ends (after Smart Island).
                chrono = true;
                countdown = true;
            }
        }
    }
    let mut out = json!({
        "title": title,
        "person_icon": person_icon,
        "when": when,
        "chrono": chrono,
        "countdown": countdown,
        "time_text": time_text,
        "incoming": false,
        "buttons": [],
    });
    if kind == TYPE_CALL {
        let incoming = is_incoming(a, &actions);
        let buttons: Vec<Value> = call_buttons(a, &actions, incoming)
            .into_iter()
            .map(|b| json!({ "source": b.source, "index": b.index, "label": b.label }))
            .collect();
        out["incoming"] = json!(incoming);
        out["buttons"] = json!(buttons);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const ONGOING: i64 = FLAG_ONGOING_EVENT;

    fn t(a: Value) -> Option<&'static str> {
        detect(&a)
    }

    #[test]
    fn clock_timer_without_ongoing_flag() {
        // Google Clock: running timer, flags 0x100 only, "Timers" channel.
        let google = json!({"package":"com.google.android.deskclock","flags":0x100,
            "channel":"Timers","actions":["Pause","Add 1 min"]});
        assert_eq!(t(google), Some(TYPE_TIMER));
        // Paused, found by its buttons alone.
        assert_eq!(
            t(json!({"package":"com.android.deskclock","actions":["Resume","Reset"]})),
            Some(TYPE_TIMER)
        );
        assert_eq!(
            t(json!({"package":"com.sec.android.app.clockpackage","actions":["Jeda","Batal"]})),
            Some(TYPE_TIMER)
        );
        assert_eq!(
            t(json!({"package":"com.google.android.deskclock","channel":"Stopwatch","actions":[]})),
            Some(TYPE_TIMER)
        );
        // Alarms are not timers, ringing or upcoming.
        assert_eq!(
            t(
                json!({"package":"com.google.android.deskclock","channel":"Firing","actions":["Snooze","Stop"]})
            ),
            None
        );
        assert_eq!(
            t(
                json!({"package":"com.google.android.deskclock","channel":"Upcoming alarms","actions":["Dismiss now"]})
            ),
            None
        );
        assert_eq!(
            t(
                json!({"package":"com.google.android.deskclock","channel":"Alarm","actions":["Pause"]})
            ),
            None
        );
        // Other apps still need the ongoing flag, and the switch still applies.
        assert_eq!(
            t(json!({"package":"com.example","actions":["Pause"]})),
            None
        );
        assert_eq!(
            t(
                json!({"package":"com.google.android.deskclock","channel":"Timers",
                "actions":["Pause"],"prefs":{"timers":false}})
            ),
            None
        );
        // A clock app's other notifications stay normal ones.
        assert_eq!(
            t(json!({"package":"com.google.android.deskclock","actions":[]})),
            None
        );
    }

    #[test]
    fn calls() {
        // Ringing VoIP call (WhatsApp): not ongoing, only an Answer button.
        assert_eq!(
            t(json!({"category":"call","package":"com.whatsapp","actions":["Decline","Answer"]})),
            Some(TYPE_CALL)
        );
        // CallStyle (Android 12+): call type present.
        assert_eq!(t(json!({"category":"call","call_type":1})), Some(TYPE_CALL));
        assert_eq!(t(json!({"category":"call","call_type":0})), Some(TYPE_CALL));
        assert_eq!(
            t(json!({"category":"call","full_screen":true})),
            Some(TYPE_CALL)
        );
        assert_eq!(t(json!({"category":"call","chrono":true})), Some(TYPE_CALL));
        assert_eq!(
            t(json!({"category":"call","flags":ONGOING})),
            Some(TYPE_CALL)
        );
        assert_eq!(
            t(json!({"category":"call","has_answer_intent":true})),
            Some(TYPE_CALL)
        );
        // Missed call: a normal notification.
        assert_eq!(
            t(json!({"category":"call","title":"Missed call","actions":["Call back","Message"]})),
            None
        );
        // Answer button with no action behind it doesn't count.
        assert_eq!(t(json!({"category":"call","actions":[null]})), None);
        // Calls switched off: stays a normal notification, never another type.
        assert_eq!(
            t(json!({"category":"call","flags":ONGOING,"chrono":true,"prefs":{"calls":false}})),
            None
        );
    }

    #[test]
    fn plugin_switched_off() {
        assert_eq!(
            t(json!({"category":"call","call_type":1,"prefs":{"enabled":false}})),
            None
        );
    }

    #[test]
    fn navigation() {
        assert_eq!(
            t(
                json!({"package":"com.google.android.apps.maps","flags":ONGOING,"title":"In 200 m, turn right"})
            ),
            Some(TYPE_NAV)
        );
        assert_eq!(
            t(json!({"package":"x","category":"navigation","flags":ONGOING})),
            Some(TYPE_NAV)
        );
        // Not ongoing: a normal notification.
        assert_eq!(
            t(json!({"package":"com.waze","title":"Traffic ahead"})),
            None
        );
        // Maps also posts "recording" style ongoing notifications.
        assert_eq!(
            t(json!({"package":"com.waze","flags":ONGOING,"title":"Recording trip"})),
            None
        );
        assert_eq!(
            t(json!({"package":"com.waze","flags":ONGOING,"prefs":{"nav":false}})),
            None
        );
    }

    #[test]
    fn hotspot() {
        let a = json!({"package":"com.android.settings","flags":ONGOING,"title":"Hotspot is on","text":"2 devices connected"});
        assert_eq!(t(a), Some(TYPE_HOTSPOT));
        let a = json!({"package":"android","flags":ONGOING,"title":"Tethering or hotspot active"});
        assert_eq!(t(a), Some(TYPE_HOTSPOT));
        let a = json!({"package":"com.example","flags":ONGOING,"title":"Hotspot is on"});
        assert_eq!(t(a), None);
        let a = json!({"package":"android","flags":ONGOING,"title":"Hotspot is on","prefs":{"hotspot":false}});
        assert_eq!(t(a), None);
    }

    #[test]
    fn timers() {
        assert_eq!(
            t(json!({"package":"com.sec.android.app.clockpackage","flags":ONGOING})),
            Some(TYPE_TIMER)
        );
        assert_eq!(
            t(json!({"package":"com.google.android.deskclock","flags":ONGOING})),
            Some(TYPE_TIMER)
        );
        assert_eq!(
            t(json!({"package":"some.app","flags":ONGOING,"chrono":true})),
            Some(TYPE_TIMER)
        );
        // An alarm that went off (not ongoing) stays a normal notification.
        assert_eq!(
            t(json!({"package":"com.google.android.deskclock","title":"Alarm"})),
            None
        );
        assert_eq!(
            t(json!({"package":"com.miui.clock","flags":ONGOING,"prefs":{"timers":false}})),
            None
        );
    }

    #[test]
    fn progress() {
        assert_eq!(
            t(json!({"package":"a","flags":ONGOING,"progress_max":100})),
            Some(TYPE_PROGRESS)
        );
        assert_eq!(
            t(json!({"package":"a","flags":ONGOING,"indeterminate":true})),
            Some(TYPE_PROGRESS)
        );
        assert_eq!(t(json!({"package":"a","progress_max":100})), None);
        assert_eq!(t(json!({"package":"a","flags":ONGOING})), None);
        assert_eq!(
            t(json!({"package":"a","flags":ONGOING,"progress_max":100,"prefs":{"progress":false}})),
            None
        );
    }

    #[test]
    fn incoming_or_ongoing() {
        let inc = |a: Value| is_incoming(&a, &action_labels(&a));
        assert!(inc(json!({"call_type":1})));
        assert!(inc(json!({"call_type":3})));
        assert!(!inc(json!({"call_type":2, "full_screen":true})));
        assert!(!inc(json!({"chrono":true, "full_screen":true})));
        assert!(inc(json!({"full_screen":true})));
        assert!(inc(json!({"actions":["Decline","Answer"]})));
        assert!(!inc(json!({"actions":["Speaker","Mute","Hang up"]})));
    }

    fn buttons(a: Value) -> Vec<(String, i64, String)> {
        let v = build(&a);
        v["buttons"]
            .as_array()
            .unwrap()
            .iter()
            .map(|b| {
                (
                    b["source"].as_str().unwrap().to_owned(),
                    b["index"].as_i64().unwrap(),
                    b["label"].as_str().unwrap().to_owned(),
                )
            })
            .collect()
    }

    fn b(s: &str, i: i64, l: &str) -> (String, i64, String) {
        (s.to_owned(), i, l.to_owned())
    }

    #[test]
    fn call_style_buttons() {
        let a = json!({"type":"call","call_type":1,"has_decline_intent":true,"has_answer_intent":true,"has_hang_up_intent":true});
        assert_eq!(
            buttons(a),
            vec![b("decline", -1, "Decline"), b("answer", -1, "Answer")]
        );
        // Screening: hang up instead of decline.
        let a =
            json!({"type":"call","call_type":3,"has_hang_up_intent":true,"has_answer_intent":true});
        assert_eq!(
            buttons(a),
            vec![b("hang_up", -1, "Decline"), b("answer", -1, "Answer")]
        );
        let a = json!({"type":"call","call_type":2,"has_hang_up_intent":true,"actions":["Speaker","Hang up"]});
        assert_eq!(buttons(a), vec![b("hang_up", -1, "Hang up")]);
    }

    #[test]
    fn app_buttons_by_meaning() {
        // Samsung Phone ongoing call: Speaker / Mute listed before End call.
        let a = json!({"type":"call","flags":ONGOING,"chrono":true,"actions":["Speaker","Mute","End call"]});
        assert_eq!(buttons(a), vec![b("action", 2, "End call")]);
        // WhatsApp ringing: Decline then Answer.
        let a = json!({"type":"call","actions":["Answer","Decline"]});
        assert_eq!(
            buttons(a),
            vec![b("action", 1, "Decline"), b("action", 0, "Answer")]
        );
        // Telegram in Indonesian.
        let a = json!({"type":"call","actions":["Tolak","Jawab"]});
        assert_eq!(
            buttons(a),
            vec![b("action", 0, "Tolak"), b("action", 1, "Jawab")]
        );
        // Ongoing: an Answer-looking button isn't used.
        let a = json!({"type":"call","chrono":true,"actions":["Accept","Hang up"]});
        assert_eq!(buttons(a), vec![b("action", 1, "Hang up")]);
        // Unknown language: first two, Speaker / Mute last.
        let a = json!({"type":"call","chrono":true,"actions":["Speaker","Mute","Xyz"]});
        assert_eq!(buttons(a), vec![b("action", 2, "Xyz")]);
        let a = json!({"type":"call","chrono":true,"actions":[null,"Foo","Bar","Baz"]});
        assert_eq!(
            buttons(a),
            vec![b("action", 1, "Foo"), b("action", 2, "Bar")]
        );
        let a = json!({"type":"call","chrono":true,"actions":["Speaker","Mute"]});
        assert_eq!(
            buttons(a),
            vec![b("action", 0, "Speaker"), b("action", 1, "Mute")]
        );
        let a = json!({"type":"call","chrono":true});
        assert_eq!(buttons(a), vec![]);
    }

    #[test]
    fn call_title_and_icon_fallback() {
        let v = build(
            &json!({"type":"call","title":"  ","person_name":"Alice","has_person_icon":true}),
        );
        assert_eq!(v["title"], "Alice");
        assert_eq!(v["person_icon"], true);
        let v = build(
            &json!({"type":"call","title":"Bob","person_name":"Alice","has_large_icon":true,"has_person_icon":true}),
        );
        assert_eq!(v["title"], "Bob");
        assert_eq!(v["person_icon"], false);
        // Only calls carry a caller.
        let v = build(&json!({"type":"timer","person_name":"Alice"}));
        assert_eq!(v["title"], "");
        assert_eq!(v["buttons"], json!([]));
    }

    #[test]
    fn samsung_clock_running_timer_from_view() {
        let a = json!({
            "type":"timer","package":"com.sec.android.app.clockpackage","now":1_000_000,"elapsed":50_000,"when":1_000_000,
            "actions":["Pause","Cancel"],
            "views":[{"chrono":{"base":110_000,"count_down":true,"text":"01:00"},"texts":["Timer","01:00"]}]
        });
        let v = build(&a);
        assert_eq!(v["chrono"], true);
        assert_eq!(v["countdown"], true);
        assert_eq!(v["when"], 1_060_000);
        assert_eq!(v["time_text"], "01:00");
    }

    #[test]
    fn samsung_clock_paused_timer_shows_text() {
        let a = json!({
            "type":"timer","package":"com.sec.android.app.clockpackage","now":1_000_000,"elapsed":50_000,"when":5_000_000,
            "actions":["Resume","Cancel"],
            "views":[{"chrono":{"base":110_000,"count_down":true,"text":"00:42"},"texts":[]}]
        });
        let v = build(&a);
        assert_eq!(v["chrono"], false);
        assert_eq!(v["time_text"], "00:42");
        assert_eq!(v["when"], 5_000_000);
    }

    #[test]
    fn google_clock_text_only_view() {
        // Hidden views are left out by Java; the first clock text is the time.
        let a = json!({
            "type":"timer","package":"com.google.android.deskclock","now":1_000,"when":1_000,
            "actions":["Pause","+1:00"],
            "views":[{"chrono":null,"texts":[]},{"chrono":null,"texts":["Timer","4:59","Label"]}]
        });
        let v = build(&a);
        assert_eq!(v["time_text"], "4:59");
        assert_eq!(v["chrono"], false);
    }

    #[test]
    fn clock_app_future_when_is_a_countdown() {
        let a = json!({"type":"timer","package":"com.google.android.deskclock","now":1_000,"when":181_000});
        let v = build(&a);
        assert_eq!(v["chrono"], true);
        assert_eq!(v["countdown"], true);
        assert_eq!(v["when"], 181_000);
        assert_eq!(v["time_text"], Value::Null);
        // Not a clock app: no guess.
        let a = json!({"type":"timer","package":"other","now":1_000,"when":181_000});
        assert_eq!(build(&a)["chrono"], false);
        // Paused: no guess either.
        let a = json!({"type":"timer","package":"com.google.android.deskclock","now":1_000,"when":181_000,"actions":["Resume"]});
        assert_eq!(build(&a)["chrono"], false);
    }

    #[test]
    fn standard_chronometer_is_kept() {
        let a = json!({"type":"timer","chrono":true,"countdown":true,"when":42,"views":[{"chrono":{"base":1}}]});
        let v = build(&a);
        assert_eq!(v["when"], 42);
        assert_eq!(v["countdown"], true);
    }

    #[test]
    fn view_clock_choice() {
        // The Chronometer's text wins when it is a clock.
        let a = json!({"views":[{"chrono":{"base":5,"count_down":false,"text":"12:00"},"texts":["01:00"]}]});
        assert_eq!(
            view_clock(&a),
            Some(ViewClock {
                found: true,
                base: 5,
                count_down: false,
                text: Some("12:00".into())
            })
        );
        // Otherwise the first clock text.
        let a = json!({"views":[{"chrono":{"base":5,"text":"Stopwatch"},"texts":["Lap 2","00:12","00:30"]}]});
        assert_eq!(view_clock(&a).unwrap().text.as_deref(), Some("00:12"));
        // Nothing useful anywhere.
        assert_eq!(view_clock(&json!({"views":[{"texts":["Timer"]}]})), None);
        assert_eq!(view_clock(&json!({})), None);
    }

    #[test]
    fn clock_apps_of_every_maker() {
        for pkg in [
            "com.android.deskclock",
            "com.coloros.alarmclock",
            "com.android.BBKClock",
            "com.hihonor.deskclock",
            "com.transsion.deskclock",
            "com.sonyericsson.organizer",
            "com.best.deskclock",
            "io.github.someone.omniclock",
        ] {
            assert!(is_clock_app(pkg), "{pkg}");
            // Running timer without the ongoing flag (as Google Clock posts it), Indonesian buttons.
            assert_eq!(
                t(json!({"package":pkg,"actions":["Jeda","+1:00"]})),
                Some(TYPE_TIMER),
                "{pkg}"
            );
            // A ringing alarm is not a timer.
            assert_eq!(
                t(json!({"package":pkg,"actions":["Tunda","Abaikan"]})),
                None,
                "{pkg}"
            );
        }
        assert!(!is_clock_app("com.whatsapp"));
        // A listed clock app's ongoing notification is a timer even without buttons ...
        assert_eq!(
            t(json!({"package":"com.hihonor.deskclock","flags":ONGOING})),
            Some(TYPE_TIMER)
        );
        // ... another "clock" app's ongoing "next alarm" notice is not.
        assert_eq!(
            t(
                json!({"package":"com.example.alarmclockpro","flags":ONGOING,"title":"Next alarm 07:00"})
            ),
            None
        );
        assert_eq!(
            t(
                json!({"package":"com.example.alarmclockpro","flags":ONGOING,"actions":["Pause","Reset"]})
            ),
            Some(TYPE_TIMER)
        );
        // Indonesian Google Clock timer buttons.
        assert_eq!(
            t(
                json!({"package":"com.google.android.deskclock","actions":["Setel ulang","Tambahkan 1 menit"]})
            ),
            Some(TYPE_TIMER)
        );
    }

    #[test]
    fn phone_maker_dialers_without_a_category() {
        assert!(is_phone_app("com.android.incallui"));
        assert!(is_phone_app("com.oplus.incallui"));
        assert!(is_phone_app("com.example.dialer"));
        assert!(!is_phone_app("com.whatsapp"));
        // Call in progress: ongoing with Hang up (Xiaomi style, Indonesian).
        assert_eq!(
            t(
                json!({"package":"com.android.incallui","flags":ONGOING,"actions":["Pengeras suara","Akhiri"]})
            ),
            Some(TYPE_CALL)
        );
        // Ongoing with a running call clock and no buttons.
        assert_eq!(
            t(json!({"package":"com.android.contacts","flags":ONGOING,"chrono":true})),
            Some(TYPE_CALL)
        );
        // Ringing: full screen with Answer.
        assert_eq!(
            t(
                json!({"package":"com.oplus.incallui","full_screen":true,"actions":["Tolak","Jawab"]})
            ),
            Some(TYPE_CALL)
        );
        // Missed call (not ongoing), voicemail or "Wi-Fi calling on" (no call buttons): normal.
        assert_eq!(
            t(
                json!({"package":"com.android.incallui","title":"Missed call","actions":["Call back","Message"]})
            ),
            None
        );
        assert_eq!(
            t(
                json!({"package":"com.google.android.dialer","flags":ONGOING,"title":"Wi-Fi calling"})
            ),
            None
        );
        // Contacts posting something else that is ongoing (a sync) stays normal.
        assert_eq!(
            t(
                json!({"package":"com.android.contacts","flags":ONGOING,"progress_max":0,"title":"Syncing"})
            ),
            None
        );
        // Calls switched off.
        assert_eq!(
            t(
                json!({"package":"com.android.incallui","flags":ONGOING,"actions":["End call"],"prefs":{"calls":false}})
            ),
            None
        );
    }

    #[test]
    fn hotspot_from_other_system_packages() {
        assert_eq!(
            t(
                json!({"package":"com.google.android.networkstack.tethering","flags":ONGOING,"title":"Hotspot is on"})
            ),
            Some(TYPE_HOTSPOT)
        );
    }
}

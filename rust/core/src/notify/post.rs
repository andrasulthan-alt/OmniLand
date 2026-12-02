//! Whether a posted notification pops up in the island (filters after islet,
//! Apache-2.0, and Smart Island), and how it looks on the lock screen.

use super::content::{content, fingerprint};
use crate::args;
use serde_json::{json, Value};

// android.app.Notification flags.
pub const FLAG_ONGOING_EVENT: i64 = 0x2;
pub const FLAG_ONLY_ALERT_ONCE: i64 = 0x8;
pub const FLAG_AUTO_CANCEL: i64 = 0x10;
pub const FLAG_FOREGROUND_SERVICE: i64 = 0x40;
pub const FLAG_GROUP_SUMMARY: i64 = 0x200;

// android.app.Notification visibility, NotificationManager importance.
pub const VISIBILITY_SECRET: i64 = -1;
pub const VISIBILITY_PRIVATE: i64 = 0;
pub const VISIBILITY_NO_OVERRIDE: i64 = -1000;
pub const IMPORTANCE_UNSPECIFIED: i64 = -1000;
pub const IMPORTANCE_DEFAULT: i64 = 3;

fn has(flags: i64, f: i64) -> bool {
    flags & f != 0
}

/// Why a notification doesn't pop up, or `None` when it does.
pub fn hidden_reason(a: &Value, title: &str, body: &str) -> Option<&'static str> {
    let flags = args::i64(a, "flags", 0);
    let key = args::str(a, "key");
    if title.is_empty() && body.is_empty() {
        return Some("empty");
    }
    // "Running in background", VPN, USB, sync and other permanent notifications.
    if has(flags, FLAG_ONGOING_EVENT | FLAG_FOREGROUND_SERVICE) {
        return Some("ongoing");
    }
    // Music and video players: the media plugin shows those (paused players are not ongoing).
    if args::str(a, "category") == "transport" || args::bool(a, "media_session") {
        return Some("media");
    }
    // Group summaries repeat what their children already said.
    if has(flags, FLAG_GROUP_SUMMARY) && has_group_child(a, key) {
        return Some("group_summary");
    }
    if let Some(r) = a.get("ranking").filter(|r| r.is_object()) {
        // Silenced by Do Not Disturb / Sleep mode.
        if !r
            .get("matches_filter")
            .and_then(Value::as_bool)
            .unwrap_or(true)
        {
            return Some("dnd");
        }
        // Silent and minimised notifications don't pop up in the system either.
        let imp = args::i64(r, "importance", IMPORTANCE_UNSPECIFIED);
        if imp != IMPORTANCE_UNSPECIFIED && imp < IMPORTANCE_DEFAULT {
            return Some("silent");
        }
        // Paused app (Digital Wellbeing / Focus mode).
        if args::bool(r, "suspended") {
            return Some("suspended");
        }
    }
    None
}

/// Other notifications in the shade: `others:[{key, group_key, flags, in_island}]`.
fn others(a: &Value) -> Vec<Value> {
    a.get("others")
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default()
}

fn has_group_child(a: &Value, key: &str) -> bool {
    let Some(group) = args::opt_str(a, "group_key") else {
        return false;
    };
    others(a).iter().any(|x| {
        args::str(x, "key") != key
            && !has(args::i64(x, "flags", 0), FLAG_GROUP_SUMMARY)
            && args::str(x, "group_key") == group
    })
}

/// A conversation's child arrived: its group summaries in the island ("2 new
/// messages") are duplicates.
fn summaries_to_hide(a: &Value, key: &str) -> Vec<String> {
    if has(args::i64(a, "flags", 0), FLAG_GROUP_SUMMARY) {
        return Vec::new();
    }
    let Some(group) = args::opt_str(a, "group_key") else {
        return Vec::new();
    };
    others(a)
        .iter()
        .filter(|x| {
            args::str(x, "key") != key
                && args::str(x, "group_key") == group
                && has(args::i64(x, "flags", 0), FLAG_GROUP_SUMMARY)
                && args::bool(x, "in_island")
        })
        .map(|x| args::str(x, "key").to_owned())
        .collect()
}

/// Lock screen privacy: `privacy:{visibility, channel_visibility?, show_on_lock,
/// allow_private, public?:{extras}}`. When the user hides sensitive content on
/// the lock screen (or the app/channel marks it secret), the island shows the
/// public version while locked. Returns `(redact, public title/body)`.
pub fn privacy(p: &Value) -> (bool, Option<(String, String)>) {
    let mut visibility = args::i64(p, "visibility", VISIBILITY_PRIVATE);
    if let Some(ch) = p.get("channel_visibility").and_then(Value::as_i64) {
        if ch != VISIBILITY_NO_OVERRIDE {
            visibility = ch;
        }
    }
    let on = |k: &str| p.get(k).and_then(Value::as_bool).unwrap_or(true);
    let redact = visibility == VISIBILITY_SECRET
        || !on("show_on_lock")
        || (visibility == VISIBILITY_PRIVATE && !on("allow_private"));
    let public = match p.get("public").filter(|x| x.is_object()) {
        Some(e) if redact && visibility != VISIBILITY_SECRET => Some(content(e)),
        _ => None,
    };
    (redact, public)
}

/// `notify.posted`: what NotiService does with a normal (not live) notification.
pub fn posted(a: &Value) -> Value {
    let key = args::str(a, "key");
    let extras = a.get("extras").cloned().unwrap_or_else(|| json!({}));
    let (title, body) = content(&extras);
    if let Some(reason) = hidden_reason(a, &title, &body) {
        return json!({ "action": "hide", "reason": reason });
    }
    let fp = fingerprint(&title, &body);
    let previous = args::opt_str(a, "previous");
    let resync = args::bool(a, "resync");
    // Apps re-post the same notification all the time (sync, a changed timestamp or
    // icon): only pop up when the text changed.
    if !resync && previous == Some(fp.as_str()) {
        return json!({ "action": "skip", "fingerprint": fp, "reason": "unchanged" });
    }
    // "Alert only once" updates (changing text of a known notification) refresh the
    // island's copy without popping it up again, like the system does.
    let silent =
        !resync && previous.is_some() && has(args::i64(a, "flags", 0), FLAG_ONLY_ALERT_ONCE);
    let p = a.get("privacy").cloned().unwrap_or_else(|| json!({}));
    let (redact, public) = privacy(&p);
    let (public_title, public_body) = match public {
        Some((t, b)) => (Value::from(t), Value::from(b)),
        None => (Value::Null, Value::Null),
    };
    json!({
        "action": "show",
        "fingerprint": fp,
        "silent": silent,
        "title": title,
        "body": body,
        "redact": redact,
        "public_title": public_title,
        "public_body": public_body,
        "hide_keys": summaries_to_hide(a, key),
    })
}

/// `notify.open_close`: tapping opens the app; swiping it away dismisses it.
/// Opening only dismisses it when the app asked for that (like tapping it in the
/// shade), so reminders etc. stay in the shade.
pub fn open_close(a: &Value) -> Value {
    let open = args::str(a, "action") == "open";
    let close = args::str(a, "action") == "close";
    let auto_cancel = has(args::i64(a, "flags", 0), FLAG_AUTO_CANCEL);
    json!({
        "send": open && args::bool(a, "has_content_intent"),
        "cancel": close || (open && auto_cancel),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base() -> Value {
        json!({"key":"k1","package":"com.app","group_key":"g","flags":0,"extras":{"title":"Hi","text":"there"}})
    }

    fn with(mut v: Value, k: &str, x: Value) -> Value {
        v[k] = x;
        v
    }

    fn action(v: &Value) -> (String, String) {
        let r = posted(v);
        (
            r["action"].as_str().unwrap().to_owned(),
            r["reason"].as_str().unwrap_or("").to_owned(),
        )
    }

    fn hide(reason: &str) -> (String, String) {
        ("hide".to_owned(), reason.to_owned())
    }

    #[test]
    fn shows_a_normal_notification() {
        let r = posted(&base());
        assert_eq!(r["action"], "show");
        assert_eq!(r["title"], "Hi");
        assert_eq!(r["body"], "there");
        assert_eq!(r["fingerprint"], "Hi\u{0}there");
        assert_eq!(r["silent"], false);
        assert_eq!(r["redact"], false);
        assert_eq!(r["hide_keys"], json!([]));
    }

    #[test]
    fn filters() {
        assert_eq!(
            action(&with(base(), "extras", json!({"title":"  "}))),
            hide("empty")
        );
        assert_eq!(
            action(&with(base(), "flags", json!(FLAG_ONGOING_EVENT))),
            hide("ongoing")
        );
        assert_eq!(
            action(&with(base(), "flags", json!(FLAG_FOREGROUND_SERVICE))),
            hide("ongoing")
        );
        assert_eq!(
            action(&with(base(), "category", json!("transport"))),
            hide("media")
        );
        assert_eq!(
            action(&with(base(), "media_session", json!(true))),
            hide("media")
        );
        let r = with(
            base(),
            "ranking",
            json!({"matches_filter":false,"importance":4}),
        );
        assert_eq!(action(&r), hide("dnd"));
        let r = with(
            base(),
            "ranking",
            json!({"matches_filter":true,"importance":2}),
        );
        assert_eq!(action(&r), hide("silent"));
        let r = with(base(), "ranking", json!({"importance":1}));
        assert_eq!(action(&r), hide("silent"));
        let r = with(
            base(),
            "ranking",
            json!({"importance":IMPORTANCE_UNSPECIFIED}),
        );
        assert_eq!(action(&r).0, "show");
        let r = with(base(), "ranking", json!({"importance":3,"suspended":true}));
        assert_eq!(action(&r), hide("suspended"));
        let r = with(
            base(),
            "ranking",
            json!({"importance":4,"matches_filter":true}),
        );
        assert_eq!(action(&r).0, "show");
    }

    #[test]
    fn group_summary_with_child_is_hidden() {
        let s = with(base(), "flags", json!(FLAG_GROUP_SUMMARY));
        // Alone: shown (some apps only post a summary).
        assert_eq!(action(&s).0, "show");
        let s = with(
            s,
            "others",
            json!([{"key":"k1","group_key":"g","flags":FLAG_GROUP_SUMMARY},{"key":"c","group_key":"g","flags":0}]),
        );
        assert_eq!(action(&s), hide("group_summary"));
        // A child of another group doesn't count.
        let s = with(s, "others", json!([{"key":"c","group_key":"h","flags":0}]));
        assert_eq!(action(&s).0, "show");
    }

    #[test]
    fn child_hides_its_summary() {
        let v = with(
            base(),
            "others",
            json!([
                {"key":"sum","group_key":"g","flags":FLAG_GROUP_SUMMARY,"in_island":true},
                {"key":"sum2","group_key":"g","flags":FLAG_GROUP_SUMMARY,"in_island":false},
                {"key":"other","group_key":"h","flags":FLAG_GROUP_SUMMARY,"in_island":true},
                {"key":"k1","group_key":"g","flags":0,"in_island":true}
            ]),
        );
        assert_eq!(posted(&v)["hide_keys"], json!(["sum"]));
        // A summary itself doesn't hide other summaries.
        let v = with(v, "flags", json!(FLAG_GROUP_SUMMARY));
        assert_eq!(posted(&v)["hide_keys"], json!([]));
    }

    #[test]
    fn unchanged_text_is_skipped() {
        let v = with(base(), "previous", json!("Hi\u{0}there"));
        let r = posted(&v);
        assert_eq!(r["action"], "skip");
        assert_eq!(r["fingerprint"], "Hi\u{0}there");
        // After a rebuild everything is resent.
        let r = posted(&with(v, "resync", json!(true)));
        assert_eq!(r["action"], "show");
        assert_eq!(r["silent"], false);
    }

    #[test]
    fn alert_once_updates_are_silent() {
        let v = with(base(), "flags", json!(FLAG_ONLY_ALERT_ONCE));
        assert_eq!(posted(&v)["silent"], false); // first time: pops up
        let v = with(v, "previous", json!("Hi\u{0}old"));
        assert_eq!(posted(&v)["silent"], true);
        // Without the flag a changed text pops up again.
        let v = with(v, "flags", json!(0));
        assert_eq!(posted(&v)["silent"], false);
    }

    #[test]
    fn lock_screen_privacy() {
        let pv = |p: Value| privacy(&p);
        assert_eq!(pv(json!({"visibility":1})), (false, None));
        assert_eq!(pv(json!({"visibility":0})), (false, None));
        assert_eq!(
            pv(json!({"visibility":0,"allow_private":false})),
            (true, None)
        );
        assert_eq!(
            pv(json!({"visibility":1,"allow_private":false})),
            (false, None)
        );
        assert_eq!(
            pv(json!({"visibility":1,"show_on_lock":false})),
            (true, None)
        );
        assert_eq!(pv(json!({"visibility":-1})), (true, None));
        // The channel's lock screen setting wins over the notification's.
        assert_eq!(
            pv(json!({"visibility":1,"channel_visibility":-1})),
            (true, None)
        );
        assert_eq!(
            pv(json!({"visibility":-1,"channel_visibility":-1000})),
            (true, None)
        );
        assert_eq!(
            pv(json!({"visibility":0,"channel_visibility":1,"allow_private":false})),
            (false, None)
        );
        // Public version: only when redacted and not secret.
        let p = json!({"visibility":0,"allow_private":false,"public":{"title":"WhatsApp","text":"1 new message"}});
        assert_eq!(
            pv(p),
            (
                true,
                Some(("WhatsApp".to_owned(), "1 new message".to_owned()))
            )
        );
        let p = json!({"visibility":-1,"public":{"title":"x"}});
        assert_eq!(pv(p), (true, None));
        let p = json!({"visibility":1,"public":{"title":"x"}});
        assert_eq!(pv(p), (false, None));
    }

    #[test]
    fn posted_carries_privacy() {
        let v = with(
            base(),
            "privacy",
            json!({"visibility":0,"allow_private":false,"public":{"title":"App","text":"New message"}}),
        );
        let r = posted(&v);
        assert_eq!(r["redact"], true);
        assert_eq!(r["public_title"], "App");
        assert_eq!(r["public_body"], "New message");
    }

    #[test]
    fn open_and_close() {
        let oc = |a: Value| open_close(&a);
        assert_eq!(
            oc(json!({"action":"open","has_content_intent":true})),
            json!({"send":true,"cancel":false})
        );
        assert_eq!(
            oc(json!({"action":"open","has_content_intent":true,"flags":FLAG_AUTO_CANCEL})),
            json!({"send":true,"cancel":true})
        );
        assert_eq!(
            oc(json!({"action":"close","has_content_intent":true})),
            json!({"send":false,"cancel":true})
        );
        assert_eq!(
            oc(json!({"action":"open"})),
            json!({"send":false,"cancel":false})
        );
        assert_eq!(oc(json!({})), json!({"send":false,"cancel":false}));
    }
}

//! Live activities: calls, timers/stopwatches, downloads, navigation and hotspot.
//!
//! NotiService reads a notification's raw fields and asks `live.detect` whether it
//! is a live activity, then `live.build` for what to broadcast (".LIVE_POSTED").
//! LiveActivityPlugin keeps the items (with their icons and PendingIntents) and
//! asks `live.refresh` / `live.view` what to show. Nothing is kept here between
//! calls.
//!
//! Operations (`args` → answer):
//! - `live.detect` `{package, category, channel, flags, chrono, full_screen, call_type?,
//!   has_answer_intent, actions:[label|null], title, text, progress_max,
//!   indeterminate, prefs:{enabled, calls, timers, progress, nav, hotspot}}` →
//!   `{type, read_views}`. `type` is "call", "nav", "hotspot", "timer", "progress"
//!   or null (a normal notification; also when switched off — prefs default to on).
//!   `call_type` is CallStyle's `android.callType`, left out when absent. `actions`
//!   are the button labels in order, null for a button without label or intent.
//!   `read_views: true` asks Java to inflate the app's own views and pass their
//!   text to `live.build` (timers without a standard chronometer).
//! - `live.build` `{type, package, title, person_name, has_large_icon,
//!   has_person_icon, when, now, elapsed, chrono, countdown, call_type?,
//!   full_screen, actions, has_answer_intent, has_decline_intent,
//!   has_hang_up_intent, views?:[{chrono:{base, count_down, text}|null,
//!   texts:[...]}]}` → `{title, person_icon, when, chrono, countdown, time_text,
//!   incoming, buttons:[{source, index, label}]}`. `now` is wall-clock ms, `elapsed`
//!   is `SystemClock.elapsedRealtime()`. `views` lists the inflated views (big,
//!   normal, heads-up) with their first visible Chronometer and visible texts.
//!   `person_icon`: use CallStyle's caller picture as the large icon. Button
//!   `source` is "answer" / "decline" / "hang_up" (CallStyle intents) or "action"
//!   (the notification's action at `index`).
//! - `live.find` `{key, package, id, items:[{key, package, id}]}` → `{index}`: the
//!   same notification by key (by id and package when a key is missing), or -1.
//! - `live.refresh` `{items:[{type, incoming}], previous?:{type, incoming},
//!   queued, expanded, bound}` → `{current, enqueue, promote, update, expand,
//!   collapse, resize, dequeue, dequeue_delay_ms}`. Items are newest first;
//!   `previous` is the activity shown before the change; `current` is the one to
//!   show (call > nav > timer > progress > hotspot, newest on ties) or -1. With
//!   nothing left, `dequeue` (after `dequeue_delay_ms`, when it must collapse
//!   first) tells the plugin to leave the island.
//! - `live.view` `{type, title, app_label, text, subtext, time_text, chrono,
//!   countdown, incoming, when, now, elapsed, progress, progress_max,
//!   indeterminate, actions:[label], has_small, has_large, has_app}` → `{title,
//!   body, show_time, base, countdown, short_text, progress:{visible,
//!   indeterminate, max, value}, buttons:[{index, text, bg, fg, positive}], icon,
//!   icon_tint, panel_icon, panel_dp, sticky}`. `base` is the Chronometer base
//!   (elapsedRealtime). `icon`/`panel_icon` are "large", "small" or "app". Colours
//!   are Java ARGB ints. `panel_dp` is the expanded panel's height without the
//!   status bar. `sticky`: a ringing call stays expanded and a tap expands it.
//! - `live.role` `{label}` → `{role, positive}`: "answer", "end", "speaker",
//!   "mute", "resume" or "other".

pub mod detect;
pub mod view;
pub mod words;

use crate::args;
use serde_json::{json, Value};

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "detect" => {
            let t = detect::detect(a);
            let read_views = t == Some(detect::TYPE_TIMER) && !args::bool(a, "chrono");
            json!({ "type": t, "read_views": read_views })
        }
        "build" => detect::build(a),
        "find" => json!({ "index": view::find(a) }),
        "refresh" => view::refresh(a),
        "view" => view::view(a),
        "role" => {
            let l = args::str(a, "label");
            json!({ "role": words::role(l).name(), "positive": words::is_positive(l) })
        }
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detect_asks_for_views_only_for_custom_timers() {
        let v = handle(
            "detect",
            &json!({"package":"com.sec.android.app.clockpackage","flags":2}),
        )
        .unwrap();
        assert_eq!(v, json!({"type":"timer","read_views":true}));
        let v = handle("detect", &json!({"package":"x","flags":2,"chrono":true})).unwrap();
        assert_eq!(v, json!({"type":"timer","read_views":false}));
        let v = handle("detect", &json!({})).unwrap();
        assert_eq!(v, json!({"type":null,"read_views":false}));
    }

    #[test]
    fn bad_input_never_panics() {
        for op in ["detect", "build", "find", "refresh", "view", "role"] {
            for a in [
                json!({}),
                json!(null),
                json!([]),
                json!({"actions":"x","items":5,"views":[1,null,"a"],"prefs":3}),
            ] {
                assert!(handle(op, &a).is_some(), "{op}");
            }
        }
        assert!(handle("nope", &json!({})).is_none());
    }

    #[test]
    fn role_op() {
        assert_eq!(
            handle("role", &json!({"label":"Jawab"})).unwrap(),
            json!({"role":"answer","positive":true})
        );
        assert_eq!(
            handle("role", &json!({"label":"Speaker"})).unwrap()["role"],
            "speaker"
        );
    }

    #[test]
    fn through_the_dispatcher() {
        let out = crate::call("live.detect", r#"{"category":"call","call_type":1}"#);
        assert!(out.contains("\"call\""), "{out}");
    }
}

//! Normal notifications: what NotiService forwards to the island and what the
//! notification plugin shows.
//!
//! State: none is kept here. NotiService runs in the app process and the island
//! in ":remote", so the "text unchanged" check works with fingerprints: Java keeps
//! the last fingerprint per notification key, passes it in as `previous`, and
//! stores the `fingerprint` it gets back.
//!
//! Operations (`args` → answer):
//! - `notify.content` `{extras}` → `{title, body, fingerprint}`: title and text as
//!   the shade shows them (see [`content::content`] for the extras fields:
//!   `title`, `title_big`, `conversation_title`, `is_group_conversation`,
//!   `messages:[{text, sender, sender_person}]`, `big_text`, `text`,
//!   `text_lines`, `summary_text`, `ticker`).
//! - `notify.posted` `{key, package, group_key, flags, category, media_session,
//!   extras, ranking?:{matches_filter, importance, suspended}, previous, resync,
//!   others:[{key, group_key, flags, in_island}], privacy:{visibility,
//!   channel_visibility?, show_on_lock, allow_private, public?:extras}}` → one of
//!   the answers below. `flags` is `Notification.flags`; `previous` the stored
//!   fingerprint (null when new); `resync` resends after an island rebuild.
//!   - `{action:"hide", reason}`: not for the island (empty, ongoing, media,
//!     group_summary, dnd, silent, suspended); forget its fingerprint and tell the
//!     island (`island=false`) so an older copy goes.
//!   - `{action:"skip", fingerprint}`: same text as before, nothing to do.
//!   - `{action:"show", fingerprint, silent, title, body, redact, public_title,
//!     public_body, hide_keys}`: send it; `silent` refreshes the island's copy
//!     without a pop-up; `hide_keys` are group summaries to drop from the island.
//! - `notify.open_close` `{action:"open"|"close", flags, has_content_intent}` →
//!   `{send, cancel}`: run the content intent, dismiss the notification.
//! - `notify.accept` `{island, package, apps, category, title, body, silent}` →
//!   `{action}`: "remove", "drop", "refresh" or "show" for a ".NOTIFICATION_POSTED"
//!   broadcast. `apps` is the raw "notifications_apps" setting (comma-separated
//!   packages, "all" for every app).
//! - `notify.shown` `{title, body, redact, locked, public_title, public_body,
//!   app_name}` → `{hidden, title, body}`: lock screen redaction.
//! - `notify.find` `{key, id, items:[{key, id}]}` → `{index}` (-1 when absent).
//! - `notify.remove` `{key, id, items, current, current_null}` → `{index, current,
//!   changed}`: see [`island::remove`].
//! - `notify.expanded_height` `{content_height, status_bar, pad, max_image}` →
//!   `{height, image}` (pixels).

pub mod content;
pub mod island;
pub mod post;

use serde_json::{json, Value};

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "content" => {
            let e = a.get("extras").cloned().unwrap_or_else(|| json!({}));
            let (title, body) = content::content(&e);
            let fingerprint = content::fingerprint(&title, &body);
            json!({ "title": title, "body": body, "fingerprint": fingerprint })
        }
        "posted" => post::posted(a),
        "open_close" => post::open_close(a),
        "accept" => json!({ "action": island::accept(a) }),
        "shown" => island::shown(a),
        "find" => json!({ "index": island::find(a) }),
        "remove" => island::remove(a),
        "expanded_height" => island::expanded_height(a),
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn content_op() {
        let v = handle("content", &json!({"extras":{"title":"A","text":"B"}})).unwrap();
        assert_eq!(v, json!({"title":"A","body":"B","fingerprint":"A\u{0}B"}));
        let v = handle("content", &json!({})).unwrap();
        assert_eq!(v["fingerprint"], "\u{0}");
    }

    #[test]
    fn content_fingerprint_matches_posted() {
        let e = json!({"title":"A","messages":[{"text":"hi","sender":"B"}]});
        let c = handle("content", &json!({ "extras": e })).unwrap();
        let p = handle("posted", &json!({"key":"k","extras":e})).unwrap();
        assert_eq!(c["fingerprint"], p["fingerprint"]);
    }

    #[test]
    fn bad_input_never_panics() {
        let ops = [
            "content",
            "posted",
            "open_close",
            "accept",
            "shown",
            "find",
            "remove",
            "expanded_height",
        ];
        let bad = [
            json!({}),
            json!(null),
            json!(7),
            json!({"extras":5,"others":"x","items":{"a":1},"privacy":[],"ranking":"r","messages":3}),
            json!({"extras":{"messages":[1,null,{}],"text_lines":[1,"a"]},"others":[1,{"key":5}]}),
        ];
        for op in ops {
            for a in &bad {
                assert!(handle(op, a).is_some(), "{op} {a}");
            }
        }
        assert!(handle("nope", &json!({})).is_none());
    }

    #[test]
    fn through_the_dispatcher() {
        let out = crate::call(
            "notify.accept",
            r#"{"package":"p","apps":"all","title":"t"}"#,
        );
        assert_eq!(out, r#"{"action":"show"}"#);
    }
}

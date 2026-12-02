//! Which plugin owns the island.
//!
//! Java keeps the plugin objects; this module only sees their IDs. The queue is a
//! list of active plugin IDs: the first one owns the island, the others wait (the
//! first of them that has an icon shows in the bubble next to the island).
//! `order` is the plugin priority list (highest first, `ExportedPlugins` order);
//! when it is missing, [`DEFAULT_ORDER`] is used.
//!
//! Operations:
//! - `queue.enqueue` `{queue, id, bound, order}` → `{queue, changed}`. A plugin
//!   with a higher priority than the bound one takes over right away; otherwise
//!   it waits behind the current one, before any waiting plugin of lower priority.
//! - `queue.dequeue` `{queue, id, bound}` → `{queue, changed, unbind}`. `unbind`
//!   is true when the bound plugin left and must be unbound first.
//! - `queue.promote` `{queue, id}` → `{queue, changed, stale}`. Moves a queued
//!   plugin to the front (bubble tap, incoming call). `stale` is true when it was
//!   not queued any more (its bubble is out of date).
//! - `queue.bind` `{queue, bound, known}` → `{action, id, unbind, queue}`.
//!   `action` is `close` (nothing left: shrink to the idle island), `keep` (the
//!   right plugin is already bound) or `switch` (bind `id`). `unbind` says whether
//!   the bound plugin must be unbound first. IDs not in `known` (when given) are
//!   dropped, so a missing plugin can never block the island.
//! - `queue.bubble` `{queue, visible, expanded, split_bubble}` → `{show,
//!   candidates}`: the waiting plugins to ask for a bubble icon, in order. Empty
//!   when the bubble must stay hidden.
//! - `queue.order` `{}` → `{order}`: the default priority list.

use crate::args;
use serde_json::{json, Value};

/// Same order as `ExportedPlugins.getPlugins()`.
pub const DEFAULT_ORDER: [&str; 6] = [
    "LiveActivityPlugin",
    "CardsPlugin",
    "SystemEventsPlugin",
    "MediaSessionPlugin",
    "NotificationPlugin",
    "BatteryPlugin",
];

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    let queue = args::strs(a, "queue");
    let id = args::str(a, "id");
    let bound = args::opt_str(a, "bound");
    Some(match op {
        "enqueue" => {
            let order = order_arg(a);
            let (q, changed) = enqueue(queue, id, bound, &order);
            json!({ "queue": q, "changed": changed })
        }
        "dequeue" => {
            let (q, changed, unbind) = dequeue(queue, id, bound);
            json!({ "queue": q, "changed": changed, "unbind": unbind })
        }
        "promote" => {
            let (q, stale) = promote(queue, id);
            json!({ "queue": q, "changed": !stale, "stale": stale })
        }
        "bind" => {
            let known = a
                .get("known")
                .and_then(Value::as_array)
                .map(|_| args::strs(a, "known"));
            let d = bind(queue, bound, known.as_deref());
            json!({
                "action": d.action,
                "id": d.id,
                "unbind": d.unbind,
                "queue": d.queue,
            })
        }
        "bubble" => {
            let c = bubble_candidates(
                &queue,
                args::bool(a, "visible"),
                args::bool(a, "expanded"),
                a.get("split_bubble")
                    .and_then(Value::as_bool)
                    .unwrap_or(true),
            );
            json!({ "show": !c.is_empty(), "candidates": c })
        }
        "order" => json!({ "order": DEFAULT_ORDER }),
        _ => return None,
    })
}

fn order_arg(a: &Value) -> Vec<String> {
    let order = args::strs(a, "order");
    if order.is_empty() {
        DEFAULT_ORDER.iter().map(|s| s.to_string()).collect()
    } else {
        order
    }
}

/// Lower is more important; unknown plugins come last.
fn rank(order: &[String], id: &str) -> usize {
    order.iter().position(|o| o == id).unwrap_or(order.len())
}

pub fn enqueue(
    mut queue: Vec<String>,
    id: &str,
    bound: Option<&str>,
    order: &[String],
) -> (Vec<String>, bool) {
    if id.is_empty() || queue.iter().any(|q| q == id) {
        return (queue, false);
    }
    let r = rank(order, id);
    if let Some(b) = bound {
        if r < rank(order, b) {
            queue.insert(0, id.to_string());
            return (queue, true);
        }
    }
    // Waits behind the front plugin, ahead of anything less important, so the most
    // important waiting plugin is the one that shows when the current one ends.
    let start = usize::from(!queue.is_empty());
    let pos = queue
        .iter()
        .enumerate()
        .skip(start)
        .find(|(_, q)| rank(order, q) > r)
        .map_or(queue.len(), |(i, _)| i);
    queue.insert(pos, id.to_string());
    (queue, true)
}

pub fn dequeue(mut queue: Vec<String>, id: &str, bound: Option<&str>) -> (Vec<String>, bool, bool) {
    let before = queue.len();
    queue.retain(|q| q != id);
    if queue.len() == before {
        return (queue, false, false);
    }
    (queue, true, bound == Some(id))
}

/// Returns the new queue and whether the plugin was stale (not queued).
pub fn promote(mut queue: Vec<String>, id: &str) -> (Vec<String>, bool) {
    let Some(i) = queue.iter().position(|q| q == id) else {
        return (queue, true);
    };
    let item = queue.remove(i);
    queue.insert(0, item);
    (queue, false)
}

#[derive(Debug, PartialEq)]
pub struct BindDecision {
    pub action: &'static str,
    pub id: Option<String>,
    pub unbind: bool,
    pub queue: Vec<String>,
}

pub fn bind(mut queue: Vec<String>, bound: Option<&str>, known: Option<&[String]>) -> BindDecision {
    if let Some(k) = known {
        queue.retain(|q| k.contains(q));
    }
    let mut seen: Vec<String> = Vec::with_capacity(queue.len());
    queue.retain(|q| {
        let dup = seen.contains(q);
        if !dup {
            seen.push(q.clone());
        }
        !dup
    });
    match queue.first() {
        None => BindDecision {
            action: "close",
            id: None,
            unbind: bound.is_some(),
            queue,
        },
        Some(front) if Some(front.as_str()) == bound => BindDecision {
            action: "keep",
            id: Some(front.clone()),
            unbind: false,
            queue,
        },
        Some(front) => BindDecision {
            action: "switch",
            id: Some(front.clone()),
            unbind: bound.is_some(),
            queue,
        },
    }
}

pub fn bubble_candidates(
    queue: &[String],
    visible: bool,
    expanded: bool,
    split_bubble: bool,
) -> Vec<String> {
    if !visible || expanded || !split_bubble || queue.len() < 2 {
        return Vec::new();
    }
    queue[1..].to_vec()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn q(ids: &[&str]) -> Vec<String> {
        ids.iter().map(|s| s.to_string()).collect()
    }

    fn order() -> Vec<String> {
        q(&DEFAULT_ORDER)
    }

    const LIVE: &str = "LiveActivityPlugin";
    const CARDS: &str = "CardsPlugin";
    const SYS: &str = "SystemEventsPlugin";
    const MEDIA: &str = "MediaSessionPlugin";
    const NOTI: &str = "NotificationPlugin";
    const BAT: &str = "BatteryPlugin";

    #[test]
    fn first_plugin_goes_to_an_empty_queue() {
        assert_eq!(enqueue(vec![], MEDIA, None, &order()), (q(&[MEDIA]), true));
    }

    #[test]
    fn enqueue_twice_changes_nothing() {
        assert_eq!(
            enqueue(q(&[MEDIA]), MEDIA, Some(MEDIA), &order()),
            (q(&[MEDIA]), false)
        );
        assert_eq!(
            enqueue(q(&[MEDIA]), "", Some(MEDIA), &order()),
            (q(&[MEDIA]), false)
        );
    }

    #[test]
    fn higher_priority_takes_over_the_bound_plugin() {
        // A call while music plays.
        assert_eq!(
            enqueue(q(&[MEDIA]), LIVE, Some(MEDIA), &order()).0,
            q(&[LIVE, MEDIA])
        );
        // A quick card over the battery popup.
        assert_eq!(
            enqueue(q(&[BAT]), CARDS, Some(BAT), &order()).0,
            q(&[CARDS, BAT])
        );
    }

    #[test]
    fn lower_priority_waits() {
        assert_eq!(
            enqueue(q(&[LIVE]), MEDIA, Some(LIVE), &order()).0,
            q(&[LIVE, MEDIA])
        );
        // The least important plugin goes last.
        assert_eq!(
            enqueue(q(&[MEDIA, NOTI]), BAT, Some(MEDIA), &order()).0,
            q(&[MEDIA, NOTI, BAT])
        );
    }

    #[test]
    fn waiting_plugins_keep_priority_order() {
        // Battery was waiting behind a call; music arrives: music shows next, not battery.
        let (got, _) = enqueue(q(&[LIVE, BAT]), MEDIA, Some(LIVE), &order());
        assert_eq!(got, q(&[LIVE, MEDIA, BAT]));
        // Notification goes between music and battery.
        let (got, _) = enqueue(got, NOTI, Some(LIVE), &order());
        assert_eq!(got, q(&[LIVE, MEDIA, NOTI, BAT]));
        // A system event (e.g. ringer mode) waits ahead of music.
        let (got, _) = enqueue(got, SYS, Some(LIVE), &order());
        assert_eq!(got, q(&[LIVE, SYS, MEDIA, NOTI, BAT]));
    }

    #[test]
    fn promoted_front_still_loses_to_a_higher_priority() {
        // Music was promoted (bubble tap) in front of the timer; a card arrives:
        // it outranks music, so it takes over.
        let (got, _) = enqueue(q(&[MEDIA, LIVE]), CARDS, Some(MEDIA), &order());
        assert_eq!(got, q(&[CARDS, MEDIA, LIVE]));
        // A notification doesn't outrank music: it waits behind the timer.
        let (got, _) = enqueue(q(&[MEDIA, LIVE]), NOTI, Some(MEDIA), &order());
        assert_eq!(got, q(&[MEDIA, LIVE, NOTI]));
    }

    #[test]
    fn nothing_bound_yet_keeps_the_front() {
        // The front plugin is about to bind: a newcomer never jumps ahead of it here.
        let (got, _) = enqueue(q(&[BAT]), LIVE, None, &order());
        assert_eq!(got, q(&[BAT, LIVE]));
    }

    #[test]
    fn unknown_plugins_go_last_and_missing_order_uses_default() {
        let (got, _) = enqueue(q(&[LIVE, BAT]), "Other", Some(LIVE), &order());
        assert_eq!(got, q(&[LIVE, BAT, "Other"]));
        let v = handle(
            "enqueue",
            &json!({ "queue": [MEDIA], "id": LIVE, "bound": MEDIA }),
        )
        .unwrap();
        assert_eq!(v["queue"], json!([LIVE, MEDIA]));
        assert_eq!(v["changed"], true);
    }

    #[test]
    fn custom_order_is_respected() {
        let order = q(&[BAT, LIVE]);
        assert_eq!(
            enqueue(q(&[LIVE]), BAT, Some(LIVE), &order).0,
            q(&[BAT, LIVE])
        );
    }

    #[test]
    fn dequeue_rules() {
        assert_eq!(
            dequeue(q(&[LIVE, MEDIA]), MEDIA, Some(LIVE)),
            (q(&[LIVE]), true, false)
        );
        assert_eq!(
            dequeue(q(&[LIVE, MEDIA]), LIVE, Some(LIVE)),
            (q(&[MEDIA]), true, true)
        );
        // Not queued: nothing to do (and no rebind).
        assert_eq!(
            dequeue(q(&[LIVE]), MEDIA, Some(LIVE)),
            (q(&[LIVE]), false, false)
        );
        // Front leaves while nothing is bound yet.
        assert_eq!(dequeue(q(&[LIVE]), LIVE, None), (vec![], true, false));
    }

    #[test]
    fn promote_rules() {
        assert_eq!(
            promote(q(&[LIVE, MEDIA, NOTI]), NOTI),
            (q(&[NOTI, LIVE, MEDIA]), false)
        );
        assert_eq!(promote(q(&[LIVE]), LIVE), (q(&[LIVE]), false));
        assert_eq!(promote(q(&[LIVE]), MEDIA), (q(&[LIVE]), true));
        let v = handle("promote", &json!({ "queue": [LIVE], "id": MEDIA })).unwrap();
        assert_eq!(
            v,
            json!({ "queue": [LIVE], "changed": false, "stale": true })
        );
    }

    #[test]
    fn bind_close_keep_switch() {
        let d = bind(vec![], Some(MEDIA), None);
        assert_eq!((d.action, d.unbind), ("close", true));
        let d = bind(vec![], None, None);
        assert_eq!((d.action, d.unbind), ("close", false));
        let d = bind(q(&[MEDIA, BAT]), Some(MEDIA), None);
        assert_eq!(
            (d.action, d.id.as_deref(), d.unbind),
            ("keep", Some(MEDIA), false)
        );
        let d = bind(q(&[LIVE, MEDIA]), Some(MEDIA), None);
        assert_eq!(
            (d.action, d.id.as_deref(), d.unbind),
            ("switch", Some(LIVE), true)
        );
        let d = bind(q(&[LIVE]), None, None);
        assert_eq!(
            (d.action, d.id.as_deref(), d.unbind),
            ("switch", Some(LIVE), false)
        );
    }

    #[test]
    fn bind_skips_unknown_and_duplicate_ids() {
        let known = q(&[MEDIA, BAT]);
        let d = bind(q(&["Gone", MEDIA, MEDIA, BAT]), None, Some(&known));
        assert_eq!(d.action, "switch");
        assert_eq!(d.id.as_deref(), Some(MEDIA));
        assert_eq!(d.queue, q(&[MEDIA, BAT]));
        // Only unknown IDs: same as an empty queue.
        let d = bind(q(&["Gone"]), Some(MEDIA), Some(&known));
        assert_eq!((d.action, d.unbind), ("close", true));
        let v = handle("bind", &json!({ "queue": ["Gone"], "known": [] })).unwrap();
        assert_eq!(v["action"], "close");
        assert_eq!(v["id"], Value::Null);
    }

    #[test]
    fn bubble_rules() {
        let two = q(&[LIVE, MEDIA, NOTI]);
        assert_eq!(
            bubble_candidates(&two, true, false, true),
            q(&[MEDIA, NOTI])
        );
        assert!(bubble_candidates(&two, false, false, true).is_empty());
        assert!(bubble_candidates(&two, true, true, true).is_empty());
        assert!(bubble_candidates(&two, true, false, false).is_empty());
        assert!(bubble_candidates(&q(&[LIVE]), true, false, true).is_empty());
        // split_bubble defaults to on.
        let v = handle(
            "bubble",
            &json!({ "queue": [LIVE, MEDIA], "visible": true }),
        )
        .unwrap();
        assert_eq!(v, json!({ "show": true, "candidates": [MEDIA] }));
        let v = handle(
            "bubble",
            &json!({ "queue": [LIVE, MEDIA], "visible": true, "split_bubble": false }),
        )
        .unwrap();
        assert_eq!(v["show"], false);
    }

    #[test]
    fn bad_input_never_panics() {
        for op in ["enqueue", "dequeue", "promote", "bind", "bubble", "order"] {
            assert!(handle(
                op,
                &json!({ "queue": 5, "id": [], "bound": 1, "order": "x" })
            )
            .is_some());
            assert!(handle(op, &Value::Null).is_some());
        }
        assert!(handle("nope", &json!({})).is_none());
    }
}

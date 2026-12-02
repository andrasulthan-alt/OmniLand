//! Media player decisions: which player the island shows, how far the song is,
//! and what a play/pause or track change does to the island. The album colour
//! is `color.album`.
//!
//! Java keeps the `MediaController`s and the views; it sends plain numbers and
//! flags here and acts on the answer.

use crate::args;
use serde_json::{json, Value};

// android.media.session.PlaybackState values.
pub const STATE_NONE: i64 = 0;
pub const STATE_PAUSED: i64 = 2;
pub const STATE_PLAYING: i64 = 3;
pub const STATE_FAST_FORWARDING: i64 = 4;
pub const STATE_REWINDING: i64 = 5;
pub const STATE_BUFFERING: i64 = 6;
pub const STATE_CONNECTING: i64 = 8;
pub const STATE_SKIPPING_TO_PREVIOUS: i64 = 9;
pub const STATE_SKIPPING_TO_NEXT: i64 = 10;
pub const STATE_SKIPPING_TO_QUEUE_ITEM: i64 = 11;

/// Steps of the seek bar; the Java seek bar uses the same maximum.
pub const SEEK_MAX: i64 = 1000;
/// A paused player closes after this long when nothing else plays.
pub const IDLE_CLOSE_MS: i64 = 60_000;

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "is_playing_like" => json!({ "playing": is_playing_like(state_of(a, "state")) }),
        "pick_active" => json!({ "index": pick_active(a) }),
        "tick" => tick(a),
        "seek_target" => seek_target(a),
        "toggle" => json!({
            "action": if is_playing_like(state_of(a, "state")) { "pause" } else { "play" }
        }),
        "track_text" => track_text(a),
        "on_attach" => on_attach(a),
        "on_metadata" => on_metadata(a),
        "on_state" => on_state(a),
        "idle_close" => json!({
            "close": args::i64(a, "since_pause_ms", 0).abs() >= IDLE_CLOSE_MS
                && !args::bool(a, "any_playing")
        }),
        "format_time" => json!({ "text": mm_ss(args::i64(a, "ms", 0)) }),
        _ => return None,
    })
}

/// A missing playback state reads as `None` (idle, never playing).
fn state_of(a: &Value, k: &str) -> Option<i64> {
    a.get(k).and_then(Value::as_i64)
}

/// True while a player plays or is only briefly between playing states
/// (buffering, connecting, skipping). Treating those as paused flashed the
/// pause icon and restarted the island on every track change.
pub fn is_playing_like(state: Option<i64>) -> bool {
    matches!(
        state,
        Some(
            STATE_PLAYING
                | STATE_BUFFERING
                | STATE_CONNECTING
                | STATE_FAST_FORWARDING
                | STATE_REWINDING
                | STATE_SKIPPING_TO_NEXT
                | STATE_SKIPPING_TO_PREVIOUS
                | STATE_SKIPPING_TO_QUEUE_ITEM
        )
    )
}

/// Index of the first player that is playing, or -1. `states` lists each
/// active player's state in the system's order (null when it has none).
fn pick_active(a: &Value) -> i64 {
    a.get("states")
        .and_then(Value::as_array)
        .and_then(|s| s.iter().position(|x| is_playing_like(x.as_i64())))
        .map_or(-1, |i| i as i64)
}

/// Where the playhead is now. Players report their position only when
/// something changes, so a playing one is moved on by the time since that
/// report. -1 when the player doesn't know (live streams, radio).
pub fn estimated_position(state: i64, position: i64, updated: i64, speed: f64, now: i64) -> i64 {
    if position < 0 {
        return -1;
    }
    if state != STATE_PLAYING || updated <= 0 {
        return position;
    }
    let since = (now - updated) as f64;
    (position + (since * speed) as i64).max(0)
}

/// Player clock: "03:07", and "1:02:03" from one hour (long podcasts used
/// to show "62:03").
pub fn mm_ss(ms: i64) -> String {
    crate::format::clock(ms.max(0), true, false)
}

/// One 500 ms refresh of the open player: clock texts and seek bar position.
/// `progress` is null when the bar should be left alone.
fn tick(a: &Value) -> Value {
    let elapsed = match state_of(a, "state") {
        Some(state) => estimated_position(
            state,
            args::i64(a, "position", -1),
            args::i64(a, "updated", 0),
            args::f64(a, "speed", 1.0),
            args::i64(a, "now", 0),
        ),
        None => -1,
    };
    let total = args::i64(a, "duration", 0);
    if elapsed < 0 {
        // Live streams: keep the player open with empty times.
        return json!({ "elapsed": "", "remaining": "", "progress": 0, "has_position": false });
    }
    let elapsed = if total > 0 {
        elapsed.min(total)
    } else {
        elapsed
    };
    if total > 0 {
        json!({
            "elapsed": mm_ss(elapsed),
            "remaining": format!("-{}", mm_ss(total - elapsed)),
            "progress": elapsed * SEEK_MAX / total,
            "has_position": true,
        })
    } else {
        json!({ "elapsed": mm_ss(elapsed), "remaining": "", "progress": Value::Null, "has_position": true })
    }
}

/// Where a released seek bar sends the player; no seek without a duration.
fn seek_target(a: &Value) -> Value {
    let total = args::i64(a, "duration", 0);
    let max = args::i64(a, "max", SEEK_MAX).max(1);
    let progress = args::i64(a, "progress", 0).clamp(0, max);
    if total <= 0 {
        return json!({ "seek": false, "position": 0 });
    }
    let pos = (progress as f64 / max as f64 * total as f64) as i64;
    json!({ "seek": true, "position": pos })
}

/// Title and artist from the metadata, with the fallbacks podcast and video
/// apps need (they often leave title or artist empty).
fn track_text(a: &Value) -> Value {
    let title = args::opt_str(a, "title")
        .or_else(|| args::opt_str(a, "display_title"))
        .unwrap_or("");
    let artist = args::opt_str(a, "artist")
        .or_else(|| args::opt_str(a, "display_subtitle"))
        .or_else(|| args::opt_str(a, "album_artist"))
        .unwrap_or("");
    json!({ "title": title, "artist": artist })
}

/// A player was found (or must be shown again): playing state and whether it
/// takes the island. A player without a state is idle, not playing.
fn on_attach(a: &Value) -> Value {
    let playing = is_playing_like(state_of(a, "state"));
    json!({ "playing": playing, "show": playing && args::bool(a, "has_metadata") })
}

/// New metadata (next track without a play/pause change).
/// `action`: "ignore", "refresh_text" (paused current player: update the
/// title and cover only) or "show" (store it and show the player).
fn on_metadata(a: &Value) -> Value {
    let action = if !args::bool(a, "has_metadata") {
        "ignore"
    } else if !args::bool(a, "was_playing") {
        if args::bool(a, "is_current") && args::bool(a, "overlay_open") {
            "refresh_text"
        } else {
            "ignore"
        }
    } else if args::bool(a, "current_exists") && !args::bool(a, "is_current") {
        "ignore"
    } else {
        "show"
    };
    json!({ "action": action })
}

/// A player's playback state changed.
///
/// Answer:
/// - `playing`: the player's new playing flag (null: keep the old one)
/// - `animate`: "pause" / "resume" to play the button animation, or null
/// - `notify`: "paused" / "resumed" for the plugin's pause/resume handling
///   without the animation, or null
/// - `show`: "none", "update" (the island is expanded: refresh it in place)
///   or "reopen" (close the small player, then show this one)
fn on_state(a: &Value) -> Value {
    let none = json!({ "playing": Value::Null, "animate": Value::Null, "notify": Value::Null, "show": "none" });
    if !args::bool(a, "has_state") || !args::bool(a, "has_metadata") {
        return none;
    }
    let was = args::bool(a, "was_playing");
    let now = is_playing_like(state_of(a, "state"));
    let is_current = args::bool(a, "is_current");
    let open = args::bool(a, "overlay_open");
    if args::bool(a, "current_exists")
        && !is_current
        && was
        && now
        && open
        && is_playing_like(state_of(a, "current_state"))
    {
        // Already playing next to the playing player in the island: its
        // position updates must not keep taking the island over.
        return none;
    }
    let same_track = match (args::opt_str(a, "stored_title"), args::opt_str(a, "title")) {
        (Some(old), Some(new)) => old == new,
        _ => false,
    };
    if is_current && same_track && open {
        // Only a real play/pause change animates: seeking and buffering
        // replayed the animation every time.
        let animate = match (was, now) {
            (true, false) => json!("pause"),
            (false, true) => json!("resume"),
            _ => Value::Null,
        };
        return json!({ "playing": now, "animate": animate, "notify": Value::Null, "show": "none" });
    }
    let notify = if is_current {
        json!(if now { "resumed" } else { "paused" })
    } else {
        Value::Null
    };
    let show = if !now {
        "none"
    } else if args::bool(a, "expanded") {
        "update"
    } else {
        "reopen"
    };
    json!({ "playing": now, "animate": Value::Null, "notify": notify, "show": show })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(op: &str, a: Value) -> Value {
        handle(op, &a).expect("known op")
    }

    #[test]
    fn playing_like_states() {
        for s in [3, 4, 5, 6, 8, 9, 10, 11] {
            assert!(is_playing_like(Some(s)), "{s}");
        }
        for s in [0, 1, 2, 7, 12, -1] {
            assert!(!is_playing_like(Some(s)), "{s}");
        }
        assert!(!is_playing_like(None));
        assert_eq!(call("is_playing_like", json!({}))["playing"], false);
        assert_eq!(
            call("is_playing_like", json!({"state": null}))["playing"],
            false
        );
        assert_eq!(
            call("is_playing_like", json!({"state": 6}))["playing"],
            true
        );
    }

    #[test]
    fn picks_first_playing_player() {
        assert_eq!(
            call("pick_active", json!({"states": [2, null, 6, 3]}))["index"],
            2
        );
        assert_eq!(call("pick_active", json!({"states": [2, 1]}))["index"], -1);
        assert_eq!(call("pick_active", json!({"states": []}))["index"], -1);
        assert_eq!(call("pick_active", json!({}))["index"], -1);
    }

    #[test]
    fn position_moves_on_only_while_playing() {
        assert_eq!(estimated_position(3, 10_000, 1_000, 1.0, 3_000), 12_000);
        assert_eq!(estimated_position(3, 10_000, 1_000, 2.0, 3_000), 14_000);
        // Paused or buffering: the reported position as is.
        assert_eq!(estimated_position(2, 10_000, 1_000, 1.0, 3_000), 10_000);
        assert_eq!(estimated_position(6, 10_000, 1_000, 1.0, 3_000), 10_000);
        // Never updated, live stream, rewinding below zero.
        assert_eq!(estimated_position(3, 10_000, 0, 1.0, 3_000), 10_000);
        assert_eq!(estimated_position(3, -1, 1_000, 1.0, 3_000), -1);
        assert_eq!(estimated_position(3, 1_000, 1_000, -1.0, 10_000), 0);
    }

    #[test]
    fn time_format_matches_mm_ss() {
        assert_eq!(mm_ss(0), "00:00");
        assert_eq!(mm_ss(59_999), "00:59");
        assert_eq!(mm_ss(61_000), "01:01");
        assert_eq!(mm_ss(62 * 60_000 + 3_000), "1:02:03");
        assert_eq!(mm_ss(-5), "00:00");
        assert_eq!(call("format_time", json!({"ms": 125_000}))["text"], "02:05");
    }

    #[test]
    fn tick_with_duration() {
        let r = call(
            "tick",
            json!({"state": 3, "position": 30_000, "updated": 1_000, "speed": 1.0, "now": 31_000, "duration": 240_000}),
        );
        assert_eq!(r["elapsed"], "01:00");
        assert_eq!(r["remaining"], "-03:00");
        assert_eq!(r["progress"], 250);
    }

    #[test]
    fn tick_clamps_past_the_end() {
        let r = call(
            "tick",
            json!({"state": 3, "position": 239_000, "updated": 1, "now": 100_000, "duration": 240_000}),
        );
        assert_eq!(r["elapsed"], "04:00");
        assert_eq!(r["remaining"], "-00:00");
        assert_eq!(r["progress"], 1000);
    }

    #[test]
    fn tick_live_stream_and_unknown_duration() {
        let live = call("tick", json!({"state": 3, "position": -1, "duration": 0}));
        assert_eq!(live["elapsed"], "");
        assert_eq!(live["remaining"], "");
        assert_eq!(live["progress"], 0);
        assert_eq!(live["has_position"], false);
        let no_state = call("tick", json!({"duration": 1000}));
        assert_eq!(no_state["has_position"], false);
        let no_total = call(
            "tick",
            json!({"state": 2, "position": 5_000, "duration": 0}),
        );
        assert_eq!(no_total["elapsed"], "00:05");
        assert_eq!(no_total["remaining"], "");
        assert!(no_total["progress"].is_null());
    }

    #[test]
    fn seek() {
        let r = call(
            "seek_target",
            json!({"progress": 500, "max": 1000, "duration": 200_000}),
        );
        assert_eq!(r, json!({"seek": true, "position": 100_000}));
        let r = call("seek_target", json!({"progress": 500, "duration": 0}));
        assert_eq!(r["seek"], false);
        let r = call(
            "seek_target",
            json!({"progress": 5000, "max": 1000, "duration": 1000}),
        );
        assert_eq!(r["position"], 1000);
        let r = call(
            "seek_target",
            json!({"progress": 1, "max": 0, "duration": 1000}),
        );
        assert_eq!(r["position"], 1000);
    }

    #[test]
    fn toggle_button() {
        assert_eq!(call("toggle", json!({"state": 3}))["action"], "pause");
        assert_eq!(call("toggle", json!({"state": 6}))["action"], "pause");
        assert_eq!(call("toggle", json!({"state": 2}))["action"], "play");
        assert_eq!(call("toggle", json!({}))["action"], "play");
    }

    #[test]
    fn track_text_fallbacks() {
        let r = call("track_text", json!({"title": "Song", "artist": "Band"}));
        assert_eq!(r, json!({"title": "Song", "artist": "Band"}));
        // Podcast apps: display subtitle instead of artist.
        let r = call(
            "track_text",
            json!({"title": null, "display_title": "Episode 4", "artist": "", "display_subtitle": "Show"}),
        );
        assert_eq!(r, json!({"title": "Episode 4", "artist": "Show"}));
        let r = call(
            "track_text",
            json!({"title": "", "display_title": "Video", "album_artist": "Chan"}),
        );
        assert_eq!(r, json!({"title": "Video", "artist": "Chan"}));
        assert_eq!(
            call("track_text", json!({})),
            json!({"title": "", "artist": ""})
        );
    }

    #[test]
    fn attach() {
        assert_eq!(
            call("on_attach", json!({"state": 3, "has_metadata": true})),
            json!({"playing": true, "show": true})
        );
        assert_eq!(
            call("on_attach", json!({"state": 3, "has_metadata": false})),
            json!({"playing": true, "show": false})
        );
        assert_eq!(
            call("on_attach", json!({"state": null, "has_metadata": true})),
            json!({"playing": false, "show": false})
        );
    }

    #[test]
    fn metadata_changes() {
        let m = |v: Value| call("on_metadata", v)["action"].clone();
        assert_eq!(
            m(json!({"has_metadata": false, "was_playing": true})),
            "ignore"
        );
        assert_eq!(
            m(
                json!({"has_metadata": true, "was_playing": false, "is_current": true, "overlay_open": true})
            ),
            "refresh_text"
        );
        assert_eq!(
            m(
                json!({"has_metadata": true, "was_playing": false, "is_current": false, "overlay_open": true})
            ),
            "ignore"
        );
        assert_eq!(
            m(
                json!({"has_metadata": true, "was_playing": false, "is_current": true, "overlay_open": false})
            ),
            "ignore"
        );
        assert_eq!(
            m(
                json!({"has_metadata": true, "was_playing": true, "current_exists": true, "is_current": false})
            ),
            "ignore"
        );
        assert_eq!(
            m(
                json!({"has_metadata": true, "was_playing": true, "current_exists": true, "is_current": true})
            ),
            "show"
        );
        assert_eq!(
            m(json!({"has_metadata": true, "was_playing": true, "current_exists": false})),
            "show"
        );
    }

    fn state(extra: Value) -> Value {
        let mut a = json!({"has_state": true, "has_metadata": true});
        for (k, v) in extra.as_object().unwrap() {
            a[k] = v.clone();
        }
        call("on_state", a)
    }

    #[test]
    fn state_without_data_is_ignored() {
        let r = call(
            "on_state",
            json!({"has_state": false, "has_metadata": true, "state": 3}),
        );
        assert_eq!(r["show"], "none");
        assert!(r["playing"].is_null());
        let r = call(
            "on_state",
            json!({"has_state": true, "has_metadata": false, "state": 3}),
        );
        assert!(r["playing"].is_null());
    }

    #[test]
    fn second_player_does_not_steal_the_island() {
        let r = state(json!({
            "state": 3, "was_playing": true, "is_current": false, "current_exists": true,
            "overlay_open": true, "current_state": 3
        }));
        assert!(r["playing"].is_null());
        assert_eq!(r["show"], "none");
        // The island's player is paused: the other one takes over.
        let r = state(json!({
            "state": 3, "was_playing": true, "is_current": false, "current_exists": true,
            "overlay_open": true, "current_state": 2, "expanded": false
        }));
        assert_eq!(r["playing"], true);
        assert_eq!(r["show"], "reopen");
        assert!(r["notify"].is_null());
    }

    #[test]
    fn same_track_play_pause_animates_once() {
        let base =
            json!({"is_current": true, "overlay_open": true, "stored_title": "A", "title": "A"});
        let mut a = base.clone();
        a["state"] = json!(2);
        a["was_playing"] = json!(true);
        let r = state(a);
        assert_eq!(r["animate"], "pause");
        assert_eq!(r["playing"], false);
        assert_eq!(r["show"], "none");
        let mut a = base.clone();
        a["state"] = json!(3);
        a["was_playing"] = json!(false);
        assert_eq!(state(a)["animate"], "resume");
        // Buffering while playing: no animation.
        let mut a = base;
        a["state"] = json!(6);
        a["was_playing"] = json!(true);
        let r = state(a);
        assert!(r["animate"].is_null());
        assert_eq!(r["playing"], true);
    }

    #[test]
    fn new_track_or_new_player_reopens() {
        // Current player, another song now: notify and show again.
        let r = state(json!({
            "state": 3, "was_playing": false, "is_current": true, "overlay_open": true,
            "stored_title": "A", "title": "B", "expanded": false
        }));
        assert_eq!(r["notify"], "resumed");
        assert_eq!(r["show"], "reopen");
        // Expanded: refresh in place.
        let r = state(json!({"state": 3, "is_current": true, "expanded": true}));
        assert_eq!(r["show"], "update");
        // Current player paused (island closed or other title): notify only.
        let r = state(
            json!({"state": 2, "was_playing": true, "is_current": true, "overlay_open": false}),
        );
        assert_eq!(r["notify"], "paused");
        assert_eq!(r["show"], "none");
        assert_eq!(r["playing"], false);
        // Another player paused: nothing for the island.
        let r = state(json!({"state": 2, "was_playing": true, "is_current": false}));
        assert!(r["notify"].is_null());
        assert_eq!(r["show"], "none");
        // Missing titles never count as the same track.
        let r = state(json!({"state": 3, "is_current": true, "overlay_open": true, "title": "A"}));
        assert_eq!(r["show"], "reopen");
    }

    #[test]
    fn idle_close_after_a_minute() {
        assert_eq!(
            call("idle_close", json!({"since_pause_ms": 60_000}))["close"],
            true
        );
        assert_eq!(
            call("idle_close", json!({"since_pause_ms": 59_999}))["close"],
            false
        );
        assert_eq!(
            call(
                "idle_close",
                json!({"since_pause_ms": 90_000, "any_playing": true})
            )["close"],
            false
        );
    }

    #[test]
    fn unknown_op() {
        assert!(handle("nope", &json!({})).is_none());
        assert_eq!(STATE_NONE, 0);
        assert_eq!(STATE_PAUSED, 2);
    }
}

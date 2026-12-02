//! Island geometry and visibility.
//!
//! All sizes are pixels unless the name ends in `_dp`. `dp(v)` works like
//! Android's `TypedValue.applyDimension(COMPLEX_UNIT_DIP, v)` followed by an
//! `(int)` cast. Positions: `x` is an offset from the screen centre (the island
//! uses `Gravity.TOP | CENTER`), `y` is from the top. The `overlay_x` /
//! `overlay_y` settings are percent of the screen width / height in its
//! natural orientation (portrait on phones; landscape on tablets and some
//! foldable inner screens).
//!
//! `rotation` (optional, in degrees: 0, 90, 180 or 270) is the display's
//! rotation away from its natural orientation. Without it (or with any other
//! value) the older rule applies: the natural orientation is portrait.
//!
//! Operations:
//! - `layout.metrics` `{density, width, height, settings, default_x, default_y}` →
//!   `{min_width, min_height, gap, x, y, cover_size, expanded_width, bounce_width,
//!   bounce_height, bubble_spacing}`. `settings` holds `overlay_w` (83 dp),
//!   `overlay_h` (40 dp), `overlay_gap` (50 dp), `overlay_x` and `overlay_y`
//!   (`default_x` / `default_y`, the camera position or 0 / 0.67). Values are
//!   kept within the settings sliders' ranges; the island is at least 24 × 16 dp.
//! - `layout.portrait` `{width, height, rotation}` → `{width, height}`: the size
//!   in the natural orientation (the island is placed for it even when the
//!   service starts sideways).
//! - `layout.cutout` `{left, top, right, bottom, screen_width, screen_height,
//!   pill_height_dp, density, rotation}` → `{found, x, y}`: default position
//!   (percent) centred on the front camera on the top edge (natural orientation
//!   only).
//! - `layout.resolution` `{old_width, old_height, old_density, width, height,
//!   density, rotation}` → `{portrait, changed}`. `portrait`: measured in the
//!   natural orientation; when false keep the old metrics. `changed`: the
//!   resolution or density changed, so re-measure and rebuild.
//! - `layout.visibility` `{landscape, rotation, screen_locked, keyguard_locked,
//!   enable_on_lockscreen, screenshot}` → `{visible}`. Hidden while turned
//!   sideways from the natural orientation (rotation 90 or 270); `landscape`
//!   (the configuration's orientation) only decides when the rotation is unknown.
//! - `layout.lock` `{event, screen_locked, keyguard_locked, interactive,
//!   own_package, enable_on_lockscreen}` → `{screen_locked, apply}`. `event` is
//!   `screen_on`, `user_present`, `screen_off` or `window` (another app's window
//!   changed: a backup for late broadcasts). `apply`: re-check visibility.
//! - `layout.expanded` `{width, height, screen_width, min_height}` → `{expanded}`.
//! - `layout.bubble` `{island_x, island_y, island_width, island_height, size,
//!   spacing, screen_width}` → `{x, y, size}`: the bubble sits right of the
//!   island, or left when it would run off the screen.
//! - `layout.animate` `{height, width, expanded, expanded_prev, last_min_size,
//!   min_width, measured_width, x, smooth}` → `{height, width, wrap_after, x,
//!   last_min_size, duration_ms, x_duration_ms, overshoot}`: target size of one
//!   island animation. `width` -2 is `WRAP_CONTENT`: a collapse animates to the
//!   last pill width, then goes back to wrapping (`wrap_after`). `overshoot` is
//!   the overshoot tension (0 = no overshoot, use a decelerate curve).

use crate::args;
use serde_json::{json, Value};

pub const WRAP_CONTENT: i64 = -2;
pub const DEFAULT_W_DP: f64 = 83.0;
pub const DEFAULT_H_DP: f64 = 40.0;
pub const DEFAULT_GAP_DP: f64 = 50.0;
/// Old default position (Nothing phones), used when no camera cutout is found.
pub const LEGACY_X: f64 = 0.0;
pub const LEGACY_Y: f64 = 0.67;

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    Some(match op {
        "metrics" => {
            let s = a.get("settings").unwrap_or(&Value::Null);
            let m = metrics(&MetricsIn {
                density: density(a, "density"),
                width: args::i64(a, "width", 0),
                height: args::i64(a, "height", 0),
                w_dp: args::f64(s, "overlay_w", DEFAULT_W_DP),
                h_dp: args::f64(s, "overlay_h", DEFAULT_H_DP),
                gap_dp: args::f64(s, "overlay_gap", DEFAULT_GAP_DP),
                x_pct: args::f64(s, "overlay_x", args::f64(a, "default_x", LEGACY_X)),
                y_pct: args::f64(s, "overlay_y", args::f64(a, "default_y", LEGACY_Y)),
            });
            json!({
                "min_width": m.min_width,
                "min_height": m.min_height,
                "gap": m.gap,
                "x": m.x,
                "y": m.y,
                "cover_size": m.cover_size,
                "expanded_width": m.expanded_width,
                "bounce_width": m.bounce_width,
                "bounce_height": m.bounce_height,
                "bubble_spacing": m.bubble_spacing,
            })
        }
        "portrait" => {
            let (w, h) = portrait(
                args::i64(a, "width", 0),
                args::i64(a, "height", 0),
                rotation(a),
            );
            json!({ "width": w, "height": h })
        }
        "cutout" => match cutout(&CutoutIn {
            left: args::f64(a, "left", 0.0),
            top: args::f64(a, "top", 0.0),
            right: args::f64(a, "right", 0.0),
            bottom: args::f64(a, "bottom", 0.0),
            screen_width: args::f64(a, "screen_width", 0.0),
            screen_height: args::f64(a, "screen_height", 0.0),
            pill_height_dp: args::f64(a, "pill_height_dp", DEFAULT_H_DP),
            density: density(a, "density"),
            rotation: rotation(a),
        }) {
            Some((x, y)) => json!({ "found": true, "x": x, "y": y }),
            None => json!({ "found": false }),
        },
        "resolution" => {
            let (portrait, changed) = resolution(
                (args::i64(a, "old_width", 0), args::i64(a, "old_height", 0)),
                args::f64(a, "old_density", 0.0),
                (args::i64(a, "width", 0), args::i64(a, "height", 0)),
                args::f64(a, "density", 0.0),
                rotation(a),
            );
            json!({ "portrait": portrait, "changed": changed })
        }
        "visibility" => json!({
            "visible": visible(&VisIn {
                landscape: match rotation(a) {
                    Some(r) => sideways(r),
                    None => args::bool(a, "landscape"),
                },
                screen_locked: args::bool(a, "screen_locked"),
                keyguard_locked: args::bool(a, "keyguard_locked"),
                enable_on_lockscreen: args::bool(a, "enable_on_lockscreen"),
                screenshot: args::bool(a, "screenshot"),
            })
        }),
        "lock" => {
            let (locked, apply) = lock(
                args::str(a, "event"),
                &LockIn {
                    screen_locked: args::bool(a, "screen_locked"),
                    keyguard_locked: args::bool(a, "keyguard_locked"),
                    interactive: a
                        .get("interactive")
                        .and_then(Value::as_bool)
                        .unwrap_or(true),
                    own_package: args::bool(a, "own_package"),
                    enable_on_lockscreen: args::bool(a, "enable_on_lockscreen"),
                },
            );
            json!({ "screen_locked": locked, "apply": apply })
        }
        "expanded" => json!({
            "expanded": expanded(
                args::i64(a, "width", 0),
                args::i64(a, "height", 0),
                args::i64(a, "screen_width", 0),
                args::i64(a, "min_height", 0),
            )
        }),
        "bubble" => {
            let (x, y, size) = bubble(
                args::i64(a, "island_x", 0),
                args::i64(a, "island_y", 0),
                args::i64(a, "island_width", 0),
                args::i64(a, "island_height", 0),
                args::i64(a, "size", 0),
                args::i64(a, "spacing", 0),
                args::i64(a, "screen_width", 0),
            );
            json!({ "x": x, "y": y, "size": size })
        }
        "animate" => {
            let t = animate(&AnimIn {
                height: args::i64(a, "height", 0),
                width: args::i64(a, "width", 0),
                expanded: args::bool(a, "expanded"),
                expanded_prev: args::bool(a, "expanded_prev"),
                last_min_size: args::i64(a, "last_min_size", 0),
                min_width: args::i64(a, "min_width", 0),
                measured_width: args::i64(a, "measured_width", 0),
                x: args::i64(a, "x", 0),
                smooth: a.get("smooth").and_then(Value::as_bool).unwrap_or(true),
            });
            json!({
                "height": t.height,
                "width": t.width,
                "wrap_after": t.wrap_after,
                "x": t.x,
                "last_min_size": t.last_min_size,
                "duration_ms": t.duration_ms,
                "x_duration_ms": t.x_duration_ms,
                "overshoot": t.overshoot,
            })
        }
        _ => return None,
    })
}

/// Display rotation in degrees, or None when missing or not a right angle.
fn rotation(a: &Value) -> Option<i64> {
    match args::i64(a, "rotation", -1) {
        r @ (0 | 90 | 180 | 270) => Some(r),
        _ => None,
    }
}

/// Turned sideways from the natural orientation.
pub fn sideways(rotation: i64) -> bool {
    rotation == 90 || rotation == 270
}

fn density(a: &Value, k: &str) -> f64 {
    let d = args::f64(a, k, 1.0);
    if d.is_finite() && d > 0.0 {
        d
    } else {
        1.0
    }
}

fn finite_or(v: f64, d: f64) -> f64 {
    if v.is_finite() {
        v
    } else {
        d
    }
}

/// `TypedValue.applyDimension(DIP)` then `(int)`.
pub fn dp(v: f64, density: f64) -> i64 {
    (v * density) as i64
}

pub struct MetricsIn {
    pub density: f64,
    pub width: i64,
    pub height: i64,
    pub w_dp: f64,
    pub h_dp: f64,
    pub gap_dp: f64,
    pub x_pct: f64,
    pub y_pct: f64,
}

/// Widest the expanded island gets, in dp.
pub const MAX_EXPANDED_DP: f64 = 480.0;

#[derive(Debug, PartialEq)]
pub struct Metrics {
    pub min_width: i64,
    pub min_height: i64,
    pub gap: i64,
    pub x: i64,
    pub y: i64,
    pub cover_size: i64,
    pub expanded_width: i64,
    pub bounce_width: i64,
    pub bounce_height: i64,
    pub bubble_spacing: i64,
}

pub fn metrics(m: &MetricsIn) -> Metrics {
    let d = m.density;
    // Slider ranges of the layout screen; the old code also truncated the dp value.
    let w = finite_or(m.w_dp, DEFAULT_W_DP).clamp(0.0, 200.0).trunc();
    let h = finite_or(m.h_dp, DEFAULT_H_DP).clamp(0.0, 100.0).trunc();
    let gap = finite_or(m.gap_dp, DEFAULT_GAP_DP)
        .clamp(0.0, 200.0)
        .trunc();
    let x_pct = finite_or(m.x_pct, LEGACY_X).clamp(-50.0, 50.0);
    let y_pct = finite_or(m.y_pct, LEGACY_Y).clamp(0.0, 100.0);
    let min_width = dp(24.0, d).max(dp(w, d));
    let min_height = dp(16.0, d).max(dp(h, d));
    Metrics {
        min_width,
        min_height,
        gap: dp(gap, d),
        x: (x_pct * 0.01 * m.width as f64) as i64,
        y: (y_pct * 0.01 * m.height as f64) as i64,
        cover_size: cover_size(min_height),
        // Full width on phones; capped on tablets and unfolded foldables so the
        // expanded island doesn't stretch across the whole screen.
        expanded_width: (m.width - dp(15.0, d))
            .min(dp(MAX_EXPANDED_DP, d))
            .max(min_width),
        bounce_width: min_width + dp(20.0, d),
        bounce_height: min_height + dp(20.0, d),
        bubble_spacing: dp(6.0, d),
    }
}

/// Size of the cover / icon inside the small island.
pub fn cover_size(min_height: i64) -> i64 {
    (min_height as f64 * 0.65).round() as i64
}

/// Size in the natural orientation. With the rotation known, only a sideways
/// rotation swaps (so a landscape-native screen stays landscape); without it
/// the natural orientation is taken to be portrait.
pub fn portrait(w: i64, h: i64, rotation: Option<i64>) -> (i64, i64) {
    let swap = match rotation {
        Some(r) => sideways(r),
        None => w > h,
    };
    if swap {
        (h, w)
    } else {
        (w, h)
    }
}

pub struct CutoutIn {
    pub left: f64,
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
    pub screen_width: f64,
    pub screen_height: f64,
    pub pill_height_dp: f64,
    pub density: f64,
    pub rotation: Option<i64>,
}

/// Percent position centred on the camera, or None without a usable cutout.
pub fn cutout(c: &CutoutIn) -> Option<(f64, f64)> {
    let all = [
        c.left,
        c.top,
        c.right,
        c.bottom,
        c.screen_width,
        c.screen_height,
    ];
    if all.iter().any(|v| !v.is_finite()) {
        return None;
    }
    if c.right <= c.left || c.bottom <= c.top || c.screen_width <= 0.0 || c.screen_height <= 0.0 {
        return None;
    }
    // Turned away from the natural orientation, the "top" cutout is not the
    // camera's natural top edge. Without the rotation, assume portrait.
    let natural = match c.rotation {
        Some(r) => r == 0,
        None => c.screen_width <= c.screen_height,
    };
    if !natural {
        return None;
    }
    let pill = finite_or(c.pill_height_dp, DEFAULT_H_DP) * c.density;
    let x_px = (c.left + c.right) / 2.0 - c.screen_width / 2.0;
    // The pill's vertical centre on the camera's centre.
    let y_px = ((c.top + c.bottom) / 2.0 - pill / 2.0).max(0.0);
    Some((
        (x_px / c.screen_width * 100.0).clamp(-50.0, 50.0),
        (y_px / c.screen_height * 100.0).clamp(0.0, 100.0),
    ))
}

/// Returns (measured in the natural orientation, changed). `old` is the size
/// stored earlier (in the natural orientation when the rotation is known).
pub fn resolution(
    old: (i64, i64),
    old_density: f64,
    now: (i64, i64),
    density: f64,
    rotation: Option<i64>,
) -> (bool, bool) {
    let natural = match rotation {
        Some(r) => !sideways(r),
        None => now.0 <= now.1,
    };
    if !natural {
        return (false, false);
    }
    let density_changed = old_density > 0.0 && (density - old_density).abs() > 0.01;
    // Width only: the height can differ by the navigation bar on older Android.
    let old_width = if rotation.is_some() {
        old.0
    } else {
        old.0.min(old.1)
    };
    let changed = old.0 != 0 && (now.0 != old_width || density_changed);
    (true, changed)
}

pub struct VisIn {
    pub landscape: bool,
    pub screen_locked: bool,
    pub keyguard_locked: bool,
    pub enable_on_lockscreen: bool,
    pub screenshot: bool,
}

pub fn visible(v: &VisIn) -> bool {
    let locked = !v.enable_on_lockscreen && (v.screen_locked || v.keyguard_locked);
    !(v.landscape || locked || v.screenshot)
}

pub struct LockIn {
    pub screen_locked: bool,
    pub keyguard_locked: bool,
    pub interactive: bool,
    pub own_package: bool,
    pub enable_on_lockscreen: bool,
}

/// Returns (screen locked, re-check visibility).
pub fn lock(event: &str, l: &LockIn) -> (bool, bool) {
    match event {
        // Woke up before the lock kicked in: no USER_PRESENT comes, so show it here.
        "screen_on" => (l.keyguard_locked, true),
        "user_present" => (false, true),
        "screen_off" => (true, true),
        "window" => {
            // Our own windows (settings) and a dark screen (lock may still be
            // pending) tell nothing new.
            if l.enable_on_lockscreen
                || l.own_package
                || !l.interactive
                || l.keyguard_locked == l.screen_locked
            {
                (l.screen_locked, false)
            } else {
                (l.keyguard_locked, true)
            }
        }
        _ => (l.screen_locked, false),
    }
}

pub fn expanded(w: i64, h: i64, screen_w: i64, min_height: i64) -> bool {
    w as f64 > screen_w as f64 * 0.6 || h as f64 > min_height as f64 * 1.5
}

/// Returns (x, y, size) of the bubble.
pub fn bubble(
    ix: i64,
    iy: i64,
    iw: i64,
    ih: i64,
    size: i64,
    spacing: i64,
    screen_w: i64,
) -> (i64, i64, i64) {
    let offset = iw / 2 + spacing + size / 2;
    let right = ix + offset;
    let x = if right + size / 2 > screen_w / 2 {
        ix - offset
    } else {
        right
    };
    (x, iy + (ih - size) / 2, size)
}

pub struct AnimIn {
    pub height: i64,
    pub width: i64,
    pub expanded: bool,
    pub expanded_prev: bool,
    pub last_min_size: i64,
    pub min_width: i64,
    pub measured_width: i64,
    pub x: i64,
    pub smooth: bool,
}

#[derive(Debug, PartialEq)]
pub struct AnimTarget {
    pub height: i64,
    pub width: i64,
    pub wrap_after: bool,
    pub x: i64,
    pub last_min_size: i64,
    pub duration_ms: i64,
    pub x_duration_ms: i64,
    pub overshoot: f64,
}

pub fn animate(a: &AnimIn) -> AnimTarget {
    let mut width = a.width;
    if !a.expanded && width == WRAP_CONTENT {
        // Shrink to the pill's last width, never below the Width setting.
        width = a.last_min_size.max(a.min_width);
    }
    // Remember the pill width when it opens, to shrink back to it later.
    let last_min_size = if a.expanded && !a.expanded_prev && a.measured_width > 0 {
        a.measured_width
    } else {
        a.last_min_size
    };
    let (duration_ms, overshoot) = match (a.smooth, width != 0) {
        (true, true) => (if a.expanded { 450 } else { 380 }, 0.8),
        (true, false) => (if a.expanded { 450 } else { 380 }, 0.0),
        (false, true) => (800, 1.0),
        (false, false) => (800, 0.0),
    };
    AnimTarget {
        height: a.height.max(1),
        width,
        wrap_after: a.width == WRAP_CONTENT,
        x: if a.expanded { 0 } else { a.x },
        last_min_size,
        duration_ms,
        x_duration_ms: if a.smooth { duration_ms } else { 500 },
        overshoot,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m(density: f64, w: i64, h: i64, s: Value) -> Value {
        handle(
            "metrics",
            &json!({ "density": density, "width": w, "height": h, "settings": s }),
        )
        .unwrap()
    }

    #[test]
    fn defaults_83_40_50() {
        let v = m(3.0, 1080, 2400, json!({}));
        assert_eq!(v["min_width"], 249);
        assert_eq!(v["min_height"], 120);
        assert_eq!(v["gap"], 150);
        assert_eq!(v["x"], 0);
        // 0.67 % of 2400.
        assert_eq!(v["y"], 16);
        assert_eq!(v["cover_size"], 78);
        assert_eq!(v["expanded_width"], 1080 - 45);
        // A wide screen (tablet, unfolded foldable) is capped at 480 dp,
        // a phone at WQHD+ is not.
        let wide = m(2.625, 2208, 1840, json!({}));
        assert_eq!(wide["expanded_width"], dp(MAX_EXPANDED_DP, 2.625));
        let phone = m(4.0, 1440, 3200, json!({}));
        assert_eq!(phone["expanded_width"], 1440 - 60);
        assert_eq!(v["bounce_width"], 249 + 60);
        assert_eq!(v["bounce_height"], 180);
        assert_eq!(v["bubble_spacing"], 18);
    }

    #[test]
    fn settings_and_camera_default() {
        let v = m(
            2.75,
            1080,
            2340,
            json!({ "overlay_w": 100.7, "overlay_h": 35.9, "overlay_gap": 20.0, "overlay_x": -10.0, "overlay_y": 1.5 }),
        );
        // Truncated to whole dp first, like the old (int) cast.
        assert_eq!(v["min_width"], 275);
        assert_eq!(v["min_height"], 96);
        assert_eq!(v["gap"], 55);
        assert_eq!(v["x"], -108);
        assert_eq!(v["y"], 35);
        let v = handle(
            "metrics",
            &json!({ "density": 3.0, "width": 1080, "height": 2400, "default_x": 12.5, "default_y": 1.0 }),
        )
        .unwrap();
        assert_eq!(v["x"], 135);
        assert_eq!(v["y"], 24);
        // The user's own position wins over the camera.
        let v = handle(
            "metrics",
            &json!({ "density": 3.0, "width": 1080, "height": 2400, "default_x": 12.5, "settings": { "overlay_x": 0.0 } }),
        )
        .unwrap();
        assert_eq!(v["x"], 0);
    }

    #[test]
    fn metrics_are_clamped() {
        let v = m(
            2.0,
            1000,
            2000,
            json!({ "overlay_w": 1.0, "overlay_h": 2.0, "overlay_gap": -40.0, "overlay_x": 90.0, "overlay_y": -3.0 }),
        );
        assert_eq!(v["min_width"], 48);
        assert_eq!(v["min_height"], 32);
        assert_eq!(v["gap"], 0);
        assert_eq!(v["x"], 500);
        assert_eq!(v["y"], 0);
        let v = m(
            2.0,
            1000,
            2000,
            json!({ "overlay_w": 9000.0, "overlay_h": 9000.0, "overlay_y": 400.0 }),
        );
        assert_eq!(v["min_width"], 400);
        assert_eq!(v["min_height"], 200);
        assert_eq!(v["y"], 2000);
        // Wrong types and missing density fall back to defaults.
        let v = handle(
            "metrics",
            &json!({ "density": "x", "settings": { "overlay_w": "big" } }),
        )
        .unwrap();
        assert_eq!(v["min_width"], 83);
        assert_eq!(v["min_height"], 40);
    }

    #[test]
    fn cover_size_rounds() {
        assert_eq!(cover_size(120), 78);
        assert_eq!(cover_size(110), 72); // 71.5 rounds up
        assert_eq!(cover_size(0), 0);
    }

    #[test]
    fn portrait_swaps_when_sideways() {
        assert_eq!(portrait(2400, 1080, None), (1080, 2400));
        assert_eq!(portrait(1080, 2400, None), (1080, 2400));
        assert_eq!(
            handle("portrait", &json!({ "width": 3, "height": 2 })).unwrap(),
            json!({ "width": 2, "height": 3 })
        );
    }

    #[test]
    fn cutout_centre_camera() {
        // Centred punch hole, 1080 × 2400, 3x, 40 dp pill.
        let c = CutoutIn {
            left: 500.0,
            top: 30.0,
            right: 580.0,
            bottom: 110.0,
            screen_width: 1080.0,
            screen_height: 2400.0,
            pill_height_dp: 40.0,
            density: 3.0,
            rotation: None,
        };
        let (x, y) = cutout(&c).unwrap();
        assert_eq!(x, 0.0);
        // Camera centre 70 px, pill 120 px tall: pill top at 10 px.
        assert!((y - 10.0 / 2400.0 * 100.0).abs() < 1e-9);
        // Camera higher than half the pill: the top stops at 0.
        let high = CutoutIn {
            top: 0.0,
            bottom: 40.0,
            ..c
        };
        assert_eq!(cutout(&high).unwrap().1, 0.0);
        // Off-centre camera (Samsung-style left punch hole) and a smaller pill.
        let c = CutoutIn {
            left: 100.0,
            right: 180.0,
            top: 60.0,
            bottom: 140.0,
            pill_height_dp: 20.0,
            ..c
        };
        let (x, y) = cutout(&c).unwrap();
        assert!((x - (-400.0 / 1080.0 * 100.0)).abs() < 1e-9);
        assert!((y - (70.0 / 2400.0 * 100.0)).abs() < 1e-9);
    }

    fn cut(
        left: f64,
        top: f64,
        right: f64,
        bottom: f64,
        w: f64,
        h: f64,
        rotation: Option<i64>,
    ) -> CutoutIn {
        CutoutIn {
            left,
            top,
            right,
            bottom,
            screen_width: w,
            screen_height: h,
            pill_height_dp: 40.0,
            density: 3.0,
            rotation,
        }
    }

    #[test]
    fn natural_size_with_rotation() {
        // 1440 × 3200 phone: portrait natural, swapped only when sideways.
        assert_eq!(portrait(1440, 3200, Some(0)), (1440, 3200));
        assert_eq!(portrait(1440, 3200, Some(180)), (1440, 3200));
        assert_eq!(portrait(3200, 1440, Some(90)), (1440, 3200));
        assert_eq!(portrait(3200, 1440, Some(270)), (1440, 3200));
        // 2208 × 1840 foldable inner screen / tablet: landscape is natural.
        assert_eq!(portrait(2208, 1840, Some(0)), (2208, 1840));
        assert_eq!(portrait(1840, 2208, Some(90)), (2208, 1840));
        assert_eq!(portrait(2208, 1840, Some(180)), (2208, 1840));
        // Unknown rotation values fall back to the portrait rule.
        let v = handle(
            "portrait",
            &json!({ "width": 2208, "height": 1840, "rotation": 45 }),
        )
        .unwrap();
        assert_eq!(v, json!({ "width": 1840, "height": 2208 }));
        let v = handle(
            "portrait",
            &json!({ "width": 2208, "height": 1840, "rotation": 0 }),
        )
        .unwrap();
        assert_eq!(v, json!({ "width": 2208, "height": 1840 }));
        let v = handle(
            "portrait",
            &json!({ "width": 1840, "height": 2208, "rotation": 270 }),
        )
        .unwrap();
        assert_eq!(v, json!({ "width": 2208, "height": 1840 }));
        assert!(sideways(90) && sideways(270) && !sideways(0) && !sideways(180));
    }

    #[test]
    fn cutout_natural_landscape() {
        // 2208 × 1840 inner screen, camera on the top edge right of centre.
        let c = cut(1560.0, 20.0, 1640.0, 100.0, 2208.0, 1840.0, Some(0));
        let (x, y) = cutout(&c).unwrap();
        assert!((x - (496.0 / 2208.0 * 100.0)).abs() < 1e-9);
        // Camera centre 60 px, pill 120 px: the top stops at 0.
        assert_eq!(y, 0.0);
        // Same screen turned sideways: the top edge isn't the camera's edge.
        let c = cut(1560.0, 20.0, 1640.0, 100.0, 1840.0, 2208.0, Some(90));
        assert!(cutout(&c).is_none());
        // Without the rotation the old rule (portrait only) applies.
        let c = cut(1560.0, 20.0, 1640.0, 100.0, 2208.0, 1840.0, None);
        assert!(cutout(&c).is_none());
        let v = handle(
            "cutout",
            &json!({ "left": 1060, "top": 0, "right": 1148, "bottom": 80, "screen_width": 2208,
                     "screen_height": 1840, "rotation": 0, "density": 2.0 }),
        )
        .unwrap();
        assert_eq!(v["found"], true);
        assert_eq!(v["x"], 0.0);
    }

    #[test]
    fn cutout_portrait_rotation_known() {
        // 1440 × 3200, centred punch hole.
        let c = cut(684.0, 36.0, 756.0, 108.0, 1440.0, 3200.0, Some(0));
        let (x, y) = cutout(&c).unwrap();
        assert_eq!(x, 0.0);
        assert!((y - 12.0 / 3200.0 * 100.0).abs() < 1e-9);
        // Upside down or sideways: measure later.
        assert!(cutout(&cut(684.0, 36.0, 756.0, 108.0, 1440.0, 3200.0, Some(180))).is_none());
        assert!(cutout(&cut(684.0, 36.0, 756.0, 108.0, 3200.0, 1440.0, Some(270))).is_none());
    }

    #[test]
    fn cutout_none_left_corner_and_waterfall() {
        // No cutout: an empty rect.
        assert!(cutout(&cut(0.0, 0.0, 0.0, 0.0, 1440.0, 3200.0, Some(0))).is_none());
        // Left corner punch hole.
        let (x, y) = cutout(&cut(40.0, 40.0, 120.0, 120.0, 1440.0, 3200.0, Some(0))).unwrap();
        assert!((x - (-640.0 / 1440.0 * 100.0)).abs() < 1e-9);
        assert!((y - 20.0 / 3200.0 * 100.0).abs() < 1e-9);
        // Waterfall (curved edge) phones reporting a thin full-width strip:
        // centred, at the very top.
        let (x, y) = cutout(&cut(0.0, 0.0, 1440.0, 10.0, 1440.0, 3200.0, Some(0))).unwrap();
        assert_eq!((x, y), (0.0, 0.0));
        // A strip down a side edge only (no top part) is no camera.
        assert!(cutout(&cut(0.0, 0.0, 0.0, 3200.0, 1440.0, 3200.0, Some(0))).is_none());
    }

    #[test]
    fn resolution_with_rotation() {
        // Landscape-native inner screen: natural, so it's measured.
        assert_eq!(
            resolution((904, 2316), 2.625, (2208, 1840), 2.625, Some(0)),
            (true, true)
        );
        assert_eq!(
            resolution((2208, 1840), 2.625, (2208, 1840), 2.625, Some(0)),
            (true, false)
        );
        assert_eq!(
            resolution((2208, 1840), 2.625, (2208, 1840), 2.625, Some(180)),
            (true, false)
        );
        // Sideways from natural: wait.
        assert_eq!(
            resolution((2208, 1840), 2.625, (1840, 2208), 2.625, Some(90)),
            (false, false)
        );
        // Portrait phone, WQHD+ to FHD+.
        assert_eq!(
            resolution((1440, 3200), 3.5, (1080, 2400), 2.625, Some(0)),
            (true, true)
        );
        assert_eq!(
            resolution((1440, 3200), 3.5, (3200, 1440), 3.5, Some(270)),
            (false, false)
        );
        let v = handle(
            "resolution",
            &json!({ "old_width": 2208, "old_height": 1840, "old_density": 2.0, "width": 2208,
                     "height": 1840, "density": 2.0, "rotation": 0 }),
        )
        .unwrap();
        assert_eq!(v, json!({ "portrait": true, "changed": false }));
    }

    #[test]
    fn cutout_missing_or_bad() {
        let base = json!({ "left": 0, "top": 0, "right": 0, "bottom": 0, "screen_width": 1080, "screen_height": 2400 });
        assert_eq!(handle("cutout", &base).unwrap(), json!({ "found": false }));
        let v = json!({ "left": 10, "top": 0, "right": 20, "bottom": 10, "screen_width": 0, "screen_height": 2400 });
        assert_eq!(handle("cutout", &v).unwrap()["found"], false);
        let v = json!({ "left": 10, "top": 0, "right": 20, "bottom": 10, "screen_width": 1080, "screen_height": 2400 });
        assert_eq!(handle("cutout", &v).unwrap()["found"], true);
        // Measured sideways: no default from it.
        let v = json!({ "left": 10, "top": 0, "right": 20, "bottom": 10, "screen_width": 2400, "screen_height": 1080 });
        assert_eq!(handle("cutout", &v).unwrap()["found"], false);
        // Far outside the screen: clamped to the slider range.
        let v = json!({ "left": 5000, "top": 0, "right": 5100, "bottom": 10, "screen_width": 1080, "screen_height": 2400 });
        assert_eq!(handle("cutout", &v).unwrap()["x"], 50.0);
    }

    #[test]
    fn resolution_change_detection() {
        // First measurement: nothing to compare with.
        assert_eq!(
            resolution((0, 0), 0.0, (1080, 2400), 3.0, None),
            (true, false)
        );
        // Same.
        assert_eq!(
            resolution((1080, 2400), 3.0, (1080, 2400), 3.0, None),
            (true, false)
        );
        // FHD+ -> WQHD+.
        assert_eq!(
            resolution((1080, 2400), 3.0, (1440, 3200), 4.0, None),
            (true, true)
        );
        // Only the display size (density) changed.
        assert_eq!(
            resolution((1080, 2400), 2.625, (1080, 2400), 3.0, None),
            (true, true)
        );
        assert_eq!(
            resolution((1080, 2400), 3.0, (1080, 2400), 3.005, None),
            (true, false)
        );
        // Still sideways: wait for portrait.
        assert_eq!(
            resolution((1080, 2400), 3.0, (2400, 1080), 3.0, None),
            (false, false)
        );
        // Old metrics stored sideways compare by their short side.
        assert_eq!(
            resolution((2400, 1080), 3.0, (1080, 2400), 3.0, None),
            (true, false)
        );
        // Foldable: inner screen.
        assert_eq!(
            resolution((904, 2316), 2.625, (1812, 2176), 2.625, None),
            (true, true)
        );
    }

    #[test]
    fn visibility_rule() {
        let v = |landscape, sl, kg, en, shot| {
            visible(&VisIn {
                landscape,
                screen_locked: sl,
                keyguard_locked: kg,
                enable_on_lockscreen: en,
                screenshot: shot,
            })
        };
        assert!(v(false, false, false, false, false));
        assert!(!v(true, false, false, false, false));
        assert!(!v(false, true, false, false, false));
        assert!(!v(false, false, true, false, false));
        assert!(v(false, true, true, true, false));
        assert!(!v(true, true, true, true, false));
        assert!(!v(false, false, false, true, true));
        assert_eq!(
            handle("visibility", &json!({})).unwrap(),
            json!({ "visible": true })
        );
        let vis = |a: Value| handle("visibility", &a).unwrap()["visible"].clone();
        // Landscape-native screen (tablet, foldable inner screen) upright: shown,
        // although the configuration says landscape.
        assert_eq!(vis(json!({ "landscape": true, "rotation": 0 })), true);
        assert_eq!(vis(json!({ "landscape": true, "rotation": 180 })), true);
        // The same screen turned to portrait is sideways from its natural orientation.
        assert_eq!(vis(json!({ "landscape": false, "rotation": 90 })), false);
        // Portrait phone turned sideways.
        assert_eq!(vis(json!({ "landscape": true, "rotation": 270 })), false);
        // Unknown rotation: the configuration decides.
        assert_eq!(vis(json!({ "landscape": true, "rotation": -1 })), false);
        assert_eq!(vis(json!({ "landscape": false, "rotation": -1 })), true);
        // Locked still hides.
        assert_eq!(vis(json!({ "rotation": 0, "screen_locked": true })), false);
    }

    #[test]
    fn lock_events() {
        let l = |sl, kg, inter, own, en| LockIn {
            screen_locked: sl,
            keyguard_locked: kg,
            interactive: inter,
            own_package: own,
            enable_on_lockscreen: en,
        };
        assert_eq!(
            lock("screen_on", &l(true, true, true, false, false)),
            (true, true)
        );
        assert_eq!(
            lock("screen_on", &l(true, false, true, false, false)),
            (false, true)
        );
        assert_eq!(
            lock("user_present", &l(true, true, true, false, false)),
            (false, true)
        );
        assert_eq!(
            lock("screen_off", &l(false, false, true, false, false)),
            (true, true)
        );
        // Window backup: unlocked late.
        assert_eq!(
            lock("window", &l(true, false, true, false, false)),
            (false, true)
        );
        // No change, our own window, screen off, or shown on the lock screen anyway.
        assert_eq!(
            lock("window", &l(true, true, true, false, false)),
            (true, false)
        );
        assert_eq!(
            lock("window", &l(true, false, true, true, false)),
            (true, false)
        );
        assert_eq!(
            lock("window", &l(true, false, false, false, false)),
            (true, false)
        );
        assert_eq!(
            lock("window", &l(true, false, true, false, true)),
            (true, false)
        );
        assert_eq!(
            lock("other", &l(true, false, true, false, false)),
            (true, false)
        );
        let v = handle(
            "lock",
            &json!({ "event": "window", "screen_locked": false, "keyguard_locked": true }),
        )
        .unwrap();
        assert_eq!(v, json!({ "screen_locked": true, "apply": true }));
    }

    #[test]
    fn expanded_rule() {
        assert!(!expanded(300, 120, 1080, 120));
        assert!(expanded(700, 120, 1080, 120));
        assert!(expanded(300, 181, 1080, 120));
        assert!(!expanded(648, 180, 1080, 120));
    }

    #[test]
    fn bubble_goes_right_or_left() {
        // Centred island: room on the right.
        assert_eq!(bubble(0, 30, 300, 120, 120, 18, 1080), (228, 30, 120));
        // Island far right: bubble on the left.
        assert_eq!(bubble(300, 30, 300, 120, 120, 18, 1080), (72, 30, 120));
        // Taller island: bubble vertically centred.
        assert_eq!(bubble(0, 30, 300, 160, 120, 18, 1080).1, 50);
    }

    #[test]
    fn animation_targets() {
        let base = AnimIn {
            height: 120,
            width: WRAP_CONTENT,
            expanded: false,
            expanded_prev: false,
            last_min_size: 300,
            min_width: 249,
            measured_width: 1035,
            x: 40,
            smooth: true,
        };
        let t = animate(&base);
        assert_eq!(
            (t.width, t.wrap_after, t.x, t.duration_ms, t.overshoot),
            (300, true, 40, 380, 0.8)
        );
        assert_eq!(t.last_min_size, 300);
        // Pill narrower than the Width setting: at least the setting.
        let t = animate(&AnimIn {
            last_min_size: 100,
            ..base
        });
        assert_eq!(t.width, 249);
        // Opening: remembers the pill width, moves to the centre.
        let open = AnimIn {
            height: 600,
            width: 1035,
            expanded: true,
            measured_width: 310,
            ..base
        };
        let t = animate(&open);
        assert_eq!(
            (t.width, t.wrap_after, t.x, t.last_min_size, t.duration_ms),
            (1035, false, 0, 310, 450)
        );
        // Resizing while open keeps the remembered width.
        let t = animate(&AnimIn {
            expanded_prev: true,
            ..open
        });
        assert_eq!(t.last_min_size, 300);
        // Classic animation.
        let t = animate(&AnimIn {
            smooth: false,
            ..base
        });
        assert_eq!(
            (t.duration_ms, t.x_duration_ms, t.overshoot),
            (800, 500, 1.0)
        );
        // Width 0: no overshoot.
        let t = animate(&AnimIn { width: 0, ..base });
        assert_eq!(t.overshoot, 0.0);
        // Never a zero height window.
        assert_eq!(animate(&AnimIn { height: 0, ..base }).height, 1);
        let v = handle(
            "animate",
            &json!({ "width": -2, "last_min_size": 200, "min_width": 100 }),
        )
        .unwrap();
        assert_eq!(v["width"], 200);
        assert_eq!(v["wrap_after"], true);
    }

    #[test]
    fn bad_input_never_panics() {
        for op in [
            "metrics",
            "portrait",
            "cutout",
            "resolution",
            "visibility",
            "lock",
            "expanded",
            "bubble",
            "animate",
        ] {
            assert!(handle(op, &Value::Null).is_some());
            assert!(handle(op, &json!({ "width": "x", "density": -1, "settings": 4 })).is_some());
        }
        assert!(handle("nope", &json!({})).is_none());
    }
}

//! Colour rules shared by the whole app.
//!
//! Colours travel as Java `int` ARGB values (e.g. `0xFF000000` is opaque black,
//! sent as `-16777216`). Inputs may be signed or unsigned; answers are always the
//! signed Java form, so `JSONObject.optInt` reads them directly.
//!
//! Operations (`args` → answer):
//! - `color.parse` `{hex}` → `{valid, color, hex}`. Accepts `#RRGGBB` and
//!   `#AARRGGBB` in any case (surrounding spaces ignored). `#RRGGBB` is opaque.
//!   `hex` is the normalised `#AARRGGBB` (upper case). Invalid → `{valid:false}`.
//! - `color.format` `{color}` → `{hex}` (`#AARRGGBB`) and `{rgb}` (`#RRGGBB`).
//! - `color.is_dark` `{color}` → `{dark}`: perceived brightness below half
//!   (0.299 R + 0.587 G + 0.114 B), alpha ignored.
//! - `color.text` `{color}` → `{color, dark}`: white text on dark colours,
//!   black text on light ones.
//! - `color.lighten` / `color.darken` `{color, amount}` → `{color}`: mixes
//!   `amount` (0..1, clamped) of white / black in, keeping alpha.
//! - `color.tone` `{color}` → `{color}`: the island tone of any colour (rich and
//!   dark: saturation at most 0.85, brightness kept within 0.18..0.40).
//! - `color.wallpaper` `{colors:[c,...]}` → `{found, color}`: the most colourful
//!   of the wallpaper's main colours (primary first on ties), in island tone.
//! - `color.album` `{pixels:[c,...]}` → `{found, color}`: island colour from album
//!   art pixels (a small downscaled copy, e.g. 24×24): average of the colourful
//!   pixels (saturation > 0.3, brightness > 0.25) when there are at least 8,
//!   otherwise of all pixels, in island tone.
//! - `color.island` `{color, wallpaper_color, wallpaper, override}` →
//!   `{color, base, text_color, dark}`: the colour the island shows. `base` is the
//!   user's colour, or the wallpaper tone when "Material You" is on and the
//!   wallpaper colour is known; `color` is the plugin override (album art) when
//!   set, else `base`.
//! - `color.mode` `{wallpaper_color}` → `{user_color_applies,
//!   wallpaper_change_rebuilds}`: while the island follows the wallpaper
//!   ("Material You" on), a colour picked in the appearance screen is only saved,
//!   and a new wallpaper rebuilds the island; otherwise the other way round.

use crate::args;
use serde_json::{json, Value};

pub const WHITE: u32 = 0xFFFF_FFFF;
pub const BLACK: u32 = 0xFF00_0000;

pub fn handle(op: &str, a: &Value) -> Option<Value> {
    let c = || color_arg(a, "color").unwrap_or(BLACK);
    Some(match op {
        "parse" => match parse_hex(args::str(a, "hex")) {
            Some(v) => json!({ "valid": true, "color": jint(v), "hex": to_hex(v) }),
            None => json!({ "valid": false }),
        },
        "format" => json!({ "hex": to_hex(c()), "rgb": to_rgb_hex(c()) }),
        "is_dark" => json!({ "dark": is_dark(c()) }),
        "text" => json!({ "color": jint(text_color(c())), "dark": is_dark(c()) }),
        "lighten" => json!({ "color": jint(lighten(c(), args::f64(a, "amount", 0.0))) }),
        "darken" => json!({ "color": jint(darken(c(), args::f64(a, "amount", 0.0))) }),
        "tone" => json!({ "color": jint(island_tone(c())) }),
        "wallpaper" => found(wallpaper_color(&colors_arg(a, "colors"))),
        "album" => found(album_color(&colors_arg(a, "pixels"))),
        "island" => {
            let base = base_color(
                color_arg(a, "color").unwrap_or(BLACK),
                args::bool(a, "wallpaper_color"),
                color_arg(a, "wallpaper"),
            );
            let shown = color_arg(a, "override").unwrap_or(base);
            json!({
                "color": jint(shown),
                "base": jint(base),
                "text_color": jint(text_color(shown)),
                "dark": is_dark(shown),
            })
        }
        "mode" => {
            let follow = args::bool(a, "wallpaper_color");
            json!({ "user_color_applies": !follow, "wallpaper_change_rebuilds": follow })
        }
        _ => return None,
    })
}

fn found(c: Option<u32>) -> Value {
    match c {
        Some(c) => json!({ "found": true, "color": jint(c) }),
        None => json!({ "found": false }),
    }
}

/// The signed Java form of an ARGB colour.
pub fn jint(c: u32) -> i64 {
    c as i32 as i64
}

/// Reads a colour that may be sent signed (Java int) or unsigned.
pub fn color_arg(a: &Value, k: &str) -> Option<u32> {
    a.get(k).and_then(as_color)
}

fn as_color(v: &Value) -> Option<u32> {
    if let Some(i) = v.as_i64() {
        // Anything outside the 32-bit range is not a colour.
        if (i32::MIN as i64..=u32::MAX as i64).contains(&i) {
            return Some(i as u32);
        }
        return None;
    }
    v.as_str().and_then(parse_hex)
}

fn colors_arg(a: &Value, k: &str) -> Vec<u32> {
    a.get(k)
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(as_color).collect())
        .unwrap_or_default()
}

fn channels(c: u32) -> (u32, u32, u32, u32) {
    (
        (c >> 24) & 0xFF,
        (c >> 16) & 0xFF,
        (c >> 8) & 0xFF,
        c & 0xFF,
    )
}

fn argb(a: u32, r: u32, g: u32, b: u32) -> u32 {
    (a.min(255) << 24) | (r.min(255) << 16) | (g.min(255) << 8) | b.min(255)
}

/// `#RRGGBB` or `#AARRGGBB`, any case.
pub fn parse_hex(s: &str) -> Option<u32> {
    let hex = s.trim().strip_prefix('#')?;
    if !(hex.len() == 6 || hex.len() == 8) || !hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let v = u32::from_str_radix(hex, 16).ok()?;
    Some(if hex.len() == 6 { 0xFF00_0000 | v } else { v })
}

pub fn to_hex(c: u32) -> String {
    format!("#{c:08X}")
}

pub fn to_rgb_hex(c: u32) -> String {
    format!("#{:06X}", c & 0x00FF_FFFF)
}

pub fn is_dark(c: u32) -> bool {
    let (_, r, g, b) = channels(c);
    let darkness = 1.0 - (0.299 * r as f64 + 0.587 * g as f64 + 0.114 * b as f64) / 255.0;
    darkness >= 0.5
}

pub fn text_color(c: u32) -> u32 {
    if is_dark(c) {
        WHITE
    } else {
        BLACK
    }
}

fn mix(c: u32, toward: u32, amount: f64) -> u32 {
    let t = if amount.is_finite() {
        amount.clamp(0.0, 1.0)
    } else {
        0.0
    };
    let (a, r, g, b) = channels(c);
    let ch = |from: u32| (from as f64 + (toward as f64 - from as f64) * t).round() as u32;
    argb(a, ch(r), ch(g), ch(b))
}

pub fn lighten(c: u32, amount: f64) -> u32 {
    mix(c, 255, amount)
}

pub fn darken(c: u32, amount: f64) -> u32 {
    mix(c, 0, amount)
}

/// Same as Android's `Color.colorToHSV`: hue 0..360, saturation and value 0..1.
pub fn to_hsv(c: u32) -> [f32; 3] {
    let (_, r, g, b) = channels(c);
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    let delta = max - min;
    let v = max as f32 / 255.0;
    if delta == 0 {
        return [0.0, 0.0, v];
    }
    let s = delta as f32 / max as f32;
    let d = delta as f32;
    let diff = |x: u32, y: u32| (x as f32 - y as f32) / d;
    let mut h = if r == max {
        diff(g, b)
    } else if g == max {
        2.0 + diff(b, r)
    } else {
        4.0 + diff(r, g)
    };
    h *= 60.0;
    if h < 0.0 {
        h += 360.0;
    }
    [h, s, v]
}

/// Same as Android's `Color.HSVToColor` (opaque).
pub fn from_hsv(hsv: [f32; 3]) -> u32 {
    let s = hsv[1].clamp(0.0, 1.0);
    let v = hsv[2].clamp(0.0, 1.0);
    let v_byte = (v * 255.0).round() as u32;
    if s.abs() <= 1.0 / 4096.0 {
        return argb(255, v_byte, v_byte, v_byte);
    }
    let hx = if !(0.0..360.0).contains(&hsv[0]) {
        0.0
    } else {
        hsv[0] / 60.0
    };
    let w = hx.floor();
    let f = hx - w;
    let p = ((1.0 - s) * v * 255.0).round() as u32;
    let q = ((1.0 - s * f) * v * 255.0).round() as u32;
    let t = ((1.0 - s * (1.0 - f)) * v * 255.0).round() as u32;
    let (r, g, b) = match w as u32 {
        0 => (v_byte, t, p),
        1 => (q, v_byte, p),
        2 => (p, v_byte, t),
        3 => (p, q, v_byte),
        4 => (t, p, v_byte),
        _ => (v_byte, p, q),
    };
    argb(255, r, g, b)
}

/// Rich and dark enough for white text and controls on top.
pub fn island_tone(c: u32) -> u32 {
    let mut hsv = to_hsv(c);
    hsv[1] = hsv[1].min(0.85);
    hsv[2] = hsv[2].clamp(0.18, 0.40);
    from_hsv(hsv)
}

/// Most colourful wallpaper colour; the first one wins a tie.
pub fn wallpaper_color(colors: &[u32]) -> Option<u32> {
    let mut best: Option<(u32, f32)> = None;
    for &c in colors {
        let s = to_hsv(c)[1];
        if best.map_or(true, |(_, bs)| s > bs) {
            best = Some((c, s));
        }
    }
    best.map(|(c, _)| island_tone(c))
}

pub fn album_color(pixels: &[u32]) -> Option<u32> {
    if pixels.is_empty() {
        return None;
    }
    let (mut all, mut rich) = ([0u64; 3], [0u64; 3]);
    let mut n_rich = 0u64;
    for &px in pixels {
        let (_, r, g, b) = channels(px);
        let rgb = [r as u64, g as u64, b as u64];
        for i in 0..3 {
            all[i] += rgb[i];
        }
        let hsv = to_hsv(px);
        if hsv[1] > 0.3 && hsv[2] > 0.25 {
            for i in 0..3 {
                rich[i] += rgb[i];
            }
            n_rich += 1;
        }
    }
    let (sum, n) = if n_rich >= 8 {
        (rich, n_rich)
    } else {
        (all, pixels.len() as u64)
    };
    let avg = argb(
        255,
        (sum[0] / n) as u32,
        (sum[1] / n) as u32,
        (sum[2] / n) as u32,
    );
    Some(island_tone(avg))
}

/// The island's own colour before any plugin override.
pub fn base_color(user: u32, follow_wallpaper: bool, wallpaper: Option<u32>) -> u32 {
    match (follow_wallpaper, wallpaper) {
        (true, Some(w)) => w,
        _ => user,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(op: &str, a: Value) -> Value {
        handle(op, &a).expect("known op")
    }

    #[test]
    fn parses_both_hex_forms_in_any_case() {
        assert_eq!(parse_hex("#D71921"), Some(0xFFD7_1921));
        assert_eq!(parse_hex("#d71921"), Some(0xFFD7_1921));
        assert_eq!(parse_hex("#80ff0000"), Some(0x80FF_0000));
        assert_eq!(parse_hex(" #FFFFFF "), Some(WHITE));
        assert_eq!(parse_hex("#00000000"), Some(0));
    }

    #[test]
    fn rejects_bad_hex() {
        for s in [
            "",
            "#",
            "D71921",
            "#FFF",
            "#FFFFF",
            "#GG0000",
            "#FFFFFFF",
            "#+1234567",
            "#FFFFFFFFF",
            "#ＦＦ0000",
        ] {
            assert_eq!(parse_hex(s), None, "{s}");
        }
        assert_eq!(
            run("parse", json!({ "hex": "nope" })),
            json!({ "valid": false })
        );
        assert_eq!(run("parse", json!({})), json!({ "valid": false }));
    }

    #[test]
    fn parse_answers_java_ints_and_normalised_hex() {
        let v = run("parse", json!({ "hex": "#ff000000" }));
        assert_eq!(v["valid"], true);
        assert_eq!(v["color"], -16777216);
        assert_eq!(v["hex"], "#FF000000");
        let v = run("parse", json!({ "hex": "#ffffff" }));
        assert_eq!(v["color"], -1);
    }

    #[test]
    fn format_round_trips() {
        let v = run("format", json!({ "color": -14_214_879 }));
        assert_eq!(v["hex"], "#FF271921");
        assert_eq!(v["rgb"], "#271921");
        assert_eq!(parse_hex(v["hex"].as_str().unwrap()), Some(0xFF27_1921));
    }

    #[test]
    fn colours_can_be_signed_unsigned_or_hex() {
        let a = json!({ "s": -1, "u": 4294967295u64, "h": "#FFFFFFFF", "big": 99999999999i64, "x": true });
        assert_eq!(color_arg(&a, "s"), Some(WHITE));
        assert_eq!(color_arg(&a, "u"), Some(WHITE));
        assert_eq!(color_arg(&a, "h"), Some(WHITE));
        assert_eq!(color_arg(&a, "big"), None);
        assert_eq!(color_arg(&a, "x"), None);
        assert_eq!(color_arg(&a, "missing"), None);
    }

    #[test]
    fn darkness_matches_the_old_java_rule() {
        assert!(is_dark(BLACK));
        assert!(!is_dark(WHITE));
        assert!(is_dark(0xFFD7_1921)); // Nothing red
        assert!(!is_dark(0xFFFF_FF00)); // yellow
        assert!(is_dark(0xFF00_00FF)); // blue
        assert!(!is_dark(0xFF00_FF00)); // green
                                        // Alpha is ignored.
        assert!(is_dark(0x0000_0000));
        // Exactly half dark counts as dark (darkness >= 0.5).
        assert!(is_dark(0xFF7F_7F7F));
        assert!(!is_dark(0xFF80_8080));
    }

    #[test]
    fn text_colour_contrasts() {
        assert_eq!(text_color(BLACK), WHITE);
        assert_eq!(text_color(WHITE), BLACK);
        let v = run("text", json!({ "color": -16777216 }));
        assert_eq!(v, json!({ "color": -1, "dark": true }));
        // No colour given: treated as black.
        assert_eq!(run("text", json!({}))["color"], -1);
    }

    #[test]
    fn lighten_and_darken_keep_alpha_and_clamp() {
        assert_eq!(lighten(0x8000_0000, 1.0), 0x80FF_FFFF);
        assert_eq!(darken(0xFFFF_FFFF, 1.0), BLACK);
        assert_eq!(lighten(0xFF00_0000, 0.5), 0xFF80_8080);
        assert_eq!(darken(0xFF80_8080, 0.5), 0xFF40_4040);
        assert_eq!(lighten(0xFF12_3456, 0.0), 0xFF12_3456);
        assert_eq!(lighten(0xFF12_3456, -3.0), 0xFF12_3456);
        assert_eq!(darken(0xFF12_3456, 7.0), BLACK);
        assert_eq!(darken(0xFF12_3456, f64::NAN), 0xFF12_3456);
    }

    #[test]
    fn hsv_matches_android() {
        assert_eq!(to_hsv(0xFFFF_0000), [0.0, 1.0, 1.0]);
        assert_eq!(to_hsv(0xFF00_FF00), [120.0, 1.0, 1.0]);
        assert_eq!(to_hsv(0xFF00_00FF), [240.0, 1.0, 1.0]);
        assert_eq!(to_hsv(0xFFFF_00FF), [300.0, 1.0, 1.0]);
        assert_eq!(to_hsv(BLACK), [0.0, 0.0, 0.0]);
        let g = to_hsv(0xFF80_8080);
        assert_eq!(g[1], 0.0);
        for c in [
            0xFFD7_1921,
            0xFF12_3456,
            0xFFFF_FF00,
            0xFF00_FFFF,
            0xFFAB_CDEF,
            WHITE,
            BLACK,
        ] {
            assert_eq!(from_hsv(to_hsv(c)), c, "{c:08X}");
        }
        // Out of range hue counts as 0 (red), like Android.
        assert_eq!(from_hsv([400.0, 1.0, 1.0]), 0xFFFF_0000);
        assert_eq!(from_hsv([-5.0, 1.0, 1.0]), 0xFFFF_0000);
    }

    #[test]
    fn island_tone_is_rich_and_dark() {
        // Bright red: brightness capped at 0.40.
        let t = to_hsv(island_tone(0xFFFF_0000));
        assert!((t[2] - 0.4).abs() < 0.01);
        assert!(t[1] <= 0.86);
        // Black is lifted to 0.18 so it still shows a hint of colour.
        let t = to_hsv(island_tone(BLACK));
        assert!((t[2] - 0.18).abs() < 0.01);
        // Already in range: unchanged.
        let mid = from_hsv([200.0, 0.5, 0.3]);
        assert_eq!(island_tone(mid), mid);
        assert!(is_dark(island_tone(WHITE)));
    }

    #[test]
    fn wallpaper_picks_most_colourful() {
        let grey = 0xFF80_8080;
        let blue = 0xFF20_40C0;
        let pale = 0xFFC0_C8D0;
        assert_eq!(
            wallpaper_color(&[grey, blue, pale]),
            Some(island_tone(blue))
        );
        // Tie: the first (primary) colour wins.
        assert_eq!(
            wallpaper_color(&[grey, 0xFF60_6060]),
            Some(island_tone(grey))
        );
        assert_eq!(wallpaper_color(&[]), None);
        let v = run(
            "wallpaper",
            json!({ "colors": [-8355712, null, -14663488] }),
        );
        assert_eq!(v["found"], true);
        assert_eq!(v["color"], jint(island_tone(0xFF20_40C0)));
        assert_eq!(run("wallpaper", json!({})), json!({ "found": false }));
    }

    #[test]
    fn album_uses_colourful_pixels_when_enough() {
        // 8 red pixels and lots of grey: red wins.
        let mut px = vec![0xFF80_8080u32; 100];
        px.extend(std::iter::repeat(0xFFFF_0000).take(8));
        assert_eq!(album_color(&px), Some(island_tone(0xFFFF_0000)));
        // Only 7 colourful pixels: the overall average is used.
        let mut px = vec![0xFF00_0000u32; 1];
        px.extend(std::iter::repeat(0xFFFF_0000).take(7));
        assert_eq!(album_color(&px), Some(island_tone(argb(255, 223, 0, 0))));
        // Dark colourful pixels (value <= 0.25) don't count as colourful.
        let px = vec![0xFF30_0000u32; 50];
        assert_eq!(album_color(&px), Some(island_tone(0xFF30_0000)));
        assert_eq!(album_color(&[]), None);
        assert_eq!(
            run("album", json!({ "pixels": [] })),
            json!({ "found": false })
        );
    }

    #[test]
    fn island_colour_rule() {
        let red = 0xFFD7_1921;
        let wall = 0xFF20_3040;
        let album = 0xFF40_1010;
        assert_eq!(base_color(red, false, Some(wall)), red);
        assert_eq!(base_color(red, true, Some(wall)), wall);
        // Wallpaper colours unknown (old Android): the user's colour stays.
        assert_eq!(base_color(red, true, None), red);
        let v = run(
            "island",
            json!({ "color": jint(red), "wallpaper_color": true, "wallpaper": jint(wall) }),
        );
        assert_eq!(v["color"], jint(wall));
        assert_eq!(v["base"], jint(wall));
        assert_eq!(v["text_color"], jint(WHITE));
        let v = run(
            "island",
            json!({ "color": jint(WHITE), "override": jint(album) }),
        );
        assert_eq!(v["color"], jint(album));
        assert_eq!(v["base"], jint(WHITE));
        assert_eq!(v["text_color"], jint(WHITE));
        let v = run("island", json!({ "color": jint(WHITE) }));
        assert_eq!(v["text_color"], jint(BLACK));
        // Defaults to black.
        assert_eq!(run("island", json!({}))["color"], jint(BLACK));
    }

    #[test]
    fn user_colour_or_wallpaper_mode() {
        assert_eq!(
            run("mode", json!({})),
            json!({ "user_color_applies": true, "wallpaper_change_rebuilds": false })
        );
        assert_eq!(
            run("mode", json!({ "wallpaper_color": true })),
            json!({ "user_color_applies": false, "wallpaper_change_rebuilds": true })
        );
    }

    #[test]
    fn unknown_op_is_none() {
        assert!(handle("nope", &json!({})).is_none());
    }
}

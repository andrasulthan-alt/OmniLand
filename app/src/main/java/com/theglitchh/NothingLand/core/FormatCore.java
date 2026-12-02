package com.theglitchh.NothingLand.core;

import org.json.JSONObject;

/**
 * Typed calls to the Rust core's "format.*" operations (rust/core/src/format.rs):
 * clock and duration text shared by the whole app. Methods return null when the
 * core is unavailable (or the text is not a clock).
 */
public final class FormatCore {
    private FormatCore() {
    }

    /**
     * A duration as "M:SS" / "H:MM:SS". padMinutes gives "MM:SS" like a Chronometer;
     * hours always shows the hours. Negative durations start with "−".
     */
    public static String clock(long ms, boolean padMinutes, boolean hours) {
        JSONObject o = Native.run("format.clock", Native.obj("ms", ms, "pad_minutes", padMinutes, "hours", hours));
        return LiveCore.str(o, "text");
    }

    /** "M:SS" without padding or forced hours. */
    public static String clock(long ms) {
        return clock(ms, false, false);
    }

    /** Milliseconds of "M:SS" / "H:MM:SS" (negative for "-0:05"), or null when it isn't a clock. */
    public static Long parseClock(String text) {
        JSONObject o = Native.run("format.parse_clock", Native.obj("text", text));
        if (o == null || !o.optBoolean("ok", false)) return null;
        long ms = o.optLong("ms", 0);
        return o.optBoolean("negative", false) ? -ms : ms;
    }

    /** The trimmed text when it is only a clock of at most 9 characters, else null. */
    public static String clockOnly(String text) {
        return LiveCore.str(Native.run("format.clock_only", Native.obj("text", text)), "text");
    }

    /** "42%", or "" when max is 0 or less; null when the core is unavailable. */
    public static String percent(long value, long max) {
        return LiveCore.str(Native.run("format.percent", Native.obj("value", value, "max", max)), "text");
    }
}

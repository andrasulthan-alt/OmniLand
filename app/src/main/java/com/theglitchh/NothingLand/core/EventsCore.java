package com.theglitchh.NothingLand.core;

import org.json.JSONObject;

/**
 * System event and battery rules from the Rust core ("events.*"). Java reads
 * the broadcast extras, keeps the little state the rules need and shows the
 * answer.
 */
public final class EventsCore {
    /** How long a mini event stays in the island. */
    public static final long SHOW_MS = 3500;

    private EventsCore() {
    }

    /**
     * One system broadcast. {@code args} holds "action", "startup", "prefs" and the
     * extras (see events.system in the core) plus the state from the last answer.
     * Returns the answer ({text, last_ringer, last_ap_state, bt_history}) or null.
     */
    public static JSONObject system(JSONObject args) {
        return Native.run("events.system", args);
    }

    /** What a battery broadcast does to the charging pill. */
    public static final class Battery {
        public float percent;
        public boolean plugged;
        /** "update", "show" or "hide". */
        public String action = "update";
        public long hideAfterMs = 3000;
    }

    public static Battery battery(int status, int plugged, int level, int scale, Boolean lastPlugged, float percent) {
        JSONObject r = Native.run("events.battery", Native.obj(
                "status", status, "plugged", plugged, "level", level, "scale", scale,
                "last_plugged", lastPlugged, "percent", (double) percent));
        Battery b = new Battery();
        b.plugged = plugged != 0;
        if (r == null) {
            // No core: same rule, the pill pops when the charger goes in.
            b.percent = level >= 0 && scale > 0 ? level * 100 / (float) scale : percent;
            boolean charging = status == 2; // BatteryManager.BATTERY_STATUS_CHARGING
            if (b.plugged && Boolean.FALSE.equals(lastPlugged)) b.action = "show";
            else b.action = b.plugged || charging ? "update" : "hide";
            return b;
        }
        b.percent = (float) r.optDouble("percent", percent);
        b.plugged = r.optBoolean("plugged", plugged != 0);
        b.action = r.optString("action", "update");
        b.hideAfterMs = r.optLong("hide_after_ms", 3000);
        return b;
    }

    /** "54%" or "54% · 1h 20m"; {@code chargeMs} is negative when unknown. */
    public static String batteryText(float percent, long chargeMs) {
        JSONObject r = Native.run("events.battery_text", Native.obj("percent", (double) percent, "charge_ms", chargeMs));
        return r != null ? r.optString("text", (int) percent + "%") : (int) percent + "%";
    }
}

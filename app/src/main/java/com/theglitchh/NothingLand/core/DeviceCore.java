package com.theglitchh.NothingLand.core;

import android.content.ComponentName;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Phone makers' own settings screens, from the Rust core ("device.*"). */
public final class DeviceCore {
    private DeviceCore() {
    }

    /** A maker's screens that let OmniLand keep running in the background. */
    public static final class Background {
        /** The maker's name for the settings row, "" when none is needed. */
        public String maker = "";
        /** Most likely first; the phone may have none of them. */
        public final List<ComponentName> screens = new ArrayList<>();
    }

    /** For {@code Build.MANUFACTURER} and {@code Build.BRAND}. Empty when the core is missing. */
    public static Background background(String manufacturer, String brand) {
        Background b = new Background();
        JSONObject r = Native.run("device.background",
                Native.obj("manufacturer", manufacturer, "brand", brand));
        if (r == null) return b;
        b.maker = r.optString("maker", "");
        JSONArray s = r.optJSONArray("screens");
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                JSONObject o = s.optJSONObject(i);
                if (o == null) continue;
                String pkg = o.optString("package", "");
                String cls = o.optString("class", "");
                if (!pkg.isEmpty() && !cls.isEmpty()) b.screens.add(new ComponentName(pkg, cls));
            }
        }
        return b;
    }
}

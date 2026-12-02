package com.theglitchh.NothingLand.core;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Bridge to OmniLand's Rust core (rust/core, built into libomniland.so).
 *
 * Every decision the island makes goes through {@link #run}: an operation name
 * such as "notify.classify" and a JSON object of inputs. The answer is a JSON
 * object, or null when the library is missing or the operation failed, so every
 * caller has a safe fallback and the island never crashes because of the bridge.
 */
public final class Native {
    private static final String TAG = "OmniLandCore";
    private static final boolean LOADED;

    static {
        boolean ok;
        try {
            System.loadLibrary("omniland");
            ok = true;
        } catch (Throwable t) {
            Log.e(TAG, "Could not load the Rust core", t);
            ok = false;
        }
        LOADED = ok;
    }

    private Native() {
    }

    private static native String call(String op, String args);

    private static native String version();

    /** True when the Rust core is available. */
    public static boolean available() {
        return LOADED;
    }

    /** Version of the Rust core, or null when it isn't loaded. */
    public static String coreVersion() {
        if (!LOADED) return null;
        try {
            return version();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Raw JSON answer (any JSON value), or null on any failure. */
    public static String runRaw(String op, JSONObject args) {
        if (!LOADED) return null;
        try {
            String out = call(op, args == null ? "{}" : args.toString());
            if (out == null) return null;
            if (out.startsWith("{\"error\"")) {
                Log.w(TAG, op + ": " + out);
                return null;
            }
            return out;
        } catch (Throwable t) {
            Log.w(TAG, op + " failed", t);
            return null;
        }
    }

    /** Runs an operation whose answer is a JSON object; null on any failure. */
    public static JSONObject run(String op, JSONObject args) {
        String out = runRaw(op, args);
        if (out == null) return null;
        try {
            return new JSONObject(out);
        } catch (JSONException e) {
            Log.w(TAG, op + ": answer is not an object: " + out);
            return null;
        }
    }

    /** Builds an argument object from key/value pairs: obj("a", 1, "b", "x"). */
    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            try {
                o.put(String.valueOf(kv[i]), kv[i + 1] == null ? JSONObject.NULL : kv[i + 1]);
            } catch (JSONException ignored) {
            }
        }
        return o;
    }
}

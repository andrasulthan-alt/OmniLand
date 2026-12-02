package com.theglitchh.NothingLand.plugins.SystemEvents;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import com.theglitchh.NothingLand.R;
import com.theglitchh.NothingLand.core.EventsCore;
import com.theglitchh.NothingLand.core.Native;
import com.theglitchh.NothingLand.plugins.BasePlugin;
import com.theglitchh.NothingLand.services.OverlayService;
import com.theglitchh.NothingLand.utils.SettingStruct;

import org.json.JSONObject;

import java.util.ArrayList;

/**
 * Short "mini events" in the island: Bluetooth connected/disconnected, ringer
 * mode, airplane mode, hotspot, headphones, low battery and battery saver.
 * Each shows for a few seconds and then goes away.
 * Event detection follows the approach used by Smart Island (GPL-3.0, Animesh Gupta).
 */
public class SystemEventsPlugin extends BasePlugin {

    private static final String ACTION_WIFI_AP = "android.net.wifi.WIFI_AP_STATE_CHANGED";

    public static final String PREF_BT = "ev_bluetooth";
    public static final String PREF_RINGER = "ev_ringer";
    public static final String PREF_AIRPLANE = "ev_airplane";
    public static final String PREF_HOTSPOT = "ev_hotspot";
    public static final String PREF_HEADSET = "ev_headset";
    public static final String PREF_BATTERY = "ev_battery";

    private OverlayService ctx;
    private Handler handler;
    private View mView;
    private String text = "";
    private boolean queued = false;
    private int lastRinger = -1;
    private int lastApState = -1;
    /** Last connect/disconnect time per device (kept for the core's 30 s dedupe). */
    private JSONObject btHistory = new JSONObject();

    @Override
    public String getID() {
        return "SystemEventsPlugin";
    }

    @Override
    public String getName() {
        return "System Events";
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            // Sticky broadcasts (ringer, headset, hotspot) replay their last value as soon
            // as we register; ignore those. A fixed 2 s window after every island rebuild
            // also swallowed real events, e.g. airplane mode toggled right after a setting.
            if (ctx == null) return;
            try {
                // The core decides what to show (device filter, 30 s Bluetooth dedupe,
                // sticky replays, the user's switches); this only reads the extras.
                JSONObject args = Native.obj(
                        "action", action,
                        // Sticky broadcasts (ringer, headset, hotspot) replay their last
                        // value as soon as we register; those are not real changes.
                        "startup", isInitialStickyBroadcast(),
                        "prefs", prefs(),
                        "last_ringer", lastRinger,
                        "last_ap_state", lastApState,
                        "bt_history", btHistory,
                        "now", System.currentTimeMillis());
                // Only the extras this broadcast has ("state" is a boolean for airplane
                // mode but an int for headsets; reading the wrong type logs warnings).
                switch (action) {
                    case AudioManager.RINGER_MODE_CHANGED_ACTION:
                        args.put("ringer_mode", intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1));
                        break;
                    case Intent.ACTION_AIRPLANE_MODE_CHANGED:
                        args.put("airplane_on", intent.getBooleanExtra("state", false));
                        break;
                    case ACTION_WIFI_AP:
                        args.put("wifi_state", intent.getIntExtra("wifi_state", -1));
                        break;
                    case Intent.ACTION_HEADSET_PLUG:
                        args.put("headset_state", intent.getIntExtra("state", 0));
                        break;
                    case PowerManager.ACTION_POWER_SAVE_MODE_CHANGED: {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        args.put("power_save", pm != null && pm.isPowerSaveMode());
                        break;
                    }
                    case BluetoothDevice.ACTION_ACL_CONNECTED:
                    case BluetoothDevice.ACTION_ACL_DISCONNECTED:
                        putBluetooth(args, intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE));
                        break;
                    default:
                        break;
                }
                JSONObject r = EventsCore.system(args);
                if (r == null) return; // no core: no mini events
                lastRinger = r.optInt("last_ringer", lastRinger);
                lastApState = r.optInt("last_ap_state", lastApState);
                JSONObject h = r.optJSONObject("bt_history");
                if (h != null) btHistory = h;
                if (!r.isNull("text")) show(r.optString("text"));
            } catch (Exception ignored) {
            }
        }
    };

    /** Device facts for the core; each needs BLUETOOTH_CONNECT on Android 12+. */
    private static void putBluetooth(JSONObject args, BluetoothDevice device) throws Exception {
        args.put("bt_device", device != null);
        if (device == null) return;
        try {
            args.put("bt_name", device.getName());
        } catch (Exception ignored) {
        }
        try {
            BluetoothClass c = device.getBluetoothClass();
            if (c != null) args.put("bt_major", c.getMajorDeviceClass());
        } catch (Exception ignored) {
        }
        try {
            args.put("bt_address", device.getAddress());
        } catch (Exception ignored) {
        }
    }

    /** The user's event switches, from the island's settings bundle. */
    private JSONObject prefs() {
        String[] keys = {PREF_BT, PREF_RINGER, PREF_AIRPLANE, PREF_HOTSPOT, PREF_HEADSET, PREF_BATTERY};
        JSONObject p = new JSONObject();
        for (String k : keys) {
            try {
                if (ctx.sharedPreferences.containsKey(k)) p.put(k, ctx.sharedPreferences.getBoolean(k, true));
            } catch (Exception ignored) {
            }
        }
        return p;
    }

    @Override
    public void onCreate(OverlayService context) {
        ctx = context;
        handler = new Handler(context.getMainLooper());
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION);
        filter.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
        filter.addAction(ACTION_WIFI_AP);
        filter.addAction(Intent.ACTION_HEADSET_PLUG);
        filter.addAction(Intent.ACTION_BATTERY_LOW);
        filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        context.registerReceiver(receiver, filter);
    }

    @Override
    public void onDestroy() {
        try {
            if (ctx != null) ctx.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        if (handler != null) handler.removeCallbacksAndMessages(null);
        queued = false;
        mView = null;
        ctx = null;
    }

    private void show(String message) {
        text = message;
        handler.removeCallbacks(hider);
        handler.postDelayed(hider, EventsCore.SHOW_MS);
        if (mView != null) apply();
        if (!queued) {
            queued = true;
            ctx.enqueue(this);
        }
    }

    private final Runnable hider = () -> {
        if (!queued) return;
        queued = false;
        ctx.dequeue(this);
    };

    private void apply() {
        if (mView == null) return;
        TextView tv = mView.findViewById(R.id.live_short);
        tv.setMaxWidth(ctx.dpToInt(170));
        tv.setText(text);
        tv.setTextColor(ctx.textColor);
        mView.findViewById(R.id.live_icon).setVisibility(View.GONE);
    }

    @Override
    public View onBind() {
        mView = LayoutInflater.from(ctx).inflate(R.layout.live_activity_layout, null);
        mView.findViewById(R.id.live_row).setMinimumHeight(ctx.minHeight);
        apply();
        return mView;
    }

    @Override
    public void onUnbind() {
        mView = null;
    }

    @Override
    public void onExpand() {
    }

    @Override
    public void onCollapse() {
    }

    @Override
    public void onClick() {
    }

    @Override
    public void onTextColorChange() {
        apply();
    }

    @Override
    public String[] permissionsRequired() {
        return null;
    }

    private SettingStruct toggle(String label, String key) {
        return new SettingStruct(label, getName() + " Plugin Settings", SettingStruct.TYPE_TOGGLE) {
            @Override
            public boolean onAttach(Context c) {
                return com.theglitchh.NothingLand.core.SettingsCore.getBool(prefs(c), key, true);
            }

            @Override
            public void onCheckChanged(boolean checked, Context c) {
                prefs(c).edit().putBoolean(key, checked).apply();
            }
        };
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(c.getPackageName(), Context.MODE_PRIVATE);
    }

    @Override
    public ArrayList<SettingStruct> getSettings() {
        ArrayList<SettingStruct> list = new ArrayList<>();
        list.add(toggle("Bluetooth connected / disconnected", PREF_BT));
        list.add(toggle("Ringer mode (sound, vibrate, silent)", PREF_RINGER));
        list.add(toggle("Airplane mode", PREF_AIRPLANE));
        list.add(toggle("Hotspot on / off", PREF_HOTSPOT));
        list.add(toggle("Headphones plugged in", PREF_HEADSET));
        list.add(toggle("Low battery and battery saver", PREF_BATTERY));
        return list;
    }
}

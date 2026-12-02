package com.theglitchh.NothingLand.core;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Media player decisions from the Rust core ("media.*"). Java only reads the
 * controllers and draws; which player shows, the clock and what a state change
 * does are decided here. Every method has a plain fallback for when the core
 * is missing.
 */
public final class MediaCore {
    /** Seek bar steps (per mille); the core uses the same value. */
    public static final int SEEK_MAX = 1000;
    /** A paused player is checked for closing after this long. */
    public static final long IDLE_CLOSE_MS = 60_000;

    private MediaCore() {
    }

    private static Object stateOf(PlaybackState s) {
        return s == null ? null : s.getState();
    }

    /** Playing, or only briefly between playing states (buffering, skipping). */
    public static boolean isPlayingLike(PlaybackState state) {
        JSONObject r = Native.run("media.is_playing_like", Native.obj("state", stateOf(state)));
        if (r == null) return state != null && state.getState() == PlaybackState.STATE_PLAYING;
        return r.optBoolean("playing", false);
    }

    /** The first player that is playing, or null. */
    public static MediaController pickActive(List<MediaController> list) {
        if (list == null || list.isEmpty()) return null;
        JSONArray states = new JSONArray();
        for (MediaController c : list) {
            PlaybackState s = null;
            try {
                s = c.getPlaybackState();
            } catch (Exception ignored) {
            }
            states.put(s == null ? JSONObject.NULL : s.getState());
        }
        JSONObject r = Native.run("media.pick_active", Native.obj("states", states));
        if (r == null) {
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) return c;
            }
            return null;
        }
        int i = r.optInt("index", -1);
        return i >= 0 && i < list.size() ? list.get(i) : null;
    }

    /** Clock texts and seek bar position for one refresh of the open player. */
    public static final class Tick {
        public String elapsed = "";
        public String remaining = "";
        /** New seek bar position, or null to leave it alone. */
        public Integer progress;
    }

    public static Tick tick(PlaybackState state, MediaMetadata metadata) {
        JSONObject args = Native.obj(
                "state", stateOf(state),
                "duration", metadata != null ? metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0,
                "now", SystemClock.elapsedRealtime());
        if (state != null) {
            try {
                args.put("position", state.getPosition());
                args.put("updated", state.getLastPositionUpdateTime());
                args.put("speed", (double) state.getPlaybackSpeed());
            } catch (Exception ignored) {
            }
        }
        Tick t = new Tick();
        JSONObject r = Native.run("media.tick", args);
        if (r == null) return t;
        t.elapsed = r.optString("elapsed", "");
        t.remaining = r.optString("remaining", "");
        if (!r.isNull("progress")) t.progress = r.optInt("progress", 0);
        return t;
    }

    /** Where a released seek bar sends the player, or -1 for no seek. */
    public static long seekTarget(int progress, long duration) {
        JSONObject r = Native.run("media.seek_target",
                Native.obj("progress", progress, "max", SEEK_MAX, "duration", duration));
        if (r == null) return duration > 0 ? (long) ((double) progress / SEEK_MAX * duration) : -1;
        return r.optBoolean("seek", false) ? r.optLong("position", 0) : -1;
    }

    /** The play/pause button: true to play, false to pause. */
    public static boolean tapPlays(PlaybackState state) {
        JSONObject r = Native.run("media.toggle", Native.obj("state", stateOf(state)));
        if (r == null) return !isPlayingLike(state);
        return "play".equals(r.optString("action", "play"));
    }

    private static String text(MediaMetadata m, String key) {
        CharSequence cs = m.getText(key);
        return cs == null ? null : cs.toString();
    }

    /** {title, artist} with the fallbacks podcast and video apps need. */
    public static String[] trackText(MediaMetadata m) {
        String title = text(m, MediaMetadata.METADATA_KEY_TITLE);
        String artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        JSONObject r = Native.run("media.track_text", Native.obj(
                "title", title,
                "display_title", text(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                "artist", artist,
                "display_subtitle", m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                "album_artist", m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)));
        if (r == null) return new String[]{title == null ? "" : title, artist == null ? "" : artist};
        return new String[]{r.optString("title", ""), r.optString("artist", "")};
    }

    /** A player was found or must be shown again: {playing, show}. */
    public static boolean[] onAttach(PlaybackState state, boolean hasMetadata) {
        JSONObject r = Native.run("media.on_attach", Native.obj("state", stateOf(state), "has_metadata", hasMetadata));
        if (r == null) {
            boolean p = isPlayingLike(state);
            return new boolean[]{p, p && hasMetadata};
        }
        return new boolean[]{r.optBoolean("playing", false), r.optBoolean("show", false)};
    }

    /** New metadata: "ignore", "refresh_text" or "show". */
    public static String onMetadata(boolean hasMetadata, boolean wasPlaying, boolean isCurrent,
                                    boolean currentExists, boolean overlayOpen) {
        JSONObject r = Native.run("media.on_metadata", Native.obj(
                "has_metadata", hasMetadata, "was_playing", wasPlaying, "is_current", isCurrent,
                "current_exists", currentExists, "overlay_open", overlayOpen));
        if (r != null) return r.optString("action", "ignore");
        // Core missing: same rule as the core.
        if (!hasMetadata) return "ignore";
        if (!wasPlaying) return isCurrent && overlayOpen ? "refresh_text" : "ignore";
        return currentExists && !isCurrent ? "ignore" : "show";
    }

    /** What a playback state change does (see media.on_state in the core). */
    public static final class StateChange {
        /** New playing flag for the player, or null to keep it. */
        public Boolean playing;
        /** "pause" / "resume" button animation, or null. */
        public String animate;
        /** "paused" / "resumed" without animation, or null. */
        public String notify;
        /** "none", "update" or "reopen". */
        public String show = "none";
    }

    public static StateChange onState(PlaybackState state, boolean hasMetadata, boolean wasPlaying,
                                      boolean isCurrent, boolean currentExists, PlaybackState currentState,
                                      boolean overlayOpen, boolean expanded, String storedTitle, String title) {
        JSONObject r = Native.run("media.on_state", Native.obj(
                "has_state", state != null, "state", stateOf(state), "has_metadata", hasMetadata,
                "was_playing", wasPlaying, "is_current", isCurrent, "current_exists", currentExists,
                "current_state", stateOf(currentState), "overlay_open", overlayOpen, "expanded", expanded,
                "stored_title", storedTitle, "title", title));
        StateChange c = new StateChange();
        if (r == null) {
            // Core missing: playing opens or refreshes the player, paused pauses it.
            if (state == null || !hasMetadata) return c;
            boolean now = isPlayingLike(state);
            // Another player's position updates must not take over a playing island.
            if (currentExists && !isCurrent && wasPlaying && now && overlayOpen && isPlayingLike(currentState)) return c;
            c.playing = now;
            if (isCurrent && overlayOpen && storedTitle != null && storedTitle.equals(title)) {
                if (wasPlaying != now) c.animate = now ? "resume" : "pause";
                return c;
            }
            if (isCurrent) c.notify = now ? "resumed" : "paused";
            if (now) c.show = expanded ? "update" : "reopen";
            return c;
        }
        if (!r.isNull("playing")) c.playing = r.optBoolean("playing", false);
        c.animate = r.isNull("animate") ? null : r.optString("animate", null);
        c.notify = r.isNull("notify") ? null : r.optString("notify", null);
        c.show = r.optString("show", "none");
        return c;
    }

    /** A paused player's idle timer ran out: close the island? */
    public static boolean idleClose(long sincePauseMs, boolean anyPlaying) {
        JSONObject r = Native.run("media.idle_close", Native.obj("since_pause_ms", sincePauseMs, "any_playing", anyPlaying));
        return r != null && r.optBoolean("close", false);
    }

    /** Island colour from the album art (ColorCore / color.album), or null. */
    public static Integer albumColor(Bitmap art) {
        if (art == null) return null;
        Bitmap soft = art;
        Bitmap small = null;
        try {
            // Pixels of a HARDWARE bitmap (players often send those) can't be read:
            // copy it into normal memory first.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                    && art.getConfig() == Bitmap.Config.HARDWARE) {
                soft = art.copy(Bitmap.Config.ARGB_8888, false);
                if (soft == null) return null;
            }
            small = Bitmap.createScaledBitmap(soft, 24, 24, true);
            int[] px = new int[small.getWidth() * small.getHeight()];
            small.getPixels(px, 0, small.getWidth(), 0, 0, small.getWidth(), small.getHeight());
            return ColorCore.fromAlbum(px);
        } catch (Throwable e) {
            return null;
        } finally {
            // Only our own copies; the caller still shows the original.
            if (small != null && small != soft && small != art) small.recycle();
            if (soft != null && soft != art) soft.recycle();
        }
    }
}

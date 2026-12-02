package com.theglitchh.NothingLand.plugins.MediaSession;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;

import androidx.annotation.Nullable;

import com.theglitchh.NothingLand.core.MediaCore;
import com.theglitchh.NothingLand.utils.CallBack;

public class MediaCallback extends MediaController.Callback {
    public MediaCallback(MediaController mCurrent, MediaSessionPlugin context) {
        this.mCurrent = mCurrent;
        this.ctx = context;
    }

    /**
     * Starts following this player: listen first, then read its state. Read first and a
     * player that starts playing right after creating its session (most do) could change
     * state in between, unseen, and stay out of the island until its next change.
     */
    void follow() {
        mCurrent.registerCallback(this);
        try {
            // A player without a playback state is idle, not playing (the old default of
            // "playing" let its next metadata update pop the island open).
            attach();
        } catch (Exception e) {
            // A player that fails while being read is simply not shown.
        }
    }

    private final MediaSessionPlugin ctx;
    private final MediaController mCurrent;
    private MediaMetadata mediaMetadata;
    private boolean isPlaying = true;

    /** Stops listening to this player (the media plugin is being destroyed). */
    public void release() {
        try {
            mCurrent.unregisterCallback(this);
        } catch (Exception ignored) {
        }
    }

    /** Shows this player in the island again (used when the previous one went away). */
    void refresh() {
        try {
            attach();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** Reads the player afresh and shows it when the core says it takes the island. */
    private void attach() {
        MediaMetadata metadata = mCurrent.getMetadata();
        boolean[] r = MediaCore.onAttach(mCurrent.getPlaybackState(), metadata != null);
        isPlaying = r[0];
        mediaMetadata = metadata;
        if (r[1]) showPlayer();
    }

    private static UpdateQueueStruct structFrom(MediaMetadata metadata) {
        // Many players have no album art, or publish it under another key.
        Bitmap b = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        // Title and artist fallbacks (podcast and video apps) are the core's.
        String[] text = MediaCore.trackText(metadata);
        return new UpdateQueueStruct(text[1], text[0], b);
    }

    /** Shows this player in the island (the core already decided it should). */
    private void showPlayer() {
        if (mCurrent.getMetadata() == null) return;
        if (mediaMetadata == null) mediaMetadata = mCurrent.getMetadata();
        ctx.mCurrent = mCurrent;
        ctx.queueUpdate(structFrom(mediaMetadata));
        ctx.openOverlay(mCurrent.getPackageName());
        ctx.onPlayerResume(false);
    }

    @Override
    public void onMetadataChanged(@Nullable MediaMetadata metadata) {
        super.onMetadataChanged(metadata);
        // Next track without a play/pause change: refresh title and cover.
        try {
            String action = MediaCore.onMetadata(metadata != null, isPlaying, isCurrent(),
                    ctx.mCurrent != null, ctx.overlayOpen());
            if ("refresh_text".equals(action)) {
                // Track skipped while paused: keep the title and cover in the island right.
                mediaMetadata = metadata;
                ctx.queueUpdate(structFrom(metadata));
            } else if ("show".equals(action)) {
                mediaMetadata = metadata;
                if (isPlaying) showPlayer();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }


    @Override
    public void onPlaybackStateChanged(@Nullable PlaybackState state) {
        super.onPlaybackStateChanged(state);
        try {
            MediaMetadata target = mCurrent.getMetadata();
            // The core decides: ignore (another player's position updates must not take
            // the island over), animate the button on a real play/pause of the same
            // track, or show this player.
            MediaCore.StateChange c = MediaCore.onState(state, target != null, isPlaying, isCurrent(),
                    ctx.mCurrent != null, ctx.mCurrent != null ? ctx.mCurrent.getPlaybackState() : null,
                    ctx.overlayOpen(), ctx.expanded,
                    mediaMetadata != null ? mediaMetadata.getString(MediaMetadata.METADATA_KEY_TITLE) : null,
                    target != null ? target.getString(MediaMetadata.METADATA_KEY_TITLE) : null);
            if (c.playing != null) isPlaying = c.playing;
            if ("pause".equals(c.animate)) ctx.onPlayerPaused(true);
            else if ("resume".equals(c.animate)) ctx.onPlayerResume(true);
            if ("paused".equals(c.notify)) ctx.onPlayerPaused(false);
            else if ("resumed".equals(c.notify)) ctx.onPlayerResume(false);
            if ("none".equals(c.show) || target == null) return;
            mediaMetadata = target;
            ctx.mCurrent = mCurrent;
            if ("update".equals(c.show)) {
                showPlayer();
                return;
            }
            ctx.closeOverlay(new CallBack() {
                @Override
                public void onFinish() {
                    super.onFinish();
                    if (isPlaying) showPlayer();
                }
            });
        } catch (Exception e) {
            e.printStackTrace();
            if (isCurrent()) ctx.closeOverlay();
        }
    }

    /** True when this player is the one shown in the island. */
    private boolean isCurrent() {
        // Compare sessions, not apps: one app (e.g. Chrome) can have several.
        return ctx.mCurrent != null && mCurrent != null
                && ctx.mCurrent.getSessionToken().equals(mCurrent.getSessionToken());
    }

    @Override
    public void onSessionDestroyed() {
        super.onSessionDestroyed();
        // Another app's video or voice note ending must not blank the music island.
        boolean wasCurrent = isCurrent();
        if (mCurrent != null) {
            mCurrent.unregisterCallback(this);
            ctx.callbackMap.remove(mCurrent.getSessionToken());
        }
        // Another player still playing takes over instead of a blank or stale island.
        if (wasCurrent) ctx.onCurrentGone(ctx.activeSessions());

    }
}

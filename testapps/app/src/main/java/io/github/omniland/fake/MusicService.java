package io.github.omniland.fake;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

/**
 * A music player as other apps look to OmniLand: an active MediaSession that is
 * playing, with title, artist, length and album art, plus a MediaStyle notification.
 * It plays silence so the system also sees real audio playback.
 *
 * Extras: title, artist (underscores become spaces), hardware_art (album art as a
 * HARDWARE bitmap, as some players send it).
 */
public class MusicService extends Service {
    private static final String TAG = Fake.TAG;
    private static final long DURATION_MS = 215_000;

    private MediaSession session;
    private AudioTrack silence;
    private long position = 30_000;
    private boolean playing;

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        if (in == null) in = new Intent();
        String title = text(in, "title", "Night Drive");
        String artist = text(in, "artist", "The Test Band");
        Bitmap art = art(in.getBooleanExtra("hardware_art", false));

        if (session == null) {
            session = new MediaSession(this, "OmniFakePlayer");
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    Log.i(TAG, getPackageName() + " session play");
                    setPlaying(true);
                }

                @Override
                public void onPause() {
                    Log.i(TAG, getPackageName() + " session pause");
                    setPlaying(false);
                }

                @Override
                public void onSkipToNext() {
                    Log.i(TAG, getPackageName() + " session next");
                }

                @Override
                public void onSkipToPrevious() {
                    Log.i(TAG, getPackageName() + " session previous");
                }

                @Override
                public void onSeekTo(long pos) {
                    Log.i(TAG, getPackageName() + " session seek " + pos);
                    position = pos;
                    setPlaying(playing);
                }
            });
        }
        try {
            session.setMetadata(metadata(title, artist, art));
        } catch (RuntimeException e) {
            // Some Android versions can't send a HARDWARE bitmap to other apps.
            Log.w(TAG, "hardware art refused, sending a normal bitmap: " + e);
            art = art(false);
            session.setMetadata(metadata(title, artist, art));
        }
        session.setActive(true);
        setPlaying(true);
        startSilence();

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, Fake.class).putExtra("do", "open").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        Fake.channels(this, getSystemService(NotificationManager.class));
        Notification n = new Notification.Builder(this, Fake.CHANNEL_QUIET)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist)
                .setLargeIcon(art.getConfig() == Bitmap.Config.HARDWARE ? art(false) : art)
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()))
                .build();
        startForeground(201, n);
        Log.i(TAG, getPackageName() + " playing \"" + title + "\" by " + artist
                + (art.getConfig() == Bitmap.Config.HARDWARE ? " (hardware art)" : ""));
        return START_NOT_STICKY;
    }

    private static MediaMetadata metadata(String title, String artist, Bitmap art) {
        return new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Test Album")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, DURATION_MS)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .build();
    }

    private static String text(Intent in, String key, String def) {
        String v = in.getStringExtra(key);
        return v == null || v.isEmpty() ? def : v.replace('_', ' ');
    }

    private void setPlaying(boolean on) {
        playing = on;
        if (session == null) return;
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position,
                        on ? 1f : 0f, SystemClock.elapsedRealtime())
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .build());
        if (silence != null) {
            try {
                if (on) silence.play();
                else silence.pause();
            } catch (Exception ignored) {
            }
        }
    }

    /** One second of silence on a loop (the test emulators may run without audio). */
    private void startSilence() {
        if (silence != null) return;
        try {
            int rate = 44100;
            short[] zeros = new short[rate];
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(zeros.length * 2)
                    .build();
            t.write(zeros, 0, zeros.length);
            t.setLoopPoints(0, zeros.length, -1);
            t.play();
            silence = t;
        } catch (Exception e) {
            Log.w(TAG, "no audio output, the session alone has to do: " + e);
        }
    }

    /** A bright two-colour square, so a colour taken from it is easy to spot. */
    private static Bitmap art(boolean hardware) {
        Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, 256, 256, 0xFFFF6A00, 0xFF8A2BE2, Shader.TileMode.CLAMP));
        new Canvas(b).drawRect(0, 0, 256, 256, p);
        if (!hardware) return b;
        try {
            Bitmap h = b.copy(Bitmap.Config.HARDWARE, false);
            return h != null ? h : b;
        } catch (Exception e) {
            return b;
        }
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, getPackageName() + " music stopped");
        if (silence != null) {
            try {
                silence.stop();
            } catch (Exception ignored) {
            }
            silence.release();
            silence = null;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

package com.theglitchh.NothingLand.plugins.MediaSession;


import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.audiofx.Visualizer;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.theglitchh.NothingLand.services.OverlayService;

public class SongVisualizer extends View {
    Visualizer visualizer;

    public SongVisualizer(Context context) {
        super(context);
        this.ctx = (OverlayService) context;
        init();
    }

    public SongVisualizer(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        this.ctx = (OverlayService) context;
        init();
    }

    public SongVisualizer(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.ctx = (OverlayService) context;
        init();
    }

    private OverlayService ctx;
    private int currentColor = Color.BLUE;
    public boolean paused;
    private byte[] bytes;

    /** True while the audio output is being captured. */
    public boolean isCapturing() {
        return visualizer != null;
    }

    public void setPlayerId(int sessionID) {
        try {
            if (visualizer != null) release();
            visualizer = new Visualizer(sessionID);
            visualizer.setEnabled(false);
            visualizer.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
            visualizer.setCaptureSize(Visualizer.getCaptureSizeRange()[1]);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer visualizer, byte[] bytes,
                                                  int samplingRate) {
                    SongVisualizer.this.bytes = bytes;
                    if (!paused) invalidate();
                }

                @Override
                public void onFftDataCapture(Visualizer visualizer, byte[] bytes,
                                             int samplingRate) {
                }
            }, Visualizer.getMaxCaptureRate() / 2, true, false);


            visualizer.setEnabled(true);
        } catch (Exception e) {
            // No microphone permission (it is optional) or the audio output is busy:
            // free what was created and just show the idle dots.
            release();
        }
    }

    /** Stops listening for colour changes (called when the media plugin is destroyed). */
    public void unregister() {
        com.theglitchh.NothingLand.utils.Broadcasts.unregister(ctx, receiver);
    }

    public void release() {
        //will be null if setPlayer hasn't yet been called
        if (visualizer == null)
            return;
        try {
            visualizer.setEnabled(false);
        } catch (Exception ignored) {
        }
        try {
            visualizer.release();
        } catch (Exception ignored) {
        }
        // Forget it, so a released visualizer is never used or released again.
        visualizer = null;
        bytes = null;
        invalidate();
    }
    private void init() {
        IntentFilter filter = new IntentFilter(ctx.getPackageName() + ".COLOR_CHANGED");
        com.theglitchh.NothingLand.utils.Broadcasts.register(ctx, receiver, filter);

        if (paint.getColor() != currentColor) {
            setColor(currentColor);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setColor(int color) {
        if (paint.getColor() != color) {
            paint.setColor(color);
            currentColor = color;
        }
    }
    public final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && intent.getAction() != null) {
                if (intent.getAction().equals(ctx.getPackageName() + ".COLOR_CHANGED")) {
                    int newColor = intent.getIntExtra("Allaccent_color", Color.RED);

                    // Only update if the new color is different from the current one
                    if (newColor != currentColor) {
                        currentColor = newColor;
                        paint.setColor(newColor);
                    }
                }
            }
        }
    };

    private final Paint paint = new Paint();

    @Override
    protected void onDraw(Canvas canvas) {
        float density = 3;

        if (bytes == null) {
            // Paused, or no microphone permission for the visualizer: three still dots
            // instead of an empty gap next to the cover.
            if (getWidth() <= 0) return;
            float barWidth = getWidth() / density;
            paint.setStrokeWidth(Math.max(1, barWidth - 4));
            for (int i = 0; i < density; i++) {
                float barX = (i * barWidth) + (barWidth / 2);
                canvas.drawLine(barX, getHeight() / 2f, barX, getHeight() / 2f, paint);
            }
            return;
        }
        if (bytes != null) {
            float barWidth = getWidth() / density;
            float div = bytes.length / density;
            paint.setStrokeWidth(barWidth - 4);

            for (int i = 0; i < density; i++) {
                int bytePosition = (int) Math.ceil(i * div);
                float barX = (i * barWidth) + (barWidth / 2);
                if (bytes[bytePosition] == 0 || bytes[bytePosition] + 128 == 0) {
                    canvas.drawLine(barX, (getHeight() / 2f), barX, (getHeight() / 2f), paint);
                } else {
                    int top = (getHeight() - 20) +
                            ((byte) (Math.abs(bytes[bytePosition]) + 128)) * (getHeight() - 20) / 128;
                    canvas.drawLine(barX, ((getHeight() + 20) - top) / 2f, barX, top, paint);
                }
            }
            super.onDraw(canvas);
        }
    }
}


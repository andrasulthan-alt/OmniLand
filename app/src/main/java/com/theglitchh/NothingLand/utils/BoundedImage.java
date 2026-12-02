package com.theglitchh.NothingLand.utils;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.Log;

import java.io.InputStream;

/**
 * Loads a picture no bigger than needed. A full-size camera photo (50+ MP) as
 * the island background ran out of memory, or was too large to draw, and the
 * island crashed again on every start.
 */
public final class BoundedImage {
    private static final String TAG = "BoundedImage";

    private BoundedImage() {
    }

    /**
     * The picture at {@code uri}, upright and at most {@code maxSide} pixels on its
     * longest side, or null when it can't be read (also on out of memory).
     */
    public static Bitmap decode(ContentResolver resolver, Uri uri, int maxSide) {
        try {
            // Size first, without loading the pixels.
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide);
            Bitmap bmp;
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;

            // The sample size only halves: scale the rest of the way.
            int longest = Math.max(bmp.getWidth(), bmp.getHeight());
            if (longest > maxSide) {
                float f = maxSide / (float) longest;
                bmp = replace(bmp, Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * f)),
                        Math.max(1, Math.round(bmp.getHeight() * f)), true));
            }

            Matrix m = orientation(resolver, uri);
            if (m != null) {
                bmp = replace(bmp, Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true));
            }
            return bmp;
        } catch (Throwable t) {
            // OutOfMemoryError included: no picture is better than a crash.
            Log.w(TAG, "Could not load " + uri, t);
            return null;
        }
    }

    /** Largest power of two that keeps the longest side at or above {@code maxSide}. */
    static int sampleSize(int width, int height, int maxSide) {
        int longest = Math.max(width, height);
        int sample = 1;
        while (maxSide > 0 && longest / (sample * 2) >= maxSide) sample *= 2;
        return sample;
    }

    private static Bitmap replace(Bitmap old, Bitmap fresh) {
        if (fresh != old) old.recycle();
        return fresh;
    }

    /** Turn (and mirror) from the photo's EXIF orientation, or null when upright. */
    private static Matrix orientation(ContentResolver resolver, Uri uri) {
        int o;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) return null;
            o = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
        } catch (Throwable t) {
            return null; // not a format with EXIF, or unreadable: keep as decoded
        }
        Matrix m = new Matrix();
        switch (o) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.setScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.setRotate(180);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.setScale(1, -1);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                m.setRotate(90);
                m.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.setRotate(90);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                m.setRotate(-90);
                m.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.setRotate(-90);
                break;
            default:
                return null;
        }
        return m;
    }
}

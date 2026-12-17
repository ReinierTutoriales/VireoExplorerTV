package com.reiniertutoriales.vireotest;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Native decoder comparison on synthetic fixtures in the test package only. */
public final class PngDecodeProbe extends Instrumentation {
    private String method;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        method = arguments.getString("decoder", "");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            File root = getTargetContext().getFilesDir();
            File small = new File(root, "png-probe-small.png");
            File large = new File(root, "png-probe-large.png");
            if (small.length() <= 0 || large.length() <= 32L * 1024 * 1024) {
                throw new IOException("Missing complete PNG probe fixtures");
            }
            Bitmap control = decode(small);
            long start = SystemClock.elapsedRealtime();
            Bitmap sample = decode(large);
            long elapsed = SystemClock.elapsedRealtime() - start;
            try {
                if (sample.getWidth() != 320 || sample.getHeight() != 180 || !sample.sameAs(control)) {
                    throw new IOException("PNG metadata fixture produced different pixels");
                }
                result.putString("png_probe", method + " pixels=320x180 identical=true ms=" + elapsed);
            } finally {
                control.recycle();
                sample.recycle();
            }
            finish(Activity.RESULT_OK, result);
        } catch (Exception error) {
            result.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private Bitmap decode(File file) throws IOException {
        Bitmap bitmap;
        if ("factory".equals(method)) {
            try (FileInputStream input = new FileInputStream(file)) {
                bitmap = BitmapFactory.decodeFileDescriptor(input.getFD());
            }
        } else if ("region".equals(method) && Build.VERSION.SDK_INT >= 31) {
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(file.getPath());
            try {
                bitmap = decoder.decodeRegion(new Rect(0, 0, decoder.getWidth(), decoder.getHeight()), null);
            } finally {
                decoder.recycle();
            }
        } else {
            throw new IOException("Unsupported probe decoder");
        }
        if (bitmap == null) throw new IOException("Native decoder returned no pixels");
        return bitmap;
    }
}

// SPDX-License-Identifier: Apache-2.0
package com.android.launcher3;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

/** Translucent material above the blur, shared by the dock and folder previews. */
public final class FluidGlass {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient fill;
    private LinearGradient edge;
    private int height;
    private boolean blurred;

    public void draw(Canvas canvas, RectF bounds, float radius, float alpha, boolean hasBlur) {
        int h = Math.max(1, Math.round(bounds.height()));
        if (height != h || blurred != hasBlur) {
            height = h;
            blurred = hasBlur;
            fill = new LinearGradient(0, 0, 0, h, hasBlur
                    ? new int[] {0x42ffffff, 0x21f4f7ff, 0x207685ab}
                    : new int[] {0x73dbe6ff, 0x558096bf, 0x60304060},
                    new float[] {0, .38f, 1}, Shader.TileMode.CLAMP);
            edge = new LinearGradient(0, 0, 0, h,
                    new int[] {0x99ffffff, 0x25ffffff, 0x62ffffff},
                    null, Shader.TileMode.CLAMP);
        }
        int save = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        paint.setAlpha(Math.round(alpha * 255));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(fill);
        canvas.drawRoundRect(0, 0, bounds.width(), bounds.height(), radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, canvas.getDensity() / 220f));
        paint.setShader(edge);
        canvas.drawRoundRect(0, 0, bounds.width(), bounds.height(), radius, radius, paint);
        canvas.restoreToCount(save);
    }
}

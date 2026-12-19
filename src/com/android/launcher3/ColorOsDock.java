/*
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3;

import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.CrossWindowBlurListeners;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewRootImpl;

import com.android.internal.graphics.drawable.BackgroundBlurDrawable;

import java.util.Arrays;

/** Draws the same glass behind favorites in Launcher and during taskbar handoff. */
public final class ColorOsDock extends ContentObserver {
    static final String SETTING = "coloros_dock_enabled";

    private final View mHost;
    private final Runnable mOnChanged;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mBounds = new RectF();
    private float[] mCenters = new float[8];
    private BackgroundBlurDrawable mBlur;
    private boolean mEnabled;

    public ColorOsDock(View host, Runnable onChanged) {
        super(new Handler(Looper.getMainLooper()));
        mHost = host;
        mOnChanged = onChanged;
    }

    public void attach() {
        mHost.getContext().getContentResolver().registerContentObserver(
                Settings.System.getUriFor(SETTING), false, this);
        onChange(false);
    }

    public void detach() {
        mHost.getContext().getContentResolver().unregisterContentObserver(this);
        hide();
        mBlur = null;
    }

    @Override
    public void onChange(boolean selfChange) {
        boolean enabled = Settings.System.getInt(
                mHost.getContext().getContentResolver(), SETTING, 0) != 0;
        if (enabled == mEnabled) return;
        mEnabled = enabled;
        if (!enabled) hide();
        mOnChanged.run();
        mHost.invalidate();
    }

    public boolean isEnabled() {
        return mEnabled;
    }

    private void hide() {
        if (mBlur != null) mBlur.setVisible(false, false);
    }

    public void draw(Canvas canvas, ViewGroup icons, int iconSize, View excluded) {
        if (!mEnabled || icons == null || icons.getVisibility() != View.VISIBLE
                || icons.getAlpha() <= 0.01f || iconSize <= 0) {
            hide();
            return;
        }
        if (mCenters.length < icons.getChildCount()) {
            mCenters = new float[icons.getChildCount()];
        }
        int count = 0;
        mBounds.setEmpty();
        for (int i = 0; i < icons.getChildCount(); i++) {
            View child = icons.getChildAt(i);
            if (child == excluded || child.getVisibility() != View.VISIBLE
                    || child.getAlpha() <= 0.01f || child.getWidth() == 0
                    || child.getHeight() == 0) continue;
            float cx = icons.getX() + child.getX() + child.getWidth() / 2f;
            float cy = icons.getY() + child.getY() + child.getHeight() / 2f;
            float halfWidth = Math.max(iconSize, child instanceof ViewGroup
                    ? child.getWidth() : 0) / 2f;
            mCenters[count++] = cx;
            mBounds.union(cx - halfWidth, cy - iconSize / 2f, cx + halfWidth, cy + iconSize / 2f);
        }
        if (count == 0) {
            hide();
            return;
        }
        final float density = mHost.getResources().getDisplayMetrics().density;
        final float alpha = icons.getAlpha();
        mBounds.inset(-10f * density, -9f * density);
        if (!mBounds.intersect(1, 1, mHost.getWidth() - 1, mHost.getHeight() - 1)) {
            hide();
            return;
        }
        final float radius = mBounds.height() * 0.32f;
        ViewRootImpl root = mHost.getViewRootImpl();
        boolean canBlur = canvas.isHardwareAccelerated() && root != null
                && CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled();
        if (canBlur && mBlur == null) mBlur = root.createBackgroundBlurDrawable();
        if (canBlur && mBlur != null) {
            mBlur.setVisible(true, false);
            mBlur.setAlpha(Math.round(255 * alpha));
            mBlur.setBlurRadius(Math.round(18f * density));
            mBlur.setCornerRadius(radius);
            mBlur.setBounds(Math.round(mBounds.left), Math.round(mBounds.top),
                    Math.round(mBounds.right), Math.round(mBounds.bottom));
            mBlur.draw(canvas);
        } else {
            hide();
        }
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(Color.argb(Math.round(alpha * (canBlur ? 46 : 76)), 255, 255, 255));
        canvas.drawRoundRect(mBounds, radius, radius, mPaint);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(2f);
        mPaint.setColor(Color.argb(Math.round(alpha * 78), 255, 255, 255));
        canvas.drawRoundRect(mBounds, radius, radius, mPaint);

        // Split the outer groups at actual icon gaps, including in RTL and sparse rows.
        mPaint.setStrokeWidth(2f * density);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        Arrays.sort(mCenters, 0, count);
        if (count >= 4) drawDivider(canvas, 2, iconSize);
        if (count >= 6) drawDivider(canvas, count - Math.min(5, count / 3 + 1), iconSize);
    }

    private void drawDivider(Canvas canvas, int gap, int iconSize) {
        if (mCenters[gap] - mCenters[gap - 1] < iconSize + 2 * mPaint.getStrokeWidth()) return;
        float x = (mCenters[gap - 1] + mCenters[gap]) / 2;
        float dy = Math.min(mBounds.height() * 0.24f, 15f * mHost.getResources().getDisplayMetrics().density);
        canvas.drawLine(x, mBounds.centerY() - dy, x, mBounds.centerY() + dy, mPaint);
    }
}

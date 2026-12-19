/*
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3;

import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.CrossWindowBlurListeners;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewRootImpl;

import com.android.internal.graphics.drawable.BackgroundBlurDrawable;


/** Draws the same glass behind favorites in Launcher and during taskbar handoff. */
public final class ColorOsDock extends ContentObserver {
    static final String SETTING = "coloros_dock_enabled";

    private final View mHost;
    private final Runnable mOnChanged;
    private final RectF mBounds = new RectF();
    private BackgroundBlurDrawable mBlur;
    private final FluidGlass mGlass = new FluidGlass();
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
            count++;
            mBounds.union(cx - halfWidth, cy - iconSize / 2f, cx + halfWidth, cy + iconSize / 2f);
        }
        if (count == 0) {
            hide();
            return;
        }
        final float density = mHost.getResources().getDisplayMetrics().density;
        final float alpha = icons.getAlpha();
        mBounds.inset(-12f * density, -7f * density);
        if (!mBounds.intersect(1, 1, mHost.getWidth() - 1, mHost.getHeight() - 1)) {
            hide();
            return;
        }
        final float radius = mBounds.height() * 0.38f;
        ViewRootImpl root = mHost.getViewRootImpl();
        boolean canBlur = canvas.isHardwareAccelerated() && root != null
                && CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled();
        if (canBlur && mBlur == null) mBlur = root.createBackgroundBlurDrawable();
        if (canBlur && mBlur != null) {
            mBlur.setVisible(true, false);
            mBlur.setAlpha(Math.round(255 * alpha));
            mBlur.setBlurRadius(Math.round(24f * density));
            mBlur.setCornerRadius(radius);
            mBlur.setBounds(Math.round(mBounds.left), Math.round(mBounds.top),
                    Math.round(mBounds.right), Math.round(mBounds.bottom));
            mBlur.draw(canvas);
        } else {
            hide();
        }
        mGlass.draw(canvas, mBounds, radius, alpha, canBlur && mBlur != null);
    }
}

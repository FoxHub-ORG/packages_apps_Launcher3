// SPDX-License-Identifier: Apache-2.0
package com.android.launcher3.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.android.launcher3.R;

/** Draw the shared digits above the workspace, outside the widget's clipping bounds. */
final class FluidClockTransition extends BroadcastReceiver {
    static final String ACTION = "com.fluidos.action.UNLOCK_CLOCK";
    private static final long DURATION = 480;
    private static long sLastStart = -1;
    private final View mHost;
    private ValueAnimator mAnimator;

    FluidClockTransition(View host) {
        mHost = host;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        long start = intent.getLongExtra("start", -1);
        long elapsed = SystemClock.uptimeMillis() - start;
        if (start <= sLastStart || elapsed < 0 || elapsed >= DURATION
                || !ValueAnimator.areAnimatorsEnabled() || !mHost.isAttachedToWindow()
                || mHost.getDisplay().getDisplayId() != intent.getIntExtra("display", -1)
                || mHost.getDisplay().getRotation() != intent.getIntExtra("rotation", -1)) return;
        Rect source = intent.getParcelableExtra("bounds", Rect.class);
        View hour = mHost.findViewById(R.id.fluid_clock_hour);
        if (source == null || source.isEmpty() || hour == null) return;
        View digits = (View) hour.getParent();
        Rect visible = new Rect();
        if (!digits.getGlobalVisibleRect(visible) || visible.width() < digits.getWidth() * .8f
                || digits.getHeight() == 0 || digits.getWidth() == 0) return;
        cancel();
        sLastStart = start;
        View root = digits.getRootView();
        int[] origin = new int[2];
        root.getLocationOnScreen(origin);
        source.offset(-origin[0], -origin[1]);
        Bitmap snapshot = Bitmap.createBitmap(digits.getWidth(), digits.getHeight(),
                Bitmap.Config.ARGB_8888);
        digits.draw(new Canvas(snapshot));
        BitmapDrawable image = new BitmapDrawable(context.getResources(), snapshot);
        image.setFilterBitmap(true);
        image.setBounds(source);
        root.getOverlay().add(image);
        float alpha = digits.getAlpha();
        digits.setAlpha(0f);
        Rect end = new Rect();
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator = animator;
        animator.setDuration(DURATION);
        animator.setInterpolator(new PathInterpolator(.22f, 0f, .08f, 1f));
        animator.addUpdateListener(animation -> {
            if (!digits.isAttachedToWindow() || !digits.getGlobalVisibleRect(end)) {
                animation.cancel();
                return;
            }
            float t = (float) animation.getAnimatedValue();
            image.setBounds(lerp(source.left, end.left, t), lerp(source.top, end.top, t),
                    lerp(source.right, end.right, t), lerp(source.bottom, end.bottom, t));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                root.getOverlay().remove(image);
                digits.setAlpha(alpha);
                mAnimator = null;
            }
        });
        animator.start();
        animator.setCurrentPlayTime(elapsed);
    }

    private static int lerp(int from, int to, float t) {
        return Math.round(from + (to - from) * t);
    }

    void cancel() {
        if (mAnimator != null) mAnimator.cancel();
    }
}

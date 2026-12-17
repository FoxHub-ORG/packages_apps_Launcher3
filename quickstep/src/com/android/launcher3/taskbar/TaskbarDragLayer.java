/*
 * Copyright (C) 2021 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.taskbar;

import static android.view.KeyEvent.ACTION_UP;
import static android.view.KeyEvent.KEYCODE_BACK;


import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.permission.SafeCloseable;
import android.util.AttributeSet;
import android.util.FloatProperty;
import android.view.CrossWindowBlurListeners;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewRootImpl;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.WindowInsetsCompat;

import com.android.app.viewcapture.ViewCaptureFactory;
import com.android.internal.graphics.drawable.BackgroundBlurDrawable;
import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.testing.TestLogging;
import com.android.launcher3.testing.shared.TestProtocol;
import com.android.launcher3.util.MultiPropertyFactory;
import com.android.launcher3.util.MultiPropertyFactory.MultiProperty;
import com.android.launcher3.views.BaseDragLayer;

/**
 * Top-level ViewGroup that hosts the TaskbarView as well as Views created by it such as Folder.
 */
public class TaskbarDragLayer extends BaseDragLayer<TaskbarActivityContext> {

    private static final int INDEX_ALL_OTHER_STATES = 0;
    private static final int INDEX_STASH_ANIM = 1;
    private static final int INDEX_COUNT = 2;

    private static final FloatProperty<TaskbarDragLayer> BG_ALPHA =
            new FloatProperty<>("taskbarBgAlpha") {
                @Override
                public void setValue(TaskbarDragLayer dragLayer, float alpha) {
                    dragLayer.mBackgroundRenderer.getPaint().setAlpha((int) (alpha * 255));
                    dragLayer.invalidate();
                }

                @Override
                public Float get(TaskbarDragLayer dragLayer) {
                    return dragLayer.mBackgroundRenderer.getPaint().getAlpha() / 255f;
                }
            };


    private final TaskbarBackgroundRenderer mBackgroundRenderer;
    private final ViewTreeObserver.OnComputeInternalInsetsListener mTaskbarInsetsComputer =
            this::onComputeTaskbarInsets;

    // Initialized in init.
    private TaskbarDragLayerController.TaskbarDragLayerCallbacks mControllerCallbacks;
    private SafeCloseable mViewCaptureCloseable;

    private float mTaskbarBackgroundOffset;
    private float mTaskbarBackgroundProgress;
    private boolean mIsAnimatingTaskbarPinning = false;

    private final MultiPropertyFactory<TaskbarDragLayer> mTaskbarBackgroundAlpha;
    private final Paint mColorOsDockFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mColorOsDockRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mColorOsDockRect = new RectF();
    private @Nullable BackgroundBlurDrawable mColorOsDockBlur;

    public TaskbarDragLayer(@NonNull Context context) {
        this(context, null);
    }

    public TaskbarDragLayer(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public TaskbarDragLayer(@NonNull Context context, @Nullable AttributeSet attrs,
            int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public TaskbarDragLayer(@NonNull Context context, @Nullable AttributeSet attrs,
            int defStyleAttr, int defStyleRes) {
        super(context, attrs, 1 /* alphaChannelCount */);
        mBackgroundRenderer = new TaskbarBackgroundRenderer(mContainer);

        mTaskbarBackgroundAlpha = new MultiPropertyFactory<>(this, BG_ALPHA, INDEX_COUNT,
                (a, b) -> a * b, 1f);
        mTaskbarBackgroundAlpha.get(INDEX_ALL_OTHER_STATES).setValue(0);
        mColorOsDockFillPaint.setStyle(Paint.Style.FILL);
        mColorOsDockRimPaint.setStyle(Paint.Style.STROKE);
    }

    public void init(TaskbarDragLayerController.TaskbarDragLayerCallbacks callbacks) {
        mControllerCallbacks = callbacks;
        mBackgroundRenderer.updateStashedHandleWidth(mContainer, getResources());
        recreateControllers();
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (insets != null) {
            WindowInsetsCompat insetsCompat = WindowInsetsCompat.toWindowInsetsCompat(insets, this);
            Insets imeInsets = insetsCompat.getInsets(WindowInsetsCompat.Type.ime());
            if (imeInsets != null) {
                mControllerCallbacks.onImeInsetChanged();
            }
        }
        return insets;
    }

    @Override
    public void recreateControllers() {
        super.recreateControllers();
        mControllers = mControllerCallbacks.getTouchControllers();
    }

    private void onComputeTaskbarInsets(ViewTreeObserver.InternalInsetsInfo insetsInfo) {
        if (mControllerCallbacks != null) {
            mControllerCallbacks.updateInsetsTouchability(insetsInfo);
        }
    }

    protected void onDestroy(boolean forceDestroy) {
        if (forceDestroy) {
            getViewTreeObserver().removeOnComputeInternalInsetsListener(mTaskbarInsetsComputer);
        }
    }

    protected void onDestroy() {
        onDestroy(false /*forceDestroy*/);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnComputeInternalInsetsListener(mTaskbarInsetsComputer);
        mViewCaptureCloseable = ViewCaptureFactory.getInstance(getContext())
                .startCapture(getRootView(), ".Taskbar");
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mViewCaptureCloseable.close();
        onDestroy(true);
    }

    @Override
    protected boolean isEventWithinSystemGestureRegion(MotionEvent ev) {
        final float x = ev.getX();
        final float y = ev.getY();

        return x >= mSystemGestureRegion.left && x < getWidth() - mSystemGestureRegion.right
                && y >= mSystemGestureRegion.top;
    }

    @Override
    protected boolean canFindActiveController() {
        // Unlike super class, we want to be able to find controllers when touches occur in the
        // gesture area. For example, this allows Folder to close itself when touching the Taskbar.
        return true;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (mContainer.isDestroyed()) return;
        float backgroundHeight = mControllerCallbacks.getTaskbarBackgroundHeight()
                * Math.max(1f - mTaskbarBackgroundOffset, 0f);
        mBackgroundRenderer.setBackgroundHeight(backgroundHeight);
        mBackgroundRenderer.setBackgroundProgress(mTaskbarBackgroundProgress);
        mBackgroundRenderer.draw(canvas);
        if (mBackgroundRenderer.getPaint().getAlpha() == 0
                && Utilities.isColorOSDockEnabled(mContainer)) {
            drawColorOsTaskbarDockGlass(canvas);
        }
        super.dispatchDraw(canvas);
        mControllerCallbacks.drawDebugUi(canvas);
    }

    private void drawColorOsTaskbarDockGlass(Canvas canvas) {
        TaskbarView taskbarView = findViewById(R.id.taskbar_view);
        if (taskbarView == null || taskbarView.getVisibility() != View.VISIBLE) return;
        float alpha = taskbarView.getAlpha();
        if (alpha <= 0.05f || taskbarView.getChildCount() == 0) return;

        float minLeft = Float.MAX_VALUE;
        float minTop = Float.MAX_VALUE;
        float maxRight = -Float.MAX_VALUE;
        float maxBottom = -Float.MAX_VALUE;
        int visibleCount = 0;
        float baseX = taskbarView.getLeft() + taskbarView.getTranslationX();
        float baseY = taskbarView.getTop() + taskbarView.getTranslationY();
        for (int i = 0; i < taskbarView.getChildCount(); i++) {
            View child = taskbarView.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() <= 0
                    || child.getHeight() <= 0 || child.getAlpha() <= 0.05f) {
                continue;
            }
            float l = baseX + child.getLeft() + child.getTranslationX();
            float t = baseY + child.getTop() + child.getTranslationY();
            float r = l + child.getWidth();
            float b = t + child.getHeight();
            if (l < minLeft) minLeft = l;
            if (t < minTop) minTop = t;
            if (r > maxRight) maxRight = r;
            if (b > maxBottom) maxBottom = b;
            visibleCount++;
        }
        if (visibleCount == 0) return;

        float density = getResources().getDisplayMetrics().density;
        float padH = 18f * density;
        float padV = 10f * density;
        mColorOsDockRect.set(
                Math.max(8f * density, minLeft - padH),
                Math.max(0f, minTop - padV),
                Math.min(getWidth() - 8f * density, maxRight + padH),
                Math.min(getHeight() - 2f * density, maxBottom + padV));
        if (mColorOsDockRect.width() <= 0 || mColorOsDockRect.height() <= 0) return;

        float radius = Math.min(mColorOsDockRect.height() / 2f, 26f * density);
        boolean blurSupported = CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled();
        ViewRootImpl viewRoot = getViewRootImpl();
        if (blurSupported && viewRoot != null) {
            if (mColorOsDockBlur == null) {
                mColorOsDockBlur = viewRoot.createBackgroundBlurDrawable();
            }
            if (mColorOsDockBlur != null) {
                mColorOsDockBlur.setBlurRadius(Math.min(36, Math.round(14f * density)));
                mColorOsDockBlur.setCornerRadius(radius);
                mColorOsDockBlur.setColor(Color.argb(Math.round(56 * alpha), 255, 255, 255));
                mColorOsDockBlur.setBounds(
                        Math.round(mColorOsDockRect.left),
                        Math.round(mColorOsDockRect.top),
                        Math.round(mColorOsDockRect.right),
                        Math.round(mColorOsDockRect.bottom));
                mColorOsDockBlur.draw(canvas);
            }
        } else {
            mColorOsDockFillPaint.setColor(Color.argb(Math.round(64 * alpha), 255, 255, 255));
            canvas.drawRoundRect(mColorOsDockRect, radius, radius, mColorOsDockFillPaint);
        }
        mColorOsDockRimPaint.setStrokeWidth(Math.max(1f, 1f * density));
        mColorOsDockRimPaint.setColor(Color.argb(Math.round(88 * alpha), 255, 255, 255));
        canvas.drawRoundRect(mColorOsDockRect, radius, radius, mColorOsDockRimPaint);
    }

    /**
     * Sets animation boolean when taskbar pinning animation starts or stops.
     */
    public void setAnimatingTaskbarPinning(boolean animatingTaskbarPinning) {
        mIsAnimatingTaskbarPinning = animatingTaskbarPinning;
        mBackgroundRenderer.setAnimatingPinning(mIsAnimatingTaskbarPinning);
    }

    protected MultiProperty getBackgroundRendererAlpha() {
        return mTaskbarBackgroundAlpha.get(INDEX_ALL_OTHER_STATES);
    }

    protected MultiProperty getBackgroundRendererAlphaForStash() {
        return mTaskbarBackgroundAlpha.get(INDEX_STASH_ANIM);
    }

    /**
     * Sets the value for taskbar background switching between persistent and transient backgrounds.
     * @param progress 0 is transient background, 1 is persistent background.
     */
    protected void setTaskbarBackgroundProgress(float progress) {
        mTaskbarBackgroundProgress = progress;
        invalidate();
    }

    /**
     * Sets the translation of the background color behind all the Taskbar contents.
     * @param offset 0 is fully onscreen, 1 is fully offscreen.
     */
    protected void setTaskbarBackgroundOffset(float offset) {
        mTaskbarBackgroundOffset = offset;
        invalidate();
    }

    /**
     * Sets the roundness of the round corner above Taskbar.
     * @param cornerRoundness 0 has no round corner, 1 has complete round corner.
     */
    protected void setCornerRoundness(float cornerRoundness) {
        mBackgroundRenderer.setCornerRoundness(cornerRoundness);
        invalidate();
    }

    /*
     * Sets the translation of the background during the swipe up gesture.
     */
    protected void setBackgroundTranslationYForSwipe(float translationY) {
        mBackgroundRenderer.setTranslationYForSwipe(translationY);
        invalidate();
    }

    /*
     * Sets the translation of the background during the spring on stash animation.
     */
    protected void setBackgroundTranslationYForStash(float translationY) {
        mBackgroundRenderer.setTranslationYForStash(translationY);
        invalidate();
    }

    protected void setBackgroundTranslationXForBubbleBar(float translationX) {
        mBackgroundRenderer.setTranslationXForBubbleBar(translationX);
        invalidate();
    }

    /** Returns the bounds in DragLayer coordinates of where the transient background was drawn. */
    protected RectF getLastDrawnTransientRect() {
        return mBackgroundRenderer.getLastDrawnTransientRect();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        TestLogging.recordMotionEvent(TestProtocol.SEQUENCE_MAIN, "Touch event", ev);
        mControllerCallbacks.onDispatchTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    /** Called while Taskbar window is focusable, e.g. when pressing back while a folder is open */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        final boolean backEvent =
                event.getAction() == ACTION_UP && event.getKeyCode() == KEYCODE_BACK;
        final boolean escEvent = event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE && event.hasNoModifiers();
        if (backEvent || escEvent) {
            AbstractFloatingView topView = AbstractFloatingView.getTopOpenView(mContainer);
            if (topView != null && topView.canHandleBack()) {
                topView.onBackInvoked();
                // Handled by the floating view.
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * Sets animation boolean when only animating persistent taskbar.
     */
    public void setIsAnimatingPersistentTaskbarBackground(boolean animatingPersistentTaskbarBg) {
        mBackgroundRenderer.setAnimatingPersistentTaskbar(animatingPersistentTaskbarBg);
    }

    /**
     * Sets animation boolean when only animating transient taskbar.
     */
    public void setIsAnimatingTransientTaskbarBackground(boolean animatingTransientTaskbarBg) {
        mBackgroundRenderer.setAnimatingTransientTaskbar(animatingTransientTaskbarBg);
    }


    /**
     * Sets the width percentage to inset the transient taskbar's background from the left and from
     * the right.
     */
    public void setBackgroundHorizontalInsets(float insetPercentage) {
        mBackgroundRenderer.setBackgroundHorizontalInsets(insetPercentage);
        invalidate();
    }
}

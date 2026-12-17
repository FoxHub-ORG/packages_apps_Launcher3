/*
 * Copyright (C) 2011 The Android Open Source Project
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

package com.android.launcher3;

import static android.view.View.MeasureSpec.makeMeasureSpec;

import static com.android.launcher3.LauncherAnimUtils.VIEW_TRANSLATE_X;
import static com.android.launcher3.util.MultiTranslateDelegate.INDEX_BUBBLE_ADJUSTMENT_ANIM;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.CrossWindowBlurListeners;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewDebug;
import android.view.ViewGroup;
import android.view.ViewRootImpl;
import android.widget.FrameLayout;

import com.android.internal.graphics.drawable.BackgroundBlurDrawable;

import androidx.annotation.IntDef;
import androidx.annotation.Nullable;

import com.android.launcher3.ShortcutAndWidgetContainer.TranslationProvider;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.dagger.LauncherComponentProvider;
import com.android.launcher3.dragndrop.SystemDragItemInfo;
import com.android.launcher3.homescreenfiles.HomeScreenFilesUtilsKt;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.util.HorizontalInsettableView;
import com.android.launcher3.util.LauncherBindableItemsContainer.ItemOperator;
import com.android.launcher3.util.MultiPropertyFactory;
import com.android.launcher3.util.MultiPropertyFactory.MultiProperty;
import com.android.launcher3.util.MultiTranslateDelegate;
import com.android.launcher3.util.MultiValueAlpha;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.widget.PendingAddWidgetInfo;

import java.io.PrintWriter;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * View class that represents the bottom row of the home screen.
 */
public class Hotseat extends CellLayout implements Insettable {

    public static final int ALPHA_CHANNEL_TASKBAR_ALIGNMENT = 0;
    public static final int ALPHA_CHANNEL_PREVIEW_RENDERER = 1;
    public static final int ALPHA_CHANNEL_TASKBAR_STASH = 2;
    public static final int ALPHA_CHANNEL_ASSISTANT_VISIBILITY = 3;
    public static final int ALPHA_CHANNEL_CHANNELS_COUNT = 4;

    @Retention(RetentionPolicy.RUNTIME)
    @IntDef({ALPHA_CHANNEL_TASKBAR_ALIGNMENT, ALPHA_CHANNEL_PREVIEW_RENDERER,
            ALPHA_CHANNEL_TASKBAR_STASH, ALPHA_CHANNEL_ASSISTANT_VISIBILITY})
    public @interface HotseatQsbAlphaId {
    }

    public static final int ICONS_TRANSLATION_X_NAV_BAR_ALIGNMENT = 0;
    public static final int ICONS_TRANSLATION_X_CHANNELS_COUNT = 1;

    @Retention(RetentionPolicy.RUNTIME)
    @IntDef({ICONS_TRANSLATION_X_NAV_BAR_ALIGNMENT})
    public @interface IconsTranslationX {
    }

    // Ratio of empty space, qsb should take up to appear visually centered.
    public static final float QSB_CENTER_FACTOR = .325f;
    private static final int BUBBLE_BAR_ADJUSTMENT_ANIMATION_DURATION_MS = 250;

    @ViewDebug.ExportedProperty(category = "launcher")
    private boolean mHasVerticalHotseat;
    private Workspace<?> mWorkspace;
    private boolean mSendTouchToWorkspace;
    private final MultiValueAlpha mIconsAlphaChannels;
    private final @Nullable MultiValueAlpha mQsbAlphaChannels;

    private @Nullable MultiProperty mQsbTranslationX;

    private final MultiPropertyFactory mIconsTranslationXFactory;

    private final @Nullable View mQsb;
    private final Paint mColorOsDockFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mColorOsDockRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mColorOsDockRect = new RectF();
    private @Nullable BackgroundBlurDrawable mColorOsDockBlur;
    private boolean mColorOsDockEnabled;
    private boolean mColorOsDockObserverRegistered;
    private final ContentObserver mColorOsDockObserver =
            new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    mColorOsDockEnabled = Utilities.isColorOSDockEnabled(getContext());
                    if (mQsb != null) {
                        mQsb.setVisibility(mColorOsDockEnabled ? View.GONE : View.VISIBLE);
                    }
                    InvariantDeviceProfile.INSTANCE.get(getContext()).reset();
                    if (mActivity instanceof Launcher launcher) {
                        launcher.recreate();
                        return;
                    }
                    requestLayout();
                    invalidate();
                }
            };

    public Hotseat(Context context) {
        this(context, null);
    }

    public Hotseat(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public Hotseat(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        if (Utilities.showQSB(context)) {
            mQsb = LayoutInflater.from(context)
                    .inflate(R.layout.qsb_container_hotseat_pixel, this, false);
        } else {
            mQsb = null;
        }

        if (mQsb != null) {
            addView(mQsb);
            if (mQsb instanceof Reorderable qsbReorderable) {
                mQsbTranslationX = qsbReorderable.getTranslateDelegate()
                        .getTranslationX(MultiTranslateDelegate.INDEX_NAV_BAR_ANIM);
            }
            mQsbAlphaChannels = new MultiValueAlpha(mQsb, ALPHA_CHANNEL_CHANNELS_COUNT);
            mQsbAlphaChannels.setUpdateVisibility(true);
        } else {
            mQsbAlphaChannels = null;
        }

        mIconsAlphaChannels = new MultiValueAlpha(getShortcutsAndWidgets(),
                ALPHA_CHANNEL_CHANNELS_COUNT);
        mIconsAlphaChannels.setUpdateVisibility(true);
        mIconsTranslationXFactory = new MultiPropertyFactory<>(getShortcutsAndWidgets(),
                VIEW_TRANSLATE_X, ICONS_TRANSLATION_X_CHANNELS_COUNT, Float::sum);
        mColorOsDockEnabled = Utilities.isColorOSDockEnabled(context);
        mColorOsDockFillPaint.setStyle(Paint.Style.FILL);
        mColorOsDockRimPaint.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mColorOsDockEnabled = Utilities.isColorOSDockEnabled(getContext());
        if (!mColorOsDockObserverRegistered) {
            getContext().getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Settings.System.COLOROS_DOCK_ENABLED),
                    false,
                    mColorOsDockObserver,
                    UserHandle.USER_ALL);
            mColorOsDockObserverRegistered = true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mColorOsDockObserverRegistered) {
            getContext().getContentResolver().unregisterContentObserver(mColorOsDockObserver);
            mColorOsDockObserverRegistered = false;
        }
        mColorOsDockBlur = null;
        super.onDetachedFromWindow();
    }

    /** Provides translation X for hotseat icons for the channel. */
    public MultiProperty getIconsTranslationX(@IconsTranslationX int channelId) {
        return mIconsTranslationXFactory.get(channelId);
    }

    /** Provides translation X for hotseat Qsb. */
    @Nullable
    public MultiProperty getQsbTranslationX() {
        return mQsbTranslationX;
    }

    /**
     * Returns orientation specific cell X given invariant order in the hotseat
     */
    public int getCellXFromOrder(int rank) {
        return mHasVerticalHotseat ? 0 : rank;
    }

    /**
     * Returns orientation specific cell Y given invariant order in the hotseat
     */
    public int getCellYFromOrder(int rank) {
        return mHasVerticalHotseat ? (getCountY() - (rank + 1)) : 0;
    }

    boolean isHasVerticalHotseat() {
        return mHasVerticalHotseat;
    }

    /** Returns whether the hotseat is a valid drop target for the specified drag object. */
    public boolean isValidDropTarget(DropTarget.DragObject dragObject) {
        final ShortcutAndWidgetContainer shortcutAndWidgetContainer = getShortcutsAndWidgets();
        return shortcutAndWidgetContainer != null
                && shortcutAndWidgetContainer.getVisibility() == View.VISIBLE
                && isSupportedDrag(dragObject);
    }

    public void resetLayout(boolean hasVerticalHotseat) {
        ActivityContext activityContext = ActivityContext.lookupContext(getContext());
        boolean bubbleBarEnabled = activityContext.isBubbleBarEnabled();
        boolean hasBubbles = activityContext.hasBubbles();
        removeAllViewsInLayout();
        mHasVerticalHotseat = hasVerticalHotseat;
        DeviceProfile dp = mActivity.getDeviceProfile();

        if (bubbleBarEnabled) {
            if (dp.shouldAdjustHotseatForBubbleBar(getContext(), hasBubbles)) {
                getShortcutsAndWidgets().setTranslationProvider(
                        cellX -> dp.getHotseatAdjustedTranslation(getContext(), cellX));
                if (mQsb != null && mQsb instanceof HorizontalInsettableView) {
                    HorizontalInsettableView insettableQsb = (HorizontalInsettableView) mQsb;
                    final float insetFraction =
                            (float) dp.getWorkspaceProfile().getIconSizePx()
                                    / dp.getHotseatProfile().getQsbWidth();
                    // post this to the looper so that QSB has a chance to redraw itself, e.g.
                    // after device rotation
                    mQsb.post(() -> insettableQsb.setHorizontalInsets(insetFraction));
                }
            } else {
                getShortcutsAndWidgets().setTranslationProvider(null);
                if (mQsb != null && mQsb instanceof HorizontalInsettableView) {
                    ((HorizontalInsettableView) mQsb).setHorizontalInsets(0);
                }
            }
        }

        resetCellSize(dp);
        if (hasVerticalHotseat) {
            setGridSize(1, dp.getHotseatProfile().getNumShownIcons());
        } else {
            setGridSize(dp.getHotseatProfile().getNumShownIcons(), 1);
        }
    }

    /**
     * Adjust the hotseat icons for the bubble bar.
     *
     * <p>When the bubble bar becomes visible, if needed, this method animates the hotseat icons
     * to reduce the spacing between them and make room for the bubble bar. The QSB width is
     * animated as well to align with the hotseat icons.
     *
     * <p>When the bubble bar goes away, any adjustments that were previously made are reversed.
     */
    public void adjustForBubbleBar(boolean isBubbleBarVisible) {
        DeviceProfile dp = mActivity.getDeviceProfile();
        boolean shouldAdjust = isBubbleBarVisible
                && dp.shouldAdjustHotseatOrQsbForBubbleBar(getContext());
        boolean shouldAdjustHotseat = shouldAdjust
                && dp.shouldAlignBubbleBarWithHotseat();
        ShortcutAndWidgetContainer icons = getShortcutsAndWidgets();
        // update the translation provider for future layout passes of hotseat icons.
        if (shouldAdjustHotseat) {
            icons.setTranslationProvider(
                    cellX -> dp.getHotseatAdjustedTranslation(getContext(), cellX));
        } else {
            icons.setTranslationProvider(null);
        }
        AnimatorSet animatorSet = new AnimatorSet();
        for (int i = 0; i < icons.getChildCount(); i++) {
            View child = icons.getChildAt(i);
            if (child.getLayoutParams() instanceof CellLayoutLayoutParams lp) {
                float tx = shouldAdjustHotseat
                        ? dp.getHotseatAdjustedTranslation(getContext(), lp.getCellX()) : 0;
                if (child instanceof Reorderable) {
                    MultiTranslateDelegate mtd = ((Reorderable) child).getTranslateDelegate();
                    animatorSet.play(
                            mtd.getTranslationX(INDEX_BUBBLE_ADJUSTMENT_ANIM).animateToValue(tx));
                } else {
                    animatorSet.play(ObjectAnimator.ofFloat(child, VIEW_TRANSLATE_X, tx));
                }
            }
        }
        //TODO(b/381109832) refactor & simplify adjustment logic
        boolean shouldAdjustQsb =
                shouldAdjustHotseat || (shouldAdjust && dp.shouldAlignBubbleBarWithQSB());
        if (mQsb != null && mQsb instanceof HorizontalInsettableView horizontalInsettableQsb) {
            final float currentInsetFraction = horizontalInsettableQsb.getHorizontalInsets();
            final float targetInsetFraction = shouldAdjustQsb
                    ? (float) dp.getWorkspaceProfile().getIconSizePx() / dp.getHotseatProfile()
                    .getQsbWidth()
                    : 0;
            ValueAnimator qsbAnimator =
                    ValueAnimator.ofFloat(currentInsetFraction, targetInsetFraction);
            qsbAnimator.addUpdateListener(animation -> {
                float insetFraction = (float) animation.getAnimatedValue();
                horizontalInsettableQsb.setHorizontalInsets(insetFraction);
            });
            animatorSet.play(qsbAnimator);
        }
        animatorSet.setDuration(BUBBLE_BAR_ADJUSTMENT_ANIMATION_DURATION_MS).start();
    }

    @Override
    protected int getTranslationXForCell(int cellX, int cellY) {
        TranslationProvider translationProvider = getShortcutsAndWidgets().getTranslationProvider();
        if (translationProvider == null) return 0;
        return (int) translationProvider.getTranslationX(cellX);
    }

    @Override
    public void setInsets(Rect insets) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
        DeviceProfile grid = mActivity.getDeviceProfile();

        int topOverlap = 0;
        if (grid.isVerticalBarLayout()) {
            if (mQsb != null) mQsb.setVisibility(View.GONE);
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            if (grid.isSeascape()) {
                lp.gravity = Gravity.LEFT;
                lp.width = grid.getHotseatProfile().getBarSizePx() + insets.left;
            } else {
                lp.gravity = Gravity.RIGHT;
                lp.width = grid.getHotseatProfile().getBarSizePx() + insets.right;
            }
        } else {
            if (mQsb != null) {
                mQsb.setVisibility(mColorOsDockEnabled ? View.GONE : View.VISIBLE);
            }
            lp.gravity = Gravity.BOTTOM;
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;

            // Since QSB is laid out relative to bottom, it expects a certain amount of available
            // space in its parent (hotseat). If hotseatBarSizePx is less than that, we let it go
            // beyond and offset the content accordingly.
            int totalHeightForQsb = grid.getQsbOffsetY() + grid.getHotseatProfile().getQsbHeight();
            topOverlap = Math.max(0, totalHeightForQsb - grid.getHotseatProfile().getBarSizePx());
            lp.height = grid.getHotseatProfile().getBarSizePx() + topOverlap;
        }

        Rect padding = grid.getHotseatLayoutPadding(getContext());
        if (mColorOsDockEnabled && !grid.isVerticalBarLayout()) {
            lp.height = Math.max(lp.height,
                    padding.top + grid.getHotseatProfile().getCellHeightPx() + padding.bottom);
        }
        setPadding(padding.left, padding.top + topOverlap, padding.right, padding.bottom);
        setLayoutParams(lp);
        InsettableFrameLayout.dispatchInsets(this, insets);
    }

    public void setWorkspace(Workspace<?> w) {
        mWorkspace = w;
        setCellLayoutContainer(w);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        // We allow horizontal workspace scrolling from within the Hotseat. We do this by delegating
        // touch intercept the Workspace, and if it intercepts, delegating touch to the Workspace
        // for the remainder of the this input stream.
        int yThreshold = getMeasuredHeight() - getPaddingBottom();
        if (mWorkspace != null && ev.getY() <= yThreshold) {
            mSendTouchToWorkspace = mWorkspace.onInterceptTouchEvent(ev);
            return mSendTouchToWorkspace;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // See comment in #onInterceptTouchEvent
        if (mSendTouchToWorkspace) {
            final int action = event.getAction();
            switch (action & MotionEvent.ACTION_MASK) {
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mSendTouchToWorkspace = false;
            }
            return mWorkspace.onTouchEvent(event);
        }
        // Always let touch follow through to Workspace.
        return false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        if (mQsb != null && mQsb.getVisibility() != View.GONE) {
            DeviceProfile dp = mActivity.getDeviceProfile();
            mQsb.measure(
                    makeMeasureSpec(dp.getHotseatProfile().getQsbWidth(), MeasureSpec.EXACTLY),
                    makeMeasureSpec(dp.getHotseatProfile().getQsbHeight(), MeasureSpec.EXACTLY)
            );
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);

        if (mQsb == null || mQsb.getVisibility() == View.GONE) return;

        int qsbMeasuredWidth = mQsb.getMeasuredWidth();
        int left;
        DeviceProfile dp = mActivity.getDeviceProfile();
        if (dp.getHotseatProfile().isQsbInline()) {
            int qsbSpace = dp.getHotseatProfile().getBorderSpace();
            left = Utilities.isRtl(getResources()) ? r - getPaddingRight() + qsbSpace
                    : l + getPaddingLeft() - qsbMeasuredWidth - qsbSpace;
        } else {
            left = (r - l - qsbMeasuredWidth) / 2;
        }
        int right = left + qsbMeasuredWidth;

        int bottom = b - t - dp.getQsbOffsetY();
        int top = bottom - dp.getHotseatProfile().getQsbHeight();
        mQsb.layout(left, top, right, bottom);
    }

    /**
     * Sets the alpha value of the specified alpha channel of just our ShortcutAndWidgetContainer.
     */
    public void setIconsAlpha(float alpha, @HotseatQsbAlphaId int channelId) {
        getIconsAlpha(channelId).setValue(alpha);
    }

    /**
     * Sets the alpha value of just our QSB.
     */
    public void setQsbAlpha(float alpha, @HotseatQsbAlphaId int channelId) {
        MultiProperty prop = getQsbAlpha(channelId);
        if (prop != null) {
            prop.setValue(alpha);
        }
    }

    /** Returns the alpha channel for ShortcutAndWidgetContainer */
    public MultiProperty getIconsAlpha(@HotseatQsbAlphaId int channelId) {
        return mIconsAlphaChannels.get(channelId);
    }

    /** Returns the alpha channel for Qsb, or null if QSB is not present */
    @Nullable
    public MultiProperty getQsbAlpha(@HotseatQsbAlphaId int channelId) {
        return mQsbAlphaChannels != null ? mQsbAlphaChannels.get(channelId) : null;
    }

    /**
     * Returns the QSB inside hotseat, or null if QSB is not enabled.
     */
    @Nullable
    public View getQsb() {
        return mQsb;
    }

    @Nullable
    @Override
    public View mapOverItems(ItemOperator op) {
        if (mQsb != null
                && mQsb.getTag() instanceof ItemInfo info
                && op.evaluate(info, mQsb)) {
            return mQsb;
        }
        return super.mapOverItems(op);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (mColorOsDockEnabled && !mHasVerticalHotseat) {
            drawColorOsDockGlass(canvas);
        }
        super.dispatchDraw(canvas);
    }

    private void drawColorOsDockGlass(Canvas canvas) {
        ShortcutAndWidgetContainer icons = getShortcutsAndWidgets();
        if (icons == null || icons.getChildCount() == 0) return;
        float iconsAlpha = icons.getAlpha();
        if (iconsAlpha <= 0.01f) return;

        float minLeft = Float.MAX_VALUE;
        float minTop = Float.MAX_VALUE;
        float maxRight = -Float.MAX_VALUE;
        float maxBottom = -Float.MAX_VALUE;
        int visibleCount = 0;

        float containerOffsetX = icons.getLeft() + icons.getTranslationX();
        float containerOffsetY = icons.getTop() + icons.getTranslationY();
        int iconSizePx = mActivity.getDeviceProfile().getWorkspaceProfile().getIconSizePx();
        for (int i = 0; i < icons.getChildCount(); i++) {
            View child = icons.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() <= 0) continue;
            float childLeft = containerOffsetX + child.getLeft() + child.getTranslationX();
            float childTop = containerOffsetY + child.getTop() + child.getTranslationY();
            float l;
            float r;
            float t;
            float b;
            if (child instanceof BubbleTextView && child.getWidth() > iconSizePx) {
                float cx = childLeft + child.getWidth() / 2f;
                l = cx - iconSizePx / 2f;
                r = cx + iconSizePx / 2f;
            } else {
                l = childLeft;
                r = childLeft + child.getWidth();
            }
            if (child instanceof BubbleTextView) {
                int pt = child.getPaddingTop();
                t = (pt > 0)
                        ? (childTop + pt)
                        : (childTop + Math.max(0f, (child.getHeight() - iconSizePx) / 2f));
                b = Math.min(childTop + child.getHeight(), t + iconSizePx);
            } else {
                t = childTop;
                b = childTop + child.getHeight();
            }
            if (l < minLeft) minLeft = l;
            if (t < minTop) minTop = t;
            if (r > maxRight) maxRight = r;
            if (b > maxBottom) maxBottom = b;
            visibleCount++;
        }
        if (visibleCount == 0) return;

        float density = getResources().getDisplayMetrics().density;
        float padH = 16f * density;
        float padV = 12f * density;
        float rectLeft = Math.max(8f * density, minLeft - padH);
        float rectRight = Math.min(getWidth() - 8f * density, maxRight + padH);
        float rectBottom = Math.min(getHeight() - 2f * density, maxBottom + padV);
        float rectTop = Math.max(2f * density, minTop - padV);
        mColorOsDockRect.set(rectLeft, rectTop, rectRight, rectBottom);
        if (mColorOsDockRect.width() <= 0 || mColorOsDockRect.height() <= 0) return;

        float radius = Math.min(mColorOsDockRect.height() / 2f, 22f * density);
        boolean blurSupported = CrossWindowBlurListeners.getInstance().isCrossWindowBlurEnabled();
        ViewRootImpl viewRoot = getViewRootImpl();
        if (blurSupported && viewRoot != null) {
            if (mColorOsDockBlur == null) {
                mColorOsDockBlur = viewRoot.createBackgroundBlurDrawable();
            }
            if (mColorOsDockBlur != null) {
                mColorOsDockBlur.setBlurRadius(Math.min(36, Math.round(14f * density)));
                mColorOsDockBlur.setCornerRadius(radius);
                mColorOsDockBlur.setColor(Color.argb(Math.round(66 * iconsAlpha), 255, 255, 255));
                mColorOsDockBlur.setBounds(
                        Math.round(mColorOsDockRect.left),
                        Math.round(mColorOsDockRect.top),
                        Math.round(mColorOsDockRect.right),
                        Math.round(mColorOsDockRect.bottom));
                mColorOsDockBlur.draw(canvas);
            }
        } else {
            mColorOsDockFillPaint.setColor(
                    Color.argb(Math.round(74 * iconsAlpha), 255, 255, 255));
            canvas.drawRoundRect(mColorOsDockRect, radius, radius, mColorOsDockFillPaint);
        }

        mColorOsDockRimPaint.setStrokeWidth(Math.max(1f, 1f * density));
        mColorOsDockRimPaint.setColor(Color.argb(Math.round(92 * iconsAlpha), 255, 255, 255));
        canvas.drawRoundRect(mColorOsDockRect, radius, radius, mColorOsDockRimPaint);
    }

    /** Dumps the Hotseat internal state */
    public void dump(String prefix, PrintWriter writer) {
        writer.println(prefix + "Hotseat:");
        mIconsAlphaChannels.dump(
                prefix + "\t",
                writer,
                "mIconsAlphaChannels",
                "ALPHA_CHANNEL_TASKBAR_ALIGNMENT",
                "ALPHA_CHANNEL_PREVIEW_RENDERER",
                "ALPHA_CHANNEL_TASKBAR_STASH");
        if (mQsbAlphaChannels != null) {
            mQsbAlphaChannels.dump(
                    prefix + "\t",
                    writer,
                    "mQsbAlphaChannels",
                    "ALPHA_CHANNEL_TASKBAR_ALIGNMENT",
                    "ALPHA_CHANNEL_PREVIEW_RENDERER",
                    "ALPHA_CHANNEL_TASKBAR_STASH"
            );
        }
    }

    // TODO(b/479881252): Determine whether it still makes sense to disallow all instances of
    //  `SystemDragItemInfo` once `SystemDragController` is supported in all `ActivityContext`s. The
    //  current assumption is that `SystemDragItemInfo` indicates files dragged from another app.
    private boolean isSupportedDrag(DropTarget.DragObject d) {
        return !(HomeScreenFilesUtilsKt.isFileSystemItem(d.dragInfo)
                || d.dragInfo instanceof LauncherAppWidgetInfo
                || d.dragInfo instanceof PendingAddWidgetInfo
                || d.dragInfo instanceof SystemDragItemInfo);
    }

}

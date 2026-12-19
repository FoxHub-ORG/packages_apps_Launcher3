/*
 * Copyright (C) 2017 The Android Open Source Project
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

package com.android.launcher3.folder;

import static com.android.launcher3.BubbleTextView.DISPLAY_FOLDER;
import static com.android.launcher3.LauncherSettings.Favorites.DESKTOP_ICON_FLAG;
import static com.android.launcher3.Utilities.dpToPx;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.ENTER_INDEX;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.EXIT_INDEX;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.MAX_NUM_ITEMS_IN_PREVIEW;
import static com.android.launcher3.folder.FolderIcon.DROP_IN_ANIMATION_DURATION;
import static com.android.launcher3.graphics.AutomatedIconDelegate.newAutomatedIcon;
import static com.android.launcher3.graphics.PreloadIconDelegate.newPendingIcon;
import static com.android.launcher3.icons.BitmapInfo.FLAG_THEMED;
import static com.android.launcher3.model.data.ItemInfoWithIcon.FLAG_AUTOMATED;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.FloatProperty;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Flags;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.apppairs.AppPairIcon;
import com.android.launcher3.apppairs.AppPairIconDrawingParams;
import com.android.launcher3.apppairs.AppPairIconGraphic;
import com.android.launcher3.graphics.AutomatedIconDelegate;
import com.android.launcher3.icons.FastBitmapDrawable;
import com.android.launcher3.model.data.AppPairInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.ItemInfoWithIcon;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.graphics.ThemeManager;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Manages the drawing and animations of {@link PreviewItemDrawingParams} for a {@link FolderIcon}.
 */
public class PreviewItemManager {

    private static final String TAG = "PreviewItemManager";

    private static final FloatProperty<PreviewItemManager> CURRENT_PAGE_ITEMS_TRANS_X =
            new FloatProperty<PreviewItemManager>("currentPageItemsTransX") {
                @Override
                public void setValue(PreviewItemManager manager, float v) {
                    manager.mCurrentPageItemsTransX = v;
                    manager.onParamsChanged();
                }

                @Override
                public Float get(PreviewItemManager manager) {
                    return manager.mCurrentPageItemsTransX;
                }
            };

    private final Context mContext;
    private final FolderIcon mIcon;
    @VisibleForTesting
    public final int mIconSize;

    // These variables are all associated with the drawing of the preview; they are stored
    // as member variables for shared usage and to avoid computation on each frame
    private float mIntrinsicIconSize = -1;
    private int mTotalWidth = -1;
    private int mTotalHeight = -1;
    private int mPrevSpanX = -1;
    private int mPrevSpanY = -1;
    private int mPrevTopPadding = -1;
    private int mPrevLabelHeight = -1;
    private int mPrevFolderStyle = -1;
    private Drawable mReferenceDrawable = null;

    private int mNumOfPrevItems = 0;

    // These hold the first page preview items
    private ArrayList<PreviewItemDrawingParams> mFirstPageParams = new ArrayList<>();
    // These hold the current page preview items. It is empty if the current page is the first page.
    private ArrayList<PreviewItemDrawingParams> mCurrentPageParams = new ArrayList<>();

    // We clip the preview items during the middle of the animation, so that it does not go outside
    // of the visual shape. We stop clipping at this threshold, since the preview items ultimately
    // do not get cropped in their resting state.
    private final float mClipThreshold;
    private float mCurrentPageItemsTransX = 0;
    private float mPageSlideDistance;
    private boolean mShouldSlideInFirstPage;
    private final Paint mIndicatorPaint;

    static final int INITIAL_ITEM_ANIMATION_DURATION = 350;
    private static final int FINAL_ITEM_ANIMATION_DURATION = 200;

    private static final int SLIDE_IN_FIRST_PAGE_ANIMATION_DURATION_DELAY = 100;
    private static final int SLIDE_IN_FIRST_PAGE_ANIMATION_DURATION = 300;

    public PreviewItemManager(FolderIcon icon) {
        mContext = icon.getContext();
        mIcon = icon;
        mIconSize = ActivityContext.lookupContext(
                mContext).getDeviceProfile().getFolderProfile().getChildIconSizePx();
        mClipThreshold = dpToPx(1f);
        mIndicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    }

    public ItemInfo getItemAtPosition(float x, float y) {
        PreviewItemDrawingParams params = findVisibleItemParamsAtPosition(x, y);
        return params == null ? null : params.item;
    }

    @Nullable
    public ItemInfo getVisibleItem(Predicate<ItemInfo> matcher) {
        PreviewItemDrawingParams params = findVisibleItemParams(matcher);
        return params == null ? null : params.item;
    }

    public boolean isItemInPreview(ItemInfo item) {
        return findVisibleItemParams(candidate -> candidate == item) != null;
    }

    public boolean getPreviewItemBounds(ItemInfo item, Rect outBounds) {
        PreviewItemDrawingParams params = findVisibleItemParams(candidate -> candidate == item);
        if (params == null) {
            outBounds.setEmpty();
            return false;
        }
        return getBoundsForParams(params, outBounds);
    }

    public boolean setItemHidden(ItemInfo item, boolean hidden) {
        PreviewItemDrawingParams params = findItemParams(candidate -> candidate == item,
                true /* includeHidden */);
        if (params == null) {
            return false;
        }
        if (params.hidden != hidden) {
            params.hidden = hidden;
            onParamsChanged();
        }
        return true;
    }

    /**
     * @param reverse If true, animates the final item in the preview to be full size. If false,
     *                animates the first item to its position in the preview.
     */
    public FolderPreviewItemAnim createFirstItemAnimation(final boolean reverse,
            final Runnable onCompleteRunnable) {
        if (mFirstPageParams.isEmpty()) {
            if (onCompleteRunnable != null) {
                onCompleteRunnable.run();
            }
            return null;
        }
        return reverse
                ? new FolderPreviewItemAnim(this, mFirstPageParams.get(0), 0, 2, -1, -1,
                FINAL_ITEM_ANIMATION_DURATION, onCompleteRunnable)
                : new FolderPreviewItemAnim(this, mFirstPageParams.get(0), -1, -1, 0, 2,
                        INITIAL_ITEM_ANIMATION_DURATION, onCompleteRunnable);
    }

    Drawable prepareCreateAnimation(final View destView) {
        Drawable animateDrawable = destView instanceof AppPairIcon
                ? ((AppPairIcon) destView).getIconDrawableArea().getDrawable()
                : ((BubbleTextView) destView).getIcon();
        computePreviewDrawingParams(animateDrawable.getIntrinsicWidth(),
                destView.getMeasuredWidth(),
                destView.getMeasuredHeight());
        mReferenceDrawable = animateDrawable;
        return animateDrawable;
    }

    public void recomputePreviewDrawingParams() {
        int drawableSize = mReferenceDrawable != null
                ? mReferenceDrawable.getIntrinsicWidth()
                : (mIcon.mActivity != null
                        ? mIcon.mActivity.getDeviceProfile().getWorkspaceProfile().getIconSizePx()
                        : 0);
        int totalWidth = mIcon.getMeasuredWidth();
        int totalHeight = mIcon.getMeasuredHeight();
        if (totalWidth <= 0 || totalHeight <= 0) {
            ViewGroup.LayoutParams lp = mIcon.getLayoutParams();
            if (lp != null && lp.width > 0 && lp.height > 0) {
                totalWidth = lp.width;
                totalHeight = lp.height;
            }
        }
        if (drawableSize > 0 && totalWidth > 0 && totalHeight > 0) {
            computePreviewDrawingParams(drawableSize, totalWidth, totalHeight);
        }
    }

    private void computePreviewDrawingParams(int drawableSize, int totalWidth, int totalHeight) {
        int folderStyle = mIcon.getFolderStyle();
        int spanX = mIcon.getCurrentSpanX();
        int spanY = mIcon.getCurrentSpanY();
        int labelHeight = mIcon.getFolderLabelHeight();

        boolean geometryChanged =
                mTotalWidth != totalWidth
                        || mTotalHeight != totalHeight
                        || mPrevSpanX != spanX
                        || mPrevSpanY != spanY
                        || mPrevTopPadding != mIcon.getPaddingTop()
                        || mPrevLabelHeight != labelHeight
                        || mPrevFolderStyle != folderStyle;

        if (mIntrinsicIconSize != drawableSize || geometryChanged) {
            boolean animateResize =
                    geometryChanged
                            && mIntrinsicIconSize > 0
                            && !mFirstPageParams.isEmpty()
                            && mIcon.usesWorkspacePreviewLayout();

            Rect previousBackgroundBounds = null;
            FolderPreviewLayout.Snapshot previousSnapshot = null;

            if (animateResize) {
                previousBackgroundBounds = new Rect();
                mIcon.mBackground.getBounds(previousBackgroundBounds);
                previousSnapshot = calculateWorkspacePreviewSnapshot();
            }

            mIntrinsicIconSize = drawableSize;
            mTotalWidth = totalWidth;
            mTotalHeight = totalHeight;
            mPrevSpanX = spanX;
            mPrevSpanY = spanY;
            mPrevTopPadding = mIcon.getPaddingTop();
            mPrevLabelHeight = labelHeight;
            mPrevFolderStyle = folderStyle;

            mIcon.mBackground.setup(
                    mIcon.getContext(),
                    mIcon.mActivity,
                    mIcon,
                    mTotalWidth,
                    mTotalHeight,
                    mIcon.getPaddingTop(),
                    spanX,
                    spanY);
            mIcon.mPreviewLayoutRule.init(
                    mIcon.mBackground.previewSize, mIntrinsicIconSize,
                    Utilities.isRtl(mIcon.getResources()),
                    mIcon.mActivity.getDeviceProfile().getFolderProfile().getNumColumns()
            );
            mIcon.mGridLayoutRule.init(
                    mIcon.mBackground.previewSize, mIntrinsicIconSize,
                    Utilities.isRtl(mIcon.getResources()),
                    mIcon.mActivity.getDeviceProfile().getFolderProfile().getNumColumns()
            );
            mIcon.mCircleLayoutRule.init(
                    mIcon.mBackground.previewSize, mIntrinsicIconSize,
                    Utilities.isRtl(mIcon.getResources()),
                    mIcon.mActivity.getDeviceProfile().getFolderProfile().getNumColumns()
            );
            if (animateResize) {
                FolderPreviewLayout.Snapshot newSnapshot =
                        calculateWorkspacePreviewSnapshot();
                animateWorkspacePreviewResize(previousSnapshot, newSnapshot);
                mIcon.mBackground.animateBoundsFrom(
                        previousBackgroundBounds,
                        DROP_IN_ANIMATION_DURATION);
            } else {
                updatePreviewItems(false);
            }
        }
    }

    private FolderPreviewLayout.Grid calculateWorkspacePreviewGrid(
            RectF backgroundBounds,
            int spanX,
            int spanY) {
        DeviceProfile deviceProfile = mIcon.mActivity.getDeviceProfile();
        float standardIconSize = deviceProfile.getWorkspaceProfile().getIconSizePx();
        float density = standardIconSize / 60.f;

        int count = mIcon.mInfo == null ? 1 : Math.max(1, mIcon.mInfo.getContents().size());
        if (spanX == 1 && spanY == 1) {
            int cols = Math.min(2, count);
            int rows = count <= 2 ? 1 : 2;
            float padding = Math.round(5f * density);
            float availW = Math.max(0f, backgroundBounds.width() - 2 * padding);
            float availH = Math.max(0f, backgroundBounds.height() - 2 * padding);
            float cellW = availW / cols;
            float cellH = availH / rows;
            float itemSize = Math.min(cellW * 0.85f, cellH * 0.85f);
            float columnGap = cellW - itemSize;
            float rowGap = cellH - itemSize;
            float totalW = cols * itemSize + (cols - 1) * columnGap;
            float totalH = rows * itemSize + (rows - 1) * rowGap;
            float startX = backgroundBounds.left + (backgroundBounds.width() - totalW) / 2f;
            float startY = backgroundBounds.top + (backgroundBounds.height() - totalH) / 2f;
            return new FolderPreviewLayout.Grid(cols, rows, startX, startY, itemSize, columnGap, rowGap);
        }

        int cols = (spanX == 1) ? 1 : (spanX == 2 ? 3 : Math.max(3, spanX));
        int rows = (spanY == 1) ? 1 : (spanY == 2 ? 3 : Math.max(3, spanY));
        // Pack a short row or column first. Larger folders expand to a balanced
        // grid, reserving the last tile for overflow once all cells are occupied.
        if (count < cols * rows) {
            if (spanY > spanX) {
                rows = Math.min(rows, count);
                cols = Math.min(cols, (count + rows - 1) / rows);
            } else {
                int preferred = spanX == spanY ? (int) Math.ceil(Math.sqrt(count)) : count;
                cols = Math.min(cols, Math.max(preferred, (count + rows - 1) / rows));
                rows = Math.min(rows, (count + cols - 1) / cols);
            }
        }

        float bgWidth = backgroundBounds.width();
        float bgHeight = backgroundBounds.height();

        float targetItemSize = (spanX == 2 && spanY == 1)
                ? standardIconSize * 0.62f
                : standardIconSize * 0.67f;

        float maxItemW = (bgWidth - Math.round(12f * density)) / cols;
        float maxItemH = (bgHeight - Math.round(12f * density)) / rows;
        float itemSize = Math.min(targetItemSize, Math.min(maxItemW, maxItemH));

        float totalItemW = cols * itemSize;
        float totalItemH = rows * itemSize;

        float columnGap = cols > 1 ? Math.max(0f, (bgWidth - Math.round(16f * density) - totalItemW) / (cols - 1)) : 0f;
        if (spanX == 2 && spanY == 1 && cols >= 2) {
            columnGap = (cols == 2)
                    ? Math.min(columnGap * 0.62f, Math.round(18f * density))
                    : columnGap * 0.62f;
        }
        float rowGap = rows > 1 ? Math.max(0f, (bgHeight - Math.round(16f * density) - totalItemH) / (rows - 1)) : 0f;

        columnGap = Math.min(columnGap, itemSize * 0.46f);
        rowGap = Math.min(rowGap, itemSize * 0.46f);
        float totalGridW = cols * itemSize + (cols - 1) * columnGap;
        float totalGridH = rows * itemSize + (rows - 1) * rowGap;

        float startX = backgroundBounds.left + (bgWidth - totalGridW) / 2f;
        float startY = backgroundBounds.top + (bgHeight - totalGridH) / 2f;

        return new FolderPreviewLayout.Grid(
                cols,
                rows,
                startX,
                startY,
                itemSize,
                columnGap,
                rowGap
        );
    }

    private FolderPreviewLayout.Grid calculateWorkspacePreviewGrid(
            int availableSpaceX,
            int availableSpaceY,
            int spanX,
            int spanY) {
        DeviceProfile deviceProfile = mIcon.mActivity.getDeviceProfile();
        Rect backgroundBounds = new Rect();
        PreviewBackground.calculateBackgroundBounds(
                deviceProfile,
                availableSpaceX,
                availableSpaceY,
                mIcon.getPaddingTop(),
                spanX,
                spanY,
                mIcon.getFolderLabelHeight(),
                mIcon.usesWorkspacePreviewLayout(),
                backgroundBounds);
        return calculateWorkspacePreviewGrid(new RectF(backgroundBounds), spanX, spanY);
    }

    FolderPreviewLayout.GridUsage calculateWorkspacePreviewGridUsage(
            int availableSpaceX,
            int availableSpaceY,
            int spanX,
            int spanY) {
        FolderPreviewLayout.Grid grid =
                calculateWorkspacePreviewGrid(availableSpaceX, availableSpaceY, spanX, spanY);

        return FolderPreviewLayout.calculateGridUsage(
            mIcon.mInfo.getContents().size(),
            grid);
    }

    boolean isPreviewTightlyWrapped(
            int availableSpaceX,
            int availableSpaceY,
            int spanX,
            int spanY) {
        if (availableSpaceX <= 0
            || availableSpaceY <= 0
            || spanX <= 0
            || spanY <= 0) return false;

        FolderPreviewLayout.Grid grid =
                calculateWorkspacePreviewGrid(availableSpaceX, availableSpaceY, spanX, spanY);

        return FolderPreviewLayout.isTightlyWrapped(
            mIcon.mInfo.getContents().size(),
            grid);
    }

    FolderPreviewLayout.Snapshot calculateWorkspacePreviewSnapshot() {
        return calculateWorkspacePreviewSnapshot(mIcon.mInfo.getContents());
    }

    FolderPreviewLayout.Snapshot calculateWorkspacePreviewSnapshotForPage(int page) {
        List<View> pageViews = mIcon.getFolder().getItemsOnPage(page);
        List<ItemInfo> pageItems = new ArrayList<>(pageViews.size());

        for (View view : pageViews) {
            pageItems.add((ItemInfo) view.getTag());
        }

        return calculateWorkspacePreviewSnapshot(pageItems);
    }

    private FolderPreviewLayout.Snapshot calculateWorkspacePreviewSnapshot(
            List<ItemInfo> items) {
        Rect backgroundBounds = new Rect();
        mIcon.mBackground.getTargetBounds(backgroundBounds);

        RectF snapshotBounds = new RectF(backgroundBounds);
        FolderPreviewLayout.Grid grid =
                calculateWorkspacePreviewGrid(snapshotBounds, mIcon.getCurrentSpanX(), mIcon.getCurrentSpanY());

        int folderColumnCount = mIcon.mActivity.getDeviceProfile()
                .getFolderProfile().getNumColumns();
        boolean isRtl = Utilities.isRtl(mIcon.getResources());

        return FolderPreviewLayout.calculateSnapshot(
                items,
                snapshotBounds,
                grid,
                mIntrinsicIconSize,
                isRtl,
                folderColumnCount);
    }

    @Nullable
    FolderPreviewLayout.ItemPlacement findDirectItemAt(float x, float y) {
        if (!mIcon.usesWorkspacePreviewLayout()
                || !mIcon.isMultiSpanFolder()
                || mIntrinsicIconSize <= 0) {
            return null;
        }

        for (FolderPreviewLayout.ItemPlacement placement
                : calculateWorkspacePreviewSnapshot().getItems()) {
            if (placement.getRole() == FolderPreviewLayout.ItemRole.DIRECT
                    && placement.getBounds().contains(x, y)) {
                return placement;
            }
        }

        return null;
    }

    @Nullable
    FolderPreviewLayout.ItemPlacement findWorkspacePreviewPlacement(
            FolderPreviewLayout.Snapshot snapshot, ItemInfo item) {
        for (FolderPreviewLayout.ItemPlacement placement : snapshot.getItems()) {
            if (placement.getItem() == item) {
                return placement;
            }
        }
        return null;
    }

    void setWorkspacePreviewItemHidden(ItemInfo item, boolean hidden) {
        for (PreviewItemDrawingParams params : mFirstPageParams) {
            if (params.item == item) {
                params.hidden = hidden;
                onParamsChanged();
                return;
            }
        }
    }

    PreviewItemDrawingParams computePreviewItemDrawingParams(int index, int curNumItems,
            PreviewItemDrawingParams params) {
        // We use an index of -1 to represent an icon on the workspace for the destroy and
        // create animations
        if (index == -1) {
            return getFinalIconParams(params);
        }
        int style = mIcon.getFolderStyle();
        switch (style) {
            case LauncherSettings.Favorites.FOLDER_STYLE_GRID:
                return mIcon.mGridLayoutRule.computePreviewItemDrawingParams(index, curNumItems, params);
            case LauncherSettings.Favorites.FOLDER_STYLE_CIRCLE:
                return mIcon.mCircleLayoutRule.computePreviewItemDrawingParams(index, curNumItems, params);
            default:
                return mIcon.mPreviewLayoutRule.computePreviewItemDrawingParams(index, curNumItems, params);
        }
    }

    private PreviewItemDrawingParams getFinalIconParams(PreviewItemDrawingParams params) {
        float iconSize = mIcon.mActivity.getDeviceProfile().getWorkspaceProfile().getIconSizePx();

        final float scale = iconSize / mReferenceDrawable.getIntrinsicWidth();
        final float trans = (mIcon.mBackground.previewSize - iconSize) / 2;

        if (params == null) {
            params = new PreviewItemDrawingParams(0, 0, 0);
        }
        params.update(trans, trans, scale);
        return params;
    }

    private final PreviewItemDrawingParams mSynthesizedDotParams = new PreviewItemDrawingParams(0, 0, 0);

    public void drawParams(Canvas canvas, ArrayList<PreviewItemDrawingParams> params,
            PointF offset, boolean shouldClipPath, Path clipPath) {
        int indicatorIndex = getIndicatorIndex();

        if (mIcon.getFolderStyle() == LauncherSettings.Favorites.FOLDER_STYLE_CIRCLE
                && indicatorIndex == 6 && params.size() == 6) {
            computePreviewItemDrawingParams(6, 7, mSynthesizedDotParams);
            drawIndicatorDots(canvas, mSynthesizedDotParams, offset);
        }

        // The first item should be drawn last (ie. on top of later items)
        for (int i = params.size() - 1; i >= 0; i--) {
            PreviewItemDrawingParams p = params.get(i);
            if (!p.hidden) {
                // Exiting param should always be clipped.
                boolean isExiting = p.index == EXIT_INDEX;
                if (indicatorIndex >= 0 && p.index == indicatorIndex) {
                    drawIndicatorDots(canvas, p, offset);
                } else {
                    drawPreviewItem(canvas, p, offset, isExiting | shouldClipPath, clipPath);
                }
            }
        }
    }

    private void drawIndicatorDots(Canvas canvas, PreviewItemDrawingParams params, PointF offset) {
        int style = mIcon.getFolderStyle();

        if (style == LauncherSettings.Favorites.FOLDER_STYLE_QUADRANT) {
            drawQuadrantMiniIcons(canvas, params, offset);
        } else {
            drawDotsIndicator(canvas, params, offset);
        }
    }

    private void drawQuadrantMiniIcons(Canvas canvas, PreviewItemDrawingParams params, PointF offset) {
        canvas.save();
        canvas.translate(offset.x + params.transX, offset.y + params.transY);
        canvas.scale(params.scale, params.scale);

        float iconSize = mIntrinsicIconSize;
        float miniIconSize = iconSize * 0.42f;
        float spacing = iconSize * 0.08f;
        float startX = (iconSize - 2 * miniIconSize - spacing) / 2f;
        float startY = startX;

        List<ItemInfo> items = mIcon.mInfo.getContents();
        int startIndex = 3;

        int drawn = 0;
        for (int itemIdx = startIndex; itemIdx < items.size() && drawn < 4; itemIdx++) {
            ItemInfo item = items.get(itemIdx);
            Drawable icon = null;
            if (item instanceof ItemInfoWithIcon) {
                icon = ((ItemInfoWithIcon) item).newIcon(mContext, FLAG_THEMED);
            }

            if (icon == null) {
                continue;
            }

            int row = drawn / 2;
            int col = drawn % 2;
            float x = startX + col * (miniIconSize + spacing);
            float y = startY + row * (miniIconSize + spacing);

            canvas.save();
            canvas.translate(x, y);
            icon.setBounds(0, 0, (int) miniIconSize, (int) miniIconSize);
            icon.draw(canvas);
            canvas.restore();
            drawn++;
        }

        canvas.restore();
    }

    private void drawDotsIndicator(Canvas canvas, PreviewItemDrawingParams params, PointF offset) {
        canvas.save();
        canvas.translate(offset.x + params.transX, offset.y + params.transY);
        canvas.scale(params.scale, params.scale);

        float iconSize = mIntrinsicIconSize;
        float dotRadius = iconSize * 0.05f;
        float spacing = iconSize * 0.12f;
        float centerX = iconSize / 2f;
        float centerY = iconSize / 2f;

        mIndicatorPaint.setColor(Themes.getColorAccent(mContext));

        canvas.drawCircle(centerX - spacing, centerY - spacing, dotRadius, mIndicatorPaint);
        canvas.drawCircle(centerX + spacing, centerY - spacing, dotRadius, mIndicatorPaint);
        canvas.drawCircle(centerX - spacing, centerY + spacing, dotRadius, mIndicatorPaint);
        canvas.drawCircle(centerX + spacing, centerY + spacing, dotRadius, mIndicatorPaint);

        canvas.restore();
    }

    private int getIndicatorIndex() {
        int style = mIcon.getFolderStyle();
        if (style == LauncherSettings.Favorites.FOLDER_STYLE_QUADRANT) {
            return ClippedFolderIconLayoutRule.MAX_NUM_ITEMS_IN_PREVIEW - 1;
        } else if (style == LauncherSettings.Favorites.FOLDER_STYLE_GRID) {
            return GridFolderLayoutRule.MAX_NUM_ITEMS_IN_PREVIEW - 1;
        } else if (style == LauncherSettings.Favorites.FOLDER_STYLE_CIRCLE) {
            return 6;
        }
        return -1;
    }

    @Nullable
    private PreviewItemDrawingParams findVisibleItemParamsAtPosition(float x, float y) {
        recomputePreviewDrawingParams();

        Rect bounds = new Rect();
        int indicatorIndex = getIndicatorIndex();
        int totalItems = mIcon.mInfo.getContents().size();

        for (int i = 0; i < mFirstPageParams.size(); i++) {
            PreviewItemDrawingParams params = mFirstPageParams.get(i);
            if (!shouldIncludeInPreviewLookup(params, indicatorIndex, totalItems,
                    false /* includeHidden */)
                    || !getBoundsForParams(params, bounds)) {
                continue;
            }

            if (bounds.contains(Math.round(x), Math.round(y))) {
                return params;
            }
        }
        return null;
    }

    @Nullable
    private PreviewItemDrawingParams findVisibleItemParams(Predicate<ItemInfo> matcher) {
        return findItemParams(matcher, false /* includeHidden */);
    }

    private boolean shouldIncludeInPreviewLookup(PreviewItemDrawingParams params,
            int indicatorIndex, int totalItems, boolean includeHidden) {
        if (params.item == null) {
            return false;
        }
        if (!includeHidden && params.hidden) {
            return false;
        }
        return !(indicatorIndex >= 0 && totalItems > indicatorIndex
                && params.index >= indicatorIndex);
    }

    @Nullable
    private PreviewItemDrawingParams findItemParams(Predicate<ItemInfo> matcher,
            boolean includeHidden) {
        recomputePreviewDrawingParams();

        int indicatorIndex = getIndicatorIndex();
        int totalItems = mIcon.mInfo.getContents().size();

        for (int i = 0; i < mFirstPageParams.size(); i++) {
            PreviewItemDrawingParams params = mFirstPageParams.get(i);
            if (!shouldIncludeInPreviewLookup(params, indicatorIndex, totalItems, includeHidden)) {
                continue;
            }
            if (matcher.test(params.item)) {
                return params;
            }
        }
        return null;
    }

    private boolean getBoundsForParams(PreviewItemDrawingParams params, Rect outBounds) {
        if (mIntrinsicIconSize <= 0) {
            outBounds.setEmpty();
            return false;
        }

        int left = Math.round(mIcon.mBackground.getPreviewLeft() + params.transX);
        int top = Math.round(mIcon.mBackground.getPreviewTop() + params.transY);
        int size = Math.round(mIntrinsicIconSize * params.scale);
        outBounds.set(left, top, left + size, top + size);
        return size > 0;
    }

    /**
     * Draws the preview items on {@param canvas}.
     */
    public void draw(Canvas canvas) {
        int saveCount = canvas.getSaveCount();
        // The items are drawn in coordinates relative to the preview offset
        PreviewBackground bg = mIcon.getFolderBackground();

        // Dynamically scale the nested preview icons in unison with the background scale (e.g., during accept-bounce states)
        if (bg.mScale != 1f) {
            float centerX = bg.getOffsetX() + bg.getScaledRadius();
            float centerY = bg.getOffsetY() + bg.getScaledRadius();
            canvas.scale(bg.mScale, bg.mScale, centerX, centerY);
        }

        Path clipPath = bg.getClipPath().getPath();
        boolean shouldClipResize = bg.isBoundsAnimating();
        float firstPageItemsTransX = 0;
        if (mShouldSlideInFirstPage) {
            PointF firstPageOffset = new PointF(bg.getPreviewLeft() + mCurrentPageItemsTransX,
                    bg.getPreviewTop());
            boolean shouldClip =
                    Math.abs(mCurrentPageItemsTransX) > mClipThreshold;

            drawParams(
                    canvas,
                    mCurrentPageParams,
                    firstPageOffset,
                    (shouldClip || shouldClipResize || mIcon.usesWorkspacePreviewLayout()) && !mIcon.isMultiSpanFolder(),
                    clipPath);

            firstPageItemsTransX = -mPageSlideDistance + mCurrentPageItemsTransX;
        }

        PointF firstPageOffset = new PointF(bg.getPreviewLeft() + firstPageItemsTransX,
                bg.getPreviewTop());
        boolean shouldClipFirstPage =
                (shouldClipResize
                        || Math.abs(firstPageItemsTransX) > mClipThreshold
                        || mIcon.usesWorkspacePreviewLayout())
                && !mIcon.isMultiSpanFolder();
        drawParams(
                canvas,
                mFirstPageParams,
                firstPageOffset,
                shouldClipFirstPage,
                clipPath);
        canvas.restoreToCount(saveCount);
    }

    public void onParamsChanged() {
        mIcon.invalidate();
    }

    /**
     * Draws each preview item.
     *
     * @param offset         The offset needed to draw the preview items.
     * @param shouldClipPath Iff true, clip path using {@param clipPath}.
     * @param clipPath       The clip path of the folder icon.
     */
    private void drawPreviewItem(Canvas canvas, PreviewItemDrawingParams params, PointF offset,
            boolean shouldClipPath, Path clipPath) {
        canvas.save();
        if (shouldClipPath) {
            canvas.clipPath(clipPath);
        }
        canvas.translate(offset.x + params.transX, offset.y + params.transY);
        canvas.scale(params.scale, params.scale);
        Drawable d = params.drawable;

        if (d != null) {
            Rect bounds = d.getBounds();
            canvas.save();
            canvas.translate(-bounds.left, -bounds.top);
            canvas.scale(mIntrinsicIconSize / bounds.width(), mIntrinsicIconSize / bounds.height());
            d.draw(canvas);
            canvas.restore();
        }
        canvas.restore();
    }

    public void hidePreviewItem(int index, boolean hidden) {
        int paramIndex = index;

        // If there are more params than visible in the preview, they are used for enter/exit
        // animation purposes and they were added to the front of the list.
        // To index the params properly, we need to skip these params.
        if (!mIcon.usesWorkspacePreviewLayout()) {
            paramIndex += Math.max(
                mFirstPageParams.size() - mIcon.getMaxPreviewItems(),
                0);
        }

        if (paramIndex < 0 || paramIndex >= mFirstPageParams.size()) {
            return;
        }

        mFirstPageParams.get(paramIndex).hidden = hidden;
    }

    private static void matchParamCount(
            ArrayList<PreviewItemDrawingParams> params, int itemCount) {
        while (itemCount < params.size()) {
            params.remove(params.size() - 1);
        }

        while (itemCount > params.size()) {
            params.add(new PreviewItemDrawingParams(0, 0, 0));
        }
    }

    private void applyPlacement(
            FolderPreviewLayout.ItemPlacement placement,
            PreviewItemDrawingParams params) {
        RectF bounds = placement.getBounds();

        float scale = bounds.width() / mIntrinsicIconSize;
        float transX = bounds.left - mIcon.mBackground.getTargetPreviewLeft();
        float transY = bounds.top - mIcon.mBackground.getTargetPreviewTop();

        params.update(transX, transY, scale);
    }

    private PreviewItemDrawingParams createPlacementParams(
            FolderPreviewLayout.ItemPlacement placement) {
        PreviewItemDrawingParams params = new PreviewItemDrawingParams(0, 0, 0);
        applyPlacement(placement, params);
        return params;
    }

    private PreviewItemDrawingParams createCollapsedParams(
            FolderPreviewLayout.Snapshot snapshot) {
        RectF collapseBounds = snapshot.getOverviewBounds();
        if (collapseBounds == null) {
            collapseBounds = snapshot.getBackgroundBounds();
        }

        RectF backgroundBounds = snapshot.getBackgroundBounds();
        float previewLeft =
                backgroundBounds.centerX()
                        - mIcon.mBackground.previewSize / 2f;
        float previewTop =
                backgroundBounds.centerY()
                        - mIcon.mBackground.previewSize / 2f;

        return new PreviewItemDrawingParams(
                collapseBounds.centerX() - previewLeft,
                collapseBounds.centerY() - previewTop,
                0f);
    }

    private void animateToPlacement(
            PreviewItemDrawingParams params,
            FolderPreviewLayout.ItemPlacement placement,
            Runnable onComplete) {
        PreviewItemDrawingParams target = createPlacementParams(placement);
        FolderPreviewItemAnim anim = new FolderPreviewItemAnim(
                this,
                params,
                target.scale,
                target.transX,
                target.transY,
                DROP_IN_ANIMATION_DURATION,
                onComplete);

        if (params.anim != null) {
            if (params.anim.hasEqualFinalState(anim)) return;
            params.anim.cancel();
        }
        params.anim = anim;
        anim.start();
    }

    @Nullable
    private static PreviewItemDrawingParams removeParamForItem(
            List<PreviewItemDrawingParams> params, ItemInfo item) {
        for (int i = 0; i < params.size(); i++) {
            if (params.get(i).item == item) {
                return params.remove(i);
            }
        }
        return null;
    }

    void animateWorkspacePreviewSnapshot(
            FolderPreviewLayout.Snapshot oldSnapshot,
            FolderPreviewLayout.Snapshot newSnapshot,
            @Nullable ItemInfo droppedItem) {
        ArrayList<PreviewItemDrawingParams> unmatchedParams = new ArrayList<>();

        for (FolderPreviewLayout.ItemPlacement placement : oldSnapshot.getItems()) {
            PreviewItemDrawingParams params = createPlacementParams(placement);
            setDrawable(params, placement.getItem());
            unmatchedParams.add(params);
        }

        animateWorkspacePreviewParams(
                unmatchedParams,
                newSnapshot,
                droppedItem,
                true,
                null);
    }

    private void animateWorkspacePreviewParams(
            ArrayList<PreviewItemDrawingParams> unmatchedParams,
            FolderPreviewLayout.Snapshot newSnapshot,
            @Nullable ItemInfo hiddenItem,
            boolean updateHiddenState,
            @Nullable FolderPreviewLayout.Snapshot resizeStartSnapshot) {
        ArrayList<PreviewItemDrawingParams> nextParams =
                new ArrayList<>();

        for (FolderPreviewLayout.ItemPlacement placement
                : newSnapshot.getItems()) {
            PreviewItemDrawingParams params =
                    removeParamForItem(
                            unmatchedParams, placement.getItem());

            if (params == null) {
                params = resizeStartSnapshot == null
                        ? createPlacementParams(placement)
                        : createCollapsedParams(resizeStartSnapshot);
                params.scale = 0f;
                setDrawable(params, placement.getItem());
            }

            if (updateHiddenState) {
                params.hidden = placement.getItem() == hiddenItem;
            }
            nextParams.add(params);
            animateToPlacement(params, placement, null);
        }

        for (PreviewItemDrawingParams params : unmatchedParams) {
            float exitTransX = params.transX;
            float exitTransY = params.transY;

            if (resizeStartSnapshot != null) {
                PreviewItemDrawingParams collapsed =
                        createCollapsedParams(newSnapshot);
                exitTransX = collapsed.transX;
                exitTransY = collapsed.transY;
            }

            FolderPreviewItemAnim anim = new FolderPreviewItemAnim(
                    this,
                    params,
                    0f,
                    exitTransX,
                    exitTransY,
                    DROP_IN_ANIMATION_DURATION,
                    () -> {
                        mFirstPageParams.remove(params);
                        onParamsChanged();
                    });

            params.anim = anim;
            nextParams.add(0, params);
            anim.start();
        }

        mFirstPageParams.clear();
        mFirstPageParams.addAll(nextParams);
        onParamsChanged();
    }

    private void animateWorkspacePreviewResize(
            FolderPreviewLayout.Snapshot oldSnapshot,
            FolderPreviewLayout.Snapshot newSnapshot) {
        animateWorkspacePreviewParams(
                new ArrayList<>(mFirstPageParams),
                newSnapshot,
                null,
                false,
                oldSnapshot);
    }

    private void applySnapshot(
            FolderPreviewLayout.Snapshot snapshot,
            ArrayList<PreviewItemDrawingParams> params) {
        List<FolderPreviewLayout.ItemPlacement> placements = snapshot.getItems();

        for (PreviewItemDrawingParams drawingParams : new ArrayList<>(params)) {
            if (drawingParams.anim != null) {
                drawingParams.anim.cancel();
            }
        }

        matchParamCount(params, placements.size());

        for (int i = 0; i < placements.size(); i++) {
            FolderPreviewLayout.ItemPlacement placement = placements.get(i);
            PreviewItemDrawingParams drawingParams = params.get(i);

            setDrawable(drawingParams, placement.getItem());
            applyPlacement(placement, drawingParams);
        }
        onParamsChanged();
    }

    void buildParamsForPage(int page, ArrayList<PreviewItemDrawingParams> params, boolean animate) {
        if (mIcon.usesWorkspacePreviewLayout() && mIntrinsicIconSize > 0) {
            FolderPreviewLayout.Snapshot snapshot = page == 0
                    ? calculateWorkspacePreviewSnapshot()
                    : calculateWorkspacePreviewSnapshotForPage(page);
            applySnapshot(snapshot, params);
            return;
        }

        List<ItemInfo> items = mIcon.getPreviewItemsOnPage(page);

        matchParamCount(params, items.size());

        int numItemsInFirstPagePreview = page == 0 ? items.size() : mIcon.getMaxPreviewItems();
        for (int i = 0; i < params.size(); i++) {
            PreviewItemDrawingParams p = params.get(i);
            p.index = i;
            setDrawable(p, items.get(i));

            if (!animate) {
                if (p.anim != null) {
                    p.anim.cancel();
                }
                computePreviewItemDrawingParams(i, numItemsInFirstPagePreview, p);
                if (mReferenceDrawable == null) {
                    mReferenceDrawable = p.drawable;
                }
            } else {
                FolderPreviewItemAnim anim = new FolderPreviewItemAnim(this, p, i,
                        mNumOfPrevItems, i, numItemsInFirstPagePreview, DROP_IN_ANIMATION_DURATION,
                        null);

                if (p.anim != null) {
                    if (p.anim.hasEqualFinalState(anim)) {
                        // do nothing, let the current animation finish
                        continue;
                    }
                    p.anim.cancel();
                }
                p.anim = anim;
                p.anim.start();
            }
        }

        // Ensure that the reference drawable is set, even if the folder has no items in the
        // preview
        if (mReferenceDrawable == null) {
            List<ItemInfo> allItems = mIcon.mInfo.getContents();
            if (!allItems.isEmpty()) {
                PreviewItemDrawingParams dummyParams = new PreviewItemDrawingParams(0, 0, 0);
                setDrawable(dummyParams, allItems.get(0));
                mReferenceDrawable = dummyParams.drawable;
            }
        }
    }

    void onFolderClose(int currentPage) {
        // If we are not closing on the first page, we animate the current page preview items
        // out, and animate the first page preview items in.
        mShouldSlideInFirstPage = currentPage != 0;
        if (mShouldSlideInFirstPage) {
            Rect backgroundBounds = new Rect();
            mIcon.mBackground.getBounds(backgroundBounds);

            float slideDirection =
                    Utilities.isRtl(mIcon.getResources()) ? -1f : 1f;
            mPageSlideDistance = backgroundBounds.width() * slideDirection;

            mCurrentPageItemsTransX = 0;
            buildParamsForPage(currentPage, mCurrentPageParams, false);
            onParamsChanged();

            ValueAnimator slideAnimator = ObjectAnimator
                    .ofFloat(this, CURRENT_PAGE_ITEMS_TRANS_X, 0f, mPageSlideDistance);
            slideAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    mCurrentPageParams.clear();
                }
            });
            slideAnimator.setStartDelay(SLIDE_IN_FIRST_PAGE_ANIMATION_DURATION_DELAY);
            slideAnimator.setDuration(SLIDE_IN_FIRST_PAGE_ANIMATION_DURATION);
            slideAnimator.start();
        }
    }

    void updatePreviewItems(boolean animate) {
        int numOfPrevItemsAux = mFirstPageParams.size();
        buildParamsForPage(0, mFirstPageParams, animate);
        mNumOfPrevItems = numOfPrevItemsAux;
    }

    void updatePreviewItems(Predicate<ItemInfo> itemCheck) {
        boolean modified = false;
        for (PreviewItemDrawingParams param : mFirstPageParams) {
            if (itemCheck.test(param.item)
                    || (param.item instanceof AppPairInfo api && api.anyMatch(itemCheck))) {
                setDrawable(param, param.item);
                modified = true;
            }
        }
        for (PreviewItemDrawingParams param : mCurrentPageParams) {
            if (itemCheck.test(param.item)
                    || (param.item instanceof AppPairInfo api && api.anyMatch(itemCheck))) {
                setDrawable(param, param.item);
                modified = true;
            }
        }
        if (modified) {
            mIcon.invalidate();
        }
    }

    boolean verifyDrawable(@NonNull Drawable who) {
        for (int i = 0; i < mFirstPageParams.size(); i++) {
            if (mFirstPageParams.get(i).drawable == who) {
                return true;
            }
        }
        return false;
    }

    float getIntrinsicIconSize() {
        return mIntrinsicIconSize;
    }

    /**
     * Handles the case where items in the preview are either:
     * - Moving into the preview
     * - Moving into a new position
     * - Moving out of the preview
     *
     * @param oldItems The list of items in the old preview.
     * @param newItems The list of items in the new preview.
     * @param dropped  The item that was dropped onto the FolderIcon.
     */
    public void onDrop(List<ItemInfo> oldItems, List<ItemInfo> newItems, ItemInfo dropped) {
        int numItems = newItems.size();
        final ArrayList<PreviewItemDrawingParams> params = mFirstPageParams;
        buildParamsForPage(0, params, false);

        if (mIcon.usesWorkspacePreviewLayout()) {
            onParamsChanged();
            return;
        }

        // New preview items for items that are moving in (except for the dropped item).
        List<ItemInfo> moveIn = new ArrayList<>();
        for (ItemInfo newItem : newItems) {
            if (!oldItems.contains(newItem) && !newItem.equals(dropped)) {
                moveIn.add(newItem);
            }
        }
        for (int i = 0; i < moveIn.size(); ++i) {
            int prevIndex = newItems.indexOf(moveIn.get(i));
            PreviewItemDrawingParams p = params.get(prevIndex);
            computePreviewItemDrawingParams(prevIndex, numItems, p);
            updateTransitionParam(p, moveIn.get(i), ENTER_INDEX, newItems.indexOf(moveIn.get(i)),
                    numItems);
        }

        // Items that are moving into new positions within the preview.
        for (int newIndex = 0; newIndex < newItems.size(); ++newIndex) {
            int oldIndex = oldItems.indexOf(newItems.get(newIndex));
            if (oldIndex >= 0 && newIndex != oldIndex) {
                PreviewItemDrawingParams p = params.get(newIndex);
                updateTransitionParam(p, newItems.get(newIndex), oldIndex, newIndex, numItems);
            }
        }

        // Old preview items that need to be moved out.
        List<ItemInfo> moveOut = new ArrayList<>(oldItems);
        moveOut.removeAll(newItems);
        for (int i = 0; i < moveOut.size(); ++i) {
            ItemInfo item = moveOut.get(i);
            int oldIndex = oldItems.indexOf(item);
            PreviewItemDrawingParams p = computePreviewItemDrawingParams(oldIndex, numItems, null);
            updateTransitionParam(p, item, oldIndex, EXIT_INDEX, numItems);
            params.add(0, p); // We want these items first so that they are on drawn last.
        }

        for (int i = 0; i < params.size(); ++i) {
            if (params.get(i).anim != null) {
                params.get(i).anim.start();
            }
        }
    }

    private void updateTransitionParam(final PreviewItemDrawingParams p, ItemInfo item,
            int prevIndex, int newIndex, int numItems) {
        setDrawable(p, item);

        FolderPreviewItemAnim anim = new FolderPreviewItemAnim(this, p, prevIndex, numItems,
                newIndex, numItems, DROP_IN_ANIMATION_DURATION, null);
        if (p.anim != null && !p.anim.hasEqualFinalState(anim)) {
            p.anim.cancel();
        }
        p.anim = anim;
    }

    @VisibleForTesting
    public void setDrawable(PreviewItemDrawingParams p, ItemInfo item) {
        setDrawableInternal(p, item, true /* loadHighResIcon */);
    }

    public @Nullable Drawable createDrawableForItem(ItemInfo item) {
        if (item instanceof WorkspaceItemInfo wii) {
            Drawable drawable;
            if (wii.shouldShowPendingIcon()) {
                drawable = newPendingIcon(wii, mContext, FLAG_THEMED);
            } else if (Flags.enableAppAutomationIndicator()
                    && (wii.runtimeStatusFlags & FLAG_AUTOMATED) != 0) {
                drawable = newAutomatedIcon(mContext, wii, FLAG_THEMED);
            } else {
                drawable = wii.newIcon(mContext, FLAG_THEMED);
            }
            if (drawable != null) {
                drawable.setBounds(0, 0, mIconSize, mIconSize);
            }
            return drawable;
        } else if (item instanceof AppPairInfo api) {
            AppPairIconDrawingParams appPairParams =
                    new AppPairIconDrawingParams(mContext, DISPLAY_FOLDER);
            Drawable drawable = AppPairIconGraphic.composeDrawable(api, appPairParams);
            if (drawable != null) {
                drawable.setBounds(0, 0, mIconSize, mIconSize);
            }
            return drawable;
        } else if (item instanceof ItemInfoWithIcon withIcon) {
            Drawable drawable = withIcon.newIcon(mContext,
                    ThemeManager.INSTANCE.get(mContext).isIconThemeEnabled() ? FLAG_THEMED : 0);
            if (drawable != null) {
                drawable.setBounds(0, 0, mIconSize, mIconSize);
            }
            return drawable;
        }
        return null;
    }

    private void setDrawableInternal(
            PreviewItemDrawingParams p, ItemInfo item, boolean loadHighResIcon) {
        if (item instanceof WorkspaceItemInfo wii) {
            if (wii.shouldShowPendingIcon()) {
                p.drawable = newPendingIcon(wii, mContext, FLAG_THEMED);
            } else if (Flags.enableAppAutomationIndicator()
                    && (wii.runtimeStatusFlags & FLAG_AUTOMATED) != 0) {
                p.drawable = newAutomatedIcon(mContext, wii, FLAG_THEMED);
            } else if (!maybeHandleAutomationExit(wii, p)) {
                p.drawable = wii.newIcon(mContext, FLAG_THEMED);
            }
            if (p.drawable != null) {
                p.drawable.setBounds(0, 0, mIconSize, mIconSize);
            }
        } else {
            p.drawable = createDrawableForItem(item);
        }

        p.item = item;
        if (p.drawable == null) {
            return;
        }
        // Set the callback to FolderIcon as it is responsible to drawing the icon. The
        // callback will be released when the folder is opened.
        p.drawable.setCallback(mIcon);

        // Verify high res
        if (item instanceof ItemInfoWithIcon info
                && info.getMatchingLookupFlag().isVisuallyLessThan(DESKTOP_ICON_FLAG)) {
            if (loadHighResIcon) {
                LauncherAppState.getInstance(mContext).getIconCache().updateIconInBackground(
                        mContext.getMainExecutor(),
                        newInfo -> {
                            boolean updated = false;
                            for (PreviewItemDrawingParams drawingParams : mFirstPageParams) {
                                if (drawingParams.item == newInfo
                                        || (drawingParams.item != null && newInfo != null
                                        && drawingParams.item.id == newInfo.id)) {
                                    setDrawableInternal(drawingParams, newInfo, false /* loadHighResIcon */);
                                    updated = true;
                                }
                            }
                            for (PreviewItemDrawingParams drawingParams : mCurrentPageParams) {
                                if (drawingParams.item == newInfo
                                        || (drawingParams.item != null && newInfo != null
                                        && drawingParams.item.id == newInfo.id)) {
                                    setDrawableInternal(drawingParams, newInfo, false /* loadHighResIcon */);
                                    updated = true;
                                }
                            }
                            if (updated || p.item == newInfo) {
                                if (!updated) {
                                    setDrawableInternal(p, newInfo, false /* loadHighResIcon */);
                                }
                                mIcon.invalidate();
                            }
                        }, info, DESKTOP_ICON_FLAG);
            } else {
                Log.d(TAG, "Skipping high res icon load with flags: " + info.getMatchingLookupFlag()
                        + " for " + info);
            }
        }
    }

    private boolean maybeHandleAutomationExit(WorkspaceItemInfo wii, PreviewItemDrawingParams p) {
        if ((wii.runtimeStatusFlags & FLAG_AUTOMATED) == 0
                && p.drawable instanceof FastBitmapDrawable fbd
                && fbd.getDelegate() instanceof AutomatedIconDelegate aid) {
            aid.startExitAnimation(() -> {
                p.drawable = wii.newIcon(mContext, FLAG_THEMED);
                if (p.drawable != null) {
                    p.drawable.setBounds(0, 0, mIconSize, mIconSize);
                    p.drawable.setCallback(mIcon);
                }
                mIcon.invalidate();
            });
            return true;
        }
        return false;
    }
}

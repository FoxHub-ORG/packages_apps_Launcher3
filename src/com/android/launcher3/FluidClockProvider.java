// SPDX-License-Identifier: Apache-2.0
package com.android.launcher3;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.util.TypedValue;
import android.widget.RemoteViews;

/** TextClock handles time, locale and timezone updates without periodic widget work. */
public final class FluidClockProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) onAppWidgetOptionsChanged(context, manager, id,
                manager.getAppWidgetOptions(id));
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id,
            Bundle options) {
        int width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180);
        int height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 82);
        float size = Math.max(24f, Math.min(width / 3.1f, height * .78f));
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.fluid_clock);
        views.setTextViewTextSize(R.id.fluid_clock_hour, TypedValue.COMPLEX_UNIT_DIP, size);
        views.setTextViewTextSize(R.id.fluid_clock_minute, TypedValue.COMPLEX_UNIT_DIP, size);
        manager.updateAppWidget(id, views);
    }
}

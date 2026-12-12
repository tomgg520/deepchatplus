package com.deepchat.app;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.widget.Toast;

/** 极小的 UI 工具类：dp 换算与运行时绘制圆角背景（省去大量 shape 资源）。 */
public final class Ui {

    public static final int BRAND = 0xFF4D6BFE;
    public static final int BRAND_DARK = 0xFF3B57E0;
    public static final int BG = 0xFFF4F5F7;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int TEXT = 0xFF1A1D23;
    public static final int TEXT_DIM = 0xFF8B919B;
    public static final int LINE = 0xFFE7E9EE;
    public static final int SOFT = 0xFFF1F3F7;
    public static final int SOFT_BLUE = 0xFFEEF1FF;
    public static final int RED = 0xFFD64545;
    public static final int GREEN = 0xFF2E9E5B;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        Resources r = c.getResources();
        return Math.round(v * r.getDisplayMetrics().density);
    }

    public static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(Context c, int color, float radiusDp,
                                               float strokeDp, int strokeColor) {
        GradientDrawable d = round(c, color, radiusDp);
        d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    public static GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    public static void toast(Context c, String msg) {
        if (c == null || msg == null) return;
        Toast.makeText(c.getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
    }
}

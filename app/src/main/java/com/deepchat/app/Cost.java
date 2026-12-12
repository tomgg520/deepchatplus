package com.deepchat.app;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 按官方价格估算单轮费用（人民币）。
 * 价格单位：元 / 百万 tokens。高峰时段为北京时间周一至周五 9:00-12:00、14:00-18:00
 * （不含法定节假日，这里不处理节假日，会略偏高）。
 */
public final class Cost {

    // 0 = 缓存命中输入，1 = 缓存未命中输入，2 = 输出
    private static final double[] FLASH_OFF = {0.02, 1.0, 4.0};
    private static final double[] FLASH_PEAK = {0.04, 2.0, 8.0};
    private static final double[] PRO_OFF = {0.15, 4.5, 13.5};
    private static final double[] PRO_PEAK = {0.30, 9.0, 27.0};

    private Cost() {
    }

    public static boolean isPro(String modelId) {
        return modelId != null && modelId.contains("pro");
    }

    public static boolean isPeak(long time) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"), Locale.CHINA);
        c.setTimeInMillis(time <= 0 ? System.currentTimeMillis() : time);
        int day = c.get(Calendar.DAY_OF_WEEK);
        if (day == Calendar.SATURDAY || day == Calendar.SUNDAY) return false;
        int h = c.get(Calendar.HOUR_OF_DAY);
        return (h >= 9 && h < 12) || (h >= 14 && h < 18);
    }

    public static double[] price(String modelId, long time) {
        if (isPro(modelId)) return isPeak(time) ? PRO_PEAK : PRO_OFF;
        return isPeak(time) ? FLASH_PEAK : FLASH_OFF;
    }

    public static double yuan(Variant v) {
        if (v == null) return 0;
        int hit = v.cacheHit;
        int miss = v.cacheMiss;
        if (hit + miss <= 0) {
            miss = v.promptTokens;
            hit = 0;
        }
        double[] p = price(v.modelId, v.time);
        return (hit * p[0] + miss * p[1] + v.completionTokens * p[2]) / 1_000_000d;
    }

    public static String money(double y) {
        if (y <= 0) return "¥0";
        if (y < 0.0001) return "<¥0.0001";
        if (y < 0.01) return String.format(Locale.CHINA, "¥%.4f", y);
        return String.format(Locale.CHINA, "¥%.3f", y);
    }

    public static String num(int n) {
        return String.format(Locale.CHINA, "%,d", n);
    }
}

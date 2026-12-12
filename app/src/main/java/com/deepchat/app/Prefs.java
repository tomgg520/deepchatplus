package com.deepchat.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.StandardCharsets;

/** 本地配置：API Key、模型、开关等。Key 做了轻量混淆，避免明文躺在 xml 里。 */
public final class Prefs {

    private static final String FILE = "deepchat.prefs";
    private static final byte[] SALT = "DeepChat/1".getBytes(StandardCharsets.UTF_8);

    public static final String DEFAULT_FLASH = "deepseek-flash";
    public static final String DEFAULT_PRO = "deepseek-v4-pro";
    public static final String DEFAULT_BASE = "https://api.deepseek.com";

    public static final String MODEL_FLASH = "flash";
    public static final String MODEL_PRO = "pro";

    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String key() {
        return decode(sp.getString("key", ""));
    }

    public void setKey(String value) {
        sp.edit().putString("key", encode(value == null ? "" : value.trim())).apply();
    }

    public boolean hasKey() {
        return key().length() > 8;
    }

    public String modelKey() {
        String v = sp.getString("model", MODEL_FLASH);
        return MODEL_PRO.equals(v) ? MODEL_PRO : MODEL_FLASH;
    }

    public void setModelKey(String v) {
        sp.edit().putString("model", MODEL_PRO.equals(v) ? MODEL_PRO : MODEL_FLASH).apply();
    }

    public String flashId() {
        String v = sp.getString("flashId", DEFAULT_FLASH);
        return v.trim().isEmpty() ? DEFAULT_FLASH : v.trim();
    }

    public void setFlashId(String v) {
        sp.edit().putString("flashId", v == null ? "" : v.trim()).apply();
    }

    public String proId() {
        String v = sp.getString("proId", DEFAULT_PRO);
        return v.trim().isEmpty() ? DEFAULT_PRO : v.trim();
    }

    public void setProId(String v) {
        sp.edit().putString("proId", v == null ? "" : v.trim()).apply();
    }

    /** 当前选择的模型 ID */
    public String modelId() {
        return MODEL_PRO.equals(modelKey()) ? proId() : flashId();
    }

    public boolean search() {
        return sp.getBoolean("search", false);
    }

    public void setSearch(boolean v) {
        sp.edit().putBoolean("search", v).apply();
    }

    public boolean thinking() {
        return sp.getBoolean("thinking", true);
    }

    public void setThinking(boolean v) {
        sp.edit().putBoolean("thinking", v).apply();
    }

    public String systemPrompt() {
        return sp.getString("sys", "");
    }

    public void setSystemPrompt(String v) {
        sp.edit().putString("sys", v == null ? "" : v).apply();
    }

    public String baseUrl() {
        String v = sp.getString("base", DEFAULT_BASE);
        if (v == null) v = DEFAULT_BASE;
        v = v.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v.isEmpty() ? DEFAULT_BASE : v;
    }

    public void setBaseUrl(String v) {
        sp.edit().putString("base", v == null ? "" : v.trim()).apply();
    }

    /** 设置页里点过「清空当前对话」的标记，主界面在 onResume 时处理 */
    public boolean pendingClear() {
        return sp.getBoolean("pendingClear", false);
    }

    public void setPendingClear(boolean v) {
        sp.edit().putBoolean("pendingClear", v).apply();
    }

    // ---- 极轻量的混淆：XOR + Base64（不是加密，只为不裸存明文） ----

    private static String encode(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        byte[] b = raw.getBytes(StandardCharsets.UTF_8);
        byte[] o = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            o[i] = (byte) (b[i] ^ SALT[i % SALT.length] ^ (i * 31));
        }
        return Base64.encodeToString(o, Base64.NO_WRAP);
    }

    private static String decode(String enc) {
        if (enc == null || enc.isEmpty()) return "";
        try {
            byte[] o = Base64.decode(enc, Base64.NO_WRAP);
            byte[] b = new byte[o.length];
            for (int i = 0; i < o.length; i++) {
                b[i] = (byte) (o[i] ^ SALT[i % SALT.length] ^ (i * 31));
            }
            return new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}

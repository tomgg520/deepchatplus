package com.deepchat.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * 对话持久化：filesDir/conversations.json。
 * 全部 try/catch 静默处理——存储坏了也不能让 App 崩溃。
 */
public final class ChatStore {

    private static final String FILE = "conversations.json";
    private static final String LEGACY_FILE = "chat.json";
    private static final int MAX_CONVERSATIONS = 60;

    private ChatStore() {
    }

    public static class State {
        public final ArrayList<Conversation> list = new ArrayList<Conversation>();
        public String curId;
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static State load(Context c) {
        State s = new State();
        String raw = readFile(file(c));
        if (!raw.isEmpty()) {
            try {
                JSONObject root = new JSONObject(raw);
                s.curId = root.optString("cur", "");
                JSONArray items = root.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject o = items.optJSONObject(i);
                        if (o == null) continue;
                        Conversation cv = parseConversation(o);
                        if (cv != null) s.list.add(cv);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (s.list.isEmpty()) importLegacy(c, s);
        return s;
    }

    public static void save(Context c, State s) {
        try {
            JSONObject root = new JSONObject();
            JSONArray items = new JSONArray();
            ArrayList<Conversation> sorted = new ArrayList<Conversation>(s.list);
            // 保留最近的若干个对话，老手机上控制文件体积
            while (sorted.size() > MAX_CONVERSATIONS) {
                int oldest = 0;
                for (int i = 1; i < sorted.size(); i++) {
                    if (sorted.get(i).updated < sorted.get(oldest).updated) oldest = i;
                }
                sorted.remove(oldest);
            }
            for (int i = 0; i < sorted.size(); i++) {
                items.put(writeConversation(sorted.get(i)));
            }
            root.put("cur", s.curId == null ? "" : s.curId);
            root.put("items", items);
            writeFile(file(c), root.toString());
        } catch (Throwable ignored) {
        }
    }

    public static void clearAll(Context c) {
        try {
            File f = file(c);
            if (f.exists()) f.delete();
            File old = new File(c.getFilesDir(), LEGACY_FILE);
            if (old.exists()) old.delete();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 写

    private static JSONObject writeConversation(Conversation cv) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", cv.id == null ? "" : cv.id);
        o.put("title", cv.title == null ? "" : cv.title);
        o.put("u", cv.updated);
        JSONArray turns = new JSONArray();
        for (int i = 0; i < cv.turns.size(); i++) {
            Turn t = cv.turns.get(i);
            JSONObject to = new JSONObject();
            to.put("cur", t.current);
            JSONArray vs = new JSONArray();
            for (int k = 0; k < t.variants.size(); k++) {
                Variant v = t.variants.get(k);
                JSONObject vo = new JSONObject();
                vo.put("q", v.ask == null ? "" : v.ask);
                vo.put("a", v.answer == null ? "" : v.answer);
                vo.put("r", v.reasoning == null ? "" : v.reasoning);
                vo.put("s", v.serverToolCalls == null ? "" : v.serverToolCalls);
                vo.put("x", v.sources == null ? "" : v.sources);
                vo.put("e", v.error == null ? "" : v.error);
                vo.put("m", v.modelId == null ? "" : v.modelId);
                vo.put("t", v.time);
                vo.put("p", v.promptTokens);
                vo.put("c", v.completionTokens);
                vo.put("tt", v.totalTokens);
                vo.put("ch", v.cacheHit);
                vo.put("cm", v.cacheMiss);
                vo.put("rt", v.reasonTokens);
                if (v.usageEstimated) vo.put("est", true);
                vs.put(vo);
            }
            to.put("v", vs);
            turns.put(to);
        }
        o.put("turns", turns);
        return o;
    }

    // ------------------------------------------------------------------ 读

    private static Conversation parseConversation(JSONObject o) {
        Conversation cv = new Conversation();
        cv.id = o.optString("id", "");
        if (cv.id.isEmpty()) cv.id = Conversation.newId();
        cv.title = o.optString("title", "");
        cv.updated = o.optLong("u", 0);
        JSONArray turns = o.optJSONArray("turns");
        if (turns != null) {
            for (int i = 0; i < turns.length(); i++) {
                JSONObject to = turns.optJSONObject(i);
                if (to == null) continue;
                Turn t = new Turn();
                JSONArray vs = to.optJSONArray("v");
                if (vs != null) {
                    for (int k = 0; k < vs.length(); k++) {
                        JSONObject vo = vs.optJSONObject(k);
                        if (vo == null) continue;
                        Variant v = new Variant();
                        v.ask = vo.optString("q", "");
                        v.answer = vo.optString("a", "");
                        v.reasoning = vo.optString("r", "");
                        v.serverToolCalls = vo.optString("s", "");
                        v.sources = vo.optString("x", "");
                        v.error = vo.optString("e", "");
                        v.modelId = vo.optString("m", "");
                        v.time = vo.optLong("t", 0);
                        v.promptTokens = vo.optInt("p", 0);
                        v.completionTokens = vo.optInt("c", 0);
                        v.totalTokens = vo.optInt("tt", 0);
                        v.cacheHit = vo.optInt("ch", 0);
                        v.cacheMiss = vo.optInt("cm", 0);
                        v.reasonTokens = vo.optInt("rt", 0);
                        v.usageEstimated = vo.optBoolean("est", false);
                        t.variants.add(v);
                    }
                }
                if (t.variants.isEmpty()) continue;
                t.select(to.optInt("cur", 0));
                cv.turns.add(t);
            }
        }
        if (cv.title.isEmpty()) cv.refreshTitle();
        return cv;
    }

    /** 旧版本只存了一个线性对话，导入成一个会话 */
    private static void importLegacy(Context c, State s) {
        String raw = readFile(new File(c.getFilesDir(), LEGACY_FILE));
        if (raw.isEmpty()) return;
        try {
            JSONArray arr = null;
            String trimmed = raw.trim();
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else {
                JSONObject o = new JSONObject(trimmed);
                arr = o.optJSONArray("msgs");
            }
            if (arr == null || arr.length() == 0) return;

            Conversation cv = new Conversation();
            cv.id = Conversation.newId();
            Turn open = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int type = o.optInt("t", -1);
                String content = o.optString("c", "");
                if (type == 0) {
                    open = new Turn();
                    Variant v = new Variant();
                    v.ask = content;
                    v.time = System.currentTimeMillis();
                    open.add(v);
                    cv.turns.add(open);
                } else if (type == 1 && open != null) {
                    Variant v = open.v();
                    v.answer = content;
                    v.reasoning = o.optString("r", "");
                    v.serverToolCalls = o.optString("s", "");
                    v.sources = o.optString("src", "");
                }
            }
            if (cv.turns.isEmpty()) return;
            cv.updated = System.currentTimeMillis();
            cv.refreshTitle();
            s.list.add(cv);
            s.curId = cv.id;
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ IO

    private static String readFile(File f) {
        if (f == null || !f.exists()) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void writeFile(File f, String text) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable ignored) {
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}

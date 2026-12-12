package com.deepchat.app;

import java.util.ArrayList;

/** 一个独立的对话（侧边栏里的一项）。 */
public final class Conversation {

    public String id = "";
    public String title = "";
    public long updated;
    public final ArrayList<Turn> turns = new ArrayList<Turn>();

    public static String newId() {
        return Long.toString(System.currentTimeMillis(), 36)
                + Integer.toHexString((int) (Math.random() * 0xFFFFFF));
    }

    /** 用第一句提问做标题 */
    public void refreshTitle() {
        for (int i = 0; i < turns.size(); i++) {
            String ask = turns.get(i).v().ask;
            if (ask == null) continue;
            ask = ask.trim().replace('\n', ' ');
            if (ask.isEmpty()) continue;
            if (ask.length() > 40) ask = ask.substring(0, 40) + "…";
            title = ask;
            return;
        }
        if (title == null || title.isEmpty()) title = "新对话";
    }

    public String displayTitle() {
        if (title == null || title.trim().isEmpty()) return "新对话";
        return title;
    }
}

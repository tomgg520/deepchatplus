package com.deepchat.app;

import java.util.ArrayList;

/** 一轮对话：一个提问的多版本 + 当前选中的版本。 */
public final class Turn {

    public final ArrayList<Variant> variants = new ArrayList<Variant>();
    public int current;

    public Variant v() {
        if (variants.isEmpty()) variants.add(new Variant());
        if (current < 0 || current >= variants.size()) current = variants.size() - 1;
        return variants.get(current);
    }

    public void select(int index) {
        if (index >= 0 && index < variants.size()) current = index;
    }

    public void add(Variant v) {
        variants.add(v);
        current = variants.size() - 1;
    }

    /** 找出文本完全相同的已有版本，没有则返回 -1 */
    public int indexOfAsk(String ask) {
        String t = ask == null ? "" : ask.trim();
        for (int i = 0; i < variants.size(); i++) {
            String a = variants.get(i).ask;
            if (a != null && a.trim().equals(t)) return i;
        }
        return -1;
    }
}

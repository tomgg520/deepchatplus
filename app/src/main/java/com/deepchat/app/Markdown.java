package com.deepchat.app;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;

/**
 * 轻量 Markdown → Spannable。只做聊天里常见的语法：
 * 标题、粗体、斜体、行内代码、代码块、列表、引用、表格、链接、删除线。
 * 不引第三方库，纯手写，单次线性扫描，渲染结果可缓存。
 */
public final class Markdown {

    private static final int CODE_BG = 0xFFF1F3F7;
    private static final int CODE_FG = 0xFF39404D;
    private static final int LINK_FG = 0xFF4D6BFE;
    private static final int QUOTE_FG = 0xFF8B919B;
    private static final int RULE_FG = 0xFFD7DAE0;
    private static final int FLAGS = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;

    /** 超过这个长度就不再解析 Markdown，直接当纯文本，避免老手机卡顿 */
    private static final int MAX_PARSE = 24_000;

    private Markdown() {
    }

    public static CharSequence render(String src) {
        if (src == null || src.isEmpty()) return "";
        if (src.length() > MAX_PARSE) {
            return src.substring(0, MAX_PARSE) + "\n\n…（内容过长，余下部分请复制查看）";
        }
        if (!mayHaveMarkup(src)) return src;

        SpannableStringBuilder sb = new SpannableStringBuilder();
        String[] lines = src.split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String t = line.trim();

            // 代码块
            if (t.startsWith("```")) {
                int j = i + 1;
                while (j < lines.length && !lines[j].trim().startsWith("```")) j++;
                int from = sb.length();
                for (int k = i + 1; k < j; k++) {
                    sb.append(lines[k]);
                    sb.append('\n');
                }
                if (sb.length() > from) {
                    sb.setSpan(new TypefaceSpan("monospace"), from, sb.length(), FLAGS);
                    sb.setSpan(new BackgroundColorSpan(CODE_BG), from, sb.length(), FLAGS);
                    sb.setSpan(new RelativeSizeSpan(0.92f), from, sb.length(), FLAGS);
                }
                sb.append('\n');
                i = (j < lines.length) ? j + 1 : j;
                continue;
            }

            // 缩进代码（4 空格）
            if (line.startsWith("    ") && !t.isEmpty()) {
                int from = sb.length();
                sb.append(line.substring(4));
                sb.setSpan(new TypefaceSpan("monospace"), from, sb.length(), FLAGS);
                sb.append('\n');
                i++;
                continue;
            }

            if (t.isEmpty()) {
                sb.append('\n');
                i++;
                continue;
            }

            // 分割线
            if (isRule(t)) {
                int from = sb.length();
                sb.append("──────────");
                sb.setSpan(new ForegroundColorSpan(RULE_FG), from, sb.length(), FLAGS);
                sb.append('\n');
                i++;
                continue;
            }

            // 表格
            if (t.startsWith("|")) {
                if (isTableSeparator(t)) {
                    i++;
                    continue;
                }
                String row = t;
                if (row.startsWith("|")) row = row.substring(1);
                if (row.endsWith("|")) row = row.substring(0, row.length() - 1);
                String[] cells = row.split("\\|");
                StringBuilder joined = new StringBuilder();
                for (int c = 0; c < cells.length; c++) {
                    if (c > 0) joined.append("   ");
                    joined.append(cells[c].trim());
                }
                inline(sb, joined.toString(), false, false);
                sb.append('\n');
                i++;
                continue;
            }

            // 引用
            if (t.startsWith(">")) {
                int from = sb.length();
                inline(sb, t.substring(1).trim(), false, false);
                sb.setSpan(new ForegroundColorSpan(QUOTE_FG), from, sb.length(), FLAGS);
                sb.append('\n');
                i++;
                continue;
            }

            // 标题
            int h = headingLevel(t);
            if (h > 0) {
                int from = sb.length();
                inline(sb, t.substring(h).trim(), true, false);
                sb.setSpan(new RelativeSizeSpan(h == 1 ? 1.22f : h == 2 ? 1.13f : 1.06f),
                        from, sb.length(), FLAGS);
                sb.append('\n');
                i++;
                continue;
            }

            // 列表
            if (t.length() > 2 && (t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ "))) {
                sb.append("•  ");
                inline(sb, t.substring(2).trim(), false, false);
                sb.append('\n');
                i++;
                continue;
            }

            inline(sb, line, false, false);
            sb.append('\n');
            i++;
        }
        // 去掉结尾多余空行
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == '\n') end--;
        return end == sb.length() ? sb : sb.subSequence(0, end);
    }

    // ---------------- 内部 ----------------

    private static boolean mayHaveMarkup(String s) {
        return s.indexOf('*') >= 0 || s.indexOf('`') >= 0 || s.indexOf('_') >= 0
                || s.indexOf('#') >= 0 || s.indexOf('|') >= 0 || s.indexOf('[') >= 0
                || s.indexOf('~') >= 0 || s.indexOf('>') >= 0
                || s.indexOf("\n- ") >= 0 || s.indexOf("\n* ") >= 0 || s.startsWith("- ");
    }

    private static boolean isRule(String t) {
        if (t.length() < 3) return false;
        char c0 = t.charAt(0);
        if (c0 != '-' && c0 != '*' && c0 != '_') return false;
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != c0) return false;
        }
        return true;
    }

    private static boolean isTableSeparator(String t) {
        if (t.length() < 3) return false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c != '|' && c != '-' && c != ':' && c != ' ') return false;
        }
        return true;
    }

    private static int headingLevel(String t) {
        int n = 0;
        while (n < t.length() && n < 6 && t.charAt(n) == '#') n++;
        if (n == 0) return 0;
        if (n >= t.length() || t.charAt(n) != ' ') return 0;
        return n;
    }

    /** 逐字符扫描行内语法，按「样式变化点」切段，避免为每个字符建 span。 */
    private static void inline(SpannableStringBuilder sb, String s, boolean bold0, boolean italic0) {
        boolean bold = bold0, italic = italic0, strike = false;
        int segStart = sb.length();
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);

            if (c == '\\' && i + 1 < n) {
                flush(sb, segStart, bold, italic, strike);
                sb.append(s.charAt(i + 1));
                segStart = sb.length();
                i += 2;
                continue;
            }

            if (c == '*') {
                boolean dbl = i + 1 < n && s.charAt(i + 1) == '*';
                flush(sb, segStart, bold, italic, strike);
                if (dbl) {
                    bold = !bold;
                    i += 2;
                } else {
                    italic = !italic;
                    i++;
                }
                segStart = sb.length();
                continue;
            }

            if (c == '_') {
                boolean openOk = i == 0 || !isWord(s.charAt(i - 1));
                boolean closeOk = i + 1 >= n || !isWord(s.charAt(i + 1));
                if (openOk && closeOk && i + 1 < n) {
                    flush(sb, segStart, bold, italic, strike);
                    italic = !italic;
                    i++;
                    segStart = sb.length();
                    continue;
                }
            }

            if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
                flush(sb, segStart, bold, italic, strike);
                strike = !strike;
                i += 2;
                segStart = sb.length();
                continue;
            }

            if (c == '`') {
                int e = s.indexOf('`', i + 1);
                if (e > i) {
                    flush(sb, segStart, bold, italic, strike);
                    int from = sb.length();
                    sb.append(s, i + 1, e);
                    if (sb.length() > from) {
                        sb.setSpan(new TypefaceSpan("monospace"), from, sb.length(), FLAGS);
                        sb.setSpan(new BackgroundColorSpan(CODE_BG), from, sb.length(), FLAGS);
                        sb.setSpan(new ForegroundColorSpan(CODE_FG), from, sb.length(), FLAGS);
                    }
                    i = e + 1;
                    segStart = sb.length();
                    continue;
                }
            }

            if (c == '[') {
                int close = s.indexOf(']', i);
                if (close > i && close + 1 < n && s.charAt(close + 1) == '(') {
                    int end = s.indexOf(')', close + 1);
                    if (end > close + 1) {
                        flush(sb, segStart, bold, italic, strike);
                        String label = s.substring(i + 1, close);
                        String url = s.substring(close + 2, end);
                        if (label.isEmpty()) label = url;
                        int from = sb.length();
                        sb.append(label);
                        sb.setSpan(new ForegroundColorSpan(LINK_FG), from, sb.length(), FLAGS);
                        sb.setSpan(new UnderlineSpan(), from, sb.length(), FLAGS);
                        i = end + 1;
                        segStart = sb.length();
                        continue;
                    }
                }
            }

            sb.append(c);
            i++;
        }
        flush(sb, segStart, bold, italic, strike);
    }

    private static void flush(SpannableStringBuilder sb, int from, boolean bold, boolean italic, boolean strike) {
        int to = sb.length();
        if (to <= from) return;
        if (bold && italic) {
            sb.setSpan(new StyleSpan(Typeface.BOLD_ITALIC), from, to, FLAGS);
        } else if (bold) {
            sb.setSpan(new StyleSpan(Typeface.BOLD), from, to, FLAGS);
        } else if (italic) {
            sb.setSpan(new StyleSpan(Typeface.ITALIC), from, to, FLAGS);
        }
        if (strike) {
            sb.setSpan(new StrikethroughSpan(), from, to, FLAGS);
        }
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c);
    }
}

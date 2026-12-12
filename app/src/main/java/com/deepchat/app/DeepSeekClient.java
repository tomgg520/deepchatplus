package com.deepchat.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * DeepSeek Chat Completions 的流式客户端。
 * 只依赖 HttpURLConnection + org.json，没有任何第三方库。
 * 所有回调都在后台线程触发，调用方自己切回主线程。
 */
public final class DeepSeekClient {

    /** 一次请求的用量 */
    public static class Usage {
        public int prompt;
        public int completion;
        public int total;
        public int cacheHit;
        public int cacheMiss;
        public int reasoning;
        /** true 表示接口没给 usage，是用字数粗略估算的 */
        public boolean estimated;
    }

    public interface Listener {
        /** 深度思考增量 */
        void onReasoning(String delta);

        /** 回答正文增量 */
        void onContent(String delta);

        /** 过程中的状态提示，例如「正在联网搜索…」 */
        void onStatus(String status);

        /** 正常结束；notes 为已排版好的来源，usage 可能为 null */
        void onDone(String finishReason, String serverToolCalls, String notes, Usage usage);

        /** 失败，message 已转成中文可读文案 */
        void onError(String message);
    }

    private static final int CONNECT_TIMEOUT = 20_000;
    private static final int READ_TIMEOUT = 180_000;
    private static final int MAX_TOKENS = 16_384;
    private static final int MAX_HISTORY_TURNS = 40;
    private static final int MAX_HISTORY_CHARS = 120_000;
    private static final int MAX_SOURCES = 8;
    /** 估算用：中文约 0.6 token/字，英文约 0.3，混合取 0.55 */
    private static final double TOKEN_PER_CHAR = 0.55d;

    private final String baseUrl;
    private final String key;
    private final String model;
    private final String systemPrompt;
    private final boolean search;
    private final boolean thinking;
    private final List<Turn> history;

    private volatile boolean cancelled;
    private volatile HttpURLConnection conn;

    /**
     * @param history 本次提问之前的对话（不含正在进行的一轮），只会取已完成的回答
     */
    public DeepSeekClient(String baseUrl, String key, String model, String systemPrompt,
                          boolean search, boolean thinking, List<Turn> history) {
        this.baseUrl = baseUrl;
        this.key = key;
        this.model = model;
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        this.search = search;
        this.thinking = thinking;
        this.history = history;
    }

    public void start(final Listener listener) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                execute(listener);
            }
        }, "deepseek-stream");
        t.setDaemon(true);
        t.start();
    }

    public void cancel() {
        cancelled = true;
        HttpURLConnection c = conn;
        if (c != null) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean isCancelled() {
        return cancelled;
    }

    // ------------------------------------------------------------------ 请求

    private JSONObject buildBody() throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("stream", true);
        body.put("max_tokens", MAX_TOKENS);

        JSONObject th = new JSONObject();
        th.put("type", thinking ? "enabled" : "disabled");
        body.put("thinking", th);

        JSONObject so = new JSONObject();
        so.put("include_usage", true);
        body.put("stream_options", so);

        JSONArray messages = new JSONArray();
        if (!systemPrompt.trim().isEmpty()) {
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", systemPrompt.trim());
            messages.put(sys);
        }

        int from = pickStart();
        for (int i = from; i < history.size(); i++) {
            Turn t = history.get(i);
            Variant v = t.v();
            if (v.ask == null || v.ask.trim().isEmpty()) continue;

            JSONObject u = new JSONObject();
            u.put("role", "user");
            u.put("content", v.ask);
            messages.put(u);

            if (v.answer == null || v.answer.isEmpty()) continue;

            JSONObject a = new JSONObject();
            a.put("role", "assistant");
            a.put("content", v.answer);
            // 联网模式下这两项必须原样回传，否则服务端会拒绝多轮请求
            if (search || (v.reasoning != null && !v.reasoning.isEmpty())) {
                a.put("reasoning_content", v.reasoning == null ? "" : v.reasoning);
            }
            if (search && v.serverToolCalls != null && !v.serverToolCalls.isEmpty()) {
                try {
                    a.put("server_tool_calls", new JSONArray(v.serverToolCalls));
                } catch (JSONException ignored) {
                }
            }
            messages.put(a);
        }
        body.put("messages", messages);

        if (search) {
            JSONArray tools = new JSONArray();
            JSONObject t1 = new JSONObject();
            t1.put("type", "deepseek_web_search");
            tools.put(t1);
            JSONObject t2 = new JSONObject();
            t2.put("type", "deepseek_read_url");
            tools.put(t2);
            body.put("tools", tools);
        }
        return body;
    }

    /** 按轮数和总字符数从尾部截取历史，老手机上避免请求体过大 */
    private int pickStart() {
        int start = Math.max(0, history.size() - MAX_HISTORY_TURNS);
        int chars = 0;
        for (int i = history.size() - 1; i >= start; i--) {
            Variant v = history.get(i).v();
            chars += len(v.ask) + len(v.answer) + len(v.reasoning);
            if (chars > MAX_HISTORY_CHARS) {
                start = i;
                break;
            }
        }
        if (start >= history.size()) start = Math.max(0, history.size() - 1);
        return start;
    }

    private static int len(String s) {
        return s == null ? 0 : s.length();
    }

    // ------------------------------------------------------------------ 执行

    private void execute(Listener l) {
        HttpURLConnection c = null;
        try {
            JSONObject body = buildBody();
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(baseUrl + "/chat/completions");
            c = (HttpURLConnection) url.openConnection();
            conn = c;
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setConnectTimeout(CONNECT_TIMEOUT);
            c.setReadTimeout(READ_TIMEOUT);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setFixedLengthStreamingMode(payload.length);

            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = c.getResponseCode();
            if (cancelled) return;

            if (code != HttpURLConnection.HTTP_OK) {
                String raw = readAll(c.getErrorStream());
                l.onError(friendly(code, extractMessage(raw)));
                return;
            }

            readStream(c.getInputStream(), l);
        } catch (SocketTimeoutException e) {
            if (!cancelled) l.onError("响应超时。网络慢时可以先关闭「深度思考」再试。");
        } catch (UnknownHostException e) {
            if (!cancelled) l.onError("无法连接 api.deepseek.com，请检查手机网络或代理设置。");
        } catch (IOException e) {
            if (!cancelled) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.contains("Canceled") || msg.contains("closed")) return;
                l.onError("网络错误：" + msg + "\n请检查网络后重试。");
            }
        } catch (Throwable t) {
            if (!cancelled) l.onError("出错了：" + t);
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
            conn = null;
        }
    }

    private void readStream(InputStream is, Listener l) throws IOException {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8), 8192);
        String finish = "";
        String stc = "";
        JSONArray notes = new JSONArray();
        Set<String> seen = new HashSet<String>();
        Usage usage = null;
        int outChars = 0;

        String line;
        while ((line = br.readLine()) != null) {
            if (cancelled) return;
            if (line.isEmpty() || line.charAt(0) == ':') continue;   // keep-alive 注释
            if (line.length() < 6 || !line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            if ("[DONE]".equals(data)) break;

            JSONObject o;
            try {
                o = new JSONObject(data);
            } catch (JSONException bad) {
                continue;
            }

            if (o.has("error")) {
                JSONObject e = o.optJSONObject("error");
                String msg = e == null ? o.optString("error", "") : e.optString("message", "");
                l.onError("生成中断：" + (msg.isEmpty() ? "服务端返回了错误" : msg));
                return;
            }

            JSONObject uo = o.optJSONObject("usage");
            if (uo != null) usage = parseUsage(uo);

            JSONArray choices = o.optJSONArray("choices");
            if (choices == null || choices.length() == 0) continue;
            JSONObject ch = choices.optJSONObject(0);
            if (ch == null) continue;

            JSONObject ev = ch.optJSONObject("server_tool_event");
            if (ev != null) {
                String st = statusOf(ev);
                if (st != null) l.onStatus(st);
            }

            JSONObject d = ch.optJSONObject("delta");
            if (d != null) {
                String rc = optText(d, "reasoning_content");
                if (!rc.isEmpty()) {
                    outChars += rc.length();
                    l.onReasoning(rc);
                }
                String ct = optText(d, "content");
                if (!ct.isEmpty()) {
                    outChars += ct.length();
                    l.onContent(ct);
                }

                JSONArray st = d.optJSONArray("server_tool_calls");
                if (st != null && st.length() > 0) stc = st.toString();

                JSONArray an = d.optJSONArray("annotations");
                if (an != null) {
                    for (int k = 0; k < an.length(); k++) {
                        JSONObject n = an.optJSONObject(k);
                        String u = n == null ? "" : n.optString("url", "");
                        if (n == null || u.isEmpty() || !seen.add(u)) continue;
                        notes.put(n);
                    }
                }
            }

            String fr = ch.optString("finish_reason", "");
            if (!fr.isEmpty() && !"null".equals(fr)) {
                finish = fr;
                // usage 通常就挂在这个 chunk 上，取到就可以结束
                if (usage != null) break;
            }
        }

        if (cancelled) return;
        if (usage == null) usage = estimate(historyChars(), outChars);
        l.onDone(finish, stc, buildNotes(notes), usage);
    }

    private int historyChars() {
        int chars = 0;
        for (int i = 0; i < history.size(); i++) {
            Variant v = history.get(i).v();
            chars += len(v.ask) + len(v.answer) + len(v.reasoning);
        }
        return chars;
    }

    private static Usage estimate(int promptChars, int outChars) {
        Usage u = new Usage();
        u.estimated = true;
        u.prompt = (int) Math.round(promptChars * TOKEN_PER_CHAR);
        u.completion = (int) Math.round(outChars * TOKEN_PER_CHAR);
        u.cacheHit = 0;
        u.cacheMiss = u.prompt;
        u.total = u.prompt + u.completion;
        return u;
    }

    private static Usage parseUsage(JSONObject uo) {
        Usage u = new Usage();
        u.prompt = uo.optInt("prompt_tokens", 0);
        u.completion = uo.optInt("completion_tokens", 0);
        u.total = uo.optInt("total_tokens", u.prompt + u.completion);
        u.cacheHit = uo.optInt("prompt_cache_hit_tokens", 0);
        u.cacheMiss = uo.optInt("prompt_cache_miss_tokens", 0);
        JSONObject cd = uo.optJSONObject("completion_tokens_details");
        if (cd != null) u.reasoning = cd.optInt("reasoning_tokens", 0);
        if (u.cacheHit + u.cacheMiss == 0) u.cacheMiss = u.prompt;
        return u;
    }

    private static String optText(JSONObject o, String name) {
        if (!o.has(name) || o.isNull(name)) return "";
        String v = o.optString(name, "");
        return "null".equals(v) ? "" : v;
    }

    private static String statusOf(JSONObject ev) {
        String type = ev.optString("type", "");
        if ("step_reasoning_done".equals(type)) return "思考完成，正在整理答案…";

        String action = "";
        JSONObject call = ev.optJSONObject("call");
        if (call != null) {
            JSONObject a = call.optJSONObject("action");
            if (a != null) action = a.optString("type", "");
        }

        if ("call_started".equals(type)) {
            if ("search".equals(action)) return "正在联网搜索…";
            if ("open_page".equals(action)) return "正在打开网页…";
            if ("read_link".equals(action)) return "正在读取链接…";
            if ("find_in_page".equals(action)) return "正在页内查找…";
            return "正在调用联网工具…";
        }
        if ("call_completed".equals(type)) {
            String st = ev.optString("status", "");
            if (st.isEmpty() || "ok".equals(st) || "success".equals(st)) return "已获取网页内容…";
            return "联网操作未成功，继续回答…";
        }
        return null;
    }

    private static String buildNotes(JSONArray notes) {
        if (notes == null || notes.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("参考来源");
        int n = 0;
        for (int i = 0; i < notes.length() && n < MAX_SOURCES; i++) {
            JSONObject o = notes.optJSONObject(i);
            if (o == null) continue;
            String url = o.optString("url", "");
            if (url.isEmpty()) continue;
            String title = o.optString("title", "");
            n++;
            sb.append('\n').append('[').append(n).append("] ");
            sb.append(title.isEmpty() ? url : title);
            if (!title.isEmpty()) sb.append('\n').append(url);
        }
        return n == 0 ? "" : sb.toString();
    }

    // ------------------------------------------------------------------ 账户余额

    /**
     * 查询账户余额，返回可直接展示的文案（失败时也返回文案，不会抛异常）。
     * 必须在后台线程调用。
     */
    public static String balance(String baseUrl, String key) {
        HttpURLConnection c = null;
        try {
            URL url = new URL(baseUrl + "/user/balance");
            c = (HttpURLConnection) url.openConnection();
            c.setRequestMethod("GET");
            c.setUseCaches(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Authorization", "Bearer " + key);

            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return "查询失败：" + friendly(code, extractMessage(readAll(c.getErrorStream())));
            }
            String raw = readAll(c.getInputStream());
            JSONObject o = new JSONObject(raw);
            JSONArray infos = o.optJSONArray("balance_infos");
            if (infos == null || infos.length() == 0) return "接口没有返回余额信息。";

            StringBuilder sb = new StringBuilder();
            boolean available = o.optBoolean("is_available", true);
            if (!available) sb.append("余额可能不足\n");
            for (int i = 0; i < infos.length(); i++) {
                JSONObject b = infos.optJSONObject(i);
                if (b == null) continue;
                String cur = b.optString("currency", "CNY");
                String sym = "USD".equals(cur) ? "$" : "¥";
                if (i > 0) sb.append('\n');
                sb.append(sym).append(b.optString("total_balance", "0")).append("（").append(cur).append("）");
                String granted = b.optString("granted_balance", "");
                String topped = b.optString("topped_up_balance", "");
                if (!granted.isEmpty() || !topped.isEmpty()) {
                    sb.append("  赠送 ").append(sym).append(granted)
                            .append(" · 充值 ").append(sym).append(topped);
                }
            }
            return sb.length() == 0 ? "接口没有返回余额信息。" : sb.toString();
        } catch (SocketTimeoutException e) {
            return "查询超时，请检查网络。";
        } catch (UnknownHostException e) {
            return "无法解析 api.deepseek.com，请检查网络。";
        } catch (Throwable t) {
            String m = t.getMessage();
            return "查询失败：" + (m == null ? t.getClass().getSimpleName() : m);
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------ 连通性测试

    /**
     * 设置页的「测试连接」：发一个最小的非流式请求。
     * 返回 null 表示成功，否则返回可读的错误原因。必须在后台线程调用。
     */
    public static String ping(String baseUrl, String key, String model) {
        HttpURLConnection c = null;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("stream", false);
            body.put("max_tokens", 1);
            JSONObject th = new JSONObject();
            th.put("type", "disabled");
            body.put("thinking", th);
            JSONArray messages = new JSONArray();
            JSONObject u = new JSONObject();
            u.put("role", "user");
            u.put("content", "hi");
            messages.put(u);
            body.put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            URL url = new URL(baseUrl + "/chat/completions");
            c = (HttpURLConnection) url.openConnection();
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setUseCaches(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setFixedLengthStreamingMode(payload.length);
            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = c.getResponseCode();
            if (code == HttpURLConnection.HTTP_OK) {
                readAll(c.getInputStream());
                return null;
            }
            return friendly(code, extractMessage(readAll(c.getErrorStream())));
        } catch (SocketTimeoutException e) {
            return "连接超时，请检查网络。";
        } catch (UnknownHostException e) {
            return "无法解析 api.deepseek.com，请检查网络。";
        } catch (Throwable t) {
            String m = t.getMessage();
            return "连接失败：" + (m == null ? t.getClass().getSimpleName() : m);
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------ 错误

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 32_000) break;
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String extractMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            JSONObject o = new JSONObject(raw);
            JSONObject e = o.optJSONObject("error");
            if (e != null) {
                String m = e.optString("message", "");
                if (!m.isEmpty()) return m;
            }
            String m = o.optString("message", "");
            if (!m.isEmpty()) return m;
        } catch (Throwable ignored) {
        }
        String t = raw.trim();
        if (t.length() > 240) t = t.substring(0, 240) + "…";
        return t;
    }

    public static String friendly(int code, String message) {
        String m = message == null ? "" : message;
        if (code == 400) return "请求被拒绝了（400）。" + (m.isEmpty() ? "可能是参数或模型名不对。" : m);
        if (code == 401) return "API Key 无效或已过期（401）。请到「设置」里重新填写。";
        if (code == 402) return "账户余额不足（402），请到 DeepSeek 开放平台充值。";
        if (code == 403) return "没有访问权限（403）。" + m;
        if (code == 404) return "接口地址不存在（404）。请检查「设置」里的接口地址。";
        if (code == 422) return "参数不合法（422）。" + m;
        if (code == 429) return "请求太频繁（429），稍等几秒再试。";
        if (code >= 500) return "DeepSeek 服务端出错了（" + code + "），稍后重试即可。";
        if (code > 0) return "请求失败（" + code + "）。" + m;
        return m.isEmpty() ? "请求失败，请检查网络。" : m;
    }
}

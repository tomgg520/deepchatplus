package com.deepchat.app;

/**
 * 一轮问答的「同一个提问的一个版本」。
 * 同一轮里可以存多个版本（用户把问题改了之后），用 ‹ › 切换。
 */
public final class Variant {

    /** 用户提问 */
    public String ask = "";
    /** 模型回答 */
    public String answer = "";
    /** 深度思考内容 */
    public String reasoning = "";
    /** 联网工具的 server_tool_calls，原样回传用 */
    public String serverToolCalls = "";
    /** 已排版好的参考来源 */
    public String sources = "";
    /** 这一轮的错误信息 */
    public String error = "";
    /** 生成过程中的状态提示，例如「正在联网搜索…」 */
    public String status = "";

    /** 生成这一轮时用的模型 ID，用于按价格计费 */
    public String modelId = "";
    /** 生成时间戳，用于判断高峰/空闲时段 */
    public long time;

    /** 用量（来自接口返回的 usage；没有时是估算值） */
    public int promptTokens;
    public int completionTokens;
    public int totalTokens;
    public int cacheHit;
    public int cacheMiss;
    public int reasonTokens;
    public boolean usageEstimated;

    public boolean streaming;
    public boolean reasonExpanded;

    /** 渲染缓存，避免滚动时反复解析 Markdown */
    public CharSequence rendered;
    public int renderedFor = -1;

    public void clearAnswer() {
        answer = "";
        reasoning = "";
        sources = "";
        serverToolCalls = "";
        error = "";
        promptTokens = 0;
        completionTokens = 0;
        totalTokens = 0;
        cacheHit = 0;
        cacheMiss = 0;
        reasonTokens = 0;
        usageEstimated = false;
        rendered = null;
        renderedFor = -1;
        reasonExpanded = false;
    }

    public boolean hasUsage() {
        return promptTokens + completionTokens > 0;
    }
}

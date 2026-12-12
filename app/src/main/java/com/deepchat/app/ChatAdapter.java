package com.deepchat.app;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 消息列表：每条 Turn 占两行——偶数行是用户气泡，奇数行是模型回答。
 */
public final class ChatAdapter extends BaseAdapter {

    public interface Actions {
        void onEdit(int turnIndex);

        void onSwitchVariant(int turnIndex, int delta);

        void onRegenerate(int turnIndex);

        void onUsage(int turnIndex);

        void onReasonToggle(int turnIndex);
    }

    private static final int TYPE_USER = 0;
    private static final int TYPE_AI = 1;
    private static final int REASON_TAIL = 1500;
    private static final int REASON_COLLAPSED_LINES = 4;

    private final Context ctx;
    private ArrayList<Turn> turns;
    private final Actions actions;

    /** 正在生成的那一轮，-1 表示没有 */
    public int streamingTurn = -1;

    public ChatAdapter(Context ctx, ArrayList<Turn> turns, Actions actions) {
        this.ctx = ctx;
        this.turns = turns;
        this.actions = actions;
    }

    /** 切换对话时换掉数据源 */
    public void setTurns(ArrayList<Turn> list) {
        this.turns = list == null ? new ArrayList<Turn>() : list;
        streamingTurn = -1;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return turns.size() * 2;
    }

    @Override
    public Object getItem(int position) {
        return turns.get(position / 2);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return position % 2 == 0 ? TYPE_USER : TYPE_AI;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        int index = position / 2;
        if (index >= turns.size()) return new View(ctx);
        Turn t = turns.get(index);
        Variant v = t.v();
        if (getItemViewType(position) == TYPE_USER) {
            return bindUser(convertView, parent, index, t, v);
        }
        return bindAi(convertView, parent, index, t, v);
    }

    private View bindUser(View convertView, ViewGroup parent, final int index, Turn t, Variant v) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(ctx).inflate(R.layout.item_user, parent, false);
        }
        TextView bubble = (TextView) view.findViewById(R.id.bubble);
        View switchRow = view.findViewById(R.id.switchRow);
        TextView count = (TextView) view.findViewById(R.id.vcount);
        TextView prev = (TextView) view.findViewById(R.id.vprev);
        TextView next = (TextView) view.findViewById(R.id.vnext);
        TextView edit = (TextView) view.findViewById(R.id.edit);

        bubble.setText(v.ask == null ? "" : v.ask);

        boolean multi = t.variants.size() > 1;
        switchRow.setVisibility(multi ? View.VISIBLE : View.GONE);
        if (multi) count.setText((t.current + 1) + "/" + t.variants.size());

        prev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onSwitchVariant(index, -1);
            }
        });
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onSwitchVariant(index, 1);
            }
        });
        edit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onEdit(index);
            }
        });
        return view;
    }

    private View bindAi(View convertView, ViewGroup parent, final int index, Turn t, Variant v) {
        View view = convertView;
        if (view == null) {
            view = LayoutInflater.from(ctx).inflate(R.layout.item_ai, parent, false);
        }
        View reasonBox = view.findViewById(R.id.reasonBox);
        TextView reasonBody = (TextView) view.findViewById(R.id.reasonBody);
        TextView reasonMore = (TextView) view.findViewById(R.id.reasonMore);
        View statusRow = view.findViewById(R.id.statusRow);
        TextView status = (TextView) view.findViewById(R.id.status);
        TextView answer = (TextView) view.findViewById(R.id.answer);
        TextView errText = (TextView) view.findViewById(R.id.errText);
        TextView sources = (TextView) view.findViewById(R.id.sources);
        View actionRow = view.findViewById(R.id.actionRow);
        TextView regen = (TextView) view.findViewById(R.id.regen);
        TextView usage = (TextView) view.findViewById(R.id.usage);
        TextView retry = (TextView) view.findViewById(R.id.retry);

        String reason = v.reasoning == null ? "" : v.reasoning;
        String text = v.answer == null ? "" : v.answer;
        boolean streaming = v.streaming;

        // ---- 深度思考
        if (reason.isEmpty()) {
            reasonBox.setVisibility(View.GONE);
        } else {
            reasonBox.setVisibility(View.VISIBLE);
            String shown = reason;
            if (streaming && shown.length() > REASON_TAIL) {
                shown = "…" + shown.substring(shown.length() - REASON_TAIL);
            }
            reasonBody.setText(shown);
            boolean canExpand = !streaming && reason.length() > 160;
            reasonMore.setVisibility(canExpand ? View.VISIBLE : View.GONE);
            reasonMore.setText(v.reasonExpanded ? "收起" : "展开");
            reasonBody.setMaxLines(v.reasonExpanded || streaming ? Integer.MAX_VALUE : REASON_COLLAPSED_LINES);
            reasonBody.setEllipsize(v.reasonExpanded || streaming ? null : TextUtils.TruncateAt.END);
            View.OnClickListener toggle = new View.OnClickListener() {
                @Override
                public void onClick(View x) {
                    if (actions != null) actions.onReasonToggle(index);
                }
            };
            reasonBox.setOnClickListener(toggle);
            reasonMore.setOnClickListener(toggle);
        }

        // ---- 状态行（只在本轮还没吐字时显示）
        boolean showStatus = streaming && text.isEmpty();
        statusRow.setVisibility(showStatus ? View.VISIBLE : View.GONE);
        if (showStatus) {
            status.setText(v.status == null || v.status.isEmpty() ? "正在生成…" : v.status);
        }

        // ---- 正文
        if (text.isEmpty()) {
            answer.setVisibility(View.GONE);
        } else {
            answer.setVisibility(View.VISIBLE);
            if (streaming) {
                answer.setText(text);
            } else {
                if (v.rendered == null || v.renderedFor != text.length()) {
                    v.rendered = Markdown.render(text);
                    v.renderedFor = text.length();
                }
                answer.setText(v.rendered);
            }
        }

        // ---- 错误
        boolean hasErr = v.error != null && !v.error.isEmpty();
        errText.setVisibility(hasErr ? View.VISIBLE : View.GONE);
        if (hasErr) errText.setText(v.error);

        // ---- 参考来源
        boolean hasSrc = v.sources != null && !v.sources.isEmpty();
        sources.setVisibility(hasSrc ? View.VISIBLE : View.GONE);
        if (hasSrc) sources.setText(v.sources);

        // ---- 操作行
        boolean showActions = !streaming && (!text.isEmpty() || hasErr);
        actionRow.setVisibility(showActions ? View.VISIBLE : View.GONE);
        regen.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        usage.setVisibility(v.hasUsage() ? View.VISIBLE : View.GONE);
        retry.setVisibility(hasErr ? View.VISIBLE : View.GONE);

        regen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onRegenerate(index);
            }
        });
        usage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onUsage(index);
            }
        });
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (actions != null) actions.onRegenerate(index);
            }
        });
        return view;
    }
}

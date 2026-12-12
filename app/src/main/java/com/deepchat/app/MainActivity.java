package com.deepchat.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * 主界面：消息列表 + 输入区 + 侧边栏（多对话）。
 */
public final class MainActivity extends Activity implements ChatAdapter.Actions, ConvAdapter.Actions {

    private static final int REFRESH_MS = 70;
    private static final int DRAWER_WIDTH_DP = 286;

    private Prefs prefs;
    private ChatStore.State state;
    private Conversation cur;

    private ListView list;
    private ChatAdapter adapter;
    private ListView convList;
    private ConvAdapter convAdapter;

    private EditText input;
    private TextView send;
    private TextView modelBtn;
    private TextView chipSearch;
    private TextView chipThinking;
    private TextView hint;
    private View empty;
    private View scrim;
    private View drawer;

    private final Handler ui = new Handler();
    private final StringBuffer outBuf = new StringBuffer();
    private final StringBuffer thinkBuf = new StringBuffer();

    private DeepSeekClient client;
    private Variant live;
    private boolean refreshScheduled;
    private boolean autoScroll = true;
    private boolean drawerOpen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_main);

        list = (ListView) findViewById(R.id.list);
        convList = (ListView) findViewById(R.id.convList);
        input = (EditText) findViewById(R.id.input);
        send = (TextView) findViewById(R.id.send);
        modelBtn = (TextView) findViewById(R.id.model);
        chipSearch = (TextView) findViewById(R.id.chipSearch);
        chipThinking = (TextView) findViewById(R.id.chipThinking);
        hint = (TextView) findViewById(R.id.hint);
        empty = findViewById(R.id.empty);
        scrim = findViewById(R.id.scrim);
        drawer = findViewById(R.id.drawer);

        state = ChatStore.load(this);
        if (state.list.isEmpty()) {
            cur = newConversation();
            state.list.add(cur);
        } else {
            cur = findById(state.curId);
            if (cur == null) cur = state.list.get(0);
        }
        state.curId = cur.id;

        adapter = new ChatAdapter(this, cur.turns, this);
        list.setAdapter(adapter);
        convAdapter = new ConvAdapter(this, state.list, this);
        convList.setAdapter(convAdapter);

        findViewById(R.id.menu).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDrawer();
            }
        });
        findViewById(R.id.newChat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                createConversation();
            }
        });
        findViewById(R.id.settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendMessage();
            }
        });
        modelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showModelMenu();
            }
        });
        chipSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setSearch(!prefs.search());
                refreshChrome();
            }
        });
        chipThinking.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setThinking(!prefs.thinking());
                refreshChrome();
            }
        });
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDrawer();
            }
        });

        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView view, int scrollState) {
                if (scrollState == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                    autoScroll = false;
                } else if (scrollState == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                        && view.getLastVisiblePosition() >= adapter.getCount() - 1) {
                    autoScroll = true;
                }
            }

            @Override
            public void onScroll(android.widget.AbsListView view, int firstVisibleItem,
                                 int visibleItemCount, int totalItemCount) {
            }
        });

        refreshChrome();
        scrollToBottom(true);
    }

    // ------------------------------------------------------------------ 对话管理

    private Conversation newConversation() {
        Conversation c = new Conversation();
        c.id = Conversation.newId();
        c.title = "新对话";
        c.updated = System.currentTimeMillis();
        return c;
    }

    private Conversation findById(String id) {
        if (id == null) return null;
        for (int i = 0; i < state.list.size(); i++) {
            if (id.equals(state.list.get(i).id)) return state.list.get(i);
        }
        return null;
    }

    private void createConversation() {
        if (client != null) cancelCurrent();
        if (cur.turns.isEmpty()) {
            closeDrawer();
            toast("已经在新对话里了");
            return;
        }
        Conversation c = newConversation();
        state.list.add(0, c);
        cur = c;
        state.curId = c.id;
        adapter.setTurns(cur.turns);
        convAdapter.notifyDataSetChanged();
        closeDrawer();
        refreshChrome();
        persist();
    }

    private void openConversation(int index) {
        if (index < 0 || index >= state.list.size()) return;
        if (client != null) cancelCurrent();
        cur = state.list.get(index);
        state.curId = cur.id;
        adapter.setTurns(cur.turns);
        convAdapter.notifyDataSetChanged();
        closeDrawer();
        refreshChrome();
        scrollToBottom(true);
        persist();
    }

    private void confirmDelete(final int index) {
        if (index < 0 || index >= state.list.size()) return;
        final Conversation target = state.list.get(index);
        new AlertDialog.Builder(this)
                .setTitle("删除对话")
                .setMessage("确定删除「" + target.displayTitle() + "」吗？删除后无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        doDelete(index);
                    }
                })
                .show();
    }

    private void doDelete(int index) {
        if (index < 0 || index >= state.list.size()) return;
        Conversation target = state.list.get(index);
        boolean wasCurrent = target == cur;
        state.list.remove(index);
        if (state.list.isEmpty()) {
            cur = newConversation();
            state.list.add(cur);
        } else if (wasCurrent) {
            if (client != null) cancelCurrent();
            cur = state.list.get(Math.min(index, state.list.size() - 1));
        }
        state.curId = cur.id;
        adapter.setTurns(cur.turns);
        convAdapter.notifyDataSetChanged();
        refreshChrome();
        persist();
        toast("已删除");
    }

    private void persist() {
        try {
            state.curId = cur.id;
            ChatStore.save(this, state);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 发送

    private void sendMessage() {
        String text = input.getText().toString().trim();
        if (TextUtils.isEmpty(text)) return;
        if (!prefs.hasKey()) {
            toast("请先在「设置」里填写 DeepSeek API Key");
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        if (client != null) {
            toast("正在回答中，先等一下");
            return;
        }
        Turn t = new Turn();
        Variant v = new Variant();
        v.ask = text;
        v.time = System.currentTimeMillis();
        t.add(v);
        cur.turns.add(t);
        cur.updated = System.currentTimeMillis();
        cur.refreshTitle();
        input.setText("");
        adapter.notifyDataSetChanged();
        autoScroll = true;
        scrollToBottom(true);
        startGenerate(t, v);
    }

    private void startGenerate(final Turn turn, Variant v) {
        if (client != null) cancelCurrent();
        int index = cur.turns.indexOf(turn);
        if (index < 0) return;

        v.modelId = prefs.modelId();
        v.time = System.currentTimeMillis();
        v.answer = "";
        v.reasoning = "";
        v.status = "";
        v.error = "";
        v.sources = "";
        v.serverToolCalls = "";
        v.rendered = null;
        v.renderedFor = -1;
        v.streaming = true;
        v.reasonExpanded = false;

        outBuf.setLength(0);
        thinkBuf.setLength(0);
        live = v;
        adapter.streamingTurn = index;
        adapter.notifyDataSetChanged();
        setSending(true);
        autoScroll = true;

        ArrayList<Turn> history = new ArrayList<Turn>();
        for (int i = 0; i < index; i++) history.add(cur.turns.get(i));

        final DeepSeekClient c = new DeepSeekClient(prefs.baseUrl(), prefs.key(), prefs.modelId(),
                prefs.systemPrompt(), prefs.search(), prefs.thinking(), history);
        client = c;

        c.start(new DeepSeekClient.Listener() {
            @Override
            public void onReasoning(String delta) {
                if (client != c) return;
                thinkBuf.append(delta);
                scheduleRefresh();
            }

            @Override
            public void onContent(String delta) {
                if (client != c) return;
                outBuf.append(delta);
                scheduleRefresh();
            }

            @Override
            public void onStatus(final String status) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (client != c) return;
                        if (live != null) live.status = status;
                        adapter.notifyDataSetChanged();
                    }
                });
            }

            @Override
            public void onDone(final String finishReason, final String serverToolCalls,
                               final String notes, final DeepSeekClient.Usage usage) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (client != c) return;
                        client = null;
                        completeRequest(turn, v, finishReason, serverToolCalls, notes, usage);
                    }
                });
            }

            @Override
            public void onError(final String message) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (client != c) return;
                        client = null;
                        failRequest(turn, v, message);
                    }
                });
            }
        });
    }

    private void flushBuffers() {
        Variant v = live;
        if (v == null) return;
        v.answer = outBuf.toString();
        v.reasoning = thinkBuf.toString();
    }

    private void completeRequest(Turn turn, Variant v, String finishReason, String stc,
                                 String notes, DeepSeekClient.Usage usage) {
        flushBuffers();
        v.streaming = false;
        live = null;
        adapter.streamingTurn = -1;
        setSending(false);

        if (stc != null && !stc.isEmpty()) v.serverToolCalls = stc;
        if (notes != null && !notes.isEmpty()) v.sources = notes;
        if (usage != null) {
            v.promptTokens = usage.prompt;
            v.completionTokens = usage.completion;
            v.totalTokens = usage.total > 0 ? usage.total : usage.prompt + usage.completion;
            v.cacheHit = usage.cacheHit;
            v.cacheMiss = usage.cacheMiss;
            v.reasonTokens = usage.reasoning;
            v.usageEstimated = usage.estimated;
        }

        if ("length".equals(finishReason)) {
            v.answer = (v.answer == null ? "" : v.answer) + "\n\n（已达到单次输出上限，发送「继续」可以接着写）";
        } else if ("content_filter".equals(finishReason)) {
            v.answer = (v.answer == null ? "" : v.answer) + "\n\n（内容被安全策略截断）";
        } else if ("insufficient_system_resource".equals(finishReason)) {
            v.error = "服务端资源不足，这一轮被中断了，点「重试」再来一次。";
        } else if ("tool_calls".equals(finishReason) && TextUtils.isEmpty(v.answer)) {
            v.error = "这一轮只调用了工具，没有给出回答，点「重试」再来一次。";
        }

        if (TextUtils.isEmpty(v.answer) && TextUtils.isEmpty(v.error)) {
            v.error = "模型没有返回内容，点「重试」再来一次。";
        }

        cur.updated = System.currentTimeMillis();
        cur.refreshTitle();
        adapter.notifyDataSetChanged();
        if (autoScroll) scrollToBottom(true);
        persist();
        refreshChrome();
    }

    private void failRequest(Turn turn, Variant v, String message) {
        flushBuffers();
        v.streaming = false;
        live = null;
        adapter.streamingTurn = -1;
        setSending(false);
        v.error = message;
        cur.updated = System.currentTimeMillis();
        adapter.notifyDataSetChanged();
        persist();
        refreshChrome();
    }

    private void cancelCurrent() {
        flushBuffers();
        if (client != null) {
            client.cancel();
            client = null;
        }
        if (live != null) {
            live.streaming = false;
            live = null;
        }
        adapter.streamingTurn = -1;
        setSending(false);
        adapter.notifyDataSetChanged();
    }

    private void setSending(boolean busy) {
        send.setAlpha(busy ? 0.45f : 1f);
    }

    private void scheduleRefresh() {
        if (refreshScheduled) return;
        refreshScheduled = true;
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshScheduled = false;
                flushBuffers();
                adapter.notifyDataSetChanged();
                if (autoScroll) scrollToBottom(false);
            }
        }, REFRESH_MS);
    }

    // ------------------------------------------------------------------ 列表操作

    @Override
    public void onEdit(final int turnIndex) {
        if (turnIndex < 0 || turnIndex >= cur.turns.size()) return;
        final Turn t = cur.turns.get(turnIndex);
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        et.setMinLines(2);
        et.setMaxLines(8);
        et.setText(t.v().ask);
        if (et.getText() != null) et.setSelection(et.getText().length());
        int pad = Ui.dp(this, 16);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, Ui.dp(this, 4), pad, 0);
        box.addView(et, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("修改提问")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存并重新回答", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String text = et.getText().toString().trim();
                        if (TextUtils.isEmpty(text)) {
                            toast("内容不能为空");
                            return;
                        }
                        applyEdit(t, text);
                    }
                })
                .show();
    }

    private void applyEdit(Turn t, String text) {
        if (client != null) cancelCurrent();
        int index = cur.turns.indexOf(t);
        int existing = t.indexOfAsk(text);
        if (existing >= 0) {
            t.select(existing);
        } else {
            Variant v = new Variant();
            v.ask = text;
            v.time = System.currentTimeMillis();
            t.add(v);
        }
        if (index >= 0 && index < cur.turns.size() - 1) {
            while (cur.turns.size() > index + 1) cur.turns.remove(cur.turns.size() - 1);
            toast("已移除这条之后的对话，可以重新提问");
        }
        Variant v = t.v();
        cur.updated = System.currentTimeMillis();
        adapter.notifyDataSetChanged();
        if (v.answer != null && !v.answer.isEmpty()) {
            persist();
            scrollToBottom(true);
            return;
        }
        startGenerate(t, v);
        persist();
    }

    @Override
    public void onSwitchVariant(int turnIndex, int delta) {
        if (turnIndex < 0 || turnIndex >= cur.turns.size()) return;
        Turn t = cur.turns.get(turnIndex);
        int next = t.current + delta;
        if (next < 0 || next >= t.variants.size()) {
            toast("已经是最后一个版本了");
            return;
        }
        if (client != null) cancelCurrent();
        t.select(next);
        if (turnIndex < cur.turns.size() - 1) {
            while (cur.turns.size() > turnIndex + 1) cur.turns.remove(cur.turns.size() - 1);
            toast("已切到另一个版本，后面的对话被移除了");
        }
        Variant v = t.v();
        adapter.notifyDataSetChanged();
        if (TextUtils.isEmpty(v.answer) && TextUtils.isEmpty(v.error)) {
            startGenerate(t, v);
        } else {
            persist();
            scrollToBottom(true);
        }
    }

    @Override
    public void onRegenerate(int turnIndex) {
        if (turnIndex < 0 || turnIndex >= cur.turns.size()) return;
        if (client != null) {
            toast("正在回答中，先等一下");
            return;
        }
        Turn t = cur.turns.get(turnIndex);
        Variant v = t.v();
        if (TextUtils.isEmpty(v.ask)) return;
        v.clearAnswer();
        v.status = "";
        adapter.notifyDataSetChanged();
        startGenerate(t, v);
    }

    @Override
    public void onUsage(int turnIndex) {
        if (turnIndex < 0 || turnIndex >= cur.turns.size()) return;
        Variant v = cur.turns.get(turnIndex).v();
        StringBuilder sb = new StringBuilder();
        sb.append("模型：").append(TextUtils.isEmpty(v.modelId) ? "—" : v.modelId).append('\n');
        sb.append("输入：").append(Cost.num(v.promptTokens)).append(" tokens");
        if (v.cacheHit + v.cacheMiss > 0) {
            sb.append("（缓存命中 ").append(Cost.num(v.cacheHit))
                    .append(" / 未命中 ").append(Cost.num(v.cacheMiss)).append("）");
        }
        sb.append('\n');
        sb.append("输出：").append(Cost.num(v.completionTokens)).append(" tokens");
        if (v.reasonTokens > 0) sb.append("（其中思考 ").append(Cost.num(v.reasonTokens)).append("）");
        sb.append('\n');
        int total = v.totalTokens > 0 ? v.totalTokens : v.promptTokens + v.completionTokens;
        sb.append("合计：").append(Cost.num(total)).append(" tokens\n");
        boolean peak = Cost.isPeak(v.time);
        sb.append("费用：").append(Cost.money(Cost.yuan(v)))
                .append(peak ? "（按高峰时段价估算）" : "（按空闲时段价估算）");
        if (v.usageEstimated) {
            sb.append("\n\n接口没有返回用量，以上是按字数估算的。");
        }
        new AlertDialog.Builder(this)
                .setTitle("本轮用量")
                .setMessage(sb.toString())
                .setPositiveButton("知道了", null)
                .show();
    }

    @Override
    public void onReasonToggle(int turnIndex) {
        if (turnIndex < 0 || turnIndex >= cur.turns.size()) return;
        Variant v = cur.turns.get(turnIndex).v();
        v.reasonExpanded = !v.reasonExpanded;
        adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------------ 侧边栏

    @Override
    public void onOpen(int index) {
        openConversation(index);
    }

    @Override
    public void onDelete(int index) {
        confirmDelete(index);
    }

    private int drawerWidth() {
        return Ui.dp(this, DRAWER_WIDTH_DP);
    }

    private void openDrawer() {
        if (drawerOpen) return;
        drawerOpen = true;
        convAdapter.notifyDataSetChanged();
        drawer.setVisibility(View.VISIBLE);
        scrim.setVisibility(View.VISIBLE);
        TranslateAnimation ta = new TranslateAnimation(-drawerWidth(), 0, 0, 0);
        ta.setDuration(200);
        drawer.startAnimation(ta);
        AlphaAnimation aa = new AlphaAnimation(0f, 1f);
        aa.setDuration(200);
        scrim.startAnimation(aa);
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        TranslateAnimation ta = new TranslateAnimation(0, -drawerWidth(), 0, 0);
        ta.setDuration(180);
        ta.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {
            }

            @Override
            public void onAnimationEnd(Animation animation) {
                drawer.setVisibility(View.GONE);
            }

            @Override
            public void onAnimationRepeat(Animation animation) {
            }
        });
        drawer.startAnimation(ta);
        AlphaAnimation aa = new AlphaAnimation(1f, 0f);
        aa.setDuration(180);
        aa.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {
            }

            @Override
            public void onAnimationEnd(Animation animation) {
                scrim.setVisibility(View.GONE);
            }

            @Override
            public void onAnimationRepeat(Animation animation) {
            }
        });
        scrim.startAnimation(aa);
    }

    // ------------------------------------------------------------------ 顶栏与菜单

    private void showModelMenu() {
        PopupMenu menu = new PopupMenu(this, modelBtn);
        menu.getMenu().add(0, 1, 0, "4.1 Flash · 快");
        menu.getMenu().add(0, 2, 1, "4 Pro · 强");
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                prefs.setModelKey(item.getItemId() == 2 ? Prefs.MODEL_PRO : Prefs.MODEL_FLASH);
                refreshChrome();
                return true;
            }
        });
        menu.show();
    }

    private void refreshChrome() {
        boolean pro = Prefs.MODEL_PRO.equals(prefs.modelKey());
        modelBtn.setText(pro ? "4 Pro ▾" : "4.1 Flash ▾");

        boolean search = prefs.search();
        chipSearch.setBackgroundResource(search ? R.drawable.bg_pill : R.drawable.bg_input);
        chipSearch.setTextColor(search ? Ui.BRAND : Ui.TEXT_DIM);
        chipSearch.setTypeface(null, search ? android.graphics.Typeface.BOLD
                : android.graphics.Typeface.NORMAL);

        boolean think = prefs.thinking();
        chipThinking.setBackgroundResource(think ? R.drawable.bg_pill : R.drawable.bg_input);
        chipThinking.setTextColor(think ? Ui.BRAND : Ui.TEXT_DIM);
        chipThinking.setTypeface(null, think ? android.graphics.Typeface.BOLD
                : android.graphics.Typeface.NORMAL);

        if (!prefs.hasKey()) {
            hint.setText("需要填写 API Key");
        } else if (search && pro) {
            hint.setText("联网建议用 4.1 Flash");
        } else {
            hint.setText("");
        }
        empty.setVisibility(cur != null && cur.turns.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void scrollToBottom(final boolean force) {
        list.post(new Runnable() {
            @Override
            public void run() {
                int pos = adapter.getCount() - 1;
                if (pos < 0) return;
                if (!force && !autoScroll) return;
                int h = list.getHeight();
                View last = list.getChildAt(list.getChildCount() - 1);
                if (last != null && list.getLastVisiblePosition() == pos) {
                    int y = h - last.getHeight() - Ui.dp(MainActivity.this, 6);
                    list.setSelectionFromTop(pos, Math.max(0, y));
                } else {
                    list.setSelection(pos);
                }
            }
        });
    }

    private void toast(String s) {
        Ui.toast(this, s);
    }

    // ------------------------------------------------------------------ 生命周期

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.pendingClear()) {
            prefs.setPendingClear(false);
            if (client != null) cancelCurrent();
            ChatStore.clearAll(this);
            state = new ChatStore.State();
            cur = newConversation();
            state.list.add(cur);
            state.curId = cur.id;
            adapter.setTurns(cur.turns);
            convAdapter.notifyDataSetChanged();
            toast("对话已清空");
        }
        refreshChrome();
    }

    @Override
    protected void onPause() {
        super.onPause();
        persist();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (client != null) {
            client.cancel();
            client = null;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (drawerOpen) {
                closeDrawer();
                return true;
            }
            if (client != null) {
                cancelCurrent();
                toast("已停止生成");
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }
}

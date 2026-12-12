package com.deepchat.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

/** 设置页：只需要填 API Key，其余都有默认值。 */
public final class SettingsActivity extends Activity {

    private Prefs prefs;
    private EditText keyInput;
    private EditText flashId;
    private EditText proId;
    private EditText systemPrompt;
    private EditText baseUrl;
    private TextView testBtn;
    private TextView testResult;
    private TextView balanceBtn;
    private TextView balanceText;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean testing;
    private boolean loadingBalance;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(R.layout.activity_settings);

        keyInput = (EditText) findViewById(R.id.keyInput);
        flashId = (EditText) findViewById(R.id.flashId);
        proId = (EditText) findViewById(R.id.proId);
        systemPrompt = (EditText) findViewById(R.id.systemPrompt);
        baseUrl = (EditText) findViewById(R.id.baseUrl);
        testBtn = (TextView) findViewById(R.id.testBtn);
        testResult = (TextView) findViewById(R.id.testResult);
        balanceBtn = (TextView) findViewById(R.id.balanceBtn);
        balanceText = (TextView) findViewById(R.id.balanceText);

        keyInput.setText(prefs.key());
        flashId.setText(prefs.flashId());
        proId.setText(prefs.proId());
        systemPrompt.setText(prefs.systemPrompt());
        baseUrl.setText(prefs.baseUrl());

        findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        });
        testBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testConnection();
            }
        });
        findViewById(R.id.clearChat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        });
        balanceBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadBalance();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.hasKey()) loadBalance();
    }

    /** 查询账户余额（GET /user/balance） */
    private void loadBalance() {
        if (loadingBalance) return;
        final String key = keyInput.getText().toString().trim();
        final String base = baseUrl.getText().toString().trim();
        if (key.isEmpty()) {
            balanceText.setTextColor(Ui.TEXT_DIM);
            balanceText.setText("先填写 API Key");
            return;
        }
        if (!base.startsWith("http")) {
            balanceText.setTextColor(Ui.TEXT_DIM);
            balanceText.setText("接口地址不合法");
            return;
        }
        loadingBalance = true;
        balanceText.setTextColor(Ui.TEXT_DIM);
        balanceText.setText("查询中…");

        new Thread(new Runnable() {
            @Override
            public void run() {
                String clean = base;
                while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
                final String text = DeepSeekClient.balance(clean, key);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        loadingBalance = false;
                        boolean ok = text != null && text.indexOf("查询") != 0;
                        balanceText.setTextColor(ok ? Ui.TEXT : Ui.RED);
                        balanceText.setText(text);
                    }
                });
            }
        }, "deepseek-balance").start();
    }

    private void save() {
        String key = keyInput.getText().toString().trim();
        String base = baseUrl.getText().toString().trim();
        if (!key.isEmpty() && !key.startsWith("sk-")) {
            Ui.toast(this, "DeepSeek 的 Key 一般以 sk- 开头，已按原样保存");
        }
        if (!base.startsWith("http")) {
            baseUrl.setError("请填写 http(s) 开头的地址");
            return;
        }
        prefs.setKey(key);
        prefs.setFlashId(flashId.getText().toString());
        prefs.setProId(proId.getText().toString());
        prefs.setSystemPrompt(systemPrompt.getText().toString());
        prefs.setBaseUrl(base);
        Ui.toast(this, "已保存");
        finish();
    }

    private void testConnection() {
        if (testing) return;
        final String key = keyInput.getText().toString().trim();
        final String base = baseUrl.getText().toString().trim();
        final String model = Prefs.MODEL_PRO.equals(prefs.modelKey())
                ? trimOr(proId.getText().toString(), Prefs.DEFAULT_PRO)
                : trimOr(flashId.getText().toString(), Prefs.DEFAULT_FLASH);
        if (key.isEmpty()) {
            keyInput.setError("先填写 API Key");
            return;
        }
        if (!base.startsWith("http")) {
            baseUrl.setError("请填写 http(s) 开头的地址");
            return;
        }
        testing = true;
        testBtn.setAlpha(0.5f);
        testResult.setTextColor(Ui.TEXT_DIM);
        testResult.setText("测试中…");

        new Thread(new Runnable() {
            @Override
            public void run() {
                String clean = base;
                while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
                final String err = DeepSeekClient.ping(clean, key, model);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        testing = false;
                        testBtn.setAlpha(1f);
                        if (err == null) {
                            testResult.setTextColor(Ui.GREEN);
                            testResult.setText("连接正常，模型可用");
                        } else {
                            testResult.setTextColor(Ui.RED);
                            testResult.setText(err);
                        }
                    }
                });
            }
        }, "deepseek-ping").start();
    }

    private static String trimOr(String v, String fallback) {
        if (v == null) return fallback;
        String t = v.trim();
        return t.isEmpty() ? fallback : t;
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setMessage("清空当前对话记录？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ChatStore.clearAll(SettingsActivity.this);
                        prefs.setPendingClear(true);
                        Ui.toast(SettingsActivity.this, "已清空");
                    }
                })
                .show();
    }
}

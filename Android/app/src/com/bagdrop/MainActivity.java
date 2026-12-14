package com.bagdrop;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements SinkService.Listener {

    private static final int BG = 0xFF0B0E13;
    private static final int CARD = 0xFF141A22;
    private static final int CARD2 = 0xFF1B222C;
    private static final int LINE = 0xFF1F2733;
    private static final int TEXT = 0xFFF2F5F9;
    private static final int SUB = 0xFF8B96A6;
    private static final int DIM = 0xFF3E4854;
    private static final int ACCENT = 0xFF4C8DF6;
    private static final int GREEN = 0xFF22C55E;
    private static final int RED = 0xFFEF4444;
    private static final int AMBER = 0xFFF59E0B;

    private static final int REQ_PICK_IMAGE = 2001;
    private static final int REQ_PICK_MEDIA = 2002;

    // 电脑 → 手机
    private TextView statusTitle;
    private TextView addrText;
    private TextView countText;
    private TextView lastText;
    private TextView noteText;
    private View dot;
    private Switch toggle;

    // 手机 → 电脑
    private View pcDot;
    private TextView pcText;
    private TextView pcAddr;
    private TextView upText;
    private TextView imgBtn;
    private TextView mediaBtn;

    // 后台常开
    private Switch alwaysSwitch;

    private volatile PcClient.Pc pc;
    private volatile boolean uiActive;
    private volatile boolean uploading;
    private Thread discoveryThread;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refresh();
        }
    };

    private final CompoundButton.OnCheckedChangeListener receiveListener =
            new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean checked) {
                    Prefs.setSinkOn(MainActivity.this, checked);
                    if (checked) {
                        SinkService.start(MainActivity.this);
                        toast("已开启，等电脑投递");
                    } else {
                        SinkService.stop(MainActivity.this);
                        toast("已暂停接收");
                    }
                    ui.postDelayed(refreshRunnable, 400);
                }
            };

    private final CompoundButton.OnCheckedChangeListener alwaysListener =
            new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean checked) {
                    Prefs.setAlwaysOn(MainActivity.this, checked);
                    if (checked) {
                        KeepAlive.schedule(MainActivity.this);
                        Prefs.setSinkOn(MainActivity.this, true);
                        if (!SinkService.running) SinkService.start(MainActivity.this);
                        requestBatteryWhitelist();
                    } else {
                        KeepAlive.cancel(MainActivity.this);
                        toast("后台常开已关，系统回收后不会自动恢复");
                    }
                    ui.postDelayed(refreshRunnable, 350);
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
        }

        // 上次连上的电脑，先用着，发现线程会复核
        String cached = Prefs.pcHost(this);
        if (cached.length() > 0) pc = new PcClient.Pc(cached, Prefs.pcPort(this), Prefs.pcName(this));

        buildUi();
        askPermissions();

        if (Prefs.alwaysOn(this)) KeepAlive.schedule(this);
        if (Prefs.sinkOn(this) && !SinkService.running) {
            try {
                SinkService.start(this);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SinkService.listener = this;
        uiActive = true;
        ui.removeCallbacks(poll);
        ui.post(poll);
        refresh();
        ensureDiscovery();
        if (discoveryThread != null) discoveryThread.interrupt();
    }

    @Override
    protected void onPause() {
        SinkService.listener = null;
        uiActive = false;
        ui.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    public void onUpdate() {
        refresh();
    }

    // ── 界面 ──────────────────────────────────────────────

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(22);
        root.setPadding(pad, dp(24), pad, dp(22));

        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        TextView title = text("BagDrop", 27, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(0.02f);
        root.addView(title);

        TextView subtitle = text("电脑拖进来进相册 · 手机选文件送电脑", 12.5f, SUB);
        subtitle.setPadding(0, dp(5), 0, 0);
        root.addView(subtitle);

        // ── 接收：电脑 → 手机 ──
        LinearLayout cardA = card(dp(22));

        LinearLayout rowA = row();
        dot = new View(this);
        dot.setBackground(oval(AMBER));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.rightMargin = dp(10);
        rowA.addView(dot, dotLp);

        statusTitle = text("未开启", 15, TEXT);
        statusTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rowA.addView(statusTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        toggle = new Switch(this);
        toggle.setChecked(SinkService.running);
        toggle.setOnCheckedChangeListener(receiveListener);
        rowA.addView(toggle);
        cardA.addView(rowA);

        addrText = text("—", 12.5f, SUB);
        addrText.setTypeface(Typeface.MONOSPACE);
        addrText.setPadding(dp(19), dp(7), 0, 0);
        cardA.addView(addrText);

        cardA.addView(divider(dp(14), dp(12)));

        countText = text("已接收 0 个文件", 13, TEXT);
        cardA.addView(countText);

        lastText = text("存到 相册/BagDrop", 11.5f, SUB);
        lastText.setPadding(0, dp(4), 0, 0);
        lastText.setSingleLine(true);
        lastText.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        cardA.addView(lastText);

        noteText = text("", 11.5f, AMBER);
        noteText.setPadding(0, dp(8), 0, 0);
        noteText.setVisibility(View.GONE);
        cardA.addView(noteText);

        root.addView(cardA);

        // ── 发送：手机 → 电脑 ──
        LinearLayout cardB = card(dp(14));

        LinearLayout rowB = row();
        pcDot = new View(this);
        pcDot.setBackground(oval(AMBER));
        LinearLayout.LayoutParams pcDotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        pcDotLp.rightMargin = dp(10);
        rowB.addView(pcDot, pcDotLp);

        pcText = text("电脑：没找到", 15, TEXT);
        pcText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rowB.addView(pcText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView retry = smallButton("重找");
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pc = null;
                ensureDiscovery();
                if (discoveryThread != null) discoveryThread.interrupt();
                toast("正在搜电脑…");
                ui.postDelayed(refreshRunnable, 600);
            }
        });
        rowB.addView(retry);
        cardB.addView(rowB);

        pcAddr = text("—", 12.5f, SUB);
        pcAddr.setTypeface(Typeface.MONOSPACE);
        pcAddr.setPadding(dp(19), dp(7), 0, 0);
        cardB.addView(pcAddr);

        LinearLayout sendRow = row();
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendLp.topMargin = dp(12);
        cardB.addView(sendRow, sendLp);

        imgBtn = button("选图片", true);
        imgBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pick(true);
            }
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        bLp.rightMargin = dp(10);
        sendRow.addView(imgBtn, bLp);

        mediaBtn = button("选视频·音频", false);
        mediaBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pick(false);
            }
        });
        sendRow.addView(mediaBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        TextView destHint = text("图片 → D:\\System\\Video\\Terraria\n视频 / 音频 → D:\\System\\Video",
                10.5f, DIM);
        destHint.setPadding(dp(2), dp(9), 0, 0);
        destHint.setLineSpacing(dp(2f), 1f);
        cardB.addView(destHint);

        upText = text("", 11.5f, ACCENT);
        upText.setPadding(dp(2), dp(8), 0, 0);
        upText.setVisibility(View.GONE);
        cardB.addView(upText);

        root.addView(cardB);

        // ── 后台常开 ──
        LinearLayout cardC = card(dp(14));

        LinearLayout rowC = row();
        TextView keepTitle = text("后台常开", 14, TEXT);
        keepTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rowC.addView(keepTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        alwaysSwitch = new Switch(this);
        alwaysSwitch.setChecked(Prefs.alwaysOn(this));
        alwaysSwitch.setOnCheckedChangeListener(alwaysListener);
        rowC.addView(alwaysSwitch);
        cardC.addView(rowC);

        TextView keepHint = text(
                "开着：开机自动接收、被系统清掉后每 15 分钟自动拉起、跳过电池优化限制。\n国产 ROM 还要在系统设置里允许 BagDrop 自启动 / 后台运行。",
                10.5f, SUB);
        keepHint.setPadding(dp(2), dp(8), 0, 0);
        keepHint.setLineSpacing(dp(3f), 1f);
        cardC.addView(keepHint);

        TextView battery = smallButton("加入电池优化白名单");
        LinearLayout.LayoutParams batteryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        batteryLp.topMargin = dp(10);
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestBatteryWhitelist();
            }
        });
        cardC.addView(battery, batteryLp);

        root.addView(cardC);

        // ── 底部按钮 ──
        LinearLayout rowD = new LinearLayout(this);
        rowD.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowDLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowDLp.topMargin = dp(16);
        root.addView(rowD, rowDLp);

        TextView gallery = button("打开相册", false);
        gallery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openGallery();
            }
        });
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        gLp.rightMargin = dp(10);
        rowD.addView(gallery, gLp);

        TextView copy = button("复制地址", false);
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAddress();
            }
        });
        rowD.addView(copy, new LinearLayout.LayoutParams(0, dp(44), 1f));

        TextView hint = text(
                "1  手机开热点（或和电脑连同一个 WiFi）\n"
                        + "2  电脑上打开 BagDrop 悬浮窗\n"
                        + "3  电脑 → 手机：拖图片/视频进悬浮窗\n"
                        + "4  手机 → 电脑：上面选文件，自动传过去\n"
                        + "两个方向都不碰数据线，也不上云",
                11.5f, SUB);
        hint.setLineSpacing(dp(4.5f), 1f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(20);
        root.addView(hint, hintLp);

        TextView foot = text("接收端口 8848 · 发送端口 8850 · v1.1", 10, DIM);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, dp(18), 0, 0);
        root.addView(foot);
    }

    private void refresh() {
        // 接收侧
        boolean on = SinkService.running;

        if (toggle != null) {
            toggle.setOnCheckedChangeListener(null);
            toggle.setChecked(on);
            toggle.setOnCheckedChangeListener(receiveListener);
        }

        dot.setBackground(oval(on ? GREEN : RED));
        statusTitle.setText(on ? "正在接收" : "未开启");

        String host = SinkService.ip;
        if (host == null || host.length() == 0) host = NetUtil.localIp();
        addrText.setText(on ? host + " : " + HttpSink.PORT : "打开开关后开始监听");

        countText.setText("已接收 " + SinkService.count + " 个文件");
        lastText.setText(SinkService.last.length() == 0
                ? "存到 相册/BagDrop"
                : "最近：" + SinkService.last);

        if (SinkService.problem.length() > 0) {
            noteText.setVisibility(View.VISIBLE);
            noteText.setText("提示：" + SinkService.problem);
        } else {
            noteText.setVisibility(View.GONE);
        }

        // 后台常开
        if (alwaysSwitch != null) {
            alwaysSwitch.setOnCheckedChangeListener(null);
            alwaysSwitch.setChecked(Prefs.alwaysOn(this));
            alwaysSwitch.setOnCheckedChangeListener(alwaysListener);
        }

        // 发送侧
        updatePcUi();
    }

    private void updatePcUi() {
        PcClient.Pc p = pc;
        if (p == null) {
            pcDot.setBackground(oval(AMBER));
            pcText.setText("电脑：没找到");
            pcAddr.setText("同一热点下自动搜；确认电脑上 BagDrop 在跑");
            imgBtn.setAlpha(0.45f);
            mediaBtn.setAlpha(0.45f);
        } else {
            pcDot.setBackground(oval(GREEN));
            pcText.setText("电脑：" + p.name);
            pcAddr.setText(p.host + " : " + p.port);
            imgBtn.setAlpha(1f);
            mediaBtn.setAlpha(1f);
        }
    }

    // ── 找电脑 ────────────────────────────────────────────

    private void ensureDiscovery() {
        if (discoveryThread != null) return;

        discoveryThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    if (uiActive) {
                        PcClient.Pc current = pc;
                        if (current == null) {
                            PcClient.Pc found = PcClient.discover(1600);
                            if (found != null && PcClient.ping(found.host, found.port)) {
                                pc = found;
                                Prefs.setPc(MainActivity.this, found.host, found.port, found.name);
                                ui.post(refreshRunnable);
                            }
                        } else if (!PcClient.ping(current.host, current.port)) {
                            pc = null;
                            ui.post(refreshRunnable);
                        }
                    }

                    long wait = pc == null ? 3000 : 8000;
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException e) {
                        // 被「重找」叫醒，赶紧再搜一次
                    }
                }
            }
        }, "pc-find");

        discoveryThread.setDaemon(true);
        discoveryThread.start();
    }

    // ── 选文件 / 发送 ─────────────────────────────────────

    private void pick(boolean images) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            if (images) {
                intent.setType("image/*");
            } else {
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"});
            }
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, images ? REQ_PICK_IMAGE : REQ_PICK_MEDIA);
        } catch (Exception e) {
            toast("打不开文件选择器：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode != REQ_PICK_IMAGE && requestCode != REQ_PICK_MEDIA) return;

        List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }

        if (uris.isEmpty()) {
            toast("没选到文件");
            return;
        }
        startUpload(uris);
    }

    private void startUpload(final List<Uri> uris) {
        final PcClient.Pc target = pc;
        if (target == null) {
            toast("还没找到电脑，确认两边在同一个热点/WiFi");
            return;
        }
        if (uploading) {
            toast("正在发送，稍等一下");
            return;
        }

        uploading = true;
        setUpText("准备发送 " + uris.size() + " 个…", ACCENT);

        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                int fail = 0;
                String lastError = null;
                final int total = uris.size();

                for (int i = 0; i < total; i++) {
                    Uri uri = uris.get(i);
                    final String name = PcClient.displayName(MainActivity.this, uri);
                    final String kind = PcClient.kindOf(MainActivity.this, uri, name);
                    final int index = i + 1;

                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setUpText("发送 " + index + "/" + total + "：" + name + " 0%", ACCENT);
                        }
                    });

                    try {
                        PcClient.upload(MainActivity.this, target, uri, name, kind,
                                new PcClient.Progress() {
                                    @Override
                                    public void onProgress(final int percent) {
                                        ui.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                setUpText("发送 " + index + "/" + total + "："
                                                        + name + " " + percent + "%", ACCENT);
                                            }
                                        });
                                    }
                                });
                        ok++;
                    } catch (Exception e) {
                        fail++;
                        lastError = e.getMessage();
                    }
                }

                final int okCount = ok;
                final int failCount = fail;
                final String error = lastError;

                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        uploading = false;
                        if (failCount == 0) {
                            setUpText("✓ 已发送 " + okCount + " 个到电脑", GREEN);
                        } else {
                            setUpText("成功 " + okCount + " 个，失败 " + failCount + " 个"
                                    + (error == null ? "" : "（" + error + "）"), RED);
                            pc = null;
                        }
                        refresh();
                    }
                });
            }
        }, "pc-send").start();
    }

    private void setUpText(String message, int color) {
        if (upText == null) return;
        if (message == null || message.length() == 0) {
            upText.setVisibility(View.GONE);
            return;
        }
        upText.setVisibility(View.VISIBLE);
        upText.setText(message);
        upText.setTextColor(color);
    }

    // ── 其他交互 ──────────────────────────────────────────

    private void openGallery() {
        Intent view = new Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        view.addCategory(Intent.CATEGORY_DEFAULT);
        try {
            startActivity(view);
            return;
        } catch (Exception ignored) {
        }

        try {
            startActivity(new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
            return;
        } catch (Exception ignored) {
        }

        toast("没找到相册应用，文件在 Pictures/BagDrop");
    }

    private void copyAddress() {
        String host = SinkService.ip;
        if (host == null || host.length() == 0) host = NetUtil.localIp();
        String url = "http://" + host + ":" + HttpSink.PORT;

        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("BagDrop", url));
                toast("已复制 " + url);
                return;
            }
        } catch (Exception ignored) {
        }
        toast(url);
    }

    private void requestBatteryWhitelist() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                    toast("已经在电池优化白名单里");
                    return;
                }
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                return;
            }
        } catch (Exception ignored) {
        }
        toast("系统设置 → 电池 → BagDrop → 不受限制");
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 11);
            }
        } else if (Build.VERSION.SDK_INT <= 28) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 12);
            }
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ── 小工具 ────────────────────────────────────────────

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String content, float size, int color) {
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(size);
        tv.setTextColor(color);
        return tv;
    }

    private LinearLayout card(int marginTopDp) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 18));
        c.setPadding(dp(17), dp(15), dp(17), dp(15));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(marginTopDp);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private View divider(int marginTopDp, int marginBottomDp) {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        lp.topMargin = dp(marginTopDp);
        lp.bottomMargin = dp(marginBottomDp);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView button(String label, boolean primary) {
        TextView tv = text(label, 13f, primary ? Color.WHITE : TEXT);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setClickable(true);
        tv.setFocusable(true);

        GradientDrawable bg = round(primary ? ACCENT : CARD2, 14);
        tv.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        return tv;
    }

    private TextView smallButton(String label) {
        TextView tv = text(label, 11.5f, TEXT);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        tv.setClickable(true);
        tv.setFocusable(true);

        GradientDrawable bg = round(CARD2, 10);
        tv.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null));
        return tv;
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 11 || requestCode == 12) {
            refresh();
        }
    }
}

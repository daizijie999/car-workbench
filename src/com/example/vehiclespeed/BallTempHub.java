package com.example.vehiclespeed;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * v3.153：主屏 / 副屏悬浮球车内·车外温度显示控制器。
 *
 * 设计（用户确认）：
 *  - 球径 56dp，圆内双行「内 23.5° / 外 18.0°」；数值 1 位小数，无效/未连接显示 "--"；
 *  - 触摸行为不变（点按开面板/拖动吸边/长按 600ms 关闭）；
 *  - 数据：HZ_INSIDE_TEMP + HZ_INSIDE_TEMP_VALID + HZ_OUTSIDE_TEMP，车外后备 ENV_OUTSIDE_TEMPERATURE；
 *  - 显示期间订阅 ON_CHANGE 推送实时刷新；无效或断连时每 30s 后台重读一次（正常时不轮询、不 IPC）。
 */
public final class BallTempHub {

    private BallTempHub() {
    }

    /** 每个悬浮球一个绑定目标（TextViews 由各自 WM 线程/上下文创建） */
    public static final class Target {
        public LinearLayout root;
        public TextView inside;
        public TextView outside;
    }

    private static final String OWNER = "balltemp";
    private static final long RETRY_MS = 30_000L;
    private static final long TICK_MS = 5_000L;

    private static final List<Target> targets = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private static volatile Double insideTemp;   // HZ_INSIDE_TEMP
    private static volatile Integer insideFlag;  // HZ_INSIDE_TEMP_VALID（1=有效 0=无效 null=未知）
    private static volatile Double outsideHz;    // HZ_OUTSIDE_TEMP
    private static volatile Double outsideStd;   // ENV_OUTSIDE_TEMPERATURE（后备）
    private static long lastAttemptMs;
    private static boolean tickerRunning;
    private static volatile boolean lastConn = true;
    private static String lastLogged = "";

    // ---------------- 视图构建 ----------------

    private static int px(float unit, float dp) {
        return Math.max(1, (int) (dp * unit + 0.5f));
    }

    private static TextView tempValue(Context c, float unit) {
        TextView tv = new TextView(c);
        tv.setText("--");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(unit, 10.5f));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFFFFFFFF);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private static LinearLayout tempRow(Context c, float unit, String label, TextView value) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setClickable(false);
        TextView lab = new TextView(c);
        lab.setText(label);
        lab.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(unit, 8.5f));
        lab.setTextColor(0xB3FFFFFF);
        lab.setIncludeFontPadding(false);
        lab.setSingleLine(true);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.rightMargin = px(unit, 1.5f);
        row.addView(lab, llp);
        row.addView(value, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /**
     * 构建圆内双行温度内容（不含背景；背景由调用方设置以保留各自描边色与按压反馈）。
     *
     * @param unit 1dp 对应像素（含副屏密度/缩放），与调用方 dp() 同口径
     */
    public static LinearLayout buildContent(Context c, float unit, Target t) {
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setClickable(false);
        root.setFocusable(false);

        t.root = root;
        t.inside = tempValue(c, unit);
        t.outside = tempValue(c, unit);
        root.addView(tempRow(c, unit, "内", t.inside), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View div = new View(c);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                px(unit, 28), Math.max(1, px(unit, 0.5f)));
        dlp.topMargin = px(unit, 1.5f);
        dlp.bottomMargin = px(unit, 1.5f);
        div.setLayoutParams(dlp);
        div.setBackgroundColor(0x33FFFFFF);
        root.addView(div);

        root.addView(tempRow(c, unit, "外", t.outside), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return root;
    }

    // ---------------- 注册 / 注销 ----------------

    /** 悬浮球建立后调用：登记目标、拉起订阅并异步读取初值 */
    public static void register(Context c, Target t) {
        if (t == null) {
            return;
        }
        boolean first;
        synchronized (targets) {
            if (!targets.contains(t)) {
                targets.add(t);
            }
            first = targets.size() == 1;
        }
        if (first) {
            if (c != null) {
                Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
                AppCore.subAdd(OWNER, BallTemp.SUB_PROPS);
                lastAttemptMs = 0;
                ensureTicker();
                refreshAsync(app);
            }
        }
        applyDisplay();
    }

    /** 悬浮球移除/销毁时调用：最后一个目标移除后停 ticker 并退订 */
    public static void unregister(Target t) {
        if (t == null) {
            return;
        }
        boolean empty;
        synchronized (targets) {
            targets.remove(t);
            empty = targets.isEmpty();
        }
        if (empty) {
            stopTicker();
            AppCore.subRemove(OWNER);
            insideTemp = null;
            insideFlag = null;
            outsideHz = null;
            outsideStd = null;
            lastAttemptMs = 0;
            lastLogged = "";
        }
    }

    // ---------------- 事件 / 读取 ----------------

    /** AppCore.eventCb 入口（任意线程）：只消化 4 个温度相关属性事件 */
    public static void onEvent(String json) {
        long prop = BallTemp.parseProp(json);
        if (prop != BallTemp.P_INSIDE && prop != BallTemp.P_INSIDE_VALID
                && prop != BallTemp.P_OUTSIDE && prop != BallTemp.P_OUTSIDE_STD) {
            return;
        }
        boolean any;
        synchronized (targets) {
            any = !targets.isEmpty();
        }
        if (!any) {
            return;
        }
        if (prop == BallTemp.P_INSIDE) {
            Double v = BallTemp.parseEventTemp(json);
            if (v != null) {
                insideTemp = v;
            }
        } else if (prop == BallTemp.P_INSIDE_VALID) {
            Integer f = BallTemp.parseEventInt(json);
            if (f != null) {
                insideFlag = f;
            }
        } else if (prop == BallTemp.P_OUTSIDE) {
            Double v = BallTemp.parseEventTemp(json);
            if (v != null) {
                outsideHz = v;
            }
        } else {
            Double v = BallTemp.parseEventTemp(json);
            if (v != null) {
                outsideStd = v;
            }
        }
        applyDisplay();
    }

    /** 后台读取初值/重试（引擎未连接时不记尝试时间，下个 tick 再试） */
    private static void refreshAsync(final Context c) {
        lastAttemptMs = System.currentTimeMillis();
        AppCore.exe.execute(() -> {
            final IVehicleBridge b = AppCore.bridge;
            if (b == null) {
                main.post(BallTempHub::applyDisplay);
                return;
            }
            try {
                Double v = BallTemp.parseRawTemp(b.getRawProp(BallTemp.P_INSIDE, 0));
                if (v != null) {
                    insideTemp = v;
                }
            } catch (Throwable ignore) {
            }
            try {
                Integer f = BallTemp.parseRawInt(b.getRawProp(BallTemp.P_INSIDE_VALID, 0));
                if (f != null) {
                    insideFlag = f;
                }
            } catch (Throwable ignore) {
            }
            Double hz = null;
            try {
                hz = BallTemp.parseRawTemp(b.getRawProp(BallTemp.P_OUTSIDE, 0));
                if (hz != null) {
                    outsideHz = hz;
                }
            } catch (Throwable ignore) {
            }
            if (hz == null || !BallTemp.validTemp(hz)) {
                // 车外温度主属性无效时才读标准后备属性
                try {
                    Double std = BallTemp.parseRawTemp(
                            b.getRawProp(BallTemp.P_OUTSIDE_STD, 0));
                    if (std != null) {
                        outsideStd = std;
                    }
                } catch (Throwable ignore) {
                }
            }
            main.post(BallTempHub::applyDisplay);
        });
    }

    private static boolean needsRead() {
        Double in = insideTemp;
        if (in == null || !BallTemp.acceptInside(insideFlag, in)) {
            return true;
        }
        Double oh = outsideHz;
        if (oh != null && BallTemp.validTemp(oh)) {
            return false;
        }
        Double os = outsideStd;
        return !(os != null && BallTemp.validTemp(os));
    }

    // ---------------- 展示与节拍 ----------------

    /** 主线程刷新所有悬浮球文本 */
    private static void applyDisplay() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(BallTempHub::applyDisplay);
            return;
        }
        List<Target> copy;
        synchronized (targets) {
            if (targets.isEmpty()) {
                return;
            }
            copy = new ArrayList<>(targets);
        }
        boolean conn = AppCore.bridge != null;
        String si = "--";
        String so = "--";
        if (conn) {
            Double in = insideTemp;
            if (in != null && BallTemp.acceptInside(insideFlag, in)) {
                si = BallTemp.fmt(in);
            }
            Double oh = outsideHz;
            double out = Double.NaN;
            if (oh != null && BallTemp.validTemp(oh)) {
                out = oh;
            } else {
                Double os = outsideStd;
                if (os != null && BallTemp.validTemp(os)) {
                    out = os;
                }
            }
            if (!Double.isNaN(out)) {
                so = BallTemp.fmt(out);
            }
        }
        String desc = "车内温度 " + ("--".equals(si) ? "暂无数据" : si)
                + "，车外温度 " + ("--".equals(so) ? "暂无数据" : so);
        for (Target t : copy) {
            if (t.inside != null) {
                t.inside.setText(si);
            }
            if (t.outside != null) {
                t.outside.setText(so);
            }
            if (t.root != null) {
                t.root.setContentDescription(desc);
            }
        }
        lastConn = conn;
        String key = si + "|" + so + "|" + conn;
        if (!key.equals(lastLogged)) {
            lastLogged = key;
            if (conn) {
                AppCore.log("悬浮球温度：内 " + si + " 外 " + so);
            }
        }
    }

    private static void ensureTicker() {
        if (tickerRunning) {
            return;
        }
        tickerRunning = true;
        main.removeCallbacks(TICK);
        main.postDelayed(TICK, TICK_MS);
    }

    private static void stopTicker() {
        tickerRunning = false;
        main.removeCallbacks(TICK);
    }

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            boolean empty;
            synchronized (targets) {
                empty = targets.isEmpty();
            }
            if (empty) {
                tickerRunning = false;
                return;
            }
            boolean conn = AppCore.bridge != null;
            if (!conn) {
                // 断连：丢弃旧缓存并立即显示 "--"；不发起 IPC
                if (lastConn) {
                    insideTemp = null;
                    insideFlag = null;
                    outsideHz = null;
                    outsideStd = null;
                }
                applyDisplay();
            } else {
                if (!lastConn) {
                    lastAttemptMs = 0; // 刚恢复连接：允许立即重读
                }
                if (lastConn != conn) {
                    applyDisplay();
                }
                if (needsRead()
                        && System.currentTimeMillis() - lastAttemptMs >= RETRY_MS) {
                    Context c = AppCore.ctx();
                    if (c != null) {
                        refreshAsync(c);
                    }
                }
            }
            main.postDelayed(this, TICK_MS);
        }
    };
}

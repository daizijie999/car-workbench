package com.example.vehiclespeed;

import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * v3.01 悬浮球：大屏快捷入口。
 * 球：36dp 半透明圆点，可拖动、松手吸边、位置记忆；长按 600ms 关闭悬浮球。
 * 面板：**视图树缓存**（v3.01）——建树只发生在「首次/改设置后」，之后每次点球
 *   只是 addView 摆出缓存树（微秒级），车机弱硬件零卡顿；动态部分：
 *   录像标签打开时 setText、工作流区打开后异步刷新（不挡显示）。
 *   ① 快捷动作：返回 / 退出当前应用（黑名单仲裁）/ 开始·停止录像
 *   ② 常用应用：root 引擎直启（am start，绕过后台启动限制）
 *   ③ 工作流：手动置顶规则直执行（不弹确认）
 * 全部 root 操作走 AppCore.execAdbOrEngine 双通道。依赖 SYSTEM_ALERT_WINDOW 权限。
 * v3.12 P3：球/面板全部 applicationContext 化——与 Activity 生死彻底解耦，
 *   recreate/系统销毁后球照常可用（录像开关等 UI 绑定功能由 liveActivity 守门）。
 */
public final class FloatBall {

    private FloatBall() {
    }

    static final String PREFS = "floatball";

    /** v3.00：球径（车机大屏 28dp 太小点不中）；v3.38：36→44dp 美化加大；v3.153：44→56dp 容纳双行温度 */
    static int BALL_DP(android.content.Context c) {
        return dp(c, 56);
    }

    static WindowManager wm;
    static View ball;
    static View scrim;
    static ViewGroup panel;
    static BallTempHub.Target ballTempTarget; // v3.153：球内温度文本绑定目标

    // ---------- 视图缓存（v3.01） ----------
    static LinearLayout cachedPanel;   // 缓存的整棵面板树（未挂到 WM 时也持有）
    static LinearLayout wfBox;         // 面板内工作流容器（动态刷新区）
    static TextView dispLabel;         // v3.39：全屏/分屏切换条目（状态在 QuickOps disp）
    static final java.util.ArrayList<Object[]> opCards = new java.util.ArrayList<>();
    // ---- v3.147 行车记录仪状态卡（点击悬浮球后矩形实时显示时长/段数/大小） ----
    static android.content.Context appCtx; // 面板与悬浮球统一 application context（防 Activity 泄漏）
    static LinearLayout recCard;
    static TextView recBadge, recTimer, recSecs, recSeg, recSize, recRate, recToggle, recDetail;
    static View recDot;
    static String recUiKey;
    static android.os.Handler recHandler;
    static final Runnable REC_TICK = new Runnable() {
        @Override
        public void run() {
            if (panel == null) {
                return;
            }
            updateRecCard();
            if (recHandler != null) {
                recHandler.postDelayed(this, 1000L);
            }
        }
    };
    // v3.38：车控卡片动态引用（{id, TextView}），开面板统一刷新文案/高亮
    static boolean dirty = true;       // 收藏等设置变更后置脏 → 下次开面板重建
    static int cachedW, cachedH;       // 缓存树预测量尺寸（落位计算用，免重复 measure）

    // ---------- 开关/记忆 ----------

    static boolean enabled(android.content.Context c) {
        return c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean("enabled", false);
    }

    static void setEnabled(android.content.Context c, boolean on) {
        c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", on).apply();
        if (on) {
            show(c);
        } else {
            dismissPanel();
            hideBall(c);
        }
    }

    /** App 启动恢复（onCreate 调用）。v3.12 P3：球/面板已 applicationContext 化，
     *  不捕获任何 Activity——recreate/系统销毁后球照常可用，无需换绑重建。 */
    public static void restore(android.content.Context c) {
        if (ball == null && enabled(c)) {
            show(c);
        }
    }

    // ---------- 收藏应用（应用管理页菜单写入） ----------

    static java.util.ArrayList<String> favs(android.content.Context c) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        String s = c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getString("favs", "");
        for (String p : s.split("\\|")) {
            if (!p.trim().isEmpty()) {
                out.add(p.trim());
            }
        }
        return out;
    }

    static boolean isFav(android.content.Context c, String pkg) {
        return favs(c).contains(pkg);
    }

    static void toggleFav(android.content.Context c, String pkg, String label) {
        java.util.ArrayList<String> l = favs(c);
        boolean had = l.contains(pkg);
        if (had) {
            l.remove(pkg);
        } else {
            if (l.size() >= 8) {
                AppCore.toast("最多固定 8 个应用");
                return;
            }
            l.add(pkg);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(l.get(i));
        }
        c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putString("favs", sb.toString()).apply();
        AppCore.toast(had ? "已从悬浮球移除「" + label + "」" : "已固定「" + label + "」到悬浮球");
        dirty = true; // v3.01：收藏变了 → 下次开面板重建缓存树
        dismissPanel();
    }

    // ---------- 球本体 ----------

    /** v3.02：物理屏真实尺寸（含系统保留区）——应用显示区只有 1568x1200，
     *  悬浮球要全屏可动必须以物理屏为夹紧基准 */
    static int[] realScreen(android.content.Context c) {
        android.graphics.Point p = new android.graphics.Point();
        ((WindowManager) c.getSystemService(android.content.Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealSize(p); // v3.12 P3：appContext 的 WM 照常读物理屏
        return new int[]{p.x, p.y};
    }

    static int dp(android.content.Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** v3.147：统一 application context（Activity 销毁/重建后面板与悬浮球不持有旧 Activity） */
    static android.content.Context appContext(android.content.Context c) {
        android.content.Context a = c == null ? null : c.getApplicationContext();
        if (a == null) {
            a = AppCore.ctx();
        }
        return a != null ? a : c;
    }

    static void show(android.content.Context c) {
        if (ball != null) {
            return;
        }
        c = appContext(c);
        appCtx = c;
        try {
            if (wm == null) {
                wm = (WindowManager) c.getSystemService(android.content.Context.WINDOW_SERVICE);
            }
            if (!android.provider.Settings.canDrawOverlays(c)) {
                AppCore.toast("无悬浮窗权限，请先在系统设置授予");
                return;
            }
            final int size = BALL_DP(c);
            // v3.153（用户确认方案 A）：白色圆心 → 56dp 圆内双行「内 23.5° / 外 18.0°」
            // 保留半透明深灰蓝底 + 青描边 + 按压变亮；触摸/拖动/吸边/长按逻辑不变
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(0xA622303B); // 半透明深灰蓝
            gd.setStroke(dp(c, 1), 0x8026C6DA); // 青描边（主题色）
            BallTempHub.Target bt = new BallTempHub.Target();
            LinearLayout v = BallTempHub.buildContent(c,
                    c.getResources().getDisplayMetrics().density, bt);
            v.setBackground(gd);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            int[] pos = loadPos(c);
            lp.x = pos[0];
            lp.y = pos[1];
            wm.addView(v, lp);
            ball = v;
            ballTempTarget = bt;
            BallTempHub.register(c, bt); // v3.153：订阅/读取车内·车外温度

            final android.content.Context fc = c;
            final WindowManager.LayoutParams flp = lp;
            final float[] downRaw = new float[2];
            final int[] startLp = new int[2];
            final boolean[] moved = new boolean[1];
            final Runnable[] hideRun = new Runnable[1];

            v.setOnTouchListener((vw, ev) -> {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        gd.setColor(0xCC38516B); // v3.38：按压变亮反馈
                        v.invalidate();
                        downRaw[0] = ev.getRawX();
                        downRaw[1] = ev.getRawY();
                        startLp[0] = flp.x;
                        startLp[1] = flp.y;
                        moved[0] = false;
                        hideRun[0] = () -> { // 长按 600ms：关闭悬浮球
                            if (!moved[0] && ball != null) {
                                setEnabled(fc, false);
                                AppCore.toast("悬浮球已关闭（应用管理页可重新开启）");
                            }
                        };
                        v.postDelayed(hideRun[0], 600);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dx = ev.getRawX() - downRaw[0];
                        float dy = ev.getRawY() - downRaw[1];
                        if (!moved[0]
                                && dx * dx + dy * dy > dp(fc, 12) * dp(fc, 12)) {
                            moved[0] = true;
                            v.removeCallbacks(hideRun[0]);
                        }
                        if (moved[0]) {
                            int[] rs = realScreen(fc);
                            int sw = rs[0], sh = rs[1];
                            flp.x = Math.max(0, Math.min(sw - size,
                                    startLp[0] + (int) dx));
                            flp.y = Math.max(0, Math.min(sh - size,
                                    startLp[1] + (int) dy));
                            try {
                                wm.updateViewLayout(v, flp);
                            } catch (Throwable ignore) {
                            }
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        gd.setColor(0xA622303B); // v3.38：恢复常态色
                        v.invalidate();
                        v.removeCallbacks(hideRun[0]);
                        if (!moved[0] && ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            togglePanel(fc); // 点按：开/关面板
                        } else if (moved[0]) {
                            int sw = realScreen(fc)[0];
                            flp.x = (flp.x + size / 2 < sw / 2) ? 0 : sw - size; // 吸边
                            try {
                                wm.updateViewLayout(v, flp);
                            } catch (Throwable ignore) {
                            }
                            savePos(fc, flp.x, flp.y);
                        }
                        return true;
                    default:
                        return false;
                }
            });
        } catch (Throwable t) {
            AppCore.toast("悬浮球创建失败: " + t.getMessage());
        }
    }

    static void hideBall(android.content.Context c) {
        if (ball != null) {
            try {
                wm.removeView(ball);
            } catch (Throwable ignore) {
            }
            ball = null;
        }
        if (ballTempTarget != null) {
            BallTempHub.unregister(ballTempTarget);
            ballTempTarget = null;
        }
    }

    static int[] loadPos(android.content.Context c) {
        int[] rs = realScreen(c);
        int sw = rs[0], sh = rs[1];
        int size = BALL_DP(c);
        String p = c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getString("pos", "");
        String[] xy = p.split(",");
        try {
            if (xy.length == 2) {
                return new int[]{Math.max(0, Math.min(sw - size, Integer.parseInt(xy[0]))),
                        Math.max(0, Math.min(sh - size, Integer.parseInt(xy[1])))};
            }
        } catch (Exception ignore) {
        }
        return new int[]{sw - size - dp(c, 4), sh / 2}; // 默认右缘中部
    }

    static void savePos(android.content.Context c, int x, int y) {
        c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putString("pos", x + "," + y).apply();
    }

    // ---------- 面板 ----------

    /** v3.07：缓存作废（切深浅色 recreate 后旧树闭包持有已销毁的 c，点条目即崩进程）。
     *  onCreate 路径调用——覆盖手动切主题 / 跟随系统自动切换 / 进程重启三种来源。 */
    static void invalidate() {
        dirty = true;
        cachedPanel = null;
        dismissPanel();
    }

    static void togglePanel(android.content.Context c) {
        if (panel != null) {
            dismissPanel();
            return;
        }
        openPanel(c);
    }

    static void dismissPanel() {
        stopRecTicker();
        if (panel != null) {
            try {
                wm.removeView(panel);
            } catch (Throwable ignore) {
            }
            panel = null; // 缓存树 cachedPanel 保留，下次直接复用
        }
        if (scrim != null) {
            try {
                wm.removeView(scrim);
            } catch (Throwable ignore) {
            }
            scrim = null;
        }
    }

    static void openPanel(android.content.Context c) {
        try {
            c = appContext(c);
            appCtx = c;
            if (wm == null) {
                wm = (WindowManager) c.getSystemService(android.content.Context.WINDOW_SERVICE);
            }
            if (!android.provider.Settings.canDrawOverlays(c)) {
                AppCore.toast("无悬浮窗权限，请先在系统设置授予");
                return;
            }
            // 全透明遮罩：点面板外任意处收起
            View sc = new View(c);
            sc.setBackgroundColor(0x00000000);
            WindowManager.LayoutParams slp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            sc.setOnTouchListener((v, ev) -> {
                dismissPanel();
                return true;
            });
            wm.addView(sc, slp);
            scrim = sc;

            // v3.01：脏了才重建树，否则复用缓存（点球瞬间只有 addView，零卡顿）
            LinearLayout box;
            int pw = dp(c, PANEL_W);
            if (cachedPanel == null || dirty) {
                box = buildPanelTree(c);
                cachedPanel = box;
                dirty = false;
            } else {
                box = cachedPanel;
            }
            refreshDynamic(c); // v3.38：开面板统一刷新动态文案/高亮（录像/行车记录/车控）
            // v3.38：固定宽面板——按确切宽度测量（网格行 weight 分布需要确切宽）
            box.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.UNSPECIFIED);
            cachedW = pw;
            cachedH = box.getMeasuredHeight();

            // 一步落位：用缓存尺寸直接算最终坐标（无挪位、无飞行动画）
            int[] pos = loadPos(c);
            int size = BALL_DP(c);
            int[] rs = realScreen(c);
            int sw = rs[0], sh = rs[1];
            boolean leftSide = pos[0] + size / 2 < sw / 2;
            WindowManager.LayoutParams plp = new WindowManager.LayoutParams(
                    pw, ViewGroup.LayoutParams.WRAP_CONTENT, // v3.38：固定宽面板
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            plp.gravity = Gravity.TOP | Gravity.START;
            plp.x = Math.min(leftSide ? pos[0] + size + dp(c, 6)
                    : Math.max(0, pos[0] - cachedW - dp(c, 6)), sw - cachedW);
            plp.y = Math.max(0, Math.min(sh - cachedH, pos[1] - dp(c, 8)));
            wm.addView(box, plp);
            panel = box;
            startRecTicker(); // v3.147：录制状态卡每秒刷新

            refreshWorkflows(c, box); // 工作流区异步刷新（不挡显示）
        } catch (Throwable t) {
            dismissPanel();
            AppCore.toast("面板打开失败: " + t.getMessage());
        }
    }

    /** v3.01：构建面板树（缓存树，只在缓存失效时调用）。
     *  v3.38：网格卡片版——固定宽 224dp，快捷/车控/工作流 2 列卡片、应用 4 列
     *  图标网格，分区分隔线 + 按压反馈；动态文案由 refreshDynamic 开面板时统一刷。 */
    static LinearLayout buildPanelTree(android.content.Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 18));
        bg.setColor(0xE61A1E24); // 深色玻璃（92% 不透明）
        bg.setStroke(dp(c, 1), 0x1FFFFFFF);
        box.setBackground(bg);
        box.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 8));
        opCards.clear();

        // ---- v3.147 ① 行车记录仪状态卡（矩形实时状态：时长/已录制秒数/段数/大小/码率/开关） ----
        recCard = buildRecCard(c);
        box.addView(recCard);

        // ---- ② 快捷动作区：2 列卡片（v3.39：去掉哨兵录制入口——哨兵起录请进哨兵页） ----
        addHeader(box, c, "快捷");
        LinearLayout row1 = gridRow(c);
        row1.addView(cell(c, "⬅ 返回", false, () -> {
            dismissPanel();
            AppCore.exe.execute(() -> AppCore.execAdbOrEngine("input keyevent 4"));
        }));
        row1.addView(cell(c, "✕ 退出应用", false, () -> {
            dismissPanel();
            exitCurrentApp(c);
        }));
        box.addView(row1);
        LinearLayout row2 = gridRow(c);
        // v3.39：全屏/分屏切换卡（QuickOps disp——状态/执行/记忆全在 QuickOps，
        // 与主页车控卡共用同一状态；车控区循环里已跳过 disp 防重复）
        dispLabel = cell(c, com.example.vehiclespeed.QuickOps.label(c, "disp"),
                com.example.vehiclespeed.QuickOps.active(c, "disp"), () -> {
                    dismissPanel();
                    com.example.vehiclespeed.QuickOps.toggle(AppCore.ctx(), "disp");
                });
        row2.addView(dispLabel);
        // v3.50/v3.147：关于入口 → 拉起主界面并落到「关于」页（修复后台点击不显示主界面）
        row2.addView(cell(c, "ℹ 关于", false, () -> {
            dismissPanel();
            openMainPage(c, "about");
        }));
        box.addView(row2);

        // ---- 车控区：2 列卡片（文本随状态，开启态青色高亮） ----
        boolean anyOp = false;
        LinearLayout opRow = null;
        for (String id : com.example.vehiclespeed.QuickOps.ids()) {
            final String fid = id;
            if (id.equals("disp")) {
                continue; // v3.39：disp 固定在快捷区第二排，防重复
            }
            if (!com.example.vehiclespeed.QuickOps.onBall(c, id)) {
                continue;
            }
            if (!anyOp) {
                addSep(box, c);
                addHeader(box, c, "车控");
                anyOp = true;
            }
            if (opRow == null || opRow.getChildCount() >= 2) {
                opRow = gridRow(c);
                box.addView(opRow);
            }
            TextView tv = cell(c, com.example.vehiclespeed.QuickOps.label(c, id),
                    com.example.vehiclespeed.QuickOps.active(c, id), () -> {
                        dismissPanel();
                        com.example.vehiclespeed.QuickOps.toggle(AppCore.ctx(), fid);
                    });
            opRow.addView(tv);
            opCards.add(new Object[]{id, tv});
        }

        // ---- ② 常用应用区：4 列图标网格（同步构建：仅建树时发生） ----
        java.util.ArrayList<Object[]> appRows = new java.util.ArrayList<>();
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            for (String pkg : favs(c)) {
                try {
                    android.content.pm.ApplicationInfo ai =
                            pm.getApplicationInfo(pkg, 0);
                    // v3.05：建树时预解析启动组件（resolve 是车机上最慢的一步）
                    android.content.Intent li = pm.getLaunchIntentForPackage(pkg);
                    String comp = li == null || li.getComponent() == null
                            ? "" : li.getComponent().flattenToString();
                    appRows.add(new Object[]{String.valueOf(
                            pm.getApplicationLabel(ai)),
                            pm.getApplicationIcon(pkg), pkg, comp});
                } catch (Throwable ignore) {
                    // 已卸载的收藏静默跳过
                }
            }
        } catch (Throwable ignore) {
        }
        if (!appRows.isEmpty()) {
            addSep(box, c);
            addHeader(box, c, "应用");
            LinearLayout arow = null;
            for (int i = 0; i < appRows.size(); i++) {
                Object[] o = appRows.get(i);
                if (i % 4 == 0) {
                    arow = gridRow(c);
                    box.addView(arow);
                }
                final String label = (String) o[0];
                final android.graphics.drawable.Drawable icon =
                        (android.graphics.drawable.Drawable) o[1];
                final String pkg = (String) o[2];
                final String comp = (String) o[3];
                arow.addView(appCell(c, icon, label, () -> {
                    dismissPanel();
                    launchViaRoot(c, pkg, label, comp); // root 直启（组件已预解析）
                }));
            }
        }

        // ---- ③ 工作流区（动态：openPanel 后异步刷新进 wfBox） ----
        wfBox = new LinearLayout(c);
        wfBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(wfBox);
        return box;
    }

    /** v3.01：工作流区异步刷新（每次开面板跑一次；置顶变化自动同步，不挡显示） */
    static void refreshWorkflows(android.content.Context c, LinearLayout box) {
        AppCore.exe.execute(() -> {
            java.util.ArrayList<RuleEngine.Rule> wfRows = new java.util.ArrayList<>();
            try {
                IVehicleBridge b = AppCore.bridge;
                if (b != null) {
                    String json = b.listRules();
                    if (json != null && !json.contains("\"error\"")) {
                        for (RuleEngine.Rule r : RuleEngine.parseRuleArray(json)) {
                            if (r.manual && r.pinned) {
                                wfRows.add(r);
                            }
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
            AppCore.ui.post(() -> {
                if (panel != box || wfBox == null) {
                    return;
                }
                wfBox.removeAllViews();
                if (!wfRows.isEmpty()) {
                    addHeader(wfBox, c, "工作流");
                    LinearLayout wrow = null;
                    for (int i = 0; i < wfRows.size(); i++) {
                        final RuleEngine.Rule r = wfRows.get(i);
                        if (i % 2 == 0) { // v3.38：2 列网格
                            wrow = gridRow(c);
                            wfBox.addView(wrow);
                        }
                        wrow.addView(cell(c, "▶ " + r.name, false, () -> {
                            dismissPanel();
                            runWorkflow(c, r); // 手动置顶规则直执行（不再弹确认框）
                        }));
                    }
                }
                // 行数变化 → 高度增长，原位重夹 y（无横移）
                try {
                    int sh = realScreen(c)[1];
                    WindowManager.LayoutParams lp2 =
                            (WindowManager.LayoutParams) box.getLayoutParams();
                    lp2.y = Math.max(0, Math.min(sh - box.getHeight(), lp2.y));
                    wm.updateViewLayout(box, lp2);
                } catch (Throwable ignore) {
                }
            });
        });
    }

    /** v2.99：悬浮球工作流直执行——手动置顶=点了就要用；结果反馈沿用确认框的正按钮解析 */
    static void runWorkflow(android.content.Context c, RuleEngine.Rule r) {
        if (!r.enabled) {
            AppCore.toast("规则「" + r.name + "」已禁用，先在工作流页启用");
            return;
        }
        AppCore.exe.execute(() -> {
            String res;
            try {
                IVehicleBridge b = AppCore.bridge;
                res = b == null ? null : b.triggerRule(r.name);
            } catch (Throwable t) {
                AppCore.ui.post(() -> AppCore.toast("✗ 执行失败: " + t.getMessage()));
                return;
            }
            final boolean ok = res != null && res.contains("\"ok\":true");
            final String msg;
            if (res != null && res.contains("\"timeout\":true")) {
                msg = "⏳ 已下发（含长延时，后台执行中）";
            } else if (res != null && res.contains("\"fails\":0")) {
                msg = "✓ 已执行「" + r.name + "」";
            } else if (ok) {
                msg = "⚠ 已执行，部分动作失败，详见引擎记录";
            } else {
                msg = "✗ " + (res == null ? "服务未连接"
                        : res.replaceAll("[{}\"]", " "));
            }
            AppCore.ui.post(() -> AppCore.toast(msg));
        });
    }

    /** v3.06：root 直启——monkey LAUNCHER 式 = 与桌面点击完全同语义，
     *  正确复用既有任务；v3.05 的 `am start -n` 会被 ROM 容器创建"野生任务"，
     *  导致之后每次进入都像重启（实测踩坑）。comp 仅用于冻结/无入口预判。 */
    static void launchViaRoot(android.content.Context c, String pkg, String label, String comp) {
        if (comp == null || comp.isEmpty()) {
            AppCore.toast("「" + label + "」无启动入口（可能已冻结）");
            return;
        }
        AppCore.exe.execute(() -> {
            String r = AppCore.execAdbOrEngine(
                    "monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
            final boolean ok = r != null && r.contains("Events injected: 1");
            AppCore.ui.post(() -> AppCore.toast(ok ? "已启动「" + label + "」"
                    : "启动失败: " + (r == null ? "通道不可用"
                    : r.replaceAll("[{}\"]", " ").trim())));
        });
    }

    static void exitCurrentApp(android.content.Context c) {
        // v3.05：单条 shell 命令链一次往返——dumpsys 收集候选→黑名单过滤→force-stop
        //（旧实现两次 dumpsys+两次往返+ui 中转，车机上感知 1~3 秒）
        AppCore.exe.execute(() -> {
            String cmd = "P=$( (dumpsys window | grep -oE 'u0 [a-zA-Z0-9._]+/';"
                    + " dumpsys activity activities | grep -oE 'u0 [a-zA-Z0-9._]+/')"
                    + " | sed 's|u0 ||; s|/$||'"
                    + " | grep -ivE 'systemui|multiwindow|splitscreenmanager|launcher"
                    + "|inputmethod|\\.home|"
                    + c.getPackageName() + "'"
                    + " | head -1);"
                    + " if [ -n \"$P\" ]; then am force-stop $P; echo EXIT:$P;"
                    + " else echo EXIT:NONE; fi";
            String r = AppCore.execAdbOrEngine(cmd);
            String p = null;
            if (r != null && r.contains("EXIT:NONE")) {
                p = "";
            } else if (r != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("EXIT:([\\w.]+)").matcher(r);
                if (m.find()) {
                    p = m.group(1);
                }
            }
            final String fP = p;
            AppCore.ui.post(() -> {
                if (fP == null) {
                    AppCore.toast("未识别到前台应用（通道异常）");
                } else if (fP.isEmpty()) {
                    AppCore.toast("当前在桌面/系统界面，无可退出的应用");
                } else {
                    AppCore.toast("已退出 " + fP);
                }
            });
        });
    }

    // ---------- 面板控件（v3.38 网格卡片版） ----------

    /** v3.38：面板固定宽（dp）——分区网格布局的基准宽度；v3.147 状态卡加宽 224→252 */
    static final int PANEL_W = 252;

    /** v3.38：卡片背景（常态色可变 + 按压变亮反馈） */
    static android.graphics.drawable.StateListDrawable cardBg(
            android.content.Context c, int normal) {
        GradientDrawable n = new GradientDrawable();
        n.setCornerRadius(dp(c, 10));
        n.setColor(normal);
        GradientDrawable pr = new GradientDrawable();
        pr.setCornerRadius(dp(c, 10));
        pr.setColor(0x38FFFFFF);
        android.graphics.drawable.StateListDrawable sld =
                new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pr);
        sld.addState(new int[]{}, n);
        return sld;
    }

    /** v3.38：网格行（2 列卡 / 4 刑图标均由 weight 均分行宽） */
    static LinearLayout gridRow(android.content.Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    /** v3.38：2 列动作卡——文本居中，active 时青色文字 + 青底高亮，带按压反馈 */
    static TextView cell(android.content.Context c, String label, boolean active,
                         Runnable action) {
        TextView tv = new TextView(c);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(active ? 0xFF26C6DA : 0xFFEEEEEE);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setPadding(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 10));
        tv.setBackground(cardBg(c, active ? 0x2626C6DA : 0x14FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(c, 3);
        lp.rightMargin = dp(c, 3);
        lp.topMargin = dp(c, 3);
        lp.bottomMargin = dp(c, 3);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> action.run());
        return tv;
    }

    /** v3.38：应用区图标卡——34dp 图标 + 9sp 名字（超长截断），带按压反馈 */
    static LinearLayout appCell(android.content.Context c,
                                android.graphics.drawable.Drawable icon, String label,
                                Runnable action) {
        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(c, 2), dp(c, 8), dp(c, 2), dp(c, 6));
        cell.setBackground(cardBg(c, 0x14FFFFFF));
        ImageView iv = new ImageView(c);
        iv.setImageDrawable(icon);
        cell.addView(iv, new LinearLayout.LayoutParams(dp(c, 34), dp(c, 34)));
        TextView tv = new TextView(c);
        tv.setText(label);
        tv.setTextSize(9);
        tv.setTextColor(0xFFCCCCCC);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setPadding(dp(c, 2), dp(c, 4), dp(c, 2), 0);
        cell.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(c, 3);
        lp.rightMargin = dp(c, 3);
        lp.topMargin = dp(c, 3);
        lp.bottomMargin = dp(c, 3);
        cell.setLayoutParams(lp);
        cell.setOnClickListener(v -> action.run());
        return cell;
    }

    /** v3.38：分区标题——青色小圆点 + 10sp 灰字 */
    static void addHeader(LinearLayout box, android.content.Context c, String text) {
        LinearLayout h = new LinearLayout(c);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 4));
        View dot = new View(c);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(0xFF26C6DA);
        dot.setBackground(dg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                dp(c, 5), dp(c, 5));
        dlp.rightMargin = dp(c, 6);
        h.addView(dot, dlp);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setTextColor(0x99FFFFFF);
        h.addView(tv);
        box.addView(h);
    }

    /** v3.38：分区分隔线 */
    static void addSep(LinearLayout box, android.content.Context c) {
        View sep = new View(c);
        sep.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
        lp.leftMargin = dp(c, 4);
        lp.rightMargin = dp(c, 4);
        lp.topMargin = dp(c, 5);
        lp.bottomMargin = dp(c, 5);
        box.addView(sep, lp);
    }

    /** v3.38：开面板统一刷新动态文案与高亮。v3.39：去哨兵录像条目，+disp 切换卡。
     *  v3.147：+行车记录仪状态卡实时刷新。 */
    static void refreshDynamic(android.content.Context c) {
        updateRecCard();
        if (dispLabel != null) {
            boolean act = com.example.vehiclespeed.QuickOps.active(c, "disp");
            dispLabel.setText(com.example.vehiclespeed.QuickOps.label(c, "disp"));
            dispLabel.setTextColor(act ? 0xFF26C6DA : 0xFFEEEEEE);
            dispLabel.setBackground(cardBg(c, act ? 0x2626C6DA : 0x14FFFFFF));
        }
        for (Object[] o : opCards) {
            String id = (String) o[0];
            TextView tv = (TextView) o[1];
            boolean act = com.example.vehiclespeed.QuickOps.active(c, id);
            tv.setText(com.example.vehiclespeed.QuickOps.label(c, id));
            tv.setTextColor(act ? 0xFF26C6DA : 0xFFEEEEEE);
            tv.setBackground(cardBg(c, act ? 0x2626C6DA : 0x14FFFFFF));
        }
    }

    // ================= v3.147 行车记录仪状态卡（矩形）+ 拉起主界面 =================

    /** 状态卡：圆角矩形 + 录制高亮描边 + 大计时 + 三格指标（段数/大小/码率）+ 开关/详情 */
    static LinearLayout buildRecCard(android.content.Context c) {
        recUiKey = null;
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        recDot = new View(c);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8));
        dlp.rightMargin = dp(c, 6);
        head.addView(recDot, dlp);
        TextView title = new TextView(c);
        title.setText("行车记录仪");
        title.setTextSize(11);
        title.setTextColor(0xB3FFFFFF);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        recBadge = new TextView(c);
        recBadge.setText("待机");
        recBadge.setTextSize(11);
        recBadge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        recBadge.setTextColor(0xFF9AA4B2);
        head.addView(recBadge);
        card.addView(head);

        recTimer = new TextView(c);
        recTimer.setText("00:00:00");
        recTimer.setTextSize(26);
        recTimer.setTypeface(android.graphics.Typeface.MONOSPACE,
                android.graphics.Typeface.BOLD);
        recTimer.setTextColor(0xFFF5F7FA);
        recTimer.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(c, 6);
        card.addView(recTimer, tlp);

        recSecs = new TextView(c);
        recSecs.setText("已录制 0 秒");
        recSecs.setTextSize(10);
        recSecs.setTextColor(0x99FFFFFF);
        card.addView(recSecs);

        LinearLayout stats = new LinearLayout(c);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        recSeg = statCell(c, stats, "段数");
        recSize = statCell(c, stats, "大小");
        recRate = statCell(c, stats, "码率");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(c, 8);
        card.addView(stats, slp);

        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        recToggle = pill(c, "● 开始录制", 0xFF26C6DA, 0xFF0A1418);
        recToggle.setOnClickListener(v -> {
            dismissPanel();
            DashcamPage.toggle(AppCore.ctx() != null ? AppCore.ctx() : c);
        });
        recDetail = pill(c, "记录仪详情", 0x22FFFFFF, 0xFFEEEEEE);
        recDetail.setOnClickListener(v -> {
            dismissPanel();
            openMainPage(c, "dashcam");
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(c, 34), 1f);
        lp1.rightMargin = dp(c, 4);
        btns.addView(recToggle, lp1);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(c, 34), 1f);
        lp2.leftMargin = dp(c, 4);
        btns.addView(recDetail, lp2);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(c, 8);
        card.addView(btns, blp);
        return card;
    }

    /** 状态卡指标格：值（返回给调用方刷新）+ 标签 */
    static TextView statCell(android.content.Context c, LinearLayout row, String label) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 8));
        bg.setColor(0x14FFFFFF);
        col.setBackground(bg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) {
            clp.leftMargin = dp(c, 4);
        }
        TextView val = new TextView(c);
        val.setText("-");
        val.setTextSize(12);
        val.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        val.setTextColor(0xFFF5F7FA);
        val.setGravity(Gravity.CENTER);
        val.setSingleLine(true);
        val.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(val);
        TextView lab = new TextView(c);
        lab.setText(label);
        lab.setTextSize(9);
        lab.setTextColor(0x99FFFFFF);
        lab.setGravity(Gravity.CENTER);
        col.addView(lab);
        row.addView(col, clp);
        return val;
    }

    static TextView pill(android.content.Context c, String text, int bgColor, int fgColor) {
        TextView tv = new TextView(c);
        tv.setTextSize(12);
        tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        stylePill(tv, text, bgColor, fgColor);
        return tv;
    }

    static void stylePill(TextView tv, String text, int bgColor, int fgColor) {
        tv.setText(text);
        tv.setTextColor(fgColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(tv.getContext(), 9));
        bg.setColor(bgColor);
        tv.setBackground(bg);
    }

    /** 每秒刷新状态卡：时长/已录制秒数/段数/大小/码率 + 状态徽标/描边/按钮文案 */
    static void updateRecCard() {
        if (recCard == null || recTimer == null) {
            return;
        }
        android.content.Context c = appCtx != null ? appCtx : AppCore.ctx();
        if (c == null) {
            return;
        }
        QuadRecorder qr = AppCore.quadRec;
        boolean dc = DashcamPage.dcActive;
        boolean rec = dc && qr != null && qr.isRecording();
        boolean sentryQuad = !dc && qr != null && qr.isRecording();
        boolean sentrySingle = !dc && !sentryQuad && AppCore.countRecording() > 0;
        boolean occupied = sentryQuad || sentrySingle;
        long ms;
        int segs;
        long bytes;
        String badge;
        int accent;
        boolean stopLabel;
        boolean canToggle;
        if (rec) {
            ms = DashcamPage.elapsedMs();
            segs = DashcamPage.dcSegCount;
            bytes = DashcamPage.runBytes();
            badge = "● 录制中";
            accent = 0xFF34C759;
            stopLabel = true;
            canToggle = true;
        } else if (dc) {
            ms = 0L;
            segs = DashcamPage.dcSegCount;
            bytes = DashcamPage.runBytes();
            badge = "● 启动中…";
            accent = 0xFFFFB020;
            stopLabel = true;
            canToggle = true;
        } else if (occupied) {
            ms = 0L;
            segs = 0;
            bytes = 0L;
            badge = sentryQuad ? "哨兵四向录制中" : "哨兵录制中";
            accent = 0xFF26C6DA;
            stopLabel = false;
            canToggle = false;
        } else {
            boolean hasLast = DashcamPage.dcLastElapsedMs > 0
                    || DashcamPage.dcLastBytes > 0 || DashcamPage.dcLastSegs > 0;
            ms = hasLast ? DashcamPage.dcLastElapsedMs : 0L;
            segs = hasLast ? DashcamPage.dcLastSegs : 0;
            bytes = hasLast ? DashcamPage.dcLastBytes : 0L;
            badge = hasLast ? "已停止" : "待机";
            accent = 0xFF8A94A6;
            stopLabel = false;
            canToggle = true;
        }
        recTimer.setText(RecFormat.hms(ms));
        String secLine = "已录制 " + RecFormat.seconds(ms) + " 秒";
        if (occupied) {
            secLine += sentryQuad ? "（相机被哨兵四向占用）" : "（相机被哨兵单路占用）";
        }
        recSecs.setText(secLine);
        recSeg.setText(segs + " 段");
        recSize.setText(occupied ? "-" : RecFormat.size(bytes));
        int bit = (dc && DashcamPage.lastDcMbps > 0 ? DashcamPage.lastDcMbps
                : SentryPrefs.quadBitMbps(c));
        recRate.setText(bit + " Mbps");

        String key = badge + "|" + stopLabel + "|" + canToggle;
        if (!key.equals(recUiKey)) {
            recUiKey = key;
            recBadge.setText(badge);
            recBadge.setTextColor(accent);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(accent);
            recDot.setBackground(dot);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(c, 14));
            bg.setColor(rec ? 0xE60E2118 : 0xE612161C);
            bg.setStroke(dp(c, 1), rec ? 0x9934C759
                    : (dc || occupied) ? 0x6626C6DA : 0x33FFFFFF);
            recCard.setBackground(bg);
            if (canToggle) {
                stylePill(recToggle, stopLabel ? "■ 停止录制" : "● 开始录制",
                        stopLabel ? 0xFFE5484D : 0xFF26C6DA,
                        stopLabel ? 0xFFFFFFFF : 0xFF0A1418);
            } else {
                stylePill(recToggle, "哨兵占用中", 0x22FFFFFF, 0x88FFFFFF);
            }
            recToggle.setEnabled(canToggle);
            recToggle.setAlpha(canToggle ? 1f : 0.55f);
        }
    }

    static void startRecTicker() {
        if (recHandler == null) {
            recHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        }
        recHandler.removeCallbacks(REC_TICK);
        recHandler.postDelayed(REC_TICK, 1000L);
    }

    static void stopRecTicker() {
        if (recHandler != null) {
            recHandler.removeCallbacks(REC_TICK);
        }
    }

    /**
     * v3.147：从悬浮窗拉起主界面并落到指定页（about/dashcam…）。
     * 修复原「关于」只在 liveActivity 存活时后台切页、无 Activity 只 toast 的问题：
     * 直接 startActivity(NEW_TASK|SINGLE_TOP) 交给 singleTask 主界面 → onNewIntent 消费 open_page；
     * 极端 ROM 拦截后台启动时回落 root `am start` 兜底。
     */
    static void openMainPage(android.content.Context c, String page) {
        android.content.Context ctx = appContext(c);
        try {
            android.content.Intent i = new android.content.Intent(ctx, MainActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (page != null && !page.isEmpty()) {
                i.putExtra("open_page", page);
            }
            ctx.startActivity(i);
        } catch (Throwable t) {
            final String pg = page == null ? "" : page;
            AppCore.exe.execute(() -> AppCore.execAdbOrEngine(
                    "am start -n " + ctx.getPackageName() + "/.MainActivity"
                            + (pg.isEmpty() ? "" : " --es open_page " + pg)));
        }
    }
}

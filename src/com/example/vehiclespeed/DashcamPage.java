package com.example.vehiclespeed;

import java.io.File;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/**
 * v3.27 行车记录仪页：独立于哨兵的四向连续录制（行车场景）。
 *
 * 定位与边界：
 * - 引擎复用 QuadRecorder（AppCore.quadRec 单槽，与哨兵四向互斥，不能同时录）
 * - 比例固定 16:9（盲区同款裁切，鱼眼黑角全消）；档位复用 quad_res（省/标/高），
 *   码率复用 quad_bit_mbps（与哨兵页共享设置）
 * - 纯手动开关：无开机自启、无布防/锁车触发、无移动/振动检测（引擎侧 motionCb=null）
 * - 分段时长独立设置（dc_seg_min，默认 3 分钟）
 * - 存储：<存储根>/Dashcam/<时间戳>/dc.mp4，与 Sentry/ 平级；滚动清理规则复用
 * - 保活：SentryService 前台服务（通知文案按模式区分）；心跳监控防断流
 * - 盲区借帧：起录时若盲区窗开着 → BlindPage.requestBorrowFrame() 切借帧模式
 */
public final class DashcamPage {

    private DashcamPage() {
    }

    static TextView tvDcStatus, tvDcHint;
    static Button btnDcMaster;
    static Button btnDcGearLink; // v3.46：档位联动开关（非P开录 · P停录）
    static Button btnDcPStop;    // v3.56：P档自动停录开关（手动录制 · 回P自动结束，与联动互斥）
    static android.widget.Spinner spDcSeg, spDcTier;

    static volatile boolean dcActive;      // 引擎归属标记（行车记录仪 vs 哨兵）
    static boolean dcStartPending;         // 起录保险窗口期防双击
    static HeartbeatMonitor dcHeartbeat;
    static Runnable sDcSegTask;
    static Runnable sDcTick;
    static int lastDcMbps;                 // 断流自愈重启时复用
    static long dcStartTs;                 // 本轮录制起始（uptime，算时长用）
    static int dcSegCount;                 // 当前分段号
    static final RecoveryPolicy dcRecovery = new RecoveryPolicy(); // v3.144 失败自愈受限策略
    static long dcStartMono;               // 本轮启动时刻（uptime，判启动失败）
    static long dcNoCamSince;              // v3.149：录制中摄像头全部断流起始（uptime），防黑屏空录
    // v3.147：本轮首次会话目录名（悬浮窗统计本轮总大小）+ 停止后保留末次状态供悬浮窗展示
    static String dcFirstSession;
    static long dcLastElapsedMs, dcLastBytes;
    static int dcLastSegs;
    // ---- v3.150：录像缺失台账 + 存储写入探测 ----
    static long dcAttemptWall;             // 本轮起录尝试开始（wall ms），缺失区间起点候选
    static long dcGapAnchor;               // 未闭合缺失区间起点（wall ms；0=无）
    static String dcGapReason;             // 未闭合缺失原因（用户可读）
    static long dcNoCamWall;               // 摄像头断流开始（wall ms）
    static long dcSegWallStart;            // 当前段开始（wall ms），分段写入失败时定位缺失
    static volatile int dcStartSeq;        // 起录令牌：停止/新起录会使旧探测回调失效

    static boolean isOn() {
        return dcActive;
    }

    // ---------------- 页面 ----------------

    static void init(MainActivity act) {
        tvDcStatus = (TextView) act.findViewById(R.id.tvDcStatus);
        tvDcHint = (TextView) act.findViewById(R.id.tvDcHint);
        btnDcMaster = (Button) act.findViewById(R.id.btnDcMaster);
        btnDcGearLink = (Button) act.findViewById(R.id.btnDcGearLink); // v3.46
        btnDcPStop = (Button) act.findViewById(R.id.btnDcPStop); // v3.56
        spDcSeg = (android.widget.Spinner) act.findViewById(R.id.spDcSeg);
        spDcTier = (android.widget.Spinner) act.findViewById(R.id.spDcTier);
        btnDcMaster.setOnClickListener(v -> toggle(act));
        btnDcGearLink.setOnClickListener(v -> { // v3.46：档位联动开关
            GearLink.setEnabled(act, !GearLink.isEnabled());
            applyGearLinkBtn();
            applyPStopBtn(); // v3.56：互斥联动后同步刷新另一开关
        });
        btnDcPStop.setOnClickListener(v -> { // v3.56：P档自动停录开关
            DcPStop.setEnabled(act, !DcPStop.isEnabled());
            applyPStopBtn();
            applyGearLinkBtn(); // 互斥联动后同步刷新另一开关
        });

        // 分段时长（独立于哨兵）
        final String[] segItems = {"分段：1 分钟", "分段：3 分钟", "分段：5 分钟", "分段：10 分钟"};
        final int[] segVals = {1, 3, 5, 10};
        android.widget.ArrayAdapter<String> segAd = new android.widget.ArrayAdapter<>(act,
                android.R.layout.simple_spinner_item, segItems);
        segAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spDcSeg.setAdapter(segAd);
        int cur = SentryPrefs.dcSegMinutes(act);
        for (int i = 0; i < segVals.length; i++) {
            if (segVals[i] == cur) {
                spDcSeg.setSelection(i, false);
                break;
            }
        }
        spDcSeg.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                SentryPrefs.setDcSegMinutes(act, segVals[pos]);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });

        // 档位（与哨兵共用 quad_res；比例固定 16:9 不暴露选项）
        final String[] tierItems = {"档位：省（低存储）", "档位：标（默认）", "档位：高（1:1 零损）"};
        android.widget.ArrayAdapter<String> tierAd = new android.widget.ArrayAdapter<>(act,
                android.R.layout.simple_spinner_item, tierItems);
        tierAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spDcTier.setAdapter(tierAd);
        spDcTier.setSelection(SentryPrefs.quadRes(act), false);
        spDcTier.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                SentryPrefs.setQuadRes(act, pos);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        StorageLimitUi.bindDashcam(act); // v3.144 记录仪独立存储上限
        refresh(act);
    }

    /** v3.46：档位联动按钮文案（recreate 后 init 幂等重读静态开关状态） */
    private static void applyGearLinkBtn() {
        if (btnDcGearLink == null) {
            return;
        }
        boolean on = GearLink.isEnabled();
        btnDcGearLink.setText(on
                ? "档位联动：开（非P开录 · P停录）" : "档位联动：关（非P开录 · P停录）");
        btnDcGearLink.setTextColor(on ? 0xFF26C6DA
                : tvDcStatus != null ? tvDcStatus.getCurrentTextColor() : 0xFFCCCCCC);
    }

    /** v3.56：P档自动停录按钮文案（recreate 后 init 幂等重读静态开关状态） */
    private static void applyPStopBtn() {
        if (btnDcPStop == null) {
            return;
        }
        boolean on = DcPStop.isEnabled();
        btnDcPStop.setText(on
                ? "P档自动停录：开（手动录制 · 回P自动结束）"
                : "P档自动停录：关（手动录制 · 回P自动结束）");
        btnDcPStop.setTextColor(on ? 0xFF26C6DA
                : tvDcStatus != null ? tvDcStatus.getCurrentTextColor() : 0xFFCCCCCC);
    }

    /** 进页/状态变化刷新（幂等；引擎状态权威在 AppCore/dcActive） */
    static void refresh(MainActivity act) {
        if (tvDcStatus == null) {
            return;
        }
        applyGearLinkBtn(); // v3.46：联动按钮状态随刷新
        applyPStopBtn(); // v3.56：P档自动停录按钮状态随刷新
        // v3.40：档位双向联动——与哨兵页共用 quad_res 键，进页时同步显示
        //（先比对再设，防 onItemSelected 回写循环）
        if (spDcTier != null) {
            int pos = SentryPrefs.quadRes(act);
            if (spDcTier.getSelectedItemPosition() != pos) {
                spDcTier.setSelection(pos, false);
            }
        }
        QuadRecorder r = AppCore.quadRec;
        boolean rec = dcActive && r != null && r.isRecording();
        btnDcMaster.setText(rec ? "■ 停止录制" : "● 开始录制");
        if (!dcActive) {
            tvDcStatus.setText(rec ? "● 四向录制中（哨兵）" : "行车记录仪待机");
            return;
        }
        tvDcStatus.setText(rec ? "● 录制中（" + elapsedStr() + " · 第 " + dcSegCount + " 段）"
                : "引擎启动中…");
    }

    static String elapsedStr() {
        if (dcStartTs <= 0) {
            return "00:00";
        }
        long s = (android.os.SystemClock.uptimeMillis() - dcStartTs) / 1000;
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    /** v3.147：本轮已录制毫秒（未起录返回 0；悬浮窗状态卡计时用） */
    static long elapsedMs() {
        if (dcStartTs <= 0) {
            return 0L;
        }
        return Math.max(0L, android.os.SystemClock.uptimeMillis() - dcStartTs);
    }

    /** v3.147：本轮录制已写入总字节（按本轮首个会话目录起统计全部同级分段目录） */
    static long runBytes() {
        File root = AppCore.sessionDir != null ? AppCore.sessionDir.getParentFile() : null;
        try {
            return RecFormat.sessionBytes(root, dcFirstSession);
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    // ---------------- 开关 ----------------

    /** 开/关（悬浮球与页面共用；Context 化，无 Activity 也能停）
     *  v3.147 修复：仅 dcActive（本轮记录仪）时走 stopEngine；哨兵四向/单路占用时交给 start() 守卫提示，
     *  不再把哨兵的 quadRec 误当记录仪停掉。 */
    static void toggle(android.content.Context c) {
        if (dcActive) {
            stopEngine(c);
            return;
        }
        start(c);
    }

    static void start(android.content.Context c) {
        if (dcStartPending) {
            return;
        }
        if (c.checkSelfPermission("android.permission.CAMERA")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            AppCore.toast("请先授予摄像头权限");
            return;
        }
        if (AppCore.quadRec != null && AppCore.quadRec.isRecording()) {
            AppCore.toast(DashcamPage.dcActive
                    ? "行车记录仪已在录制中" : "哨兵四向录制中，请先停止");
            return;
        }
        if (AppCore.countRecording() > 0) {
            AppCore.toast("单路录制中，请先停止全部录制");
            return;
        }
        dcRecovery.reset(); // 新一次启动意图，重置连续失败计数
        dcStartPending = true;
        // v3.151：不再每次手动起录都测速——按卷缓存 24h 复用；仅首次/换盘/过期/失败自愈时重测
        SentryCore.ensureUidUnlockThen(c, () -> startEngine(c));
    }

    private static final String PROBE_PREFS = "rec_probe_cache";

    /**
     * v3.151：存储探测缓存（按卷指纹持久化，24h 内复用，不再每次起录写探针）。
     * force=true 忽略缓存强制重测（失败自愈时识别 U 盘劣化；probe 失败结果不缓存）。
     */
    static synchronized StorageProbe.Result probeCached(android.content.Context c,
                                                         File dcRoot, boolean force) {
        String key = StorageProbe.cacheKey(dcRoot);
        if (!force && c != null) {
            try {
                String v = c.getSharedPreferences(PROBE_PREFS,
                        android.content.Context.MODE_PRIVATE).getString(key, null);
                StorageProbe.Result hit = StorageProbe.decodeCache(v, dcRoot,
                        System.currentTimeMillis(), StorageProbe.CACHE_TTL_MS);
                if (hit != null) {
                    return hit;
                }
            } catch (Throwable ignore) {
            }
        }
        StorageProbe.Result r = StorageProbe.probe(dcRoot, StorageProbe.PROBE_BYTES);
        if (r.ok && c != null) {
            try {
                c.getSharedPreferences(PROBE_PREFS, android.content.Context.MODE_PRIVATE)
                        .edit().putString(key, StorageProbe.encodeCache(dcRoot,
                                System.currentTimeMillis(), r)).apply();
            } catch (Throwable ignore) {
            }
        }
        return r;
    }

    /** 启动引擎（手动起录：优先用缓存测速结果，过期/换盘才重新写探针） */
    static void startEngine(final android.content.Context act) {
        startEngine(act, false);
    }

    /**
     * 启动引擎（异步：后台取存储探测结果 → 主线程按结果决定档位/是否回落本机）。
     * forceProbe=true：忽略缓存重新测速（仅供录制失败自愈时调用）。
     */
    static void startEngine(final android.content.Context act, final boolean forceProbe) {
        final android.content.Context app = act.getApplicationContext() != null
                ? act.getApplicationContext() : act;
        final int seq = ++dcStartSeq;
        AppCore.exe.execute(() -> {
            StorageProbe.Result pr;
            try {
                SentryStorage.Dir d = SentryStorage.pickDir(app, SentryPrefs.saveDir(app));
                if (d == null || d.label.startsWith("⚠")) {
                    pr = null;
                } else {
                    pr = probeCached(app, SentryStorage.dashcamRoot(d.dir), forceProbe);
                }
            } catch (Throwable t) {
                pr = new StorageProbe.Result(false, 0, 0, "探测异常:" + t.getMessage());
            }
            final StorageProbe.Result fpr = pr;
            AppCore.ui.post(() -> {
                if (seq != dcStartSeq) {
                    return; // 探测期间被停止/重开：丢弃过期回调
                }
                startEngineNow(app, fpr);
            });
        });
    }

    /** 启动引擎（主线程；fpr 为存储探测结果，可空） */
    static void startEngineNow(android.content.Context act, StorageProbe.Result fpr) {
        dcStartPending = false;
        SentryStorage.Dir d = SentryStorage.pickDir(act, SentryPrefs.saveDir(act));
        if (d.label.startsWith("⚠")) {
            AppCore.toast(d.label);
            return;
        }
        boolean isLocal = !d.label.startsWith("U盘");
        int userTier = SentryPrefs.quadRes(act);
        int userMbps = SentryPrefs.quadBitMbps(act);
        StorageProbe.Decision dec = StorageProbe.decide(fpr, userTier, userMbps, isLocal);
        File root = d.dir;
        if (dec.action == StorageProbe.Action.FALLBACK_LOCAL) {
            File localRoot = SentryStorage.localSentryRoot(act);
            if (localRoot != null) {
                root = localRoot; // 仅本次回落，不改用户持久化的保存位置
                AppCore.log("[行车记录仪] " + dec.note);
                AppCore.toast(dec.note);
            }
        } else if (dec.action == StorageProbe.Action.DEGRADE) {
            AppCore.log("[行车记录仪] " + dec.note);
            AppCore.toast(dec.note);
        } else if (fpr != null) {
            AppCore.log("[行车记录仪] 存储写入探测：" + fpr
                    + (isLocal ? "（本机）" : "（U盘）"));
        }
        File dcRoot = SentryStorage.dashcamRoot(root);
        String cleaned = SentryStorage.enforceLimit(dcRoot, SentryPrefs.dashcamLimitMb(act), null); // v3.144 记录仪独立上限
        if (cleaned != null) {
            AppCore.log("记录仪P6 " + cleaned);
        }
        // v3.149：清理历史残留 .part 与 0 字节成片（旧版本/拔盘/崩溃遗留），避免 U 盘垃圾文件堆积
        int[] junk = RecordFileGuard.cleanupTree(dcRoot, null,
                System.currentTimeMillis(), RecordFileGuard.STALE_PART_MS);
        if (junk[0] > 0 || junk[1] > 0) {
            AppCore.log("[行车记录仪] 清理残留文件：临时段 " + junk[0]
                    + " 个，0 字节成片 " + junk[1] + " 个");
        }
        File session = SentryStorage.newDashcamSession(dcRoot);
        AppCore.sessionDir = session;
        dcFirstSession = session.getName(); // v3.147：本轮首个会话（悬浮窗大小统计起点）
        dcLastElapsedMs = 0;
        dcLastBytes = 0;
        dcLastSegs = 0;
        int mbps = dec.mbps;
        int[] sz = SentryPrefs.quadResSize(dec.tier, true); // 固定 16:9；慢盘自动降档为省档
        if (dec.action != StorageProbe.Action.NORMAL) {
            AppCore.log("[行车记录仪] 本次录制参数：" + sz[0] + "×" + sz[1] + " · " + mbps
                    + " Mbps（探测自适应）");
        }
        AppCore.log("[行车记录仪] 会话 → " + dcRoot.getName() + "/" + session.getName()
                + "（" + sz[0] + "×" + sz[1] + " · " + mbps + " Mbps · 分段 "
                + SentryPrefs.dcSegMinutes(act) + " 分钟 · 无移动/振动检测）");
        dcActive = true;
        dcStartTs = 0;
        dcSegCount = 1;
        dcStartMono = android.os.SystemClock.elapsedRealtime();
        dcNoCamSince = 0; // v3.149
        dcNoCamWall = 0;  // v3.150
        dcAttemptWall = System.currentTimeMillis(); // v3.150：缺失区间候选起点
        dcSegWallStart = 0;
        // 引擎：motionCb=null → 不建运动检测旁路（零检测开销，纯连续录制）
        AppCore.quadRec = new QuadRecorder(act, SentryPrefs.camIds(act),
                makeDcListener(), AppCore::log, null);
        AppCore.quadRec.startRecording(session, "DASH", mbps, sz);
        lastDcMbps = mbps;
        updateStatus();
        // v1.98 同款：发起即出通知（引擎初始化异步，recording 置位等起录）
        SentryService.start(act, 1);
        scheduleNextDcSegment();
        startHeartbeat(act);
        startTick(); // v3.144：即使相机打开失败也保持节拍，以便启动失败自愈接管
    }

    /** 用户/外部停止：闭合未结束的缺失区间后停引擎 */
    static void stopEngine(android.content.Context act) {
        closeGap(act);
        stopEngineInternal(act);
    }

    /** 引擎停止本体（自愈重启时使用，不闭合缺失区间，让前后缺失合并成一条） */
    static void stopEngineInternal(android.content.Context act) {
        dcStartSeq++; // v3.150：使进行中的异步探测/启动失效
        dcStartPending = false;
        // v3.147：停止前定格末次状态（悬浮窗矩形状态卡继续显示「已停止」）
        if (dcStartTs > 0) {
            dcLastElapsedMs = Math.max(0L,
                    android.os.SystemClock.uptimeMillis() - dcStartTs);
        }
        dcLastBytes = runBytes();
        dcLastSegs = dcSegCount;
        if (sDcSegTask != null) {
            AppCore.ui.removeCallbacks(sDcSegTask);
        }
        stopTick();
        if (dcHeartbeat != null) {
            dcHeartbeat.stop();
            dcHeartbeat = null;
        }
        QuadRecorder r = AppCore.quadRec;
        if (r != null) {
            r.stopRecording();
        }
        AppCore.quadRec = null;
        dcActive = false;
        dcNoCamSince = 0; // v3.149
        dcNoCamWall = 0;
        dcAttemptWall = 0;
        // dcSegWallStart 留给 onRecordStopped 回调判断该段是否写入失败后清空
        updateStatus();
        SentryCore.syncSentryService(act); // 无其他录制则撤前台服务（幂等）
    }

    // ---------------- 监听 / 分段 / 心跳 ----------------

    static SentryCamListener makeDcListener() {
        return new SentryCamListener() {
            @Override
            public void onOpened(String camId, android.util.Size size) {
            }

            @Override
            public void onError(String camId, String msg) {
                AppCore.log("✗ [行车记录仪] " + msg);
                // v3.150：引擎级失败（相机被占用/初始化失败）→ 记缺失起点（多次失败合并为一段）
                openGapAt(dcAttemptWall > 0 ? dcAttemptWall : System.currentTimeMillis(),
                        gapReasonFromMsg(msg));
                // v3.149：启动失败（如相机被原车记录仪占用）且引擎已不可录 → 清空会话目录，避免空目录堆积
                if (AppCore.quadRec == null || !AppCore.quadRec.isRecording()) {
                    SentryStorage.tidySession(AppCore.sessionDir);
                }
                updateStatus();
            }

            @Override
            public void onRecordStarted(String camId, File file, android.util.Size size) {
                dcStartTs = android.os.SystemClock.uptimeMillis();
                dcSegWallStart = System.currentTimeMillis(); // v3.150：段起点（失败时定缺失区间）
                closeGap(AppCore.ctx()); // v3.150：已恢复录制，闭合缺失区间
                AppCore.log("[行车记录仪] ● 起录 → " + file.getAbsolutePath());
                BlindPage.requestBorrowFrame(); // 盲区窗开着则切借帧
                updateStatus();
                startTick();
            }

            @Override
            public void onRecordStopped(String camId, File file, boolean ok) {
                try {
                    if (!ok && file != null && file.exists() && file.length() == 0) {
                        file.delete();
                    }
                } catch (Exception ignore) {
                }
                // v3.150：本段未成片（收尾失败/无有效帧）→ 该段时长计入录像缺失
                if (!ok && dcSegWallStart > 0) {
                    android.content.Context c = AppCore.ctx();
                    if (c != null) {
                        storeGap(c, dcSegWallStart, System.currentTimeMillis(),
                                "录像写入失败（该段未成片）");
                    }
                }
                dcSegWallStart = 0;
                AppCore.log("[行车记录仪] ■ 已停止: "
                        + (file != null ? file.getName() : ""));
                SentryStorage.tidySession(file != null ? file.getParentFile() : null);
                stopTick();
                updateStatus();
            }

            @Override
            public void onRecordError(String camId, String msg, File partial) {
                try {
                    if (partial != null && partial.exists() && partial.length() == 0) {
                        partial.delete();
                    }
                } catch (Exception ignore) {
                }
                // v3.150：首帧无数据 → 从本轮尝试起点记缺失；切片失败旧段仍在录，不计缺失
                if (msg != null && !msg.contains("切片失败")) {
                    openGapAt(dcAttemptWall > 0 ? dcAttemptWall : System.currentTimeMillis(),
                            gapReasonFromMsg(msg));
                }
                AppCore.log("✗ [行车记录仪] 录制失败: " + msg);
                stopTick();
                updateStatus();
            }
        };
    }

    /** 分段时钟（记录仪独立分段时长） */
    static void scheduleNextDcSegment() {
        if (sDcSegTask == null) {
            sDcSegTask = new Runnable() {
                @Override
                public void run() {
                    QuadRecorder r = AppCore.quadRec;
                    if (!dcActive || r == null || !r.isRecording()
                            || AppCore.sessionDir == null) {
                        return;
                    }
                    // v3.144：每段切换前按记录仪独立上限滚动删旧，修复满盘不删旧
                    File dcRoot = AppCore.sessionDir.getParentFile();
                    String cl = SentryStorage.enforceLimit(dcRoot,
                            SentryPrefs.dashcamLimitMb(AppCore.ctx()),
                            AppCore.sessionDir);
                    if (cl != null) {
                        AppCore.log("[行车记录仪] " + cl);
                    }
                    if (dcRoot != null && dcRoot.getUsableSpace() < 64L * 1024 * 1024) {
                        AppCore.log("⚠ [行车记录仪] 可用空间不足 64MB，停止录制（防写满盘）");
                        stopEngine(AppCore.ctx());
                        return;
                    }
                    File nd = SentryStorage.newDashcamSession(dcRoot);
                    AppCore.log("[行车记录仪] 分段切片 → " + nd.getName());
                    dcSegCount++;
                    AppCore.sessionDir = nd;
                    r.rotateSegment(nd);
                    scheduleNextDcSegment();
                }
            };
        }
        AppCore.ui.removeCallbacks(sDcSegTask);
        int segMin = SentryPrefs.dcSegMinutes(AppCore.ctx());
        if (segMin > 0) {
            AppCore.ui.postDelayed(sDcSegTask, segMin * 60_000L);
        }
    }

    static void startHeartbeat(android.content.Context act) {
        if (dcHeartbeat != null) {
            dcHeartbeat.stop();
        }
        dcHeartbeat = new HeartbeatMonitor(new HeartbeatMonitor.Source() {
            @Override
            public File file() {
                QuadRecorder r = AppCore.quadRec;
                return r != null ? r.currentFile() : null;
            }

            @Override
            public boolean active() {
                return dcActive && AppCore.quadRec != null && AppCore.quadRec.isRecording();
            }
        }, stall -> {
            AppCore.log("⚠ [行车记录仪] 心跳告警: " + stall);
            AppCore.ui.post(() -> {
                if (dcActive && AppCore.quadRec != null && AppCore.quadRec.isRecording()) {
                    recoverDc(act, "断流：" + stall);
                }
            });
        }, 5000);
        dcHeartbeat.start();
    }

    // ---------------- 状态行 1s 刷新 ----------------

    static void startTick() {
        if (sDcTick != null) {
            return;
        }
        sDcTick = new Runnable() {
            @Override
            public void run() {
                if (!dcActive) {
                    sDcTick = null;
                    return;
                }
                MainActivity act = AppCore.liveActivity();
                QuadRecorder qr = AppCore.quadRec;
                boolean recording = qr != null && qr.isRecording();
                long now = android.os.SystemClock.elapsedRealtime();
                if (recording) {
                    if (qr.hasStreaming()) {
                        dcRecovery.recordSuccess(); // v3.144：确认进入录制且画面正常，清零连续失败
                        dcNoCamSince = 0;
                        dcNoCamWall = 0;
                        if (act != null && tvDcStatus != null) {
                            tvDcStatus.setText("● 录制中（" + elapsedStr()
                                    + " · 第 " + dcSegCount + " 段）");
                        }
                    } else {
                        // v3.149：摄像头被原车记录仪抢占 → 全部断流仍写黑帧属无效录制，超 6s 自愈
                        if (dcNoCamSince == 0) {
                            dcNoCamSince = now;
                            dcNoCamWall = System.currentTimeMillis();
                        } else if (now - dcNoCamSince > 6000L) {
                            long gw = dcNoCamWall > 0 ? dcNoCamWall : System.currentTimeMillis();
                            dcNoCamSince = 0;
                            dcNoCamWall = 0;
                            openGapAt(gw, "摄像头画面中断（可能被原车记录仪占用）");
                            recoverDc(AppCore.ctx(), "摄像头画面中断（可能被原车记录仪占用）");
                            AppCore.ui.postDelayed(this, 1000);
                            return;
                        }
                        if (act != null && tvDcStatus != null) {
                            tvDcStatus.setText("⚠ 摄像头画面中断（可能被原车记录仪占用）");
                        }
                    }
                } else {
                    dcNoCamSince = 0;
                    if (now - dcStartMono > 6000L) {
                        // v3.144：启动后 6s 仍未进入录制 → 判定启动失败，受限自愈
                        openGapAt(dcAttemptWall > 0 ? dcAttemptWall : System.currentTimeMillis(),
                                "启动失败（可能相机被占用）");
                        recoverDc(AppCore.ctx(), "引擎启动后未进入录制状态（可能相机被原车记录仪占用）");
                    }
                }
                AppCore.ui.postDelayed(this, 1000);
            }
        };
        AppCore.ui.postDelayed(sDcTick, 1000);
    }

    /** v3.144：录制失败受限自愈（冷却 + 连续失败上限，超限 fail-safe 停录） */
    static void recoverDc(android.content.Context act, String why) {
        if (!dcActive) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        RecoveryPolicy.Decision d = dcRecovery.check(now);
        if (!d.allowed) {
            AppCore.log("⚠ [行车记录仪] 自愈跳过：" + why + " → " + d.reason);
            if (dcRecovery.consecutive() >= RecoveryPolicy.DEFAULT_MAX_CONSECUTIVE) {
                AppCore.log("✗ [行车记录仪] 连续自愈失败，停止录制（fail-safe）");
                closeGap(act); // v3.150：闭合缺失区间，回放可见
                stopEngineInternal(act);
                AppCore.toast("行车记录仪多次自愈失败，已停止录制");
            }
            return;
        }
        dcRecovery.recordAttempt(now);
        AppCore.log("[行车记录仪] 失败自愈：" + why + " → " + d.reason);
        stopEngineInternal(act); // v3.150：自愈重启不闭合缺失区间（前后合并为一条）
        startEngine(act, true); // v3.151：失败自愈强制重测写入速度（识别 U 盘劣化/换盘）
    }

    static void stopTick() {
        if (sDcTick != null) {
            AppCore.ui.removeCallbacks(sDcTick);
            sDcTick = null;
        }
    }

    // ---------------- v3.150：录像缺失台账（回放提示） ----------------

    private static final String GAP_PREFS = "dashcam_gaps";
    private static final String GAP_KEY = "log";

    /** 渲染到回放列表的缺失原因：把技术错误翻译为用户能理解的一句话 */
    static String gapReasonFromMsg(String msg) {
        if (msg == null) {
            return "录制失败";
        }
        if (msg.contains("摄像头") || msg.contains("相机")) {
            return "相机被占用/无画面";
        }
        if (msg.contains("首帧") || msg.contains("无数据")) {
            return "编码器无画面";
        }
        if (msg.contains("写入") || msg.contains("存储") || msg.contains("surface")
                || msg.contains("prepare")) {
            return "存储/编码写入失败";
        }
        String t = msg.trim();
        return t.length() > 24 ? t.substring(0, 24) : t;
    }

    /** 打开（或续接）一段缺失：保留最早起点，原因更新为最新一次 */
    static void openGapAt(long wallMs, String reason) {
        if (wallMs <= 0) {
            wallMs = System.currentTimeMillis();
        }
        if (dcGapAnchor == 0 || wallMs < dcGapAnchor) {
            dcGapAnchor = wallMs;
        }
        if (reason != null && !reason.isEmpty()) {
            dcGapReason = reason;
        }
    }

    /** 闭合缺失区间并落盘台账（anchor=0 时无操作；ctx 为空只清状态） */
    static void closeGap(android.content.Context c) {
        long a = dcGapAnchor;
        String why = dcGapReason == null ? "录制失败" : dcGapReason;
        dcGapAnchor = 0;
        dcGapReason = null;
        if (a <= 0) {
            return;
        }
        if (c == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now > a) {
            storeGap(c, a, now, why);
        }
    }

    /** 写入一条缺失记录（与已有记录合并/去重，最多保留 100 条） */
    static void storeGap(android.content.Context c, long startMs, long endMs, String reason) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences(GAP_PREFS,
                    android.content.Context.MODE_PRIVATE);
            String old = sp.getString(GAP_KEY, "");
            String nl = RecordGapLog.append(old, startMs, endMs, reason,
                    RecordGapLog.MAX_ENTRIES);
            if (!nl.equals(old)) {
                sp.edit().putString(GAP_KEY, nl).apply();
            }
        } catch (Throwable ignore) {
        }
    }

    /** 读取全部缺失记录（时间升序；无记录返回空表） */
    static java.util.List<RecordGapLog.Gap> readGaps(android.content.Context c) {
        if (c == null) {
            return new java.util.ArrayList<>();
        }
        try {
            String log = c.getSharedPreferences(GAP_PREFS,
                    android.content.Context.MODE_PRIVATE).getString(GAP_KEY, "");
            return RecordGapLog.parse(log);
        } catch (Throwable ignore) {
            return new java.util.ArrayList<>();
        }
    }

    static void updateStatus() {
        MainActivity act = AppCore.liveActivity();
        if (act != null) {
            refresh(act);
        }
    }
}

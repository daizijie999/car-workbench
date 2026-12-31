# host JVM 单测（纯 Java，不依赖 Android）

以下核心类均为纯 Java 实现（无 Android 依赖），可直接在 host JVM 编译运行。
本目录不在 APK 编译范围内（`build.sh` 只编 `src/`）。

## 运行

```bash
cd test
javac -nowarn -d out \
  ../src/com/example/vehiclespeed/{TripEngine,EnergyGuard,PavasValue,LedgerExporter,TripStats,ChargeCycleLedger,ConfigSnapshot,EventTimeline,PropRecorderCore,EdgeFilter,StorageLimitPolicy,RecoveryPolicy,WallpaperUpload,RecFormat,MediaName,CapacityEstimator,PropCatalog,RecordFileGuard,RecordGapLog,StorageProbe,BallTemp}.java \
  com/example/vehiclespeed/Test*.java
for t in TestTripEngine TestEnergyGuard TestPavasValue TestLedgerExporter \
         TestTripStats TestChargeCycleLedger TestConfigSnapshot TestEventTimeline \
         TestPropRecorderCore TestEdgeFilter TestStorageLimitPolicy TestRecoveryPolicy \
         TestWallpaperUpload TestRecFormat TestMediaName TestCapacityEstimator TestPropCatalog TestRecordFileGuard TestRecordGapLog TestStorageProbe TestBallTemp; do
  java -cp out com.example.vehiclespeed.$t
done
```

所有测试都以 `fail=0` 为通过（失败时 `System.exit(1)`）。

## 覆盖

| 测试 | 场景 | 断言数 |
|---|---|---|
| `TestTripEngine` | 起步防抖/红灯不截断/P档/下电/断流/数据超时/短行程丢弃/崩溃恢复/过期收尾/车机电量与油耗来源/ODO 单位判定/电耗符号/电池容量交叉校验 | 131 |
| `TestEnergyGuard` | 慢充与放电不误报/各类跳变/噪声过滤/长间隔不判/车机状态仅作佐证/同类冷却/reset/v3.138 监测窗口 | 77 |
| `TestPavasValue` | v3.141 外放真值解析：0~3 合法值、中英文枚举名、**越界值拒绝**（不再 clamp 成 3 或 0） | 22 |
| `TestLedgerExporter` | C4 CSV 转义/BOM/CRLF/NaN 空串/表头列数 | 15 |
| `TestTripStats` | C1 按周/月聚合、加权百公里电耗、短途/长途分布、离群识别、净回充负号 | 15 |
| `TestChargeCycleLedger` | C2 SOC 上升段识别、抖动容忍、幅度/时长/间隔过滤、等效满充汇总 | 14 |
| `TestConfigSnapshot` | C3 快照往返、SHA-256 篡改/截断检测、敏感键拒绝、差异对比 | 17 |
| `TestEventTimeline` | C5 多源倒序合并、类型/时间窗筛选、分页与文本渲染 | 15 |
| `TestPropRecorderCore` | C6 白名单、≥1s 限频、行数/字节上限、CSV 行转义 | 18 |
| `TestEdgeFilter` | v3.144 同值重复事件沿过滤、按键连按保留、area 区分、统计口径 | 15 |
| `TestStorageLimitPolicy` | v3.144 独立上限、满盘删到仅剩当前、keepDir 保护、stillFull 上报 | 11 |
| `TestRecoveryPolicy` | v3.144 录制失败自愈冷却、递增退避、连续失败上限与清零 | 9 |
| `TestWallpaperUpload` | v3.145 互传壁纸：文件名净化剥路径、图片扩展名口径、重名 (1)(2) 递增、空洞补位、大小写不敏感、目录自动 mkdirs | 49 |
| `TestRecFormat` | v3.147 悬浮窗状态卡：时长 HH:MM:SS、已录制秒数取整、B/KB/MB/GB 大小格式化、本轮会话目录字节统计 | 27 |
| `TestMediaName` | v3.148 录制命名：时间戳_类型/方位.mp4 生成、旧命名兼容、回放中文来源标签、来源排序优先级 | 36 |
| `TestCapacityEstimator` | v3.148 电池容量能量/SOC 自校准：采样区间门槛、5 样本+30s 稳定、中位数抗抖、离群 15% 拒绝、重置 | 32 |
| `TestPropCatalog` | v3.148/152 属性目录：标签唯一、安全带区域、伪条目计数、空调/座椅/续航/浮点/媒体音量补全 | 23 |
| `TestRecordFileGuard` | v3.149 落盘守卫：.part 临时名、1KB 转正门槛、改名覆盖、旧 .part/0 字节成片清理（不碰用户文件） | 52 |
| `TestRecordGapLog` | v3.150 缺失台账：解析容错、追加/合并相邻/原因去重（最多3段）、短于1秒忽略、条数截断、按日期检索与文案 | 40 |
| `TestStorageProbe` | v3.150/151 存储探测：写测速与残留探针清理、慢盘降档/极慢回落本机阈值、按卷缓存编解码/TTL/换盘失效 | 62 |
| `TestBallTemp` | v3.153 悬浮球温度：事件/原始 JSON 浮点与整数解析、prop 提取、-40~85 区间、车内有效位、1 位小数格式化与 -- | 49 |

> 注意：`TripStore`/`TripRecorder`/`TripPage`/`EnergyStore`/`EnergyMonitor`/`EnergyPage`/
> `InsightsPage`/`LedgerToolsPage`/`PropCapture`/`LedgerExport`/`ConfigSnapshotStore`/
> `StorageLimitUi`/`RuleEngine`/`DashcamPage`/`SentryCore`
> 依赖 Android API，无法在 host JVM 测试，只能靠静态检查 + 完整 APK 编译 + 实车验证。

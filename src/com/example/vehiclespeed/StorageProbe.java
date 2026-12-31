package com.example.vehiclespeed;

import java.io.File;
import java.io.FileOutputStream;

/**
 * v3.150：存储写入探测与录制档位决策（纯 Java，host JVM 可测）。
 *
 * 目的：U 盘写入性能差时，MediaRecorder 持续写入跟不上就可能在收尾/切片失败，
 * 产生 0 字节或坏文件。起录前先在目标目录写入一个小探针文件（测顺序写 + fsync），
 * 按实测速度：
 *   - 正常（≥ SLOW_MBPS）       → 按用户档位录制
 *   - 偏慢（FAIL_MBPS ~ SLOW）   → 本次自动降为省档 720p + 码率上限 4Mbps
 *   - 极慢/写不进（< FAIL_MBPS） → 若当前是 U 盘则本次回落本机存储录制；本机则照常
 * 仅影响本次录制，不改用户持久化设置。
 */
public final class StorageProbe {

    private StorageProbe() {
    }

    /** 低于此写入速度（MB/s）视为 U 盘偏慢 → 自动降档 */
    public static final double SLOW_MBPS = 6.0;

    /** 低于此写入速度（MB/s）或写入失败 → U 盘不可靠，回落本机存储 */
    public static final double FAIL_MBPS = 1.5;

    /** 默认探针大小 2MB（对慢盘也只需等待有限时间；含 fsync 更接近真实落盘） */
    public static final int PROBE_BYTES = 2 * 1024 * 1024;

    /** 慢盘自动降档后的码率上限（Mbps） */
    public static final int SLOW_CAP_MBPS = 4;

    public static final class Result {
        public final boolean ok;
        public final double mbps;
        public final long elapsedMs;
        public final String error;

        public Result(boolean ok, double mbps, long elapsedMs, String error) {
            this.ok = ok;
            this.mbps = mbps;
            this.elapsedMs = elapsedMs;
            this.error = error == null ? "" : error;
        }

        @Override
        public String toString() {
            return ok ? String.format(java.util.Locale.US, "%.1fMB/s(%dms)", mbps, elapsedMs)
                    : ("失败:" + error);
        }
    }

    /** 在目录写探针文件测速（顺序写 + flush + fd.sync）；文件在 finally 中删除 */
    public static Result probe(File dir, int bytes) {
        if (dir == null) {
            return new Result(false, 0, 0, "目录为空");
        }
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return new Result(false, 0, 0, "目录不可创建");
            }
        } catch (Throwable t) {
            return new Result(false, 0, 0, "目录不可用:" + t.getMessage());
        }
        int total = bytes > 0 ? bytes : PROBE_BYTES;
        File f = new File(dir, ".rec_probe_" + System.nanoTime() + ".tmp");
        FileOutputStream fo = null;
        long t0 = System.nanoTime();
        try {
            fo = new FileOutputStream(f);
            byte[] buf = new byte[64 * 1024];
            int done = 0;
            while (done < total) {
                int n = Math.min(buf.length, total - done);
                fo.write(buf, 0, n);
                done += n;
            }
            fo.flush();
            try {
                fo.getFD().sync();
            } catch (Throwable ignore) {
                // 个别 FUSE/虚拟盘不支持 sync：以 flush 为准
            }
            long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
            double mbps = (total / 1048576.0) / (ms / 1000.0);
            return new Result(true, mbps, ms, "");
        } catch (Throwable t) {
            long ms = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
            return new Result(false, 0, ms, t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ":" + t.getMessage()));
        } finally {
            try {
                if (fo != null) {
                    fo.close();
                }
            } catch (Throwable ignore) {
            }
            try {
                if (f.exists()) {
                    f.delete();
                }
            } catch (Throwable ignore) {
            }
        }
    }

    public enum Action {
        NORMAL,        // 按用户档位录
        DEGRADE,       // 本次降档（省档 + 码率上限）
        FALLBACK_LOCAL // 本次改用本机存储
    }

    public static final class Decision {
        public final Action action;
        public final int tier;
        public final int mbps;
        public final String note;

        Decision(Action action, int tier, int mbps, String note) {
            this.action = action;
            this.tier = tier;
            this.mbps = mbps;
            this.note = note;
        }
    }

    /**
     * 根据探针结果与当前存储位置给出本次录制决策：
     *
     * @param r        探针结果（null 视为未探测 → NORMAL）
     * @param userTier 用户档位（0省 1标 2高）
     * @param userMbps 用户码率（Mbps）
     * @param isLocal  当前是否本机存储（true 时不会建议回落本机）
     */
    public static Decision decide(Result r, int userTier, int userMbps, boolean isLocal) {
        int tier = Math.max(0, Math.min(2, userTier));
        int mbps = Math.max(1, userMbps);
        if (r == null || (r.ok && r.mbps >= SLOW_MBPS)) {
            return new Decision(Action.NORMAL, tier, mbps, "");
        }
        if (!r.ok || r.mbps <= FAIL_MBPS) {
            if (!isLocal) {
                return new Decision(Action.FALLBACK_LOCAL, tier, mbps,
                        "写入探测" + (r.ok ? String.format(java.util.Locale.US, "仅 %.1fMB/s", r.mbps)
                                : "失败（" + r.error + "）") + "，本次改用本机存储录制");
            }
            return new Decision(Action.NORMAL, tier, mbps, "");
        }
        // 1.5 ~ 6 MB/s：偏慢 → 省档 + 码率上限
        int cap = Math.min(mbps, SLOW_CAP_MBPS);
        return new Decision(Action.DEGRADE, 0, cap,
                String.format(java.util.Locale.US,
                        "存储写入偏慢（%.1fMB/s），本次自动降为省档 720p / %dMbps", r.mbps, cap));
    }
}

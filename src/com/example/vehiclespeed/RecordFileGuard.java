package com.example.vehiclespeed;

import java.io.File;
import java.util.Locale;

/**
 * v3.149：录制文件落盘守卫（纯 Java，host JVM 可测）。
 *
 * 背景：MediaRecorder 在 setOutputFile + prepare 时就会创建目标文件（0 字节）；
 * 与原车记录仪同时工作时，摄像头被占用/编码器或 U 盘写入失败，stop 不带 moov、
 * 切片失败或进程被杀，都会在 U 盘留下 0 字节 .mp4。
 *
 * 规则：
 *  1. 录制期间一律写同目录临时文件 {@code <正式名>.mp4.part}，正式 .mp4 不存在；
 *  2. stop 成功且临时文件达到最小有效字节数，才原子改名为正式 .mp4；
 *  3. 失败/中止直接删除 .part，绝不留下 0 字节成片；
 *  4. 历史残留（旧版本 0 字节 mp4、崩溃遗留 .part）由 cleanupTree 在起录前清理。
 */
public final class RecordFileGuard {

    private RecordFileGuard() {
    }

    /** 临时文件后缀：正式名后追加，回放扫描 *.mp4 时天然不可见 */
    public static final String PART_SUFFIX = ".part";

    /** 视为有效成片的最小字节数（1KB；stop 成功且有过帧必然远超此值） */
    public static final long MIN_VALID_BYTES = 1024L;

    /** 遗留 .part 视为可清理的最短静置时间（2 分钟；当前正在写入的段不会被误删） */
    public static final long STALE_PART_MS = 120_000L;

    /** 正式文件对应的临时文件 */
    public static File partFile(File finalFile) {
        if (finalFile == null) {
            return null;
        }
        return new File(finalFile.getParentFile(), finalFile.getName() + PART_SUFFIX);
    }

    /** 是否临时文件（仅认我们自己的 .mp4.part） */
    public static boolean isPartName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".mp4" + PART_SUFFIX);
    }

    /** 是否会话目录名：yyyyMMdd_HHmmss（当前）或 yyyyMMddHHmmss（历史兼容） */
    public static boolean isSessionDirName(String name) {
        return name != null && (name.matches("\\d{8}_\\d{6}") || name.matches("\\d{14}"));
    }

    /** 是否本应用的录制成片文件名（新旧命名均认，绝不动 U 盘上用户自己的文件） */
    public static boolean isMediaName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (MediaName.isLegacyName(name)) {
            return true;
        }
        String low = name.toLowerCase(Locale.ROOT);
        return low.matches("\\d{8}_\\d{6}_(dash|quad)\\.mp4")
                || low.matches("\\d{8}_\\d{6}_sentry_[a-z0-9]+\\.mp4");
    }

    /**
     * 是否应把临时文件转正：stop 成功且大小达到最小有效字节数。
     */
    public static boolean shouldPromote(boolean stopOk, long bytes) {
        return stopOk && bytes >= MIN_VALID_BYTES;
    }

    /** 改名为正式文件；目标已存在先删，失败返回 false（调用方负责丢弃临时文件） */
    public static boolean promote(File part, File finalFile) {
        if (part == null || finalFile == null || !part.isFile()) {
            return false;
        }
        try {
            if (finalFile.exists() && !finalFile.delete()) {
                return false;
            }
            if (part.renameTo(finalFile)) {
                return true;
            }
            // 个别 FAT/FUSE 挂载 rename 失败时重试一次
            return !finalFile.exists() && part.renameTo(finalFile);
        } catch (Throwable ignore) {
            return false;
        }
    }

    /** 丢弃临时/失败文件（不存在或删除失败均静默） */
    public static boolean discard(File f) {
        if (f == null) {
            return false;
        }
        try {
            if (f.exists() && f.isFile()) {
                return f.delete();
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    /** .part 是否已静置超时（lastModified 无效视为不超时，防误删刚落盘文件） */
    public static boolean isStalePart(File f, long nowWallMs, long staleMs) {
        if (f == null || !f.isFile() || !isPartName(f.getName())) {
            return false;
        }
        long lm = f.lastModified();
        return lm > 0 && nowWallMs - lm >= staleMs;
    }

    /**
     * 清理录制根目录下各会话目录（yyyyMMdd_HHmmss）中的残留：
     *  - 非当前会话（keepDirName）里的全部 .part（上一段未收尾遗留）；
     *  - 当前会话里静置超时的 .part；
     *  - 任意会话里 0 字节的录制成片（旧版本残留 / 被拔盘写空）。
     * 只动本应用命名文件，不影响目录内其他文件。
     *
     * @return {清理的 .part 数, 清理的 0 字节成片数}
     */
    public static int[] cleanupTree(File root, String keepDirName, long nowWallMs, long staleMs) {
        int parts = 0;
        int empties = 0;
        if (root == null || !root.isDirectory()) {
            return new int[]{0, 0};
        }
        File[] dirs = root.listFiles();
        if (dirs == null) {
            return new int[]{0, 0};
        }
        for (File d : dirs) {
            if (d == null || !d.isDirectory() || !isSessionDirName(d.getName())) {
                continue;
            }
            boolean keep = keepDirName != null && keepDirName.equals(d.getName());
            File[] fs = d.listFiles();
            if (fs == null) {
                continue;
            }
            for (File f : fs) {
                if (f == null || !f.isFile()) {
                    continue;
                }
                String n = f.getName();
                if (isPartName(n)) {
                    if (keep && !isStalePart(f, nowWallMs, staleMs)) {
                        continue;
                    }
                    if (discard(f)) {
                        parts++;
                    }
                } else if (isMediaName(n) && f.length() == 0) {
                    if (discard(f)) {
                        empties++;
                    }
                }
            }
        }
        return new int[]{parts, empties};
    }
}

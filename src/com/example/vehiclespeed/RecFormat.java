package com.example.vehiclespeed;

import java.io.File;

/**
 * v3.147 悬浮窗行车记录仪状态格式化（纯 Java，host JVM 可测）。
 * 口径：
 *  - 时长统一 HH:MM:SS（超过 99 小时按实际小时数继续显示）
 *  - 「已录制秒数」= 毫秒向下取整到秒
 *  - 大小按 1024 进制：B / KB（1 位小数）/ MB（1 位小数）/ GB（2 位小数）
 *  - 本轮录制总大小 = 会话根目录下、目录名 >= 本轮首个会话名 的所有会话目录内文件字节和
 */
public final class RecFormat {

    private RecFormat() {
    }

    /** 毫秒 → HH:MM:SS（负数按 0） */
    public static String hms(long ms) {
        long s = Math.max(0L, ms) / 1000L;
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        return String.format(java.util.Locale.US, "%02d:%02d:%02d", h, m, sec);
    }

    /** 毫秒 → 已录制秒数（向下取整，>=0） */
    public static long seconds(long ms) {
        return Math.max(0L, ms) / 1000L;
    }

    /** 字节数 → 人读大小（B / KB / MB / GB） */
    public static String size(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(java.util.Locale.US, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(java.util.Locale.US, "%.1f MB", mb);
        }
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }

    /**
     * 统计 root 下会话目录（名称字典序 >= fromName；fromName 为空/root 不存在返回 0）内全部文件字节和。
     * 会话目录名格式 yyyyMMdd_HHmmss，字典序即时间序，用于统计本轮录制已写入的总大小。
     */
    public static long sessionBytes(File root, String fromName) {
        if (root == null || fromName == null || fromName.isEmpty() || !root.isDirectory()) {
            return 0L;
        }
        File[] dirs = root.listFiles();
        if (dirs == null) {
            return 0L;
        }
        long total = 0L;
        for (File d : dirs) {
            if (d == null || !d.isDirectory()) {
                continue;
            }
            if (d.getName().compareTo(fromName) < 0) {
                continue;
            }
            total += filesBytes(d);
        }
        return total;
    }

    private static long filesBytes(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) {
            return 0L;
        }
        long sum = 0L;
        for (File f : fs) {
            if (f == null) {
                continue;
            }
            if (f.isDirectory()) {
                sum += filesBytes(f);
            } else {
                sum += Math.max(0L, f.length());
            }
        }
        return sum;
    }
}

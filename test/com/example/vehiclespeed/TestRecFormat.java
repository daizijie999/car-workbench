package com.example.vehiclespeed;

import java.io.File;
import java.io.FileOutputStream;

/** host JVM 单测：v3.147 悬浮窗录制状态格式化与会话大小统计 */
public final class TestRecFormat {
    private static int pass = 0;
    private static int fail = 0;

    private static void eq(String name, Object got, Object want) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL " + name + ": got=[" + got + "] want=[" + want + "]");
        }
    }

    private static void write(File f, int bytes) throws Exception {
        f.getParentFile().mkdirs();
        FileOutputStream fo = new FileOutputStream(f);
        try {
            fo.write(new byte[bytes]);
        } finally {
            fo.close();
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) {
                for (File c : fs) {
                    deleteTree(c);
                }
            }
        }
        f.delete();
    }

    public static void main(String[] args) throws Exception {
        // 时长
        eq("hms 0", RecFormat.hms(0), "00:00:00");
        eq("hms 负数按0", RecFormat.hms(-500), "00:00:00");
        eq("hms 59.9s 向下取整", RecFormat.hms(59_999), "00:00:59");
        eq("hms 1分1秒", RecFormat.hms(61_000), "00:01:01");
        eq("hms 1小时", RecFormat.hms(3_600_000), "01:00:00");
        eq("hms 12时34分56秒", RecFormat.hms((12L * 3600 + 34 * 60 + 56) * 1000L), "12:34:56");
        eq("hms 超过99小时", RecFormat.hms(100L * 3600 * 1000L), "100:00:00");

        // 秒数
        eq("seconds 0", RecFormat.seconds(0), 0L);
        eq("seconds 负数", RecFormat.seconds(-1), 0L);
        eq("seconds 向下取整", RecFormat.seconds(999), 0L);
        eq("seconds 742", RecFormat.seconds(742_999), 742L);

        // 大小
        eq("size 0B", RecFormat.size(0), "0 B");
        eq("size 1023B", RecFormat.size(1023), "1023 B");
        eq("size 1KB", RecFormat.size(1024), "1.0 KB");
        eq("size 1.5KB", RecFormat.size(1536), "1.5 KB");
        eq("size 1MB", RecFormat.size(1024L * 1024), "1.0 MB");
        eq("size 186.4MB", RecFormat.size((long) (186.4 * 1024 * 1024)), "186.4 MB");
        eq("size 1023.9MB 仍是MB", RecFormat.size((long) (1023.9 * 1024 * 1024)), "1023.9 MB");
        eq("size 1GB", RecFormat.size(1024L * 1024 * 1024), "1.00 GB");
        eq("size 2.5GB", RecFormat.size((long) (2.5 * 1024 * 1024 * 1024)), "2.50 GB");

        // 会话大小统计
        File root = new File(System.getProperty("java.io.tmpdir"),
                "rectest-" + System.nanoTime());
        eq("root 不存在 → 0", RecFormat.sessionBytes(root, "20261230_100000"), 0L);
        root.mkdirs();
        eq("fromName 空 → 0", RecFormat.sessionBytes(root, ""), 0L);
        eq("fromName null → 0", RecFormat.sessionBytes(root, null), 0L);
        eq("空目录 → 0", RecFormat.sessionBytes(root, "20261230_100000"), 0L);

        write(new File(root, "20261230_095900/dc.mp4"), 100); // 早于本轮，不计
        write(new File(root, "20261230_100000/dc.mp4"), 200); // 本轮第1段
        write(new File(root, "20261230_100300/dc.mp4"), 300); // 本轮第2段
        write(new File(root, "20261230_100600/dc.mp4"), 400); // 本轮第3段
        write(new File(root, "20261230_100600/notes.txt"), 50); // 同目录其他文件也计入
        eq("仅统计本轮及之后会话",
                RecFormat.sessionBytes(root, "20261230_100000"), 200L + 300L + 400L + 50L);
        eq("从第2段起统计",
                RecFormat.sessionBytes(root, "20261230_100300"), 300L + 400L + 50L);
        eq("超出所有会话 → 0",
                RecFormat.sessionBytes(root, "20261231_000000"), 0L);
        deleteTree(root);

        System.out.println("TestRecFormat pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

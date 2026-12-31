package com.example.vehiclespeed;

import java.io.File;
import java.io.FileOutputStream;

/** host JVM 单测：v3.149 录制文件落盘守卫（.part 临时文件、转正阈值、残留清理） */
public final class TestRecordFileGuard {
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
        // 临时文件名
        File dir = new File("20261231_122600");
        File fin = new File(dir, "20261231_122600_DASH.mp4");
        eq("partFile 同目录", RecordFileGuard.partFile(fin).getParentFile(), dir);
        eq("partFile 名称", RecordFileGuard.partFile(fin).getName(), "20261231_122600_DASH.mp4.part");
        eq("partFile null", RecordFileGuard.partFile(null), null);
        eq("isPartName .part", RecordFileGuard.isPartName("20261231_122600_DASH.mp4.part"), true);
        eq("isPartName 大写后缀", RecordFileGuard.isPartName("a.MP4.PART"), true);
        eq("isPartName 正式mp4", RecordFileGuard.isPartName("20261231_122600_DASH.mp4"), false);
        eq("isPartName 普通文件", RecordFileGuard.isPartName("notes.txt"), false);
        eq("isPartName null", RecordFileGuard.isPartName(null), false);

        // 录制成片名识别（仅本应用文件）
        eq("media 新DASH", RecordFileGuard.isMediaName("20261231_122600_DASH.mp4"), true);
        eq("media 新QUAD", RecordFileGuard.isMediaName("20261231_122600_QUAD.mp4"), true);
        eq("media 新哨兵", RecordFileGuard.isMediaName("20261231_122600_SENTRY_FRONT.mp4"), true);
        eq("media 旧dc", RecordFileGuard.isMediaName("dc.mp4"), true);
        eq("media 用户视频", RecordFileGuard.isMediaName("movie.mp4"), false);
        eq("media 用户视频2", RecordFileGuard.isMediaName("20261231_122600_holiday.mp4"), false);
        eq("media null", RecordFileGuard.isMediaName(null), false);
        eq("media 空串", RecordFileGuard.isMediaName(""), false);

        // 转正判定
        eq("promote ok+1KB", RecordFileGuard.shouldPromote(true, 1024), true);
        eq("promote ok+大", RecordFileGuard.shouldPromote(true, 5_000_000), true);
        eq("promote 0字节", RecordFileGuard.shouldPromote(true, 0), false);
        eq("promote 小于1KB", RecordFileGuard.shouldPromote(true, 1023), false);
        eq("promote stop失败", RecordFileGuard.shouldPromote(false, 5_000_000), false);

        // discard
        File tmpRoot = new File(System.getProperty("java.io.tmpdir"), "recguard_" + System.nanoTime());
        try {
            tmpRoot.mkdirs();
            File p = new File(tmpRoot, "x.mp4.part");
            write(p, 10);
            eq("discard 存在true", RecordFileGuard.discard(p), true);
            eq("discard 已删", p.exists(), false);
            eq("discard 再次false", RecordFileGuard.discard(p), false);
            eq("discard null", RecordFileGuard.discard(null), false);

            // promote：成功改名
            File part = new File(tmpRoot, "20261231_122600_DASH.mp4.part");
            File target = new File(tmpRoot, "20261231_122600_DASH.mp4");
            write(part, 2048);
            eq("promote 成功", RecordFileGuard.promote(part, target), true);
            eq("promote part消失", part.exists(), false);
            eq("promote 目标存在", target.exists(), true);
            eq("promote 目标大小", target.length(), 2048L);
            eq("promote null", RecordFileGuard.promote(null, target), false);

            // promote：目标已存在时覆盖
            File part2 = new File(tmpRoot, "over.mp4.part");
            File target2 = new File(tmpRoot, "over.mp4");
            write(target2, 5);
            write(part2, 3000);
            eq("promote 覆盖成功", RecordFileGuard.promote(part2, target2), true);
            eq("promote 覆盖大小", target2.length(), 3000L);

            // isStalePart
            File sp = new File(tmpRoot, "a.mp4.part");
            write(sp, 1);
            long now = 1_700_000_000_000L;
            sp.setLastModified(now - 60_000L);
            eq("stale 未超时", RecordFileGuard.isStalePart(sp, now, 120_000L), false);
            sp.setLastModified(now - 120_000L);
            eq("stale 刚好超时", RecordFileGuard.isStalePart(sp, now, 120_000L), true);
            File notPart = new File(tmpRoot, "b.mp4");
            write(notPart, 1);
            eq("stale 非part", RecordFileGuard.isStalePart(notPart, now, 1L), false);
            eq("stale null", RecordFileGuard.isStalePart(null, now, 1L), false);

            // cleanupTree：只清本应用残留
            File root = new File(tmpRoot, "Dashcam");
            File s1 = new File(root, "20260101_010101");
            File s2 = new File(root, "20260101_020202");
            File s3 = new File(root, "20260101_030303");
            s1.mkdirs();
            s2.mkdirs();
            s3.mkdirs();
            write(new File(s1, "20260101_010101_DASH.mp4"), 4096);      // 正常成片
            write(new File(s1, "20260101_010101_DASH.mp4.part"), 512);  // 旧会话遗留 part（应删）
            write(new File(s1, "20260101_010101_DASH2.mp4"), 0);        // 非规范名不碰
            write(new File(s1, "user.txt"), 0);                         // 用户文件不碰
            write(new File(s2, "20260101_020202_DASH.mp4"), 0);         // 0 字节成片（应删）
            write(new File(s2, "movie.mp4"), 0);                        // 用户 0 字节不碰
            File keepPart = new File(s3, "20260101_030303_DASH.mp4.part");
            write(keepPart, 100);
            keepPart.setLastModified(System.currentTimeMillis());       // 当前会话新 part（不删）
            File oldKeepPart = new File(s3, "old.mp4.part");
            write(oldKeepPart, 100);
            oldKeepPart.setLastModified(System.currentTimeMillis() - 10 * 60_000L); // 当前会话超时 part（删）
            int[] r = RecordFileGuard.cleanupTree(root, "20260101_030303",
                    System.currentTimeMillis(), RecordFileGuard.STALE_PART_MS);
            eq("cleanup part数", r[0], 2);
            eq("cleanup 空片数", r[1], 1);
            eq("cleanup s1成片保留", new File(s1, "20260101_010101_DASH.mp4").exists(), true);
            eq("cleanup s1旧part删除", new File(s1, "20260101_010101_DASH.mp4.part").exists(), false);
            eq("cleanup 用户txt保留", new File(s1, "user.txt").exists(), true);
            eq("cleanup 非规范mp4保留", new File(s1, "20260101_010101_DASH2.mp4").exists(), true);
            eq("cleanup s2空片删除", new File(s2, "20260101_020202_DASH.mp4").exists(), false);
            eq("cleanup 用户movie保留", new File(s2, "movie.mp4").exists(), true);
            eq("cleanup 当前新part保留", keepPart.exists(), true);
            eq("cleanup 当前超时part删除", oldKeepPart.exists(), false);
            // 第二次不传 keepDir：当前会话里剩下的 part 也按旧会话遗留清掉
            int[] r2 = RecordFileGuard.cleanupTree(root, null, System.currentTimeMillis(),
                    RecordFileGuard.STALE_PART_MS);
            eq("cleanup 二次清掉剩余part", r2[0], 1);
            eq("cleanup 二次无空片", r2[1], 0);
            eq("cleanup 二次part已删", keepPart.exists(), false);
            int[] r3 = RecordFileGuard.cleanupTree(root, null, System.currentTimeMillis(),
                    RecordFileGuard.STALE_PART_MS);
            eq("cleanup 三次无残留", r3[0] + r3[1], 0);
            eq("cleanup null目录", RecordFileGuard.cleanupTree(null, null, 0, 0)[0], 0);
            File nonSession = new File(root, "not_a_session");
            nonSession.mkdirs();
            write(new File(nonSession, "x.mp4.part"), 1);
            RecordFileGuard.cleanupTree(root, null, System.currentTimeMillis(), RecordFileGuard.STALE_PART_MS);
            eq("cleanup 非会话目录不碰", new File(nonSession, "x.mp4.part").exists(), true);
        } finally {
            deleteTree(tmpRoot);
        }

        System.out.println("TestRecordFileGuard pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

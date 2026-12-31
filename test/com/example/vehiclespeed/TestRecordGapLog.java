package com.example.vehiclespeed;

import java.util.Calendar;
import java.util.List;

/** host JVM 单测：v3.150 录像缺失时段台账（解析/合并/去重/截断/展示文案） */
public final class TestRecordGapLog {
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

    private static long at(int y, int mo, int d, int h, int mi, int s) {
        Calendar c = Calendar.getInstance();
        c.set(y, mo - 1, d, h, mi, s);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        // parse
        eq("parse null size", RecordGapLog.parse(null).size(), 0);
        eq("parse 空串", RecordGapLog.parse("").size(), 0);
        eq("parse 坏行忽略", RecordGapLog.parse("abc\n1000|2000|ok\n1|x|bad").size(), 1);
        eq("parse 排序", RecordGapLog.parse("3000|4000|b\n1000|2000|a").get(0).reason, "a");
        List<RecordGapLog.Gap> rev = RecordGapLog.parse("5000|1000|r");
        eq("parse 起止写反归一", rev.get(0).startMs, 1000L);
        eq("parse 起止写反end", rev.get(0).endMs, 5000L);
        eq("parse 缺原因兜底", RecordGapLog.parse("1000|2000").get(0).reason, "录制失败");
        eq("duration", new RecordGapLog.Gap(1000, 4500, "x").durationMs(), 3500L);

        // append
        long t0 = at(2026, 12, 31, 12, 30, 0);
        String s1 = RecordGapLog.append("", t0, t0 + 5000, "相机被占用", 100);
        eq("append 单条", RecordGapLog.parse(s1).size(), 1);
        eq("append 起点", RecordGapLog.parse(s1).get(0).startMs, t0);
        eq("append 原因", RecordGapLog.parse(s1).get(0).reason, "相机被占用");
        eq("append 短于1s忽略", RecordGapLog.append("", t0, t0 + 999, "x", 100), "");
        eq("append 零长度忽略", RecordGapLog.append("", t0, t0, "x", 100), "");
        eq("append 写反也记录", RecordGapLog.parse(
                RecordGapLog.append("", t0 + 3000, t0, "x", 100)).size(), 1);
        eq("append 写反起点", RecordGapLog.parse(
                RecordGapLog.append("", t0 + 3000, t0, "x", 100)).get(0).startMs, t0);

        // 合并：间隔 ≤2s 合并
        String m1 = RecordGapLog.append(s1, t0 + 7000, t0 + 10000, "相机被占用", 100);
        eq("合并相邻1条", RecordGapLog.parse(m1).size(), 1);
        eq("合并相邻起", RecordGapLog.parse(m1).get(0).startMs, t0);
        eq("合并相邻止", RecordGapLog.parse(m1).get(0).endMs, t0 + 10000);
        String m2 = RecordGapLog.append(m1, t0 + 20000, t0 + 25000, "写入失败", 100);
        eq("间隔大不合并", RecordGapLog.parse(m2).size(), 2);
        // 原因去重拼接（最多 3 段）
        String m3 = RecordGapLog.append(m1, t0 + 6000, t0 + 8000, "写入失败", 100);
        eq("合并原因拼接", RecordGapLog.parse(m3).get(0).reason, "相机被占用 / 写入失败");
        String m4 = RecordGapLog.append(m3, t0 + 9000, t0 + 10500, "原因三", 100);
        String m5 = RecordGapLog.append(m4, t0 + 9000, t0 + 10600, "原因四", 100);
        eq("合并原因最多3段", RecordGapLog.parse(m5).get(0).reason,
                "相机被占用 / 写入失败 / 原因三");

        // 原因净化
        String clean = RecordGapLog.append("", t0, t0 + 2000, "a|b\nc", 100);
        eq("原因去竖线换行", RecordGapLog.parse(clean).get(0).reason, "a/b c");
        String longR = "一二三四五六七八九十".repeat(6);
        eq("原因截断40", RecordGapLog.parse(
                RecordGapLog.append("", t0, t0 + 2000, longR, 100)).get(0).reason.length(), 40);

        // 截断：只留最近 maxEntries 条
        String many = "";
        for (int i = 0; i < 5; i++) {
            long st = t0 + i * 100_000L;
            many = RecordGapLog.append(many, st, st + 3000, "r" + i, 3);
        }
        List<RecordGapLog.Gap> kept = RecordGapLog.parse(many);
        eq("maxEntries 保留3条", kept.size(), 3);
        eq("maxEntries 丢最旧", kept.get(0).reason, "r2");
        eq("maxEntries 留最新", kept.get(2).reason, "r4");

        // 日期与文案
        long t1 = at(2026, 12, 31, 12, 30, 0);
        long t2 = at(2026, 12, 31, 12, 35, 10);
        eq("dateKey", RecordGapLog.dateKey(t1), "2026-12-31");
        eq("gapsOnDate 命中", RecordGapLog.gapsOnDate(
                RecordGapLog.parse(RecordGapLog.append("", t1, t2, "相机被占用", 10)),
                "2026-12-31").size(), 1);
        eq("gapsOnDate 未命中", RecordGapLog.gapsOnDate(
                RecordGapLog.parse(RecordGapLog.append("", t1, t2, "x", 10)),
                "2027-01-01").size(), 0);
        RecordGapLog.Gap g = new RecordGapLog.Gap(t1, t2, "相机被占用");
        eq("describe 同日", RecordGapLog.describe(g), "12:30:00–12:35:10（5分10秒）· 相机被占用");
        eq("rowText 前缀", RecordGapLog.rowText(g).startsWith("⚠ 录像缺失 "), true);
        RecordGapLog.Gap g2 = new RecordGapLog.Gap(t1, t1 + 65_000, "x");
        eq("describe 1分5秒", RecordGapLog.describe(g2), "12:30:00–12:31:05（1分5秒）· x");
        long t3 = at(2026, 12, 31, 13, 0, 0);
        eq("describe 整分", RecordGapLog.describe(new RecordGapLog.Gap(t1, t3, "x")),
                "12:30:00–13:00:00（30分）· x");
        long t4 = at(2026, 12, 31, 14, 30, 0);
        eq("describe 小时", RecordGapLog.describe(new RecordGapLog.Gap(t1, t4, "x")),
                "12:30:00–14:30:00（2小时）· x");
        long t5 = at(2027, 1, 1, 0, 10, 0);
        eq("describe 跨天", RecordGapLog.describe(new RecordGapLog.Gap(
                at(2026, 12, 31, 23, 50, 0), t5, "x")),
                "12-31 23:50–01-01 00:10（20分）· x");
        eq("durationText 秒", RecordGapLog.durationText(45_000), "45秒");
        eq("durationText 分秒", RecordGapLog.durationText(125_000), "2分5秒");
        eq("durationText 小时分", RecordGapLog.durationText(3_725_000), "1小时2分");
        eq("durationText 天", RecordGapLog.durationText(90_000_000), "1天1小时");
        eq("durationText 负", RecordGapLog.durationText(-5), "0秒");

        System.out.println("TestRecordGapLog pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

package com.example.vehiclespeed;

/** host JVM 单测：v3.148 录制命名规范与回放解析 */
public final class TestMediaName {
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

    public static void main(String[] args) {
        // 命名生成
        eq("quad DASH", MediaName.quadFileName("20261231_122600", "DASH"),
                "20261231_122600_DASH.mp4");
        eq("quad QUAD 小写归一", MediaName.quadFileName("20261231_122600", "quad"),
                "20261231_122600_QUAD.mp4");
        eq("quad mode 空", MediaName.quadFileName("20261231_122600", ""),
                "20261231_122600_QUAD.mp4");
        eq("sentry front", MediaName.sentryFileName("20261231_122600", "front"),
                "20261231_122600_SENTRY_FRONT.mp4");
        eq("sentry rear 大写", MediaName.sentryFileName("20261231_122600", "REAR"),
                "20261231_122600_SENTRY_REAR.mp4");
        eq("sentry left", MediaName.sentryFileName("20261231_122600", "left"),
                "20261231_122600_SENTRY_LEFT.mp4");
        eq("sentry right", MediaName.sentryFileName("20261231_122600", "right"),
                "20261231_122600_SENTRY_RIGHT.mp4");
        eq("sentry 空 tag", MediaName.sentryFileName("20261231_122600", null),
                "20261231_122600_SENTRY_CH.mp4");

        // 时间显示
        eq("显示时间", MediaName.displayTime("20261231_122600"), "2026-12-31 12:26:00");
        eq("非时间目录原样", MediaName.displayTime("random_dir"), "random_dir");
        eq("null → 空", MediaName.displayTime(null), "");

        // 来源标签（新命名）
        eq("新 前", MediaName.sourceLabel("20261231_122600_SENTRY_FRONT.mp4"), "前");
        eq("新 后", MediaName.sourceLabel("20261231_122600_SENTRY_REAR.mp4"), "后");
        eq("新 左", MediaName.sourceLabel("20261231_122600_SENTRY_LEFT.mp4"), "左");
        eq("新 右", MediaName.sourceLabel("20261231_122600_SENTRY_RIGHT.mp4"), "右");
        eq("新 行车", MediaName.sourceLabel("20261231_122600_DASH.mp4"), "行车记录");
        eq("新 四向", MediaName.sourceLabel("20261231_122600_QUAD.mp4"), "四向合成");
        // 旧命名兼容
        eq("旧 front", MediaName.sourceLabel("front.mp4"), "前");
        eq("旧 rear", MediaName.sourceLabel("rear.mp4"), "后");
        eq("旧 left", MediaName.sourceLabel("left.mp4"), "左");
        eq("旧 right", MediaName.sourceLabel("right.mp4"), "右");
        eq("旧 dc", MediaName.sourceLabel("dc.mp4"), "行车记录");
        eq("旧 quad", MediaName.sourceLabel("quad.mp4"), "四向合成");
        eq("未知去扩展", MediaName.sourceLabel("extra_clip.mp4"), "extra_clip");
        eq("未知无扩展", MediaName.sourceLabel("abc"), "abc");

        // 排序优先级
        eq("priority 行车最前", MediaName.sourcePriority("20261231_122600_DASH.mp4"), 0);
        eq("priority 四向次之", MediaName.sourcePriority("20261231_122600_QUAD.mp4"), 1);
        eq("priority 前2", MediaName.sourcePriority("20261231_122600_SENTRY_FRONT.mp4"), 2);
        eq("priority 后3", MediaName.sourcePriority("20261231_122600_SENTRY_REAR.mp4"), 3);
        eq("priority 左4", MediaName.sourcePriority("20261231_122600_SENTRY_LEFT.mp4"), 4);
        eq("priority 右5", MediaName.sourcePriority("20261231_122600_SENTRY_RIGHT.mp4"), 5);
        eq("priority 旧 quad 同 1", MediaName.sourcePriority("quad.mp4"), 1);
        eq("priority 其他末位", MediaName.sourcePriority("other.mp4"), 9);

        // 旧名识别
        eq("legacy dc", MediaName.isLegacyName("dc.mp4"), true);
        eq("legacy front", MediaName.isLegacyName("front.mp4"), true);
        eq("new 非 legacy", MediaName.isLegacyName("20261231_122600_DASH.mp4"), false);

        System.out.println("TestMediaName pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

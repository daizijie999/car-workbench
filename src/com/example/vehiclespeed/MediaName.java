package com.example.vehiclespeed;

/**
 * v3.148 录制文件命名与回放展示规范（纯 Java，host JVM 可测）。
 *
 * 新命名（仅新录制生效，旧文件保持原名可继续回放/清理）：
 *   哨兵单路：<会话时间戳>_SENTRY_FRONT/REAR/LEFT/RIGHT.mp4
 *   行车记录：<会话时间戳>_DASH.mp4（每个分段目录各自带该段起始时间戳）
 *   四向合成：<会话时间戳>_QUAD.mp4
 * 规则：纯 ASCII、无冒号/空格，时间优先可排序；会话目录名仍为 yyyyMMdd_HHmmss。
 * 回放页按文件名解析中文来源标签。
 */
public final class MediaName {

    private MediaName() {
    }

    /** 四向/行车记录文件：<目录时间戳>_<MODE>.mp4（MODE 如 DASH / QUAD） */
    public static String quadFileName(String dirName, String mode) {
        String m = mode == null || mode.isEmpty() ? "QUAD" : mode.trim().toUpperCase(java.util.Locale.ROOT);
        return dirName + "_" + m + ".mp4";
    }

    /** 哨兵单路文件：<目录时间戳>_SENTRY_<TAG>.mp4（tag=front/rear/left/right） */
    public static String sentryFileName(String dirName, String tag) {
        String t = tag == null || tag.isEmpty() ? "CH" : tag.trim().toUpperCase(java.util.Locale.ROOT);
        return dirName + "_SENTRY_" + t + ".mp4";
    }

    /** 会话目录名 yyyyMMdd_HHmmss → 可读时间 yyyy-MM-dd HH:mm:ss；不匹配原样返回 */
    public static String displayTime(String dirName) {
        if (dirName == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})").matcher(dirName);
        if (m.find()) {
            return m.group(1) + "-" + m.group(2) + "-" + m.group(3)
                    + " " + m.group(4) + ":" + m.group(5) + ":" + m.group(6);
        }
        return dirName;
    }

    /** 回放来源中文标签：前/后/左/右/行车记录/四向合成；未知回退原文件名（去扩展名） */
    public static String sourceLabel(String fileName) {
        String low = fileName == null ? "" : fileName.toLowerCase(java.util.Locale.ROOT);
        if (low.endsWith("front.mp4") || low.contains("_sentry_front")) {
            return "前";
        }
        if (low.endsWith("rear.mp4") || low.contains("_sentry_rear")) {
            return "后";
        }
        if (low.endsWith("left.mp4") || low.contains("_sentry_left")) {
            return "左";
        }
        if (low.endsWith("right.mp4") || low.contains("_sentry_right")) {
            return "右";
        }
        if (low.equals("quad.mp4") || low.contains("_quad")) {
            return "四向合成";
        }
        if (low.equals("dc.mp4") || low.contains("_dash") || low.contains("_dc.")) {
            return "行车记录";
        }
        int dot = low.lastIndexOf('.');
        return dot > 0 ? (fileName != null ? fileName.substring(0, dot) : "") : (fileName == null ? "" : fileName);
    }

    /** 回放数据源排序优先级：行车 > 四向 > 前 > 后 > 左 > 右 > 其他 */
    public static int sourcePriority(String fileName) {
        String l = sourceLabel(fileName);
        if ("行车记录".equals(l)) {
            return 0;
        }
        if ("四向合成".equals(l)) {
            return 1;
        }
        if ("前".equals(l)) {
            return 2;
        }
        if ("后".equals(l)) {
            return 3;
        }
        if ("左".equals(l)) {
            return 4;
        }
        if ("右".equals(l)) {
            return 5;
        }
        return 9;
    }

    /** 是否旧版固定名（用于兼容判断/测试） */
    public static boolean isLegacyName(String fileName) {
        String low = fileName == null ? "" : fileName.toLowerCase(java.util.Locale.ROOT);
        return low.equals("dc.mp4") || low.equals("quad.mp4") || low.equals("front.mp4")
                || low.equals("rear.mp4") || low.equals("left.mp4") || low.equals("right.mp4");
    }
}

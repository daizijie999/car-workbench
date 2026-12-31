package com.example.vehiclespeed;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * v3.150：录像缺失时段台账（纯 Java，host JVM 可测）。
 *
 * 行车记录仪启动失败（相机被占用/编码器无画面）、录制中断流、写入失败等导致
 * 某段时间没有录像时，记录 [startMs, endMs) + 原因；回放页按日期分组在该时间段
 * 前插入「⚠ 录像缺失 12:30:00–12:35:10（5分10秒）· 原因」提示。
 *
 * 序列化：每行一条 {@code startMs|endMs|reason}（reason 内不允许 | 与换行）。
 * 合并规则：按开始时间排序；与上一条重叠或间隔 ≤ MERGE_GAP_MS 则合并为一条，
 * 起止取并集，原因去重后用「 / 」拼接（最多保留 3 个）。只保留最近 maxEntries 条。
 */
public final class RecordGapLog {

    private RecordGapLog() {
    }

    /** 相邻/重叠缺失合并阈值：两次失败尝试间隔 ≤2s 视为同一段缺失 */
    public static final long MERGE_GAP_MS = 2000L;

    /** 单次缺失短于 1s 不记（起录瞬时抖动不值得提示） */
    public static final long MIN_GAP_MS = 1000L;

    /** 默认最多保留的缺失条数 */
    public static final int MAX_ENTRIES = 100;

    public static final class Gap {
        public final long startMs;
        public final long endMs;
        public final String reason;

        public Gap(long startMs, long endMs, String reason) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.reason = reason == null || reason.isEmpty() ? "录制失败" : reason;
        }

        public long durationMs() {
            return Math.max(0L, endMs - startMs);
        }

        @Override
        public String toString() {
            return startMs + "|" + endMs + "|" + reason;
        }
    }

    private static String cleanReason(String reason) {
        if (reason == null) {
            return "录制失败";
        }
        String r = reason.replace('|', '/').replace('\n', ' ').replace('\r', ' ').trim();
        if (r.length() > 40) {
            r = r.substring(0, 40);
        }
        return r.isEmpty() ? "录制失败" : r;
    }

    /** 解析台账文本（坏行忽略） */
    public static List<Gap> parse(String log) {
        List<Gap> out = new ArrayList<>();
        if (log == null || log.isEmpty()) {
            return out;
        }
        for (String line : log.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] p = line.split("\\|", 3);
            if (p.length < 2) {
                continue;
            }
            try {
                long s = Long.parseLong(p[0].trim());
                long e = Long.parseLong(p[1].trim());
                if (e < s) {
                    long t = s;
                    s = e;
                    e = t;
                }
                String reason = p.length > 2 ? p[2] : "";
                out.add(new Gap(s, e, cleanReason(reason)));
            } catch (Exception ignore) {
            }
        }
        Collections.sort(out, Comparator.comparingLong(g -> g.startMs));
        return out;
    }

    /** 序列化（已按时间排序） */
    public static String serialize(List<Gap> gaps) {
        StringBuilder sb = new StringBuilder();
        for (Gap g : gaps) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(g.startMs).append('|').append(g.endMs).append('|')
                    .append(cleanReason(g.reason));
        }
        return sb.toString();
    }

    private static String mergeReason(String a, String b) {
        if (a == null || a.isEmpty()) {
            return b;
        }
        if (b == null || b.isEmpty() || a.equals(b)) {
            return a;
        }
        // 原因去重拼接，最多 3 段
        String[] parts = (a + " / " + b).split(" / ");
        List<String> uniq = new ArrayList<>();
        for (String p : parts) {
            if (!uniq.contains(p)) {
                uniq.add(p);
            }
        }
        if (uniq.size() > 3) {
            uniq = new ArrayList<>(uniq.subList(0, 3));
        }
        return String.join(" / ", uniq);
    }

    /** 合并排序 + 相邻合并（不截断）；对外暴露便于测试 */
    public static List<Gap> normalize(List<Gap> gaps) {
        List<Gap> sorted = new ArrayList<>();
        if (gaps != null) {
            for (Gap g : gaps) {
                if (g != null) {
                    sorted.add(new Gap(Math.min(g.startMs, g.endMs), Math.max(g.startMs, g.endMs),
                            g.reason));
                }
            }
        }
        Collections.sort(sorted, Comparator.comparingLong(g -> g.startMs));
        List<Gap> out = new ArrayList<>();
        for (Gap g : sorted) {
            if (!out.isEmpty()) {
                Gap last = out.get(out.size() - 1);
                if (g.startMs <= last.endMs + MERGE_GAP_MS) {
                    long ns = last.startMs;
                    long ne = Math.max(last.endMs, g.endMs);
                    String nr = mergeReason(last.reason, g.reason);
                    out.set(out.size() - 1, new Gap(ns, ne, nr));
                    continue;
                }
            }
            out.add(g);
        }
        return out;
    }

    /**
     * 追加一条缺失记录并返回新的台账文本：
     * 短于 MIN_GAP_MS 的忽略；与原记录合并；超量时丢最旧。
     */
    public static String append(String log, long startMs, long endMs, String reason, int maxEntries) {
        List<Gap> list = parse(log);
        if (endMs > startMs) {
            if (endMs - startMs >= MIN_GAP_MS) {
                list.add(new Gap(startMs, endMs, cleanReason(reason)));
            }
        } else if (endMs == startMs) {
            // 零长度不记
        } else {
            // 起止写反按交换处理
            if (startMs - endMs >= MIN_GAP_MS) {
                list.add(new Gap(endMs, startMs, cleanReason(reason)));
            }
        }
        List<Gap> norm = normalize(list);
        int max = maxEntries > 0 ? maxEntries : MAX_ENTRIES;
        if (norm.size() > max) {
            norm = new ArrayList<>(norm.subList(norm.size() - max, norm.size()));
        }
        return serialize(norm);
    }

    private static String fmt(String pattern, long ms) {
        return new SimpleDateFormat(pattern, Locale.US).format(new Date(ms));
    }

    /** 日期分组键 yyyy-MM-dd（本地时区） */
    public static String dateKey(long ms) {
        return fmt("yyyy-MM-dd", ms);
    }

    /** 某日期（yyyy-MM-dd）内重叠的缺失条数/列表 */
    public static List<Gap> gapsOnDate(List<Gap> gaps, String day) {
        List<Gap> out = new ArrayList<>();
        if (gaps == null || day == null) {
            return out;
        }
        for (Gap g : gaps) {
            if (day.equals(dateKey(g.startMs)) || day.equals(dateKey(g.endMs))) {
                out.add(g);
            }
        }
        return out;
    }

    /** 时长可读：N天/N小时N分/N分N秒/N秒 */
    public static String durationText(long ms) {
        long s = Math.max(0L, ms / 1000L);
        if (s < 60) {
            return s + "秒";
        }
        long m = s / 60;
        long rs = s % 60;
        if (m < 60) {
            return rs > 0 ? m + "分" + rs + "秒" : m + "分";
        }
        long h = m / 60;
        long rm = m % 60;
        if (h < 24) {
            return rm > 0 ? h + "小时" + rm + "分" : h + "小时";
        }
        long d = h / 24;
        long rh = h % 24;
        return rh > 0 ? d + "天" + rh + "小时" : d + "天";
    }

    /** 缺失时段行文案：12:30:00–12:35:10（5分10秒）· 原因（跨天带日期） */
    public static String describe(Gap g) {
        if (g == null) {
            return "";
        }
        String sameDay = dateKey(g.startMs).equals(dateKey(g.endMs))
                ? fmt("HH:mm:ss", g.startMs) + "–" + fmt("HH:mm:ss", g.endMs)
                : fmt("MM-dd HH:mm", g.startMs) + "–" + fmt("MM-dd HH:mm", g.endMs);
        return sameDay + "（" + durationText(Math.max(0L, g.endMs - g.startMs)) + "）· " + g.reason;
    }

    /** 回放行文案：⚠ 录像缺失 … */
    public static String rowText(Gap g) {
        return "⚠ 录像缺失 " + describe(g);
    }
}

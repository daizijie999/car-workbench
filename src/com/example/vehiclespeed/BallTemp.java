package com.example.vehiclespeed;

import java.util.Locale;

/**
 * v3.153：悬浮球车内/车外温度解析与格式化（纯 Java，host JVM 可测）。
 *
 * 属性依据：
 *   车内温度   HZ_INSIDE_TEMP        559943563 (0x21600F8B, FLOAT, area 0, ON_CHANGE, dump 存在)
 *   车内有效位 HZ_INSIDE_TEMP_VALID  557844123 (0x2140069B, INT32, area 0, dump 存在；1=有效 0=无效)
 *   车外温度   HZ_OUTSIDE_TEMP       559945996 (0x2160190C, FLOAT, area 0, ON_CHANGE, dump 存在)
 *   后备车外温 ENV_OUTSIDE_TEMPERATURE 291505923 (标准属性, FLOAT, READ, ON_CHANGE, dump 存在)
 *
 * 统一按 ℃ 解释，合理区间 [-40, 85]；超范围/无效显示 "--"。
 */
public final class BallTemp {

    private BallTemp() {
    }

    public static final long P_INSIDE = 559943563L;
    public static final long P_INSIDE_VALID = 557844123L;
    public static final long P_OUTSIDE = 559945996L;
    public static final long P_OUTSIDE_STD = 291505923L;
    public static final long[] SUB_PROPS = {P_INSIDE, P_INSIDE_VALID, P_OUTSIDE, P_OUTSIDE_STD};

    public static final double MIN_C = -40.0;
    public static final double MAX_C = 85.0;

    /** 取 JSON 中 "key":[ 数组的首个数值；无/空/非法返回 null */
    public static Double firstNumber(String json, String key) {
        if (json == null || key == null) {
            return null;
        }
        String needle = "\"" + key + "\":[";
        int i = json.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int s = i + needle.length();
        int e = s;
        while (e < json.length()) {
            char ch = json.charAt(e);
            if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+' || ch == '.'
                    || ch == 'e' || ch == 'E') {
                e++;
            } else {
                break;
            }
        }
        if (e == s) {
            return null;
        }
        try {
            double v = Double.parseDouble(json.substring(s, e));
            return (Double.isNaN(v) || Double.isInfinite(v)) ? null : v;
        } catch (Throwable ignore) {
            return null;
        }
    }

    /** 属性事件 JSON（"float":[...] / "int32":[...]）取温度 */
    public static Double parseEventTemp(String json) {
        Double v = firstNumber(json, "float");
        if (v == null) {
            v = firstNumber(json, "int32");
        }
        return v;
    }

    /** getRawProp JSON（"floatValues":[...] / "int32Values":[...]）取温度 */
    public static Double parseRawTemp(String json) {
        Double v = firstNumber(json, "floatValues");
        if (v == null) {
            v = firstNumber(json, "int32Values");
        }
        return v;
    }

    /** 属性事件 JSON 取整数标志（int32[0]，无则退回 float[0] 四舍五入） */
    public static Integer parseEventInt(String json) {
        Double v = firstNumber(json, "int32");
        if (v == null) {
            v = firstNumber(json, "float");
        }
        return v == null ? null : (int) Math.round(v);
    }

    /** getRawProp JSON 取整数标志（int32Values[0] 优先，退回 floatValues[0]） */
    public static Integer parseRawInt(String json) {
        Double v = firstNumber(json, "int32Values");
        if (v == null) {
            v = firstNumber(json, "floatValues");
        }
        return v == null ? null : (int) Math.round(v);
    }

    /** 事件 JSON 的 prop 字段（十进制 long）；解析失败返回 -1 */
    public static long parseProp(String json) {
        if (json == null) {
            return -1L;
        }
        String needle = "\"prop\":";
        int i = json.indexOf(needle);
        if (i < 0) {
            return -1L;
        }
        int s = i + needle.length();
        while (s < json.length() && json.charAt(s) == ' ') {
            s++;
        }
        int e = s;
        while (e < json.length() && (json.charAt(e) >= '0' && json.charAt(e) <= '9')) {
            e++;
        }
        if (e == s) {
            return -1L;
        }
        try {
            return Long.parseLong(json.substring(s, e));
        } catch (Throwable ignore) {
            return -1L;
        }
    }

    /** 温度是否在合理区间（℃） */
    public static boolean validTemp(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v) && v >= MIN_C && v <= MAX_C;
    }

    /**
     * 车内温度可用性：值必须在合理区间；有效位 flag 为 0 时视为无效，1 或未知(null/其他)按值区间判定
     * （避免 ROM 未维护该标志时误显示 "--"）。
     */
    public static boolean acceptInside(Integer flag, double temp) {
        if (!validTemp(temp)) {
            return false;
        }
        if (flag != null && flag == 0) {
            return false;
        }
        return true;
    }

    /** 展示格式：1 位小数 + °，如 23.5° / -5.0°；无效返回 "--" */
    public static String fmt(double v) {
        if (!validTemp(v)) {
            return "--";
        }
        double r = Math.round(v * 10.0) / 10.0;
        if (Math.abs(r) < 0.05) {
            r = 0.0; // 避免 -0.0
        }
        return String.format(Locale.US, "%.1f°", r);
    }
}

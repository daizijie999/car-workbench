package com.example.vehiclespeed;

/** host JVM 单测：v3.153 悬浮球车内/车外温度解析、有效位、格式化 */
public final class TestBallTemp {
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
        // 常量
        eq("P_INSIDE", BallTemp.P_INSIDE, 559943563L);
        eq("P_INSIDE_VALID", BallTemp.P_INSIDE_VALID, 557844123L);
        eq("P_OUTSIDE", BallTemp.P_OUTSIDE, 559945996L);
        eq("P_OUTSIDE_STD", BallTemp.P_OUTSIDE_STD, 291505923L);
        eq("SUB_PROPS 4个", BallTemp.SUB_PROPS.length, 4);

        // 事件解析（float / int32）
        eq("event float", BallTemp.parseEventTemp(
                "{\"t\":\"ev\",\"prop\":559943563,\"areaId\":0,\"int32\":[],\"float\":[23.5]}"), 23.5);
        eq("event int32 兜底", BallTemp.parseEventTemp(
                "{\"int32\":[21],\"float\":[]}"), 21.0);
        eq("event 空数组", BallTemp.parseEventTemp(
                "{\"int32\":[],\"float\":[]}"), null);
        eq("event null", BallTemp.parseEventTemp(null), null);
        eq("event 坏 JSON", BallTemp.parseEventTemp("{\"float\":[abc]}"), null);
        eq("event 负温度", BallTemp.parseEventTemp("{\"float\":[-5.5]}"), -5.5);

        // getRawProp 解析（floatValues / int32Values）
        eq("raw float", BallTemp.parseRawTemp(
                "{\"int32Values\":[],\"floatValues\":[18.25]}"), 18.25);
        eq("raw int32 兜底", BallTemp.parseRawTemp(
                "{\"int32Values\":[24],\"floatValues\":[]}"), 24.0);
        eq("raw 都空", BallTemp.parseRawTemp(
                "{\"int32Values\":[],\"floatValues\":[]}"), null);
        eq("raw null", BallTemp.parseRawTemp(null), null);

        // 有效位解析
        eq("eventInt", BallTemp.parseEventInt("{\"int32\":[1],\"float\":[]}"), 1);
        eq("eventInt 兜底float", BallTemp.parseEventInt("{\"int32\":[],\"float\":[0.0]}"), 0);
        eq("eventInt 无", BallTemp.parseEventInt("{\"int32\":[]}"), null);
        eq("rawInt", BallTemp.parseRawInt("{\"int32Values\":[0]}"), 0);
        eq("rawInt 兜底", BallTemp.parseRawInt("{\"int32Values\":[],\"floatValues\":[1.0]}"), 1);
        eq("rawInt 无", BallTemp.parseRawInt("{}"), null);

        // prop 提取
        eq("parseProp", BallTemp.parseProp(
                "{\"t\":\"ev\",\"prop\":559945996,\"areaId\":0}"), 559945996L);
        eq("parseProp 空格", BallTemp.parseProp("{\"prop\": 557844123 }"), 557844123L);
        eq("parseProp 缺失", BallTemp.parseProp("{\"areaId\":0}"), -1L);
        eq("parseProp null", BallTemp.parseProp(null), -1L);

        // 合理区间
        eq("valid -40", BallTemp.validTemp(-40.0), true);
        eq("valid 85", BallTemp.validTemp(85.0), true);
        eq("valid -40.1", BallTemp.validTemp(-40.1), false);
        eq("valid 85.1", BallTemp.validTemp(85.1), false);
        eq("valid NaN", BallTemp.validTemp(Double.NaN), false);
        eq("valid Inf", BallTemp.validTemp(Double.POSITIVE_INFINITY), false);
        eq("valid 0", BallTemp.validTemp(0.0), true);

        // 车内有效位
        eq("inside flag null 温度有效", BallTemp.acceptInside(null, 23.5), true);
        eq("inside flag 1", BallTemp.acceptInside(1, 23.5), true);
        eq("inside flag 0 无效", BallTemp.acceptInside(0, 23.5), false);
        eq("inside flag 其他忽略", BallTemp.acceptInside(2, 23.5), true);
        eq("inside flag 1 温度超界", BallTemp.acceptInside(1, 200.0), false);
        eq("inside flag 0 温度有效也无效", BallTemp.acceptInside(0, 22.0), false);

        // 展示格式（1 位小数）
        eq("fmt 23.5", BallTemp.fmt(23.5), "23.5°");
        eq("fmt 23.46 四舍五入", BallTemp.fmt(23.46), "23.5°");
        eq("fmt 22", BallTemp.fmt(22.0), "22.0°");
        eq("fmt -5", BallTemp.fmt(-5.0), "-5.0°");
        eq("fmt -0.04 归零", BallTemp.fmt(-0.04), "0.0°");
        eq("fmt 0", BallTemp.fmt(0.0), "0.0°");
        eq("fmt 85", BallTemp.fmt(85.0), "85.0°");
        eq("fmt -40", BallTemp.fmt(-40.0), "-40.0°");
        eq("fmt 超界", BallTemp.fmt(85.1), "--");
        eq("fmt NaN", BallTemp.fmt(Double.NaN), "--");
        eq("fmt Inf", BallTemp.fmt(Double.NEGATIVE_INFINITY), "--");

        System.out.println("TestBallTemp pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

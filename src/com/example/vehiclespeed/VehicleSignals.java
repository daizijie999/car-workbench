package com.example.vehiclespeed;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * v3.148 统一车辆属性读取出口（方案 B 最小版）。
 *
 * 口径：所有调用方共用同一组属性 ID 与数组解析规则——
 *  - 优先 floatValues[0]，其次 int32Values[0]（兼容 HZ/标准 INFO 属性不同 HAL 返回形态）；
 *  - 读取失败/无值统一返回 NaN（浮点）或 -1（整型，兼容行程采样既有约定），不抛异常。
 * 面板能量卡（EngineCtl.readEnergy）与行程电池容量（TripRecorder/CapacityEstimator）共用此处。
 */
public final class VehicleSignals {

    // ---- 车辆属性 ID（与 docs/vhal-property-evidence.md 对齐，禁止散落魔数）----
    public static final long P_SOC = 559941152L;               // HZ_STATE_CHARGE（float %）
    public static final long P_ENERGY_KWH = 559941213L;        // HZ_BMS8_STATEOFENERGY（float kWh，面板同源）
    public static final long P_SPEED = 559941197L;             // HZ_SPEED_STATUS（float km/h）
    public static final long P_GEAR = 557844012L;              // HZ_GEAR_STATUS（int）
    public static final long P_POWER = 557844094L;             // HZ_POWER_MODE（int）
    public static final long P_FUEL_LEVEL = 559941122L;        // HZ_FUEL_LEVEL
    public static final long P_FUEL_CONSUME = 559941221L;      // HZ_FUEL_CONSUMPTION_THIS
    public static final long P_KEY_BATTERY = 559940943L;       // HZ_BEC_BLE_SMART_KEY_BATTERY_LEVEL
    public static final long INFO_EV_BATTERY_CAPACITY = 291504390L; // 标准 INFO：电池容量（Wh，float）
    public static final long EV_BATTERY_LEVEL = 291504905L;    // 标准：剩余电量（Wh，float）
    public static final long INFO_FUEL_CAPACITY = 291504388L;  // 标准 INFO：油箱容量（mL，float）

    private VehicleSignals() {
    }

    /** 读取浮点属性（floatValues[0] 优先，回退 int32Values[0]）；失败返回 NaN */
    public static double readFloat(IVehicleBridge b, long propId) {
        if (b == null) {
            return Double.NaN;
        }
        try {
            String raw = b.getRawProp(propId, 0);
            return parseDouble(raw);
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    /** 读取整型属性（int32Values[0] 优先，回退 floatValues[0] 取整）；失败返回 -1 */
    public static int readInt(IVehicleBridge b, long propId) {
        if (b == null) {
            return -1;
        }
        try {
            String raw = b.getRawProp(propId, 0);
            JSONObject o = new JSONObject(raw == null ? "" : raw);
            JSONArray ia = o.optJSONArray("int32Values");
            if (ia != null && ia.length() > 0) {
                return (int) ia.optDouble(0, Double.NaN);
            }
            JSONArray fa = o.optJSONArray("floatValues");
            if (fa != null && fa.length() > 0) {
                double d = fa.optDouble(0, Double.NaN);
                return Double.isNaN(d) ? -1 : (int) d;
            }
        } catch (Throwable ignore) {
        }
        return -1;
    }

    /** 解析 getRawProp 返回 JSON 中的数值（floatValues 优先，回退 int32Values）；失败 NaN */
    public static double parseDouble(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Double.NaN;
        }
        try {
            JSONObject o = new JSONObject(raw);
            JSONArray fa = o.optJSONArray("floatValues");
            if (fa != null && fa.length() > 0) {
                return fa.optDouble(0, Double.NaN);
            }
            JSONArray ia = o.optJSONArray("int32Values");
            if (ia != null && ia.length() > 0) {
                return ia.optDouble(0, Double.NaN);
            }
        } catch (Throwable ignore) {
        }
        return Double.NaN;
    }

    /** 面板能量卡文本：有效时 "xx.x kWh"，否则 "--" */
    public static String formatEnergyKwh(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return "--";
        }
        return String.format(java.util.Locale.US, "%.1f kWh", v);
    }

    /** 面板/行程统一读取剩余电量（kWh） */
    public static double readEnergyKwh(IVehicleBridge b) {
        return readFloat(b, P_ENERGY_KWH);
    }
}

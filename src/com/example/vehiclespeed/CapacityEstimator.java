package com.example.vehiclespeed;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * v3.148 电池容量自校准（纯 Java，host 可单测）。
 *
 * 依据：面板能量状态读取的 HZ_BMS8_STATEOFENERGY（剩余电量 kWh，已验证可用）
 * 与 HZ_STATE_CHARGE（SOC %）满足「容量 ≈ 剩余电量 ÷ (SOC/100)」。
 * 实车 BMS 读数存在采样抖动/充放电滞后，故：
 *  - 仅接受 SOC 20~95%、能量 0.5~250kWh、推算容量 10~150kWh 的样本；
 *  - 取最近最多 21 个样本的中位数，要求 ≥5 个样本、时间跨度 ≥30s、最大相对偏差 ≤15%；
 *  - 满足才输出稳定结果，否则返回 null（沿用其他来源，不覆盖错误值）。
 */
public final class CapacityEstimator {

    public static final double SOC_MIN = 20.0;
    public static final double SOC_MAX = 95.0;
    public static final double ENERGY_MIN = 0.5;
    public static final double ENERGY_MAX = 250.0;
    public static final double CAP_MIN = 10.0;
    public static final double CAP_MAX = 150.0;
    public static final int MIN_SAMPLES = 5;
    public static final int MAX_SAMPLES = 21;
    public static final long MIN_SPAN_MS = 30_000L;
    public static final double MAX_SPREAD = 0.15;

    public static final class Result {
        public final double capacityKwh;
        public final int samples;
        public final double spread;
        public final long spanMs;

        Result(double capacityKwh, int samples, double spread, long spanMs) {
            this.capacityKwh = capacityKwh;
            this.samples = samples;
            this.spread = spread;
            this.spanMs = spanMs;
        }
    }

    private final ArrayDeque<double[]> samples = new ArrayDeque<>(); // {monoMs, capKwh, rawSoc, rawEnergy}

    public synchronized void reset() {
        samples.clear();
    }

    public synchronized int sampleCount() {
        return samples.size();
    }

    /** 最近一次推算的原始容量（未稳定时为 NaN），供诊断展示 */
    public synchronized double lastDerivedKwh() {
        double[] last = samples.peekLast();
        return last == null ? Double.NaN : last[1];
    }

    public synchronized double lastSoc() {
        double[] last = samples.peekLast();
        return last == null ? Double.NaN : last[2];
    }

    public synchronized double lastEnergyKwh() {
        double[] last = samples.peekLast();
        return last == null ? Double.NaN : last[3];
    }

    /**
     * 输入一个采样点（monoMs 单调时钟，soc 0~100，energyKwh 剩余电量 kWh）。
     * 样本有效则纳入窗口；满足稳定性条件时返回稳定结果，否则返回 null。
     */
    public synchronized Result add(long monoMs, double soc, double energyKwh) {
        if (!valid(soc, energyKwh)) {
            return evaluate();
        }
        double cap = energyKwh / (soc / 100.0);
        if (!(cap >= CAP_MIN && cap <= CAP_MAX)) {
            return evaluate();
        }
        samples.addLast(new double[]{monoMs, cap, soc, energyKwh});
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
        return evaluate();
    }

    /** 仅基于当前窗口评估（不新增样本）；样本不足/不稳定返回 null */
    public synchronized Result evaluate() {
        if (samples.size() < MIN_SAMPLES) {
            return null;
        }
        double[] caps = new double[samples.size()];
        int i = 0;
        long firstMono = 0;
        long lastMono = 0;
        for (double[] s : samples) {
            caps[i++] = s[1];
            if (i == 1) {
                firstMono = (long) s[0];
            }
            lastMono = (long) s[0];
        }
        long span = lastMono - firstMono;
        if (span < MIN_SPAN_MS) {
            return null;
        }
        Arrays.sort(caps);
        double median = caps[caps.length / 2];
        if (caps.length % 2 == 0) {
            median = (caps[caps.length / 2 - 1] + caps[caps.length / 2]) / 2.0;
        }
        if (!(median >= CAP_MIN && median <= CAP_MAX)) {
            return null;
        }
        double maxDev = 0;
        for (double[] s : samples) {
            maxDev = Math.max(maxDev, Math.abs(s[1] - median));
        }
        double spread = median > 0 ? maxDev / median : 1.0;
        if (spread > MAX_SPREAD) {
            return null;
        }
        return new Result(median, samples.size(), spread, span);
    }

    public static boolean valid(double soc, double energyKwh) {
        if (Double.isNaN(soc) || Double.isInfinite(soc) || soc < SOC_MIN || soc > SOC_MAX) {
            return false;
        }
        if (Double.isNaN(energyKwh) || Double.isInfinite(energyKwh)
                || energyKwh < ENERGY_MIN || energyKwh > ENERGY_MAX) {
            return false;
        }
        return true;
    }
}

package com.example.vehiclespeed;

/** host JVM 单测：v3.148 电池容量能量/SOC 自校准（中位数/采样门槛/离群拒绝） */
public final class TestCapacityEstimator {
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

    private static void near(String name, double got, double want, double tol) {
        boolean ok = Math.abs(got - want) <= tol;
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL " + name + ": got=[" + got + "] want=[" + want + "]");
        }
    }

    public static void main(String[] args) {
        eq("valid soc 边界20", CapacityEstimator.valid(20.0, 10.0), true);
        eq("valid soc 边界95", CapacityEstimator.valid(95.0, 10.0), true);
        eq("soc 19.9 拒绝", CapacityEstimator.valid(19.9, 10.0), false);
        eq("soc 95.1 拒绝", CapacityEstimator.valid(95.1, 10.0), false);
        eq("soc NaN 拒绝", CapacityEstimator.valid(Double.NaN, 10.0), false);
        eq("能量 0.4 拒绝", CapacityEstimator.valid(50.0, 0.4), false);
        eq("能量 250 拒绝(>max)", CapacityEstimator.valid(50.0, 250.1), false);
        eq("能量 NaN 拒绝", CapacityEstimator.valid(50.0, Double.NaN), false);

        CapacityEstimator e = new CapacityEstimator();
        // 4 个样本不足 5 个 → 不给结果
        for (int i = 0; i < 4; i++) {
            eq("样本不足(" + i + ")", e.add(i * 10_000L, 50.0, 20.0), null);
        }
        eq("样本数4", e.sampleCount(), 4);
        // 第 5 个样本 + 时间跨度 40s → 稳定输出 40kWh（20kWh ÷ 50%）
        CapacityEstimator.Result r = e.add(40_000L, 50.0, 20.0);
        eq("5样本稳定", r != null, true);
        if (r != null) {
            near("容量 40", r.capacityKwh, 40.0, 1e-9);
            eq("样本数5", r.samples, 5);
            eq("跨度40s", r.spanMs, 40_000L);
            eq("spread=0", r.spread, 0.0);
        }

        // 中位数抗单点抖动：在 40kWh 基础上一个 44kWh（+10% 内）与一个 43kWh
        CapacityEstimator e2 = new CapacityEstimator();
        double[] energies = {20.0, 20.0, 20.0, 20.0, 22.0}; // 44 / 40 = +10%
        CapacityEstimator.Result r2 = null;
        for (int i = 0; i < 5; i++) {
            r2 = e2.add(i * 10_000L, 50.0, energies[i]);
        }
        eq("带抖动稳定", r2 != null, true);
        if (r2 != null) {
            near("中位数40", r2.capacityKwh, 40.0, 1e-9);
            near("spread 0.1", r2.spread, 0.1, 1e-9);
        }

        // 离群点超出 spread 15% → 不输出
        CapacityEstimator e3 = new CapacityEstimator();
        CapacityEstimator.Result r3 = null;
        double[] en3 = {20.0, 20.0, 20.0, 20.0, 30.0}; // 60 vs 40 = +50% > 15%
        for (int i = 0; i < 5; i++) {
            r3 = e3.add(i * 10_000L, 50.0, en3[i]);
        }
        eq("离群 spread 拒绝", r3, null);
        near("lastDerived 为最近原始值60", e3.lastDerivedKwh(), 60.0, 1e-9);

        // 时间跨度不足 30s → 不输出
        CapacityEstimator e4 = new CapacityEstimator();
        CapacityEstimator.Result r4 = null;
        for (int i = 0; i < 5; i++) {
            r4 = e4.add(i * 5_000L, 60.0, 24.0); // 跨度 20s
        }
        eq("跨度不足拒绝", r4, null);
        // 再补一个样本跨度 30s → 输出 40kWh
        CapacityEstimator.Result r5 = e4.add(30_000L, 60.0, 24.0);
        eq("跨度达标输出", r5 != null, true);
        if (r5 != null) {
            near("容量40(60%/24kWh)", r5.capacityKwh, 40.0, 1e-9);
        }

        // 非法样本不入窗口但保留之前有效样本
        CapacityEstimator e5 = new CapacityEstimator();
        for (int i = 0; i < 5; i++) {
            e5.add(i * 10_000L, 50.0, 20.0);
        }
        eq("非法 soc 不改变样本数", e5.add(60_000L, 5.0, 20.0) != null, true);
        eq("样本数仍5", e5.sampleCount(), 5);
        eq("超范围容量不入窗", e5.add(70_000L, 50.0, 500.0) != null, true);
        eq("样本数仍5-2", e5.sampleCount(), 5);

        // reset
        e5.reset();
        eq("reset 后样本0", e5.sampleCount(), 0);
        eq("reset 后无结果", e5.evaluate(), null);

        System.out.println("TestCapacityEstimator pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

package com.example.vehiclespeed;

import java.io.File;
import java.io.FileOutputStream;

/** host JVM 单测：v3.150 存储写入探测与录制自适应决策 */
public final class TestStorageProbe {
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

    private static StorageProbe.Result res(boolean ok, double mbps) {
        return new StorageProbe.Result(ok, mbps, 10, ok ? "" : "err");
    }

    public static void main(String[] args) throws Exception {
        File root = new File(System.getProperty("java.io.tmpdir"), "probe_" + System.nanoTime());
        try {
            root.mkdirs();
            // 正常目录探测
            StorageProbe.Result r = StorageProbe.probe(root, 256 * 1024);
            eq("probe ok", r.ok, true);
            eq("probe mbps>0", r.mbps > 0, true);
            eq("probe elapsed>0", r.elapsedMs > 0, true);
            int leftover = 0;
            File[] fs = root.listFiles();
            if (fs != null) {
                leftover = fs.length;
            }
            eq("probe 临时文件已删", leftover, 0);
            // 目录不存在会自动创建
            File sub = new File(root, "a/b");
            StorageProbe.Result r2 = StorageProbe.probe(sub, 64 * 1024);
            eq("probe 自动建目录", r2.ok, true);
            eq("probe 自动建目录存在", sub.isDirectory(), true);
            // 目标是普通文件 → 不可作为目录
            File notDir = new File(root, "plain.txt");
            FileOutputStream fo = new FileOutputStream(notDir);
            fo.write(1);
            fo.close();
            StorageProbe.Result r3 = StorageProbe.probe(notDir, 1024);
            eq("probe 非目录失败", r3.ok, false);
            eq("probe 失败mbps=0", r3.mbps, 0.0);
            eq("probe null", StorageProbe.probe(null, 1024).ok, false);
            eq("result toString ok", r.toString().contains("MB/s"), true);
            eq("result toString fail", r3.toString().startsWith("失败:"), true);

            // v3.151：探针残留清理（只删本模块 .rec_probe_*.tmp）
            File probeLeft = new File(root, ".rec_probe_123.tmp");
            File other = new File(root, ".rec_probe_keep.txt");
            fo = new FileOutputStream(probeLeft);
            fo.write(1);
            fo.close();
            fo = new FileOutputStream(other);
            fo.write(1);
            fo.close();
            eq("cleanupLeftovers 删除数", StorageProbe.cleanupLeftovers(root), 1);
            eq("cleanupLeftovers 探针已删", probeLeft.exists(), false);
            eq("cleanupLeftovers 非探针保留", other.exists(), true);
            eq("cleanupLeftovers null", StorageProbe.cleanupLeftovers(null), 0);

            // v3.151：按卷持久缓存编解码
            long t = System.currentTimeMillis();
            StorageProbe.Result fast = new StorageProbe.Result(true, 7.5, 120, "");
            String enc = StorageProbe.encodeCache(root, t, fast);
            eq("encode ok", enc.isEmpty(), false);
            eq("encode 失败不缓存", StorageProbe.encodeCache(root, t,
                    new StorageProbe.Result(false, 0, 5, "e")), "");
            eq("encode null结果", StorageProbe.encodeCache(root, t, null), "");
            StorageProbe.Result hit = StorageProbe.decodeCache(enc, root, t + 1000,
                    StorageProbe.CACHE_TTL_MS);
            eq("decode 命中", hit != null, true);
            eq("decode 值", hit == null ? null : Math.round(hit.mbps * 10) / 10.0, 7.5);
            eq("decode 缓存elapsed=0", hit == null ? -1L : hit.elapsedMs, 0L);
            eq("缓存toString标缓存", hit == null ? "" : hit.toString().contains("缓存"), true);
            eq("普通toString含ms", fast.toString().contains("120ms"), true);
            eq("decode null值", StorageProbe.decodeCache(null, root, t,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("decode 空串", StorageProbe.decodeCache("", root, t,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("decode 坏串", StorageProbe.decodeCache("bad", root, t,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("decode 指纹不符(换盘/换路径)", StorageProbe.decodeCache(enc, sub, t + 1000,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("decode 刚过期", StorageProbe.decodeCache(enc, root,
                    t + StorageProbe.CACHE_TTL_MS + 1, StorageProbe.CACHE_TTL_MS), null);
            eq("decode 边界未过期", StorageProbe.decodeCache(enc, root,
                    t + StorageProbe.CACHE_TTL_MS, StorageProbe.CACHE_TTL_MS) != null, true);
            eq("decode 时间倒流", StorageProbe.decodeCache(enc, root, t - 1,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("decode ttl=0", StorageProbe.decodeCache(enc, root, t + 1, 0), null);
            eq("decode null目录", StorageProbe.decodeCache(enc, null, t + 1,
                    StorageProbe.CACHE_TTL_MS), null);
            eq("fingerprint 非空", StorageProbe.fingerprint(root).contains(root.getAbsolutePath()),
                    true);
            eq("fingerprint 不同目录不同", StorageProbe.fingerprint(root)
                    .equals(StorageProbe.fingerprint(sub)), false);
            eq("cacheKey 前缀", StorageProbe.cacheKey(root).startsWith("probe_"), true);
            eq("cacheKey 稳定", StorageProbe.cacheKey(root), StorageProbe.cacheKey(root));

            // 决策：未探测/快速
            StorageProbe.Decision d0 = StorageProbe.decide(null, 2, 16, false);
            eq("decide null NORMAL", d0.action, StorageProbe.Action.NORMAL);
            eq("decide null tier", d0.tier, 2);
            eq("decide null mbps", d0.mbps, 16);
            StorageProbe.Decision d1 = StorageProbe.decide(res(true, 10.0), 1, 12, false);
            eq("decide 快 NORMAL", d1.action, StorageProbe.Action.NORMAL);
            eq("decide 快 tier", d1.tier, 1);
            eq("decide 快 mbps", d1.mbps, 12);
            eq("decide 边界=SLOW NORMAL",
                    StorageProbe.decide(res(true, StorageProbe.SLOW_MBPS), 2, 16, false).action,
                    StorageProbe.Action.NORMAL);

            // 决策：偏慢 → 降档
            StorageProbe.Decision d2 = StorageProbe.decide(res(true, 3.0), 2, 16, false);
            eq("decide 慢 DEGRADE", d2.action, StorageProbe.Action.DEGRADE);
            eq("decide 慢 tier0", d2.tier, 0);
            eq("decide 慢 mbps cap4", d2.mbps, 4);
            eq("decide 慢 note 有速度", d2.note.contains("3.0MB/s"), true);
            StorageProbe.Decision d3 = StorageProbe.decide(res(true, 3.0), 1, 3, false);
            eq("decide 慢 用户低码率保留", d3.mbps, 3);
            eq("decide 慢 本机也降档", StorageProbe.decide(res(true, 3.0), 1, 16, true).action,
                    StorageProbe.Action.DEGRADE);

            // 决策：极慢/失败
            StorageProbe.Decision d4 = StorageProbe.decide(res(true, 0.5), 1, 16, false);
            eq("decide 极慢 U盘回落本机", d4.action, StorageProbe.Action.FALLBACK_LOCAL);
            eq("decide 极慢 保留用户档位", d4.tier, 1);
            eq("decide 极慢 note", d4.note.contains("改用本机存储"), true);
            StorageProbe.Decision d5 = StorageProbe.decide(res(false, 0), 1, 16, false);
            eq("decide 失败 U盘回落本机", d5.action, StorageProbe.Action.FALLBACK_LOCAL);
            eq("decide 失败 note", d5.note.contains("失败"), true);
            StorageProbe.Decision d6 = StorageProbe.decide(res(false, 0), 1, 16, true);
            eq("decide 失败 本机照常", d6.action, StorageProbe.Action.NORMAL);
            eq("decide 失败 本机tier", d6.tier, 1);
            StorageProbe.Decision d7 = StorageProbe.decide(res(true, 0.5), 1, 16, true);
            eq("decide 极慢 本机照常", d7.action, StorageProbe.Action.NORMAL);
            eq("decide 边界=FAIL 本机照常", StorageProbe.decide(res(true, StorageProbe.FAIL_MBPS),
                    0, 8, true).action, StorageProbe.Action.NORMAL);
            eq("decide 边界=FAIL U盘仍回落",
                    StorageProbe.decide(res(true, StorageProbe.FAIL_MBPS), 0, 8, false).action,
                    StorageProbe.Action.FALLBACK_LOCAL);
            // 档位/码率边界归一
            eq("decide tier>2 夹紧", StorageProbe.decide(res(true, 9), 9, 16, false).tier, 2);
            eq("decide tier<0 夹紧", StorageProbe.decide(res(true, 9), -1, 16, false).tier, 0);
            eq("decide mbps<1 夹紧", StorageProbe.decide(res(true, 9), 1, 0, false).mbps, 1);
        } finally {
            if (root.exists()) {
                File[] fs = root.listFiles();
                if (fs != null) {
                    for (File f : fs) {
                        f.delete();
                    }
                }
                root.delete();
            }
        }
        System.out.println("TestStorageProbe pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

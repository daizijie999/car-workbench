package com.example.vehiclespeed;

import java.util.HashSet;
import java.util.Set;

/** host JVM 单测：v3.148 属性目录完整性/唯一性（多区域安全带补全、无条件候选伪条目基础校验） */
public final class TestPropCatalog {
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
        PropCatalog.Entry[] all = PropCatalog.all();
        Set<String> labels = new HashSet<>();
        Set<String> keys = new HashSet<>();
        int beltCount = 0;
        Set<Integer> beltAreas = new HashSet<>();
        int vehicleCount = 0;
        int dupLabel = 0;
        int dupVehKey = 0;
        boolean badZeroVehicleProp = false;
        for (PropCatalog.Entry e : all) {
            if (!labels.add(e.label)) {
                dupLabel++;
            }
            if (e.domain == PropCatalog.DOMAIN_VEHICLE) {
                vehicleCount++;
                if (e.propId <= 0) {
                    badZeroVehicleProp = true;
                }
                String k = e.propId + "@" + e.areaId;
                if (!keys.add(k)) {
                    dupVehKey++;
                }
            }
            if ("HZ_BUCKLE_STATUS".equals(e.name)) {
                beltCount++;
                beltAreas.add(e.areaId);
            }
        }
        eq("标签无重复", dupLabel, 0);
        eq("车控属性 prop+area 无重复", dupVehKey, 0);
        eq("车控属性 propId 均有效", badZeroVehicleProp, false);
        eq("安全带条目数 5", beltCount, 5);
        eq("安全带 area 含 1/4/16/32/64", beltAreas.size(), 5);
        eq("安全带含后排左 16", beltAreas.contains(16), true);
        eq("安全带含后排中 32", beltAreas.contains(32), true);
        eq("安全带含后排右 64", beltAreas.contains(64), true);
        eq("车控类属性 >= 48", vehicleCount >= 48, true);

        // 域计数：音频/媒体/TTS/按键均为伪条目（domain != VEHICLE），不能进条件候选
        int pseudo = 0;
        for (PropCatalog.Entry e : all) {
            if (e.domain != PropCatalog.DOMAIN_VEHICLE) {
                pseudo++;
            }
        }
        eq("伪条目数 12（音频6+播放1+媒体3+TTS1+按键1）", pseudo, 12);

        System.out.println("TestPropCatalog pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

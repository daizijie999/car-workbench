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
        eq("车控类属性 >= 69", vehicleCount >= 69, true);

        // 域计数：音频/媒体/TTS/按键均为伪条目（domain != VEHICLE），不能进条件候选
        int pseudo = 0;
        for (PropCatalog.Entry e : all) {
            if (e.domain != PropCatalog.DOMAIN_VEHICLE) {
                pseudo++;
            }
        }
        eq("伪条目数 15（音频6+播放1+媒体6+TTS1+按键1）", pseudo, 15);

        // v3.152：空调/座椅/续航/充电等补全校验
        int climate = 0;
        int energy = 0;
        boolean hasAc = false;
        boolean hasTempMain = false;
        boolean hasTempPass = false;
        boolean hasSeatHeatPass = false;
        boolean hasSeatVentMain = false;
        boolean hasPm25 = false;
        boolean hasResidual = false;
        boolean hasChargeState = false;
        boolean hasVolUp = false;
        for (PropCatalog.Entry e : all) {
            String g = PropCatalog.groupOf(e);
            if (PropCatalog.G_CLIMATE.equals(g)) {
                climate++;
            }
            if (PropCatalog.G_ENERGY.equals(g)) {
                energy++;
            }
            if ("HZ_HVAC_AC_ON".equals(e.name) && e.propId == 557843735L) {
                hasAc = true;
            }
            if ("HZ_HVAC_TEMP_SET".equals(e.name) && e.areaId == 1) {
                hasTempMain = e.isFloat && e.propId == 627049759L;
            }
            if ("HZ_HVAC_TEMP_SET".equals(e.name) && e.areaId == 4) {
                hasTempPass = e.isFloat && e.propId == 627049759L;
            }
            if ("HZ_SEAT_HEAT_SET".equals(e.name) && e.areaId == 4 && e.propId == 624952679L) {
                hasSeatHeatPass = true;
            }
            if ("HZ_SEAT_VENT_SET".equals(e.name) && e.areaId == 1 && e.propId == 624952678L) {
                hasSeatVentMain = true;
            }
            if ("HZ_HVAC_PM25_STATUS".equals(e.name) && e.propId == 557843966L && e.isFloat) {
                hasPm25 = true;
            }
            if ("HZ_RESIDUAL_ODOMETER".equals(e.name) && e.propId == 557844019L && e.isFloat) {
                hasResidual = true;
            }
            if ("HZ_CHARGE_STATE".equals(e.name) && e.propId == 557843992L) {
                hasChargeState = true;
            }
            if (e.isMediaCtrl() && "volup".equals(e.audioSet)) {
                hasVolUp = true;
            }
        }
        eq("空调与座椅分类 >= 13", climate >= 13, true);
        eq("能量状态分类 >= 11", energy >= 11, true);
        eq("空调 AC 开关已收录", hasAc, true);
        eq("主驾温度(浮点 area1)已收录", hasTempMain, true);
        eq("副驾温度(浮点 area4)已收录", hasTempPass, true);
        eq("副驾座椅加热(area4)已收录", hasSeatHeatPass, true);
        eq("主驾座椅通风(area1)已收录", hasSeatVentMain, true);
        eq("PM2.5 已收录", hasPm25, true);
        eq("剩余续航已收录", hasResidual, true);
        eq("充电状态已收录", hasChargeState, true);
        eq("媒体音量+已收录", hasVolUp, true);
        // 副驾车门/坐人/安全带标签带主副驾别名，便于检索
        boolean hasViceDoor = false;
        boolean hasViceSeat = false;
        for (PropCatalog.Entry e : all) {
            if (e.propId == 641729875L && e.areaId == 4 && e.label.contains("副驾")) {
                hasViceDoor = true;
            }
            if (e.propId == 624952899L && e.areaId == 4 && e.label.contains("副驾")) {
                hasViceSeat = true;
            }
        }
        eq("副驾车门标签别名", hasViceDoor, true);
        eq("副驾坐人标签别名", hasViceSeat, true);

        System.out.println("TestPropCatalog pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}

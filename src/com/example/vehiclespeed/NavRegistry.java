package com.example.vehiclespeed;

import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/**
 * v3.148 左侧导航单一注册表（方案 B 最小版）。
 *
 * 目的：导航顺序、长/短名、页面映射、能力开关（BuildFlags）集中一处；
 * 修复 v3.134~v3.146 新增页面未纳入折叠表/顺序错位问题；隐藏无实现的「音效」死入口。
 * XML 仅负责布局外观，标签文字与可见性由此处统一设置。
 */
public final class NavRegistry {

    public static final class Item {
        public final int viewId;
        public final String page;
        public final String label;
        public final String shortLabel;

        Item(int viewId, String page, String label, String shortLabel) {
            this.viewId = viewId;
            this.page = page;
            this.label = label;
            this.shortLabel = shortLabel;
        }

        public boolean enabled() {
            return !("quad".equals(page) && BuildFlags.HIDE_QUAD);
        }
    }

    /** 顺序与 activity_main.xml 导航列一致（记录与监控：哨兵/行车记录/回放 优先）。 */
    public static final Item[] ITEMS = {
            new Item(R.id.navPanel, "panel", "面板", "面板"),
            new Item(R.id.navWorkflow, "workflow", "工作流", "工作"),
            new Item(R.id.navTools, "tools", "工具", "工具"),
            new Item(R.id.navSentry, "sentry", "哨兵", "哨兵"),
            new Item(R.id.navDashcam, "dashcam", "行车记录", "记录"),
            new Item(R.id.navPlayback, "playback", "回放", "回放"),
            new Item(R.id.navQuad, "quad", "四向", "四向"),
            new Item(R.id.navVib, "vibration", "振动", "振动"),
            new Item(R.id.navTrip, "trip", "行程", "行程"),
            new Item(R.id.navEnergy, "energy", "能量", "能量"),
            new Item(R.id.navInsight, "insight", "洞察", "洞察"),
            new Item(R.id.navDataTools, "datatools", "数据", "数据"),
            new Item(R.id.navTerm, "term", "终端", "终端"),
            new Item(R.id.navShare, "share", "互传", "互传"),
            new Item(R.id.navBlind, "blind", "盲区", "盲区"),
            new Item(R.id.navApps, "apps", "应用", "应用"),
            new Item(R.id.navAbout, "about", "关于", "关于"),
    };

    private NavRegistry() {
    }

    /** 页面是否允许进入（被能力开关隐藏的页面拒绝进入） */
    public static boolean isAllowed(String page) {
        if (page == null || page.isEmpty()) {
            return false;
        }
        for (Item it : ITEMS) {
            if (it.page.equals(page)) {
                return it.enabled();
            }
        }
        return false;
    }

    /** 初始化：按开关隐藏不可用入口；隐藏无实现页面的「音效」死入口 */
    public static void applyVisibility(android.app.Activity act) {
        for (Item it : ITEMS) {
            View v = act.findViewById(it.viewId);
            if (v != null) {
                v.setVisibility(it.enabled() ? View.VISIBLE : View.GONE);
            }
        }
        View sfx = act.findViewById(R.id.navSfx);
        if (sfx != null) {
            sfx.setVisibility(View.GONE); // 页面未实现，避免死入口
        }
    }

    /** 折叠态统一改短名/对齐（覆盖全部导航项，修复新增页面漏项/顺序错位） */
    public static void applyFold(android.app.Activity act, boolean folded) {
        for (Item it : ITEMS) {
            TextView tv = act.findViewById(it.viewId);
            if (tv == null || tv.getVisibility() == View.GONE) {
                continue;
            }
            tv.setText(folded ? it.shortLabel : it.label);
            tv.setGravity(folded ? Gravity.CENTER
                    : Gravity.START | Gravity.CENTER_VERTICAL);
        }
    }

    /** 选中态统一刷新 */
    public static void updateSelected(android.app.Activity act, String page) {
        for (Item it : ITEMS) {
            View tv = act.findViewById(it.viewId);
            if (tv != null) {
                tv.setSelected(page != null && page.equals(it.page));
            }
        }
    }
}

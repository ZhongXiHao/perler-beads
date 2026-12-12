package com.cshlands.perler_beads.api.shop;

import java.util.List;

record ShopVO(
        Long id,
        String name,
        List<String> images, // 图片 URL 列表，空时返回空数组
        String area,
        String address,
        double x, // 经度
        double y, // 纬度
        long avgPrice, // 人均价格，单位 分
        int score, // 评分，为 0-50 的整数，表示 0-5 分，由前端除以 10 显示
        String openHours, // 营业时间，格式为 "HH:mm-HH:mm"，如 "10:00-22:00"
        boolean mine // 当前访问者是不是店主，前端用来显示「管理」按钮
) {
    static ShopVO of(ShopRow row, boolean mine) {
        return new ShopVO(
                row.id(),
                row.name(),
                row.images() == null || row.images().isBlank() ? List.of() : List.of(row.images().split(",")),
                row.area(),
                row.address(),
                row.x(),
                row.y(),
                row.avgPrice(),
                row.score(),
                row.openHours(),
                mine
        );
    }
}

package com.cshlands.perler_beads.api.common.page;

import java.util.List;

/**
 * 页码分页结果，用于数据量可控、需要显示总数的列表（如我的图纸、店铺的券）。
 *
 * @param items 当前页数据
 * @param total 总条数
 */
public record PageResult<T>(List<T> items, long total) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <T> PageResult<T> empty() {
        return new PageResult<>(List.of(), 0);
    }
}

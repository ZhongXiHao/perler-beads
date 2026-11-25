package com.cshlands.perler_beads.api.common.page;

import java.util.List;

/**
 * 滚动分页结果，用于按时间戳倒序、会不断插入新数据的列表（如关注 Feed）。
 * <p>
 * 下一页请求带上本次返回的 {@code minTime} 作为 max、{@code offset} 作为偏移：
 * {@code ZREVRANGEBYSCORE key max 0 LIMIT offset count}。
 * offset 是本页里 score 等于 minTime 的条数，用来跳过时间戳相同、上一页已经返回过的数据。
 *
 * @param items   当前页数据
 * @param minTime 本页最小的时间戳（毫秒）
 * @param offset  本页中时间戳等于 minTime 的条数
 */
public record ScrollResult<T>(List<T> items, long minTime, int offset) {

    public ScrollResult {
        items = List.copyOf(items);
    }

    /** 没有更多数据：minTime 为 0，前端据此停止加载。 */
    public static <T> ScrollResult<T> empty() {
        return new ScrollResult<>(List.of(), 0, 0);
    }
}

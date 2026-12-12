package com.cshlands.perler_beads.api.common.page;

/**
 * 滚动分页参数，和 {@link ScrollResult} 配套：下一页带上一页返回的 minTime（作为 max）和 offset。
 * size 的规整规则和 {@link PageQuery} 相同。
 *
 * @param max    只要时间戳小于等于它的数据；第一页不传，取 {@link Long#MAX_VALUE}（从最新开始）。
 *               不用当前时间：时间戳来自 MySQL，它的时钟比应用快时，刚写入的数据会查不到
 * @param offset 时间戳等于 max 的数据里，前面的页已经返回过几条
 */
public record ScrollQuery(long max, int offset, int size) {

    public static ScrollQuery of(Long max, int offset, Integer size) {
        return new ScrollQuery(
                max == null || max < 0 ? Long.MAX_VALUE : max,
                Math.max(offset, 0),
                PageQuery.of(null, size).size());
    }
}

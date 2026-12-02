package com.cshlands.perler_beads.api.common.page;

/**
 * 页码分页参数，负责把前端传来的 page、size 规整成合法值。
 * <ul>
 *   <li>page 从 1 开始；不传或小于 1 时按 1 处理</li>
 *   <li>size 不传或小于 1 时按 {@link #DEFAULT_SIZE}；超过 {@link #MAX_SIZE} 时按上限处理，
 *       防止一次请求拉走整张表</li>
 * </ul>
 * 规整而不是报 400：分页参数传错了，返回一页合理的数据比报错对前端更友好。
 */
public record PageQuery(int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 50;

    public static PageQuery of(Integer page, Integer size) {
        // 页码上限让 offset、offset + size - 1 都不会超出 int：溢出成负数时，SQL 的 OFFSET 会报错，
        // Redis 的 ZRANGE 会把负数下标当成从末尾倒数，返回错的数据
        int p = page == null || page < 1 ? 1 : Math.min(page, Integer.MAX_VALUE / MAX_SIZE);
        int s = size == null || size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        return new PageQuery(p, s);
    }

    /** SQL 的 OFFSET。 */
    public int offset() {
        return (page - 1) * size;
    }
}

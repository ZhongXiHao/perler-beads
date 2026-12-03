package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

/**
 * 列表查询结果：pattern 表里列表需要的列，不含 pattern_data。
 * <p>
 * 和 {@link PatternRow} 分开：MyBatis 用 record 的构造器建对象，查询的列必须和构造器参数一一对应，
 * 只查一部分列时不能复用 18 个字段的 PatternRow。列顺序见 PatternMapper.xml 的 summaryColumns。
 */
record PatternSummaryRow(
        Long id,
        Long userId,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        PatternStatus status,
        String thumbnailUrl,
        Instant publishTime,
        Instant createTime,
        Instant updateTime
) {
}

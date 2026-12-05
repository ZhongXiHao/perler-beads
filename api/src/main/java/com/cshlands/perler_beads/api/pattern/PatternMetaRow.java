package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

/** 图纸元数据，不含计数的 ref_count、favorites */
record PatternMetaRow(
        Long id,
        Long userId,
        String title,
        Integer width,
        Integer height,
        BeadSize beadSize,
        String brand,
        PatternStyle style,
        Integer beadCount,
        Integer colorCount,
        PatternStatus status,
        /** 首次发布时间，草稿从没发布过时为 null；只给热门分数用 */
        Instant publishTime,
        Integer version,
        String thumbnailUrl,
        Instant createTime,
        Instant updateTime
) {
}

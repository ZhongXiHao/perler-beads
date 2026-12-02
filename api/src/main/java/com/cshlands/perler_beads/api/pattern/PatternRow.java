package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

record PatternRow(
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
        Integer favorites,
        Integer refCount,
        PatternStatus status,
        /** 首次发布时间，草稿从没发布过时为 null；只给热门分数用 */
        Instant publishTime,
        Integer version,
        String thumbnailUrl,
        Integer deleted,
        Instant createTime,
        Instant updateTime
) {
}

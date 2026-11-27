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
        Integer version,
        String thumbnailUrl,
        Integer deleted,
        Instant createTime,
        Instant updateTime
) {
}

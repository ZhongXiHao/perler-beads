package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

/** 图纸摘要：「我的图纸」列表的一项。不含 grid，不含作者（都是自己的）。 */
record PatternSummaryVO(
        Long id,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        PatternStatus status,
        String thumbnailUrl,
        Instant updateTime
) {
    static PatternSummaryVO from(PatternSummaryRow row) {
        return new PatternSummaryVO(
                row.id(),
                row.title(),
                row.width(),
                row.height(),
                row.beadCount(),
                row.colorCount(),
                row.favorites(),
                row.refCount(),
                row.status(),
                row.thumbnailUrl(),
                row.updateTime()
        );
    }
}

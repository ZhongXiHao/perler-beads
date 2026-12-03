package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

/** 重建热门榜时的查询结果：只有算分要用的列。 */
record PatternScoreRow(
        Long id,
        Integer favorites,
        Integer refCount,
        Instant publishTime,
        Instant createTime
) {
}

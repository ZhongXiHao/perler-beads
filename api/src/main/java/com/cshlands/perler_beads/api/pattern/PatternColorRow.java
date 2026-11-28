package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

record PatternColorRow(
        Long patternId,
        Integer colorId,
        Integer cnt,
        Instant createTime,
        Instant updateTime
) {
}

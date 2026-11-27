package com.cshlands.perler_beads.api.pattern;

import java.time.LocalDateTime;

record PatternDataRow(
        Long patternId,
        String palette,
        byte[] grid,
        Integer gridFormat,
        LocalDateTime createTime,
        LocalDateTime updateTime
) {
}

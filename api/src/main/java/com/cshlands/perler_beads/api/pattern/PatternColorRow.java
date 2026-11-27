package com.cshlands.perler_beads.api.pattern;

record PatternColorRow(
        Long patternId,
        Integer colorId,
        Integer cnt,
        String createTime,
        String updateTime
) {
}

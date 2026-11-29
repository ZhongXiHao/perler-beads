package com.cshlands.perler_beads.api.pattern;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PatternRefVO(
        Long id,
        PatternRefState state,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        String thumbnailUrl
) {
    static PatternRefVO visible(PatternRow row) {
        return new PatternRefVO(row.id(), PatternRefState.VISIBLE, row.title(), row.width(), row.height(),
                row.beadCount(), row.colorCount(), row.thumbnailUrl());
    }

    static PatternRefVO unavailable(Long id, PatternRefState state) {
        return new PatternRefVO(id, state, null, null, null, null, null, null);
    }
}

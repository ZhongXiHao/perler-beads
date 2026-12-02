package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.user.UserVO;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
record PatternFavoriteVO(
        Long id,
        PatternRefState state,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        String thumbnailUrl,
        UserVO author,
        Instant favoriteTime
) {
    static PatternFavoriteVO visible(PatternFavoriteRow row, UserVO author) {
        return new PatternFavoriteVO(row.id(), PatternRefState.VISIBLE, row.title(), row.width(), row.height(),
                row.beadCount(), row.colorCount(), row.favorites(), row.refCount(), row.thumbnailUrl(),
                author, row.favoriteTime());
    }

    static PatternFavoriteVO hidden(PatternFavoriteRow row) {
        return new PatternFavoriteVO(row.id(), PatternRefState.HIDDEN, null, null, null, null, null, null, null, null,
                null, row.favoriteTime());
    }
}

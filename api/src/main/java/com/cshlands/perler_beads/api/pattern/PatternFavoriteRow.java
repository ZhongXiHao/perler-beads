package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

record PatternFavoriteRow(
        Long id,
        Long userId,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        PatternStatus status,
        String thumbnailUrl,
        Instant favoriteTime,
        Integer deleted
) {
}

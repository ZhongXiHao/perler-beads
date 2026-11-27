package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.user.UserVO;

import java.time.Instant;
import java.util.List;

record PatternVO(
        Long id,
        String title,
        Integer width,
        Integer height,
        BeadSize beadSize,
        String brand,
        PatternStyle style,
        PatternStatus status,
        Integer version,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        String thumbnailUrl,
        UserVO author,
        List<ColorVO> palette,
        byte[] grid,
        Instant createTime,
        Instant updateTime
) {
    /** colors 必须已按 palette 原顺序排列。 */
    public static PatternVO fromPattern(PatternRow row, PatternDataRow data, List<ColorVO> colors, UserVO author) {
        return new PatternVO(
                row.id(),
                row.title(),
                row.width(),
                row.height(),
                row.beadSize(),
                row.brand(),
                row.style(),
                row.status(),
                row.version(),
                row.beadCount(),
                row.colorCount(),
                row.favorites(),
                row.refCount(),
                row.thumbnailUrl(),
                author,
                colors,
                data.grid(),
                row.createTime(),
                row.updateTime()
        );
    }
}
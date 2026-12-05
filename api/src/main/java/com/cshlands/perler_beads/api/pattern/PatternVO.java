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
        boolean favorited,
        String thumbnailUrl,
        UserVO author,
        List<ColorVO> palette,
        byte[] grid,
        /* 首次发布时间，从没发布过的草稿为 null；撤回后保留 */
        Instant publishTime,
        Instant createTime,
        Instant updateTime
) {
    /** colors 必须已按 palette 原顺序排列。 */
    public static PatternVO fromPattern(PatternMetaRow row, PatternDataRow data, List<ColorVO> colors, UserVO author, int favorites, int refCount, boolean favorited) {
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
                favorites,
                refCount,
                favorited,
                row.thumbnailUrl(),
                author,
                colors,
                data.grid(),
                row.publishTime(),
                row.createTime(),
                row.updateTime()
        );
    }
}
package com.cshlands.perler_beads.api.pattern;

import java.time.Instant;

import com.cshlands.perler_beads.api.user.UserVO;

/** 公开图纸列表的一项：图纸摘要 + 作者。列表只含已发布的图纸，所以不带 status。 */
record PatternListItemVO(
        Long id,
        String title,
        Integer width,
        Integer height,
        Integer beadCount,
        Integer colorCount,
        Integer favorites,
        Integer refCount,
        String thumbnailUrl,
        Instant createTime,
        Instant updateTime,
        UserVO author,
        boolean favorited
) {
    static PatternListItemVO from(PatternSummaryRow row, UserVO author, boolean favorited) {
        return new PatternListItemVO(
                row.id(),
                row.title(),
                row.width(),
                row.height(),
                row.beadCount(),
                row.colorCount(),
                row.favorites(),
                row.refCount(),
                row.thumbnailUrl(),
                row.createTime(),
                row.updateTime(),
                author,
                favorited
        );
    }
}

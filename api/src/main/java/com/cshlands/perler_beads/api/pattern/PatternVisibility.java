package com.cshlands.perler_beads.api.pattern;

import java.util.Objects;

/**
 * 图纸的可见性规则，图纸详情、用色统计和帖子里的图纸卡片共用，规则只写在这一处。
 */
final class PatternVisibility {

    private PatternVisibility() {
    }

    /**
     * 这个访问者能不能看到这张图纸：已发布的所有人可见；草稿、平台下架只有作者可见；已删除、不存在所有人不可见。
     * <p>
     * 访问者由调用方传入而不是在这里读 UserHolder：判断的是「某个人能不能看到」，不一定是发起当前请求的人。
     *
     * @param viewerId 访问者 id，null 表示匿名访问
     */
    static boolean canView(PatternRow row, Long viewerId) {
        return row != null && canView(row.userId(), row.status(), row.deleted(), viewerId);
    }

    /** 同上，「我的收藏」用。 */
    static boolean canView(PatternFavoriteRow row, Long viewerId) {
        return row != null && canView(row.userId(), row.status(), row.deleted(), viewerId);
    }

    static boolean canView(PatternMetaRow row, Long viewerId) {
        // 无需检查 deleted，因为 PatternMetaRow 只查未删除的图纸
        return row != null && canView(row.userId(), row.status(), 0, viewerId);
    }

    private static boolean canView(Long authorId, PatternStatus status, int deleted, Long viewerId) {
        if (deleted != 0) {
            return false;
        }
        boolean isAuthor = viewerId != null && Objects.equals(authorId, viewerId);
        return status == PatternStatus.PUBLISHED || isAuthor;
    }
}

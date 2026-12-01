package com.cshlands.perler_beads.api.post;

import java.time.Instant;

/** 字段顺序和 CommentMapper.xml 里的 selectColumns 一致。 */
record CommentRow(
        Long id,
        Long postId,
        Long userId,
        String content,
        Integer deleted,
        Instant createTime
) {
}

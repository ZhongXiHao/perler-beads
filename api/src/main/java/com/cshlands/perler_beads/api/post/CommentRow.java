package com.cshlands.perler_beads.api.post;

import java.time.Instant;

/** 字段顺序和 CommentMapper 里查询的列一致。 */
record CommentRow(
        Long id,
        Long userId,
        String content,
        Instant createTime
) {
}

package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.user.UserVO;

import java.time.Instant;

record CommentVO(
        Long id,
        String content,
        UserVO author,
        Instant createTime
) {
    static CommentVO fromRow(CommentRow row, UserVO author) {
        return new CommentVO(
                row.id(),
                row.content(),
                author,
                row.createTime()
        );
    }
}

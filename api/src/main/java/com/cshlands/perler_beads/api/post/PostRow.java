package com.cshlands.perler_beads.api.post;

import java.time.Instant;

record PostRow(
        Long id,
        Long userId,
        PostType type,
        Long patternId,
        Long shopId,
        String title,
        String images, //图片 URL，逗号分隔
        String content,
        Integer liked,
        Integer comments,
        Integer deleted,
        Instant createTime
) {
}

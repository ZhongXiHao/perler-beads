package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.pattern.PatternRefVO;
import com.cshlands.perler_beads.api.shop.ShopBriefVO;
import com.cshlands.perler_beads.api.user.UserVO;

import java.time.Instant;
import java.util.List;

record PostVO(
        Long id,
        PostType type,
        String title,
        String content,
        List<String> images,
        UserVO author,
        PatternRefVO pattern,
        ShopBriefVO shop,
        Integer likeCount,
        Integer commentCount,
        boolean liked,
        Instant createTime
) {
    static PostVO fromRow(PostRow row, UserVO author, PatternRefVO pattern, ShopBriefVO shop, boolean liked) {
        return new PostVO(
                row.id(),
                row.type(),
                row.title(),
                row.content(),
                row.images().isBlank() ? List.of() : List.of(row.images().split(",")),
                author,
                pattern,
                shop,
                row.liked(),
                row.comments(),
                liked,
                row.createTime()
        );
    }
}

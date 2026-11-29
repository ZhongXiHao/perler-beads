package com.cshlands.perler_beads.api.post;

import lombok.Getter;
import lombok.Setter;

@Getter
class NewPost {
    @Setter
    private Long id;
    private Long userId;
    private PostType type;
    private Long patternId;
    private Long shopId;
    private String title;
    private String images; //图片 URL，逗号分隔
    private String content;

    static NewPost fromRequest(NewPostRequest request, long userId) {
        NewPost post = new NewPost();
        post.userId = userId;
        post.type = request.type();
        post.patternId = request.patternId();
        post.shopId = request.shopId();
        post.title = request.title();
        post.images = String.join(",", request.images());
        post.content = request.content();
        return post;
    }
}

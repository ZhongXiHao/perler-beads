package com.cshlands.perler_beads.api.post;

import lombok.Getter;
import lombok.Setter;

@Getter
class NewComment {
    @Setter
    private Long id;
    private Long postId;
    private Long userId;
    private String content;

    static NewComment fromRequest(long postId, long userId, NewCommentRequest request) {
        NewComment comment = new NewComment();
        comment.postId = postId;
        comment.userId = userId;
        comment.content = request.content();
        return comment;
    }
}

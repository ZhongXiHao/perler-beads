package com.cshlands.perler_beads.api.post;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * 评论。类上不写路径前缀：发评论、列表在 /posts/{id}/comments，删除在 /comments/{id}。
 */
@RestController
@RequiredArgsConstructor
class CommentController {
    private final CommentService commentService;

    /** 发表一级评论。返回 201，body 是这条评论；没有查单条评论的接口，不带 Location。 */
    @PostMapping("/posts/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    CommentVO create(@PathVariable long id, @Valid @RequestBody NewCommentRequest request) {
        return commentService.create(id, request);
    }
}

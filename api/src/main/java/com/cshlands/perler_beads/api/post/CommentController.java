package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.PublicApi;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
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

    /**
     * 评论列表，只含未删除的一级评论，按时间正序。帖子不存在或已删除 404。
     * page 从 1 开始，size 默认 20、最大 50，越界时自动规整。
     */
    @PublicApi
    @GetMapping("/posts/{id}/comments")
    PageResult<CommentVO> list(@PathVariable long id,
                               @RequestParam(required = false) Integer page,
                               @RequestParam(required = false) Integer size) {
        return commentService.list(id, PageQuery.of(page, size));
    }

    /** 软删除评论。返回 204；评论或所在帖子不存在、已删除 404，不是评论作者也不是帖子作者 403。 */
    @DeleteMapping("/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id) {
        commentService.delete(id);
    }
}
